package com.alwaysmu.app

import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.app.NotificationManagerCompat

/**
 * Tutte le operazioni "a basso livello": capire se c'è musica, impostare il volume,
 * mandare il comando play all'app scelta, aprire l'app.
 */
class MusicController(private val context: Context) {

    private val audio = context.getSystemService(AudioManager::class.java)
    private val sessionManager = context.getSystemService(MediaSessionManager::class.java)
    private val listenerComponent = ComponentName(context, MediaListenerService::class.java)

    // ---------- Permessi ----------

    fun hasNotificationAccess(): Boolean =
        BuildConfig.HAS_MEDIA_LISTENER && NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun canLaunchFromBackground(): Boolean = Settings.canDrawOverlays(context)

    // ---------- Stato riproduzione ----------

    private fun activeControllers(): List<MediaController> {
        if (!hasNotificationAccess()) return emptyList()
        return try {
            sessionManager.getActiveSessions(listenerComponent)
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    /** true se una qualsiasi app sta riproducendo audio multimediale. */
    fun isAnyMusicPlaying(): Boolean {
        if (audio.isMusicActive) return true
        return activeControllers().any { it.playbackState?.state == PlaybackState.STATE_PLAYING }
    }

    /** true se il telefono stesso sta riproducendo musica (esclude Cast e Spotify Connect). */
    fun isLocalMusicActive(): Boolean = audio.isMusicActive

    /** Nome dell'app che sta suonando, se ricavabile dalle sessioni multimediali. */
    fun playingPackage(): String? =
        activeControllers().firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?.packageName

    /** true se l'app ha già una sessione multimediale (cioè è aperta e pronta a suonare). */
    fun hasSession(pkg: String): Boolean = activeControllers().any { it.packageName == pkg }

    /**
     * true se l'audio sta passando come una chiamata (modalità comunicazione o Bluetooth SCO/HFP):
     * è il suono "chiuso" da telefonata.
     */
    @Suppress("DEPRECATION")
    fun isCallLikeAudio(): Boolean =
        audio.mode == AudioManager.MODE_IN_COMMUNICATION || audio.isBluetoothScoOn

    /** Durante chiamate / suoneria non vogliamo far partire la musica. */
    fun isInCall(): Boolean = when (audio.mode) {
        AudioManager.MODE_IN_CALL,
        AudioManager.MODE_IN_COMMUNICATION,
        AudioManager.MODE_RINGTONE -> true
        else -> false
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

    /** true se il telefono è in modalità auto (Android Auto o simili). */
    fun isCarMode(): Boolean =
        context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_CAR

    /** Tipo dell'uscita attuale: Bluetooth, cablata, auto o altoparlante. */
    fun currentOutputKind(): OutputKind =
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
    /** Ultimo `PlaybackState.STATE_*` ricevuto dalla sessione agganciata (null = nessuno). */
    private var watchedState: Int? = null

    /**
     * Versione completa (accesso alle notifiche): segue lo stato della sessione dell'app [pkg]
     * e passa a [onState] i `PlaybackState.STATE_*`. Senza accesso non trova sessioni e non segue nulla.
     */
    fun watchSession(pkg: String?, handler: Handler, onState: (Int) -> Unit) {
        val controller = pkg?.let { p -> activeControllers().firstOrNull { it.packageName == p } }
        if (controller == null) {
            unwatchSession()
            return
        }
        if (watchedController?.sessionToken == controller.sessionToken) return
        unwatchSession()
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                state?.let {
                    watchedState = it.state
                    onState(it.state)
                }
            }

            override fun onSessionDestroyed() {
                unwatchSession()
            }
        }
        controller.registerCallback(callback, handler)
        watchedController = controller
        watchedCallback = callback
        // Stato attuale subito: una sessione che suona già quando viene agganciata è «vista suonare».
        controller.playbackState?.state?.let {
            watchedState = it
            onState(it)
        }
    }

    /** true se la sessione agganciata sta suonando (allora la sua pausa si riconosce dalla sessione). */
    fun isWatchedSessionPlaying(): Boolean =
        watchedController != null && watchedState == PlaybackState.STATE_PLAYING

    fun unwatchSession() {
        val controller = watchedController
        val callback = watchedCallback
        if (controller != null && callback != null) controller.unregisterCallback(callback)
        watchedController = null
        watchedCallback = null
        watchedState = null
    }

    /** Avvisa quando cambia la riproduzione audio di una qualsiasi app (nessun permesso, API 26). */
    fun registerPlaybackCallback(handler: Handler, onChange: () -> Unit): AudioManager.AudioPlaybackCallback {
        val callback = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
                onChange()
            }
        }
        audio.registerAudioPlaybackCallback(callback, handler)
        return callback
    }

    fun unregisterPlaybackCallback(callback: AudioManager.AudioPlaybackCallback) {
        audio.unregisterAudioPlaybackCallback(callback)
    }

    fun isScreenOn(): Boolean = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true

    // ---------- Volume ----------

    fun applyVolume(percent: Int): Boolean {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val target = VolumeMath.indexFor(percent, max)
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

    fun currentVolumePercent(): Int {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        return VolumeMath.percentFor(audio.getStreamVolume(AudioManager.STREAM_MUSIC), max)
    }

    // ---------- Avvio riproduzione ----------

    /** Play tramite la sessione multimediale dell'app (richiede accesso alle notifiche). */
    fun playViaSession(pkg: String): Boolean {
        val controller = activeControllers().firstOrNull { it.packageName == pkg } ?: return false
        controller.transportControls.play()
        return true
    }

    /** Invia il tasto PLAY direttamente al MediaButtonReceiver dell'app scelta. */
    fun playViaMediaButton(pkg: String): Boolean = mediaButtonToApp(pkg, KeyEvent.KEYCODE_MEDIA_PLAY)

    /** Invia un tasto multimediale al MediaButtonReceiver dell'app. */
    private fun mediaButtonToApp(pkg: String, keyCode: Int): Boolean {
        val probe = Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg)
        val receivers = context.packageManager.queryBroadcastReceivers(probe, 0)
        val info = receivers.firstOrNull()?.activityInfo ?: return false
        val component = ComponentName(info.packageName, info.name)
        sendKeyBroadcast(component, KeyEvent.ACTION_DOWN, keyCode)
        sendKeyBroadcast(component, KeyEvent.ACTION_UP, keyCode)
        return true
    }

    private fun sendKeyBroadcast(component: ComponentName, action: Int, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        val event = KeyEvent(now, now, action, keyCode, 0)
        val intent = Intent(Intent.ACTION_MEDIA_BUTTON)
            .setComponent(component)
            .putExtra(Intent.EXTRA_KEY_EVENT, event)
        context.sendBroadcast(intent)
    }

    /** Tasto PLAY "di sistema": va all'ultima app multimediale attiva. */
    fun dispatchSystemPlay() = dispatchSystemKey(KeyEvent.KEYCODE_MEDIA_PLAY)

    /** Tasto multimediale "di sistema": va all'ultima app multimediale attiva. */
    private fun dispatchSystemKey(keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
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
        if (pkg != null && hasSession(pkg)) mediaButtonToApp(pkg, KeyEvent.KEYCODE_MEDIA_PAUSE)
        dispatchSystemKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
    }

    /** Apre l'app musicale. Da background funziona solo con il permesso "mostra sopra altre app". */
    fun launchApp(pkg: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    private companion object {
        val MEDIA_ATTRIBUTES: AudioAttributes =
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    }
}
