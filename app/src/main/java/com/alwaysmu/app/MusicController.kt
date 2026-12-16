package com.alwaysmu.app

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.Notification
import android.app.SearchManager
import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.service.media.MediaBrowserService
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationManagerCompat
import androidx.core.os.HandlerCompat

/**
 * Tutte le operazioni "a basso livello": capire se c'è musica, impostare il volume,
 * mandare il comando play all'app scelta, aprire l'app.
 *
 * [keyHandler] invia l'UP dei tasti 50 ms dopo il DOWN: è un Handler proprio, non quello del
 * servizio, che onDestroy svuota (un DOWN senza UP sembrerebbe una pressione lunga).
 */
class MusicController(
    private val context: Context,
    private val keyHandler: Handler = Handler(Looper.getMainLooper()),
) : VolumeHardware {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val sessionManager = context.getSystemService(MediaSessionManager::class.java)
    private val listenerComponent = ComponentName(context, MediaListenerService::class.java)
    private var playbackUsages: Set<Int> = emptySet()
    private var spotifyBroadcast: SpotifyBroadcast? = null

    /** Titolo Spotify sanificato (Piano N° 27): solo in memoria, solo per lo stato live in memoria. */
    private var spotifyTrackTitle: String? = null

    // ---------- Permessi ----------

    fun hasNotificationAccess(): Boolean =
        BuildConfig.HAS_MEDIA_LISTENER && NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    /** «Mostra sopra altre app»; su Android 8.0/8.1 conta anche l'operazione dell'app ([PermissionRows.overlayGranted]). */
    fun canLaunchFromBackground(): Boolean {
        val canDraw = Settings.canDrawOverlays(context)
        if (canDraw || Build.VERSION.SDK_INT >= PermissionRows.OVERLAY_APPOP_BELOW_SDK) return canDraw
        return PermissionRows.overlayGranted(Build.VERSION.SDK_INT, canDraw, overlayAppOpAllowed())
    }

    /**
     * Privilegio noto per aprire l'app da background (Piano N° 23): «Mostra sopra
     * altre app» oppure un dispositivo companion associato (da Android 12; lettura
     * fallita = nessun privilegio, fail-closed). Il PendingIntent BAL conserva e
     * trasferisce i privilegi esistenti, non li crea: senza uno di questi (o senza
     * app visibile o tocco su una notifica) l'apertura non è tentata alla cieca,
     * altrimenti budget, backoff e statistiche si inquinerebbero con aperture
     * impossibili. Non sostituisce [canLaunchFromBackground] dove serve sapere
     * proprio dell'overlay (righe permessi, controllo di compatibilità, ricerca
     * vuota).
     */
    fun hasBackgroundLaunchPrivilege(): Boolean {
        if (canLaunchFromBackground()) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return try {
            CompanionWakeManager.associatedCount(context) > 0
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Prova reale «app chiusa» (Piano N° 21): chiude i processi in background di [pkg] con
     * `ActivityManager.killBackgroundProcesses` (permesso normale `KILL_BACKGROUND_PROCESSES`).
     * Un'app in primo piano o con un servizio in primo piano resta viva: la chiusura non è
     * garantita. false se la chiamata fallisce.
     */
    fun killBackgroundProcesses(pkg: String): Boolean = try {
        val am = context.getSystemService(ActivityManager::class.java)
        if (am != null) am.killBackgroundProcesses(pkg)
        am != null
    } catch (_: Exception) {
        false
    }

    /**
     * Riporta davanti un'attività di AlwaysMu dopo l'apertura dell'app provata (Piano N° 21),
     * con lo stesso invio con opt-in BAL dell'apertura. Esito come [launchApp].
     */
    fun bringOwnActivityToFront(intent: Intent): LaunchDispatch =
        startActivityWithBalOptIn(intent, REQ_TRIAL)

    /** true se [pkg] ha un intent di avvio dal launcher; lettura fallita = false. */
    fun hasLaunchIntent(pkg: String): Boolean = try {
        context.packageManager.getLaunchIntentForPackage(pkg) != null
    } catch (_: Exception) {
        false
    }

    @Suppress("DEPRECATION") // checkOpNoThrow: unsafeCheckOpNoThrow esiste solo da Android 10.
    private fun overlayAppOpAllowed(): Boolean = try {
        context.getSystemService(AppOpsManager::class.java)?.checkOpNoThrow(
            AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, Process.myUid(), context.packageName
        ) == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        false
    }

    // ---------- Stato riproduzione ----------

    private fun activeControllers(): List<MediaController> {
        if (!hasNotificationAccess()) return emptyList()
        val active = try {
            sessionManager.getActiveSessions(listenerComponent)
        } catch (e: SecurityException) {
            emptyList()
        }
        val knownTokens = active.mapTo(mutableSetOf()) { it.sessionToken }
        val recovered = MediaListenerService.activeSessionTokens()
            .filterNot { it in knownTokens }
            .map { MediaController(context, it) }
        return active + recovered
    }

    /** true se una qualsiasi app sta riproducendo audio multimediale. */
    fun isAnyMusicPlaying(): Boolean {
        if (audio.isMusicActive) return true
        return activeControllers().any { it.playbackState?.state == PlaybackState.STATE_PLAYING }
    }

    /**
     * Stato delle sessioni attive (versione completa), senza API Android, più quello del controller
     * della ripresa senza aprire l'app se collegato (Piano N° 8): così anche la standard vede
     * «sta partendo» dopo la ripresa.
     */
    fun sessionSnapshots(): List<SessionSnapshot> {
        val list = activeControllers().mapNotNull { c ->
            c.playbackState?.let { SessionSnapshot(c.packageName, it.state, it.lastPositionUpdateTime) }
        }
        val extra = resumeSnapshot()?.takeIf { r -> list.none { it.pkg == r.pkg } } ?: return list
        return list + extra
    }

    /** Snapshot del controller della ripresa: «suona» solo con il flusso locale ([BrowserResume.resumeSnapshot]). */
    private fun resumeSnapshot(): SessionSnapshot? = try {
        resume?.controller?.let { c ->
            c.playbackState?.let {
                BrowserResume.resumeSnapshot(SessionSnapshot(c.packageName, it.state, it.lastPositionUpdateTime), audio.isMusicActive)
            }
        }
    } catch (e: Exception) {
        null
    }

    /**
     * Suona, sta partendo (caricamento, connessione) o è ferma (Piano N° 5). Nello standard,
     * senza sessioni, decide il flusso audio (il segnale di Spotify serve solo ad attribuirlo).
     */
    fun playbackPhase(): PlaybackPhase = PlaybackPhases.of(
        audio.isMusicActive,
        sessionSnapshots(),
        SystemClock.elapsedRealtime(),
    )

    /** true se a stare partendo è proprio l'app [pkg] (solo per i testi di stato). */
    fun isStartingFor(pkg: String): Boolean =
        PlaybackPhases.isStartingFor(pkg, sessionSnapshots(), SystemClock.elapsedRealtime())

    /**
     * Player multimediali attivi (API 26, nessun permesso). Solo come guardia del PLAY_PAUSE di
     * riserva: un player comparso durante il tentativo potrebbe stare partendo.
     */
    fun mediaPlayerCount(): Int =
        audio.activePlaybackConfigurations.count { it.audioAttributes.usage == AudioAttributes.USAGE_MEDIA }

    /** true se il telefono stesso sta riproducendo musica (esclude Cast e Spotify Connect). */
    fun isLocalMusicActive(): Boolean = audio.isMusicActive

    /** Nome dell'app che suona, ricavato dalle sessioni o dal segnale Spotify nello standard. */
    /**
     * Tutte le app con una sessione in riproduzione (Piano N° 21, attribuzione della prova): più
     * sessioni possono essere in PLAYING insieme; nello standard il segnale di Spotify.
     */
    fun playingPackages(): Set<String> = buildSet {
        activeControllers().filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            .forEach { add(it.packageName) }
        if (spotifyPlaying()) add(SpotifyBroadcastPolicy.SPOTIFY_PACKAGE)
    }

    fun playingPackage(): String? =
        activeControllers().firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?.packageName
            ?: if (spotifyPlaying()) SpotifyBroadcastPolicy.SPOTIFY_PACKAGE else null

    /**
     * Broadcast di Spotify ancora valido ([SpotifyBroadcastPolicy]): entro 60 s da playing=true,
     * col flusso musica attivo e con Spotify installato. L'ultimo broadcast non viene cancellato:
     * una pausa di un istante del flusso (tra due brani) non deve far perdere l'attribuzione, e
     * dopo 60 s non conta più comunque.
     */
    private fun spotifyPlaying(): Boolean {
        val last = spotifyBroadcast ?: return false
        val kept = SpotifyBroadcastPolicy.retain(
            last, SystemClock.elapsedRealtime(), audio.isMusicActive, isInstalled(SpotifyBroadcastPolicy.SPOTIFY_PACKAGE),
        )
        return kept?.playing == true
    }

    private fun isInstalled(pkg: String): Boolean = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun updateSpotifyBroadcastState(playing: Boolean) {
        // Il titolo resta in memoria anche in pausa (ripresa dello stesso brano): si mostra
        // solo finché il segnale di riproduzione è valido ([spotifyTrackTitleForStatus]).
        spotifyBroadcast = SpotifyBroadcast(playing, SystemClock.elapsedRealtime())
    }

    /** Titolo già sanificato da [SpotifyBroadcastPolicy.trackTitle]; null lo azzera. */
    fun updateSpotifyTrackTitle(title: String?) {
        spotifyTrackTitle = title
    }

    /** Titolo tenuto dall'ultimo broadcast (sanificato), per la riga NAME del registro. */
    fun spotifyTrackTitle(): String? = spotifyTrackTitle

    /** Titolo per lo stato live «Spotify: <titolo>», solo se Spotify suona davvero ora. */
    fun spotifyTrackTitleForStatus(): String? = SpotifyBroadcastPolicy.statusTitle(
        spotifyBroadcast, spotifyTrackTitle, SystemClock.elapsedRealtime(),
        audio.isMusicActive, isInstalled(SpotifyBroadcastPolicy.SPOTIFY_PACKAGE),
    )

    fun clearSpotifyBroadcastState() {
        spotifyBroadcast = null
        spotifyTrackTitle = null
    }

    /** true se l'app ha già una sessione multimediale (cioè è aperta e pronta a suonare). */
    fun hasSession(pkg: String): Boolean = activeControllers().any { it.packageName == pkg }

    /**
     * true se l'audio sta passando come una chiamata (modalità comunicazione o Bluetooth SCO/HFP):
     * è il suono "chiuso" da telefonata.
     */
    @Suppress("DEPRECATION")
    fun isCallLikeAudio(): Boolean =
        audio.mode == AudioManager.MODE_IN_COMMUNICATION || audio.isBluetoothScoOn

    /** Durante chiamate / suoneria (anche screening e reindirizzamenti) non vogliamo far partire la musica. */
    override fun isInCall(): Boolean = AfterCall.isCallMode(audio.mode)

    /**
     * Avvisa quando cambia il modo audio (chiamata iniziata o finita). Solo da Android 12
     * (API 31); prima restituisce null e il servizio controlla più spesso durante la chiamata.
     * Il token va passato a [removeModeListener].
     */
    fun addModeListener(onMode: (Int) -> Unit): Any? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val listener = AudioManager.OnModeChangedListener { mode -> onMode(mode) }
        audio.addOnModeChangedListener(context.mainExecutor, listener)
        return listener
    }

    fun removeModeListener(token: Any?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && token is AudioManager.OnModeChangedListener) {
            audio.removeOnModeChangedListener(token)
        }
    }

    // ---------- Rete ----------

    /**
     * Stato della rete predefinita (Piano N° 26, [NetworkPolicy.classify]): senza rete attiva è
     * [NetworkState.OFFLINE], con le capacità non leggibili o in caso di errore
     * [NetworkState.UNKNOWN] (fail-open, non blocca mai l'avvio).
     */
    fun networkState(): NetworkState {
        return try {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
                ?: return NetworkState.UNKNOWN
            val network = connectivity.activeNetwork
                ?: return NetworkPolicy.classify(false, null, null, null)
            val caps = connectivity.getNetworkCapabilities(network)
                ?: return NetworkPolicy.classify(true, null, null, null)
            NetworkPolicy.classify(
                hasActiveNetwork = true,
                hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                hasValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                hasCaptivePortal = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
            )
        } catch (e: Exception) {
            NetworkState.UNKNOWN
        }
    }

    /**
     * Avvisa a ogni cambio della rete predefinita (Piano N° 26) con lo stato riletto da
     * [networkState], su [handler]. Restituisce il callback da passare a
     * [unregisterNetworkCallback], null se la registrazione non riesce (il controllo periodico
     * resta comunque).
     */
    fun registerNetworkCallback(
        handler: Handler,
        onState: (NetworkState) -> Unit,
    ): ConnectivityManager.NetworkCallback? {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onState(networkState())

            override fun onLost(network: Network) = onState(networkState())

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                onState(networkState())
        }
        return try {
            val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
            connectivity.registerDefaultNetworkCallback(callback, handler)
            callback
        } catch (e: Exception) {
            null
        }
    }

    fun unregisterNetworkCallback(callback: ConnectivityManager.NetworkCallback) {
        try {
            context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback)
        } catch (_: IllegalArgumentException) {
            // Già sregistrato: niente da fare.
        }
    }

    // ---------- Uscita audio ----------

    /** Uscite audio presenti (altoparlante, cuffie, Bluetooth…), senza API Android. */
    fun outputDevices(): List<OutputDevice> =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.toOutputDevice() }

    private fun AudioDeviceInfo.toOutputDevice(): OutputDevice = OutputDevice(
        id = id,
        type = type,
        name = productName?.toString().orEmpty(),
        address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) address.orEmpty() else "",
    )

    /**
     * Tipi delle uscite su cui passa la musica: da Android 13 quelle a cui è instradato l'audio
     * multimediale, altrimenti (o se la lista è vuota) tutte le uscite presenti.
     */
    private fun mediaOutputTypes(): List<Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val routed = audio.getAudioDevicesForAttributes(MEDIA_ATTRIBUTES)
            if (routed.isNotEmpty()) return routed.map { it.type }
        }
        return audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
    }

    /**
     * Uscite a cui è instradato l'audio multimediale (Piano N° 10): solo da Android 13, altrimenti
     * (o in caso di errore) vuoto e decide l'ultima collegata ([DeviceProfiles.activeKey]).
     */
    private fun routedOutputs(): List<RoutedOutput> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return emptyList()
        return try {
            audio.getAudioDevicesForAttributes(MEDIA_ATTRIBUTES).map { RoutedOutput(it.type, it.address.orEmpty()) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Dispositivo attivo per il tipo d'uscita [kind] (chiave solo in memoria, mai nel registro). */
    override fun activeOutputKey(kind: OutputKind, lastConnected: DeviceKey?): DeviceKey? =
        DeviceProfiles.activeKey(kind, routedOutputs(), outputDevices(), Build.VERSION.SDK_INT, lastConnected)

    /** Chiave di un'uscita collegata o rimossa (null per altoparlante, SCO e simili). */
    fun deviceKeyOf(device: OutputDevice): DeviceKey? =
        DeviceProfiles.keyOf(device, Build.VERSION.SDK_INT, DeviceProfiles.builtinName(outputDevices()))

    /** true se il telefono è in modalità auto (Android Auto o simili). */
    fun isCarMode(): Boolean =
        context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_CAR

    /** Tipo dell'uscita attuale: Bluetooth, cablata, auto o altoparlante. */
    override fun currentOutputKind(): OutputKind =
        OutputPolicy.currentKind(mediaOutputTypes(), Build.VERSION.SDK_INT, isCarMode())

    /** Avvisa quando si collegano o scollegano uscite audio (solo uscite, nessun permesso). */
    fun registerOutputCallback(
        handler: Handler,
        onAdded: (List<OutputDevice>) -> Unit,
        onRemoved: (List<OutputDevice>) -> Unit,
    ): AudioDeviceCallback {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                val outputs = addedDevices.filter { it.isSink }.map { it.toOutputDevice() }
                if (outputs.isNotEmpty()) onAdded(outputs)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                val outputs = removedDevices.filter { it.isSink }.map { it.toOutputDevice() }
                if (outputs.isNotEmpty()) onRemoved(outputs)
            }
        }
        audio.registerAudioDeviceCallback(callback, handler)
        return callback
    }

    fun unregisterOutputCallback(callback: AudioDeviceCallback) {
        audio.unregisterAudioDeviceCallback(callback)
    }

    // ---------- Pausa dell'utente ----------

    private var watchedController: MediaController? = null
    private var watchedCallback: MediaController.Callback? = null

    /** Ultimo ascolto richiesto da [watchSession] e listener dei cambi di sessione attiva (Piano N° 15). */
    private var watchedOnState: ((state: Int, attached: Boolean, errorMessage: CharSequence?) -> Unit)? = null
    private var watchedHandler: Handler? = null
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null

    /** Pacchetto della sessione seguita: lasciandolo, l'ultimo brano visto non è più aggiornato (N° 22). */
    private var watchedPkg: String? = null

    /** Ultimo brano PLAYING/PAUSED della sessione seguita (Piano N° 22), solo in memoria. */
    private var lastTrack: SavedTrack? = null

    /** Ultimo brano visto in PAUSED: non lo sovrascrive il PLAYING di una ripresa (Piano N° 22). */
    private var pausedTrack: SavedTrack? = null
    private var lastTrackFollowed = true

    /**
     * Generazione diagnostica corrente, allineata dal servizio: se cambia
     * («Azzera metodi ricordati e registro») l'ultimo brano visto non vale più.
     */
    var trackDiagGeneration: Int = 0
        set(value) {
            if (field != value) {
                field = value
                clearLastTrack()
            }
        }

    /**
     * Brano di [pkg] per il confronto della ripresa (Piano N° 22, [TrackCheck]): guardie
     * `HAS_MEDIA_LISTENER` e accesso alle notifiche prima di qualunque lettura, così nella
     * standard e nella completa senza accesso non si legge nulla. Preferita la sessione
     * seguita se è di [pkg], poi PLAYING locale, PLAYING, PAUSED locale, PAUSED, altri stati.
     * Metadata letti solo qui: titolo (o display title), artista (o album artist), durata.
     * Titolo e artista restano in memoria: mai su disco, in log, registro, stato o notifica.
     * Qualsiasi eccezione = null.
     */
    fun trackSnapshot(pkg: String): TrackInfo? = trackRead(pkg)?.second

    /** La sessione dell'app [pkg] è in riproduzione (solo completa con accesso). */
    fun isSessionPlaying(pkg: String): Boolean = trackRead(pkg)?.first == PlaybackState.STATE_PLAYING

    /** Stato della sessione scelta e brano letto; null senza sessione o accesso. */
    private fun trackRead(pkg: String): Pair<Int, TrackInfo>? {
        if (!BuildConfig.HAS_MEDIA_LISTENER || !hasNotificationAccess()) return null
        return try {
            val candidates = activeControllers().filter { it.packageName == pkg }
            val chosen = watchedController?.takeIf { it.packageName == pkg }
                ?: candidates.minByOrNull { trackRank(it) } ?: return null
            trackInfoOf(chosen)
        } catch (_: Exception) {
            null
        }
    }

    /** Grado di preferenza di una sessione: più basso = preferita. */
    private fun trackRank(controller: MediaController): Int {
        val state = try {
            controller.playbackState?.state
        } catch (_: Exception) {
            null
        }
        val local = try {
            controller.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
        } catch (_: Exception) {
            false
        }
        return when {
            state == PlaybackState.STATE_PLAYING && local -> 0
            state == PlaybackState.STATE_PLAYING -> 1
            state == PlaybackState.STATE_PAUSED && local -> 2
            state == PlaybackState.STATE_PAUSED -> 3
            else -> 4
        }
    }

    /** Stato e brano da un controller già scelto; campi illeggibili = assenti. */
    private fun trackInfoOf(controller: MediaController): Pair<Int, TrackInfo> {
        val state = try {
            controller.playbackState
        } catch (_: Exception) {
            null
        }
        val metadata = try {
            controller.metadata
        } catch (_: Exception) {
            null
        }
        fun text(key: String): String? = try {
            metadata?.getText(key)?.toString()
        } catch (_: Exception) {
            null
        }
        val title = text(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
            ?: text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = text(MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
            ?: text(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        val duration = try {
            if (metadata?.containsKey(MediaMetadata.METADATA_KEY_DURATION) == true) {
                metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0 }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
        val code = state?.state ?: PlaybackState.STATE_NONE
        val position = TrackCheck.positionAt(
            rawMs = state?.position,
            updatedAtMs = state?.lastPositionUpdateTime ?: 0L,
            nowMs = SystemClock.elapsedRealtime(),
            speed = state?.playbackSpeed ?: 0f,
            playing = code == PlaybackState.STATE_PLAYING,
        )
        return code to TrackInfo(title, artist, position, duration)
    }

    /**
     * Aggiorna l'ultimo brano visto dalla sessione seguita (solo PLAYING o
     * PAUSED, mai STOPPED/NONE/ERROR): sola lettura, nessun trigger.
     * Guardie come [trackSnapshot]: senza completa e accesso non si legge nulla.
     */
    private fun updateLastTrack(pkg: String) {
        val (state, info) = try {
            trackRead(pkg)
        } catch (_: Exception) {
            null
        } ?: return
        if (state != PlaybackState.STATE_PLAYING && state != PlaybackState.STATE_PAUSED) return
        val saved = SavedTrack(info, pkg, SystemClock.elapsedRealtime(), trackDiagGeneration, state == PlaybackState.STATE_PAUSED)
        lastTrack = saved
        if (saved.paused) pausedTrack = saved
        lastTrackFollowed = true
    }

    /** Azzera l'ultimo brano visto: «Ferma», distruzione, revoca accesso. */
    fun clearLastTrack() {
        lastTrack = null
        pausedTrack = null
    }

    /**
     * Brano di confronto del tentativo ([TrackCheck.chooseBaseline]): l'ultimo visto valido
     * (salvato alla pausa), altrimenti quello letto prima del tentativo.
     */
    fun trackBaseline(pkg: String, pre: TrackInfo?, diagGeneration: Int): TrackBaseline? {
        trackDiagGeneration = diagGeneration
        return TrackCheck.chooseBaseline(
            pre, pausedTrack, lastTrack, lastTrackFollowed, pkg, SystemClock.elapsedRealtime(), diagGeneration,
        )
    }

    /**
     * Messaggio d'errore della sessione dell'app scelta (Piano N° 41), già sanificato e troncato
     * ([SessionErrorPolicy.messageFor]): si legge solo dal controller di [pkg] in STATE_ERROR,
     * mai dalle altre sessioni. null se non c'è sessione, non è in errore o il messaggio è vuoto.
     */
    fun selectedSessionErrorMessage(pkg: String?): String? {
        if (pkg.isNullOrBlank()) return null
        val state = activeControllers().firstOrNull { it.packageName == pkg }?.playbackState ?: return null
        return SessionErrorPolicy.messageFor(pkg, pkg, state.state, state.errorMessage)
    }

    /**
     * Versione completa (accesso alle notifiche): segue lo stato della sessione dell'app [pkg]
     * e passa a [onState] i `PlaybackState.STATE_*` e l'`errorMessage` grezzo della stessa
     * sessione (sanificato da chi lo mostra, Piano N° 41). Senza accesso non trova sessioni.
     */
    fun watchSession(
        pkg: String?,
        handler: Handler,
        onState: (state: Int, attached: Boolean, errorMessage: CharSequence?) -> Unit,
    ) {
        watchedOnState = onState
        watchedHandler = handler
        listenToActiveSessions(handler)
        // Cambio dell'app seguita: l'ultimo brano resta, ma lasciando il suo pacchetto non è più aggiornato.
        if (pkg != watchedPkg) {
            if (watchedPkg == lastTrack?.pkg) lastTrackFollowed = false
            watchedPkg = pkg
        }
        val controller = pkg?.let { p -> activeControllers().firstOrNull { it.packageName == p } }
        if (controller == null) {
            unwatchSession()
            return
        }
        if (watchedController?.sessionToken == controller.sessionToken) return
        unwatchSession()
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                // Diagnostica N° 22: sola istantanea dell'ultimo brano, nessun
                // trigger; la semantica di onState (errore N° 41 compreso) è intatta.
                if (state != null) pkg?.let(::updateLastTrack)
                state?.let { onState(it.state, false, it.errorMessage) }
            }

            override fun onMetadataChanged(metadata: MediaMetadata?) {
                // Solo istantanea per l'ultimo brano visto: nessun controllo anticipato.
                pkg?.let(::updateLastTrack)
            }

            override fun onSessionDestroyed() {
                unwatchSession()
                // Sessione sparita (Piano N° 15): per il servizio è come NONE.
                onState(PlaybackState.STATE_NONE, false, null)
            }
        }
        controller.registerCallback(callback, handler)
        watchedController = controller
        watchedCallback = callback
        // Aggancio: ultimo brano visto dallo stato attuale (se PLAYING/PAUSED).
        pkg?.let(::updateLastTrack)
        // Stato attuale subito: una sessione che suona già quando viene agganciata è «vista suonare».
        // attached = true: sessione (o app seguita) appena cambiata.
        controller.playbackState?.let { onState(it.state, true, it.errorMessage) }
    }

    /** true se c'è una sessione agganciata (versione completa): allora la pausa la riconosce solo lei. */
    fun hasWatchedSession(): Boolean = watchedController != null

    /** true se la sessione agganciata sta suonando (Piano N° 15: intervallo allungato). */
    fun watchedSessionPlaying(): Boolean = watchedController?.playbackState?.state == PlaybackState.STATE_PLAYING

    /**
     * Piano N° 15: una sessione nuova, cambiata o sparita ri-aggancia l'app seguita senza aspettare il
     * timer. Registrato una volta sola; accesso alle notifiche revocato = nessun ascolto.
     */
    private fun listenToActiveSessions(handler: Handler) {
        if (sessionsListener != null || !hasNotificationAccess()) return
        val listener = MediaSessionManager.OnActiveSessionsChangedListener {
            val onState = watchedOnState ?: return@OnActiveSessionsChangedListener
            val handlerNow = watchedHandler ?: return@OnActiveSessionsChangedListener
            if (!hasNotificationAccess()) return@OnActiveSessionsChangedListener
            val hadSession = watchedController != null
            watchSession(watchedPkg, handlerNow, onState)
            if (hadSession && watchedController == null) onState(PlaybackState.STATE_NONE, false, null)
        }
        try {
            sessionManager.addOnActiveSessionsChangedListener(listener, listenerComponent, handler)
            sessionsListener = listener
        } catch (_: SecurityException) {
        }
    }

    /** Tolto l'ascolto delle sessioni attive e la sessione agganciata (servizio distrutto). */
    fun stopWatchingSessions() {
        sessionsListener?.let { sessionManager.removeOnActiveSessionsChangedListener(it) }
        sessionsListener = null
        watchedOnState = null
        watchedHandler = null
        unwatchSession()
    }

    fun unwatchSession() {
        val controller = watchedController
        val callback = watchedCallback
        if (controller != null && callback != null) controller.unregisterCallback(callback)
        watchedController = null
        watchedCallback = null
    }

    /** Avvisa quando cambia la riproduzione audio di una qualsiasi app (nessun permesso, API 26). */
    fun registerPlaybackCallback(
        handler: Handler,
        onChange: (relevantPlaybackChanged: Boolean) -> Unit,
    ): AudioManager.AudioPlaybackCallback {
        playbackUsages = activePlaybackUsages()
        val callback = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
                val wasRelevant = hasMediaOrGamePlayback()
                playbackUsages = configs.orEmpty()
                    .map { it.audioAttributes.usage }
                    .toSet()
                onChange(wasRelevant != hasMediaOrGamePlayback())
            }
        }
        audio.registerAudioPlaybackCallback(callback, handler)
        return callback
    }

    /**
     * Solo standard: audio di media o giochi che suona davvero (flusso musica attivo). Un player in
     * pausa resta tra le configurazioni attive, quindi senza flusso attivo è sempre false
     * ([PlaybackUsagePolicy]); la completa usa le sessioni.
     */
    fun hasMediaOrGamePlayback(): Boolean =
        PlaybackUsagePolicy.isMediaOrGameAudio(
            PlaybackUsagePolicy.hasMediaOrGameUsage(playbackUsages, standardFlavor = !BuildConfig.HAS_MEDIA_LISTENER),
            audio.isMusicActive,
        )

    private fun activePlaybackUsages(): Set<Int> =
        audio.activePlaybackConfigurations.map { it.audioAttributes.usage }.toSet()

    fun unregisterPlaybackCallback(callback: AudioManager.AudioPlaybackCallback) {
        audio.unregisterAudioPlaybackCallback(callback)
    }

    fun isScreenOn(): Boolean = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true

    /**
     * Schermo interattivo fail-closed (Piano N° 40): PowerManager assente o
     * lettura fallita = spento. Diverso da [isScreenOn], il cui default
     * permissivo serve ad altri percorsi e qui non si riusa: armare o
     * inviare la Home richiede la prova che lo schermo è acceso.
     */
    fun isInteractiveFailClosed(): Boolean = try {
        context.getSystemService(PowerManager::class.java)?.isInteractive ?: false
    } catch (_: Exception) {
        false
    }

    /**
     * Telefono bloccato (Piano N° 40), fail-closed: KeyguardManager assente
     * o lettura fallita = bloccato. Solo lettura, nessun tentativo di
     * sblocco o di aggirare l'autenticazione.
     */
    fun isKeyguardLocked(): Boolean = try {
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked ?: true
    } catch (_: Exception) {
        true
    }

    /**
     * AlwaysMu in primo piano (Piano N° 40): importance del proprio processo
     * a [ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND] (con
     * il solo servizio in primo piano vale IMPORTANCE_FOREGROUND_SERVICE,
     * che non conta). Fail-closed: ActivityManager assente, elenco assente,
     * processo non trovato o lettura fallita = in primo piano, così la Home
     * non interrompe chi sta usando AlwaysMu.
     */
    fun isOwnAppForeground(): Boolean = try {
        val processes = context.getSystemService(ActivityManager::class.java)
            ?.runningAppProcesses
        val own = processes?.firstOrNull { it.pid == Process.myPid() }
        own == null ||
            own.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    } catch (_: Exception) {
        true
    }

    // ---------- Volume ----------

    override fun applyVolume(percent: Int): Boolean =
        applyVolumeIndex(VolumeMath.indexFor(percent, maxVolumeIndex()))

    /**
     * Imposta direttamente un indice del flusso musica (passi della salita
     * graduale, Piano N° 28), limitato a 0..massimo. false se Android rifiuta
     * (es. modalità «Non disturbare»).
     */
    override fun applyVolumeIndex(index: Int): Boolean {
        val target = index.coerceIn(0, maxVolumeIndex())
        return try {
            if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) != target) {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            }
            true
        } catch (e: SecurityException) {
            // Es. modalità "Non disturbare" attiva
            false
        }
    }

    /** Indice massimo del flusso musica. */
    override fun maxVolumeIndex(): Int = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    /**
     * Piano N° 53: stessa percentuale sul flusso della chiamata (STREAM_VOICE_CALL), tra il suo
     * minimo (da API 28, altrimenti 1) e il suo massimo. false se il volume è fisso, il massimo non è valido
     * o il sistema rifiuta (es. «Non disturbare»).
     */
    fun applyVoiceCallVolume(percent: Int): Boolean = try {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
        val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            audio.getStreamMinVolume(AudioManager.STREAM_VOICE_CALL)
        } else {
            1
        }
        val index = VolumeMath.voiceCallIndex(isVolumeFixed(), percent, min, max)
        if (index != null) audio.setStreamVolume(AudioManager.STREAM_VOICE_CALL, index, 0)
        index != null
    } catch (e: SecurityException) {
        false
    }

    fun currentVolumePercent(): Int {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return VolumeMath.percentFor(audio.getStreamVolume(AudioManager.STREAM_MUSIC), max)
    }

    override fun currentVolumeIndex(): Int = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    override fun volumeIndexFor(percent: Int): Int =
        VolumeMath.indexFor(percent, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC))

    /**
     * Volume fisso (Piano N° 11): su alcuni dispositivi (es. uscita HDMI o auto) Android
     * non lascia cambiare il volume del flusso musica; va mostrato nello stato invece di
     * riprovare a imporlo.
     */
    override fun isVolumeFixed(): Boolean = audio.isVolumeFixed

    // ---------- Avvio riproduzione ----------

    /** Play tramite la sessione multimediale dell'app (richiede accesso alle notifiche). */
    fun playViaSession(pkg: String): Boolean {
        val controller = activeControllers().firstOrNull { it.packageName == pkg } ?: return false
        controller.transportControls.play()
        return true
    }

    /** Invia il tasto PLAY direttamente al MediaButtonReceiver esportato dell'app scelta. */
    fun playViaMediaButton(pkg: String): Boolean = mediaButtonToApp(pkg, MediaKeys.PLAY)

    /**
     * Metodi di play possibili ora per [pkg]: il tasto di sistema c'è sempre. Il Play
     * dalla notifica (Piano N° 12) c'è solo nella completa, con l'accesso alle notifiche
     * concesso e un unico pulsante Play sicuro ora ([NotificationPlayPolicy]); nella
     * standard non è mai disponibile e le notifiche non si guardano.
     */
    fun availablePlayMethods(pkg: String): Set<PlayMethod> = buildSet {
        if (hasSession(pkg)) add(PlayMethod.SESSION)
        if (BuildConfig.HAS_MEDIA_LISTENER && hasNotificationAccess() && hasNotificationPlayCandidate(pkg)) {
            add(PlayMethod.NOTIFICATION)
        }
        if (appButtonReceiver(pkg) != null) add(PlayMethod.APP_BUTTON)
        add(PlayMethod.SYSTEM_KEY)
    }

    /** Un PLAY (mai PLAY_PAUSE) con il metodo scelto; false se il metodo non è più possibile. */
    fun sendPlay(pkg: String, method: PlayMethod): Boolean = when (method) {
        PlayMethod.SESSION -> playViaSession(pkg)
        PlayMethod.NOTIFICATION -> playViaNotification(pkg)
        PlayMethod.APP_BUTTON -> playViaMediaButton(pkg)
        PlayMethod.SYSTEM_KEY -> {
            dispatchSystemPlay()
            true
        }
    }

    /** true se ora c'è un unico pulsante Play sicuro sulle notifiche di [pkg]. */
    private fun hasNotificationPlayCandidate(pkg: String): Boolean {
        val mapped = mappedNotifications(pkg)
        return NotificationPlayPolicy.pickActionIndex(mapped.map { it.second }, pkg) != null
    }

    /**
     * Preme Play sulla notifica di [pkg] (Piano N° 12): ri-scansiona e
     * ri-classifica subito prima dell'invio, così un pulsante sparito o diventato
     * ambiguo non si preme. Invia il PendingIntent del pulsante senza fill-in;
     * qualsiasi eccezione all'invio (annullato, rifiutato da Android o altro) =
     * false. Guardia finale dopo la ri-classificazione, immediatamente prima
     * dell'invio: mai in chiamata e solo a musica ferma, ricontrollati ora perché
     * la scansione può aver richiesto tempo. Mai titolo o icona in log o registro.
     */
    fun playViaNotification(pkg: String): Boolean {
        if (!BuildConfig.HAS_MEDIA_LISTENER || !hasNotificationAccess()) return false
        val mapped = mappedNotifications(pkg)
        val (notificationIndex, actionIndex) =
            NotificationPlayPolicy.pickActionIndex(mapped.map { it.second }, pkg) ?: return false
        val action = mapped.getOrNull(notificationIndex)?.first?.notification?.actions
            ?.getOrNull(actionIndex) ?: return false
        val intent = action.actionIntent ?: return false
        if (isInCall() || playbackPhase() != PlaybackPhase.STOPPED) return false
        return try {
            intent.send()
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Notifiche di [pkg] ridotte a candidati per [NotificationPlayPolicy]: prima il
     * filtro per pacchetto esatto, poi si guardano solo i pulsanti di quelle. Mai
     * titolo o testo della notifica, mai i suoi intent di contenuto, cancellazione
     * o schermo intero. Fail-closed: qualsiasi eccezione nella mappatura (risorse
     * dell'app, snapshot, pulsanti, nome icona) restituisce la lista vuota, così
     * nessun candidato risulta premibile.
     */
    private fun mappedNotifications(
        pkg: String,
    ): List<Pair<StatusBarNotification, NotificationCandidate>> = try {
        val resources = context.packageManager.getResourcesForApplication(pkg)
        MediaListenerService.activeNotificationsSnapshot()
            .filter { it.packageName == pkg }
            .map { sbn ->
                val notification = sbn.notification
                sbn to NotificationCandidate(
                    pkg = sbn.packageName,
                    isMedia = isMediaNotification(notification),
                    actions = notification.actions.orEmpty().map { action ->
                        NotificationActionCandidate(
                            title = action.title?.toString(),
                            iconName = notificationActionIconName(action, resources),
                            hasIntent = action.actionIntent != null,
                            creatorMatches = action.actionIntent?.creatorPackage == pkg,
                            hasRemoteInput = !action.remoteInputs.isNullOrEmpty(),
                        )
                    },
                )
            }
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * Notifica multimediale: sessione multimediale negli extra, stile MediaStyle o
     * DecoratedMediaCustomViewStyle (framework o androidx) o categoria transport.
     */
    private fun isMediaNotification(notification: Notification): Boolean {
        if (notification.category == Notification.CATEGORY_TRANSPORT) return true
        val extras = notification.extras ?: return false
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return true
        return extras.getString(Notification.EXTRA_TEMPLATE) in MEDIA_TEMPLATES
    }

    /**
     * Nome della risorsa icona del pulsante nelle risorse di [pkg]; icona assente
     * = null. Un nome non risolvibile lancia: lo raccoglie il fail-closed di
     * [mappedNotifications], che in quel caso non offre nessun candidato.
     */
    @Suppress("DEPRECATION") // Notification.Action.icon: l'unico id risorsa disponibile.
    private fun notificationActionIconName(
        action: Notification.Action,
        resources: android.content.res.Resources,
    ): String? {
        if (action.icon == 0) return null
        return resources.getResourceEntryName(action.icon)
    }

    /**
     * Tasto di riserva PLAY_PAUSE (Piano N° 49), una volta: alla sessione dell'app (completa),
     * altrimenti al ricevitore esportato, altrimenti tasto di sistema. Mai dalla
     * notifica (Piano N° 12: di lì solo Play). Restituisce il metodo usato.
     */
    fun sendPlayPause(pkg: String): PlayMethod {
        val controller = activeControllers().firstOrNull { it.packageName == pkg }
        if (controller != null) {
            val down = SystemClock.uptimeMillis()
            controller.dispatchMediaButtonEvent(KeyEvent(down, down, KeyEvent.ACTION_DOWN, MediaKeys.PLAY_PAUSE, 0))
            keyHandler.postDelayed({
                controller.dispatchMediaButtonEvent(
                    KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, MediaKeys.PLAY_PAUSE, 0)
                )
            }, MediaKeys.UP_DELAY_MS)
            return PlayMethod.SESSION
        }
        if (mediaButtonToApp(pkg, MediaKeys.PLAY_PAUSE)) return PlayMethod.APP_BUTTON
        dispatchSystemKey(MediaKeys.PLAY_PAUSE)
        return PlayMethod.SYSTEM_KEY
    }

    /**
     * Ricevitore MEDIA_BUTTON dell'app esportato e senza permesso (Piano N° 35); null se non c'è
     * (Tidal: non esportato; Apple Music: solo sul servizio).
     */
    fun appButtonReceiver(pkg: String): ComponentName? {
        val probe = Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg)
        val receivers = context.packageManager.queryBroadcastReceivers(probe, 0).mapNotNull { r ->
            r.activityInfo?.let { ReceiverCandidate(it.packageName, it.name, it.exported, it.permission) }
        }
        return ReceiverPicker.pick(receivers, pkg)?.let { ComponentName(it.pkg, it.className) }
    }

    /** Invia un tasto multimediale al MediaButtonReceiver esportato dell'app; false se non c'è. */
    private fun mediaButtonToApp(pkg: String, keyCode: Int): Boolean {
        val component = appButtonReceiver(pkg) ?: return false
        sendKeyToComponent(component, keyCode)
        return true
    }

    /**
     * DOWN subito e UP dopo [MediaKeys.UP_DELAY_MS] con lo stesso istante di pressione, inviati
     * «ordered» e in primo piano (come Bluetooth Music Launcher), anche ad app ferme.
     */
    private fun sendKeyToComponent(component: ComponentName, keyCode: Int) {
        val down = SystemClock.uptimeMillis()
        sendKeyIntent(component, KeyEvent(down, down, KeyEvent.ACTION_DOWN, keyCode, 0))
        keyHandler.postDelayed({
            sendKeyIntent(component, KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0))
        }, MediaKeys.UP_DELAY_MS)
    }

    private fun sendKeyIntent(component: ComponentName, event: KeyEvent) {
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON)
            .setComponent(component)
            .putExtra(Intent.EXTRA_KEY_EVENT, event)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND or Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
        context.sendOrderedBroadcast(intent, null)
    }

    /** Tasto PLAY "di sistema": va all'ultima app multimediale attiva. */
    fun dispatchSystemPlay() = dispatchSystemKey(MediaKeys.PLAY)

    /** Tasto multimediale "di sistema": DOWN subito, UP dopo [MediaKeys.UP_DELAY_MS]. */
    private fun dispatchSystemKey(keyCode: Int) {
        val down = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(down, down, KeyEvent.ACTION_DOWN, keyCode, 0))
        keyHandler.postDelayed({
            audio.dispatchMediaKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0))
        }, MediaKeys.UP_DELAY_MS)
    }

    // ---------- Pausa ----------

    /**
     * Mette in pausa (mai PLAY_PAUSE, che la farebbe ripartire se è già ferma):
     * sessione locale che sta suonando (versione completa; non Cast/Spotify Connect),
     * altrimenti tasto PAUSE all'app e di sistema.
     */
    fun pausePlayback(pkg: String?) {
        val playing = activeControllers().firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING &&
                it.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL
        }
        if (playing != null) {
            playing.transportControls.pause()
            return
        }
        // Tasto all'app solo se è già aperta: altrimenti il suo MediaButtonReceiver potrebbe avviarla.
        if (pkg != null && hasSession(pkg)) mediaButtonToApp(pkg, MediaKeys.PAUSE)
        dispatchSystemKey(MediaKeys.PAUSE)
    }

    // ---------- Ripresa senza aprire l'app (Piano N° 8 e 50) ----------

    /** Collegamento della ripresa in corso o tenuto aperto dopo il comando (al massimo uno). */
    private class ResumeLink(val target: BrowserTarget, val startedAt: Long, val onKeptClosed: () -> Unit) {
        var browser: MediaBrowser? = null
        var controller: MediaController? = null
        /** Esito già dato: i callback successivi non fanno nulla. */
        var done = false
    }

    private var resume: ResumeLink? = null

    /**
     * Servizi esportati e senza permesso dell'app [pkg] per le azioni classica e Media3
     * ([BrowserPicker]); visibili grazie alle `<queries>` del manifest.
     */
    fun browserTargets(pkg: String): List<BrowserTarget> {
        val pm = context.packageManager
        val candidates = BrowserPicker.ACTIONS.flatMap { action ->
            val found = try {
                pm.queryIntentServices(Intent(action).setPackage(pkg), 0)
            } catch (e: Exception) {
                emptyList()
            }
            found.mapNotNull { r ->
                r.serviceInfo?.let { BrowserCandidate(it.packageName, it.name, it.exported, it.permission, action) }
            }
        }
        return BrowserPicker.pick(candidates, pkg)
    }

    /**
     * Collegamento al servizio [target] con EXTRA_RECENT (come System UI per la ripresa da Android 11).
     * Al collegamento [decide] (senza effetti) sceglie: `prepare()` + `play()`, nessun comando o
     * chiusura. Senza risposta entro [timeoutMs] → TIMEOUT. [onResult] arriva SEMPRE con un post su
     * [keyHandler], mai dentro questa chiamata o un callback. Dopo PLAY_SENT e NO_PLAY_NEEDED il
     * collegamento resta aperto fino a [closeBrowser], al massimo [BrowserResume.HOLD_MAX_MS].
     * [onKeptClosed] arriva (con un post) quando un collegamento tenuto si chiude qui dentro: tetto,
     * sospensione o nuovo collegamento; la chiusura chiesta con [closeBrowser] la gestisce chi la chiede.
     */
    fun resumeViaBrowser(
        target: BrowserTarget,
        timeoutMs: Long,
        decide: () -> ConnectDecision,
        onResult: (BrowserOutcome, Long) -> Unit,
        onKeptClosed: () -> Unit = {},
    ) {
        closeKeptHere()
        val link = ResumeLink(target, SystemClock.elapsedRealtime(), onKeptClosed)
        resume = link
        val callback = object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                onBrowserConnected(link, decide, onResult)
            }

            override fun onConnectionFailed() {
                if (!link.done && resume === link) finishResume(link, BrowserOutcome.REFUSED, true, onResult)
            }

            override fun onConnectionSuspended() {
                if (resume !== link) return
                // Anche durante il collegamento (processo dell'app morto prima della risposta): LOST.
                if (!link.done) finishResume(link, BrowserOutcome.LOST, true, onResult) else closeKeptHere()
            }
        }
        try {
            val hints = Bundle().apply { putBoolean(MediaBrowserService.BrowserRoot.EXTRA_RECENT, true) }
            val browser = MediaBrowser(context, ComponentName(target.pkg, target.className), callback, hints)
            link.browser = browser
            HandlerCompat.postDelayed(keyHandler, {
                if (!link.done && resume === link) finishResume(link, BrowserOutcome.TIMEOUT, true, onResult)
            }, RESUME_TOKEN, timeoutMs)
            browser.connect()
        } catch (e: Exception) {
            if (!link.done) finishResume(link, BrowserOutcome.ERROR, true, onResult)
        }
    }

    private fun onBrowserConnected(link: ResumeLink, decide: () -> ConnectDecision, onResult: (BrowserOutcome, Long) -> Unit) {
        if (link.done || resume !== link) return
        // Niente più timeout.
        keyHandler.removeCallbacksAndMessages(RESUME_TOKEN)
        val controller = try {
            link.browser?.sessionToken?.let { MediaController(context, it) }
        } catch (e: Exception) {
            null
        }
        if (controller == null) {
            finishResume(link, BrowserOutcome.ERROR, true, onResult)
            return
        }
        link.controller = controller
        // Una decisione che lancia un'eccezione non deve lasciare il collegamento a metà.
        when (runCatching(decide).getOrDefault(ConnectDecision.CLOSE)) {
            ConnectDecision.PLAY -> {
                try {
                    controller.transportControls.prepare()
                    controller.transportControls.play()
                } catch (e: Exception) {
                    finishResume(link, BrowserOutcome.ERROR, true, onResult)
                    return
                }
                finishResume(link, BrowserOutcome.PLAY_SENT, false, onResult)
            }
            ConnectDecision.SKIP_PLAY -> finishResume(link, BrowserOutcome.NO_PLAY_NEEDED, false, onResult)
            ConnectDecision.CLOSE -> {
                finishResume(link, BrowserOutcome.CANCELLED, true, onResult)
                return
            }
        }
        // Tenuto aperto per la verifica: tetto di sicurezza.
        val left = (BrowserResume.HOLD_MAX_MS - (SystemClock.elapsedRealtime() - link.startedAt)).coerceAtLeast(0L)
        HandlerCompat.postDelayed(keyHandler, { if (resume === link) closeKeptHere() }, RESUME_TOKEN, left)
    }

    /** Chiusura decisa qui dentro: se il collegamento era tenuto, il servizio lo sa ([ResumeLink.onKeptClosed]). */
    private fun closeKeptHere() {
        val link = resume ?: return
        if (closeBrowser()) keyHandler.post { link.onKeptClosed() }
    }

    private fun finishResume(link: ResumeLink, outcome: BrowserOutcome, close: Boolean, onResult: (BrowserOutcome, Long) -> Unit) {
        link.done = true
        if (close && resume === link) closeBrowser()
        val elapsed = SystemClock.elapsedRealtime() - link.startedAt
        keyHandler.post { onResult(outcome, elapsed) }
    }

    /**
     * Chiude il collegamento della ripresa (idempotente). true se era collegato e tenuto aperto dopo
     * il comando o con la musica in partenza: l'app potrebbe fermare la musica alla disconnessione.
     */
    fun closeBrowser(): Boolean {
        keyHandler.removeCallbacksAndMessages(RESUME_TOKEN)
        val link = resume ?: return false
        resume = null
        link.done = true
        try {
            link.browser?.disconnect()
        } catch (e: Exception) {
        }
        return link.controller != null
    }

    /**
     * Attività dell'app che gestisce il play-from-search (Piano N° 13, [PlayFromSearchPolicy]):
     * la prima esportata e senza permesso richiesto; null se l'app non lo dichiara o se la
     * richiesta a PackageManager fallisce.
     */
    fun playFromSearchTarget(pkg: String): ComponentName? {
        val probe = Intent(PlayFromSearchPolicy.ACTION).setPackage(pkg)
        val candidates = try {
            context.packageManager.queryIntentActivities(probe, 0).mapNotNull { r ->
                r.activityInfo?.let { ReceiverCandidate(it.packageName, it.name, it.exported, it.permission) }
            }
        } catch (e: Exception) {
            return null
        }
        return PlayFromSearchPolicy.pickTarget(candidates, pkg)?.let { ComponentName(it.pkg, it.className) }
    }

    /** C'è una sessione multimediale di [pkg] (solo con l'accesso alle notifiche). */
    fun hasSessionFor(pkg: String): Boolean = try {
        activeControllers().any { it.packageName == pkg }
    } catch (_: Exception) {
        false
    }

    /** Azioni dichiarate dalla sessione di [pkg] (`PlaybackState.actions`); null se assente. */
    fun sessionActions(pkg: String): Long? = try {
        activeControllers().firstOrNull { it.packageName == pkg }?.playbackState?.actions
    } catch (_: Exception) {
        null
    }

    /**
     * Ricerca vuota tramite la sessione (Piano N° 13, versione completa):
     * `transportControls.playFromSearch("", null)` sulla sessione di [pkg]. Non apre l'app.
     * false se non c'è una sessione o se la chiamata fallisce.
     */
    fun playFromSearchViaSession(pkg: String): Boolean = try {
        val controller = activeControllers().firstOrNull { it.packageName == pkg }
        if (controller == null) {
            false
        } else {
            controller.transportControls.playFromSearch(PlayFromSearchPolicy.QUERY, null)
            true
        }
    } catch (_: Exception) {
        false
    }

    /**
     * Chiede all'app di suonare con una ricerca vuota (Piano N° 13): intent con `setPackage(pkg)`
     * e componente esplicito [playFromSearchTarget], query vuota. Può aprire l'app in primo piano: da background serve
     * «Mostra sopra altre app» (lo controlla il servizio). false se non c'è un'attività adatta
     * o se Android rifiuta l'intent.
     */
    fun playFromSearch(pkg: String): Boolean {
        val target = playFromSearchTarget(pkg) ?: return false
        val spec = PlayFromSearchPolicy.intentSpec(pkg, target.packageName, target.className) ?: return false
        val intent = Intent(spec.action)
            .setPackage(spec.pkg)
            .setComponent(ComponentName(spec.pkg, spec.className))
            .putExtra(SearchManager.QUERY, spec.query)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Stesso invio dell'apertura (Piano N° 23); il cancello overlay resta nel servizio.
        return startActivityWithBalOptIn(intent, REQ_LAUNCH) != LaunchDispatch.FAILED
    }

    // ---------- App comandabili (Piano N° 42) ----------

    /**
     * Evidenze fresche di comandabilità per l'annotazione nel dialogo di
     * scelta app e nella prima configurazione ([CommandableAppsPolicy]):
     * servizi multimediali, ricevitori MEDIA_BUTTON, attività
     * play-from-search e app del launcher, tutti già visibili grazie alle
     * `<queries>` del manifest (nessuna query e nessun permesso nuovi).
     * Nessuna cache, né in memoria né persistente: ogni apertura del
     * dialogo richiede a PackageManager, così un'app appena installata o
     * rimossa si vede subito. Una query fallita vale come nessuna
     * evidenza di quel tipo (annotazione assente, mai un blocco).
     */
    fun commandableEvidence(): CommandableEvidence {
        val pm = context.packageManager
        val browserCandidates = BrowserPicker.ACTIONS.flatMap { action ->
            val found = try {
                pm.queryIntentServices(Intent(action), 0)
            } catch (e: Exception) {
                emptyList()
            }
            found.mapNotNull { r ->
                r.serviceInfo?.let { BrowserCandidate(it.packageName, it.name, it.exported, it.permission, action) }
            }
        }
        val mediaButtonCandidates = try {
            pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0).mapNotNull { r ->
                r.activityInfo?.let { ReceiverCandidate(it.packageName, it.name, it.exported, it.permission) }
            }
        } catch (e: Exception) {
            emptyList()
        }
        val playFromSearchCandidates = try {
            pm.queryIntentActivities(Intent(PlayFromSearchPolicy.ACTION), 0).mapNotNull { r ->
                r.activityInfo?.let { ReceiverCandidate(it.packageName, it.name, it.exported, it.permission) }
            }
        } catch (e: Exception) {
            emptyList()
        }
        val launcherPackages = try {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }
        } catch (e: Exception) {
            emptyList()
        }
        return CommandableAppsPolicy.evidenceFromCandidates(
            browserCandidates = browserCandidates,
            mediaButtonCandidates = mediaButtonCandidates,
            playFromSearchCandidates = playFromSearchCandidates,
            launcherPackages = launcherPackages,
            ownPackage = context.packageName,
        )
    }

    /**
     * Voci del dialogo di scelta app annotate e ordinate con le
     * comandabili prima ([CommandableAppsPolicy.annotate]), da chiamare
     * all'apertura del dialogo: evidenze fresche, nessuna cache. Sola
     * annotazione, non cambia l'app scelta.
     */
    fun commandableEntries(entries: List<AppPickerEntry>): List<AppPickerEntry> =
        CommandableAppsPolicy.annotate(entries, commandableEvidence(), context.packageName)

    /**
     * Risoluzione fresca dell'app musicale predefinita (Piano N° 42):
     * selettore principale `ACTION_MAIN`/`CATEGORY_APP_MUSIC` risolto da
     * PackageManager (visibilità dalla `<queries>` MAIN+CATEGORY_APP_MUSIC
     * nel manifest, nessun permesso nuovo). Nessuna cache: va chiamata a
     * ogni tentativo e a ogni apertura del dialogo, così un cambio della
     * predefinita in Android vale subito. La decisione (pacchetto da
     * avviare o fallback onesto: nessuna, AlwaysMu stessa, selettore di
     * sistema) è pura in [DefaultMusicAppPolicy.decide]; qui si aggiungono
     * l'etichetta dell'app risolta, se nota, e se ha un'icona nel
     * launcher (`getLaunchIntentForPackage`): risolta senza launcher
     * resta comandabile senza apertura, mai «non installata». Query
     * fallita = nessuna predefinita, mai un avvio a vuoto e mai un
     * cambio della scelta.
     */
    fun defaultMusicAppResolution(): DefaultMusicAppResolution {
        val pm = context.packageManager
        val selector = Intent.makeMainSelectorActivity(
            Intent.ACTION_MAIN,
            Intent.CATEGORY_APP_MUSIC,
        )
        val info = try {
            pm.resolveActivity(selector, PackageManager.MATCH_DEFAULT_ONLY)
        } catch (e: Exception) {
            null
        }
        val activity = info?.activityInfo
        val hasLauncher = activity?.packageName?.takeIf { it.isNotBlank() }?.let { pkg ->
            try {
                pm.getLaunchIntentForPackage(pkg) != null
            } catch (e: Exception) {
                false
            }
        } ?: false
        val decision = DefaultMusicAppPolicy.decide(
            choiceKey = DefaultMusicAppPolicy.KEY,
            resolvedPackage = activity?.packageName,
            resolvedActivity = activity?.name,
            ownPackage = context.packageName,
            hasLauncher = hasLauncher,
        )
        val label = decision.packageName?.let { pkg ->
            MusicApp.labelFor(pkg)
                ?: try {
                    activity?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
                } catch (e: Exception) {
                    null
                }
        }
        return DefaultMusicAppResolution(decision, label)
    }

    /**
     * `versionCode` di [pkg] (`longVersionCode` da Android 9), oppure
     * [CompatibilityPolicy.UNKNOWN_VERSION_CODE] se il pacchetto non risulta
     * o la lettura fallisce. Sola lettura.
     */
    @Suppress("DEPRECATION") // versionCode: longVersionCode esiste solo da Android 9.
    fun packageVersionCode(pkg: String): Long = try {
        val info = context.packageManager.getPackageInfo(pkg, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else info.versionCode.toLong()
    } catch (_: Exception) {
        CompatibilityPolicy.UNKNOWN_VERSION_CODE
    }

    /**
     * Controllo di compatibilità in sola lettura (Piano N° 21, Fase A,
     * [CompatibilityPolicy]): che cosa [pkg] dichiara e che cosa risulta
     * presente ora, senza avviare la musica e senza aprirla. Riusa le
     * evidenze dichiarate di [commandableEvidence] (Piano N° 42: servizio
     * multimediale, ricevitore MEDIA_BUTTON, attività play-from-search) e
     * aggiunge icona nel launcher (`getLaunchIntentForPackage`),
     * installazione rilevata o no (`getPackageInfo`, senza affermare in
     * assoluto «non installata») e permessi di AlwaysMu. Sessione solo nella
     * completa con accesso alle notifiche (stati di [sessionSnapshots]
     * filtrati sul pacchetto, mai il titolo); nella standard non verificabile
     * e nessun accesso alle notifiche. Play dalla notifica solo nella
     * completa, con l'accesso concesso: classificazione di
     * [NotificationPlayPolicy.pickActionIndex] (presente ora o assente ora,
     * senza distinguere pulsante ambiguo o Pause); standard = notifiche mai
     * guardate. [optInRicercaVuota] è la scelta «Riproduci qualcosa» del
     * dispositivo attivo (Piano N° 13), riportata nel dettaglio della riga Q. [urlPaginaScelta] è la
     * pagina scelta per l'app (Piano N° 33): solo se presente si interroga
     * il gestore VIEW dichiarato, e nella riga U finiscono solo codici
     * chiusi, mai l'indirizzo o l'host.
     *
     * Mai, qui: PLAY o PLAY_PAUSE, tasti, PendingIntent, apertura dell'app
     * o della ricerca, collegamento a un MediaBrowser, cambi di app, opt-in
     * o metodo, righe di registro come tentativo, richieste di permesso.
     * Da chiamare fuori dal thread dell'interfaccia.
     */
    fun compatibilityProbe(
        pkg: String,
        optInRicercaVuota: Boolean,
        urlPaginaScelta: String? = null,
    ): CompatibilityProbe {
        val completa = BuildConfig.HAS_MEDIA_LISTENER
        val evidence = commandableEvidence()
        val versionCode = packageVersionCode(pkg)
        val installedDetected = versionCode != CompatibilityPolicy.UNKNOWN_VERSION_CODE ||
            try {
                context.packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: Exception) {
                false
            }
        val notificationAccess = completa && hasNotificationAccess()
        val sessionStates = if (completa && notificationAccess) {
            sessionSnapshots().filter { it.pkg == pkg }.map { it.state }
        } else {
            null
        }
        val notificationPlayPresent =
            if (completa && notificationAccess) {
                val mapped = mappedNotifications(pkg)
                NotificationPlayPolicy.pickActionIndex(mapped.map { it.second }, pkg) != null
            } else {
                null
            }
        val launcherDeclared = try {
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        } catch (_: Exception) {
            false
        }
        val rows = CompatibilityPolicy.rows(
            CompatibilityProbeInput(
                completa = completa,
                notificationAccess = notificationAccess,
                sessionStates = sessionStates,
                notificationPlayPresent = notificationPlayPresent,
                browserDeclared = pkg in evidence.browser,
                mediaButtonDeclared = pkg in evidence.mediaButton,
                launcherDeclared = launcherDeclared,
                emptySearchDeclared = pkg in evidence.playFromSearch,
                emptySearchOptIn = optInRicercaVuota,
                installedDetected = installedDetected,
                urlPageSet = UrlFallbackPolicy.isValid(urlPaginaScelta),
                urlHandlerDeclared = urlPaginaScelta
                    ?.let { browserUrlTargetPresent(pkg, it) == true } ?: false,
            ),
        )
        return CompatibilityProbe(
            pkg = pkg,
            installedDetected = installedDetected,
            versionCode = versionCode,
            completa = completa,
            rows = rows,
            synthesis = CompatibilityPolicy.synthesis(rows, installedDetected),
            permissions = CompatibilityPermissions(
                canLaunchFromBackground = canLaunchFromBackground(),
                notificationAccess = if (completa) notificationAccess else null,
            ),
        )
    }

    /**
     * Intent della pagina scelta (Piano N° 33): `ACTION_VIEW` sull'indirizzo
     * validato e normalizzato ora ([UrlFallbackPolicy], corrotto = nessuna
     * pagina), vincolato al pacchetto reale dell'app con `setPackage`,
     * categoria `BROWSABLE` e il solo flag `NEW_TASK`: nessun componente,
     * extra o referrer, mai `RESET_TASK_IF_NEEDED`, `CLEAR_TASK` o
     * `SINGLE_TOP` (la scheda esistente la gestisce l'app, non AlwaysMu).
     * L'indirizzo non si registra e non entra in eccezioni o testi.
     */
    /**
     * Intent della playlist (Piano N° 13): `ACTION_VIEW` sull'URI ricontrollato con
     * [PlaylistUriPolicy.validate], SEMPRE con `setPackage` (mai un intent implicito senza
     * pacchetto) e `FLAG_ACTIVITY_NEW_TASK`; null se pacchetto vuoto o URI non valido.
     */
    private fun playlistIntent(pkg: String, uri: String?): Intent? {
        if (pkg.isBlank()) return null
        val valid = PlaylistUriPolicy.validate(uri) ?: return null
        return try {
            Intent(Intent.ACTION_VIEW, Uri.parse(valid))
                .setPackage(pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } catch (_: Exception) {
            null
        }
    }

    /** Preflight della playlist (Piano N° 13): true se l'app [pkg] ha un'attività esportata per l'URI. */
    fun playlistTargetPresent(pkg: String, uri: String?): Boolean {
        val intent = playlistIntent(pkg, uri) ?: return false
        val candidates = try {
            context.packageManager.queryIntentActivities(intent, 0).mapNotNull { r ->
                r.activityInfo?.let { ReceiverCandidate(it.packageName, it.name, it.exported, it.permission) }
            }
        } catch (_: Exception) {
            return false
        }
        return ReceiverPicker.pick(candidates, pkg) != null
    }

    /**
     * Apre la playlist nell'app (Piano N° 13): stesso preflight e stesso invio con opt-in BAL
     * delle altre aperture (Piano N° 23, request code [REQ_PLAYLIST]); il privilegio lo
     * controlla il servizio. Ogni errore = [LaunchDispatch.FAILED], mai un'eccezione.
     */
    fun openPlaylist(pkg: String, uri: String?): LaunchDispatch = try {
        val intent = playlistIntent(pkg, uri)
        if (intent == null || !playlistTargetPresent(pkg, uri)) {
            LaunchDispatch.FAILED
        } else {
            startActivityWithBalOptIn(intent, REQ_PLAYLIST)
        }
    } catch (_: Exception) {
        LaunchDispatch.FAILED
    }

    private fun browserUrlIntent(pkg: String, url: String): Intent? {
        if (pkg.isBlank()) return null
        val normalized = UrlFallbackPolicy.normalizedOrNull(url) ?: return null
        return Intent(Intent.ACTION_VIEW, Uri.parse(normalized))
            .setPackage(pkg)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Preflight della pagina scelta (Piano N° 33), sola lettura: true se
     * nell'app [pkg] c'è un'attività esportata e senza permesso che
     * dichiara di gestire l'indirizzo (stessa intent dell'invio, scelta
     * [ReceiverPicker] sul pacchetto esatto), false se non c'è nessun
     * candidato o l'indirizzo è invalido, null se la query a
     * PackageManager fallisce. Nessun candidato o query fallita = ripiego
     * su L nello stesso tentativo, senza consumare CMD U, budget o backoff.
     */
    fun browserUrlTargetPresent(pkg: String, url: String): Boolean? {
        val intent = browserUrlIntent(pkg, url) ?: return false
        val candidates = try {
            context.packageManager.queryIntentActivities(intent, 0).mapNotNull { r ->
                r.activityInfo?.let { ReceiverCandidate(it.packageName, it.name, it.exported, it.permission) }
            }
        } catch (_: Exception) {
            return null
        }
        return ReceiverPicker.pick(candidates, pkg) != null
    }

    /**
     * Candidati della sonda browser (Piano N° 33): attività che gestiscono un
     * indirizzo https qualsiasi ([BrowserPagePolicy.PROBE_URL], VIEW con
     * categoria BROWSABLE, `MATCH_ALL`); il criterio sta in [BrowserPagePolicy].
     * Query fallita = nessun candidato. Mai sul thread principale della
     * schermata; nel servizio solo se c'è una pagina salvata.
     */
    fun browserCandidates(): List<ReceiverCandidate> = try {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse(BrowserPagePolicy.PROBE_URL))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        context.packageManager
            .queryIntentActivities(probe, PackageManager.MATCH_ALL)
            .mapNotNull { r ->
                r.activityInfo?.let { ReceiverCandidate(it.packageName, it.name, it.exported, it.permission) }
            }
    } catch (_: Exception) {
        emptyList()
    }

    /** true se la «Pagina da aprire» vale per [appKey] ([BrowserPagePolicy.pageAllowedFor], Piano N° 33). */
    fun isChosenPageApp(appKey: String): Boolean =
        BrowserPagePolicy.pageAllowedFor(appKey, browserCandidates(), context.packageName)

    /**
     * Apre la pagina scelta nell'app (Piano N° 33, metodo U): preflight
     * sulla stessa intent dell'invio e, solo con un candidato esportato
     * senza permesso nel pacchetto esatto, invio con lo stesso opt-in BAL
     * dell'apertura L ([startActivityWithBalOptIn], request [REQ_LAUNCH]):
     * il privilegio deve già esistere (overlay, companion o tocco Piano
     * N° 39, lo controlla il servizio), mai alla cieca e mai il solo
     * overlay come per la ricerca vuota Q. [LaunchDispatch.FAILED] =
     * indirizzo invalido, nessun candidato al preflight o invio rifiutato;
     * il servizio chiama questa solo dopo un preflight positivo, quindi un
     * FAILED qui conta come apertura tentata senza ripiego immediato su L.
     */
    fun openBrowserUrl(pkg: String, url: String): LaunchDispatch {
        val intent = browserUrlIntent(pkg, url) ?: return LaunchDispatch.FAILED
        val candidates = try {
            context.packageManager.queryIntentActivities(intent, 0).mapNotNull { r ->
                r.activityInfo?.let { ReceiverCandidate(it.packageName, it.name, it.exported, it.permission) }
            }
        } catch (_: Exception) {
            return LaunchDispatch.FAILED
        }
        if (ReceiverPicker.pick(candidates, pkg) == null) return LaunchDispatch.FAILED
        return startActivityWithBalOptIn(intent, REQ_LAUNCH)
    }

    /**
     * Apre l'app musicale (Piano N° 23). Da background serve un privilegio noto
     * ([hasBackgroundLaunchPrivilege], lo controlla il servizio): il PendingIntent
     * con opt-in BAL di Android 14+ conserva e trasferisce i privilegi esistenti,
     * non li crea, quindi senza overlay, app visibile, dispositivo companion
     * associato o tocco su una notifica non apre nulla. [LaunchDispatch.PI] e
     * [LaunchDispatch.DIRECT] significano solo invio accettato, non app aperta:
     * lo dice la verifica successiva del tentativo. Se il PendingIntent fallisce
     * parte la riserva `startActivity`: FAILED solo se falliscono entrambe. Con il telefono
     * bloccato e l'opzione «Accendi lo schermo per aprire l'app» accesa (Piano N° 38) si apre
     * [LaunchBridgeActivity] (pacchetto nel data URI), che chiede lo sblocco e poi apre l'app.
     */
    fun launchApp(pkg: String): LaunchDispatch {
        val intent = launchIntentFor(pkg) ?: return LaunchDispatch.FAILED
        if (LaunchBridgePolicy.usesBridge(Prefs(context).launchBridgeEnabled, isKeyguardLocked())) {
            val bridge = Intent(context, LaunchBridgeActivity::class.java)
                .setData(Uri.fromParts(LaunchBridgePolicy.PACKAGE_SCHEME, pkg, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            return startActivityWithBalOptIn(bridge, LaunchBridgePolicy.REQUEST_CODE)
        }
        return startActivityWithBalOptIn(intent, REQ_LAUNCH)
    }

    /** Intent di apertura dell'app (stessi flag di [launchApp]); null se l'app non è apribile. */
    fun launchIntentFor(pkg: String): Intent? = try {
        context.packageManager.getLaunchIntentForPackage(pkg)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    } catch (_: Exception) {
        null
    }

    /**
     * Chiede la schermata Home (Piano N° 40): intent `ACTION_MAIN` con
     * `CATEGORY_HOME` e il solo flag `FLAG_ACTIVITY_NEW_TASK`, stesso invio
     * con opt-in BAL dell'apertura (request code suo, [REQ_HOME]), con la
     * riserva `startActivity` se il PendingIntent fallisce.
     * [LaunchDispatch.PI] e [LaunchDispatch.DIRECT] dicono solo che l'invio
     * è stato accettato, non che la Home si sia mostrata: nessun testo di
     * stato lo dichiara. Nessun permesso nuovo e nessuna app di prima da
     * ripristinare: la Home è l'unica destinazione.
     */
    fun goHome(): LaunchDispatch {
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return startActivityWithBalOptIn(intent, REQ_HOME)
    }

    /**
     * Invio di un intent di attività con opt-in BAL (Piano N° 23), riusato da
     * apertura, ricerca vuota, playlist, pagina web, richiesta Home (Piano N° 40) e schermata
     * di prova (ognuno con il suo request code): da Android 14 PendingIntent creato e inviato con
     * `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` da entrambi i lati (creatore e
     * mittente). Nessuna costante delle API successive: il privilegio deve già
     * esistere, qui si dichiara solo che lo si vuole usare. Un'eccezione nella
     * creazione o nell'invio del PendingIntent fa partire la riserva
     * `startActivity` ([LaunchDispatch.DIRECT]); [LaunchDispatch.FAILED] solo se
     * falliscono entrambe. La decisione è in [LaunchDispatchPolicy].
     */
    private fun startActivityWithBalOptIn(intent: Intent, requestCode: Int): LaunchDispatch =
        LaunchDispatchPolicy.dispatch(
            sdkInt = Build.VERSION.SDK_INT,
            sendPendingIntent = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    sendWithBalOptIn(intent, requestCode)
                } else {
                    error("PendingIntent BAL solo da Android 14")
                }
            },
            startDirect = { context.startActivity(intent) },
        )

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun sendWithBalOptIn(intent: Intent, requestCode: Int) {
        val creatorOptions = ActivityOptions.makeBasic()
            .setPendingIntentCreatorBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            )
        val pendingIntent = PendingIntent.getActivity(
            context, requestCode, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
            creatorOptions.toBundle(),
        )
        val senderOptions = ActivityOptions.makeBasic()
            .setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            )
        pendingIntent.send(context, 0, null, null, null, null, senderOptions.toBundle())
    }

    private companion object {
        /** Request code del PendingIntent di apertura e ricerca vuota (Piano N° 23). */
        const val REQ_LAUNCH = 23

        /** Request code del PendingIntent della richiesta Home (Piano N° 40). */
        const val REQ_HOME = 40

        /** Request code del PendingIntent dell'apertura della playlist (Piano N° 13). */
        const val REQ_PLAYLIST = 13

        /** Request code del PendingIntent del ritorno alla prova (Piano N° 21). */
        const val REQ_TRIAL = 21

        /** Segna timeout e tetto del collegamento della ripresa su [keyHandler]. */
        val RESUME_TOKEN = Any()
        /** Stili di notifica multimediale (Piano N° 12): framework e varianti androidx. */
        val MEDIA_TEMPLATES = setOf(
            "android.app.Notification\$MediaStyle",
            "android.app.Notification\$DecoratedMediaCustomViewStyle",
            "androidx.media.app.NotificationCompat\$MediaStyle",
            "androidx.media.app.NotificationCompat\$DecoratedMediaCustomViewStyle",
        )
        val MEDIA_ATTRIBUTES: AudioAttributes =
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    }
}
