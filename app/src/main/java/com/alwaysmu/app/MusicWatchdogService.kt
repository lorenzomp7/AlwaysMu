package com.alwaysmu.app

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.os.HandlerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.time.ZoneId
import java.util.Locale

/**
 * Servizio in primo piano: a intervalli regolari (da 10 secondi a 1 ora) controlla se c'è musica in riproduzione.
 * Se non c'è, avvia l'app musicale scelta, manda "play" e imposta il volume scelto.
 */
class MusicWatchdogService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private lateinit var music: MusicController
    private var wakeLock: PowerManager.WakeLock? = null
    private var attemptInProgress = false
    /** Tetto ai comandi del tentativo in corso (Piano N° 6 e 49). */
    private var budget = AttemptBudget()
    /** Player multimediali attivi all'inizio del tentativo (guardia del PLAY_PAUSE di riserva). */
    private var playersAtStart = -1
    /** Aperture dell'app dall'ultima connessione di cuffie o auto (solo nel log). */
    private var launchesSinceConnect = 0
    /** Niente PLAY_PAUSE di riserva dopo uno inutile, fino alla musica vista partire o a una connessione. */
    private val playPauseLock = PlayPauseLock()
    /** Registro «Ultimi comandi» (Piano N° 7): in memoria, scritto solo a fine tentativo o dopo un evento. */
    private val eventLog = EventLogBuffer()
    /** Ultimo stato della sessione seguita scritto nel registro: una riga SES per cambio (Piano N° 7). */
    private val sessionStateLog = SessionStateLog()
    /** Ordine dei metodi del tentativo in corso (Piano N° 9), statistiche lette all'inizio e generazione. */
    private var plan = MethodRanker.order(null, BuildConfig.HAS_MEDIA_LISTENER)
    private var attemptStats: AppMethodStats? = null
    private var attemptGen = 0
    /** Dopo una connessione: si annota una volta quanto ci mette la prima nota. */
    private var awaitingFirstNote = false
    /**
     * Ripresa senza aprire l'app (Piano N° 8): numero del tentativo (i risultati arrivati in ritardo
     * da un tentativo finito si ignorano) e servizi dell'app letti nel tentativo in corso.
     */
    private var attemptSeq = 0
    private var browserTargets: List<BrowserTarget> = emptyList()
    /** Tipo del servizio dell'ultimo collegamento tenuto aperto (per la riga DROP del registro). */
    private var keptKind: BrowserKind? = null
    /** Chiusura dell'ultimo collegamento tenuto (elapsedRealtime, 0 = mai): fermate silenziose per 10 s. */
    private var browserClosedAt = 0L
    /** Controllo della fermata alla chiusura in attesa (correzione 1), null se nessuno. */
    private var dropWatch: DropWatch? = null
    private val dropCheckRunnable = Runnable { checkDrop() }
    /** Due «ancora in caricamento» di fila dopo la ripresa valgono R ko (correzione 2). */
    private val stillStartingStreak = StillStartingStreak()

    /**
     * Chiamate (Piano N° 36): ultima chiamata vista, quando è finita (elapsedRealtime, 0 = nessuna)
     * e listener del modo audio (solo da Android 12, altrimenti null).
     */
    private var lastSeenInCall = false
    private var callEndedAt = 0L
    private var modeListener: Any? = null

    /**
     * Rete (Piano N° 26): callback sulla rete predefinita (registrato sempre, anche con l'opt-in
     * spento, così accendendolo lo stato è già noto) e ultimo stato visto, per riconoscere il
     * ritorno della connessione (OFFLINE → ONLINE) senza doppioni.
     */
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNetworkState: NetworkState? = null

    private val checkRunnable = Runnable { runCheck() }

    /** Uscita audio attuale e uscite già note (per riconoscere una nuova connessione). */
    private var outputKind = OutputKind.SPEAKER
    /**
     * Modalità auto all'ultimo controllo dell'uscita, ingresso e uscita (elapsedRealtime, 0 = mai):
     * l'ingresso vale come una connessione; un'uscita che ricompare in modalità auto o un'uscita e
     * rientro entro 5 s no.
     */
    private var lastCarMode = false
    private var carModeEnteredAt = 0L
    private var carModeExitedAt = 0L
    private val knownOutputIds = mutableSetOf<Int>()
    /**
     * Profili per dispositivo (Piano N° 10), solo in memoria: dispositivo attivo, ultimo collegato,
     * dispositivo e volume del tentativo in corso. Le chiavi (col nome) mai in registro, stato o log.
     */
    private var activeKey: DeviceKey? = null
    private var lastConnectedKey: DeviceKey? = null
    private var attemptKey: DeviceKey? = null
    private var attemptVolume = 50
    /** Musica vista partire nel tentativo in corso: da qui la rampa del volume può salire (Piano N° 28). */
    private var attemptPlayingSeen = false
    /** Rete vista assente dall'ultima volta che era ONLINE (Piano N° 26), solo in memoria. */
    private var offlineSeenSinceOnline = false
    /** Fine dell'ultimo tentativo (elapsedRealtime), 0 = nessuno: salita in attesa (Piano N° 28). */
    private var attemptEndedAtMs = 0L
    /** Scritture dello stato ([setStatus]), solo in memoria. */
    private var statusSeq = 0L
    private var playingStatusSeq = -1L
    private var lastTitleRefreshAtMs: Long? = null
    /**
     * L'app del tentativo si può aprire: false per la predefinita senza icona (42) e per la
     * riprova con l'app scelta in errore (41): comandi sì, aperture e ricerca vuota no.
     */
    private var attemptCanOpenApp = true
    /** Il tentativo è una riprova con l'app scelta in STATE_ERROR (Piano N° 41), senza aperture. */
    private var attemptInSessionError = false
    /** canOpen della risoluzione dell'app (42), indipendente dall'errore (41). */
    private var attemptDefaultCanOpen = true
    /**
     * Chiave dell'app del tentativo per le opzioni per-app: app nota o pacchetto risolto
     * della predefinita, mai la chiave speciale.
     */
    private var attemptAppKey = ""
    /**
     * Pagina scelta del tentativo (Piano N° 33): snapshot letto a inizio
     * tentativo dopo la risoluzione dell'app efficace, solo in memoria e
     * mai in registro, stato, notifica o log Android. Si azzera a fine
     * tentativo, ad annullamento e a distruzione; prima del consumo si
     * rilegge fresca e vale solo se identica allo snapshot.
     */
    private var attemptBrowserUrl: String? = null
    /** Impostazioni effettive a inizio tentativo: se cambiano app, volume o attivo sì/no si annulla. */
    private var attemptEff: EffectiveSettings? = null

    /**
     * Diagnostica di ripresa del brano (Piano N° 22, solo osservazione, solo completa con accesso
     * alle notifiche): riferimento della pausa ([TrackReferenceStore]) e osservazione in corso dopo un
     * tentativo riuscito o la prima ripresa da sola dopo la connessione. Titolo e artista solo in
     * memoria; una sola riga TRK per osservazione, nessun comando correttivo.
     */
    private val trackRef = TrackReferenceStore()

    private class TrackObservation(
        val seq: Int,
        val pkg: String,
        val baseline: TrackBaseline?,
        val attemptStartedAtMs: Long,
        val diagGen: Int,
        val armedAtMs: Long,
    )

    private var trackObservation: TrackObservation? = null
    private var volumeOverride = VolumeOverrideState()

    /** Salita graduale con i passi programmati (Piano N° 28, [VolumeRamp]). */
    private var volumeRamp: VolumeRamp? = null

    /**
     * Sorveglianza del volume dopo la connessione (Piano N° 11, [VolumeGuardPolicy]),
     * solo in memoria: finestra in corso con il suo [VolumeGuardWatcher] (acceso solo
     * nella finestra), applicazione in attesa che l'uscita si stabilizzi, connessione e
     * dispositivo già sorvegliati (una finestra per connessione) e cambio a mano che
     * blocca le imposizioni successive per la stessa connessione e target. Le chiavi
     * (col nome) mai in registro, stato o log.
     */
    private var volumeGuard: VolumeGuardState? = null
    private val volumeGuardWatcher by lazy { VolumeGuardWatcher(this, handler) }

    /** Volume letto prima della prima applicazione della connessione (quello che Android ripristina). */
    private var firstApplyFromIndex: Int? = null
    private var connectVolumeAppliedId: Long? = null
    private var connectPreStartAtMs = 0L
    private var guardedConnectionId: Long? = null
    private var guardedKey: DeviceKey? = null
    private var guardStoppedConnectionId: Long? = null
    private var guardStoppedKey: DeviceKey? = null
    private var guardStoppedTargetIndex: Int? = null

    private class PendingVolumeApply(val key: DeviceKey?, val connectionId: Long, val atConnect: Boolean = false, val atStart: Boolean = atConnect)

    private var pendingVolumeApply: PendingVolumeApply? = null

    /**
     * Ri-sincronizzazione del volume in corso (Piano N° 43,
     * [VolumeNudgePolicy]), solo in memoria: passo già applicato
     * ([stepIndex]), ripristino al target programmato dopo
     * [VolumeNudgePolicy.STEP_GAP_MS] con [VOLUME_NUDGE_TOKEN]. Chiave,
     * connessione e target sono quelli della prima applicazione: mai un
     * ripiego su chiave o connessione fresche. La chiave (col nome) mai
     * in registro, stato o log.
     */
    private class PendingVolumeNudge(
        val key: DeviceKey,
        val connectionId: Long,
        val targetIndex: Int,
        val stepIndex: Int,
    )

    private var pendingVolumeNudge: PendingVolumeNudge? = null

    /**
     * Cancellazione della ri-sincronizzazione rimandata (Piano N° 43):
     * il pending è stato annullato mentre l'uscita attiva non era il suo
     * dispositivo (lampo, instradamento sull'uscita di ripiego), quindi
     * il volume letto allora era quello del ripiego e non ha deciso
     * nulla sull'atteso. Al ritorno del dispositivo
     * ([resolveCancelledVolumeNudgeOnReturn]) si rilegge il suo volume:
     * ancora al passo atteso azzerato e target riapplicabile, diverso
     * intervento e atteso resta. Nessun timer e nessun wake lock: lo
     * risolve il refresh del ritorno o la prima applicazione/tetto su
     * quel dispositivo; una nuova connessione lo scarta.
     */
    private var cancelledVolumeNudgeAwaitingReturn: PendingVolumeNudge? = null

    /**
     * Volume alla disconnessione (Piano N° 30), solo in memoria: ultimo
     * volume osservato su un'uscita attiva stabile (candidato «prima della
     * connessione», mai durante la finestra di sorveglianza), stato del
     * volume della connessione corrente (snapshot di ripiego congelato alla
     * connessione vera, indice imposto/validato e ultimo osservato) e
     * scollegamento in attesa di decisione (uno solo, fuoco a +3 s con
     * [VOLUME_DISCONNECT_TOKEN]). Snapshot e pending non si persistono mai;
     * le chiavi (col nome) mai in registro, stato o log.
     */
    private var lastObservedVolume: ObservedVolume? = null
    private var volumeConnectionState: VolumeConnectionState? = null
    private var pendingVolumeDisconnect: VolumeDisconnectPending? = null

    /**
     * Ultimo evento reale di scollegamento (rimozione, noisy, uscita dalla
     * modalità auto) e dispositivi a cui appartiene: distingue uno
     * scollegamento vero da un cambio di instradamento manuale con il
     * dispositivo ancora collegato (Piano N° 30). Solo in memoria.
     */
    private var lastDisconnectEventAtMs = 0L
    private var lastDisconnectEventKeys: Set<DeviceKey> = emptySet()
    /**
     * «Chiedi alla connessione» (Piano N° 25), solo in memoria: episodio corrente, dispositivo a
     * cui appartiene (mai in stato, notifica o registro), contatore degli episodi per scartare
     * le risposte vecchie e se il rifiuto è per notifiche disattivate (testo di stato diverso).
     */
    private var askEpisode = AskEpisode()
    private var askKey: DeviceKey? = null
    /**
     * Dispositivi collegati con l'opt-in acceso mentre un altro era attivo (Piano N° 25): la
     * domanda è in attesa e si arma quando diventano attivi, prima del primo avvio su di loro
     * ([AskOnConnectPolicy.onActive]), anche se l'instradamento ci arriva senza una nuova
     * connessione. Solo in memoria (mai in stato, notifica o registro), consumata alla prima
     * attivazione o a una nuova connessione vera dello stesso dispositivo; uno scollegamento non
     * la toglie, così un ricollegamento lampo la conserva come l'episodio.
     */
    private val askPendingKeys = LinkedHashSet<DeviceKey>()
    private var askSeq = 0L
    private var askDeclinedNoNotif = false
    /**
     * Lampo in corso (Piano N° 25): fine della finestra entro cui il dispositivo della domanda
     * può ricollegarsi conservando l'episodio (0 = nessun lampo). Fase, notifica presentata e
     * scadenza originale restano; oltre la finestra lo scollegamento è vero e l'episodio si
     * chiude con ricontrollo. Un ricollegamento lampo allunga la fine fino a fine finestra di
     * tolleranza, così l'instradamento ha tempo di tornare su di lui.
     */
    private var askBlipUntilMs = 0L
    private val askBlipRunnable = Runnable { onAskBlipExpired() }
    /**
     * Avviso di ripartenza (Piano N° 39, [LaunchFallbackPolicy]), solo in
     * memoria: candidato armato nel tentativo in corso, episodio presentato
     * (id monotono, pacchetto e istante di presentazione; id 0 = nessuno),
     * fine della finestra del tocco (elapsedRealtime, 0 = nessuna) e
     * tentativo per cui la finestra è stata armata, per non ri-notificare
     * l'episodio se la finestra scade prima dell'invio. Mai etichette o
     * dispositivi nel registro: l'etichetta sta solo nel candidato, per il
     * testo della notifica.
     */
    private var launchFallbackCandidate: LaunchFallbackPolicy.Candidate? = null
    private var launchFallbackSeq = 0L
    private var launchFallbackEpisodeId = 0L
    private var launchFallbackPkg = ""
    private var launchFallbackPresentedAtMs = 0L
    private var launchFallbackTapUntilMs = 0L
    private var launchFallbackTapPkg = ""
    private var launchFallbackTapAttemptSeq = -1
    /**
     * Ritorno alla Home (Piano N° 40, [HomeReturnPolicy]), solo in memoria:
     * candidato armato all'apertura riuscita dell'app musicale nel tentativo
     * in corso, pending consumato a PLAYING verificato e in attesa del fuoco
     * dopo [HomeReturnPolicy.HOME_DELAY_MS] (token [HOME_TOKEN], nessun wake
     * lock: se il telefono dorme il fuoco slitta e la stantietà abortisce) e
     * istante dell'ultimo invio riuscito per il cooldown. Mai etichette o
     * dispositivi nel registro: solo pacchetto, codice chiuso e ms.
     */
    private var homeReturnCandidate: HomeReturnPolicy.Candidate? = null
    private var homeReturnPending: HomeReturnPolicy.Pending? = null
    private var homeReturnLastSentAtMs: Long? = null
    /**
     * Ore di silenzio (Piano N° 16): istante dell'allarme di transizione programmato
     * ([QuietHoursPolicy.ALARM_UNKNOWN_MS] = non ancora deciso in questa istanza o
     * allarme già consegnato, null = nessuno) e ultimo stato visto dal controllo
     * (null = non ancora visto in questa istanza), per la riga QUIET solo ai cambi
     * osservati. Lo stato si rilegge fresco a ogni uso ([quietStateNow]), mai in cache.
     */
    private var quietAlarmAtMs: Long? = QuietHoursPolicy.ALARM_UNKNOWN_MS
    private var lastQuiet: Boolean? = null
    /**
     * Pausa a tempo (Piano N° 18): istante (elapsedRealtime) dell'allarme di fine pausa
     * programmato ([SnoozePolicy.ALARM_UNKNOWN_MS] = non ancora deciso in questa istanza
     * o allarme già consegnato, null = nessuno). Si allinea solo in [syncSnoozeAlarm].
     */
    private var snoozeAlarmAtMs: Long? = SnoozePolicy.ALARM_UNKNOWN_MS
    /** Da quando la sessione dell'app scelta è in errore (elapsedRealtime), solo in memoria. */
    private var sessionErrorSince: Long? = null

    /**
     * Messaggio d'errore sanificato della sessione scelta (Piano N° 41): solo in memoria e nello
     * stato live, mai in persistito, notifica, registro (MSG|NONE) o log. Azzerato a fine errore.
     */
    private var sessionErrorMessage: String? = null
    private var volumeConnectionId = 0L
    /** Dispositivo attivo prima dell'ultima perdita di cuffie o auto: la pausa va alla sua app. */
    private var lossKey: DeviceKey? = null
    /**
     * Quando cuffie o auto si sono scollegate l'ultima volta (elapsedRealtime, 0 = mai).
     * Salvato nelle preferenze: l'attesa sopravvive al riavvio del servizio.
     */
    private var lastNoisyAt: Long
        get() = prefs.lastNoisyElapsed
        set(v) {
            prefs.lastNoisyElapsed = v
            prefs.lastNoisyBoot = bootCount()
        }
    private var outputCallback: AudioDeviceCallback? = null
    /** Ultimo evento reale di uscita: scollegamento, noisy, fine modalità auto (elapsedRealtime, 0 = mai). */
    private var lastOutputEventAt = 0L
    /** true dopo onDestroy: callback e runnable arrivati in ritardo non fanno nulla. */
    private var destroyed = false
    /**
     * Attesa all'avvio (Piano N° 37): dopo il boot 12 s (solo in memoria), dopo un aggiornamento un
     * intervallo (fine salvata col numero di boot, riletta in onCreate). Si cambia con [updateStartupHold].
     */
    private var startupHold = StartupHold()
    /**
     * true dopo il primo onStartCommand: un controllo postato da onCreate (finestra di startupConnect)
     * non gira prima di sapere perché il servizio è partito; onStartCommand ne posta sempre uno.
     */
    private var startCommandSeen = false

    /**
     * Finestra di tolleranza dopo l'ultima connessione di cuffie o auto (Piano N° 3 e 47):
     * inizio (elapsedRealtime, 0 = nessuna), durata e tipo d'uscita per lo stato (mai il nome del dispositivo).
     * Una perdita durante la finestra non la azzera: allo scadere il controllo vede l'uscita mancante.
     */
    private val connectDedupe = ConnectDedupe()
    private var connectedAt = 0L
    private var graceMs = 0L
    private var pauseArmingGraceMs = 0L
    private var connectedKind = OutputKind.SPEAKER
    private var connectedAppKey = ""
    /** Dispositivo della connessione in corso, per le misure «connessione -> prima nota» (Piano N° 17). */
    private var connectedProfileKey: DeviceKey? = null
    private var connectedAppPackages: List<String> = emptyList()

    /** Ultima perdita di cuffie o auto (elapsedRealtime, 0 = nessuna) e se la pausa è già stata data. */
    private var lossAt = 0L
    private var lossPaused = false
    /** Perdita vista senza un evento recente, in attesa che un evento la confermi (0 = nessuna). */
    private var unconfirmedLossAt = 0L

    /**
     * Android avvisa che l'audio sta per passare all'altoparlante (niente tentativi in corso),
     * oppure il telefono entra o esce dalla modalità auto (si ricalcola l'uscita). Ora o fuso
     * cambiati (Piano N° 16): ricontrollo, così fascia, allarme di transizione e registro si
     * riallineano subito invece che alla prossima transizione calcolata con la vecchia ora.
     */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (destroyed) return
            val now = SystemClock.elapsedRealtime()
            when (intent.action) {
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    log(LogType.NOISY)
                    awaitingFirstNote = false
                    lastOutputEventAt = now
                    // Evento reale di scollegamento del dispositivo attivo (Piano N° 30).
                    lastDisconnectEventAtMs = now
                    lastDisconnectEventKeys = setOfNotNull(activeKey)
                    lastNoisyAt = now
                    // refreshOutput conserva l'episodio in attesa di un possibile lampo (Piano N° 25).
                    refreshOutput()
                    cancelAttempt(statusFor(startDecision(now), now))
                    confirmPendingLoss(now)
                    flushLog()
                }
                UiModeManager.ACTION_EXIT_CAR_MODE -> {
                    log(LogType.OUTPUT_OFF, detail = OutputKind.CAR.name)
                    awaitingFirstNote = false
                    lastOutputEventAt = now
                    // Uscita dalla modalità auto: evento reale di scollegamento (Piano N° 30).
                    lastDisconnectEventAtMs = now
                    lastDisconnectEventKeys = setOfNotNull(activeKey)
                    val before = outputKind
                    refreshOutput()
                    // Come un'auto solo Bluetooth che si scollega: 5 minuti di attesa.
                    if (OutputPolicy.carExitHolds(before, outputKind)) lastNoisyAt = now
                    confirmPendingLoss(now)
                    flushLog()
                }
                UiModeManager.ACTION_ENTER_CAR_MODE -> refreshOutput()
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> {
                    if (prefs.enabled) {
                        postCheck()
                    }
                }
            }
        }
    }

    /** Rimozione che ha avviato i ricontrolli dell'instradamento e tipo d'uscita visto in quel momento. */
    private var routingRemovedAt = 0L
    private var routingKindAtRemoval = OutputKind.SPEAKER

    /**
     * Ricontrolli dell'uscita dopo una rimozione (instradamento aggiornato in ritardo): a 0,5, 1,5 e 3 s
     * dalla rimozione finché il tipo non cambia ([OutputPolicy.nextRoutingRetryDelay]).
     */
    private val routingRetryRunnable = Runnable {
        if (destroyed || !prefs.enabled) return@Runnable
        val now = SystemClock.elapsedRealtime()
        refreshOutput(now)
        scheduleRoutingRetry(now)
    }

    private fun scheduleRoutingRetry(now: Long) {
        val delay = OutputPolicy.nextRoutingRetryDelay(routingRemovedAt, now, routingKindAtRemoval, outputKind)
            ?: return
        HandlerCompat.postDelayed(handler, routingRetryRunnable, ROUTING_TOKEN, delay)
    }

    /** Controllo programmato dopo una perdita: al massimo una pausa per perdita. */
    private val lossCheckRunnable = Runnable {
        if (destroyed || !prefs.enabled) return@Runnable
        refreshOutput()
        checkLossPause()
    }

    /** Pausa dell'utente: rilevamento e conferma dopo [SnoozePolicy.CONFIRM_MS]. */
    private val pauseDetector = PauseDetector()
    /** Il flusso audio segnala una pausa solo dopo un avvio di AlwaysMu (decisioni A e B). */
    private val pauseArming = PauseArming()
    /** Ultima azione di pausa dalla notifica (elapsedRealtime, 0 = nessuna): la fermata che segue è di AlwaysMu. */
    private var lastSnoozeActionAt = 0L
    private var pauseConfirmPending = false
    private var pendingSource = PauseSource.STREAM
    private var pendingScreenOn = true
    /** Quando è stata rilevata la fermata in attesa di conferma (elapsedRealtime). */
    private var pendingAt = 0L
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null
    private var spotifyBroadcastRegistered = false

    /** Ultima riga SPOT nel registro (codice e istante elapsedRealtime): dedup e anti-spam N° 27. */
    private var lastSpotifyLogKey: String? = null
    private var lastSpotifyLogAtMs: Long? = null

    /** La riproduzione è cambiata da un secondo: si guarda il flusso audio. */
    private val pauseProbeRunnable = Runnable {
        if (destroyed || !prefs.enabled) return@Runnable
        // Sotto Android 12: il modo audio può cambiare dopo il callback (chiamata rifiutata subito).
        if (modeListener == null && !lastSeenInCall && music.isInCall()) onCallSeen()
        syncLaunchFallback() // avviso tolto appena suona la musica, anche nella standard
        probeStream()
    }

    private val spotifyBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handleSpotifyBroadcast(intent, sticky = false)
        }
    }

    /**
     * Broadcast Spotify (Piano N° 27). A controllo fermo si ignora del tutto: niente
     * titolo tenuto, niente riga SPOT, dedup non consumato (il servizio può esistere un
     * istante per un allarme). Fanno eccezione gli sticky alla registrazione ([sticky]),
     * interrogati per singola azione in onCreate: fotografie dello stato corrente che
     * seminano stato/dedup e titolo senza riga, così un avvio subito dopo (enabled
     * ancora falso in onCreate) non perde attribuzione e titolo fino al prossimo
     * cambio; se poi il controllo resta fermo, onDestroy azzera.
     */
    private fun handleSpotifyBroadcast(intent: Intent, sticky: Boolean) {
        if (destroyed) return
        if (!sticky && !prefs.enabled) return
        if (intent.action == SpotifyBroadcastPolicy.ACTION_METADATA_CHANGED) {
            // Titolo sanificato in memoria per lo stato live (Piano N° 27), mostrato subito se
            // lo stato è «in riproduzione»; nessun controllo anticipato.
            val shown = music.spotifyTrackTitleForStatus()
            music.updateSpotifyTrackTitle(
                SpotifyBroadcastPolicy.trackTitle(
                    action = intent.action,
                    hasTrackExtra = intent.hasExtra(SpotifyBroadcastPolicy.EXTRA_TRACK),
                    rawTitle = intent.getStringExtra(SpotifyBroadcastPolicy.EXTRA_TRACK),
                ),
            )
            if (SpotifyBroadcastPolicy.logOnTitleChange(sticky, shown, music.spotifyTrackTitleForStatus())) {
                logSpotifyBroadcast(playing = true)
            }
            refreshTitleStatus(sticky, shown)
            return
        }
        val playing = SpotifyBroadcastPolicy.playingState(
            action = intent.action,
            hasPlayingExtra = intent.hasExtra(SpotifyBroadcastPolicy.EXTRA_PLAYING),
            playing = intent.getBooleanExtra(SpotifyBroadcastPolicy.EXTRA_PLAYING, false),
        ) ?: return
        // Solo per attribuire a Spotify l'audio locale attivo ([SpotifyBroadcastPolicy]): il
        // ricevitore è esportato, quindi nessun controllo anticipato e nessun blocco dell'avvio.
        val shown = music.spotifyTrackTitleForStatus()
        music.updateSpotifyBroadcastState(playing)
        logSpotifyBroadcast(playing, seedOnly = sticky)
        refreshTitleStatus(sticky, shown)
        handler.removeCallbacks(pauseProbeRunnable)
        handler.postDelayed(pauseProbeRunnable, PAUSE_PROBE_DELAY_MS)
    }

    /** Titolo nuovo nello stato «in riproduzione» subito, non più di uno ogni 3 s ([SpotifyBroadcastPolicy.titleRefresh]). */
    private fun refreshTitleStatus(sticky: Boolean, shown: String?) {
        val now = SystemClock.elapsedRealtime()
        val title = music.spotifyTrackTitleForStatus()
        if (SpotifyBroadcastPolicy.titleRefresh(
                sticky, playingStatusSeq == statusSeq, shown, title, lastTitleRefreshAtMs, now,
            )
        ) {
            setStatus(playingStatusText())
            playingStatusSeq = statusSeq
            lastTitleRefreshAtMs = now
        }
    }

    /**
     * Riga SPOT nel registro (Piano N° 27): codice chiuso PLAY|PAUSE ai cambi di stato o di
     * brano, al massimo una ogni 30 s e solo a controllo attivo ([SpotifyBroadcastPolicy.shouldLog]);
     * il titolo solo nella riga NAME (`name`, 40 caratteri). Con [seedOnly] (sticky alla registrazione) semina solo il dedup:
     * nessuna riga per uno stato che non è un cambio, e il primo cambio vero registra
     * subito (istante dell'ultima riga non seminato).
     */
    private fun logSpotifyBroadcast(playing: Boolean, seedOnly: Boolean = false) {
        val title = music.spotifyTrackTitle()
        val key = SpotifyBroadcastPolicy.logKey(playing, title)
        if (seedOnly) {
            lastSpotifyLogKey = key
            return
        }
        val now = SystemClock.elapsedRealtime()
        val shouldLog = SpotifyBroadcastPolicy.shouldLog(
            enabled = prefs.enabled,
            previousKey = lastSpotifyLogKey,
            lastLogAtMs = lastSpotifyLogAtMs,
            key = key,
            nowMs = now,
        )
        if (!shouldLog) return
        lastSpotifyLogKey = key
        lastSpotifyLogAtMs = now
        log(
            LogType.SPOTIFY, pkg = SpotifyBroadcastPolicy.SPOTIFY_PACKAGE,
            detail = SpotifyBroadcastPolicy.logDetail(playing), name = SpotifyBroadcastPolicy.logTitle(title),
        )
        flushLog()
    }

    /** Musica ancora ferma dopo [SnoozePolicy.CONFIRM_MS]: se è una pausa dell'utente, pausa automatica. */
    private val pauseConfirmRunnable = Runnable {
        if (destroyed || !prefs.enabled || !pauseConfirmPending) return@Runnable
        pauseConfirmPending = false
        val now = SystemClock.elapsedRealtime()
        val minutes = prefs.autoPauseMinutes
        // Una fermata nella finestra dopo la connessione è la contesa autoradio/app, non dell'utente.
        // Margine del ritardo di rilevazione dal flusso audio (la sessione è immediata, nessun margine):
        // una fermata nell'ultimo secondo della finestra conta.
        val probeMargin = if (pendingSource == PauseSource.STREAM) PAUSE_PROBE_DELAY_MS else 0L
        val inGrace = ConnectGrace.coversPause(connectedAt, graceMs, pendingAt, now, probeMargin)
        val confirmed = SnoozePolicy.confirmAutoSnooze(
            source = pendingSource,
            autoMinutes = minutes,
            // Bloccano solo «fino alla connessione» e la fermata data da AlwaysMu dopo un'azione di pausa
            // della notifica: una pausa dell'utente durante una pausa a tempo la allunga.
            alreadySnoozed = SnoozePolicy.blocksUserPause(prefs.snoozeUntilReconnect, lastSnoozeActionAt, pendingAt),
            // Fermata forse dovuta alla chiusura del collegamento della ripresa: non è dell'utente.
            busy = attemptInProgress || inGrace ||
                BrowserResume.quietAfterClose(browserClosedAt, pendingAt),
            // Un'app che carica o si connette non è in pausa (Piano N° 5).
            anyMusicPlaying = music.playbackPhase() != PlaybackPhase.STOPPED,
            allowedOutputPresent = pauseOutputAllowedNow(),
            inCall = music.isInCall(),
            screenOn = pendingScreenOn,
            // Evento di uscita (noisy, rimozione, fine modalità auto) da poco prima della rilevazione
            // fino ad adesso: anche uno arrivato durante l'attesa della conferma la blocca.
            eventAtMs = lastOutputEventAt,
            pendingAtMs = pendingAt,
            nowMs = now,
            // Ore di silenzio (Piano N° 16): pausa automatica soppressa nella fascia.
            quiet = isQuietNow(),
        )
        if (!confirmed) {
            // Scartata per la finestra: controllo subito (se è ancora aperta, rimandato alla fine),
            // non dopo un intero intervallo.
            if (inGrace) {
                postCheck()
            }
            // Conferma finita: in silenzio nessun controllo periodico la rilascerebbe.
            updateWakeLock()
            return@Runnable
        }
        // L'armamento resta finché la pausa automatica è attiva: una seconda pausa la rinnova.
        val snooze = SnoozePolicy.onUserPause(prefs.snoozeUntil, prefs.snoozeIsAuto, now, minutes)
        prefs.setTimedSnooze(snooze.untilMs, auto = snooze.isAuto, boot = bootCount())
        // Ingresso in pausa automatica: avviso di ripartenza cancellato (Piano N° 39).
        clearLaunchFallback()
        // Ingresso in pausa automatica: anche candidato e pending Home (Piano N° 40).
        clearHomeReturn()
        // Allarme alla (nuova) scadenza (Piano N° 18): se la pausa era già attiva e si
        // allunga, l'allarme si sposta; niente controlli periodici salvo eccezioni.
        syncSnoozeAlarm(now)
        log(LogType.SNOOZE, detail = "AUTO", value = minutes.toLong())
        flushLog()
        setStatus(snoozeStatus(now))
        // Stessa decisione d'inattività del controllo: con l'allarme armato nessun
        // controllo periodico, salvo tetto al volume attivo o chiamata senza listener.
        val decision = startDecision(now)
        val idleCheckDelay = IdleCheckPolicy.nextCheckDelayMs(
            decision = decision,
            snoozedUntilReconnect = prefs.snoozeUntilReconnect,
            timedSnoozeActive = !prefs.snoozeUntilReconnect && prefs.snoozeUntil > now,
            callRequiresPolling = music.isInCall() && modeListener == null,
            plannedDelayMs = nextCheckDelay(now),
            askHold = AskOnConnectPolicy.askHold(askEpisode, askBlipPending()),
            quietHold = isQuietNow(),
            timedSnoozeAlarmArmed = SnoozePolicy.isAlarmArmed(
                snoozeAlarmAtMs, prefs.snoozeUntil, prefs.snoozeUntilReconnect, now,
            ),
            capPollNeeded = DeviceProfiles.capsVolume(decision, effective(), music.isInCall()),
        )
        if (idleCheckDelay == null) cancelCheck()
        else scheduleNext(idleCheckDelay)
        updateWakeLock()
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        music = MusicController(this)
        // Stato live di un'istanza precedente nello stesso processo: non vale più,
        // finché il primo controllo non ne pubblica uno nuovo resta il generico salvato.
        LiveStatus.clear()
        createChannel()
        // Domanda di un servizio precedente (Piano N° 25): l'episodio è solo in memoria, la
        // notifica rimasta non deve restare a chiedere per un episodio che non esiste più.
        getSystemService(NotificationManager::class.java).cancel(ASK_NOTIFICATION_ID)
        // Avviso di ripartenza di un servizio precedente (Piano N° 39): episodio solo
        // in memoria, la notifica rimasta non deve restare toccabile a vuoto.
        getSystemService(NotificationManager::class.java).cancel(LAUNCH_FALLBACK_NOTIFICATION_ID)
        // Valore salvato prima di un riavvio del telefono: non vale più.
        val keepNoisy = OutputPolicy.keepsSavedNoisy(
            prefs.lastNoisyElapsed, SystemClock.elapsedRealtime(), prefs.lastNoisyBoot, bootCount()
        )
        if (!keepNoisy) prefs.lastNoisyElapsed = 0L
        dropStaleSnooze(SystemClock.elapsedRealtime())
        // Attesa dopo un aggiornamento salvata da un servizio precedente (Piano N° 37): solo dello stesso
        // boot, non finita e non oltre un intervallo massimo; altrimenti tolta anche dal disco.
        val restoredUpdate = StartupHold.restoreUpdate(
            prefs.startupUpdateUntilElapsed, prefs.startupUpdateBoot, bootCount(),
            SystemClock.elapsedRealtime(), Prefs.MAX_INTERVAL_S * 1000L,
        )
        startupHold = StartupHold(updateUntilMs = restoredUpdate)
        if (restoredUpdate == 0L && prefs.startupUpdateUntilElapsed != 0L) prefs.setStartupUpdate(0L, -1)
        // Le uscite presenti all'avvio non sono "nuove connessioni".
        knownOutputIds += music.outputDevices().map { it.id }
        outputKind = music.currentOutputKind()
        // Dispositivo attivo all'avvio; uno esterno è «visto» (Piano N° 10, mai l'altoparlante).
        activeKey = music.activeOutputKey(outputKind, null)
        if (OutputPolicy.isExternal(outputKind)) activeKey?.let(::rememberDevice)
        lastCarMode = music.isCarMode()
        if (lastCarMode) carModeEnteredAt = SystemClock.elapsedRealtime()
        // Solo AudioDeviceCallback, nessun receiver ACL né BLUETOOTH_CONNECT (Piano N° 4): copre Bluetooth,
        // jack e USB, filtra le uscite audio e dà tipo e productName senza permessi; l'indirizzo (anonimizzato
        // senza permesso, ma stabile per dispositivo) c'è da Android 9, sotto la chiave è tipo + nome, solo in
        // memoria. Il nome del dispositivo non va mai in stato, notifica o registro.
        outputCallback = music.registerOutputCallback(handler, ::onOutputsAdded, ::onOutputsRemoved)
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY).apply {
            addAction(UiModeManager.ACTION_ENTER_CAR_MODE)
            addAction(UiModeManager.ACTION_EXIT_CAR_MODE)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, noisyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (!BuildConfig.HAS_MEDIA_LISTENER) {
            // Spotify invia il broadcast implicitamente; resta registrato solo per la durata del servizio.
            val spotifyFilter = IntentFilter(SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED).apply {
                addAction(SpotifyBroadcastPolicy.ACTION_METADATA_CHANGED)
            }
            ContextCompat.registerReceiver(
                this, spotifyBroadcastReceiver, spotifyFilter, ContextCompat.RECEIVER_EXPORTED,
            )
            spotifyBroadcastRegistered = true
            // Sticky per singola azione: la registrazione col filtro a due azioni
            // restituisce un solo Intent sticky (o stato o titolo, mai entrambi),
            // quindi si interrogano gli sticky azione per azione con ricevitore
            // nullo, prima il titolo e poi lo stato (il dedup SPOT nasce col titolo); seminano stato/dedup e titolo senza riga SPOT (vedi
            // handleSpotifyBroadcast). Anche l'interrogazione passa da
            // ContextCompat con RECEIVER_EXPORTED: con targetSdk 35 la forma
            // nuda senza flag su azioni non di sistema rischia una
            // SecurityException su Android 14+ già in onCreate.
            ContextCompat.registerReceiver(
                this, null, IntentFilter(SpotifyBroadcastPolicy.ACTION_METADATA_CHANGED),
                ContextCompat.RECEIVER_EXPORTED,
            )?.let { handleSpotifyBroadcast(it, sticky = true) }
            ContextCompat.registerReceiver(
                this, null, IntentFilter(SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED),
                ContextCompat.RECEIVER_EXPORTED,
            )?.let { handleSpotifyBroadcast(it, sticky = true) }
        }
        playbackCallback = music.registerPlaybackCallback(handler) { relevantPlaybackChanged ->
            if (!destroyed) {
                handler.removeCallbacks(pauseProbeRunnable)
                handler.postDelayed(pauseProbeRunnable, PAUSE_PROBE_DELAY_MS)
                if (relevantPlaybackChanged) {
                    if (music.hasMediaOrGamePlayback()) {
                        cancelPauseConfirm()
                        pauseDetector.reset()
                    }
                    postCheck()
                }
                // Senza listener (sotto Android 12): una chiamata iniziata tra due controlli.
                // Solo la prima volta, così i cambi successivi non rimandano all'infinito il controllo.
                if (modeListener == null && !lastSeenInCall && music.isInCall()) onCallSeen()
                if (music.isLocalMusicActive()) {
                    // Musica partita da sola o a mano: la domanda non serve più (Piano N° 25).
                    clearAskEpisode()
                    clearLaunchFallback()
                    clearRelaunchBackoffIfSelectedPlays()
                    // Musica partita entro 30 s da un tentativo finito in caricamento dopo un comando: arma.
                    val afterStillStarting = pauseArming.onPlayingSeen(SystemClock.elapsedRealtime())
                    if (afterStillStarting) showPlayingToDetector(SystemClock.elapsedRealtime())
                    // Prima nota dopo la connessione: dopo un comando di AlwaysMu o partita da sola.
                    if (awaitingFirstNote) {
                        noteFirstMusic(FirstNote.who(attemptInProgress && budget.steps.isNotEmpty(), afterStillStarting))
                    }
                }
            }
        }
        lastSeenInCall = music.isInCall()
        modeListener = music.addModeListener(::onModeChanged)
        // Rete (Piano N° 26): stato iniziale letto prima di registrare il callback, con la stessa
        // transizione del callback e del controllo ([onNetworkSeen]): un OFFLINE letto qui resta
        // «assente vista», così il ritorno della rete ricontrolla. Il ricontrollo qui non serve
        // (il servizio controlla comunque all'avvio). Il callback si registra sempre.
        onNetworkSeen(music.networkState())
        networkCallback = music.registerNetworkCallback(handler, ::onNetworkStateChanged)
        log(LogType.SERVICE_ON)
        // Telefono appena acceso con cuffie o auto già collegate (prima che partisse AlwaysMu):
        // vale come una connessione; la pausa «fino alla connessione» di un altro boot si toglie.
        val now = SystemClock.elapsedRealtime()
        val external = OutputPolicy.isExternal(outputKind)
        if (SnoozePolicy.clearReconnectAtStartup(prefs.snoozeUntilReconnect, external, now, prefs.snoozeBoot, bootCount())) {
            prefs.clearSnooze()
        }
        // Pausa a tempo ancora valida dello stesso boot (riavvio del servizio, Piano
        // N° 18): allarme riarmato alla scadenza; a controllo fermo nessun allarme
        // resta da un'istanza precedente (lo cancella anche la consegna, sotto).
        if (prefs.enabled) syncSnoozeAlarm(now) else cancelSnoozeAlarm()
        if (ConnectGrace.startupConnect(external, now)) {
            log(LogType.OUTPUT_ON, detail = outputKind.name, name = activeKey?.name.orEmpty())
            // Uscita esterna già collegata entro 5 min dal boot: connessione di avvio, si arma
            // la domanda se il dispositivo la chiede (Piano N° 25). A già collegato oltre quella
            // finestra (attivazione del servizio) non si arma nulla.
            armAsk(activeKey)
            openConnectGrace(outputKind, now, resetRelaunchBackoff = false)
        }
        flushLog()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Avviso di ripartenza (Piano N° 39) in testa, prima che il percorso
        // normale segni il servizio attivo: il tocco non riaccende un controllo
        // fermo e la chiusura non fa partire controlli.
        if (intent?.action == ACTION_LAUNCH_FALLBACK_TAP) {
            if (!prefs.enabled) {
                clearLaunchFallback()
                stopSelf()
                return START_NOT_STICKY
            }
            // Valido: consuma l'episodio e arma la finestra del tocco; sconosciuto
            // o scaduto: nessun privilegio. In entrambi i casi decide il controllo
            // normale qui sotto, con tutte le guardie fresche e nessun bypass di
            // pausa, chiamata, ore di silenzio o domanda alla connessione.
            val sent = intent.getStringExtra(LaunchFallbackTapActivity.EXTRA_DISPATCH)
            onLaunchFallbackTap(
                intent.getLongExtra(EXTRA_LAUNCH_FALLBACK_EPISODE, -1L),
                LaunchFallbackPolicy.parseDispatch(sent),
            )
        }
        if (intent?.action == ACTION_LAUNCH_FALLBACK_DISMISS) {
            if (!prefs.enabled) {
                clearLaunchFallback()
                stopSelf()
                return START_NOT_STICKY
            }
            // Chiusura di un episodio presentato: consumata senza controlli.
            // Episodio sconosciuto (processo ricreato): controllo normale sotto.
            if (onLaunchFallbackDismiss(intent.getLongExtra(EXTRA_LAUNCH_FALLBACK_EPISODE, -1L))) {
                return START_STICKY
            }
        }
        if (intent?.action == ACTION_STOP) {
            // «Ferma»: osservazione del brano annullata senza riga e ultimo
            // brano visto azzerato (Piano N° 22).
            clearTrackObservation()
            music.clearLastTrack()
            // «Ferma» chiude la sorveglianza del volume (Piano N° 11), salvando
            // l'eventuale cambio a mano già visto se il profilo lo chiede.
            finishVolumeGuard()
            cancelPendingVolumeApply()
            cancelVolumeNudge(updateWake = false)
            // «Ferma» annulla anche la decisione sul volume alla disconnessione (Piano N° 30).
            cancelVolumeDisconnect(updateWake = false)
            prefs.enabled = false
            cancelQuietAlarm()
            cancelSnoozeAlarm()
            clearAskEpisode()
            clearLaunchFallback()
            // «Ferma»: candidato e pending Home azzerati subito (Piano N° 40).
            clearHomeReturn()
            getSystemService(NotificationManager::class.java).cancel(RETRY_FAILURE_NOTIFICATION_ID)
            // «Ferma» toglie anche la pausa temporanea: al prossimo avvio si riparte da zero.
            prefs.clearSnooze()
            // Titolo Spotify e dedup SPOT azzerati subito, anche se l'istanza sopravvive
            // fino a onDestroy: un riavvio riparte dallo sticky, non dal testo di prima.
            music.clearSpotifyBroadcastState()
            lastSpotifyLogKey = null
            lastSpotifyLogAtMs = null
            CheckSchedule.clear()
            setStatus(getString(R.string.status_service_stopped))
            // Niente più comandi, controlli né wake lock dopo «Ferma», neanche prima di onDestroy.
            cancelAttempt()
            handler.removeCallbacksAndMessages(null)
            releaseWakeLock()
            stopSelf()
            return START_NOT_STICKY
        }
        // Allarme di inizio/fine fascia (Piano N° 16): se il controllo è fermo non lo
        // riaccende (l'allarme può restare da un'istanza precedente); se è attivo il
        // controllo postato sotto rivaluta tutto, motivo RESTART (attesa all'avvio intatta).
        // L'allarme consegnato è consumato: stato azzerato a sconosciuto, così se
        // l'orologio torna indietro prima della stessa transizione il controllo da
        // TIME_CHANGED la riprogramma invece di credere l'allarme ancora programmato.
        if (intent?.action == ACTION_QUIET_TRANSITION) {
            if (!prefs.enabled) {
                cancelQuietAlarm()
                stopSelf()
                return START_NOT_STICKY
            }
            quietAlarmAtMs = QuietHoursPolicy.ALARM_UNKNOWN_MS
        }
        // Allarme di fine pausa a tempo (Piano N° 18): solo un risveglio. Se il
        // controllo è fermo non lo riaccende; se è attivo il controllo postato sotto
        // rivaluta tutto da capo (chiamata, pausa dopo la perdita, silenzio, «chiedi»:
        // nessun bypass), motivo RESTART (attesa all'avvio intatta). Se nel frattempo
        // la pausa si è allungata, quel controllo riarma alla nuova scadenza e non
        // avvia nulla. L'allarme consegnato è consumato: stato azzerato a sconosciuto.
        if (intent?.action == ACTION_SNOOZE_END) {
            if (!prefs.enabled) {
                cancelSnoozeAlarm()
                stopSelf()
                return START_NOT_STICKY
            }
            snoozeAlarmAtMs = SnoozePolicy.ALARM_UNKNOWN_MS
        }
        when (intent?.action) {
            ACTION_SNOOZE_15 -> {
                log(LogType.SNOOZE, detail = "M15", value = 15)
                snooze(SnoozePolicy.SHORT_MS)
            }
            ACTION_SNOOZE_60 -> {
                log(LogType.SNOOZE, detail = "M60", value = 60)
                snooze(SnoozePolicy.LONG_MS)
            }
            ACTION_SNOOZE_RECONNECT -> {
                log(LogType.SNOOZE, detail = "RECONNECT")
                cancelPending()
                lastSnoozeActionAt = SystemClock.elapsedRealtime()
                prefs.setReconnectSnooze(bootCount())
                // «Fino alla connessione» non ha allarme: quello a tempo si cancella.
                syncSnoozeAlarm()
                // Ingresso in pausa: l'avviso di ripartenza si cancella subito (Piano N° 39).
                clearLaunchFallback()
                // Ingresso in pausa: anche candidato e pending Home (Piano N° 40).
                clearHomeReturn()
                pauseIfPlaying()
            }
            ACTION_RESUME -> {
                log(LogType.RESUME)
                cancelPauseConfirm()
                pauseDetector.reset()
                prefs.clearSnooze()
                syncSnoozeAlarm()
                // «Riprendi» è anche l'uscita da un «Non ora» (Piano N° 25): chiude l'episodio e
                // il controllo postato sotto rivaluta i guard e avvia.
                clearAskEpisode()
            }
            // Risposta alla domanda (Piano N° 25): «Avvia» chiude l'episodio e il controllo
            // postato sotto rivaluta tutti i guard; «Non ora» (anche swipe, deleteIntent)
            // sopprime gli avvii finché il dispositivo resta collegato. ACTION_CHECK_NOW invece
            // non chiude nulla: passa dal cancello come un controllo normale.
            ACTION_ASK_PLAY -> onAskAnswer(intent.getLongExtra(EXTRA_ASK_EPISODE, -1L), play = true)
            ACTION_ASK_SKIP -> onAskAnswer(intent.getLongExtra(EXTRA_ASK_EPISODE, -1L), play = false)
            // «Apri app» (Piano N° 25): l'app la apre AskOpenActivity; qui vale «Non ora».
            ACTION_ASK_OPEN -> onAskAnswer(intent.getLongExtra(EXTRA_ASK_EPISODE, -1L), play = false, opened = true)
        }
        // Perché è partito (Piano N° 37): boot e aggiornamento aspettano, l'utente e le azioni della
        // notifica (senza extra = USER) tolgono l'attesa, un riavvio di Android la lascia com'è.
        val now = SystemClock.elapsedRealtime()
        val reason = StartReason.parse(intent?.getStringExtra(EXTRA_REASON), intent != null)
        updateStartupHold(StartupHold.onStart(startupHold, reason, now, prefs.intervalSeconds * 1000L))
        // Nella riga l'attesa del solo motivo arrivato, non quella complessiva.
        if (reason == StartReason.BOOT || reason == StartReason.UPDATE) {
            log(LogType.HOLD, detail = reason.name, value = StartupHold.remainingFor(startupHold, reason, now))
        }
        startCommandSeen = true
        flushLog()

        startInForeground(getString(R.string.notif_starting))
        prefs.enabled = true

        // Avvio, riavvio (START_STICKY → intent null) o "Controlla ora": controllo subito.
        postCheck()
        return START_STICKY
    }

    override fun onDestroy() {
        // Osservazione del brano annullata senza riga, ultimo brano azzerato (N° 22).
        clearTrackObservation()
        music.clearLastTrack()
        // Sorveglianza del volume chiusa e observer tolto (Piano N° 11).
        finishVolumeGuard()
        cancelPendingVolumeApply()
        cancelVolumeNudge(updateWake = false)
        cancelVolumeDisconnect(updateWake = false)
        destroyed = true
        cancelQuietAlarm()
        cancelSnoozeAlarm()
        // Anche «Ferma» dall'app (stopService): la domanda si cancella con l'episodio.
        clearAskEpisode()
        clearLaunchFallback()
        // Distruzione: candidato e pending Home azzerati (Piano N° 40).
        clearHomeReturn()
        // Un tentativo in corso finisce nel log come annullato.
        cancelAttempt()
        // Qui e non solo su ACTION_STOP: anche «Ferma» dall'app (stopService).
        log(LogType.SERVICE_OFF)
        flushLog()
        outputCallback?.let { music.unregisterOutputCallback(it) }
        outputCallback = null
        playbackCallback?.let { music.unregisterPlaybackCallback(it) }
        playbackCallback = null
        networkCallback?.let { music.unregisterNetworkCallback(it) }
        networkCallback = null
        modeListener?.let { music.removeModeListener(it) }
        modeListener = null
        music.stopWatchingSessions()
        try {
            unregisterReceiver(noisyReceiver)
        } catch (_: IllegalArgumentException) {
        }
        if (spotifyBroadcastRegistered) {
            unregisterReceiver(spotifyBroadcastReceiver)
            spotifyBroadcastRegistered = false
        }
        music.clearSpotifyBroadcastState()
        lastSpotifyLogKey = null
        lastSpotifyLogAtMs = null
        // Stato live azzerato: nell'app resta il generico persistito, senza testo libero.
        LiveStatus.clear()
        // Nessun collegamento della ripresa resta aperto (nessuna ServiceConnection persa).
        music.closeBrowser()
        handler.removeCallbacksAndMessages(null)
        // Né ultimo né prossimo controllo con il servizio distrutto (Piano N° 55).
        CheckSchedule.clear()
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ------------------------------------------------------------------
    // Uscita audio
    // ------------------------------------------------------------------

    private fun onOutputsAdded(added: List<OutputDevice>) {
        if (destroyed) return
        val fresh = OutputPolicy.newExternal(added, knownOutputIds, Build.VERSION.SDK_INT)
        knownOutputIds += added.map { it.id }
        observeFallbackOnArrival(fresh.firstOrNull()?.let { music.deviceKeyOf(it) }, SystemClock.elapsedRealtime())
        // Ultimo dispositivo collegato: decide l'uscita attiva quando l'instradamento non si sa (Piano N° 10).
        fresh.firstOrNull()?.let { music.deviceKeyOf(it) }?.let { lastConnectedKey = it }
        // Un'uscita nuova ferma i ricontrolli dell'instradamento: il tipo si rilegge qui.
        handler.removeCallbacksAndMessages(ROUTING_TOKEN)
        refreshOutput()
        if (fresh.isNotEmpty()) onOutputConnected(fresh.first())
    }

    private fun onOutputsRemoved(removed: List<OutputDevice>) {
        if (destroyed) return
        val now = SystemClock.elapsedRealtime()
        lastOutputEventAt = now
        // Evento reale di scollegamento (Piano N° 30): solo uscite esterne rimosse.
        lastDisconnectEventAtMs = now
        lastDisconnectEventKeys = removed
            .filter { OutputPolicy.isExternal(OutputPolicy.classify(it.type, Build.VERSION.SDK_INT)) }
            .mapNotNull { music.deviceKeyOf(it) }
            .toSet()
        knownOutputIds -= removed.map { it.id }.toSet()
        // Un ricollegamento dopo una rimozione non è un doppione (entro 5 s è un lampo).
        removed.forEach { connectDedupe.onRemoved(it.key, now) }
        // Azzerata solo se nessuna uscita rimasta è lo stesso apparecchio (A2DP e LE cadono uno alla volta).
        lastConnectedKey = DeviceProfiles.lastConnectedAfterRemoval(
            lastConnectedKey, removed, music.outputDevices(), Build.VERSION.SDK_INT,
        )
        // Nel registro tipo di uscita e nome del dispositivo (Piano N° 7), mai l'indirizzo.
        removed.firstOrNull { OutputPolicy.isExternal(OutputPolicy.classify(it.type, Build.VERSION.SDK_INT)) }?.let {
            val kind = OutputPolicy.classify(it.type, Build.VERSION.SDK_INT)
            log(LogType.OUTPUT_OFF, detail = kind.name, name = music.deviceKeyOf(it)?.name.orEmpty())
            awaitingFirstNote = false
        }
        val before = outputKind
        // Stesso istante della rimozione: un ingresso in modalità auto visto qui non la segue mai.
        // Scollegamento del dispositivo della domanda (Piano N° 25): refreshOutput conserva
        // l'episodio in attesa di un ricollegamento lampo (anche dopo un «Non ora»); se resta
        // attivo (A2DP e LE dello stesso apparecchio) l'episodio resta com'è.
        refreshOutput(now)
        confirmPendingLoss(now)
        if (OutputPolicy.needsRoutingRetry(removed, before, outputKind, Build.VERSION.SDK_INT)) {
            handler.removeCallbacksAndMessages(ROUTING_TOKEN)
            routingRemovedAt = now
            routingKindAtRemoval = outputKind
            scheduleRoutingRetry(now)
        }
        flushLog()
    }

    private fun refreshOutput(now: Long = SystemClock.elapsedRealtime()) {
        val before = outputKind
        val beforeKey = activeKey
        // Finestra di sorveglianza o applicazione in attesa a inizio refresh:
        // l'uscita non è stabile per l'osservazione del Piano N° 30.
        // Anche la ri-sincronizzazione in corso (Piano N° 43) conta come
        // sorveglianza attiva: il passo non è un volume stabile.
        val guardWasActive = volumeGuard != null || pendingVolumeNudge != null ||
            cancelledVolumeNudgeAwaitingReturn?.let { matchesKey(it.key, activeKey) } == true
        val pendingApplyWasActive = pendingVolumeApply != null
        outputKind = music.currentOutputKind()
        activeKey = music.activeOutputKey(outputKind, lastConnectedKey)
        if (OutputPolicy.clearsNoisyHold(before, outputKind)) lastNoisyAt = 0L
        if (OutputPolicy.isLoss(before, outputKind)) {
            // Perdita dell'uscita: osservazione del brano annullata senza riga (N° 22).
            clearTrackObservation()
            // La musica che si ferma perché cuffie o auto si scollegano non è una pausa dell'utente.
            pauseDetector.reset()
            cancelPauseConfirm()
            pauseArming.disarm()
            // La pausa dopo la perdita va all'app del dispositivo perso (Piano N° 10).
            lossKey = beforeKey
        }
        // Android Auto: l'ingresso in modalità auto vale come una connessione (anche per la finestra).
        // Conta il passaggio della modalità, non il tipo d'uscita (l'A2DP che sparisce in auto non è
        // una connessione). Se la finestra è ancora aperta (Bluetooth dell'auto appena collegato) resta.
        val car = music.isCarMode()
        if (lastCarMode && !car) carModeExitedAt = now
        val entered = SnoozePolicy.isCarModeEntry(lastCarMode, car)
        lastCarMode = car
        if (entered) {
            carModeEnteredAt = now
            log(LogType.OUTPUT_ON, detail = OutputKind.CAR.name)
            resetPauseWatch()
            // Uscita e rientro della modalità auto entro 5 s: la pausa resta. Anche con la modalità auto (o
            // l'autoradio rimasta in Bluetooth) disattivata: lì AlwaysMu non avvia nulla (Piano N° 10).
            // Alle stesse condizioni finisce l'attesa dopo un aggiornamento (Piano N° 37).
            if (DeviceProfiles.connectEndsSnooze(!ConnectGrace.withinBlip(carModeExitedAt, now), effective().enabled)) {
                endSnoozeOnConnect()
                updateStartupHold(StartupHold.onConnect(startupHold))
            }
            // Riga «Modalità auto» solo con Android Auto senza Bluetooth visibile (Piano N° 10).
            if (outputKind == OutputKind.CAR) rememberDevice(DeviceKey.CAR)
            if (ConnectGrace.reopensOnCarMode(connectedAt, now, graceMs)) {
                // Ingresso in modalità auto come connessione vera (Piano N° 25): si arma la
                // domanda del dispositivo attivo (modalità auto o autoradio Bluetooth). Con la
                // finestra ancora aperta l'episodio del Bluetooth appena collegato resta.
                armAsk(activeKey)
                openConnectGrace(OutputKind.CAR, now, resetRelaunchBackoff = true)
            }
        }
        // Volume alla disconnessione (Piano N° 30): se il dispositivo del
        // pending è tornato attivo (ricollegamento lampo o instradamento
        // tornato su di lui) la decisione si annulla; altrimenti un cambio
        // di attivo da un'uscita esterna con modo diverso da «lascia» può
        // armare il pending, solo da un evento reale di scollegamento di
        // quel dispositivo (mai da un cambio di instradamento manuale con
        // il Bluetooth ancora collegato, mai all'ingresso in modalità auto).
        pendingVolumeDisconnect?.let { if (matchesKey(it.key, activeKey)) cancelVolumeDisconnect() }
        maybeScheduleVolumeDisconnect(beforeKey, now, enteredCar = entered)
        val decision = startDecision(now)
        if (attemptInProgress && decision != OutputDecision.ALLOW) {
            cancelAttempt(statusFor(decision, now))
        }
        // Dispositivo attivo cambiato durante il tentativo con app, volume o attivo sì/no diversi (Piano N° 10):
        // annullato e riprovato entro 2 s con le impostazioni nuove. Senza profili succede solo se l'utente
        // cambia app o volume generali durante il tentativo (anche dalla schermata «Dispositivi»): si riparte con quelli.
        if (DeviceProfiles.cancelsAttempt(attemptInProgress, attemptEff, effective())) {
            cancelAttempt(getString(R.string.status_device_changed))
            scheduleNext(DeviceProfiles.retryAfterChangeMs(prefs.intervalSeconds * 1000L))
        }
        if (OutputPolicy.isAllowedOutput(outputKind, prefs.startOutput)) {
            resetLossWatch()
            unconfirmedLossAt = 0L
        } else if (OutputPolicy.lostAllowedOutput(before, outputKind, prefs.startOutput)) {
            // Uscita ammessa persa: osservazione del brano annullata senza riga (N° 22).
            clearTrackObservation()
            // Solo perdite dovute a un evento reale: non chi sposta di proposito l'audio sull'altoparlante.
            // Senza evento recente la perdita resta in sospeso finché un evento non la conferma.
            if (OutputPolicy.lossFromEvent(lastOutputEventAt, now)) startLossWatch(now, now)
            else unconfirmedLossAt = now
        }
        // Sorveglianza del volume (Piano N° 11): se il dispositivo attivo non è più
        // quello sorvegliato la finestra si chiude (salvando l'ultimo valore osservato,
        // non quello dell'uscita nuova) e l'applicazione in attesa si annulla.
        volumeGuard?.let { if (!matchesKey(it.outputKey, activeKey)) finishVolumeGuard() }
        pendingVolumeApply?.let { if (!matchesKey(it.key, activeKey)) cancelPendingVolumeApply() }
        // Cambio di uscita o di connessione: la ri-sincronizzazione in
        // corso (Piano N° 43) si annulla, mai ripiego su chiave o
        // connessione fresche.
        pendingVolumeNudge?.let {
            if (!matchesKey(it.key, activeKey) || it.connectionId != volumeConnectionId) {
                cancelVolumeNudge()
            }
        }
        // Ritorno del dispositivo di una cancellazione rimandata (Piano
        // N° 43): la decisione sull'atteso si prende ora, sul suo volume,
        // prima dell'osservazione stabile e di ogni applicazione.
        resolveCancelledVolumeNudgeOnReturn()
        // Osservazione del volume su uscita attiva stabile (Piano N° 30):
        // ai controlli e ai refresh con attivo invariato, mai nella finestra
        // di sorveglianza del Piano N° 11.
        observeStableVolume(beforeKey, now, guardWasActive, pendingApplyWasActive)
        // Cambio dell'app effettiva durante l'osservazione del brano (N° 22):
        // annullata senza riga, il confronto non appartiene più all'app scelta.
        trackObservation?.let { if (effectivePackage() != it.pkg) clearTrackObservation() }
        // «Chiedi alla connessione» (Piano N° 25): cambio di dispositivo attivo visto qui, da
        // qualunque evento (rimozione, noisy, ricontrollo dell'instradamento, controllo). Poi
        // l'attesa del nuovo attivo, se si era collegato mentre un altro era attivo: si arma
        // qui, dopo l'eventuale chiusura dell'episodio precedente, prima che il controllo
        // arrivi al cancello e avvii su di lui senza chiedere.
        onAskOutputChanged(beforeKey, now)
        activatePendingAsk()
    }

    /** Un evento di uscita conferma una perdita vista prima (es. dal controllo periodico). */
    private fun confirmPendingLoss(now: Long) {
        if (lossAt == 0L && !OutputPolicy.isAllowedOutput(outputKind, prefs.startOutput) &&
            OutputPolicy.confirmsLoss(unconfirmedLossAt, now)
        ) {
            startLossWatch(unconfirmedLossAt, now)
            unconfirmedLossAt = 0L
        }
    }

    /** Perdita di cuffie o auto: controlli a 1, 5, 12 e 19 s dalla perdita (nessun ciclo stretto). */
    private fun startLossWatch(lossAtMs: Long, now: Long) {
        resetLossWatch()
        lossAt = lossAtMs
        for (delay in OutputPolicy.lossCheckDelays(lossAtMs, now)) {
            HandlerCompat.postDelayed(handler, lossCheckRunnable, LOSS_TOKEN, delay)
        }
        // Sorveglianza in corso: CPU sveglia per i controlli a 1, 5, 12 e 19 s.
        updateWakeLock()
    }

    private fun resetLossWatch() {
        handler.removeCallbacksAndMessages(LOSS_TOKEN)
        lossAt = 0L
        lossPaused = false
    }

    /**
     * Se dopo una perdita la musica suona ancora dall'altoparlante (anche partita in ritardo),
     * una sola pausa. true se l'ha messa in pausa.
     */
    private fun checkLossPause(): Boolean {
        if (!OutputPolicy.lossPauseDue(lossAt, SystemClock.elapsedRealtime(), lossPaused)) return false
        val shouldPause = OutputPolicy.shouldPauseAfterLoss(
            outputKind, prefs.startOutput, music.isLocalMusicActive(), music.isInCall()
        )
        if (!shouldPause) return false
        lossPaused = true
        // L'app avviata da AlwaysMu sul dispositivo perso, altrimenti quella scelta per lui.
        music.pausePlayback(
            DeviceProfiles.lossPausePackage(budget.pkg, attemptKey, lossKey)
                ?: packageFor(effectiveFor(lossKey).appKey)
        )
        setStatus(getString(R.string.status_paused_on_loss))
        return true
    }

    /** Numero di boot del telefono (-1 se non disponibile). */
    private fun bootCount(): Int = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)

    /** Testo di stato per una decisione che non permette di avviare la musica. */
    private fun statusFor(decision: OutputDecision, now: Long): String? = when (WakePolicy.waitStatus(decision)) {
        null -> null
        WaitStatus.SAVING -> getString(R.string.status_saving_wait)
        WaitStatus.HOLD_AFTER_NOISY -> {
            // Con un'uscita esterna ancora vista subito dopo il noisy restano al massimo 2 s, non 5 min.
            val leftS = ((OutputPolicy.holdRemainingMs(outputKind, lastNoisyAt, now) + 999) / 1000).toInt()
            getString(R.string.status_hold_after_noisy, Prefs.formatInterval(leftS))
        }
        // Solo il tipo d'uscita, mai il nome del dispositivo.
        WaitStatus.DEVICE_OFF -> getString(R.string.status_device_off, outputLabel(outputKind))
    }

    /**
     * Nuova attesa all'avvio (Piano N° 37): la fine dell'attesa dopo un aggiornamento, se cambia, si salva
     * col numero di boot (anche 0 per USER e per una connessione vera); quella del boot resta in memoria.
     */
    private fun updateStartupHold(h: StartupHold) {
        if (h.updateUntilMs != startupHold.updateUntilMs) prefs.setStartupUpdate(h.updateUntilMs, bootCount())
        startupHold = h
    }

    /** Testo di stato dell'attesa all'avvio (Piano N° 37) con [leftMs] che restano. */
    private fun startupStatus(leftMs: Long): String {
        val leftS = ((leftMs + 999) / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return when (startupHold.reason) {
            StartReason.UPDATE -> getString(R.string.status_startup_update, Prefs.formatInterval(leftS))
            else -> getString(R.string.status_startup_boot, leftS)
        }
    }

    /**
     * Cuffie o auto appena collegate: l'attesa dopo lo scollegamento non serve più. Solo una
     * connessione vera ([ConnectGrace.endsSnooze]) toglie la pausa «fino alla connessione» e quella
     * automatica; un ricollegamento entro 5 s dalla rimozione apre solo la finestra; un doppione dello
     * stesso dispositivo entro 3 s o la stessa uscita che ricompare in modalità auto non fanno nulla.
     */
    private fun onOutputConnected(device: OutputDevice) {
        val now = SystemClock.elapsedRealtime()
        lastNoisyAt = 0L
        // Nel registro tipo di uscita e nome del dispositivo (Piano N° 7), mai l'indirizzo.
        val kind = OutputPolicy.classify(device.type, Build.VERSION.SDK_INT)
        // Chiave del dispositivo (Piano N° 10): solo in memoria e in alwaysmu_devices.
        val key = music.deviceKeyOf(device)
        // Letti prima di accept (che segna la connessione accettata).
        // Rimozioni fino a 5 s prima dell'ingresso: l'A2DP dell'auto cade spesso nello stesso evento.
        val reappear = lastCarMode &&
            connectDedupe.removedSince(device.key, ConnectGrace.carReappearSince(carModeEnteredAt))
        val blip = connectDedupe.isBlip(device.key, now)
        val added = ConnectGrace.classifyAdded(reappear, connectDedupe.accept(device.key, now), blip)
        resetPauseWatch()
        // Un dispositivo disattivato non toglie le pause; la finestra si apre comunque (Piano N° 10, P3).
        // Alle stesse condizioni finisce l'attesa dopo un aggiornamento; quella del boot resta (Piano N° 37).
        if (DeviceProfiles.connectEndsSnooze(ConnectGrace.endsSnooze(added), effectiveFor(key).enabled)) {
            endSnoozeOnConnect()
            updateStartupHold(StartupHold.onConnect(startupHold))
        }
        if (!ConnectGrace.opensGrace(added)) {
            log(LogType.OUTPUT_DUP, detail = kind.name)
            flushLog()
            return
        }
        log(LogType.OUTPUT_ON, detail = kind.name, name = key?.name.orEmpty())
        key?.let(::rememberDevice)
        // Solo una connessione vera arma la domanda (Piano N° 25); un lampo, un doppione o una
        // ricomparsa in modalità auto no. Sostituisce l'episodio precedente solo se il nuovo
        // dispositivo è quello attivo: se si collega mentre un altro è attivo non tocca
        // l'episodio corrente (nemmeno un «Non ora») e con l'opt-in acceso la domanda resta in
        // attesa della sua attivazione, senza opt-in o disattivato si ignora. Eccezione: lo
        // stesso dispositivo che torna entro la finestra del lampo (anche se la classificazione
        // dice CONNECT, es. noisy senza rimozione) ripristina l'episodio conservato, «Non ora»
        // compreso: armAsk lo riconosce e non riarma.
        if (added == AddedOutput.CONNECT) armAsk(key)
        // Un lampo riapre la finestra ma non azzera il backoff delle aperture.
        // Attesa del dispositivo che si collega (anche se non è ancora quello attivo).
        openConnectGrace(
            kind, now, resetRelaunchBackoff = ConnectGrace.resetsRelaunchBackoff(added), graceKey = key
        )
        flushLog()
    }

    /**
     * Finestra di tolleranza (Piano N° 3 e 47): per qualche secondo nessun avvio, così l'autoradio
     * o l'app che riprende da sola fanno partire la musica senza contesa; poi un solo controllo,
     * subito se la finestra è 0. La pausa a tempo scelta dall'utente resta attiva.
     * Chi la chiama ha già tolto le pause che finiscono alla connessione ([endSnoozeOnConnect]).
     * Con [resetRelaunchBackoff] (connessione vera o ingresso in modalità auto) il backoff si azzera;
     * la presenza dell'uscita rilevata solo all'avvio apre la finestra senza azzerarlo. L'attesa e l'app che riprende da sola sono
     * quelle di [graceKey] (il dispositivo che si collega) o, senza, del dispositivo attivo (Piano N° 10).
     */
    private fun openConnectGrace(
        kind: OutputKind,
        now: Long,
        resetRelaunchBackoff: Boolean,
        graceKey: DeviceKey? = null,
    ) {
        if (destroyed) return
        // Nuova finestra di connessione: la sorveglianza del volume precedente si
        // chiude (Piano N° 11) e l'applicazione in attesa non vale più.
        finishVolumeGuard()
        cancelPendingVolumeApply()
        cancelVolumeNudge(updateWake = false)
        cancelAttempt()
        if (resetRelaunchBackoff) {
            clearRelaunchBackoff()
            volumeConnectionId++
            firstApplyFromIndex = null
            connectPreStartAtMs = 0L
            // Nuova connessione vera: una cancellazione rimandata della
            // connessione precedente non vale più (ambito nuovo, il piano
            // riapplica come sempre); un lampo invece la conserva.
            cancelledVolumeNudgeAwaitingReturn = null
        }
        // Volume alla disconnessione (Piano N° 30): una connessione vera
        // congela ora lo snapshot dell'uscita di ripiego dall'ultima
        // osservazione stabile, mai alla prima applicazione del volume;
        // lampo e avvio conservano lo stato o partono senza snapshot.
        beginVolumeConnection(graceKey ?: activeKey, now, freezeSnapshot = resetRelaunchBackoff)
        pauseArming.disarm()
        launchesSinceConnect = 0
        playPauseLock.onConnect()
        stillStartingStreak.reset()
        connectedAt = now
        val eff = effectiveFor(graceKey ?: activeKey)
        // Predefinita (Piano N° 42): risoluzione una sola volta, così
        // packages, prima nota e apprendimento dei tempi di connessione
        // restano coerenti sullo stesso pacchetto risolto ora (packages
        // vuota e chiave vuota se non risolta, mai la chiave speciale);
        // altre chiavi invariate con installedOrAllPackages.
        val isDefault = DefaultMusicAppPolicy.isDefaultKey(eff.appKey)
        val resolvedPackage = if (isDefault) packageFor(eff.appKey) else null
        val packages = if (isDefault) {
            listOfNotNull(resolvedPackage)
        } else {
            appFor(eff.appKey).installedOrAllPackages(packageManager)
        }
        connectedAppKey = if (isDefault) resolvedPackage.orEmpty() else eff.appKey
        connectedAppPackages = packages
        trackRef.capture(
            music, if (isDefault) resolvedPackage else appFor(eff.appKey).installedPackage(packageManager),
            prefs.diagGeneration,
        )
        val timingKey = graceKey ?: activeKey
        val timings = ConnectionTimingPolicy.timings(
            DeviceTimings.manualGraceSec(DeviceProfiles.find(DeviceProfileCodec.parse(prefs.deviceProfilesRaw), timingKey)),
            eff.graceSeconds, packages, DeviceTimings.samplesFor(prefs.deviceTimingsRaw, timingKey),
        )
        // Musica già in riproduzione alla connessione: la prima nota non è una partenza, nessuna misura.
        connectedProfileKey = DeviceTimings.recordKey(timingKey, music.isAnyMusicPlaying())
        graceMs = timings.connectionGraceMs
        pauseArmingGraceMs = timings.pauseArmingGraceMs
        log(LogType.GRACE, value = graceMs)
        awaitingFirstNote = true
        connectedKind = kind
        // Lampo del dispositivo della domanda (Piano N° 25): la finestra del lampo si allunga
        // fino a fine tolleranza (+1 s), così se l'instradamento torna su di lui solo a fine
        // finestra l'episodio è ancora conservato; se resta altrove, alla scadenza si chiude.
        if (askBlipUntilMs > 0L && askEpisode.phase != AskPhase.NONE) {
            val until = now + graceMs + ASK_BLIP_ROUTING_MS
            if (until > askBlipUntilMs) {
                askBlipUntilMs = until
                scheduleAskBlipExpiry(now)
            }
        }
        postCheck()
        updateWakeLock()
    }

    /**
     * Durante la finestra: nessun avvio e un solo controllo a fine finestra. Il Handler conta
     * l'uptime, che non avanza mai più in fretta di elapsedRealtime: il controllo non arriva prima
     * della fine (al più dopo, se il telefono dorme). true se la finestra è ancora aperta.
     */
    private fun holdForConnectGrace(now: Long): Boolean {
        val left = ConnectGrace.remainingMs(connectedAt, now, graceMs)
        if (left <= 0L) return false
        postCheck(left)
        if (SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now)) {
            // La pausa scelta dall'utente resta: lo stato dice quella, non l'attesa.
            setStatus(snoozeStatus(now))
        } else if (startDecision(now) == OutputDecision.DEVICE_OFF) {
            // Dispositivo disattivato: la finestra resta aperta, ma lo stato dice che qui non si avvia.
            setStatus(statusFor(OutputDecision.DEVICE_OFF, now)!!)
        } else {
            setStatus(getString(R.string.status_connect_grace, outputLabel(connectedKind), ((left + 999) / 1000).toInt()))
        }
        return true
    }

    /** Tipo d'uscita per lo stato e la notifica: mai il nome del dispositivo. */
    private fun outputLabel(kind: OutputKind): String = getString(
        when (kind) {
            OutputKind.BLUETOOTH -> R.string.output_kind_bluetooth
            OutputKind.WIRED -> R.string.output_kind_wired
            OutputKind.CAR -> R.string.output_kind_car
            else -> R.string.output_generic
        }
    )

    /**
     * Dopo la fine di una chiamata (Piano N° 36): per [AfterCall.SETTLE_MS] nessun avvio, così il
     * player può riprendere da solo; poi un solo controllo. true se l'attesa è ancora in corso.
     */
    private fun holdAfterCall(now: Long): Boolean {
        val left = AfterCall.settleRemainingMs(callEndedAt, now)
        if (left <= 0L) return false
        postCheck(left)
        if (SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now)) {
            setStatus(snoozeStatus(now))
        } else {
            setStatus(getString(R.string.status_after_call, ((left + 999) / 1000).toInt()))
        }
        return true
    }

    /** Da Android 12: il modo audio è cambiato (chiamata iniziata o finita). */
    private fun onModeChanged(mode: Int) {
        if (destroyed) return
        val inCall = AfterCall.isCallMode(mode)
        if (inCall) {
            if (!lastSeenInCall) log(LogType.CALL)
            lastSeenInCall = true
            // Chiamata: osservazione del brano annullata senza riga (N° 22).
            clearTrackObservation()
            // Ingresso in chiamata: candidato e pending Home azzerati (Piano N° 40).
            clearHomeReturn()
            // Mai musica in chiamata: un tentativo in corso si ferma subito.
            cancelAttempt(getString(R.string.status_in_call))
        } else if (AfterCall.isCallEnd(lastSeenInCall, inCall)) {
            log(LogType.CALL_END)
            callEndedAt = SystemClock.elapsedRealtime()
            lastSeenInCall = false
            postCheck()
        }
        flushLog()
    }

    /**
     * La rete predefinita è cambiata (Piano N° 26): transizione in [onNetworkSeen] e ricontrollo
     * subito quando la rete torna dopo un'assenza vista (anche OFFLINE → UNKNOWN → ONLINE) o
     * quando si toglie l'attesa per la rete. Mai azzerare tutto il backoff delle aperture: solo
     * l'attesa per la rete; lo stato lo scrive il controllo, che decide anche se avviare davvero.
     */
    private fun onNetworkStateChanged(state: NetworkState) {
        if (destroyed) return
        val t = onNetworkSeen(state)
        if ((t.clear || NetworkPolicy.waitsForNetwork(prefs.hasOfflineContent(appFor(effective().appKey).key))) &&
            t.recheck && prefs.enabled
        ) {
            postCheck()
        }
    }

    /**
     * Stato della rete visto da callback, lettura iniziale o controllo (Piano N° 26): una sola
     * transizione pura ([NetworkPolicy.onNetworkState]). Ricorda stato e «assente vista» e toglie
     * l'attesa per la rete (persistente, vale anche dopo la morte del processo) se la rete è
     * ONLINE: minimo di 5 min tra due aperture e fallimenti restano.
     */
    private fun onNetworkSeen(state: NetworkState): NetworkTransition {
        val backoff = relaunchBackoffState()
        val t = NetworkPolicy.onNetworkState(offlineSeenSinceOnline, lastNetworkState, state, backoff.offlineUntilMs > 0L)
        lastNetworkState = state
        offlineSeenSinceOnline = t.seen
        if (t.clear) saveRelaunchBackoff(RelaunchBackoff.onNetworkOnline(backoff))
        return t
    }

    /**
     * Chiamata vista fuori dal controllo periodico: annulla il tentativo e, senza listener del modo
     * audio, controlla al massimo ogni 5 s, così la fine della chiamata si vede presto.
     */
    private fun onCallSeen() {
        if (!lastSeenInCall) log(LogType.CALL)
        lastSeenInCall = true
        // Chiamata: osservazione del brano annullata senza riga (N° 22).
        clearTrackObservation()
        // Ingresso in chiamata: avviso di ripartenza cancellato (Piano N° 39).
        clearLaunchFallback()
        // Ingresso in chiamata: candidato e pending Home azzerati (Piano N° 40).
        clearHomeReturn()
        cancelAttempt(getString(R.string.status_in_call))
        if (modeListener == null) {
            postCheck(AfterCall.pollDuringCallMs(nextCheckDelay(SystemClock.elapsedRealtime())))
        }
    }

    /** Connessione di cuffie o auto (o ingresso in modalità auto): fine delle pause che lo prevedono. */
    private fun endSnoozeOnConnect() {
        if (SnoozePolicy.clearOnConnect(prefs.snoozeUntilReconnect, prefs.snoozeIsAuto)) {
            prefs.clearSnooze()
            // Notifica aggiornata subito: tornano le azioni di pausa.
            setStatus(getString(R.string.status_snooze_cleared))
        }
        // Pausa tolta: allarme cancellato. Pausa manuale a tempo rimasta: allarme
        // intatto alla sua scadenza (armamento idempotente, Piano N° 18).
        syncSnoozeAlarm()
    }

    /** Cambio di uscita: il rilevatore di pausa riparte da zero e la conferma in attesa si annulla. */
    private fun resetPauseWatch() {
        pauseDetector.reset()
        cancelPauseConfirm()
    }

    // ------------------------------------------------------------------
    // Pausa temporanea e pausa dell'utente
    // ------------------------------------------------------------------

    /** «Pausa 15 min» / «Pausa 1 h» dalla notifica. */
    private fun snooze(durationMs: Long) {
        cancelPending()
        val now = SystemClock.elapsedRealtime()
        prefs.setTimedSnooze(now + durationMs, auto = false, boot = bootCount())
        // Ingresso in pausa: avviso di ripartenza cancellato subito (Piano N° 39).
        clearLaunchFallback()
        // Ingresso in pausa: anche candidato e pending Home (Piano N° 40).
        clearHomeReturn()
        // Allarme alla scadenza (Piano N° 18): il controllo postato da onStartCommand
        // toglie i controlli periodici e rilascia il wake lock, salvo eccezioni.
        syncSnoozeAlarm(now)
        // La fermata che segue entro 5 s è data da AlwaysMu, non dall'utente.
        lastSnoozeActionAt = SystemClock.elapsedRealtime()
        pauseIfPlaying()
    }

    /** Niente tentativi di avvio né conferme di pausa in corso. */
    private fun cancelPending() {
        cancelAttempt()
        cancelPauseConfirm()
    }

    private fun cancelPauseConfirm() {
        handler.removeCallbacks(pauseConfirmRunnable)
        pauseConfirmPending = false
    }

    /** La pausa scelta dall'utente ferma anche la musica che sta suonando (mai durante una chiamata). */
    private fun pauseIfPlaying() {
        if (!music.isInCall() && music.isAnyMusicPlaying()) {
            music.pausePlayback(effectivePackage())
        }
    }

    /** Episodio e messaggio d'errore (Piano N° 41): una riga ERR (MSG|NONE, mai il testo) per episodio. */
    private fun updateSessionError(inError: Boolean, selectedPackage: String?, message: String?) {
        val previous = sessionErrorSince
        sessionErrorSince = SessionErrorPolicy.errorSince(inError, previous, SystemClock.elapsedRealtime())
        sessionErrorMessage = if (inError) message else null
        if (SessionErrorPolicy.shouldLogEpisode(previous, sessionErrorSince)) {
            log(
                LogType.SESSION_ERROR,
                pkg = selectedPackage.orEmpty(),
                detail = SessionErrorPolicy.logDetail(message),
            )
            flushLog()
        }
    }

    /** Completa: stato della sessione scelta, ogni cambio in una riga SES (Piano N° 7); ERROR annulla il tentativo attivo
     * e blocca le aperture finché dura (41). Anticipano il controllo ERROR e il cambio di sessione; stop e pausa lo fanno dopo 5 s (15). */
    private fun onSessionState(
        sessionPackage: String?,
        state: Int,
        sessionChanged: Boolean,
        errorMessage: CharSequence? = null,
    ) {
        if (!prefs.enabled || destroyed) return
        val selectedPackage = effectivePackage()
        if (sessionPackage != selectedPackage) return
        sessionStateLog.change(selectedPackage, state)?.let { log(LogType.SESSION_STATE, selectedPackage.orEmpty(), value = it); flushLog() }
        updateSessionError(
            inError = state == PauseDetector.STATE_ERROR,
            selectedPackage = selectedPackage,
            message = SessionErrorPolicy.messageFor(selectedPackage, sessionPackage, state, errorMessage),
        )
        if (SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage, selectedPackage, state, attemptInProgress,
            )
        ) {
            // Un tentativo normale finito nell'errore conta come fallimento del punto 20 (41).
            if (SessionErrorPolicy.countsTry(atCancel = true, retryAttempt = attemptInSessionError)) {
                saveRelaunchBackoff(RelaunchBackoff.onSessionErrorTry(relaunchBackoffState(), System.currentTimeMillis()))
            }
            cancelAttempt()
        }
        // Durante un tentativo di avvio gli stati della sessione sono di AlwaysMu, non dell'utente.
        if (attemptInProgress) return
        // Prova reale dei metodi (Piano N° 21): play e pausa sono della prova, nessuna pausa dell'utente.
        if (TrialGate.holds(SystemClock.elapsedRealtime())) {
            pauseDetector.reset()
            return
        }
        // STOPPED, NONE e una pausa controllano dopo 5 s (scheduleStopCheck, N° 15), mai subito.
        if (SessionCheckPolicy.shouldCheckImmediately(prefs.enabled, destroyed, attemptInProgress, state, sessionChanged)) {
            postCheck()
        }
        val playing = when (PauseDetector.sessionEvent(state)) {
            SessionPauseEvent.RESET -> {
                pauseDetector.reset()
                cancelPauseConfirm()
                pauseArming.onStopSeen()
                scheduleStopCheck(state, userPause = false)
                return
            }
            SessionPauseEvent.IGNORE -> return
            SessionPauseEvent.PLAYING -> true
            SessionPauseEvent.PAUSED -> false
        }
        // Musica in riproduzione: avviso di ripartenza cancellato (Piano N° 39).
        if (playing) clearLaunchFallback()
        val now = SystemClock.elapsedRealtime()
        // Fermata entro 15 s da un avvio di AlwaysMu con un comando: conta anche sotto i 5 s di musica.
        val quick = PauseArming.quickPause(pauseArming.commandStartAtMs, now)
        val paused = pauseDetector.onPoll(
            playing, pauseOutputAllowed(), music.isInCall(), now, quick,
        )
        if (!playing) pauseArming.onStopSeen()
        if (paused) schedulePauseConfirm(PauseSource.SESSION, music.isScreenOn())
        scheduleStopCheck(state, userPause = paused)
    }

    /** Piano N° 15: controllo dopo [SessionCheckPolicy.STOP_CHECK_DELAY_MS] a uno stop della sessione. */
    private fun scheduleStopCheck(state: Int, userPause: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val autoPause = prefs.autoPauseMinutes > 0
        (SessionCheckPolicy.stopCheckDelayMs(
            prefs.enabled, destroyed, attemptInProgress, state,
            SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now),
            userPause, autoPause, now, CheckSchedule.nextCheckAtMs,
        ) ?: SessionCheckPolicy.recheckDelayMs(
            state, userPause, autoPause, prefs.intervalSeconds * 1000L, now, CheckSchedule.nextCheckAtMs,
        ))?.let(::postCheck)
    }

    /**
     * Versione standard, o completa senza una sessione agganciata: la pausa si riconosce dal flusso
     * audio, ma solo dopo un avvio di AlwaysMu ([PauseArming]): la fine di un vocale o di un video di
     * un'altra app, o la musica avviata a mano, non sono una pausa da ricordare. Con una sessione
     * agganciata decide solo la sessione ([onSessionState]).
     */
    private fun probeStream() {
        if (attemptInProgress || !PauseArming.streamAllowed(music.hasWatchedSession(), pauseArming.armed)) return
        // Prova reale dei metodi (Piano N° 21): le fermate sono della prova.
        if (TrialGate.holds(SystemClock.elapsedRealtime())) {
            pauseDetector.reset()
            return
        }
        // Mentre la musica sta partendo (caricamento, connessione) nessun segnale: un caricamento
        // mai partito che poi si ferma non è una pausa dell'utente (Piano N° 5).
        val phase = music.playbackPhase()
        val signal = PauseDetector.phaseSignal(phase) ?: return
        val now = SystemClock.elapsedRealtime()
        // Fermata entro 15 s da un avvio di AlwaysMu con un comando: conta anche sotto i 5 s di musica.
        val quick = PauseArming.quickPause(pauseArming.commandStartAtMs, now)
        val paused = pauseDetector.onPoll(
            signal, pauseOutputAllowed(), music.isInCall(), now, quick,
        )
        if (!signal) pauseArming.onStopSeen()
        if (paused) schedulePauseConfirm(PauseSource.STREAM, music.isScreenOn())
    }

    private fun watchSelectedSession(selectedPackage: String? = effectivePackage()) {
        if (music.hasNotificationAccess()) {
            // Generazione diagnostica allineata: dopo un azzeramento l'ultimo
            // brano visto non vale più come confronto (Piano N° 22).
            if (BuildConfig.HAS_MEDIA_LISTENER) music.trackDiagGeneration = prefs.diagGeneration
            music.watchSession(selectedPackage, handler) { state, attached, errorMessage ->
                onSessionState(selectedPackage, state, attached, errorMessage)
            }
        } else {
            // Accesso alle notifiche revocato: si torna al flusso audio;
            // ultimo brano visto azzerato e osservazione annullata (N° 22).
            music.unwatchSession()
            music.clearLastTrack()
            clearTrackObservation()
        }
    }

    /** Musica fermata con l'uscita collegata: si conferma tra qualche secondo (intanto nessun avvio). */
    private fun schedulePauseConfirm(source: PauseSource, screenOn: Boolean) {
        pendingSource = source
        pendingScreenOn = screenOn
        pendingAt = SystemClock.elapsedRealtime()
        pauseConfirmPending = true
        handler.removeCallbacks(pauseConfirmRunnable)
        handler.postDelayed(pauseConfirmRunnable, SnoozePolicy.CONFIRM_MS)
    }

    /** Pausa a tempo salvata in un altro boot o più lunga del possibile: non vale più. */
    private fun dropStaleSnooze(now: Long) {
        val until = prefs.snoozeUntil
        if (until != 0L &&
            (SnoozePolicy.isStale(until, now) || SnoozePolicy.fromOtherBoot(prefs.snoozeBoot, bootCount()))
        ) prefs.clearTimedSnooze()
    }

    /** Ora di fine della pausa a tempo (HH:mm); null per la pausa «fino alla connessione». */
    private fun snoozeUntilText(now: Long): String? {
        if (prefs.snoozeUntilReconnect) return null
        val untilWall = System.currentTimeMillis() + (prefs.snoozeUntil - now)
        return SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(untilWall))
    }

    /** Testo di stato della pausa temporanea attiva. */
    private fun snoozeStatus(now: Long): String {
        val hhmm = snoozeUntilText(now) ?: return getString(R.string.status_snoozed_reconnect)
        return getString(if (prefs.snoozeIsAuto) R.string.status_snoozed_auto else R.string.status_snoozed_until, hhmm)
    }

    /**
     * Prossimo controllo: alla scadenza della pausa se arriva prima dell'intervallo.
     * Nessun margine serve: postDelayed conta l'uptime, che non avanza mai più in fretta di
     * elapsedRealtime, quindi il controllo arriva alla scadenza o dopo (pausa già finita).
     */
    private fun nextCheckDelay(now: Long): Long = SnoozePolicy.nextCheckDelayMs(
        prefs.snoozeUntil, prefs.snoozeUntilReconnect, now,
        prefs.intervalSeconds * 1000L, Prefs.MIN_INTERVAL_S * 1000L,
    )

    // ------------------------------------------------------------------
    // Profili per dispositivo (Piano N° 10)
    // ------------------------------------------------------------------

    /** Impostazioni generali: l'unico posto del servizio che legge app, volume e «apri l'app prima». */
    private fun globalSettings(): GlobalSettings = GlobalSettings(
        appKey = prefs.selectedApp.key,
        volumePercent = prefs.volumePercent,
        enforceVolume = prefs.enforceVolume,
        graceSeconds = prefs.connectGraceSeconds,
        speakerEnabled = prefs.startOutput == OutputSetting.ALSO_SPEAKER,
        openAppFirst = prefs.openAppFirst,
        gradualVolume = prefs.gradualVolumeEnabled,
        homeReturn = prefs.homeReturnEnabled,
    )

    /** Regola «per dispositivo, altrimenti globale» per [key]; rubrica riletta dal file (≤ 16 KB). */
    private fun effectiveFor(key: DeviceKey?): EffectiveSettings = DeviceProfiles.resolve(
        DeviceProfiles.find(DeviceProfileCodec.parse(prefs.deviceProfilesRaw), key), key, globalSettings(),
    ) { pkg -> (MusicApp.findKnown(pkg) ?: MusicApp(pkg, listOf(pkg))).installedPackage(packageManager) != null }

    /** Impostazioni del dispositivo attivo. */
    private fun effective(): EffectiveSettings = effectiveFor(activeKey)

    /**
     * App di una chiave: l'app generale (anche «Altra app…», col suo nome) se coincide, altrimenti
     * un'app nota o il nome dato da Android (il pacchetto se non si può leggere). La chiave
     * speciale «App musicale predefinita del telefono» (Piano N° 42) si risolve fresca a ogni chiamata
     * ([MusicController.defaultMusicAppResolution]): app risolta se nota, altrimenti la voce
     * stessa senza pacchetto (nessun avvio a vuoto, scelta mai cambiata da sola).
     */
    private fun appFor(appKey: String): MusicApp {
        if (DefaultMusicAppPolicy.isDefaultKey(appKey)) {
            val resolution = music.defaultMusicAppResolution()
            val pkg = resolution.decision.packageName
                ?: return MusicApp(getString(R.string.default_music_app), listOf(appKey))
            return MusicApp.findKnown(pkg) ?: MusicApp(resolution.label ?: pkg, listOf(pkg))
        }
        val global = prefs.selectedApp
        if (global.key == appKey) return global
        MusicApp.findKnown(appKey)?.let { return it }
        val label = try {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(appKey, 0)).toString()
        } catch (e: Exception) {
            appKey
        }
        return MusicApp(label, listOf(appKey))
    }

    /** Stato chiaro del fallback predefinita (Piano N° 42): nessun avvio, scelta invariata. */
    private fun defaultMusicAppFallbackStatus(fallback: DefaultMusicAppFallback): String =
        getString(
            when (fallback) {
                DefaultMusicAppFallback.NONE_SET -> R.string.status_default_music_app_none
                DefaultMusicAppFallback.SELF -> R.string.status_default_music_app_self
                DefaultMusicAppFallback.CHOOSER -> R.string.status_default_music_app_chooser
            },
        )

    private fun effectiveApp(): MusicApp = appFor(effective().appKey)

    /**
     * Pacchetto di una chiave app: per la predefinita quello risolto
     * fresco (anche senza icona nel launcher, Piano N° 42: sessione,
     * pausa e attribuzione devono vederlo, `installedPackage` lo
     * darebbe per non installato), altrimenti quello installato.
     */
    private fun packageFor(appKey: String): String? =
        if (DefaultMusicAppPolicy.isDefaultKey(appKey)) {
            music.defaultMusicAppResolution().decision.packageName
        } else {
            appFor(appKey).installedPackage(packageManager)
        }

    private fun effectivePackage(): String? = packageFor(effective().appKey)

    /** Decisione d'avvio: uscita ([OutputPolicy.decide]) e dispositivo [key] ([DeviceProfiles.gate]). */
    private fun startDecision(now: Long, kind: OutputKind = outputKind, key: DeviceKey? = activeKey): OutputDecision =
        DeviceProfiles.gate(OutputPolicy.decide(kind, prefs.startOutput, lastNoisyAt, now), effectiveFor(key).enabled)

    /** Come [startDecision] con l'uscita letta ora e la chiave di quel tipo (solo letture). */
    private fun startDecisionNow(now: Long): OutputDecision {
        val kind = music.currentOutputKind()
        return startDecision(now, kind, music.activeOutputKey(kind, lastConnectedKey))
    }

    /** Uscita ammessa per il rilevatore della pausa: un dispositivo disattivato conta come non ammessa. */
    private fun pauseOutputAllowed(kind: OutputKind = outputKind, key: DeviceKey? = activeKey): Boolean =
        OutputPolicy.isAllowedOutput(kind, prefs.startOutput) && effectiveFor(key).enabled

    /** Come [pauseOutputAllowed] con l'uscita letta ora e la chiave di quel tipo. */
    private fun pauseOutputAllowedNow(): Boolean {
        val kind = music.currentOutputKind()
        return pauseOutputAllowed(kind, music.activeOutputKey(kind, lastConnectedKey))
    }

    /** Dispositivo visto: scritto in alwaysmu_devices solo se nuovo, rinominato o non già l'ultimo. */
    private fun rememberDevice(key: DeviceKey) {
        val (book, changed) = DeviceProfiles.touch(DeviceProfileCodec.parse(prefs.deviceProfilesRaw), key)
        if (changed) prefs.deviceProfilesRaw = DeviceProfileCodec.write(book)
    }


    // ------------------------------------------------------------------
    // Volume alla disconnessione (Piano N° 30)
    // ------------------------------------------------------------------

    /** Profilo di [key] riletto dal file, null se assente. */
    private fun profileFor(key: DeviceKey?): DeviceProfile? =
        DeviceProfiles.find(DeviceProfileCodec.parse(prefs.deviceProfilesRaw), key)

    /** Modo «volume alla disconnessione» di [key] riletto ora; altoparlante e assenza = lascia. */
    private fun disconnectModeFor(key: DeviceKey?): DisconnectVolumeMode =
        if (key == null || key.kind == DeviceKind.SPEAKER) {
            DisconnectVolumeMode.LEAVE
        } else {
            profileFor(key)?.disconnectVolumeMode ?: DisconnectVolumeMode.LEAVE
        }

    /**
     * Inizio di una finestra di connessione (Piano N° 30): annulla il pending dello
     * stesso dispositivo. Una connessione vera ([freezeSnapshot]) congela lo snapshot
     * di ripiego e azzera imposto e osservato; lampo e avvio conservano lo stato o,
     * se è l'attivo, partono senza snapshot.
     */
    private fun beginVolumeConnection(key: DeviceKey?, now: Long, freezeSnapshot: Boolean) {
        pendingVolumeDisconnect?.let { if (matchesKey(it.key, key)) cancelVolumeDisconnect() }
        if (key == null || key.kind == DeviceKind.SPEAKER) {
            if (freezeSnapshot) volumeConnectionState = null
            return
        }
        if (freezeSnapshot) {
            volumeConnectionState = VolumeConnectionState(
                key = key,
                connectionId = volumeConnectionId,
                snapshot = VolumeDisconnectPolicy.freeze(
                    lastObservedVolume, key, volumeConnectionId, now,
                ),
            )
            return
        }
        val current = volumeConnectionState
        if (current != null && matchesKey(current.key, key)) return
        if (matchesKey(key, activeKey)) {
            volumeConnectionState = VolumeConnectionState(key, volumeConnectionId)
        }
    }

    /** Volume di [key] non osservabile: gap del nudge (Piano N° 43), chiamata, volume fisso. */
    private fun volumeObservationBlocked(key: DeviceKey): Boolean {
        if (volumeGuard != null || pendingVolumeApply != null || pendingVolumeNudge != null) return true
        if (cancelledVolumeNudgeAwaitingReturn?.let { matchesKey(it.key, key) && it.connectionId == volumeConnectionId } == true) return true
        return music.isInCall() || music.isVolumeFixed()
    }

    /** Volume fresco del ripiego all'arrivo di [newKey], solo se è ancora instradato (Piano N° 30). */
    private fun observeFallbackOnArrival(newKey: DeviceKey?, now: Long) {
        val fb = activeKey ?: return
        val grace = fb.kind != DeviceKind.SPEAKER && ConnectGrace.remainingMs(connectedAt, now, graceMs) > 0L
        val routed = music.activeOutputKey(music.currentOutputKind(), newKey ?: lastConnectedKey)
        if (VolumeDisconnectPolicy.observeOnArrival(fb, routed, newKey, volumeObservationBlocked(fb), grace)) {
            lastObservedVolume = ObservedVolume(fb, music.currentVolumeIndex(), now)
        }
    }

    /**
     * Osservazione del volume su uscita attiva stabile (Piano N° 30); su un'uscita
     * esterna fuori dalla tolleranza o allo scollegamento reale ([VolumeDisconnectPolicy.observesInGrace]).
     */
    private fun observeStableVolume(
        beforeKey: DeviceKey?,
        now: Long,
        guardWasActive: Boolean,
        pendingApplyWasActive: Boolean,
    ) {
        val key = activeKey ?: return
        if (!matchesKey(beforeKey, key)) return
        if (guardWasActive || pendingApplyWasActive) return
        if (volumeObservationBlocked(key)) return
        val applied = volumeConnectionState?.takeIf { matchesKey(it.key, key) && it.connectionId == volumeConnectionId }?.appliedIndex != null
        if (key.kind != DeviceKind.SPEAKER && !VolumeDisconnectPolicy.observesInGrace(
                ConnectGrace.remainingMs(connectedAt, now, graceMs),
                OutputPolicy.lossFromEvent(lastDisconnectEventAtMs, now) && lastDisconnectEventKeys.any { matchesKey(it, key) },
                applied,
            )
        ) return
        val index = music.currentVolumeIndex()
        // Passo abbassato di un nudge annullato (Piano N° 43), in attesa di
        // riapplicare il target: mai osservarlo come stabile.
        val overrideTarget = volumeOverride.targetIndex
        if (overrideTarget != null && index == VolumeNudgePolicy.stepIndexFor(overrideTarget, music.maxVolumeIndex()) &&
            volumeOverride.expectedIndex == null &&
            matchesKey(volumeOverride.outputKey, key) &&
            volumeOverride.connectionId == volumeConnectionId &&
            guardedConnectionId == volumeConnectionId && matchesKey(guardedKey, key)
        ) return
        lastObservedVolume = ObservedVolume(key, index, now)
        // Se un dispositivo appena collegato non è ancora instradato e
        // l'attivo è la sua uscita di ripiego, lo snapshot congelato resta:
        // l'osservazione del ripiego non sostituisce lo stato di connessione.
        val pendingConnection = volumeConnectionState?.takeIf {
            !matchesKey(it.key, key) && matchesKey(it.snapshot?.fallbackKey, key)
        }
        if (key.kind != DeviceKind.SPEAKER && pendingConnection == null) {
            updateConnectionObserved(key, volumeConnectionId, index, now)
        }
    }

    /** Ultimo indice osservato sul dispositivo della connessione (controlli e sorveglianza). */
    private fun updateConnectionObserved(key: DeviceKey?, connectionId: Long, index: Int, now: Long) {
        if (key == null || key.kind == DeviceKind.SPEAKER) return
        // Mai il passo della ri-sincronizzazione (Piano N° 43)
        // come ultimo osservato della connessione (Piano N° 30), anche
        // con cancellazione rimandata in attesa del ritorno.
        pendingVolumeNudge?.let {
            if (matchesKey(it.key, key) && it.connectionId == connectionId &&
                index == it.stepIndex
            ) return
        }
        cancelledVolumeNudgeAwaitingReturn?.let {
            if (matchesKey(it.key, key) && it.connectionId == connectionId &&
                index == it.stepIndex
            ) return
        }
        val current = volumeConnectionState
        volumeConnectionState = if (current != null &&
            matchesKey(current.key, key) && current.connectionId == connectionId
        ) {
            current.copy(lastObservedIndex = index, lastObservedAtMs = now)
        } else {
            VolumeConnectionState(
                key = key,
                connectionId = connectionId,
                lastObservedIndex = index,
                lastObservedAtMs = now,
            )
        }
    }

    /**
     * Unico helper che registra un volume imposto con successo (Piano
     * N° 30): chiamato solo dopo un'applicazione riuscita — immediata,
     * riapplicazione della sorveglianza, ogni passo della rampa, tetto e
     * ripristino della ri-sincronizzazione (Piano N° 43; il target della
     * prima applicazione con nudge si registra solo a ripristino
     * riuscito, nei percorsi senza nudge come prima) —
     * mai dopo un fallimento. L'indice imposto diventa anche l'ultimo
     * osservato noto; un cambio successivo dell'utente lo aggiorna ai
     * controlli o nella sorveglianza. L'altoparlante non ha connessione.
     */
    private fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) {
        if (key == null || key.kind == DeviceKind.SPEAKER) return
        // Mai il passo della ri-sincronizzazione (Piano N° 43)
        // come indice imposto: nel gap l'imposto resta null o stantio e il
        // Piano N° 30 resta fail-closed; idem con cancellazione rimandata.
        pendingVolumeNudge?.let {
            if (matchesKey(it.key, key) && it.connectionId == connectionId &&
                index == it.stepIndex
            ) return
        }
        cancelledVolumeNudgeAwaitingReturn?.let {
            if (matchesKey(it.key, key) && it.connectionId == connectionId &&
                index == it.stepIndex
            ) return
        }
        val now = SystemClock.elapsedRealtime()
        val current = volumeConnectionState
        volumeConnectionState = if (current != null &&
            matchesKey(current.key, key) && current.connectionId == connectionId
        ) {
            current.copy(
                appliedIndex = index,
                lastObservedIndex = index,
                appliedAtMs = now,
                lastObservedAtMs = now,
            )
        } else {
            VolumeConnectionState(
                key = key,
                connectionId = connectionId,
                appliedIndex = index,
                lastObservedIndex = index,
                appliedAtMs = now,
                lastObservedAtMs = now,
            )
        }
    }

    /**
     * Cambio di dispositivo attivo visto da [refreshOutput]: arma il pending
     * del Piano N° 30 solo se [beforeKey] è un'uscita esterna con modo
     * diverso da «lascia», l'attivo è cambiato e un evento reale di
     * scollegamento di quel dispositivo (rimozione, noisy, uscita dalla
     * modalità auto) è recente. Un cambio di instradamento manuale con il
     * Bluetooth ancora collegato non arma nulla e chiude lo stato del
     * volume di quella connessione, come un modo «lascia» o un evento
     * troppo vecchio. Un nuovo scollegamento sostituisce il pending
     * precedente: al massimo uno.
     */
    private fun maybeScheduleVolumeDisconnect(beforeKey: DeviceKey?, now: Long, enteredCar: Boolean) {
        val before = beforeKey ?: return
        if (before.kind == DeviceKind.SPEAKER || enteredCar) return
        if (matchesKey(before, activeKey)) return
        val mode = disconnectModeFor(before)
        val realEvent = OutputPolicy.lossFromEvent(lastDisconnectEventAtMs, now) &&
            lastDisconnectEventKeys.any { matchesKey(it, before) }
        if (mode == DisconnectVolumeMode.LEAVE || !realEvent) {
            volumeConnectionState?.let { if (matchesKey(it.key, before)) volumeConnectionState = null }
            return
        }
        val state = volumeConnectionState?.takeIf { matchesKey(it.key, before) }
        val pending = VolumeDisconnectPolicy.pending(
            key = before,
            connectionId = state?.connectionId ?: volumeConnectionId,
            mode = mode,
            state = state,
            nowMs = now,
            disconnectedAtMs = lastDisconnectEventAtMs,
        )
        handler.removeCallbacksAndMessages(VOLUME_DISCONNECT_TOKEN)
        pendingVolumeDisconnect = pending
        HandlerCompat.postDelayed(
            handler,
            { fireVolumeDisconnect(pending) },
            VOLUME_DISCONNECT_TOKEN,
            VolumeDisconnectPolicy.FIRE_DELAY_MS,
        )
        // Wake lock solo finché il pending è vivo: il fuoco a +3 s deve
        // scattare anche a schermo spento, in pausa o in ore di silenzio.
        updateWakeLock()
    }

    /** Annulla il pending del Piano N° 30 (ricollegamento, «Ferma», distruzione). */
    private fun cancelVolumeDisconnect(updateWake: Boolean = true) {
        if (pendingVolumeDisconnect == null) return
        pendingVolumeDisconnect = null
        handler.removeCallbacksAndMessages(VOLUME_DISCONNECT_TOKEN)
        if (updateWake) updateWakeLock()
    }

    /**
     * Fuoco del pending a +3 s (Piano N° 30): tutto riletto ora, decisione
     * pura [VolumeDisconnectPolicy.decide]. Silenzio, pausa, «chiedi» e
     * ripiego disattivato non bloccano. Una riga VOL, mai nome o indirizzo.
     */
    private fun fireVolumeDisconnect(pending: VolumeDisconnectPending) {
        if (pendingVolumeDisconnect !== pending) return
        pendingVolumeDisconnect = null
        handler.removeCallbacksAndMessages(VOLUME_DISCONNECT_TOKEN)
        if (destroyed) return
        val now = SystemClock.elapsedRealtime()
        val kindNow = music.currentOutputKind()
        val currentKey = music.activeOutputKey(kindNow, lastConnectedKey)
        if (matchesKey(pending.key, currentKey)) {
            // Ricollegato senza che un refresh lo vedesse: nessun effetto.
            updateWakeLock()
            return
        }
        val book = DeviceProfileCodec.parse(prefs.deviceProfilesRaw)
        val profile = DeviceProfiles.find(book, pending.key)
        val modeNow = if (pending.key.kind == DeviceKind.SPEAKER) {
            DisconnectVolumeMode.LEAVE
        } else {
            profile?.disconnectVolumeMode ?: DisconnectVolumeMode.LEAVE
        }
        val fallbackCapIndex = pending.fallbackKey
            ?.let { DeviceProfiles.find(book, it)?.maxVolumePercent }
            ?.let { music.volumeIndexFor(it) }
        val decision = VolumeDisconnectPolicy.decide(
            pending = pending,
            modeNow = modeNow,
            serviceActive = prefs.enabled,
            volumeFixed = music.isVolumeFixed(),
            inCall = music.isInCall(),
            currentKey = currentKey,
            currentIndex = music.currentVolumeIndex(),
            fallbackCapIndex = fallbackCapIndex,
            maxIndex = music.maxVolumeIndex(),
        )
        when (decision) {
            is VolumeDisconnectDecision.Restore -> {
                val fallback = pending.fallbackKey
                if (fallback != null && music.applyVolumeIndex(decision.targetIndex)) {
                    lastObservedVolume = ObservedVolume(fallback, decision.targetIndex, now)
                    log(LogType.VOLUME, detail = "RESTORE", value = decision.targetIndex.toLong())
                } else {
                    log(LogType.VOLUME, detail = "FAILED", value = decision.targetIndex.toLong())
                }
            }
            is VolumeDisconnectDecision.Kept -> {
                pending.fallbackKey?.let { lastObservedVolume = ObservedVolume(it, decision.index, now) }
                log(LogType.VOLUME, detail = "KEPT", value = decision.index.toLong())
            }
            is VolumeDisconnectDecision.Learn -> {
                // Solo un profilo esistente, resto delle scelte intatto;
                // idempotente se la percentuale è già quella salvata.
                val saved = profile != null && try {
                    if (profile.volumePercent != decision.percent) {
                        prefs.deviceProfilesRaw = DeviceProfileCodec.write(
                            DeviceProfiles.put(book, profile.copy(volumePercent = decision.percent)),
                        )
                    }
                    true
                } catch (_: Exception) {
                    false
                }
                log(
                    LogType.VOLUME,
                    detail = if (saved) "LEARN" else "FAILED",
                    value = decision.percent.toLong(),
                )
            }
            is VolumeDisconnectDecision.Skip ->
                log(LogType.VOLUME, detail = decision.reason.logDetail)
        }
        flushLog()
        volumeConnectionState?.let {
            if (matchesKey(it.key, pending.key) && it.connectionId == pending.connectionId) {
                volumeConnectionState = null
            }
        }
        updateWakeLock()
    }

    // ------------------------------------------------------------------
    // Ciclo di controllo
    // ------------------------------------------------------------------

    private fun scheduleNext(delayMs: Long = prefs.intervalSeconds * 1000L) {
        postCheck(delayMs)
    }

    /**
     * Unico punto che programma il controllo (Piano N° 55): toglie quello in attesa, lo
     * riprogramma (0 = subito) e aggiorna [CheckSchedule] per «prossimo controllo».
     */
    private fun postCheck(delayMs: Long = 0L) {
        handler.removeCallbacks(checkRunnable)
        if (delayMs <= 0L) handler.post(checkRunnable) else handler.postDelayed(checkRunnable, delayMs)
        CheckSchedule.onScheduled(SystemClock.elapsedRealtime(), delayMs)
    }

    /** Nessun controllo programmato (Piano N° 55): il servizio aspetta un evento. */
    private fun cancelCheck() {
        handler.removeCallbacks(checkRunnable)
        CheckSchedule.onCancelled()
    }

    /**
     * Con [enforce] («sempre») il volume si impone a ogni controllo; senza («solo all'avvio») un
     * cambio a mano resta ([VolumeOverridePolicy]). Unico punto che imposta il volume scelto
     * ([percent] già min(scelto, tetto); il tetto N° 29 abbassa a parte). Con «Alza gradualmente»
     * (N° 28) l'avvio ([atStart]) parte da target − 2 e sale a musica partita ([VolumeRampPolicy.rampStart]).
     * Prima applicazione della connessione (N° 11): a uscita stabilizzata ([bypassSettle]), poi
     * finestra di 4 s, sul punto di partenza a musica ferma; solo qui può partire il ritocco,
     * solo con volume già uguale (N° 43, [maybeNudgeThenArmGuard]); volume fisso: nessuna imposizione.
     */
    private fun applyVolumeWithOverride(
        percent: Int, enforce: Boolean, bypassSettle: Boolean = false, tolerantPending: Boolean = true,
        atConnect: Boolean = false, atStart: Boolean = atConnect || attemptInProgress,
    ) {
        val targetIndex = music.volumeIndexFor(percent)
        val musicStarted = VolumeSequencePolicy.musicStarted(attemptInProgress, attemptPlayingSeen, music.isAnyMusicPlaying())
        // Ritorno del dispositivo di una cancellazione rimandata (Piano
        // N° 43) visto qui prima del refresh: decisione sull'atteso sul
        // suo volume, prima di blocco, piano e prima sorveglianza (niente
        // secondo nudge, target riapplicabile se ancora il passo).
        resolveCancelledVolumeNudgeOnReturn()
        // Ri-sincronizzazione in corso (Piano N° 43) sullo stesso ambito
        // (dispositivo, connessione, target): la governa lei, un controllo
        // «sempre» o un tentativo non deve reimporre il target nel gap né
        // far partire un secondo nudge. Ambito diverso (nuovo tentativo o
        // controllo che riapplica con altro target/uscita): il pending non
        // vale più e si annulla, consumando la prima sorveglianza di
        // quella connessione (al massimo un nudge per connessione).
        pendingVolumeNudge?.let {
            if (matchesKey(it.key, activeKey) && it.connectionId == volumeConnectionId &&
                it.targetIndex == targetIndex
            ) return
            cancelVolumeNudge()
        }
        // Cambio a mano nella finestra di sorveglianza (Piano N° 11): si smette di
        // imporre il volume per questa connessione e target, anche con «sempre».
        if (VolumeGuardPolicy.blocksApply(
                guardStoppedConnectionId, guardStoppedKey, guardStoppedTargetIndex,
                volumeConnectionId, activeKey, targetIndex,
            )
        ) return
        // Finestra in corso sullo stesso ambito: la governa lei (un controllo «sempre» non
        // reimpone sopra un passo dell'utente); sul punto di partenza cede quando parte la musica.
        volumeGuard?.let {
            if (it.connectionId == volumeConnectionId && matchesKey(it.outputKey, activeKey)) {
                if (VolumeSequencePolicy.windowGoverns(it.targetIndex, it.rampTargetIndex, targetIndex, musicStarted)) return
                if (it.rampTargetIndex != null) finishVolumeGuard(save = false)
            }
        }
        // Salita già in corso sullo stesso ambito: la governano i suoi passi (un controllo «sempre» non la rifà).
        if (volumeRamp?.let { VolumeSequencePolicy.rampGoverns(it.outputKey, it.connectionId, it.targetIndex, activeKey, volumeConnectionId, targetIndex) } == true) return
        val firstGuard = isFirstVolumeGuard(activeKey)
        if (music.isVolumeFixed()) {
            // Volume fisso (Piano N° 11): niente imposizioni né sorveglianza; lo
            // stato lo mostra (setStatus). Segnata come già sorvegliata, così un
            // cambio di uscita che lo sblocca non apre una finestra tardiva.
            if (firstGuard) markVolumeGuarded(activeKey)
            return
        }
        if (firstGuard && !bypassSettle) {
            // Prima applicazione della connessione: aspetta che l'uscita si
            // stabilizzi (Piano N° 11), poi applica e sorveglia. I comandi di
            // play del tentativo non aspettano: solo il volume è rimandato.
            val delayMs = VolumeGuardPolicy.settleDelayMs(
                connectedAt, SystemClock.elapsedRealtime(),
            )
            if (delayMs > 0L && volumeGuardGuardsPass(activeKey, volumeConnectionId)) {
                schedulePendingVolumeApply(delayMs)
                return
            }
            // Guardie già cadute (chiamata, pausa, domanda): applicazione
            // immediata come prima e nessuna finestra, via
            // maybeNudgeThenArmGuard (che senza guardie non fa il nudge).
        }
        val currentIndex = music.currentVolumeIndex()
        // Volume del sistema da riconoscere nella finestra (Piano N° 11): letto prima della prima applicazione.
        if (firstGuard && firstApplyFromIndex == null) firstApplyFromIndex = currentIndex
        val plan = VolumeOverridePolicy.plan(
            state = volumeOverride,
            outputKey = activeKey,
            connectionId = volumeConnectionId,
            targetIndex = targetIndex,
            currentIndex = currentIndex,
            enforceVolume = enforce,
            tolerantPending = tolerantPending,
            systemIndex = firstApplyFromIndex,
        )
        volumeOverride = plan.state
        val maxIndex = music.maxVolumeIndex()
        val rampGuards = volumeRampGuardsPass(activeKey, volumeConnectionId, targetIndex)
        val start = VolumeRampPolicy.rampStart(
            rampGuards, atStart, musicStarted, plan.shouldApply, plan.rampFrom,
            plan.state.userOverride, currentIndex, targetIndex, maxIndex,
        )
        if (start == null && !plan.shouldApply) {
            if (firstGuard) {
                // Già al target: sorveglia comunque, il sistema può ripristinare
                // il suo volume subito dopo; è anche il caso principale del
                // nudge (Piano N° 43: il volume mostrato è già il target ma
                // la cuffia suona a un altro livello). Cambio a mano già
                // rispettato dall'override: nessun nudge, il volume è
                // dell'utente (la finestra resta quella di prima).
                if (currentIndex == targetIndex) {
                    maybeNudgeThenArmGuard(
                        targetIndex,
                        noteAppliedOnSkip = false,
                        allowNudge = !plan.state.userOverride,
                    )
                } else markVolumeGuarded(activeKey)
            }
            return
        }
        // Nuovo controllo o tentativo che riapplica il volume: i passi della
        // rampa precedente non valgono più, si ridecide dal volume corrente.
        cancelVolumeRamp()
        // Senza avvio: riapplicazione «mantieni» a passi dal volume corrente, come prima.
        val legacy = start == null && rampGuards && VolumeRampPolicy.isGradual(currentIndex, targetIndex, maxIndex)
        if (start != null || legacy) {
            val pre = start?.index ?: currentIndex
            if (pre != currentIndex) {
                if (!music.applyVolumeIndex(pre)) {
                    volumeOverride = VolumeOverridePolicy.onRampRetryableStop(volumeOverride)
                    return
                }
                noteAppliedVolume(pre, activeKey, volumeConnectionId)
            }
            if (start?.hold == true) {
                // Punto di partenza (Piano N° 28): la salita parte con la musica; alla connessione
                // la finestra N° 11 si apre ora su di esso, senza consumare quella della connessione.
                volumeOverride = VolumeOverridePolicy.onRampPreStart(volumeOverride, pre)
                if (atConnect) connectPreStartAtMs = SystemClock.elapsedRealtime()
                if (firstGuard && plan.rampFrom == null && volumeGuardGuardsPass(activeKey, volumeConnectionId)) {
                    startVolumeGuard(pre, rampTargetIndex = targetIndex)
                }
                return
            }
            // Rampa N° 28: la finestra di sorveglianza si apre a rampa finita.
            if (start != null) volumeOverride = VolumeOverridePolicy.onRampStep(volumeOverride, pre)
            startVolumeRamp(
                pre, targetIndex, maxIndex, armGuardOnComplete = firstGuard, fromStartPoint = start != null,
                echoIndex = VolumeRampPolicy.echoAfterStep(currentIndex, pre),
            )
        } else if (music.applyVolume(percent)) {
            volumeOverride = VolumeOverridePolicy.onApplied(volumeOverride)
            if (firstGuard) {
                // Valore diverso già inviato: niente ritocco, l'imposto N° 30 si registra subito.
                maybeNudgeThenArmGuard(targetIndex, noteAppliedOnSkip = true, allowNudge = false)
            } else {
                noteAppliedVolume(targetIndex, activeKey, volumeConnectionId)
            }
        }
        // Applicazione rifiutata: niente nudge, non segnata come
        // sorvegliata, il prossimo controllo o tentativo riprova e apre la
        // finestra allora.
    }

    /** Prima applicazione da sorvegliare per [key] in questa connessione (solo uscite esterne). */
    private fun isFirstVolumeGuard(key: DeviceKey?): Boolean =
        key != null && key.kind != DeviceKind.SPEAKER &&
            !(guardedConnectionId == volumeConnectionId && matchesKey(guardedKey, key))

    private fun markVolumeGuarded(key: DeviceKey?) {
        guardedConnectionId = volumeConnectionId
        guardedKey = key
    }

    /**
     * Guardie della sorveglianza del volume (Piano N° 11), rilette all'apertura, a ogni
     * osservazione e all'applicazione rimandata: servizio attivo, mai in chiamata o
     * squillo, fuori dalle ore di silenzio (la pausa a tempo non conta: impostare il volume
     * non avvia musica) e nessuna domanda «chiedi alla connessione» in corso, stessa connessione e dispositivo, con
     * l'instradamento riletto ora (come le guardie della rampa N° 28: un cambio di
     * uscita senza evento non deve far reimporre il volume sull'uscita sbagliata),
     * uscita ammessa e dispositivo attivo ([OutputDecision.ALLOW]: mai DEVICE_OFF,
     * WAIT_FOR_OUTPUT o HOLD_AFTER_NOISY) e volume non fisso.
     */
    private fun volumeGuardGuardsPass(key: DeviceKey?, connectionId: Long): Boolean {
        if (destroyed || !prefs.enabled) return false
        if (connectionId != volumeConnectionId) return false
        val kind = music.currentOutputKind()
        val freshKey = music.activeOutputKey(kind, lastConnectedKey)
        if (!matchesKey(key, freshKey)) return false
        if (music.isInCall() || music.isVolumeFixed() || isQuietNow()) return false
        val now = SystemClock.elapsedRealtime()
        if (askEpisode.phase != AskPhase.NONE) return false
        return startDecision(now, kind, freshKey) == OutputDecision.ALLOW
    }

    /** Apre la finestra di sorveglianza se le guardie valgono, altrimenti la segna come fatta. */
    private fun armOrMarkVolumeGuard(targetIndex: Int) {
        if (volumeGuardGuardsPass(activeKey, volumeConnectionId)) {
            startVolumeGuard(targetIndex)
        } else {
            // Es. «sempre» in chiamata o in silenzio: il volume si è applicato come
            // prima, ma nessuna finestra tardiva quando le guardie tornano.
            markVolumeGuarded(activeKey)
        }
    }

    /**
     * Finestra dopo un intervento nel gap della ri-sincronizzazione
     * (Piano N° 43): base sul passo e, fuori tolleranza, cambio
     * dell'utente già marcato ([VolumeGuardPolicy.startAfterNudgeIntervention]),
     * così un passo a mano a target − 2 o i passi fino a target + 2 nel
     * gap non si riclassificano come salto del sistema da reimporre
     * (REAPPLY). Fuori tolleranza si bloccano anche le imposizioni
     * successive per la stessa connessione, dispositivo e target, come
     * dopo uno STOP_USER nella finestra (anche con «sempre»); il blocco
     * vale pure se le guardie cadono proprio ora e la finestra non si
     * apre. Entro la tolleranza nessun blocco: classifica la finestra
     * dalla base sul passo.
     */
    private fun armOrMarkVolumeGuardAfterNudgeIntervention(
        pending: PendingVolumeNudge,
        intervenedIndex: Int,
    ) {
        markVolumeNudgeInterventionBlock(pending, intervenedIndex)
        if (volumeGuardGuardsPass(pending.key, pending.connectionId)) {
            startVolumeGuard(pending.targetIndex, intervenedIndex, nudgeStepIndex = pending.stepIndex)
        } else {
            markVolumeGuarded(pending.key)
        }
    }

    /**
     * Blocco dopo un intervento nel gap fuori tolleranza (Piano N° 43,
     * [VolumeNudgePolicy.interventionBlocksApply]): imposizioni bloccate
     * per la stessa connessione, dispositivo e target come dopo uno
     * STOP_USER nella finestra, anche con «sempre», e `userOverride`
     * marcato sullo stesso ambito. Vale in ogni percorso in cui
     * l'intervento si legge sul dispositivo del pending: finestra
     * specifica ([armOrMarkVolumeGuardAfterNudgeIntervention]), uscita
     * anticipata del ripristino con guardie cadute o opt-in spento
     * ([onVolumeNudgeRestore]), cancellazione immediata sul dispositivo
     * del pending ([cancelVolumeNudge]: lampo, routing, «Ferma») e
     * risoluzione della cancellazione rimandata al suo ritorno
     * ([resolveCancelledVolumeNudgeOnReturn]), dove la finestra non si
     * apre ma il blocco dichiarato deve valere lo stesso: senza,
     * l'atteso da solo non ferma «sempre», che nel piano
     * ignora l'atteso e reimporrebbe il target sopra l'intervento.
     * Chiamata subito dopo
     * [VolumeOverridePolicy.afterCancelledNudgeReturn], così l'ambito
     * del pending è già ripristinato e `userOverride` si marca su
     * quello. Entro tolleranza nessun blocco.
     */
    private fun markVolumeNudgeInterventionBlock(
        pending: PendingVolumeNudge,
        intervenedIndex: Int,
    ) {
        if (!VolumeNudgePolicy.interventionBlocksApply(intervenedIndex, pending.targetIndex)) {
            return
        }
        guardStoppedConnectionId = pending.connectionId
        guardStoppedKey = pending.key
        guardStoppedTargetIndex = pending.targetIndex
        if (matchesKey(volumeOverride.outputKey, pending.key) &&
            volumeOverride.connectionId == pending.connectionId &&
            volumeOverride.targetIndex == pending.targetIndex
        ) {
            volumeOverride = volumeOverride.copy(userOverride = true)
        }
    }

    /**
     * Prima applicazione della connessione (Piano N° 11) con eventuale ri-sincronizzazione
     * (Piano N° 43): unico punto da cui il ritocco può partire, solo con il volume già uguale
     * al target (applicazione già al target o rampa arrivata da sola, [allowNudge] true);
     * mai dopo un valore diverso già inviato, da riapplicazioni, dal tetto, con override
     * rispettato o con applicazione rifiutata.
     *
     * Senza ritocco ([VolumeNudgePolicy.decide]) il flusso è quello di prima: con
     * [noteAppliedOnSkip] l'indice imposto si registra ora e la finestra si apre o si segna
     * fatta. Col ritocco: guardie fresche, opt-in riletto dal profilo e target invariato,
     * poi il passo di [VolumeMath.nudgeSteps] (target − 1, o 1 con target 0) solo se il
     * volume è ancora il target. Passo rifiutato: riga `VOL NUDGE_FAILED`, sorveglianza
     * normale, nessun secondo tentativo. Nel gap l'atteso dell'override è il passo, l'imposto
     * N° 30 non si registra e ultimo osservato e snapshot non lo vedono mai; la finestra si
     * apre solo dopo il ripristino ([onVolumeNudgeRestore]).
     */
    private fun maybeNudgeThenArmGuard(
        targetIndex: Int,
        noteAppliedOnSkip: Boolean,
        allowNudge: Boolean = true,
    ) {
        val key = activeKey
        val connectionId = volumeConnectionId
        val decision = if (allowNudge && key != null) {
            VolumeNudgePolicy.decide(
                kind = key.kind,
                optIn = effectiveFor(key).volumeNudge,
                fixedVolume = music.isVolumeFixed(), currentIndex = music.currentVolumeIndex(),
                targetIndex = targetIndex,
                maxIndex = music.maxVolumeIndex(),
            )
        } else {
            null
        }
        if (key == null || decision !is VolumeNudgeDecision.Nudge) {
            // Percorso senza nudge (skip non registrato): come prima.
            if (noteAppliedOnSkip) noteAppliedVolume(targetIndex, key, connectionId)
            armOrMarkVolumeGuard(targetIndex)
            return
        }
        // Guardie fresche prima del passo: le stesse della
        // sorveglianza, opt-in riletto dal profilo e target invariato
        // (indice della percentuale effettiva, già col tetto).
        if (!volumeGuardGuardsPass(key, connectionId)) {
            if (noteAppliedOnSkip) noteAppliedVolume(targetIndex, key, connectionId)
            markVolumeGuarded(key)
            return
        }
        val eff = effectiveFor(key)
        if (!eff.volumeNudge || music.volumeIndexFor(eff.volumePercent) != targetIndex) {
            if (noteAppliedOnSkip) noteAppliedVolume(targetIndex, key, connectionId)
            armOrMarkVolumeGuard(targetIndex)
            return
        }
        if (music.currentVolumeIndex() != targetIndex) {
            // Non siamo al target: niente passo alla cieca, si arma la
            // sorveglianza normale che classifica il valore com'è.
            armOrMarkVolumeGuard(targetIndex)
            return
        }
        if (!music.applyVolumeIndex(decision.stepIndex)) {
            // Passo rifiutato: al massimo una riga per connessione,
            // nessun ripiego, sorveglianza normale sul target.
            log(LogType.VOLUME, detail = "NUDGE_FAILED", value = targetIndex.toLong())
            flushLog()
            armOrMarkVolumeGuard(targetIndex)
            return
        }
        val pending = PendingVolumeNudge(key, connectionId, targetIndex, decision.stepIndex)
        pendingVolumeNudge = pending
        // Un nuovo nudge sostituisce un'eventuale cancellazione rimandata
        // precedente: l'atteso lo governa questo pending.
        cancelledVolumeNudgeAwaitingReturn = null
        // Indice atteso sincronizzato col passo, come un passo
        // riuscito della rampa: il gap non è un cambio a mano.
        volumeOverride = VolumeOverridePolicy.onRampStep(volumeOverride, decision.stepIndex)
        HandlerCompat.postDelayed(
            handler,
            { onVolumeNudgeRestore(pending) },
            VOLUME_NUDGE_TOKEN,
            VolumeNudgePolicy.STEP_GAP_MS,
        )
        // Wake lock tenuto finché il pending è vivo: il ripristino a
        // +100 ms deve scattare anche a schermo spento.
        updateWakeLock()
    }

    /**
     * Ripristino dopo il passo (Piano N° 43), a +[VolumeNudgePolicy.STEP_GAP_MS]:
     * guardie fresche ([volumeGuardGuardsPass]), opt-in riletto dal
     * profilo e target invariato prima del passo su, come prima del passo
     * giù. Se una guardia è caduta, l'opt-in si è spento o il target è
     * cambiato non si forza nulla e la finestra non si apre: sul
     * dispositivo del pending, se il volume è ancora al passo
     * l'atteso si azzera senza cambio a mano permanente, così il prossimo
     * controllo riapplica il target; se invece è intervenuto fuori
     * tolleranza (target − 2, target + 2) si imposta comunque il blocco
     * dell'intervento ([markVolumeNudgeInterventionBlock]:
     * `guardStopped` e `userOverride` sullo stesso ambito), così
     * «sempre» non reimpone il target sopra la scelta a mano quando le
     * guardie tornano. Se l'uscita attiva non è il dispositivo del
     * pending la lettura è quella del ripiego e non decide: decisione
     * rimandata al ritorno ([cancelledVolumeNudgeAwaitingReturn]). La
     * prima sorveglianza della connessione si segna fatta (niente
     * finestra sul passo, che si leggerebbe come passo
     * dell'utente). Se il volume
     * non è più il passo, qualcuno o qualcosa è intervenuto
     * ([VolumeNudgeRestoreDecision.ABORT_INTERVENED]): non si forza e si
     * arma la finestra specifica con base sul passo
     * ([armOrMarkVolumeGuardAfterNudgeIntervention]), così un passo a
     * mano a target − 2 o i passi fino a target + 2 nel gap non si
     * riclassificano come salto del sistema da reimporre. Ripristino
     * rifiutato: un solo retry immediato, poi si
     * lascia il passo con atteso azzerato e nessun `userOverride`
     * permanente ([VolumeOverridePolicy.onRampRetryableStop]), riga
     * `VOL NUDGE_FAILED` e nessuna finestra. Ripristino riuscito: atteso
     * e indice imposto al target solo ora, riga `VOL NUDGE`, poi la
     * finestra di sorveglianza con passo visto pulito.
     */
    private fun onVolumeNudgeRestore(pending: PendingVolumeNudge) {
        if (pendingVolumeNudge !== pending) return
        pendingVolumeNudge = null
        handler.removeCallbacksAndMessages(VOLUME_NUDGE_TOKEN)
        if (destroyed) return
        val eff = effectiveFor(pending.key)
        if (!prefs.enabled ||
            !volumeGuardGuardsPass(pending.key, pending.connectionId) ||
            !eff.volumeNudge ||
            music.volumeIndexFor(eff.volumePercent) != pending.targetIndex
        ) {
            // Uscita anticipata: niente forzatura e niente finestra, ma
            // la decisione sull'atteso e il blocco dell'intervento fuori
            // tolleranza valgono come nel percorso normale, letti sul
            // dispositivo del pending; se l'attivo è un'altra uscita la
            // lettura è del ripiego e la decisione si rimanda al ritorno.
            val freshKey = music.activeOutputKey(music.currentOutputKind(), lastConnectedKey)
            if (pending.connectionId == volumeConnectionId &&
                matchesKey(pending.key, freshKey)
            ) {
                val currentIndex = music.currentVolumeIndex()
                volumeOverride = VolumeOverridePolicy.afterCancelledNudgeReturn(
                    pending.key, pending.connectionId, pending.targetIndex, pending.stepIndex, currentIndex,
                )
                markVolumeNudgeInterventionBlock(pending, currentIndex)
            } else if (pending.connectionId == volumeConnectionId) {
                cancelledVolumeNudgeAwaitingReturn = pending
            }
            if (pending.connectionId == volumeConnectionId) markVolumeGuarded(pending.key)
            updateWakeLock()
            return
        }
        val currentIndex = music.currentVolumeIndex()
        when (VolumeNudgePolicy.restoreDecision(currentIndex, pending.stepIndex)) {
            VolumeNudgeRestoreDecision.ABORT_INTERVENED -> {
                armOrMarkVolumeGuardAfterNudgeIntervention(pending, currentIndex)
            }
            VolumeNudgeRestoreDecision.RESTORE -> {
                if (music.applyVolumeIndex(pending.targetIndex) ||
                    music.applyVolumeIndex(pending.targetIndex)
                ) {
                    volumeOverride = VolumeOverridePolicy.onRampStep(
                        volumeOverride, pending.targetIndex,
                    )
                    noteAppliedVolume(pending.targetIndex, pending.key, pending.connectionId)
                    log(LogType.VOLUME, detail = "NUDGE", value = pending.targetIndex.toLong())
                    flushLog()
                    armOrMarkVolumeGuard(pending.targetIndex)
                } else {
                    volumeOverride = VolumeOverridePolicy.onRampRetryableStop(volumeOverride)
                    log(
                        LogType.VOLUME,
                        detail = "NUDGE_FAILED",
                        value = pending.targetIndex.toLong(),
                    )
                    flushLog()
                    markVolumeGuarded(pending.key)
                }
            }
        }
        updateWakeLock()
    }

    /**
     * Annulla la ri-sincronizzazione in corso (Piano N° 43): «Ferma»,
     * distruzione, cambio di uscita o connessione in [refreshOutput],
     * nuova finestra di connessione e nuovo tentativo o controllo che
     * riapplica con ambito diverso. Mai un ripiego su chiave o
     * connessione fresche: il pending porta le sue e muore con loro. La
     * prima sorveglianza di quella connessione si segna fatta, così un
     * ritorno sullo stesso dispositivo senza nuova connessione non fa un
     * secondo nudge (al massimo uno per connessione).
     *
     * La decisione sull'atteso ([VolumeNudgePolicy.cancelDecision]) si
     * prende solo sul volume del dispositivo del pending: se è quello
     * attivo e il volume è ancora al passo, l'atteso
     * si azzera senza cambio a mano permanente
     * ([VolumeOverridePolicy.afterCancelledNudgeReturn]): altrimenti, con
     * «solo all'avvio», atteso e corrente al passo si confermerebbero
     * a vicenda e il target non si riapplicherebbe mai più sullo stesso
     * ambito (lampo senza nuova connessione, instradamento che torna
     * sullo stesso dispositivo, «Ferma» poi «Avvia»). Se lì il volume non
     * è più il passo qualcuno è intervenuto nel gap e l'atteso resta,
     * così il piano lo legge come cambio a mano; fuori tolleranza
     * (target − 2, target + 2) si imposta subito dopo anche il blocco
     * dell'intervento ([markVolumeNudgeInterventionBlock], ambito già
     * ripristinato), così «sempre» non reimpone il target sopra la
     * scelta a mano. Entro tolleranza nessun blocco: ancora al passo
     * il target resta riapplicabile. Se invece l'uscita
     * attiva non è il dispositivo del pending (lampo o instradamento sul
     * ripiego) il volume letto è quello del ripiego e non decide nulla:
     * la decisione si rimanda al ritorno del dispositivo
     * ([cancelledVolumeNudgeAwaitingReturn],
     * [resolveCancelledVolumeNudgeOnReturn]), senza condizionare
     * l'azzeramento alla lettura corrente. La marcatura resta in ogni
     * caso, quindi niente secondo nudge: il prossimo controllo riapplica
     * solo il target. Stato e snapshot del Piano N° 30 non si toccano:
     * il passo non diventa ultimo osservato né imposto.
     */
    private fun cancelVolumeNudge(updateWake: Boolean = true) {
        val pending = pendingVolumeNudge ?: return
        pendingVolumeNudge = null
        handler.removeCallbacksAndMessages(VOLUME_NUDGE_TOKEN)
        val freshKey = music.activeOutputKey(music.currentOutputKind(), lastConnectedKey)
        val activeIsPending = matchesKey(pending.key, freshKey)
        val currentIndex = if (activeIsPending) music.currentVolumeIndex() else null
        when (
            VolumeNudgePolicy.cancelDecision(
                activeIsPendingDevice = activeIsPending,
                currentIndex = currentIndex,
                stepIndex = pending.stepIndex,
            )
        ) {
            VolumeNudgeCancelDecision.CLEAR_EXPECTED,
            VolumeNudgeCancelDecision.KEEP_EXPECTED,
            -> {
                val cancelledIndex = checkNotNull(currentIndex)
                volumeOverride = VolumeOverridePolicy.afterCancelledNudgeReturn(
                    pending.key, pending.connectionId, pending.targetIndex, pending.stepIndex,
                    cancelledIndex,
                )
                // Intervento fuori tolleranza nel gap: blocco anche
                // alla cancellazione immediata (lampo, routing,
                // «Ferma»), ambito già ripristinato qui sopra, così
                // «sempre» non reimpone sopra la scelta a mano.
                markVolumeNudgeInterventionBlock(pending, cancelledIndex)
            }
            VolumeNudgeCancelDecision.DEFER_UNTIL_RETURN -> {
                if (pending.connectionId == volumeConnectionId) {
                    cancelledVolumeNudgeAwaitingReturn = pending
                }
            }
        }
        if (pending.connectionId == volumeConnectionId) markVolumeGuarded(pending.key)
        if (updateWake) updateWakeLock()
    }

    /**
     * Risolve una cancellazione rimandata (Piano N° 43) quando il suo
     * dispositivo è di nuovo quello attivo nella stessa connessione:
     * rilegge il suo volume e decide l'atteso come alla cancellazione
     * ([VolumeOverridePolicy.afterCancelledNudgeReturn]) — ancora
     * al passo atteso azzerato e target riapplicabile dal prossimo
     * controllo o tentativo sullo stesso ambito, diverso intervento
     * precedente allo scollegamento e atteso resta il passo, così il
     * piano lo legge come cambio a mano anche se un controllo sul ripiego
     * ha sovrascritto lo stato nel frattempo; fuori tolleranza
     * (target − 2, target + 2) si imposta subito dopo anche il blocco
     * dell'intervento ([markVolumeNudgeInterventionBlock], ambito già
     * ripristinato), così «sempre» non reimpone il target sopra la
     * scelta a mano. Entro tolleranza nessun blocco: ancora al passo
     * il target resta riapplicabile, senza secondo nudge. La prima
     * sorveglianza si segna di nuovo fatta per questo dispositivo: niente secondo nudge
     * nella stessa connessione anche se la marcatura è stata sovrascritta
     * da un altro dispositivo nel frattempo. Chiamata dal refresh del
     * ritorno e, come rete di sicurezza, prima di applicazione e tetto;
     * con un'altra uscita attiva o una connessione diversa non decide
     * nulla (connessione diversa: rimando scartato). Stato e snapshot
     * del Piano N° 30 non si toccano.
     */
    private fun resolveCancelledVolumeNudgeOnReturn() {
        val deferred = cancelledVolumeNudgeAwaitingReturn ?: return
        if (deferred.connectionId != volumeConnectionId) {
            cancelledVolumeNudgeAwaitingReturn = null
            return
        }
        if (!matchesKey(deferred.key, activeKey)) return
        // Anche l'instradamento riletto ora deve essere il suo: con
        // l'attivo in cache stantio la lettura sarebbe del ripiego.
        val freshKey = music.activeOutputKey(music.currentOutputKind(), lastConnectedKey)
        if (!matchesKey(deferred.key, freshKey)) return
        cancelledVolumeNudgeAwaitingReturn = null
        markVolumeGuarded(deferred.key)
        val currentIndex = music.currentVolumeIndex()
        volumeOverride = VolumeOverridePolicy.afterCancelledNudgeReturn(
            deferred.key, deferred.connectionId, deferred.targetIndex, deferred.stepIndex,
            currentIndex,
        )
        // Intervento fuori tolleranza prima dello scollegamento:
        // blocco anche alla risoluzione rimandata, ambito già
        // ripristinato qui sopra, così «sempre» non reimpone sopra
        // la scelta a mano.
        markVolumeNudgeInterventionBlock(deferred, currentIndex)
    }

    /**
     * Applicazione rimandata a uscita stabilizzata (Piano N° 11): allo scadere
     * ricontrolla tutto da capo con le impostazioni fresche del dispositivo attivo;
     * se le guardie non valgono (chiamata, silenzio, pausa, domanda) nessun bypass:
     * un controllo normale decide come sempre.
     */
    private fun schedulePendingVolumeApply(delayMs: Long, atConnect: Boolean = false) {
        val pending = PendingVolumeApply(activeKey, volumeConnectionId, atConnect, atConnect || attemptInProgress)
        pendingVolumeApply = pending
        handler.removeCallbacksAndMessages(VOLUME_SETTLE_TOKEN)
        HandlerCompat.postDelayed(
            handler,
            { onPendingVolumeApply(pending) },
            VOLUME_SETTLE_TOKEN,
            delayMs,
        )
        updateWakeLock()
    }

    /** Scadenza dell'attesa di stabilizzazione: ricontrollo completo, poi applicazione. */
    private fun onPendingVolumeApply(pending: PendingVolumeApply) {
        if (pendingVolumeApply !== pending) return
        pendingVolumeApply = null
        updateWakeLock()
        if (destroyed || !prefs.enabled) return
        refreshOutput()
        if (pending.connectionId != volumeConnectionId || !matchesKey(pending.key, activeKey)) return
        if (!volumeGuardGuardsPass(pending.key, pending.connectionId)) {
            postCheck()
            return
        }
        if (pending.atConnect) connectVolumeAppliedId = pending.connectionId
        val eff = effective()
        applyVolumeWithOverride(
            eff.volumePercent, eff.enforceVolume, bypassSettle = true, atConnect = pending.atConnect, atStart = pending.atStart,
        )
    }

    private fun cancelPendingVolumeApply() {
        pendingVolumeApply = null
        handler.removeCallbacksAndMessages(VOLUME_SETTLE_TOKEN)
    }

    /** Volume del profilo alla connessione (Piano N° 11), una volta per connessione: [VolumeSequencePolicy.connectApplyDelayMs]. */
    private fun maybeScheduleConnectVolume(now: Long) {
        if (!VolumeSequencePolicy.connectApplyPending(connectVolumeAppliedId, volumeConnectionId)) return
        val delay = VolumeSequencePolicy.connectApplyDelayMs(
            firstGuard = isFirstVolumeGuard(activeKey),
            busy = pendingVolumeApply != null || volumeGuard != null || pendingVolumeNudge != null,
            guardsPass = volumeGuardGuardsPass(activeKey, volumeConnectionId),
            connectedAtMs = connectedAt, nowMs = now, graceMs = graceMs,
        ) ?: return
        schedulePendingVolumeApply(delay, atConnect = true)
    }

    /**
     * Apre la finestra di sorveglianza di 4 s (Piano N° 11): [VolumeGuardWatcher] (observer su
     * Settings.System, broadcast del volume e riletture) acceso solo ora e tolto a fine finestra.
     */
    private fun startVolumeGuard(
        targetIndex: Int, intervenedIndex: Int? = null, rampTargetIndex: Int? = null, nudgeStepIndex: Int? = null,
    ) {
        finishVolumeGuard()
        // Sul punto di partenza della salita (Piano N° 28) la finestra della connessione non si consuma.
        if (rampTargetIndex == null) markVolumeGuarded(activeKey)
        val now = SystemClock.elapsedRealtime()
        volumeGuard = if (intervenedIndex == null) {
            VolumeGuardPolicy.start(
                volumeConnectionId, activeKey, targetIndex, now, systemIndex = firstApplyFromIndex,
                rampTargetIndex = rampTargetIndex,
            )
        } else {
            // Intervento nel gap del ritocco (Piano N° 43): base sul passo,
            // fuori tolleranza cambio dell'utente già marcato.
            VolumeGuardPolicy.startAfterNudgeIntervention(
                volumeConnectionId, activeKey, targetIndex, requireNotNull(nudgeStepIndex), intervenedIndex, now,
                systemIndex = firstApplyFromIndex,
            )
        }
        volumeGuardWatcher.start(
            now + VolumeGuardPolicy.WINDOW_MS,
            onExact = { prev, new -> onVolumeGuardObserved(exact = prev to new) },
            onReading = { final -> onVolumeGuardReading(final) },
        )
        updateWakeLock()
    }

    /** Rilettura nella finestra; alla scadenza ultima lettura e chiusura. */
    private fun onVolumeGuardReading(final: Boolean) {
        if (volumeGuard == null) return
        onVolumeGuardObserved(final = final)
        if (final) finishVolumeGuard(expired = true)
    }

    /**
     * Un cambio di volume osservato nella finestra: guardie fresche e target
     * invariato, poi la classificazione pura ([VolumeGuardPolicy.onObserved]):
     * salto del sistema → reimposta il target (già col tetto N° 29, immediato,
     * mai a rampa); cambi dell'utente → si smette di imporre per questa
     * connessione e si osserva fino a fine finestra per l'eventuale salvataggio.
     * [exact] è un evento esatto del broadcast (prima, dopo), altrimenti si rilegge
     * il volume. Con [final] l'ultima lettura vale come a fine finestra.
     */
    private fun onVolumeGuardObserved(final: Boolean = false, exact: Pair<Int, Int>? = null) {
        val state = volumeGuard ?: return
        if (destroyed || !prefs.enabled) {
            finishVolumeGuard()
            return
        }
        if (!volumeGuardGuardsPass(state.outputKey, state.connectionId)) {
            // Chiamata, silenzio, pausa o domanda iniziati nella finestra: si
            // chiude senza contendere; l'eventuale cambio a mano già visto si
            // salva comunque se il profilo lo chiede.
            finishVolumeGuard()
            return
        }
        if (music.volumeIndexFor(effectiveFor(state.outputKey).volumePercent) != VolumeGuardPolicy.profileTargetIndex(state)) {
            // Target cambiato dall'utente nelle impostazioni: finestra chiusa
            // senza salvataggio, il nuovo volume lo applica il prossimo controllo.
            finishVolumeGuard(save = false)
            return
        }
        val now = if (final) state.endsAtMs else SystemClock.elapsedRealtime()
        val decision = if (exact != null) {
            VolumeGuardPolicy.onExactChange(state, exact.first, exact.second, now)
        } else {
            VolumeGuardPolicy.onObserved(state, music.currentVolumeIndex(), now, final)
        }
        volumeGuard = decision.state
        // Ultimo osservato della connessione (Piano N° 30) dalle sole
        // osservazioni della sorveglianza: un salto del sistema resta il
        // target in attesa di riapplicazione, un passo dell'utente è suo.
        updateConnectionObserved(
            state.outputKey, state.connectionId, decision.state.lastObservedIndex, now,
        )
        when (decision.action) {
            VolumeGuardAction.IGNORE -> Unit
            VolumeGuardAction.REAPPLY -> {
                if (music.applyVolumeIndex(state.targetIndex)) {
                    volumeOverride = VolumeSequencePolicy.afterGuardReapply(volumeOverride, state)
                    noteAppliedVolume(state.targetIndex, state.outputKey, state.connectionId)
                } else {
                    // Reimpostazione rifiutata: finestra chiusa senza cambio a
                    // mano permanente, riprova il prossimo controllo.
                    volumeOverride = VolumeOverridePolicy.onRampRetryableStop(volumeOverride)
                    finishVolumeGuard(save = false)
                }
            }
            VolumeGuardAction.STOP_USER -> {
                guardStoppedConnectionId = state.connectionId
                guardStoppedKey = state.outputKey
                guardStoppedTargetIndex = VolumeGuardPolicy.profileTargetIndex(state)
                volumeOverride = volumeOverride.copy(userOverride = true)
            }
            VolumeGuardAction.EXPIRED -> finishVolumeGuard(expired = true)
        }
    }

    /**
     * Chiude la finestra di sorveglianza: observer tolto, riletture cancellate e,
     * con [save], eventuale salvataggio del volume cambiato a mano nel profilo.
     * Solo a scadenza naturale ([expired]) e senza cambio dell'utente il
     * target già presente viene validato come indice imposto per il Piano
     * N° 30; una chiusura anticipata (guardie cadute, cambio uscita,
     * «Ferma») non lo approva mai.
     */
    private fun finishVolumeGuard(save: Boolean = true, expired: Boolean = false) {
        val state = volumeGuard
        volumeGuard = null
        volumeGuardWatcher.stop()
        updateWakeLock()
        if (expired && state != null && !state.userStopped && !state.stepChangeSeen &&
            state.lastObservedIndex == state.targetIndex
        ) {
            val key = state.outputKey
            if (key != null && key.kind != DeviceKind.SPEAKER) {
                val now = SystemClock.elapsedRealtime()
                val current = volumeConnectionState
                volumeConnectionState = if (current != null &&
                    matchesKey(current.key, key) && current.connectionId == state.connectionId
                ) {
                    current.copy(
                        appliedIndex = state.targetIndex,
                        lastObservedIndex = state.targetIndex,
                        appliedAtMs = now,
                        lastObservedAtMs = now,
                    )
                } else {
                    VolumeConnectionState(
                        key = key,
                        connectionId = state.connectionId,
                        appliedIndex = state.targetIndex,
                        lastObservedIndex = state.targetIndex,
                        appliedAtMs = now,
                        lastObservedAtMs = now,
                    )
                }
            }
        }
        if (state != null && save) maybeSaveManualVolume(state)
    }

    /**
     * «Salva il volume cambiato a mano» (Piano N° 11): solo se il profilo del
     * dispositivo ha l'opzione accesa ora e il cambio era a passi
     * ([VolumeGuardPolicy.shouldSave]); diventa il volume proprio del profilo,
     * il resto delle scelte intatto. Il blocco delle imposizioni si sposta sul
     * nuovo target (già col tetto), così l'arrotondamento percentuale non fa
     * riaggiustare il volume appena scelto dall'utente.
     */
    private fun maybeSaveManualVolume(state: VolumeGuardState) {
        val key = state.outputKey ?: return
        if (key.kind == DeviceKind.SPEAKER) return
        val book = DeviceProfileCodec.parse(prefs.deviceProfilesRaw)
        val profile = DeviceProfiles.find(book, key) ?: return
        if (!VolumeGuardPolicy.shouldSave(state, profile.saveManualVolume)) return
        val percent = VolumeMath.percentFor(state.lastObservedIndex, music.maxVolumeIndex())
        if (profile.volumePercent != percent) {
            prefs.deviceProfilesRaw = DeviceProfileCodec.write(
                DeviceProfiles.put(book, profile.copy(volumePercent = percent)),
            )
        }
        val newTarget = music.volumeIndexFor(effectiveFor(key).volumePercent)
        guardStoppedConnectionId = state.connectionId
        guardStoppedKey = key
        guardStoppedTargetIndex = newTarget
        volumeOverride = volumeOverride.copy(
            targetIndex = newTarget,
            expectedIndex = state.lastObservedIndex,
            userOverride = true,
        )
    }

    /**
     * Guardie fresche della salita graduale (Piano N° 28), rilette a inizio rampa e a ogni passo:
     * opt-in acceso, servizio attivo, mai in chiamata, fuori dal silenzio, nessuna domanda alla
     * connessione, stessa uscita e connessione, stesso indice target (già col tetto). La pausa a
     * tempo non conta. Se cadono a salita in corso la salita si sospende ([suspendVolumeRamp]).
     */
    private fun volumeRampGuardsPass(
        outputKey: DeviceKey?,
        connectionId: Long,
        targetIndex: Int,
    ): Boolean {
        // Per dispositivo, altrimenti generale (Piano N° 28), riletto a ogni passo.
        if (!effectiveFor(outputKey).gradualVolume) return false
        if (destroyed || !prefs.enabled) return false
        if (music.isInCall() || isQuietNow()) return false
        if (askEpisode.phase != AskPhase.NONE) return false
        if (connectionId != volumeConnectionId) return false
        val kind = music.currentOutputKind()
        val freshKey = music.activeOutputKey(kind, lastConnectedKey)
        if (freshKey != outputKey && !matchesKey(freshKey, outputKey)) return false
        val effectivePercent = effectiveFor(freshKey).volumePercent
        return music.volumeIndexFor(effectivePercent) == targetIndex
    }

    /**
     * Avvia la salita graduale (Piano N° 28) da [fromIndex]: primo passo subito o, dal punto di
     * partenza ([fromStartPoint]), dopo [VolumeRampPolicy.STEP_DELAY_MS]; poi uno ogni mezzo
     * secondo con [VOLUME_RAMP_TOKEN] e il wake lock. Un passo rifiutato ferma la salita e si
     * riprova al prossimo controllo ([stopVolumeRampForRetry], mai un cambio a mano).
     */
    private fun startVolumeRamp(
        fromIndex: Int, targetIndex: Int, maxIndex: Int, armGuardOnComplete: Boolean = false,
        fromStartPoint: Boolean = false, echoIndex: Int? = null,
    ) {
        val steps = VolumeRampPolicy.plan(fromIndex, targetIndex, maxIndex)
        if (steps.isEmpty()) return
        val ramp = VolumeRamp(
            steps = steps, nextStep = 0, expectedIndex = fromIndex, targetIndex = targetIndex,
            outputKey = activeKey, connectionId = volumeConnectionId, armGuardOnComplete = armGuardOnComplete,
            echoIndex = echoIndex, systemIndex = firstApplyFromIndex,
        )
        volumeRamp = ramp
        updateWakeLock()
        val delayMs = VolumeRampPolicy.firstStepDelayMs(fromStartPoint)
        if (delayMs == 0L) applyVolumeRampStep(ramp)
        else HandlerCompat.postDelayed(handler, { applyVolumeRampStep(ramp) }, VOLUME_RAMP_TOKEN, delayMs)
    }

    /** Un passo della salita graduale: guardie fresche, poi un indice in su. */
    private fun applyVolumeRampStep(ramp: VolumeRamp) {
        if (volumeRamp !== ramp) return
        if (!effectiveFor(ramp.outputKey).gradualVolume) {
            // Opt-in spento a rampa in corso: la salita si ferma qui, senza
            // cambio a mano permanente; al prossimo controllo il target si
            // applica subito, come prevede l'override senza opt-in.
            stopVolumeRampForRetry(ramp)
            return
        }
        if (!volumeRampGuardsPass(ramp.outputKey, ramp.connectionId, ramp.targetIndex)) {
            // Una guardia (chiamata, silenzio, domanda, altra uscita) non è un tocco: si sospende.
            suspendVolumeRamp(ramp)
            return
        }
        val currentIndex = music.currentVolumeIndex()
        // «Interrompere se l'utente tocca il volume»: ogni scarto dall'atteso, anche di un solo
        // indice, ferma la salita (salvo l'eco di un salto e il volume che il sistema rimette).
        val echo = ramp.echoIndex
        ramp.echoIndex = null
        if (VolumeRampPolicy.shouldAbortStep(ramp.expectedIndex, currentIndex, echo, ramp.systemIndex)) {
            // Cambio a mano durante la salita: si lascia il volume com'è.
            abortVolumeRamp(ramp)
            return
        }
        if (VolumeRampPolicy.reachedTarget(currentIndex, ramp.targetIndex, echo)) {
            // Già al target (il sistema o il Bluetooth ci sono arrivati): rampa
            // finita, atteso = target; un volume sopra si legge poi come
            // cambio a mano, o lo riabbassa «mantieni»/il tetto.
            volumeOverride = VolumeOverridePolicy.onApplied(volumeOverride)
            val armGuard = ramp.armGuardOnComplete
            cancelVolumeRamp()
            // Sorveglianza N° 11 a rampa finita, sul target raggiunto, con
            // eventuale nudge (Piano N° 43) prima della finestra; il
            // target non è stato applicato da questo passo, quindi senza
            // nudge lo valida la scadenza della finestra come già al target.
            if (armGuard) maybeNudgeThenArmGuard(ramp.targetIndex, noteAppliedOnSkip = false)
            return
        }
        val step = ramp.steps[ramp.nextStep]
        if (!music.applyVolumeIndex(step)) {
            // Passo rifiutato da Android: non è un cambio a mano, si riprova
            // al prossimo controllo o tentativo come un immediato fallito.
            stopVolumeRampForRetry(ramp)
            return
        }
        ramp.echoIndex = VolumeRampPolicy.echoAfterStep(ramp.expectedIndex, step)
        ramp.expectedIndex = step
        ramp.nextStep++
        volumeOverride = VolumeOverridePolicy.onRampStep(volumeOverride, step)
        if (ramp.nextStep >= ramp.steps.size) {
            val armGuard = ramp.armGuardOnComplete
            cancelVolumeRamp()
            if (armGuard) {
                // Ultimo passo diverso già inviato: niente ritocco, l'imposto N° 30 si registra subito.
                maybeNudgeThenArmGuard(ramp.targetIndex, noteAppliedOnSkip = true, allowNudge = false)
            } else {
                noteAppliedVolume(step, ramp.outputKey, ramp.connectionId)
            }
        } else {
            noteAppliedVolume(step, ramp.outputKey, ramp.connectionId)
            HandlerCompat.postDelayed(
                handler,
                { applyVolumeRampStep(ramp) },
                VOLUME_RAMP_TOKEN,
                VolumeRampPolicy.STEP_DELAY_MS,
            )
        }
    }

    /**
     * Tocco dell'utente durante la salita: la ferma lasciando il volume dov'è, come un
     * cambio a mano ([VolumeOverrideState.userOverride]), senza ripresa
     * finché non cambiano connessione, uscita o target. Con «Mantieni» il
     * prossimo controllo reimpone comunque il volume, come per ogni cambio a
     * mano sotto «mantieni».
     */
    private fun abortVolumeRamp(ramp: VolumeRamp) {
        if (volumeRamp !== ramp) return
        cancelVolumeRamp()
        volumeOverride = volumeOverride.copy(userOverride = true)
        // Niente finestra di sorveglianza né nudge (Piano N° 43) dopo una
        // rampa interrotta (Piano N° 11): il volume è già stato conteso o
        // le guardie sono cadute.
        if (ramp.armGuardOnComplete) markVolumeGuarded(ramp.outputKey)
    }

    /**
     * Una guardia è caduta a salita in corso (chiamata, silenzio, domanda, altra uscita,
     * annullamento del tentativo): niente cambio a mano, il volume resta all'ultimo passo e la
     * salita aspetta ([VolumeOverridePolicy.onRampSuspended]) fino a [maybeResumeVolumeRamp].
     */
    private fun suspendVolumeRamp(ramp: VolumeRamp) {
        if (volumeRamp !== ramp) return
        cancelVolumeRamp()
        volumeOverride = VolumeOverridePolicy.onRampSuspended(volumeOverride, ramp.outputKey, ramp.connectionId, ramp.targetIndex, ramp.expectedIndex)
    }

    /**
     * Salita in attesa (Piano N° 28) ripresa a musica che suona, anche in pausa a tempo, con
     * stesso ambito, nessun'altra app e guardie valide; il piano rispetta un cambio a mano.
     */
    private fun resumeRampIfPlaying(now: Long) {
        val eff = effective()
        if (VolumeSequencePolicy.rampResumeAllowed(music.isAnyMusicPlaying(), music.isInCall(), isQuietNow())) maybeResumeVolumeRamp(eff, packageFor(eff.appKey), now)
    }

    private fun maybeResumeVolumeRamp(eff: EffectiveSettings, selectedPackage: String?, now: Long) {
        val targetIndex = music.volumeIndexFor(eff.volumePercent)
        if (!VolumeRampPolicy.resumesPendingRamp(
                rampPending = volumeOverride.rampPending,
                playing = true,
                attemptInProgress = attemptInProgress,
                sameScope = VolumeRampPolicy.samePendingScope(
                    sameOutput = matchesKey(volumeOverride.outputKey, activeKey),
                    sameConnection = volumeOverride.connectionId == volumeConnectionId,
                    pendingTargetIndex = volumeOverride.targetIndex,
                    currentTargetIndex = targetIndex,
                ),
                msSinceAttemptEnd = VolumeSequencePolicy.rampAnchorAgeMs(attemptEndedAtMs, connectPreStartAtMs, now, volumeOverride.rampSuspended),
                otherAppPlaying = VolumeRampPolicy.otherAppPlaying(music.playingPackage(), selectedPackage),
            ) || !volumeRampGuardsPass(activeKey, volumeConnectionId, targetIndex)
        ) return
        applyVolumeWithOverride(eff.volumePercent, enforce = false, tolerantPending = false)
    }

    /**
     * Ferma la salita graduale senza segnarla come cambio a mano: passo
     * fallito o opt-in spento a rampa in corso
     * ([VolumeOverridePolicy.onRampRetryableStop]). L'indice atteso si
     * azzera, così il prossimo controllo o tentativo riapplica il target
     * (a passi con l'opt-in acceso, subito con l'opt-in spento) se
     * l'override lo prevede.
     */
    private fun stopVolumeRampForRetry(ramp: VolumeRamp) {
        if (volumeRamp !== ramp) return
        cancelVolumeRamp()
        volumeOverride = VolumeOverridePolicy.onRampRetryableStop(volumeOverride)
    }

    /** Cancella i passi programmati della salita graduale, senza toccare il volume. */
    private fun cancelVolumeRamp(updateWake: Boolean = true) {
        volumeRamp = null
        handler.removeCallbacksAndMessages(VOLUME_RAMP_TOKEN)
        if (updateWake && !destroyed) updateWakeLock()
    }

    /**
     * Tetto al volume (Piano N° 29): a ogni controllo esistente, dopo «mantieni», abbassa il
     * volume corrente sopra il tetto del dispositivo attivo, anche alzato a mano; mai lo alza
     * (confronto per indice, non per percentuale). Solo [DeviceProfiles.capsVolume]: uscita
     * ammessa e dispositivo attivo, mai in chiamata o con squillo; in pausa temporanea resta
     * attivo come «mantieni» (questo punto del controllo precede il ramo snooze). Se
     * l'applicazione fallisce lo stato override non si sincronizza e si riprova al prossimo
     * controllo. Nessun controllo nuovo: nelle ore di silenzio (Piano N° 16), dove non ci
     * sono controlli periodici, si applica solo ai controlli innescati da eventi (uscita,
     * riproduzione, «Controlla ora», transizione di fascia…); un volume alzato a mano sopra
     * il tetto può restare così fino al prossimo controllo o alla fine della fascia.
     */
    private fun applyVolumeCap(eff: EffectiveSettings, decision: OutputDecision, inCall: Boolean) {
        // Ritorno del dispositivo di una cancellazione rimandata (Piano
        // N° 43): decisione sull'atteso prima che il tetto lo sincronizzi.
        resolveCancelledVolumeNudgeOnReturn()
        if (music.isVolumeFixed()) return
        // Nella finestra di sorveglianza (Piano N° 11) governa lei: il tetto
        // riprende a fine finestra (al massimo 4 s dopo), così un cambio a
        // passi sopra il tetto non viene letto come salto del sistema. Nel gap
        // della ri-sincronizzazione (Piano N° 43) il tetto è un no-op sullo
        // stesso ambito: governa il ripristino, e il target è già min(scelto, tetto).
        if (!VolumeSequencePolicy.capAllowed(
                guardActive = volumeGuard != null,
                nudgeSameScope = pendingVolumeNudge?.let {
                    matchesKey(it.key, activeKey) && it.connectionId == volumeConnectionId
                } == true,
                capsVolume = DeviceProfiles.capsVolume(decision, eff, inCall),
                rampActive = volumeRamp != null,
            )
        ) return
        val cap = eff.maxVolumePercent ?: return
        val capIndex = VolumeMath.capIndexIfOver(music.currentVolumeIndex(), cap, music.maxVolumeIndex()) ?: return
        if (music.applyVolume(cap)) {
            volumeOverride = VolumeOverridePolicy.onCapped(volumeOverride, capIndex)
            noteAppliedVolume(capIndex, activeKey, volumeConnectionId)
        }
    }

    private fun applyAttemptVolume() {
        // «Mantieni volume» sospeso nelle ore di silenzio (Piano N° 16); il tetto si applica
        // solo ai controlli/eventi che avvengono nella fascia, senza polling dedicato.
        if (isQuietNow()) return
        val eff = checkNotNull(attemptEff)
        if (eff.enforceVolume && startDecision(SystemClock.elapsedRealtime()) == OutputDecision.DEVICE_OFF) return
        applyVolumeWithOverride(attemptVolume, enforce = eff.enforceVolume)
    }

    // ------------------------------------------------------------------
    // «Chiedi alla connessione» (Piano N° 25)
    // ------------------------------------------------------------------

    /**
     * Connessione vera di [key] ([AskOnConnectPolicy.onConnect]): sostituisce l'episodio
     * precedente solo se [key] è il dispositivo attivo, armandone uno nuovo con l'opt-in acceso
     * o chiudendo il precedente senza domanda. Se si collega mentre un altro dispositivo è
     * attivo l'episodio corrente resta intatto in ogni fase (ARMED, PRESENTED, DECLINED): con
     * l'opt-in acceso la domanda va in attesa ([askPendingKeys]) e si arma alla sua attivazione,
     * senza opt-in o disattivato si ignora. Lo stesso dispositivo che torna entro la finestra
     * del lampo ripristina l'episodio conservato com'era (fase, «Non ora», notifica e scadenza
     * originale): niente nuova domanda e niente log SHOWN duplicato. La domanda si presenta più
     * tardi, al primo controllo che avvierebbe la musica.
     */
    private fun armAsk(key: DeviceKey?) {
        val eff = effectiveFor(key)
        when (
            AskOnConnectPolicy.onConnect(
                sameDevice = matchesAskDevice(key),
                newIsActive = key != null && matchesKey(key, activeKey),
                // Finestra del lampo già scaduta ma scadenza non ancora girata (telefono
                // addormentato): è una connessione nuova, non un ritorno lampo.
                blipPending = askBlipPending() && SystemClock.elapsedRealtime() <= askBlipUntilMs,
                askEnabled = eff.askOnConnect,
                deviceEnabled = eff.enabled,
            )
        ) {
            AskConnect.KEEP -> if (sameAskDevice()) cancelAskBlipWait()
            AskConnect.DEFER -> key?.let(::addAskPending)
            AskConnect.IGNORE -> key?.let(::removeAskPending)
            AskConnect.ARM -> {
                key?.let(::removeAskPending)
                clearAskEpisode()
                askEpisode = AskOnConnectPolicy.arm(eff.askOnConnect, eff.enabled, ++askSeq)
                askKey = key
            }
            AskConnect.CLEAR -> {
                key?.let(::removeAskPending)
                clearAskEpisode()
            }
        }
    }

    /**
     * Il dispositivo attivo era in attesa di domanda (collegato mentre un altro era attivo):
     * episodio armato ora ([AskOnConnectPolicy.onActive]), con ricontrollo immediato così la
     * domanda si presenta al cancello invece di un avvio senza chiedere; dentro un controllo il
     * ricontrollo postato lo toglie il calcolo dell'inattività se la domanda è già presentata o
     * rifiutata. Con un altro episodio in corso (lampo del precedente) l'attesa resta e si
     * rivaluta a ogni [refreshOutput], anche alla chiusura di quello senza cambio di attivo.
     */
    private fun activatePendingAsk() {
        val key = activeKey ?: return
        if (askPendingKeys.none { matchesKey(it, key) }) return
        val eff = effectiveFor(key)
        when (
            AskOnConnectPolicy.onActive(
                pending = true, askEpisode, sameAskDevice(), eff.askOnConnect, eff.enabled,
            )
        ) {
            AskActivation.ARM -> {
                removeAskPending(key)
                askEpisode = AskOnConnectPolicy.arm(eff.askOnConnect, eff.enabled, ++askSeq)
                askKey = key
                askDeclinedNoNotif = false
                if (prefs.enabled && !attemptInProgress) {
                    postCheck()
                }
            }
            AskActivation.DISCARD -> removeAskPending(key)
            AskActivation.WAIT, AskActivation.NONE -> Unit
        }
    }

    /** Attesa di domanda per [key]: una sola per dispositivo, le più vecchie escono oltre 20. */
    private fun addAskPending(key: DeviceKey) {
        removeAskPending(key)
        askPendingKeys.add(key)
        while (askPendingKeys.size > 20) askPendingKeys.remove(askPendingKeys.first())
    }

    private fun removeAskPending(key: DeviceKey) {
        askPendingKeys.removeAll { matchesKey(it, key) }
    }

    /** Episodio chiuso: domanda cancellata e attesa del lampo rimossa. Lo stato lo scrive chi chiama. */
    private fun clearAskEpisode() {
        askEpisode = AskEpisode()
        askKey = null
        askDeclinedNoNotif = false
        askBlipUntilMs = 0L
        handler.removeCallbacks(askBlipRunnable)
        getSystemService(NotificationManager::class.java)?.cancel(ASK_NOTIFICATION_ID)
    }

    /** true se [a] e [b] sono lo stesso dispositivo (anche rinominato: stessi ultimi 2 byte). */
    private fun matchesKey(a: DeviceKey?, b: DeviceKey?): Boolean {
        if (a == null || b == null) return false
        return a == b || (a.kind == b.kind && a.addr.isNotEmpty() && a.addr == b.addr)
    }

    /** true se [key] è il dispositivo dell'episodio. */
    private fun matchesAskDevice(key: DeviceKey?): Boolean = matchesKey(askKey, key)

    /** true se il dispositivo dell'episodio è ancora quello attivo. */
    private fun sameAskDevice(): Boolean = matchesAskDevice(activeKey)

    /** true se un lampo è in corso: episodio conservato in attesa del ricollegamento. */
    private fun askBlipPending(): Boolean = askBlipUntilMs > 0L && askEpisode.phase != AskPhase.NONE

    /**
     * Dispositivo attivo cambiato, visto da [refreshOutput] ([beforeKey] prima del cambio):
     * sparito a un evento di uscita recente → episodio conservato in attesa del lampo
     * ([AskDetach.WAIT_BLIP], notifica e scadenza originale intatte, niente avvii altrove);
     * audio spostato su altoparlante o altro dispositivo già collegato senza evento recente →
     * episodio chiuso e ricontrollo immediato, così il cancello avvia come sempre
     * ([AskDetach.CLOSE], in attesa di risposta non ci sono controlli periodici). Se è tornato
     * lui l'attesa del lampo finisce e l'episodio riprende com'era.
     */
    private fun onAskOutputChanged(beforeKey: DeviceKey?, now: Long) {
        if (askEpisode.phase == AskPhase.NONE) return
        when (
            AskOnConnectPolicy.detach(
                askEpisode, matchesAskDevice(beforeKey), sameAskDevice(), askBlipPending(),
                lastOutputEventAt, now,
            )
        ) {
            AskDetach.KEEP -> if (sameAskDevice()) cancelAskBlipWait()
            AskDetach.WAIT_BLIP -> beginAskBlipWait(now)
            AskDetach.CLOSE -> {
                clearAskEpisode()
                // Con un tentativo in corso decide lui (annullato o finito, poi controllo);
                // postare qui farebbe solo un controllo in più a vuoto.
                if (prefs.enabled && !attemptInProgress) {
                    postCheck()
                }
            }
        }
    }

    /**
     * Inizia (o conferma) l'attesa del lampo: fine finestra dall'evento di uscita, mai
     * accorciata né allungata dai ricontrolli successivi (la allunga solo la finestra di
     * tolleranza di un ricollegamento, in [openConnectGrace]).
     */
    private fun beginAskBlipWait(now: Long) {
        val until = lastOutputEventAt + ConnectGrace.RECONNECT_BLIP_MS
        if (until > askBlipUntilMs) askBlipUntilMs = until
        scheduleAskBlipExpiry(now)
        updateWakeLock()
    }

    /** Scadenza del lampo programmata una volta sola; già scaduta la gestisce chi la chiama. */
    private fun scheduleAskBlipExpiry(now: Long) {
        handler.removeCallbacks(askBlipRunnable)
        val delay = askBlipUntilMs - now
        if (delay > 0L) handler.postDelayed(askBlipRunnable, delay)
    }

    /** Il dispositivo della domanda è tornato attivo: attesa del lampo finita, episodio com'era. */
    private fun cancelAskBlipWait() {
        if (askBlipUntilMs == 0L) return
        askBlipUntilMs = 0L
        handler.removeCallbacks(askBlipRunnable)
    }

    /**
     * Fine della finestra del lampo: se il dispositivo è tornato attivo l'episodio resta,
     * altrimenti lo scollegamento è vero: episodio chiuso (uscita da un «Non ora») e
     * ricontrollo immediato sull'uscita attuale. Il ritorno può essere silenzioso (nessun
     * evento): la rilettura qui sotto cancella l'attesa del lampo ([cancelAskBlipWait] in
     * [onAskOutputChanged]), ma durante il lampo i controlli periodici erano fermi, quindi
     * anche col dispositivo tornato serve un ricontrollo immediato come nel ramo di chiusura
     * ([AskOnConnectPolicy.recheckOnBlipReturn]): un ARMED altrimenti non verrebbe mai
     * presentato e PRESENTED/DECLINED resterebbero con stato e wake lock del lampo. Un solo
     * controllo e attesa già cancellata: niente loop.
     */
    private fun onAskBlipExpired() {
        if (destroyed || !askBlipPending()) return
        var now = SystemClock.elapsedRealtime()
        if (now < askBlipUntilMs) {
            scheduleAskBlipExpiry(now)
            return
        }
        // L'instradamento può essere tornato su di lui senza eventi: si rilegge prima di chiudere.
        refreshOutput(now)
        now = SystemClock.elapsedRealtime()
        if (!askBlipPending()) {
            // Episodio rimasto sul suo dispositivo: ritorno silenzioso, ricontrollo immediato
            // (presenta, stato d'attesa o «Non ora» secondo la fase) e wake lock coerente
            // (rilasciato in attesa di risposta o dopo un «Non ora», tenuto da armato).
            // Episodio chiuso o sostituito nella rilettura: ha già deciso lei, niente doppione.
            if (askEpisode.phase != AskPhase.NONE && sameAskDevice()) {
                if (AskOnConnectPolicy.recheckOnBlipReturn(
                        askEpisode, sameAskDevice(), prefs.enabled, attemptInProgress,
                    )
                ) {
                    postCheck()
                }
                updateWakeLock()
            }
            return
        }
        if (now < askBlipUntilMs) {
            scheduleAskBlipExpiry(now)
            return
        }
        clearAskEpisode()
        if (prefs.enabled && !attemptInProgress) {
            postCheck()
        }
        updateWakeLock()
    }

    /**
     * Ultimo cancello prima di [startPlayback], dopo tutti gli altri guard del controllo.
     * true se ha rimandato di poco perché la musica sta partendo da sola (STARTING): il
     * ricontrollo breve non va cancellato dal calcolo dell'inattività.
     */
    private fun askGateThenStart(eff: EffectiveSettings, selectedApp: MusicApp): Boolean {
        // Ore di silenzio (Piano N° 16): la domanda non si presenta mai nella fascia;
        // l'episodio ARMED o DECLINED resta com'è e si rivaluta a fine fascia.
        if (isQuietNow()) {
            setStatus(quietStatus())
            return false
        }
        // Predefinita non risolvibile (Piano N° 42): niente domanda e
        // niente avvio a vuoto, stato chiaro e scelta invariata.
        if (DefaultMusicAppPolicy.isDefaultKey(eff.appKey)) {
            music.defaultMusicAppResolution().decision.fallback?.let { fallback ->
                setStatus(defaultMusicAppFallbackStatus(fallback))
                return false
            }
        }
        val phaseStopped = music.playbackPhase() == PlaybackPhase.STOPPED
        when (
            AskOnConnectPolicy.gate(
                askEpisode, sameAskDevice(), eff.askOnConnect, phaseStopped,
                blipPending = askBlipPending(),
            )
        ) {
            AskGate.START -> startPlayback()
            AskGate.CLEAR_START -> {
                // Dispositivo attivo diverso o opzione spenta nel frattempo: episodio chiuso,
                // si avvia come sempre.
                clearAskEpisode()
                startPlayback()
            }
            AskGate.PRESENT -> presentAsk(selectedApp)
            AskGate.WAIT -> setStatus(
                // Durante un lampo l'uscita attiva è quella di ripiego: stato d'attesa (o il
                // «Non ora» già dato), non «aspetto la tua risposta» sull'uscita sbagliata.
                if (askBlipPending() && !sameAskDevice()) {
                    if (askEpisode.phase == AskPhase.DECLINED) askDeclinedStatus()
                    else getString(R.string.status_wait_output)
                } else {
                    askWaitingStatus(selectedApp)
                }
            )
            AskGate.SUPPRESSED -> {
                setStatus(askDeclinedStatus())
                updateWakeLock()
            }
            AskGate.DEFER -> {
                val pkg = packageFor(eff.appKey)
                setStatus(
                    if (pkg != null && music.isStartingFor(pkg)) {
                        getString(R.string.status_starting_wait, selectedApp.label)
                    } else {
                        getString(R.string.status_starting_wait_other)
                    }
                )
                scheduleNext(ASK_DEFER_MS)
                return true
            }
        }
        return false
    }

    /** Stato in attesa di risposta: solo tipo d'uscita e app, mai il nome del dispositivo. */
    private fun askWaitingStatus(selectedApp: MusicApp): String =
        getString(R.string.status_ask_waiting, outputLabel(outputKind), selectedApp.label)

    private fun askDeclinedStatus(): String =
        getString(if (askDeclinedNoNotif) R.string.status_ask_no_notif else R.string.status_ask_declined)

    /** Notifiche dell'app e canale della domanda attivi: senza, la domanda non si può presentare. */
    private fun canPresentAsk(): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(ASK_CHANNEL_ID) == null) createChannel()
        val channel = manager.getNotificationChannel(ASK_CHANNEL_ID) ?: return false
        return NotificationManagerCompat.from(this).areNotificationsEnabled() &&
            channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    /**
     * Presenta la domanda, una volta sola per episodio. Presentazione impossibile (notifiche o
     * canale disattivati): fail-closed, episodio DECLINED come un «Non ora», stato e registro.
     */
    private fun presentAsk(selectedApp: MusicApp) {
        if (!canPresentAsk()) {
            askEpisode = AskOnConnectPolicy.declined(askEpisode)
            askDeclinedNoNotif = true
            log(LogType.ASK, detail = "NONOTIF")
            flushLog()
            setStatus(askDeclinedStatus())
            updateWakeLock()
            return
        }
        val episodeId = askEpisode.episodeId
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = getString(R.string.notif_ask_text, outputLabel(outputKind))
        val notification = NotificationCompat.Builder(this, ASK_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_ask_title, selectedApp.label))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(0, getString(R.string.ask_play), askAction(ACTION_ASK_PLAY, REQ_ASK_PLAY, episodeId))
            .addAction(0, getString(R.string.ask_skip), askAction(ACTION_ASK_SKIP, REQ_ASK_SKIP, episodeId))
            .apply { askOpenAction(selectedApp, episodeId)?.let { addAction(0, getString(R.string.ask_open), it) } }
            // Swipe via = «Non ora»; il corpo apre l'app e la domanda resta.
            .setDeleteIntent(askAction(ACTION_ASK_SKIP, REQ_ASK_DELETE, episodeId))
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        askEpisode = AskOnConnectPolicy.presented(askEpisode)
        try {
            getSystemService(NotificationManager::class.java).notify(ASK_NOTIFICATION_ID, notification)
        } catch (_: Exception) {
            // Permesso revocato tra il controllo e la presentazione: come notifiche disattivate.
            askEpisode = AskOnConnectPolicy.declined(askEpisode)
            askDeclinedNoNotif = true
            log(LogType.ASK, detail = "NONOTIF")
            flushLog()
            setStatus(askDeclinedStatus())
            updateWakeLock()
            return
        }
        log(LogType.ASK, detail = "SHOWN")
        flushLog()
        setStatus(askWaitingStatus(selectedApp))
        updateWakeLock()
    }

    /**
     * «Apri app» (Piano N° 25): PendingIntent immutabile verso [AskOpenActivity] (non esportata)
     * con episodio e pacchetto; null se l'app non ha un pacchetto apribile.
     */
    private fun askOpenAction(app: MusicApp, episodeId: Long): PendingIntent? {
        val pkg = AskOnConnectPolicy.openPackage(app.installedPackage(packageManager)) ?: return null
        if (!music.hasLaunchIntent(pkg)) return null
        return PendingIntent.getActivity(
            this, REQ_ASK_OPEN,
            Intent(this, AskOpenActivity::class.java)
                .putExtra(EXTRA_ASK_EPISODE, episodeId)
                .putExtra(AskOpenActivity.EXTRA_PACKAGE, pkg),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** Azione della domanda verso il servizio, con l'id dell'episodio (le risposte vecchie si ignorano). */
    private fun askAction(action: String, requestCode: Int, episodeId: Long): PendingIntent =
        PendingIntent.getService(
            this, requestCode,
            Intent(this, MusicWatchdogService::class.java).setAction(action)
                .putExtra(EXTRA_ASK_EPISODE, episodeId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    /**
     * Risposta alla domanda: vecchia o non presentata si ignora (il controllo postato da
     * onStartCommand passa dal cancello e non avvia). «Avvia» chiude l'episodio: avvia il controllo postato, rivalutando i guard.
     */
    private fun onAskAnswer(episodeId: Long, play: Boolean, opened: Boolean = false) {
        val answered = AskOnConnectPolicy.answer(askEpisode, episodeId, play)
        if (answered == null) {
            // «Non ora» (o swipe) arrivato senza episodio, es. processo morto mentre la domanda
            // era presentata: fail-closed, il rifiuto vale per il dispositivo attivo che chiede
            // conferma, altrimenti il controllo postato sotto avvierebbe la musica.
            val eff = effective()
            if (!play && askEpisode.phase == AskPhase.NONE && eff.askOnConnect && eff.enabled &&
                OutputPolicy.isExternal(outputKind)
            ) {
                askEpisode = AskEpisode(AskPhase.DECLINED, episodeId)
                askKey = activeKey
                askDeclinedNoNotif = false
                log(LogType.ASK, detail = "NO")
                flushLog()
                setStatus(askDeclinedStatus())
                updateWakeLock()
            }
            return
        }
        log(LogType.ASK, detail = if (play) "YES" else if (opened) "OPEN" else "NO")
        flushLog()
        if (play) {
            clearAskEpisode()
        } else {
            askEpisode = answered
            askDeclinedNoNotif = false
            getSystemService(NotificationManager::class.java).cancel(ASK_NOTIFICATION_ID)
            setStatus(askDeclinedStatus())
            updateWakeLock()
        }
    }

    // ------------------------------------------------------------------
    // Avviso di ripartenza (Piano N° 39)
    // ------------------------------------------------------------------

    /**
     * Unico punto di cancellazione dell'episodio presentato: notifica id
     * [LAUNCH_FALLBACK_NOTIFICATION_ID] tolta, scadenza rimossa, finestra del
     * tocco chiusa. Riga di registro solo per chiusura e scadenza (e tocco,
     * che passa di qui prima di armare la finestra): le altre cancellazioni
     * (musica in riproduzione, «Ferma», distruzione, ingresso in pausa,
     * silenzio o chiamata) sono silenziose.
     */
    private fun clearLaunchFallback(logDetail: String? = null) {
        if (logDetail != null && launchFallbackEpisodeId != 0L) {
            val shown = (SystemClock.elapsedRealtime() - launchFallbackPresentedAtMs).coerceAtLeast(0L)
            val value = if (logDetail == "TAP" || logDetail == "TIMEOUT") shown else 0L
            log(LogType.LAUNCH, launchFallbackPkg, logDetail, value)
            flushLog()
        }
        launchFallbackEpisodeId = 0L
        launchFallbackPkg = ""
        launchFallbackPresentedAtMs = 0L
        launchFallbackTapUntilMs = 0L
        launchFallbackTapPkg = ""
        handler.removeCallbacksAndMessages(LAUNCH_FALLBACK_TOKEN)
        getSystemService(NotificationManager::class.java)?.cancel(LAUNCH_FALLBACK_NOTIFICATION_ID)
    }

    /**
     * Allineamento a ogni controllo e a ogni sonda del flusso audio
     * ([LaunchFallbackPolicy.syncAction]): scadenza con riga TIMEOUT, le altre
     * guardie cadute (musica, chiamata, silenzio, pausa, servizio fermo) senza riga.
     */
    private fun syncLaunchFallback() {
        if (launchFallbackEpisodeId == 0L && launchFallbackTapUntilMs == 0L) return
        val now = SystemClock.elapsedRealtime()
        dropStaleSnooze(now)
        when (
            LaunchFallbackPolicy.syncAction(
                launchFallbackEpisodeId, launchFallbackPresentedAtMs, launchFallbackTapUntilMs, now,
                serviceEnabled = prefs.enabled, inCall = music.isInCall(), quiet = isQuietNow(),
                snoozed = SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now),
                musicPlaying = music.isAnyMusicPlaying(),
                outputAllowed = startDecisionNow(now) == OutputDecision.ALLOW,
            )
        ) {
            LaunchFallbackSync.TIMEOUT -> clearLaunchFallback("TIMEOUT")
            LaunchFallbackSync.CLEAR -> clearLaunchFallback()
            else -> Unit
        }
    }

    /**
     * Tocco sull'avviso (l'attività ha già aperto l'app): episodio valido
     * consumato con riga TAP; con invio accettato riga LNCH e finestra del tocco
     * legata al pacchetto, poi il controllo preme Play senza toccare il backoff.
     */
    private fun onLaunchFallbackTap(episodeId: Long, dispatch: LaunchDispatch?) {
        val now = SystemClock.elapsedRealtime()
        val pkg = launchFallbackPkg
        // Episodio non valido (già consumato, altro o scaduto): niente da fare e la
        // finestra armata da un primo tocco resta; la scadenza la toglie la sincronizzazione.
        if (!LaunchFallbackPolicy.tapEpisodeValid(
                episodeId, launchFallbackEpisodeId, launchFallbackPresentedAtMs, now,
            )
        ) return
        clearLaunchFallback("TAP")
        if (!LaunchFallbackPolicy.tapArmsWindow(true, dispatch)) return
        log(LogType.LAUNCH, pkg, dispatch?.name.orEmpty(), Build.VERSION.SDK_INT.toLong())
        launchFallbackTapUntilMs = now + LaunchFallbackPolicy.TAP_WINDOW_MS
        launchFallbackTapPkg = pkg
        if (attemptInProgress) launchFallbackTapAttemptSeq = attemptSeq
    }

    /**
     * Chiusura dell'avviso (swipe): true se l'episodio presentato è stato
     * consumato (riga DISMISS) e non serve nessun controllo; false se
     * l'episodio è sconosciuto e decide il controllo normale. Una chiusura
     * vecchia mentre un altro episodio è presentato non lo tocca.
     */
    private fun onLaunchFallbackDismiss(episodeId: Long): Boolean {
        if (launchFallbackEpisodeId != 0L && episodeId != launchFallbackEpisodeId) return true
        if (launchFallbackEpisodeId == 0L) {
            clearLaunchFallback()
            return false
        }
        clearLaunchFallback("DISMISS")
        return true
    }

    /** Scadenza dei 60 s: episodio consumato con riga TIMEOUT, una sola volta. */
    private fun onLaunchFallbackTimeout(episodeId: Long) {
        if (destroyed || episodeId != launchFallbackEpisodeId) return
        val now = SystemClock.elapsedRealtime()
        if (!LaunchFallbackPolicy.episodeExpired(launchFallbackPresentedAtMs, now)) {
            val remaining = LaunchFallbackPolicy.NOTIFICATION_TIMEOUT_MS -
                (now - launchFallbackPresentedAtMs)
            HandlerCompat.postDelayed(
                handler, { onLaunchFallbackTimeout(episodeId) },
                LAUNCH_FALLBACK_TOKEN, remaining.coerceAtLeast(1L),
            )
            return
        }
        clearLaunchFallback("TIMEOUT")
    }

    /** Notifiche dell'app e canale dell'avviso attivi: senza, l'avviso non si può presentare. */
    private fun canPresentLaunchFallback(): Boolean {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(LaunchFallbackPolicy.CHANNEL_ID) == null) createChannel()
        val channel = manager.getNotificationChannel(LaunchFallbackPolicy.CHANNEL_ID) ?: return false
        return NotificationManagerCompat.from(this).areNotificationsEnabled() &&
            channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Azione dell'avviso verso il servizio, con episodio e motivo RESTART. */
    private fun launchFallbackAction(action: String, requestCode: Int, episodeId: Long): PendingIntent =
        PendingIntent.getService(
            this, requestCode,
            Intent(this, MusicWatchdogService::class.java).setAction(action)
                .putExtra(EXTRA_LAUNCH_FALLBACK_EPISODE, episodeId)
                .putExtra(EXTRA_REASON, StartReason.RESTART.code),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /**
     * Presentazione a fine tentativo (solo da [finishAttempt] senza musica):
     * matrice pura con guardie fresche, sempre (nessun opt-in, cooldown o
     * soppressione per la notifica dei fallimenti); notifiche spente = riga NONOTIF.
     */
    private fun maybePresentLaunchFallback(result: AttemptResult) {
        val candidate = launchFallbackCandidate ?: return
        launchFallbackCandidate = null
        // Episodio precedente scaduto durante il tentativo: consumato ora,
        // così non blocca come se fosse ancora attivo (mai sostituzione attiva).
        syncLaunchFallback()
        val now = SystemClock.elapsedRealtime()
        dropStaleSnooze(now)
        val decision = LaunchFallbackPolicy.shouldPresent(
            candidate = candidate,
            currentAttemptSeq = attemptSeq,
            resultNoMusic = result == AttemptResult.NO_MUSIC,
            musicPlayingOrStarting = music.playbackPhase() != PlaybackPhase.STOPPED ||
                music.isAnyMusicPlaying(),
            serviceEnabled = prefs.enabled && !destroyed,
            inCall = music.isInCall(),
            quiet = isQuietNow(),
            snoozed = SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now),
            askWaitingOrDeclined = askEpisode.phase != AskPhase.NONE || askPendingKeys.isNotEmpty(),
            outputAllow = startDecisionNow(now) == OutputDecision.ALLOW,
            sessionErrorBlocking = SessionErrorPolicy.blocksOpenings(sessionErrorSince),
            episodeAlreadyPresented = launchFallbackEpisodeId != 0L,
            notificationsEnabled = canPresentLaunchFallback(),
        )
        when (decision) {
            LaunchFallbackDecision.PRESENT -> presentLaunchFallback(candidate)
            LaunchFallbackDecision.NOTIFICATIONS_OFF -> {
                log(LogType.LAUNCH, candidate.pkg, "NONOTIF")
                flushLog()
            }
            LaunchFallbackDecision.BLOCKED -> Unit
        }
    }

    /**
     * Notifica toccabile dell'avviso (canale «Avvio»): solo l'etichetta
     * dell'app, mai dispositivo; il corpo apre [LaunchFallbackTapActivity]
     * (mai un servizio), swipe = chiusura, scadenza 60 s; riga SHOWN a riuscita.
     */
    private fun presentLaunchFallback(candidate: LaunchFallbackPolicy.Candidate) {
        val episodeId = ++launchFallbackSeq
        launchFallbackEpisodeId = episodeId
        launchFallbackPkg = candidate.pkg
        launchFallbackPresentedAtMs = SystemClock.elapsedRealtime()
        val text = getString(R.string.notif_launch_fallback_text, candidate.label)
        val notification = NotificationCompat.Builder(this, LaunchFallbackPolicy.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_launch_fallback_title, candidate.label))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(
                LaunchFallbackTapActivity.pendingIntent(
                    this, REQ_LAUNCH_FALLBACK_TAP, episodeId, candidate.pkg,
                    effectiveFor(activeKey).ignoreQuietHours,
                ),
            )
            .setDeleteIntent(
                launchFallbackAction(
                    ACTION_LAUNCH_FALLBACK_DISMISS, REQ_LAUNCH_FALLBACK_DISMISS, episodeId,
                ),
            )
            .setTimeoutAfter(LaunchFallbackPolicy.NOTIFICATION_TIMEOUT_MS)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .build()
        try {
            getSystemService(NotificationManager::class.java)
                .notify(LAUNCH_FALLBACK_NOTIFICATION_ID, notification)
        } catch (_: Exception) {
            // Permesso revocato tra il controllo e la presentazione: come
            // notifiche disattivate.
            clearLaunchFallback()
            log(LogType.LAUNCH, candidate.pkg, "NONOTIF")
            flushLog()
            return
        }
        log(LogType.LAUNCH, candidate.pkg, "SHOWN")
        flushLog()
        handler.removeCallbacksAndMessages(LAUNCH_FALLBACK_TOKEN)
        HandlerCompat.postDelayed(
            handler, { onLaunchFallbackTimeout(episodeId) },
            LAUNCH_FALLBACK_TOKEN, LaunchFallbackPolicy.NOTIFICATION_TIMEOUT_MS,
        )
    }

    // ------------------------------------------------------------------
    // Ritorno alla Home (Piano N° 40)
    // ------------------------------------------------------------------

    /**
     * Unico punto di azzeramento di candidato e pending Home: nuovo
     * tentativo, tentativo annullato, fine tentativo senza musica,
     * «Ferma», distruzione, ingresso in chiamata, ore di silenzio o pausa.
     * Sempre senza riga HOME: la riga (al massimo una per tentativo
     * riuscito, solo con opt-in e candidato) la scrivono la programmazione
     * scaduta e il fuoco.
     */
    private fun clearHomeReturn() {
        homeReturnCandidate = null
        homeReturnPending = null
        handler.removeCallbacksAndMessages(HOME_TOKEN)
    }

    /**
     * «Dopo l'avvio torna alla Home» per il dispositivo del tentativo (Piano N° 40, AMDEV8):
     * per dispositivo, altrimenti generale; riletto fresco ad armamento, programmazione e fuoco.
     */
    private fun homeReturnEnabledForAttempt(): Boolean = effectiveFor(attemptKey).homeReturn

    /**
     * Armamento a un'apertura riuscita (L/TAP/U con dispatch diverso da
     * FAILED in [openAndPlay], Q con invio riuscito in [sendSearch]):
     * [HomeReturnPolicy.arm] decide con opt-in, schermo interattivo
     * fail-closed e keyguard sbloccato in questo momento. L'ultima apertura
     * decide: sostituisce il candidato precedente o lo azzera se le guardie
     * sono cadute. Mai per comandi senza apertura, backoff, candidato
     * dell'avviso senza tocco, SELF o STILL_STARTING.
     */
    private fun armHomeReturn(source: HomeReturnPolicy.Source, pkg: String) {
        homeReturnCandidate = HomeReturnPolicy.arm(
            attemptSeq = attemptSeq,
            pkg = pkg,
            source = source,
            dispatchedAtElapsedMs = SystemClock.elapsedRealtime(),
            optInEnabled = homeReturnEnabledForAttempt(),
            interactive = music.isInteractiveFailClosed(),
            keyguardLocked = music.isKeyguardLocked(),
        )
    }

    /**
     * Programmazione da [finishPlaying] dopo `finishAttempt(PLAYING)`:
     * candidato dello stesso tentativo e pacchetto con apertura → PLAYING
     * entro [HomeReturnPolicy.MAX_DISPATCH_TO_PLAYING_MS], consumato una
     * volta sola e fuoco a +[HomeReturnPolicy.HOME_DELAY_MS] con token
     * dedicato, senza wake lock (se il telefono dorme il fuoco slitta e la
     * stantietà abortisce). Candidato scaduto con opt-in ancora acceso:
     * una riga SKIP_STALE. Candidato assente o di un altro tentativo:
     * niente, in silenzio.
     */
    private fun scheduleHomeReturn(pkg: String) {
        val candidate = homeReturnCandidate ?: return
        homeReturnCandidate = null
        val now = SystemClock.elapsedRealtime()
        val pending = HomeReturnPolicy.schedule(candidate, attemptSeq, pkg, now)
        if (pending == null) {
            if (homeReturnEnabledForAttempt() &&
                HomeReturnPolicy.isStaleAtPlaying(candidate, attemptSeq, pkg, now)
            ) {
                log(
                    LogType.HOME, candidate.pkg,
                    HomeReturnPolicy.Decision.SKIP_STALE.logDetail.orEmpty(),
                    (now - candidate.dispatchedAtElapsedMs).coerceAtLeast(0L),
                )
                flushLog()
            }
            return
        }
        homeReturnPending = pending
        handler.removeCallbacksAndMessages(HOME_TOKEN)
        HandlerCompat.postDelayed(
            handler, { fireHomeReturn(pending) },
            HOME_TOKEN, HomeReturnPolicy.HOME_DELAY_MS,
        )
    }

    /**
     * Fuoco della richiesta Home: pending consumato una volta sola, guardie
     * tutte fresche in [HomeReturnPolicy.decide] (opt-in e servizio attivo,
     * schermo interattivo e keyguard fail-closed, chiamata o audio da
     * chiamata, silenzio, pausa, app efficace e uscita e chiave dispositivo
     * invariate, fase PLAYING con attribuzione certa solo nella completa con
     * accesso, AlwaysMu non in primo piano, stantietà e cooldown). SEND =
     * [MusicController.goHome]: invio accettato scrive SENT_L/Q/TAP e arma
     * il cooldown, rifiutato scrive FAILED; nessuno stato dichiara la Home
     * mostrata. Ogni SKIP scrive la sua riga, salvo opt-in spento o
     * servizio fermo/distrutto (silenzio). Value = ms dall'apertura.
     */
    private fun fireHomeReturn(pending: HomeReturnPolicy.Pending) {
        if (homeReturnPending !== pending) return
        homeReturnPending = null
        handler.removeCallbacksAndMessages(HOME_TOKEN)
        val candidate = pending.candidate
        val now = SystemClock.elapsedRealtime()
        dropStaleSnooze(now)
        val kind = music.currentOutputKind()
        val freshKey = music.activeOutputKey(kind, lastConnectedKey)
        val completeWithAccess =
            BuildConfig.HAS_MEDIA_LISTENER && music.hasNotificationAccess()
        val decision = HomeReturnPolicy.decide(
            pending = pending,
            currentAttemptSeq = attemptSeq,
            attemptInProgress = attemptInProgress,
            optInEnabled = homeReturnEnabledForAttempt(),
            serviceEnabled = prefs.enabled,
            destroyed = destroyed,
            interactive = music.isInteractiveFailClosed(),
            keyguardLocked = music.isKeyguardLocked(),
            inCall = music.isInCall(),
            callLikeAudio = music.isCallLikeAudio(),
            quiet = isQuietNow(),
            snoozed = SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now),
            effectivePackage = effectivePackage(),
            outputAllowed = startDecision(now, kind, freshKey) == OutputDecision.ALLOW,
            deviceKeyChanged = !(attemptKey == freshKey || matchesKey(attemptKey, freshKey)),
            playbackPhase = music.playbackPhase(),
            completeWithAccess = completeWithAccess,
            playingPackage = if (completeWithAccess) music.playingPackage() else null,
            ownAppForeground = music.isOwnAppForeground(),
            nowElapsedMs = now,
            lastSentAtElapsedMs = homeReturnLastSentAtMs,
        )
        if (decision == HomeReturnPolicy.Decision.SEND) {
            val dispatch = music.goHome()
            val sentAt = SystemClock.elapsedRealtime()
            if (dispatch != LaunchDispatch.FAILED) {
                homeReturnLastSentAtMs = sentAt
                log(
                    LogType.HOME, candidate.pkg, candidate.source.sentDetail,
                    (sentAt - candidate.dispatchedAtElapsedMs).coerceAtLeast(0L),
                )
            } else {
                log(
                    LogType.HOME, candidate.pkg, "FAILED",
                    (sentAt - candidate.dispatchedAtElapsedMs).coerceAtLeast(0L),
                )
            }
            flushLog()
            return
        }
        if (homeReturnEnabledForAttempt() && prefs.enabled && !destroyed) {
            log(
                LogType.HOME, candidate.pkg, decision.logDetail.orEmpty(),
                (now - candidate.dispatchedAtElapsedMs).coerceAtLeast(0L),
            )
            flushLog()
        }
    }

    // ------------------------------------------------------------------
    // Ore di silenzio (Piano N° 16)
    // ------------------------------------------------------------------

    /**
     * Stato fresco dell'elenco di fasce: ora reale e fuso di sistema riletti a ogni chiamata,
     * mai in cache; il prossimo cambio unisce le fasce che si toccano (fine e allarme).
     */
    private fun quietStateNow(): QuietState =
        QuietHoursPolicy.state(prefs.quietSchedule, System.currentTimeMillis(), ZoneId.systemDefault())

    /** true se adesso le ore di silenzio valgono sul dispositivo attivo (lettura fresca). */
    private fun isQuietNow(): Boolean = isQuietFor(activeKey)

    /**
     * Ore di silenzio per [key] (Piano N° 16): nella fascia (lettura fresca, come
     * [quietStateNow]) e il dispositivo non ha «Ignora le ore di silenzio» (AMDEV8).
     */
    private fun isQuietFor(key: DeviceKey?): Boolean = QuietHoursPolicy.appliesTo(
        QuietHoursPolicy.isQuiet(prefs.quietSchedule, System.currentTimeMillis(), ZoneId.systemDefault()),
        effectiveFor(key).ignoreQuietHours,
    )

    /** Testo di stato nella fascia, con l'ora di fine se nota. */
    private fun quietStatus(state: QuietState = quietStateNow()): String {
        val next = state.nextTransitionMs ?: return getString(R.string.status_quiet)
        val hhmm = SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(next))
        return getString(R.string.status_quiet_until, hhmm)
    }

    /** PendingIntent dell'allarme di transizione: servizio, motivo RESTART, request code suo. */
    private fun quietPendingIntent(): PendingIntent = PendingIntent.getService(
        this, REQ_QUIET_TRANSITION,
        Intent(this, MusicWatchdogService::class.java).setAction(ACTION_QUIET_TRANSITION)
            .putExtra(EXTRA_REASON, StartReason.RESTART.code),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * Allarme alla prossima transizione (inizio o fine fascia): inesatto ma con risveglio
     * ([AlarmManager.setAndAllowWhileIdle] su RTC_WAKEUP, nessun permesso di allarme esatto),
     * così in silenzio non servono controlli periodici né wake lock. Si riprogramma solo se
     * l'istante cambia o lo stato è sconosciuto (mai deciso, o allarme già consegnato e
     * consumato: vedi [QuietHoursPolicy.shouldProgramAlarm]); fascia spenta o controllo
     * fermo: nessun allarme.
     */
    private fun scheduleQuietAlarm(state: QuietState) {
        val next = if (prefs.enabled) state.nextTransitionMs else null
        if (!QuietHoursPolicy.shouldProgramAlarm(quietAlarmAtMs, next)) return
        val alarm = getSystemService(AlarmManager::class.java)
        if (next == null) alarm.cancel(quietPendingIntent())
        else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, quietPendingIntent())
        quietAlarmAtMs = next
    }

    /** Nessun allarme di transizione: «Ferma», distruzione del servizio, allarme a controllo fermo. */
    private fun cancelQuietAlarm() {
        getSystemService(AlarmManager::class.java)?.cancel(quietPendingIntent())
        quietAlarmAtMs = null
    }

    /** PendingIntent dell'allarme di fine pausa: servizio, motivo RESTART, request code suo. */
    private fun snoozePendingIntent(): PendingIntent = PendingIntent.getService(
        this, REQ_SNOOZE_END,
        Intent(this, MusicWatchdogService::class.java).setAction(ACTION_SNOOZE_END)
            .putExtra(EXTRA_REASON, StartReason.RESTART.code),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * Unico punto di armamento dell'allarme di fine pausa a tempo (Piano N° 18),
     * idempotente: allinea l'allarme programmato alla scadenza salvata
     * ([SnoozePolicy.alarmAtMs]) e lo (ri)programma o cancella solo se l'istante
     * cambia o lo stato è sconosciuto ([SnoozePolicy.shouldRearm]). Allarme inesatto
     * ma con risveglio ([AlarmManager.setAndAllowWhileIdle] su
     * ELAPSED_REALTIME_WAKEUP, la stessa base della scadenza salvata, nessun permesso
     * di allarme esatto): può arrivare in ritardo in Doze, mai in anticipo sulla
     * scadenza. Prima scarta una pausa stantia o di un altro boot
     * ([dropStaleSnooze]), così non si arma mai una scadenza non valida. Lo chiamano
     * pausa manuale e automatica, «Riprendi», «fino alla connessione», fine pausa
     * alla connessione, avvio del servizio e ogni controllo (consegna compresa: se
     * la pausa si è allungata riarma invece di avviare). true se l'allarme è armato
     * alla scadenza attiva.
     */
    private fun syncSnoozeAlarm(now: Long = SystemClock.elapsedRealtime()): Boolean {
        dropStaleSnooze(now)
        val next = SnoozePolicy.alarmAtMs(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now)
        if (SnoozePolicy.shouldRearm(snoozeAlarmAtMs, next)) {
            val alarm = getSystemService(AlarmManager::class.java)
            if (next == null) alarm.cancel(snoozePendingIntent())
            else alarm.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, next, snoozePendingIntent())
            snoozeAlarmAtMs = next
        }
        return SnoozePolicy.isAlarmArmed(snoozeAlarmAtMs, prefs.snoozeUntil, prefs.snoozeUntilReconnect, now)
    }

    /** Nessun allarme di fine pausa: «Ferma», distruzione del servizio, allarme a controllo fermo. */
    private fun cancelSnoozeAlarm() {
        getSystemService(AlarmManager::class.java)?.cancel(snoozePendingIntent())
        snoozeAlarmAtMs = null
    }

    /** Contabilità della musica che suona (backoff, prima nota, rilevatore) e suo testo di stato. */
    private fun notePlaying(now: Long, selectedPackage: String?): StatusText {
        clearRelaunchBackoffIfSelectedPlays(selectedPackage)
        val afterStillStarting = pauseArming.onPlayingSeen(now)
        // Armato qui: il rilevatore non ha ancora visto «suona» (probeStream è venuto prima).
        if (afterStillStarting) showPlayingToDetector(now)
        if (awaitingFirstNote) noteFirstMusic(FirstNote.who(false, afterStillStarting))
        // Musica locale vista suonare: la riserva PLAY_PAUSE torna disponibile (non per Connect/Cast).
        playPauseLock.onMusicSeen(music.isLocalMusicActive())
        return playingStatusText()
    }

    /** Testo di stato «in riproduzione» (con titolo Spotify nello stato live): senza effetti, rileggibile. */
    private fun playingStatusText(): StatusText {
        val whoPkg = music.playingPackage()
        val who = whoPkg?.let { MusicApp.labelFor(it) ?: it }
        val generic = if (who != null) getString(R.string.status_playing_app, who) else getString(R.string.status_playing)
        // Standard col broadcast Spotify (Piano N° 27): «Spotify: <titolo>» sanificato solo
        // nello stato live in memoria e solo finché Spotify suona davvero; nel generico
        // persistito e nella notifica resta «Musica in riproduzione (Spotify)», mai il
        // titolo nel registro.
        val title = if (whoPkg == SpotifyBroadcastPolicy.SPOTIFY_PACKAGE) {
            music.spotifyTrackTitleForStatus()
        } else {
            null
        }
        if (title != null) {
            return StatusText(
                live = getString(
                    R.string.status_playing_track,
                    MusicApp.labelFor(SpotifyBroadcastPolicy.SPOTIFY_PACKAGE) ?: "Spotify",
                    title,
                ),
                persisted = generic,
            )
        }
        return StatusText(generic)
    }

    private fun runCheck() {
        // Ricontrollo breve dopo un DEFER del cancello «chiedi alla connessione»: il calcolo
        // dell'inattività in fondo non deve cancellarlo anche in attesa di risposta.
        var askDeferred = false
        // Servizio fermato (o «Ferma» arrivato prima di onDestroy): nessun controllo né wake lock.
        if (destroyed || !prefs.enabled) {
            releaseWakeLock()
            return
        }
        // Postato da onCreate prima di onStartCommand: il motivo dell'avvio non si sa ancora (ne arriva un altro).
        if (!startCommandSeen) return
        // «Ultimo controllo» per l'interfaccia (Piano N° 55); il prossimo lo fissa postCheck/cancelCheck.
        CheckSchedule.onCheckStarted(SystemClock.elapsedRealtime())
        // Prova reale dei metodi (Piano N° 21): il controllo resta in pausa e non interferisce;
        // un tentativo in corso si annulla. Alla fine la prova chiede un controllo subito.
        if (TrialGate.holds(SystemClock.elapsedRealtime())) {
            if (attemptInProgress) cancelAttempt()
            setStatus(getString(R.string.status_trial_running))
            scheduleNext()
            return
        }
        // Ore di silenzio (Piano N° 16) in testa al controllo: stato fresco, riga QUIET solo
        // ai cambi osservati qui (il primo controllo dell'istanza inizializza lo stato senza
        // riga: riavvio già in fascia niente START duplicato, fuori niente END spurio),
        // allarme alla prossima transizione e tentativo a cavallo della fascia annullato
        // subito. Nessun bypass: «Controlla ora», «Riprendi» e «Avvia» della domanda
        // arrivano tutti qui e nella fascia non avviano nulla.
        val quietState = quietStateNow()
        QuietHoursPolicy.transitionLogDetail(lastQuiet, quietState.quiet)?.let {
            log(LogType.QUIET, detail = it)
        }
        lastQuiet = quietState.quiet
        scheduleQuietAlarm(quietState)
        // Allarme di fine pausa allineato a ogni controllo (Piano N° 18): alla
        // consegna, se la pausa si è allungata, riarma alla nuova scadenza e il ramo
        // pausa qui sotto non avvia nulla; se è scaduta o tolta, cancella. Prima del
        // wake lock, così la decisione di dormire vede l'allarme già armato.
        syncSnoozeAlarm()
        // Avviso di ripartenza (Piano N° 39): episodio scaduto o guardie cadute
        // (uscita non ammessa, musica in riproduzione, chiamata, silenzio, pausa)
        // lo cancellano subito, anche con un tentativo in corso o in finestra
        // di tolleranza: per questo sta prima dei ritorni qui sotto.
        syncLaunchFallback()
        // Sul dispositivo attivo con «Ignora le ore di silenzio» (Piano N° 16) la fascia non
        // blocca: riga QUIET e allarme qui sopra restano quelli della fascia.
        val quietHere = QuietHoursPolicy.appliesTo(quietState.quiet, effectiveFor(activeKey).ignoreQuietHours)
        // Inizio ore di silenzio: osservazione del brano annullata senza riga (N° 22).
        if (quietHere) clearTrackObservation()
        // Inizio ore di silenzio: candidato e pending Home azzerati (Piano N° 40).
        if (quietHere) clearHomeReturn()
        if (quietHere && attemptInProgress) cancelAttempt()
        if (!attemptInProgress && prefs.relaunchFailureCount >= RelaunchBackoff.MAX_FAILURES && !prefs.relaunchFailureNoticeSent) {
            notifyRelaunchFailures()
        }
        updateWakeLock()
        // Eventi visti fuori dai momenti di scrittura (es. ingresso in modalità auto): sul disco ora.
        flushLog()
        val now = SystemClock.elapsedRealtime()
        // Volume del profilo alla connessione (Piano N° 11), prima della finestra di tolleranza.
        maybeScheduleConnectVolume(now)
        // Finestra dopo la connessione: nessun avvio, un solo controllo alla fine. Nella
        // fascia decide il ramo quiet più sotto (stato e inattività), la finestra resta.
        resumeRampIfPlaying(now)
        if (!quietHere && holdForConnectGrace(now)) return
        // Chiamate (Piano N° 36): letta una volta; alla fine breve attesa, poi controllo.
        val inCall = music.isInCall()
        val wasInCall = lastSeenInCall
        if (inCall && !wasInCall) log(LogType.CALL)
        if (AfterCall.isCallEnd(wasInCall, inCall)) {
            callEndedAt = now
            log(LogType.CALL_END)
        }
        lastSeenInCall = inCall
        // Chiamata in corso: osservazione del brano annullata senza riga (N° 22).
        if (inCall) clearTrackObservation()
        // Chiamata in corso: candidato e pending Home azzerati (Piano N° 40).
        if (inCall) clearHomeReturn()
        flushLog()
        if (holdAfterCall(now)) return
        dropStaleSnooze(now)
        if (!SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now) && prefs.snoozeUntil != 0L) {
            prefs.clearTimedSnooze()
            // Pausa scaduta con la musica ferma: il flusso torna a decidere solo dopo un nuovo avvio.
            // Se l'utente l'ha ripresa a mano resta armato: la sua pausa successiva va riconosciuta.
            if (PauseArming.disarmsAtSnoozeEnd(music.isAnyMusicPlaying())) pauseArming.disarm()
        }
        val snoozeDelay = nextCheckDelay(now)
        val plannedDelay = if (inCall) {
            minOf(
                snoozeDelay,
                AfterCall.nextCheckDelayMs(inCall, wasInCall, prefs.intervalSeconds * 1000L, modeListener != null),
            )
        } else {
            snoozeDelay
        }
        scheduleNext(plannedDelay)
        if (attemptInProgress) return
        refreshOutput()
        // Uscita aggiornata: wake lock rilasciato se ora si aspetta un'uscita (o tenuto se è tornata).
        updateWakeLock()
        resumeRampIfPlaying(now)
        // L'ingresso in modalità auto appena visto apre la finestra (aperta dopo `now`: ora nuova).
        if (!isQuietNow() && holdForConnectGrace(SystemClock.elapsedRealtime())) return

        val eff = effective()
        // Opt-in spento in «Dispositivi» a episodio in corso (anche dopo un «Non ora», senza
        // controlli periodici): il salvataggio invia ACTION_CHECK_NOW e questo controllo chiude
        // subito l'episodio e la domanda, senza aspettare il cancello; pausa, chiamata o rete
        // decidono poi l'avvio come sempre e i controlli periodici riprendono (Piano N° 25).
        if (AskOnConnectPolicy.optInOffClears(askEpisode, sameAskDevice(), eff.askOnConnect)) {
            clearAskEpisode()
        }
        val selectedApp = appFor(eff.appKey)
        val selectedPackage = packageFor(eff.appKey)
        // Fresco per i rami qui sotto: la fascia può essere iniziata o finita durante il controllo.
        val quiet = isQuietNow()
        // Mai sul dispositivo disattivato; l'altoparlante in attesa d'uscita come prima (Piano N° 10).
        // «Mantieni volume» sospeso nella fascia (Piano N° 16): il tetto qui sotto si applica
        // a questo controllo, ma nella fascia non ci sono controlli periodici per farlo
        // rispettare tra un evento e l'altro.
        if (!quiet && DeviceProfiles.enforcesVolume(startDecision(now), eff)) {
            applyVolumeWithOverride(eff.volumePercent, enforce = true)
        }
        // Tetto al volume (Piano N° 29), dopo «mantieni» e dopo refreshOutput: abbassa il
        // corrente sopra il tetto anche in pausa temporanea, mai in chiamata o su uscita non
        // ammessa o dispositivo disattivato.
        applyVolumeCap(eff, startDecision(now), inCall)
        watchSelectedSession(selectedPackage)
        // Standard: una pausa appena fatta (prima del controllo di 1 s) porta alla conferma, non a un avvio.
        probeStream()

        // Dopo refreshOutput: una connessione appena vista può aver tolto la pausa.
        val snoozed = SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now)
        val playing = music.isAnyMusicPlaying()
        // Musica partita da sola o a mano (Piano N° 25): episodio chiuso, domanda cancellata,
        // anche se una pausa o una chiamata decidono lo stato di questo controllo.
        if (playing) clearAskEpisode()
        val sessionInError = SessionErrorPolicy.isSelectedSessionInError(
            selectedPackage, music.sessionSnapshots(),
        )
        updateSessionError(
            inError = sessionInError,
            selectedPackage = selectedPackage,
            message = if (sessionInError) music.selectedSessionErrorMessage(selectedPackage) else null,
        )
        // Errore della sessione scelta: nessuna apertura (41); riprova senza aprire o attesa.
        val sessionErrorStatus = sessionErrorStatusText(selectedApp.label)
        val errorAction = SessionErrorPolicy.decide(
            sessionErrorSince != null, relaunchBackoffState(), System.currentTimeMillis(),
        )
        when {
            inCall -> setStatus(getString(R.string.status_in_call))
            // La pausa dopo la perdita di cuffie o auto vale anche durante una pausa temporanea.
            playing && checkLossPause() -> Unit
            // Durante una pausa temporanea non si avvia nulla.
            snoozed && playing -> setStatus(
                snoozeUntilText(now)?.let { getString(R.string.status_playing_snoozed_until, it) }
                    ?: getString(R.string.status_playing_snoozed_reconnect)
            )
            snoozed -> setStatus(snoozeStatus(now))
            // Ore di silenzio (Piano N° 16), dopo chiamata, pausa dopo la perdita e pausa
            // temporanea, prima di errore di sessione, conferma di pausa, uscita, attesa
            // all'avvio, rete e domanda alla connessione. La musica che suona non si ferma
            // mai: contabilità e testo di riproduzione come sempre; ferma, stato della fascia.
            quiet && playing -> {
                setStatus(notePlaying(now, selectedPackage))
                playingStatusSeq = statusSeq
            }
            quiet -> setStatus(quietStatus())
            playing -> {
                val text = notePlaying(now, selectedPackage)
                setStatus(sessionErrorStatus ?: text)
                if (sessionErrorStatus == null) playingStatusSeq = statusSeq
            }
            SessionErrorPolicy.showsStatus(errorAction) && sessionErrorStatus != null -> {
                setStatus(sessionErrorStatus)
                if (SessionErrorPolicy.reports(errorAction)) notifyRelaunchFailures()
            }
            // Musica appena fermata: si aspetta di sapere se è una pausa dell'utente.
            pauseConfirmPending -> setStatus(getString(R.string.status_pause_checking))
            else -> {
                val decision = startDecision(now)
                val status = statusFor(decision, now)
                // Attesa dopo il noisy: prossimo controllo alla sua fine se arriva prima (2 s con le esterne).
                if (decision == OutputDecision.HOLD_AFTER_NOISY) {
                    scheduleNext(
                        OutputPolicy.checkDelayDuringHold(
                            plannedDelay, OutputPolicy.holdRemainingMs(outputKind, lastNoisyAt, now)
                        )
                    )
                }
                when {
                    status != null -> setStatus(status)
                    // Qui la musica è ferma e la finestra chiusa (sempre vero): il caso «musica già
                    // partita da sola» è gestito dal ramo `playing` qui sopra.
                    ConnectGrace.shouldAct(connectedAt, now, graceMs, playing) -> {
                        // Attesa all'avvio (Piano N° 37): si blocca solo l'avvio, il resto del controllo gira.
                        val startupLeft = StartupHold.remainingMs(startupHold, now)
                        when (StartGate.block(startupLeft, 0L, false)) {
                            StartBlock.STARTUP -> {
                                setStatus(startupStatus(startupLeft))
                                scheduleNext(StartGate.recheckDelayMs(plannedDelay, startupLeft))
                            }
                            else -> {
                                // Rete (N° 26), salvo «Ha contenuti scaricati»: senza rete un tentativo, poi si aspetta.
                                val networkAware = NetworkPolicy.waitsForNetwork(prefs.hasOfflineContent(selectedApp.key))
                                val networkState = if (networkAware || prefs.relaunchOfflineUntilMs > 0L) {
                                    music.networkState()
                                } else {
                                    null
                                }
                                // Stessa transizione del callback (N° 26): OFFLINE resta «assente vista», ONLINE toglie l'attesa.
                                if (networkState != null) onNetworkSeen(networkState)
                                val offlineWait = RelaunchBackoff.offlineWaitSet(relaunchBackoffState())
                                if (NetworkPolicy.keepsOfflineWait(networkAware, networkState, offlineWait)) {
                                    val renewed = RelaunchBackoff.renewedOfflineWait(relaunchBackoffState(), System.currentTimeMillis())
                                    if (renewed.offlineUntilMs != prefs.relaunchOfflineUntilMs) saveRelaunchBackoff(renewed)
                                }
                                if (selectedPackage != null && networkState != null &&
                                    NetworkPolicy.blocksStart(networkAware, networkState, offlineWait)
                                ) {
                                    setStatus(sessionErrorStatus ?: StatusText(getString(R.string.status_no_network)))
                                } else {
                                    // Ultimo cancello (Piano N° 25): qui il controllo avvierebbe,
                                    // dopo finestra, chiamata, pausa, errore di sessione, attesa
                                    // all'avvio e rete. La domanda si presenta solo ora.
                                    askDeferred = askGateThenStart(eff, selectedApp)
                                }
                            }
                        }
                    }
                }
            }
        }
        val idleCheckDelay = IdleCheckPolicy.nextCheckDelayMs(
                decision = startDecision(now),
                snoozedUntilReconnect = prefs.snoozeUntilReconnect,
                timedSnoozeActive = !prefs.snoozeUntilReconnect && prefs.snoozeUntil > now,
                callRequiresPolling = inCall && modeListener == null,
                plannedDelayMs = plannedDelay,
                // In attesa di risposta o dopo un «Non ora» nessun controllo periodico
                // (Piano N° 25); un episodio solo armato segue la cadenza normale.
                askHold = AskOnConnectPolicy.askHold(askEpisode, askBlipPending()),
                // Nella fascia nessun controllo periodico, priorità massima (Piano N° 16):
                // risveglia l'allarme di fine fascia o un evento di sistema.
                quietHold = isQuietNow(),
                // Pausa a tempo con allarme armato: nessun controllo periodico, risveglia
                // l'allarme alla scadenza (Piano N° 18). Eccezione: tetto al volume
                // attivo sul dispositivo (Piano N° 29), che resta periodico alla
                // cadenza pianificata come prima; la chiamata sotto Android 12 è già
                // callRequiresPolling qui sopra.
                timedSnoozeAlarmArmed = SnoozePolicy.isAlarmArmed(
                    snoozeAlarmAtMs, prefs.snoozeUntil, prefs.snoozeUntilReconnect, now,
                ),
                capPollNeeded = DeviceProfiles.capsVolume(startDecision(now), eff, inCall),
                watchedSessionPlaying = playing && music.watchedSessionPlaying(),
            )
        if (idleCheckDelay == null && !askDeferred) {
            cancelCheck()
        } else if (idleCheckDelay != null && idleCheckDelay != plannedDelay) {
            scheduleNext(idleCheckDelay)
        }
    }

    /**
     * Come nella prima versione: prima si preme PLAY senza aprire nulla
     * (sessione multimediale, tasto PLAY all'app). Solo se dopo qualche secondo
     * non suona ancora si apre l'app. Con "Apri l'app prima di premere play" (scelta del dispositivo
     * attivo, altrimenti generale, Piano N° 24) si apre subito (utile se il play "al buio" fa partire
     * l'audio come una chiamata).
     * Se un'app sta già caricando (Piano N° 5) si aspetta senza inviare comandi; ogni tentativo
     * ha un tetto di comandi (Piano N° 6 e 49, [AttemptBudget]).
     */
    private fun startPlayback() {
        // Ingresso del tentativo (Piano N° 16): nella fascia non parte nessun tentativo,
        // da qualunque percorso si arrivi qui.
        if (isQuietNow()) {
            setStatus(quietStatus())
            updateWakeLock()
            return
        }
        // App, volume e «apri l'app prima» del dispositivo attivo, altrimenti quelli generali (Piano N° 10 e 24).
        val eff = effective()
        // Predefinita (Piano N° 42): risoluzione fresca a ogni tentativo;
        // fallback onesto senza avvio a vuoto e senza cambiare la scelta.
        // Risolta ma senza icona nel launcher non è «non installata»:
        // il pacchetto risolto si comanda senza aprirlo (canOpen false).
        val defaultResolution =
            if (DefaultMusicAppPolicy.isDefaultKey(eff.appKey)) music.defaultMusicAppResolution() else null
        if (defaultResolution != null && defaultResolution.decision.packageName == null) {
            setStatus(
                defaultMusicAppFallbackStatus(
                    defaultResolution.decision.fallback ?: DefaultMusicAppFallback.NONE_SET,
                ),
            )
            return
        }
        val app = if (defaultResolution != null) {
            val resolved = checkNotNull(defaultResolution.decision.packageName)
            MusicApp.findKnown(resolved) ?: MusicApp(defaultResolution.label ?: resolved, listOf(resolved))
        } else {
            appFor(eff.appKey)
        }
        val pkg = defaultResolution?.decision?.packageName ?: app.installedPackage(packageManager)
        if (pkg == null) {
            setStatus(getString(R.string.status_app_not_installed, app.label))
            return
        }
        // Nuovo tentativo: l'osservazione del brano precedente si annulla senza riga (N° 22);
        // riferimento letto ora, prima di comandi e riga TRY (solo completa con accesso).
        clearTrackObservation()
        trackRef.capture(music, pkg, prefs.diagGeneration)
        // Riprova con l'app in errore (41): tentativo normale senza aperture, conta come fallimento.
        attemptInSessionError = sessionErrorSince != null
        attemptDefaultCanOpen = defaultResolution?.decision?.canOpen ?: true
        attemptCanOpenApp = SessionErrorPolicy.attemptCanOpen(attemptDefaultCanOpen, attemptInSessionError)
        if (SessionErrorPolicy.countsTry(atCancel = false, retryAttempt = attemptInSessionError)) {
            saveRelaunchBackoff(RelaunchBackoff.onSessionErrorTry(relaunchBackoffState(), System.currentTimeMillis()))
        }
        attemptAppKey = app.key
        // Pagina scelta (Piano N° 33), solo per Brave o un browser fuori catalogo,
        // dell'app efficace (profili compresi), snapshot dopo la risoluzione e
        // prima dei comandi; mai registrato.
        attemptBrowserUrl = BrowserPagePolicy.savedPageIfAllowed(prefs.browserUrl(attemptAppKey)) { music.isChosenPageApp(attemptAppKey) }
        attemptInProgress = true
        attemptPlayingSeen = false
        // La finestra della ripresa (Piano N° 28) la apre solo finishAttempt di questo tentativo:
        // un tentativo annullato (cancelAttempt) la lascia chiusa.
        attemptEndedAtMs = 0L
        attemptKey = activeKey
        attemptEff = eff
        attemptVolume = eff.volumePercent
        attemptSeq++
        // Nuovo tentativo: candidato e pending Home del precedente azzerati
        // senza riga (Piano N° 40); si riarma solo a un'apertura riuscita.
        clearHomeReturn()
        // Candidato dell'avviso (Piano N° 39): si riarma in questo tentativo, se
        // serve; la finestra del tocco attiva ora appartiene a questo tentativo.
        launchFallbackCandidate = null
        if (LaunchFallbackPolicy.tapWindowActive(
                launchFallbackTapUntilMs, SystemClock.elapsedRealtime(),
            )
        ) {
            launchFallbackTapAttemptSeq = attemptSeq
        }
        browserTargets = emptyList()
        keptKind = null
        cancelDropCheck()
        // Metodo ricordato (Piano N° 9): letto una volta a inizio tentativo, scritto a fine tentativo.
        val stats = if (prefs.methodMemory) MethodStatsCodec.parse(prefs.methodStatsRaw)[pkg] else null
        attemptStats = stats
        attemptGen = prefs.diagGeneration
        // Completa: ordine con N (SNRBKL); standard: SRBKL e preferito N ignorato.
        plan = MethodRanker.order(stats, BuildConfig.HAS_MEDIA_LISTENER)
        budget = AttemptBudget(startedAtMs = SystemClock.elapsedRealtime(), pkg = pkg)
        log(
            LogType.ATTEMPT, pkg, MethodRanker.codes(plan),
            if (MethodRanker.isExploration(stats, BuildConfig.HAS_MEDIA_LISTENER)) 1L else 0L,
        )
        playersAtStart = music.mediaPlayerCount()
        applyAttemptVolume()

        when (music.playbackPhase()) {
            PlaybackPhase.PLAYING -> finishPlaying(app)
            PlaybackPhase.STARTING -> {
                setStatus(
                    if (music.isStartingFor(pkg)) getString(R.string.status_starting_wait, app.label)
                    else getString(R.string.status_starting_wait_other)
                )
                awaitStart(StartupVerify.initialDelayMs(pkg)) { onVerified(it, app) { sendFirstPlay(app, pkg) } }
            }
            PlaybackPhase.STOPPED -> sendFirstPlay(app, pkg)
        }
    }

    /** Play dalla notifica (Piano N° 12): sempre nella completa, mai nella standard; nessuna opzione per app. */
    private fun notificationPlayEnabled(): Boolean = BuildConfig.HAS_MEDIA_LISTENER

    /**
     * Primo comando senza aprire nulla, nell'ordine del metodo ricordato (Piano N° 9). L'app si apre
     * subito con "Apri l'app prima di premere play" del tentativo ([attemptEff], scelta del dispositivo
     * o generale, Piano N° 24) o se l'apertura ricordata è riuscita 2 volte di fila
     * ([MethodRanker.launchFirst]); altrimenti resta il secondo passo. Senza sessione dell'app e
     * con un servizio esportato la ripresa senza aprirla (Piano N° 8) è un metodo come gli altri.
     */
    private fun sendFirstPlay(app: MusicApp, pkg: String) {
        // Tocco sull'avviso (Piano N° 39): app già aperta dall'attività, si va
        // a openAndPlay senza guardare il backoff. Finestra scaduta: flusso normale.
        if (LaunchFallbackPolicy.tapOpened(
                launchFallbackTapUntilMs, launchFallbackTapPkg, pkg, SystemClock.elapsedRealtime(),
            ) && attemptCanOpenApp
        ) {
            openAndPlay(app, pkg)
            return
        }
        val now = SystemClock.elapsedRealtime()
        val noSession = !music.hasSession(pkg)
        val canLaunchNow = attemptCanOpenApp && noSession && music.hasBackgroundLaunchPrivilege() &&
            RelaunchBackoff.canLaunch(relaunchBackoffState(), System.currentTimeMillis())
        browserTargets = if (noSession) music.browserTargets(pkg) else emptyList()
        val avail = music.availablePlayMethods(pkg).map(StartMethod::of).toSet() +
            (if (canLaunchNow) setOf(StartMethod.LAUNCH) else emptySet()) +
            (if (browserTargets.isNotEmpty()) setOf(StartMethod.BROWSER) else emptySet())
        // Pagina scelta attiva (Piano N° 33): «apri l'app prima» e apertura
        // ricordata non anticipano la navigazione U; primo passo PLAY (o la
        // ripresa R del piano), poi N, R e solo dopo U al posto di L. Il
        // tocco Piano N° 39 qui sopra è l'unica eccezione di apertura subito.
        val deferOpening = UrlFallbackPolicy.deferLaunchFirst(
            hasPage = attemptBrowserUrl != null,
            tapWindowActive = false,
            canOpenApp = attemptCanOpenApp,
        )
        if (!deferOpening &&
            MethodRanker.launchFirst(plan, avail, noSession, attemptEff?.openAppFirst ?: prefs.openAppFirst, attemptStats)
        ) {
            // Piano N° 38: bloccato e opzione spenta, prima ripresa e ricerca vuota, poi l'apertura.
            if (LaunchBridgePolicy.defersOpening(lockedRoute())) resumeOrOpen(app, pkg) else openAndPlay(app, pkg)
            return
        }
        if (MethodRanker.first(plan, avail) == StartMethod.BROWSER) {
            resumeThenVerify(app, pkg) { firstKeyPlay(app, pkg) }
            return
        }
        firstKeyPlay(app, pkg)
    }

    /**
     * Primo PLAY senza aprire nulla; se la musica resta ferma, Play dalla notifica
     * (Piano N° 12, se non già usato e prima dell'apertura nel piano), poi ripresa
     * (se prima dell'apertura nel piano) o apertura.
     */
    private fun firstKeyPlay(app: MusicApp, pkg: String) {
        val method = sendPlay(pkg)
        if (method == null) {
            reserveOrFinish(app, pkg)
            return
        }
        setStatus(getString(R.string.status_no_music_sending_play, app.label, methodLabel(method)))
        awaitStart(StartupVerify.initialDelayMs(pkg)) {
            onVerified(it, app) { notificationThenResumeOrOpen(app, pkg) }
        }
    }

    /**
     * Play dalla notifica multimediale (Piano N° 12) dopo il primo PLAY fallito,
     * prima di ripresa e apertura: solo se non è già stato usato nel tentativo,
     * nel piano N viene prima dell'apertura (solo completa).
     * Invio solo-N, verifica [VERIFY_DELAY_MS], poi [resumeOrOpen]. Nessuna
     * scansione preliminare qui: la disponibilità del candidato la verifica
     * [sendPlay] (e [MusicController.playViaNotification] ri-scansiona prima
     * dell'invio); candidato assente = [sendPlay] null, nessun comando, si
     * prosegue con ripresa/apertura. Nessun bypass: ci si arriva solo dentro un
     * tentativo già passato da chiamata, silenzio, pausa, domanda ed errore di
     * sessione, e [sendPlay] ricontrolla fase ferma e chiamata.
     */
    private fun notificationThenResumeOrOpen(app: MusicApp, pkg: String) {
        val notificationIndex = plan.indexOf(StartMethod.NOTIFICATION)
        val launchIndex = plan.indexOf(StartMethod.LAUNCH)
        val beforeLaunch = notificationIndex >= 0 && (launchIndex < 0 || notificationIndex < launchIndex)
        if (budget.notificationPlays > 0 || !beforeLaunch || !notificationPlayEnabled()) {
            resumeOrOpen(app, pkg)
            return
        }
        val method = sendPlay(pkg, avoid = PlayMethod.entries.toSet() - PlayMethod.NOTIFICATION)
        if (method == null) {
            resumeOrOpen(app, pkg)
            return
        }
        setStatus(getString(R.string.status_no_music_sending_play, app.label, methodLabel(method)))
        awaitStart(VERIFY_DELAY_MS) { onVerified(it, app) { resumeOrOpen(app, pkg) } }
    }

    /**
     * Prima dell'apertura la ripresa senza aprire l'app, se non è già stata provata, l'app non ha una
     * sessione, ha un servizio esportato e nel piano la ripresa viene prima dell'apertura.
     */
    private fun resumeOrOpen(app: MusicApp, pkg: String) {
        if (budget.resumes == 0 && !music.hasSession(pkg)) {
            browserTargets = music.browserTargets(pkg)
            val avail = if (browserTargets.isNotEmpty()) setOf(StartMethod.BROWSER) else emptySet()
            if (LaunchBridgePolicy.resumeBeforeOpening(lockedRoute(), MethodRanker.resumeBeforeLaunch(plan, avail))) {
                resumeThenVerify(app, pkg) { searchThenOpen(app, pkg) }
                return
            }
        }
        searchThenOpen(app, pkg)
    }

    /** Piano N° 38: bloccato e opzione spenta, ricerca vuota dalla sessione prima di aprire. */
    private fun searchThenOpen(app: MusicApp, pkg: String) {
        val canOpen = RelaunchBackoff.canLaunch(relaunchBackoffState(), System.currentTimeMillis())
        val first = LaunchBridgePolicy.sessionSearchBeforeOpening(lockedRoute(), canOpen)
        if (!first || !sendSearch(app, pkg, sessionOnly = true)) return openAndPlay(app, pkg)
        awaitStart(StartupVerify.initialDelayMs(pkg)) { onVerified(it, app) { openAndPlay(app, pkg) } }
    }

    private fun lockedRoute() = LaunchBridgePolicy.route(prefs.launchBridgeEnabled, music.isKeyguardLocked())

    /**
     * Ripresa senza aprire l'app (Piano N° 8): una per tentativo ([AttemptBudget]), al massimo due
     * servizi entro [BrowserResume.CONNECT_TIMEOUT_MS]. Comando inviato o musica in partenza →
     * verifica (il collegamento si chiude alla fine); altrimenti [next].
     */
    private fun resumeThenVerify(app: MusicApp, pkg: String, next: () -> Unit) {
        val targets = browserTargets
        if (targets.isEmpty() || !budget.allows(StartCommand.RESUME, music.playbackPhase(), music.isInCall())) {
            next()
            return
        }
        budget.record(StartCommand.RESUME)
        log(LogType.COMMAND, pkg, StartMethod.BROWSER.code.toString())
        setStatus(getString(R.string.status_browser_resume, app.label))
        tryBrowser(attemptSeq, app, pkg, targets, 0, SystemClock.elapsedRealtime(), next)
    }

    private fun tryBrowser(
        id: Int, app: MusicApp, pkg: String, targets: List<BrowserTarget>, index: Int, startedAt: Long, next: () -> Unit,
    ) {
        val target = targets[index]
        music.resumeViaBrowser(
            target,
            BrowserResume.remainingMs(SystemClock.elapsedRealtime() - startedAt),
            decide = {
                // Senza effetti: solo letture (nessun log, nessun annullamento qui).
                BrowserResume.onConnected(
                    inCall = music.isInCall(),
                    attemptActive = attemptInProgress && !destroyed && prefs.enabled,
                    sameAttempt = id == attemptSeq,
                    // Stessa regola del servizio: anche l'attesa dopo lo scollegamento (noisy) chiude.
                    // Anche il dispositivo disattivato (DEVICE_OFF) chiude.
                    // Anche la fascia iniziata durante il collegamento chiude senza comando (Piano N° 16).
                    outputAllowed = startDecisionNow(SystemClock.elapsedRealtime()) == OutputDecision.ALLOW &&
                        !isQuietNow(),
                    phase = music.playbackPhase(),
                )
            },
            onResult = { outcome, ms -> onBrowserResult(id, app, pkg, targets, index, startedAt, outcome, ms, next) },
            // Tetto o sospensione hanno chiuso un collegamento tenuto: come la chiusura normale.
            onKeptClosed = { if (!destroyed) onKeptBrowserClosed() },
        )
    }

    private fun onBrowserResult(
        id: Int, app: MusicApp, pkg: String, targets: List<BrowserTarget>, index: Int, startedAt: Long,
        outcome: BrowserOutcome, ms: Long, next: () -> Unit,
    ) {
        if (destroyed || !prefs.enabled || id != attemptSeq || !attemptInProgress) {
            // Tentativo finito nel frattempo: chiudi solo il collegamento di questo tentativo.
            if (destroyed || id == attemptSeq) closeBrowser()
            return
        }
        // Solo in memoria: sul disco a fine tentativo.
        log(LogType.BROWSER, pkg, BrowserResume.logDetail(outcome, targets[index].kind), ms)
        if (BrowserResume.keepsConnection(outcome)) keptKind = targets[index].kind
        // Fascia iniziata durante la ripresa (Piano N° 16): tentativo annullato al primo
        // passo, nessun secondo servizio né passo successivo; la musica partita non si ferma.
        if (isQuietNow()) {
            cancelAttempt(quietStatus())
            updateWakeLock()
            return
        }
        val nextIndex = BrowserResume.nextTarget(targets.size, index, outcome, SystemClock.elapsedRealtime() - startedAt)
        if (nextIndex != null) {
            // Stessa ripresa (nessun nuovo RESUME): secondo servizio dopo un rifiuto rapido.
            tryBrowser(id, app, pkg, targets, nextIndex, startedAt, next)
            return
        }
        when (BrowserResume.after(outcome)) {
            AfterBrowser.VERIFY -> awaitStart(VERIFY_DELAY_MS) {
                onVerified(it, app) {
                    closeBrowser()
                    next()
                }
            }
            // postAttempt ricontrolla chiamata e uscita prima del passo successivo.
            AfterBrowser.NEXT -> postAttempt(0L) { next() }
        }
    }

    /**
     * Chiude il collegamento della ripresa. Se era rimasto aperto dopo il comando, l'app può fermare
     * la musica alla disconnessione: la fermata che segue non vale come pausa dell'utente con la
     * regola rapida dei 15 s (resta la regola dei 5 s di musica).
     */
    private fun closeBrowser(): Boolean {
        if (!music.closeBrowser()) return false
        onKeptBrowserClosed()
        return true
    }

    /** Un collegamento tenuto si è chiuso (qui o dentro MusicController): niente regola rapida, 10 s silenziosi. */
    private fun onKeptBrowserClosed() {
        pauseArming.onStopSeen()
        browserClosedAt = SystemClock.elapsedRealtime()
    }

    /** Dati del tentativo per il controllo della fermata alla chiusura. */
    private class DropWatch(
        val pkg: String, val kind: BrowserKind, val seq: Int, val gen: Int,
        val learned: Learned, val closedAt: Long,
    )

    /** Esito dell'apprendimento di un tentativo: contatore di R e preferito di prima, per [MethodRanker.afterDrop]. */
    private class Learned(val done: Boolean, val rBefore: MethodCount? = null, val preferredBefore: StartMethod? = null)

    /**
     * [BrowserResume.DROP_CHECK_MS] dopo la chiusura: se la musica partita con la ripresa si è fermata
     * senza altri eventi, riga DROP, verdetto «R ko» a posteriori e nessuna pausa dell'utente.
     */
    private fun checkDrop() {
        val w = dropWatch ?: return
        dropWatch = null
        if (destroyed) return
        val now = SystemClock.elapsedRealtime()
        val confirmed = BrowserResume.dropConfirmed(
            phase = music.playbackPhase(),
            sameAttempt = w.seq == attemptSeq,
            attemptActive = attemptInProgress,
            inCall = music.isInCall(),
            outputAllowed = startDecisionNow(now) == OutputDecision.ALLOW,
            snoozed = SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now),
            enabled = prefs.enabled,
        )
        if (!confirmed) return
        log(LogType.BROWSER, w.pkg, BrowserResume.logDetail(BrowserOutcome.DROPPED, w.kind), now - w.closedAt)
        // Solo se il tentativo aveva insegnato il successo e nessuno ha azzerato nel frattempo.
        if (w.learned.done && prefs.methodMemory && DiagGeneration.mayLearn(w.gen, prefs.diagGeneration)) {
            val book = MethodStatsCodec.parse(prefs.methodStatsRaw)
            val after = MethodRanker.afterDrop(book[w.pkg], w.learned.rBefore, w.learned.preferredBefore)
            prefs.methodStatsRaw = MethodStatsCodec.write(MethodStatsCodec.put(book, w.pkg, after))
        }
        // La fermata l'ha causata la chiusura, non l'utente.
        pauseDetector.reset()
        cancelPauseConfirm()
        flushLog()
    }

    private fun cancelDropCheck() {
        handler.removeCallbacks(dropCheckRunnable)
        dropWatch = null
    }

    /**
     * Apre l'app (o la pagina scelta U, Piano N° 33, se attiva per l'app efficace) e poi preme
     * play. Non la riapre se è stata aperta da poco senza successo: backoff, privilegio e tetto di
     * apertura sono gli stessi per U e L, e U esclude la ricerca vuota Q. Predefinita senza
     * launcher (Piano N° 42): nessuna apertura, solo un altro PLAY con un metodo non provato.
     * Con pagina nello snapshot si rilegge fresca prima di consumarla ([UrlFallbackPolicy.decide],
     * [urlOpeningGuardsPass]): cambiata o cancellata = L; rete offline certa con opt-in acceso =
     * nessuna navigazione; gestore VIEW assente = ripiego L senza consumi. Solo dopo backoff,
     * privilegio (mai alla cieca; il tocco Piano N° 39 non lo è) e budget si consumano e si
     * invia. Invio fallito dopo il preflight = U conta, PLAY con metodi non provati e candidato
     * avviso Piano N° 39 (che si arma anche senza privilegio con gestore presente). Il tocco già
     * aperto dall'attività ([LaunchFallbackPolicy.openStep]) salta apertura e backoff.
     */
    private fun openAndPlay(app: MusicApp, pkg: String) {
        if (!attemptCanOpenApp) {
            playThenVerify(app, pkg, budget.methods.toSet())
            return
        }
        val backoff = relaunchBackoffState()
        val nowMs = System.currentTimeMillis()
        val backoffCanLaunch = RelaunchBackoff.canLaunch(backoff, nowMs)
        // Privilegio noto (overlay o dispositivo companion associato, Piano
        // N° 23): solo così l'apertura si tenta, mai alla cieca, per L come per
        // U. La finestra del tocco (Piano N° 39) non lo è: vale solo se l'attività
        // ha già aperto questo pacchetto, senza apertura né backoff.
        val otherPrivilege = music.hasBackgroundLaunchPrivilege()
        val step = LaunchFallbackPolicy.openStep(
            LaunchFallbackPolicy.tapOpened(
                launchFallbackTapUntilMs, launchFallbackTapPkg, pkg, SystemClock.elapsedRealtime(),
            ),
            attemptCanOpenApp, backoffCanLaunch, otherPrivilege,
        )
        if (step == LaunchOpenStep.TAP_ALREADY_OPEN) {
            launchFallbackTapUntilMs = 0L
            launchFallbackTapPkg = ""
            awaitAfterOpen(app, pkg, HomeReturnPolicy.Source.TAP)
            return
        }
        val waitExtra = if (backoffCanLaunch) {
            ""
        } else {
            val wait = RelaunchBackoff.remainingMs(backoff, nowMs)
            getString(R.string.status_relaunch_wait, app.label, Prefs.formatInterval(((wait + 999) / 1000).toInt()))
        }
        val hasPrivilege = otherPrivilege

        val snapshot = attemptBrowserUrl
        if (snapshot != null && prefs.browserUrl(attemptAppKey) == snapshot) {
            val seq = attemptSeq
            val guardsPass = urlOpeningGuardsPass(pkg, seq)
            val networkOptIn = NetworkPolicy.waitsForNetwork(prefs.hasOfflineContent(attemptAppKey))
            val offlineCertain = networkOptIn &&
                music.networkState() == NetworkState.OFFLINE
            // Preflight solo se la navigazione è ancora possibile: a guardie
            // cadute o offline certo non si interroga e non si consuma nulla.
            val targetPresent = if (guardsPass && !offlineCertain) {
                music.browserUrlTargetPresent(pkg, snapshot)
            } else {
                null
            }
            val decision = UrlFallbackPolicy.decide(
                snapshotPresent = true,
                freshMatchesSnapshot = true,
                canOpenApp = attemptCanOpenApp,
                guardsPass = guardsPass,
                backoffCanLaunch = backoffCanLaunch,
                hasPrivilege = hasPrivilege,
                budgetAllowsOpening = budget.allows(
                    StartCommand.URL, music.playbackPhase(), music.isInCall(),
                    urlConfigured = true,
                    openingAvailable = targetPresent == true,
                ),
                targetPresent = targetPresent,
                networkOptIn = networkOptIn,
                networkOfflineCertain = offlineCertain,
            )
            when (decision) {
                UrlOpenDecision.URL -> {
                    openChosenPageAndPlay(app, pkg, snapshot, nowMs)
                    return
                }
                UrlOpenDecision.BLOCKED, UrlOpenDecision.SKIP_OFFLINE -> {
                    // Nessun privilegio ma gestore VIEW presente: candidato
                    // avviso Piano N° 39 per U, senza consumare nulla. A
                    // finestra del tocco scaduta in questo tentativo niente
                    // ri-notifica dell'episodio appena toccato.
                    if (decision == UrlOpenDecision.BLOCKED && !hasPrivilege &&
                        backoffCanLaunch && guardsPass && targetPresent == true
                    ) {
                        launchFallbackCandidate = LaunchFallbackPolicy.arm(
                            attemptSeq = attemptSeq,
                            pkg = pkg,
                            label = app.label,
                            attemptCanOpenApp = attemptCanOpenApp,
                            backoffCanLaunch = true,
                            hasPrivilege = false,
                            dispatch = null,
                            launchIntentPresent = true,
                            launchRecorded = false,
                            suppressRearm = launchFallbackTapAttemptSeq == attemptSeq,
                        ) ?: launchFallbackCandidate
                    }
                    playThenVerify(app, pkg, budget.methods.toSet(), waitExtra)
                    return
                }
                // Nessun gestore VIEW o query fallita: ripiego L qui sotto,
                // stesso tentativo e nessun consumo per U.
                UrlOpenDecision.LAUNCH -> Unit
            }
        }

        if (!backoffCanLaunch) {
            // Evita di riaprire l'app ad ogni controllo: solo un PLAY con un metodo non ancora provato.
            playThenVerify(app, pkg, budget.methods.toSet(), waitExtra)
            return
        }
        if (hasPrivilege) {
            val launchIntentPresent = music.hasLaunchIntent(pkg)
            val launchesBefore = budget.launches
            val dispatch = launch(pkg)
            // Invio fallito con intent presente: candidato DISPATCH_FAILED,
            // presentato solo a fine tentativo senza musica e con le guardie
            // fresche di allora. Intent assente nonostante l'app apribile è
            // escluso: il tocco non lo farebbe comparire.
            launchFallbackCandidate = LaunchFallbackPolicy.arm(
                attemptSeq = attemptSeq,
                pkg = pkg,
                label = app.label,
                attemptCanOpenApp = attemptCanOpenApp,
                backoffCanLaunch = true,
                hasPrivilege = true,
                dispatch = dispatch,
                launchIntentPresent = launchIntentPresent,
                launchRecorded = budget.launches > launchesBefore,
            ) ?: launchFallbackCandidate
            if (dispatch != LaunchDispatch.FAILED) {
                awaitAfterOpen(
                    app, pkg, HomeReturnPolicy.Source.LAUNCH,
                )
                return
            }
        } else {
            // Nessun privilegio: candidato NO_PRIVILEGE solo con intent di
            // avvio presente (senza, il tocco prometterebbe un'apertura
            // impossibile), salvo finestra del tocco scaduta prima
            // dell'invio in questo tentativo (niente ri-notifica
            // dell'episodio appena toccato).
            launchFallbackCandidate = LaunchFallbackPolicy.arm(
                attemptSeq = attemptSeq,
                pkg = pkg,
                label = app.label,
                attemptCanOpenApp = attemptCanOpenApp,
                backoffCanLaunch = true,
                hasPrivilege = false,
                dispatch = null,
                launchIntentPresent = music.hasLaunchIntent(pkg),
                launchRecorded = false,
                suppressRearm = launchFallbackTapAttemptSeq == attemptSeq,
            ) ?: launchFallbackCandidate
        }
        playThenVerify(app, pkg, budget.methods.toSet())
    }

    /**
     * Dopo un'apertura riuscita (L o tocco sull'avviso, Piano N° 39): candidato
     * Home (Piano N° 40), stato e verifica; il Play dalla notifica già usato
     * nel tentativo non si ripete (Piano N° 12).
     */
    private fun awaitAfterOpen(app: MusicApp, pkg: String, source: HomeReturnPolicy.Source) {
        armHomeReturn(source, pkg)
        setStatus(getString(R.string.status_no_music_opening, app.label))
        val avoidAfterLaunch =
            if (budget.notificationPlays > 0) setOf(PlayMethod.NOTIFICATION) else emptySet()
        awaitStart(LAUNCH_DELAY_MS) {
            onVerified(it, app) { playThenVerify(app, pkg, avoidAfterLaunch) }
        }
    }

    /**
     * Guardie fresche prima di navigare sulla pagina scelta (Piano N° 33):
     * stesso tentativo, servizio attivo, fase ferma, fuori chiamata, ore di
     * silenzio e pausa temporanea, nessuna domanda «chiedi» in attesa o
     * rifiutata, uscita ammessa ora, app scelta non in errore,
     * app e pacchetto efficaci invariati rispetto al tentativo.
     */
    private fun urlOpeningGuardsPass(pkg: String, seq: Int): Boolean {
        val now = SystemClock.elapsedRealtime()
        dropStaleSnooze(now)
        return seq == attemptSeq && attemptInProgress && !destroyed && prefs.enabled &&
            music.playbackPhase() == PlaybackPhase.STOPPED && !music.isInCall() &&
            !isQuietNow() &&
            !SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, now) &&
            askEpisode.phase == AskPhase.NONE && askPendingKeys.isEmpty() &&
            startDecisionNow(now) == OutputDecision.ALLOW &&
            sessionErrorSince == null &&
            attemptEff?.appKey == effective().appKey &&
            effectivePackage() == pkg && budget.pkg == pkg
    }

    /**
     * Consumo e invio della pagina scelta (Piano N° 33), solo dopo guardie,
     * preflight, backoff, privilegio e budget: backoff `onLaunch`, budget
     * URL e CMD U si registrano prima dell'invio e contano anche se l'invio
     * fallisce dopo il preflight (niente ripiego L immediato). Riga LNCH
     * PI/DIRECT solo a invio accettato, stato generico con la sola
     * etichetta dell'app: indirizzo e host mai in registro, stato,
     * notifica o log. A invio riuscito candidato Home sorgente URL
     * (Piano N° 40) e verifica come dopo L, con N già usato escluso; a
     * invio fallito candidato avviso Piano N° 39 e PLAY non provati.
     */
    private fun openChosenPageAndPlay(app: MusicApp, pkg: String, url: String, nowMs: Long) {
        val urlsBefore = budget.urls
        saveRelaunchBackoff(RelaunchBackoff.onLaunch(relaunchBackoffState(), nowMs))
        budget.record(StartCommand.URL)
        log(LogType.COMMAND, pkg, "U")
        val dispatch = music.openBrowserUrl(pkg, url)
        if (dispatch != LaunchDispatch.FAILED) {
            launchesSinceConnect++
            log(LogType.LAUNCH, pkg, dispatch.name, Build.VERSION.SDK_INT.toLong())
            armHomeReturn(HomeReturnPolicy.Source.URL, pkg)
            setStatus(getString(R.string.status_opening_chosen_page, app.label))
            val avoidAfterUrl =
                if (budget.notificationPlays > 0) setOf(PlayMethod.NOTIFICATION) else emptySet()
            awaitStart(LAUNCH_DELAY_MS) {
                onVerified(it, app) { playThenVerify(app, pkg, avoidAfterUrl) }
            }
            return
        }
        launchFallbackCandidate = LaunchFallbackPolicy.arm(
            attemptSeq = attemptSeq,
            pkg = pkg,
            label = app.label,
            attemptCanOpenApp = attemptCanOpenApp,
            backoffCanLaunch = true,
            hasPrivilege = true,
            dispatch = dispatch,
            launchIntentPresent = true,
            launchRecorded = budget.urls > urlsBefore,
        ) ?: launchFallbackCandidate
        playThenVerify(app, pkg, budget.methods.toSet())
    }

    /**
     * Un PLAY con il primo metodo non in [avoid], poi verifica; finiti i PLAY del tentativo
     * (al massimo 2 normali più 1 dalla notifica, Piano N° 12) si passa alla riserva o
     * alla verifica finale.
     */
    private fun playThenVerify(app: MusicApp, pkg: String, avoid: Set<PlayMethod>, extra: String = "") {
        val method = sendPlay(pkg, avoid)
        if (method == null) {
            reserveOrFinish(app, pkg, extra)
            return
        }
        awaitStart(VERIFY_DELAY_MS) { onVerified(it, app) { playThenVerify(app, pkg, avoid + method, extra) } }
    }

    /**
     * Tasto di riserva PLAY_PAUSE (Piano N° 49): solo con l'opzione dell'app accesa, dopo un PLAY
     * fallito, una volta, con la musica ferma e senza un player nuovo; poi l'ultima risorsa
     * (ricerca vuota, Piano N° 13) o la verifica finale.
     */
    private fun reserveOrFinish(app: MusicApp, pkg: String, extra: String = "") {
        if (sendPlayPause(app, pkg) == null) {
            searchOrFinish(app, pkg, extra)
            return
        }
        awaitStart(VERIFY_DELAY_MS) { onVerified(it, app) { searchOrFinish(app, pkg, extra) } }
    }

    /**
     * Ultima risorsa (Piano N° 13, [PlayFromSearchPolicy]): ricerca vuota play-from-search, solo
     * se il dispositivo ha scelto «Riproduci qualcosa» e dopo un'apertura in questo tentativo
     * ([AttemptBudget], cadenza del backoff); altrimenti la verifica finale.
     */
    private fun searchOrFinish(app: MusicApp, pkg: String, extra: String = "") {
        if (!sendSearch(app, pkg)) {
            verifyFinal(app, extra)
            return
        }
        awaitStart(StartupVerify.initialDelayMs(pkg)) {
            onVerified(it, app) { verifyFinal(app, extra) }
        }
    }

    // ---------- Unico punto per ogni comando (agganci per il registro del Piano N° 7) ----------

    /**
     * Un PLAY se il tetto lo permette; restituisce il metodo usato o null se non
     * inviato. Solo a musica ferma e fuori chiamata ([AttemptBudget.allowsPlay]).
     * L'avoid effettivo unisce [avoid] e il budget: PLAY normali esauriti evitano
     * S/B/K ma non N, N esaurito o non disponibile evita N ma non gli altri. Metodo
     * scelto non disponibile o non consentito = null, mai un ripiego sul tasto di
     * sistema fuori budget; il ripiego su K vale solo se sessione o tasto all'app
     * spariscono all'invio e K è ancora consentito. Per N budget e registro si
     * scrivono prima dell'invio e si restituisce N anche se l'invio fallisce o
     * se la guardia fresca immediatamente prima dell'invio (servizio attivo,
     * fuori dalle ore di silenzio, nella completa) lo blocca:
     * la verifica successiva passa da [postAttempt], che annulla il tentativo
     * se nel frattempo è iniziata la fascia o il servizio è stato fermato.
     */
    private fun sendPlay(pkg: String, avoid: Set<PlayMethod> = emptySet()): PlayMethod? {
        if (music.isInCall() || music.playbackPhase() != PlaybackPhase.STOPPED) return null
        val notificationEnabled = notificationPlayEnabled()
        val effectiveAvoid = avoid + budget.avoidMethods(notificationEnabled)
        val method = PlayMethods.pick(
            music.availablePlayMethods(pkg),
            effectiveAvoid,
            MethodRanker.playOrder(plan),
        ) ?: return null
        if (!budget.allowsPlay(method, music.playbackPhase(), music.isInCall(), notificationEnabled)) {
            return null
        }
        if (method == PlayMethod.NOTIFICATION) {
            budget.record(StartCommand.PLAY, method)
            log(LogType.COMMAND, pkg, StartMethod.NOTIFICATION.code.toString())
            // Guardia fresca immediatamente prima dell'invio: le scansioni di
            // disponibilità e ri-classificazione possono aver richiesto tempo.
            if (!destroyed && prefs.enabled && !isQuietNow() && notificationPlayEnabled()) {
                music.sendPlay(pkg, method)
            }
            return method
        }
        val used = if (music.sendPlay(pkg, method)) {
            method
        } else if (
            (method == PlayMethod.SESSION || method == PlayMethod.APP_BUTTON) &&
            PlayMethod.SYSTEM_KEY !in effectiveAvoid &&
            budget.allowsPlay(PlayMethod.SYSTEM_KEY, music.playbackPhase(), music.isInCall(), notificationEnabled)
        ) {
            // Sessione o ricevitore spariti nel frattempo: tasto di sistema, se consentito.
            music.sendPlay(pkg, PlayMethod.SYSTEM_KEY)
            PlayMethod.SYSTEM_KEY
        } else {
            return null
        }
        budget.record(StartCommand.PLAY, used)
        log(LogType.COMMAND, pkg, StartMethod.of(used).code.toString())
        return used
    }

    /** Il PLAY_PAUSE di riserva se il tetto e l'opzione dell'app lo permettono; null se non inviato. */
    private fun sendPlayPause(app: MusicApp, pkg: String): PlayMethod? {
        val allowed = budget.allows(
            StartCommand.PLAY_PAUSE, music.playbackPhase(), music.isInCall(),
            playPauseEnabled = playPauseLock.allows(prefs.playPauseFallback(app.key)),
            newMediaPlayer = music.mediaPlayerCount() > playersAtStart,
        )
        if (!allowed) return null
        setStatus(getString(R.string.status_reserve_key, app.label))
        val used = music.sendPlayPause(pkg)
        budget.record(StartCommand.PLAY_PAUSE, used)
        log(LogType.COMMAND, pkg, "PP")
        return used
    }

    /**
     * Niente da riprendere (Piano N° 13): l'azione del dispositivo attivo, senza scelta niente
     * ([EmptyResumePolicy.resolve]); il comando lo decide
     * [EmptyCommandPolicy] (tetto dei comandi, chiamata, privilegi). Ricerca vuota (CMD Q) come
     * prima; playlist (CMD P, mai l'URI) con lo stesso invio delle altre aperture
     * ([MusicController.openPlaylist]), nello slot della ricerca. false se nessun comando inviato.
     */
    private fun sendSearch(app: MusicApp, pkg: String, sessionOnly: Boolean = false): Boolean {
        val eff = attemptEff
        val action = EmptyResumePolicy.forAttempt(eff)
        if (action == EmptyResume.None) return false
        val inCall = music.isInCall()
        // Completa con sessione dell'app: prima transportControls.playFromSearch("", null).
        // Solo se la sessione dichiara ACTION_PLAY_FROM_SEARCH.
        val sessionSearch = action is EmptyResume.Search && BuildConfig.HAS_MEDIA_LISTENER &&
            PlayFromSearchPolicy.useSession(
                BuildConfig.HAS_MEDIA_LISTENER,
                music.hasSessionFor(pkg),
                PlayFromSearchPolicy.actionsSupportSearch(music.sessionActions(pkg)),
            )
        if (sessionOnly && !sessionSearch) return false
        val command = EmptyCommandPolicy.decide(
            action = action,
            inCall = inCall,
            budgetAllows = budget.allows(StartCommand.SEARCH, music.playbackPhase(), inCall, searchEnabled = true, beforeOpening = sessionOnly),
            canLaunchFromBackground = action is EmptyResume.Search && music.canLaunchFromBackground(),
            searchTargetPresent = action is EmptyResume.Search && music.playFromSearchTarget(pkg) != null,
            hasLaunchPrivilege = action is EmptyResume.Playlist && music.hasBackgroundLaunchPrivilege(),
            playlistTargetPresent = action is EmptyResume.Playlist && music.playlistTargetPresent(pkg, action.uri),
            sessionSearch = sessionSearch,
        )
        when (command) {
            EmptyCommand.NONE -> return false
            EmptyCommand.PLAYLIST_BLOCKED -> {
                log(LogType.LAUNCH, pkg, "P_BLOCKED")
                return false
            }
            // L'app scelta non gestisce l'indirizzo (es. playlist spotify: e app YouTube Music).
            EmptyCommand.PLAYLIST_NO_TARGET -> {
                log(LogType.LAUNCH, pkg, "P_NOAPP")
                return false
            }
            EmptyCommand.SEARCH -> {
                // Prima la sessione (completa), che non apre l'app; se non c'è o fallisce,
                // l'intent come prima, solo con overlay e attività. Senza nessuna delle due
                // nessun comando: niente «Q» fittizio nel registro.
                val viaSession = sessionSearch && music.playFromSearchViaSession(pkg)
                val route = PlayFromSearchPolicy.route(viaSession, music.canLaunchFromBackground() && !sessionOnly, music.playFromSearchTarget(pkg) != null)
                if (route == SearchRoute.NONE) return false
                // Anche un intent rifiutato conta: una sola ricerca vuota per tentativo.
                budget.record(StartCommand.SEARCH)
                log(LogType.COMMAND, pkg, "Q")
                setStatus(getString(R.string.status_play_from_search, app.label))
                if (viaSession) return true
                // Candidato Home (Piano N° 40) solo a invio riuscito: l'ultima
                // apertura decide e sostituisce (o azzera) quello dell'apertura L.
                if (music.playFromSearch(pkg)) {
                    armHomeReturn(HomeReturnPolicy.Source.SEARCH, pkg)
                }
                return true
            }
            EmptyCommand.PLAYLIST -> {
                val uri = (action as EmptyResume.Playlist).uri
                // Conta nello slot della ricerca anche se l'invio fallisce; nel registro mai l'URI.
                budget.record(StartCommand.SEARCH)
                log(LogType.COMMAND, pkg, "P")
                setStatus(getString(R.string.status_opening_playlist, app.label))
                val dispatch = music.openPlaylist(pkg, uri)
                if (dispatch == LaunchDispatch.FAILED) {
                    log(LogType.LAUNCH, pkg, "P_FAILED")
                } else {
                    log(LogType.LAUNCH, pkg, dispatch.name, Build.VERSION.SDK_INT.toLong())
                    armHomeReturn(HomeReturnPolicy.Source.SEARCH, pkg)
                }
                return true
            }
        }
    }

    /**
     * Apre l'app se il tetto lo permette (una volta per tentativo, Piano N° 23).
     * CMD L, budget e backoff si registrano prima dell'invio e contano anche se
     * l'invio fallisce ([LaunchDispatch.FAILED]: intent assente o rifiutato),
     * altrimenti il controllo successivo ripete subito l'apertura impossibile.
     * Riga LNCH solo a invio accettato (PI o DIRECT, value = API Android): dice
     * come è partito l'intent, non che l'app si sia aperta.
     */
    private fun launch(pkg: String): LaunchDispatch {
        if (!attemptCanOpenApp) return LaunchDispatch.FAILED
        if (!budget.allows(StartCommand.LAUNCH, music.playbackPhase(), music.isInCall())) {
            return LaunchDispatch.FAILED
        }
        saveRelaunchBackoff(RelaunchBackoff.onLaunch(relaunchBackoffState(), System.currentTimeMillis()))
        budget.record(StartCommand.LAUNCH)
        log(LogType.COMMAND, pkg, StartMethod.LAUNCH.code.toString())
        val dispatch = music.launchApp(pkg)
        if (dispatch != LaunchDispatch.FAILED) {
            launchesSinceConnect++
            log(LogType.LAUNCH, pkg, dispatch.name, Build.VERSION.SDK_INT.toLong())
        }
        return dispatch
    }

    private fun methodLabel(method: PlayMethod): String = getString(
        when (method) {
            PlayMethod.SESSION -> R.string.method_session
            PlayMethod.NOTIFICATION -> R.string.method_notification
            PlayMethod.APP_BUTTON -> R.string.method_app_button
            PlayMethod.SYSTEM_KEY -> R.string.method_system_key
        }
    )

    /**
     * Verifica a passi di 500 ms ([StartupVerify]): esce appena la musica suona; ferma dopo
     * [baseMs]; se sta partendo aspetta fino a 8 s. Ogni passo passa da [postAttempt] (chiamata,
     * uscita audio, annullamento). Il tempo si misura con elapsedRealtime dall'invio del comando.
     */
    private fun awaitStart(baseMs: Long, onResult: (VerifyResult) -> Unit) {
        val startedAt = SystemClock.elapsedRealtime()
        fun step() {
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            val next = StartupVerify.next(music.playbackPhase(), elapsed, baseMs)
            val result = next.result
            if (result != null) onResult(result) else postAttempt(next.waitMs) { step() }
        }
        postAttempt(StartupVerify.STEP_MS) { step() }
    }

    private fun onVerified(result: VerifyResult, app: MusicApp, onStopped: () -> Unit) {
        when (result) {
            VerifyResult.PLAYING -> finishPlaying(app)
            VerifyResult.STILL_STARTING -> finishStillStarting(app)
            VerifyResult.STOPPED -> onStopped()
        }
    }

    /** L'app sta ancora caricando: non la si apre, si ricontrolla tra al massimo 30 s. */
    private fun finishStillStarting(app: MusicApp) {
        val delay = StartupVerify.recheckDelayMs(nextCheckDelay(SystemClock.elapsedRealtime()))
        val wait = Prefs.formatInterval(((delay + 999) / 1000).toInt())
        // Il nome dell'app solo se a caricare è proprio lei (il comportamento non cambia).
        // Pacchetto del tentativo, non installedPackage: la predefinita
        // senza launcher risulterebbe «non installata» pur caricando.
        val own = budget.pkg.isNotEmpty() && music.isStartingFor(budget.pkg)
        // Se parte entro 30 s, l'ha avviata AlwaysMu: il flusso potrà segnalare la pausa dell'utente.
        if (budget.steps.isNotEmpty()) pauseArming.onStillStartingAfterCommand(SystemClock.elapsedRealtime())
        finishAttempt(
            if (own) getString(R.string.status_still_starting, app.label, wait)
            else getString(R.string.status_still_starting_other, app.label, wait),
            AttemptResult.STILL_STARTING,
        )
        scheduleNext(delay)
    }

    private fun verifyFinal(app: MusicApp, extra: String = "") {
        when (music.playbackPhase()) {
            PlaybackPhase.PLAYING -> finishPlaying(app)
            PlaybackPhase.STARTING -> finishStillStarting(app)
            PlaybackPhase.STOPPED -> {
                if (SessionErrorPolicy.noLauncherStatus(attemptDefaultCanOpen)) {
                    // Stato dedicato, non «non installata» né il consiglio
                    // «Mostra sopra altre app»: senza launcher l'app non
                    // si può aprire, si possono solo inviare comandi.
                    finishAttempt(
                        getString(R.string.status_default_music_app_no_launcher, app.label),
                        AttemptResult.NO_MUSIC,
                        app.label,
                    )
                    return
                }
                // Piano N° 61: il testo dice cosa fare; l'attesa prima della prossima apertura
                // ([extra], «Riprovo ad aprire … tra …») segue come seconda frase.
                val main = when (
                    NoMusicStatus.hint(
                        music.canLaunchFromBackground(), BuildConfig.HAS_MEDIA_LISTENER, music.hasNotificationAccess(),
                        lockedOff = LaunchBridgePolicy.defersOpening(lockedRoute()),
                    )
                ) {
                    NoMusicHint.OVERLAY -> getString(R.string.status_no_music_overlay, app.label)
                    NoMusicHint.ACCESS -> getString(R.string.status_no_music_access, app.label)
                    NoMusicHint.LOCKED -> getString(R.string.status_no_music_locked, app.label)
                    NoMusicHint.NONE -> getString(R.string.status_no_music, app.label)
                }
                finishAttempt(NoMusicStatus.join(main, extra), AttemptResult.NO_MUSIC, app.label)
            }
        }
    }

    private fun finishPlaying(app: MusicApp) {
        watchSelectedSession()
        if (!attemptInProgress) return
        // Musica partita: avviso di ripartenza cancellato (Piano N° 39).
        clearLaunchFallback()
        clearRelaunchBackoff()
        // Rampa del volume (Piano N° 28) solo da qui, dopo PLAYING.
        attemptPlayingSeen = true
        applyAttemptVolume()
        // La musica ha suonato: una fermata successiva può essere una pausa dell'utente.
        val now = SystemClock.elapsedRealtime()
        pauseDetector.onPoll(true, pauseOutputAllowed(), false, now)
        // Avviata da AlwaysMu con un comando: il flusso audio può segnalare la pausa (fermata entro 15 s compresa).
        if (budget.steps.isNotEmpty()) pauseArming.onStartedByCommand(now)
        // Scritta sul disco con l'esito, subito dopo.
        if (awaitingFirstNote) noteFirstMusic(FirstNote.who(budget.steps.isNotEmpty(), false), flush = false)
        val commanded = budget.steps.isNotEmpty()
        finishAttempt(
            getString(R.string.status_started, app.label),
            AttemptResult.PLAYING,
        )
        // Audio uscito come una chiamata (Piano N° 24): sul dispositivo attivo senza
        // scelta manuale si impara «apri prima l'app» (al posto del vecchio avviso ⚠), dopo una
        // seconda lettura a 500 ms.
        scheduleOpenFirstLearning(app)
        // Conferma per l'interfaccia (Piano N° 60 e 67): solo musica partita con un comando.
        if (AttemptNotice.reports(AttemptResult.PLAYING, commanded)) AttemptNotice.onSuccess()
        // Ritorno alla Home (Piano N° 40): candidato dello stesso tentativo e
        // pacchetto, PLAYING entro 20 s dall'apertura, consumato una volta e
        // programmato a +1,5 s senza wake lock; scaduto = riga SKIP_STALE.
        // Nessun testo di stato dichiara la Home richiesta o mostrata.
        scheduleHomeReturn(budget.pkg)
        // Diagnostica del brano (N° 22): ogni tentativo riuscito, comandato o ripartito da solo.
        if (TrackCheck.observes(
                trackRef.eligible, budget.pkg, fromAttempt = true, commanded = commanded,
                selectedMatches = music.playingPackage() == budget.pkg,
            )
        ) {
            armTrackObservation(budget.pkg)
        } else {
            clearAttemptTrack()
        }
        // Feedback di successo (Piano N° 67): lo dà AttemptNotice.onSuccess qui sopra;
        // la vecchia sequenza nelle preferenze non esiste più (chiave success_seq ignorata).
    }

    /**
     * Auto-apprendimento «apri prima l'app» (Piano N° 24, [CallLikeLearnPolicy]), prima lettura
     * a musica partita: se è un candidato, programma la seconda lettura dopo
     * [CallLikeLearnPolicy.CONFIRM_DELAY_MS] con [LEARN_TOKEN].
     */
    private fun scheduleOpenFirstLearning(app: MusicApp) {
        handler.removeCallbacksAndMessages(LEARN_TOKEN)
        val key = activeKey ?: return
        val pkg = budget.pkg
        // Anche con «apri prima l'app» già scelto: il volume chiamata (N° 53) vale comunque.
        if (!CallLikeLearnPolicy.voiceVolumeCandidate(
                music.isCallLikeAudio(), music.isInCall(), SystemClock.elapsedRealtime(), callEndedAt,
            )
        ) return
        val attemptSeqAtSchedule = attemptSeq.toLong()
        val statusSeqAtSchedule = statusSeq
        val percent = attemptVolume
        HandlerCompat.postDelayed(
            handler, { confirmOpenFirstLearning(app, key, pkg, attemptSeqAtSchedule, statusSeqAtSchedule, percent) },
            LEARN_TOKEN, CallLikeLearnPolicy.CONFIRM_DELAY_MS,
        )
    }

    /**
     * Seconda lettura (Piano N° 24): stesso dispositivo attivo, musica ancora in riproduzione e
     * audio ancora come una chiamata. Scrive openAppFirst = true nel profilo (creato se manca),
     * riga LRN col pacchetto del tentativo (nessuna riga se vuoto), stato e avviso una volta.
     */
    private fun confirmOpenFirstLearning(
        app: MusicApp, key: DeviceKey, pkg: String, attemptSeqThen: Long, statusSeqThen: Long, percent: Int,
    ) {
        if (destroyed || !prefs.enabled) return
        val fresh = music.activeOutputKey(music.currentOutputKind(), lastConnectedKey)
        val book = DeviceProfileCodec.parse(prefs.deviceProfilesRaw)
        val existing = DeviceProfiles.find(book, key)
        val callLike = music.isCallLikeAudio()
        val inCall = music.isInCall()
        val sameKey = fresh == key || matchesKey(fresh, key)
        val playing = music.isAnyMusicPlaying()
        val now = SystemClock.elapsedRealtime()
        // Volume chiamata (N° 53): stessa percentuale sul flusso della chiamata, scritta nel registro.
        if (CallLikeLearnPolicy.confirmVoiceVolume(callLike, inCall, sameKey, playing, now, callEndedAt)) {
            val ok = music.applyVoiceCallVolume(percent)
            log(LogType.VOLUME, pkg, if (ok) "CALL_STREAM" else "CALL_STREAM_FAILED", percent.toLong())
            flushLog()
        }
        if (!CallLikeLearnPolicy.confirm(
                callLike, inCall, sameKey, playing, existing?.openAppFirst, nowMs = now, callEndedAtMs = callEndedAt,
            )
        ) return
        prefs.deviceProfilesRaw = DeviceProfileCodec.write(
            DeviceProfiles.put(book, (existing ?: DeviceProfile(key)).copy(openAppFirst = true)),
        )
        if (pkg.isNotEmpty()) {
            log(LogType.LEARN, pkg, "OPEN_FIRST", key.kind.code.code.toLong(), name = key.name)
            flushLog()
        }
        if (CallLikeLearnPolicy.showsLearnedStatus(attemptSeqThen, attemptSeq.toLong(), statusSeqThen, statusSeq)) {
            // Nome solo nello stato live in memoria; nel salvato e nella notifica fissa il tipo.
            val (named, kind) = learnedLabels(key)
            setStatus(
                StatusText(
                    live = getString(R.string.status_started_learned, app.label, named),
                    persisted = getString(R.string.status_started_learned, app.label, kind),
                ),
            )
        }
        notifyOpenFirstLearned(key)
    }

    /**
     * «X» di «Per le cuffie X» (Piano N° 24, [CallLikeLearnPolicy.learnedLabels]): col nome del
     * profilo (o il tipo se manca) e col solo tipo d'uscita.
     */
    private fun learnedLabels(key: DeviceKey): Pair<String, String> =
        CallLikeLearnPolicy.learnedLabels(key.name, outputKindLabel(key.kind))

    private fun outputKindLabel(kind: DeviceKind): String = getString(
        when (kind) {
            DeviceKind.BLUETOOTH -> R.string.output_kind_bluetooth
            DeviceKind.WIRED -> R.string.output_kind_wired
            DeviceKind.CAR -> R.string.output_kind_car
            DeviceKind.SPEAKER -> R.string.output_generic
        }
    )

    /**
     * Avviso «Apro prima l'app» (Piano N° 24), una volta: col nome del dispositivo, ma
     * VISIBILITY_PRIVATE; sulla schermata di blocco la versione pubblica col solo tipo d'uscita.
     */
    private fun notifyOpenFirstLearned(key: DeviceKey) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = manager.getNotificationChannel(RETRY_FAILURE_CHANNEL_ID) ?: return
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled() ||
            channel.importance == NotificationManager.IMPORTANCE_NONE
        ) return
        val open = PendingIntent.getActivity(
            this, REQ_OPEN_FIRST_LEARNED, Intent(this, DevicesActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val (named, kind) = learnedLabels(key)
        val text = getString(R.string.notif_open_first_text, named)
        val publicText = getString(R.string.notif_open_first_text, kind)
        val publicVersion = NotificationCompat.Builder(this, RETRY_FAILURE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_open_first_title))
            .setContentText(publicText)
            .build()
        val notification = NotificationCompat.Builder(this, RETRY_FAILURE_CHANNEL_ID)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_open_first_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        manager.notify(OPEN_FIRST_NOTIFICATION_ID, notification)
    }

    /** Scarta il brano di confronto del tentativo senza osservazione (N° 22). */
    private fun clearAttemptTrack() = trackRef.clear()

    /**
     * Annulla l'osservazione del brano senza riga (Piano N° 22): nuovo
     * tentativo, «Ferma», distruzione, chiamata, inizio ore di silenzio,
     * perdita dell'uscita, cambio app, revoca dell'accesso.
     */
    private fun clearTrackObservation() {
        trackObservation = null
        handler.removeCallbacksAndMessages(TRACK_TOKEN)
    }

    /**
     * Arma l'osservazione del brano (N° 22) dopo un tentativo riuscito o una ripresa da sola: token
     * dedicato, stadio 1 a +5 s, senza wake lock (se il telefono dorme lo stadio slitta). Consuma il riferimento.
     */
    private fun armTrackObservation(pkg: String) {
        clearTrackObservation()
        val baseline = trackRef.baseline
        val startedAtMs = trackRef.startedAtMs
        val gen = trackRef.generation
        clearAttemptTrack()
        if (!BuildConfig.HAS_MEDIA_LISTENER || !music.hasNotificationAccess()) return
        val observation = TrackObservation(
            attemptSeq, pkg, baseline, startedAtMs, gen, SystemClock.elapsedRealtime(),
        )
        trackObservation = observation
        HandlerCompat.postDelayed(
            handler, { checkTrackObservation(observation, finalStage = false) },
            TRACK_TOKEN, TrackCheck.STAGE1_MS,
        )
    }

    /**
     * Stadio dell'osservazione del brano (Piano N° 22): a +5 s conclusivo solo SAME (o nessun
     * confronto); il resto aspetta lo stadio finale a +15 s. La posizione osservata si confronta
     * con quella attesa (pausa più riproduzione). Solo l'esito finale scrive una riga TRK (pacchetto,
     * codice, posizione di ripresa; mai titolo/artista/mediaId/hash); un azzeramento della
     * diagnostica nel frattempo annulla senza riga. Annullamenti senza riga come per lo stadio 1:
     * chiamata, silenzio, perdita dell'uscita, cambio app, revoca dell'accesso, nuovo tentativo.
     */
    private fun checkTrackObservation(observation: TrackObservation, finalStage: Boolean) {
        if (trackObservation !== observation || destroyed || !prefs.enabled) return
        val now = SystemClock.elapsedRealtime()
        if (observation.seq != attemptSeq || music.isInCall() || isQuietNow() ||
            !BuildConfig.HAS_MEDIA_LISTENER || !music.hasNotificationAccess() ||
            prefs.diagGeneration != observation.diagGen ||
            effectivePackage() != observation.pkg ||
            startDecision(now) != OutputDecision.ALLOW
        ) {
            clearTrackObservation()
            return
        }
        val after = music.trackSnapshot(observation.pkg)
        val playingPkg = music.playingPackage()
        val verdict = TrackCheck.evaluate(
            baseline = observation.baseline,
            after = after,
            otherAppPlaying = playingPkg != null && playingPkg != observation.pkg,
            finalStage = finalStage,
            playedMinMs = now - observation.armedAtMs,
            playedMaxMs = now - observation.attemptStartedAtMs,
        )
        if (!verdict.conclusive && !finalStage) {
            HandlerCompat.postDelayed(
                handler, { checkTrackObservation(observation, finalStage = true) },
                TRACK_TOKEN, TrackCheck.STAGE2_MS - TrackCheck.STAGE1_MS,
            )
            return
        }
        trackObservation = null
        handler.removeCallbacksAndMessages(TRACK_TOKEN)
        log(LogType.TRACK, observation.pkg, verdict.detail, verdict.resumeAtMs)
        flushLog()
        if (verdict.warning) TrackWarningsStore.increment(this, observation.pkg)
    }

    /**
     * [appLabel]: nome dell'app risolta del tentativo (per la predefinita quello dell'app
     * predefinita, vedi startPlayback), per «%1$s non risponde» (Piano N° 60); mai un dispositivo.
     */
    private fun finishAttempt(status: String, result: AttemptResult, appLabel: String = "") {
        attemptInProgress = false
        attemptEndedAtMs = SystemClock.elapsedRealtime()
        // Snapshot pagina scelta azzerato a fine tentativo (Piano N° 33).
        attemptBrowserUrl = null
        // Solo il tentativo riuscito si osserva (N° 22): NO_MUSIC e
        // STILL_STARTING scartano il brano di confronto senza riga TRK.
        if (result != AttemptResult.PLAYING) clearAttemptTrack()
        // Fine tentativo senza musica (STILL_STARTING compreso): candidato e
        // pending Home azzerati senza riga (Piano N° 40). Con PLAYING il
        // candidato resta per scheduleHomeReturn in finishPlaying.
        if (result != AttemptResult.PLAYING) clearHomeReturn()
        // Ancora in caricamento dopo la ripresa: il collegamento resta aperto fino al tetto.
        val closedKept = if (BrowserResume.keepsOpenAtEnd(result, budget.steps.lastOrNull()?.cmd)) false else closeBrowser()
        // Fine tentativo: un'apertura U conta come L nel backoff (Piano N° 33).
        // Senza Internet (N° 26): attesa lunga subito, senza notifica dei fallimenti; stato «Nessuna rete».
        val offlineFailure = NetworkPolicy.isOfflineFailure(
            noMusic = NetworkPolicy.endsWithoutMusic(result),
            waitsForNetwork = attemptAppKey.isNotEmpty() &&
                NetworkPolicy.waitsForNetwork(prefs.hasOfflineContent(attemptAppKey)),
            state = if (NetworkPolicy.endsWithoutMusic(result)) music.networkState() else null,
        )
        val retry = if (offlineFailure) {
            RelaunchBackoff.Update(RelaunchBackoff.onOfflineFailure(relaunchBackoffState(), System.currentTimeMillis()))
        } else {
            RelaunchBackoff.onAttemptFinished(relaunchBackoffState(), result, budget.launches + budget.urls)
        }
        saveRelaunchBackoff(retry.state)
        val finalStatus = if (offlineFailure) {
            getString(R.string.status_no_network)
        } else if (result == AttemptResult.NO_MUSIC &&
            retry.state.consecutiveFailures >= RelaunchBackoff.MAX_FAILURES
        ) {
            getString(R.string.status_relaunch_failures, RelaunchBackoff.MAX_FAILURES)
        } else status
        setStatus((if (result == AttemptResult.NO_MUSIC) sessionErrorStatusText(appLabel) else null) ?: StatusText(finalStatus))
        // «%1$s non risponde · Riprova» nell'interfaccia (Piano N° 60): solo dopo almeno un
        // comando, mai dopo un fallimento senza rete (lo stato dice già che si riprende quando
        // torna, N° 26) e col nome dell'app risolta (startPlayback risolve la predefinita: mai il
        // segnaposto @default_music_app, filtrato anche da failureLabel).
        val failedLabel = AttemptNotice.failureLabel(appLabel)
        if (failedLabel != null &&
            AttemptNotice.reportsFailure(result, budget.steps.isNotEmpty(), offline = offlineFailure)
        ) AttemptNotice.onFailure(failedLabel)
        if (retry.shouldNotify) notifyRelaunchFailures()
        onAttemptFinished(budget.outcome(result, SystemClock.elapsedRealtime()), closedKept)
        // Avviso di ripartenza (Piano N° 39): solo qui, a fine tentativo,
        // candidato di questo tentativo e guardie fresche.
        maybePresentLaunchFallback(result)
    }

    /** Riepilogo del tentativo: log, registro «Ultimi comandi» e metodo ricordato, scritti una volta. */
    private fun onAttemptFinished(o: AttemptOutcome, closedKept: Boolean = false) {
        playPauseLock.onAttemptFinished(o)
        Log.i(
            TAG,
            "Tentativo ${o.result}: play=${o.plays} notifiche=${o.notificationPlays} play_pause=${o.playPauses} aperture=${o.launches} pagine=${o.urls} riprese=${o.resumes} ricerche=${o.searches} " +
                "metodi=${o.methods} durata=${o.endedAtMs - o.startedAtMs} ms " +
                "aperture dalla connessione=$launchesSinceConnect"
        )
        log(LogType.RESULT, o.pkg, o.result.name, o.endedAtMs - o.startedAtMs)
        val matches = appMatches(o)
        val learned = learnMethod(o, matches)
        // Due «ancora in caricamento» di fila dopo la ripresa: R ko.
        if (stillStartingStreak.onAttemptFinished(o)) learnResumeKo(o.pkg)
        // Musica partita con la ripresa e collegamento appena chiuso: si controlla che non si fermi.
        if (closedKept && o.result == AttemptResult.PLAYING && MethodRanker.rewardsResume(o, matches)) {
            val kind = keptKind
            if (kind != null) {
                cancelDropCheck()
                dropWatch = DropWatch(o.pkg, kind, attemptSeq, attemptGen, learned, SystemClock.elapsedRealtime())
                handler.postDelayed(dropCheckRunnable, BrowserResume.DROP_CHECK_MS)
            }
        }
        flushLog()
    }

    /** Nella completa un successo conta solo se suona proprio l'app scelta; nella standard non si sa (null). */
    private fun appMatches(o: AttemptOutcome): Boolean? =
        if (o.result == AttemptResult.PLAYING && music.hasNotificationAccess()) {
            music.playingPackage()?.let { it == o.pkg }
        } else null

    /** Fallimento di R senza un tentativo giudicato (due caricamenti di fila dopo la ripresa). */
    private fun learnResumeKo(pkg: String) {
        if (!prefs.methodMemory || pkg.isEmpty()) return
        if (!DiagGeneration.mayLearn(attemptGen, prefs.diagGeneration)) return
        val book = MethodStatsCodec.parse(prefs.methodStatsRaw)
        prefs.methodStatsRaw = MethodStatsCodec.write(
            MethodStatsCodec.put(book, pkg, MethodRanker.update(book[pkg], listOf(StartMethod.BROWSER to false)))
        )
    }

    /**
     * Piano N° 9: verdetti del tentativo nelle statistiche dell'app (una scrittura). Nella versione
     * completa un successo conta solo se suona proprio l'app scelta ([matches]); nella standard non si
     * può sapere. Restituisce se le statistiche sono state aggiornate, con il contatore di R e il
     * preferito di prima del tentativo (per un eventuale verdetto a posteriori, [MethodRanker.afterDrop]).
     */
    private fun learnMethod(o: AttemptOutcome, matches: Boolean?): Learned {
        val none = Learned(false)
        if (!prefs.methodMemory || o.pkg.isEmpty()) return none
        // Azzerato dall'app durante il tentativo: questo tentativo non insegna nulla.
        if (!DiagGeneration.mayLearn(attemptGen, prefs.diagGeneration)) return none
        if (o.result != AttemptResult.PLAYING && o.result != AttemptResult.NO_MUSIC) return none
        val verdicts = MethodRanker.judge(o, matches)
        if (verdicts.isEmpty()) return none
        val book = MethodStatsCodec.parse(prefs.methodStatsRaw)
        val before = book[o.pkg]
        prefs.methodStatsRaw = MethodStatsCodec.write(MethodStatsCodec.put(book, o.pkg, MethodRanker.update(before, verdicts)))
        return Learned(true, before?.counts?.get(StartMethod.BROWSER), before?.preferred)
    }

    // ---------- Registro «Ultimi comandi» (Piano N° 7) ----------

    /** Solo in memoria, mai sul disco (anche dalla verifica a passi); [name] solo per OUT+, OUT- e LRN (Piano N° 7). */
    private fun log(type: LogType, pkg: String = "", detail: String = "", value: Long = 0L, name: String = "") {
        eventLog.add(LogEvent(System.currentTimeMillis(), type, pkg, detail, value, name), prefs.diagGeneration)
    }

    /** Eventi nuovi sul disco (una scrittura), fusi con quelli salvati; quelli di prima di un azzeramento no. */
    private fun flushLog() {
        if (!eventLog.dirty) return
        val pending = eventLog.drain(prefs.diagGeneration)
        if (pending.isEmpty()) return
        prefs.eventLogRaw = EventLog.write(EventLog.merge(EventLog.parse(prefs.eventLogRaw), pending))
    }

    /** Prima nota dopo la connessione ([who] CMD o SELF), una volta per connessione. */
    private fun noteFirstMusic(who: String, flush: Boolean = true) {
        val now = SystemClock.elapsedRealtime()
        val elapsed = FirstNote.elapsedIfDue(connectedAt, now, awaitingFirstNote)
        awaitingFirstNote = false
        if (elapsed == null) {
            connectedAppKey = ""
            connectedProfileKey = null
            connectedAppPackages = emptyList()
            return
        }
        // Ripartita da sola subito dopo la connessione (es. Spotify alle cuffie; non un vocale aperto
        // dopo): il flusso può segnalare la pausa dell'utente, senza la regola rapida dei 15 s.
        val timelySelfResume = who == "SELF" &&
            pauseArming.onSelfResumeAfterConnect(connectedAt, now, pauseArmingGraceMs)
        if (timelySelfResume) showPlayingToDetector(now)
        val selectedPackageMatches = music.playingPackage()?.let { it in connectedAppPackages }
        // Ripresa da sola (N° 22): app scelta ferma alla connessione, ripresa tempestiva, suona l'app scelta.
        val trackPkg = effectivePackage().orEmpty()
        if (TrackCheck.observes(
                trackRef.eligible, trackPkg, fromAttempt = false, selfAfterConnect = who == "SELF",
                alreadyObserved = trackObservation != null, pausedAtConnect = trackRef.pausedAtCapture,
                selectedMatches = selectedPackageMatches == true, timely = timelySelfResume,
                samePackage = trackRef.pkg == trackPkg,
            )
        ) {
            armTrackObservation(trackPkg)
        }
        val detail = ConnectionTimingPolicy.noteDetail(who == "CMD", timelySelfResume, selectedPackageMatches)
        log(LogType.FIRST_NOTE, pkg = connectedAppKey, detail = detail, value = elapsed)
        DeviceTimings.record(prefs.deviceTimingsRaw, connectedProfileKey, detail, elapsed)?.let { prefs.deviceTimingsRaw = it }
        connectedAppKey = ""
        connectedProfileKey = null
        connectedAppPackages = emptyList()
        if (flush) flushLog()
    }

    /** Appena armato con la musica che suona: il rilevatore la vede suonare da adesso. */
    private fun showPlayingToDetector(now: Long) {
        pauseDetector.onPoll(true, pauseOutputAllowed(), music.isInCall(), now)
    }

    /** Passo di un tentativo di avvio: annullabile tutto insieme con [cancelAttempt]. */
    private fun postAttempt(delayMs: Long, block: () -> Unit) {
        HandlerCompat.postDelayed(handler, {
            if (!destroyed && prefs.enabled) {
                if (music.isInCall()) {
                    // Una chiamata arrivata durante il tentativo lo ferma: mai musica in chiamata.
                    onCallSeen()
                } else if (isQuietNow()) {
                    // Fascia iniziata durante il tentativo (Piano N° 16): annullato al primo
                    // passo, prima di qualunque altro comando. Avviso di ripartenza
                    // cancellato all'ingresso nella fascia (Piano N° 39).
                    clearLaunchFallback()
                    cancelAttempt(quietStatus())
                    updateWakeLock()
                } else {
                    // Annulla il tentativo se nel frattempo l'uscita non è più ammessa.
                    refreshOutput()
                    if (attemptInProgress) block()
                }
            }
        }, ATTEMPT_TOKEN, delayMs)
    }

    /** Annulla il tentativo di avvio in corso (es. cuffie o auto scollegate). */
    private fun cancelAttempt(status: String? = null) {
        // Snapshot pagina scelta azzerato ad annullamento e distruzione (Piano N° 33).
        attemptBrowserUrl = null
        // Tentativo annullato: nessun avviso di ripartenza da questo tentativo.
        launchFallbackCandidate = null
        // Tentativo annullato: candidato e pending Home azzerati (Piano N° 40).
        clearHomeReturn()
        // Osservazione del brano annullata senza riga e confronto scartato (N° 22):
        // copre chiamata, ore di silenzio, perdita dell'uscita, pausa, «Ferma».
        clearTrackObservation()
        clearAttemptTrack()
        handler.removeCallbacksAndMessages(ATTEMPT_TOKEN)
        // La salita graduale si sospende (Piano N° 28): riprende a musica che suona.
        volumeRamp?.let { suspendVolumeRamp(it) }
        // Sempre, anche senza tentativo: nessun collegamento della ripresa resta aperto e nessun
        // controllo della fermata alla chiusura dopo una chiamata, uno scollegamento, una pausa o «Ferma».
        closeBrowser()
        cancelDropCheck()
        if (attemptInProgress) {
            attemptInProgress = false
            status?.let(::setStatus)
            onAttemptFinished(budget.outcome(AttemptResult.CANCELLED, SystemClock.elapsedRealtime()))
        }
    }

    // ------------------------------------------------------------------
    // Wakelock
    // ------------------------------------------------------------------

    /**
     * Wake lock parziale solo quando serve ([WakePolicy]): rilasciato in attesa di cuffie o auto e
     * con la pausa «fino alla connessione» (le risveglia l'evento di sistema del collegamento),
     * e con la pausa a tempo il cui allarme di fine pausa è armato (Piano N° 18: risveglia
     * l'allarme alla scadenza), salvo tetto al volume attivo sul dispositivo (Piano N° 29),
     * i cui controlli periodici in pausa devono scattare a schermo spento come prima.
     */
    private fun updateWakeLock() {
        val now = SystemClock.elapsedRealtime()
        val decision = startDecision(now)
        val snoozeAlarmArmed = SnoozePolicy.isAlarmArmed(
            snoozeAlarmAtMs, prefs.snoozeUntil, prefs.snoozeUntilReconnect, now,
        )
        val hold = WakePolicy.shouldHold(
            keepAwake = prefs.keepAwake && prefs.enabled,
            // Sorveglianza dopo una perdita solo nei suoi 20 s (lossAt resta salvato anche dopo).
            busy = attemptInProgress || OutputPolicy.lossPauseDue(lossAt, now, lossPaused) ||
                pauseConfirmPending || lastSeenInCall ||
                // Attesa di stabilizzazione e finestra di sorveglianza del
                // volume (Piano N° 11): pochi secondi, devono scattare puntuali.
                pendingVolumeApply != null || volumeGuard != null ||
                // Ri-sincronizzazione del volume (Piano N° 43): CPU sveglia
                // solo finché il pending è vivo, ripristino a +500 ms.
                pendingVolumeNudge != null ||
                // Pending del volume alla disconnessione (Piano N° 30):
                // CPU sveglia solo finché è vivo, fuoco a +3 s.
                pendingVolumeDisconnect != null ||
                // Passi della salita graduale (Piano N° 28), uno ogni 500 ms.
                volumeRamp != null,
            reconnectSnooze = prefs.snoozeUntilReconnect,
            decision = decision,
            // In attesa di risposta o dopo un «Non ora» il telefono può dormire (Piano N° 25):
            // risvegliano la risposta o lo scollegamento. Durante un
            // lampo no: la finestra è breve e la sua scadenza deve scattare puntuale.
            askHold = AskOnConnectPolicy.askHold(askEpisode) && !askBlipPending(),
            // Nella fascia il telefono dorme salvo lavoro in corso (Piano N° 16):
            // risveglia l'allarme di fine fascia.
            quietHold = isQuietNow(),
            // Pausa a tempo con allarme armato: il telefono dorme fino alla scadenza
            // (Piano N° 18), salvo lavoro in corso (busy, chiamata compresa) e salvo
            // tetto al volume attivo sul dispositivo, che resta periodico.
            timedSnoozeHold = snoozeAlarmArmed &&
                !DeviceProfiles.capsVolume(decision, effective(), music.isInCall()),
        )
        if (!hold) {
            releaseWakeLock()
            return
        }
        val wl = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AlwaysMu:watchdog")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        // Rinnovato ad ogni controllo: se il servizio muore si rilascia da solo.
        wl.acquire(prefs.intervalSeconds * 2000L + 60_000L)
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    // ------------------------------------------------------------------
    // Notifica / stato
    // ------------------------------------------------------------------

    /** Stato dell'errore della sessione scelta (Piano N° 41): live col messaggio, persistito generico; null senza errore. */
    private fun sessionErrorStatusText(label: String): StatusText? {
        if (sessionErrorSince == null) return null
        val generic = getString(R.string.status_session_error, label)
        val message = sessionErrorMessage ?: return StatusText(generic)
        return StatusText(live = getString(R.string.status_session_error_message, label, message), persisted = generic)
    }

    /** Stato senza testo libero: live, persistito e notifica coincidono. */
    private fun setStatus(text: String) = setStatus(StatusText(text))

    /**
     * Unico punto che scrive lo stato, separando le due versioni ([StatusText], fix QA
     * Piano N° 41 e N° 27): il live col testo libero sanificato va solo in memoria
     * ([LiveStatus], mostrato nell'app a controllo attivo), mentre in `prefs.lastStatus`
     * e nella notifica va solo il generico senza testo libero. Il live si pubblica prima
     * della scrittura in preferenze, così il listener di `KEY_STATUS` in MainActivity lo
     * trova già e annuncia quello; uno stato generico azzera il live precedente.
     */
    private fun setStatus(status: StatusText) {
        // Ogni scrittura dello stato si conta (Piano N° 24: lo stato imparato non copre uno più recente).
        statusSeq++
        // Volume fisso (Piano N° 11): mostrato nello stato, una volta sola, in entrambe.
        val fixedNote = if (::music.isInitialized && music.isVolumeFixed()) {
            getString(R.string.status_volume_fixed)
        } else {
            null
        }
        fun withFixedNote(text: String): String =
            if (fixedNote != null && !text.contains(fixedNote)) "$text · $fixedNote" else text
        val time = SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(Date())
        val persistedLine = "[$time] ${withFixedNote(status.persisted)}"
        val liveLine = if (status.live == status.persisted) {
            null
        } else {
            "[$time] ${withFixedNote(status.live)}"
        }
        LiveStatus.publish(liveLine.takeIf { prefs.enabled })
        prefs.lastStatus = persistedLine
        if (prefs.enabled) {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIF_ID, buildNotification(persistedLine))
        }
    }

    private fun relaunchBackoffState() = RelaunchBackoff.State(
        consecutiveFailures = prefs.relaunchFailureCount,
        lastAttemptAtMs = prefs.lastRelaunchAttemptAtMs,
        noticeSent = prefs.relaunchFailureNoticeSent,
        offlineUntilMs = prefs.relaunchOfflineUntilMs,
    )

    private fun saveRelaunchBackoff(state: RelaunchBackoff.State) {
        prefs.setRelaunchBackoff(state.consecutiveFailures, state.lastAttemptAtMs, state.noticeSent, state.offlineUntilMs)
    }

    /** Azzera il backoff se suona l'app scelta; con musica locale senza app nota toglie solo l'attesa per la rete. */
    private fun clearRelaunchBackoffIfSelectedPlays(selectedPackage: String? = effectivePackage()) {
        if (RelaunchBackoff.resetsOnMusicSeen(music.playingPackage(), selectedPackage)) clearRelaunchBackoff()
        else if (NetworkPolicy.musicClearsOfflineWait(RelaunchBackoff.offlineWaitSet(relaunchBackoffState()),
                music.isLocalMusicActive(), music.isInCall(), music.playingPackage(), selectedPackage, attemptEndedAtMs.takeIf { it > 0L }?.let { SystemClock.elapsedRealtime() - it }))
            saveRelaunchBackoff(RelaunchBackoff.onNetworkOnline(relaunchBackoffState()))
    }

    /** Azzera tutto il backoff, compresa l'attesa per la rete (Piano N° 26). */
    private fun clearRelaunchBackoff() {
        if (relaunchBackoffState() == RelaunchBackoff.State()) return
        saveRelaunchBackoff(RelaunchBackoff.onConnection())
        getSystemService(NotificationManager::class.java).cancel(RETRY_FAILURE_NOTIFICATION_ID)
    }

    /** true se la notifica dei fallimenti ripetuti è stata mostrata ora. */
    private fun notifyRelaunchFailures(): Boolean {
        val state = relaunchBackoffState()
        if (state.consecutiveFailures < RelaunchBackoff.MAX_FAILURES || state.noticeSent) return false
        val manager = getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(RETRY_FAILURE_CHANNEL_ID) ?: return false
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled() ||
            channel.importance == NotificationManager.IMPORTANCE_NONE
        ) return false
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, RETRY_FAILURE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_relaunch_title))
            .setContentText(getString(R.string.notif_relaunch_text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        manager.notify(RETRY_FAILURE_NOTIFICATION_ID, notification)
        saveRelaunchBackoff(RelaunchBackoff.onNoticeSent(state))
        return true
    }

    private fun startInForeground(text: String) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else 0
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(text), type)
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // App e volume del dispositivo attivo (Piano N° 10); mai il suo nome.
        val eff = effective()
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(
                R.string.notif_title, appFor(eff.appKey).label, eff.volumePercent,
                Prefs.formatInterval(prefs.intervalSeconds)
            ))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        // Al massimo 3 azioni: senza pausa le tre pause, in pausa «Riprendi» e «Ferma». In
        // attesa di risposta o dopo un «Non ora» (Piano N° 25) come in pausa: «Riprendi»
        // chiude l'episodio e avvia, «Ferma» ferma tutto.
        val snoozed = SnoozePolicy.isActive(prefs.snoozeUntil, prefs.snoozeUntilReconnect, SystemClock.elapsedRealtime())
        if (snoozed || AskOnConnectPolicy.askHold(askEpisode, askBlipPending())) {
            builder.addAction(0, getString(R.string.resume), serviceAction(ACTION_RESUME, REQ_RESUME))
            builder.addAction(0, getString(R.string.stop), serviceAction(ACTION_STOP, REQ_STOP))
        } else {
            builder.addAction(0, getString(R.string.snooze_15), serviceAction(ACTION_SNOOZE_15, REQ_SNOOZE_15))
            builder.addAction(0, getString(R.string.snooze_60), serviceAction(ACTION_SNOOZE_60, REQ_SNOOZE_60))
            builder.addAction(
                0, getString(R.string.snooze_reconnect), serviceAction(ACTION_SNOOZE_RECONNECT, REQ_SNOOZE_RECONNECT)
            )
        }
        return builder.build()
    }

    /** Azione della notifica verso il servizio (request code distinto per ogni azione). */
    private fun serviceAction(action: String, requestCode: Int): PendingIntent = PendingIntent.getService(
        this, requestCode, Intent(this, MusicWatchdogService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW
        )
        val retryChannel = NotificationChannel(
            RETRY_FAILURE_CHANNEL_ID, getString(R.string.channel_relaunch_name), NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.channel_relaunch_description)
        }
        val askChannel = NotificationChannel(
            ASK_CHANNEL_ID, getString(R.string.channel_ask_name), NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = getString(R.string.channel_ask_description)
        }
        val launchFallbackChannel = NotificationChannel(
            LaunchFallbackPolicy.CHANNEL_ID, getString(R.string.channel_launch_fallback_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = getString(R.string.channel_launch_fallback_description)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel(LaunchFallbackPolicy.LEGACY_CHANNEL_ID)
        manager.createNotificationChannels(
            listOf(channel, retryChannel, askChannel, launchFallbackChannel),
        )
    }

    companion object {
        private const val CHANNEL_ID = "watchdog"
        private const val NOTIF_ID = 1
        private const val RETRY_FAILURE_CHANNEL_ID = "relaunch_failures"
        private const val RETRY_FAILURE_NOTIFICATION_ID = 2
        /** Canale della domanda (Piano N° 25): lo legge anche la schermata «Dispositivi» per l'avviso. */
        const val ASK_CHANNEL_ID = "ask_on_connect"
        private const val ASK_NOTIFICATION_ID = 3
        private const val LAUNCH_FALLBACK_NOTIFICATION_ID = 4
        /** Avviso «Apro prima l'app» imparato (Piano N° 24), canale [RETRY_FAILURE_CHANNEL_ID]. */
        private const val OPEN_FIRST_NOTIFICATION_ID = 5
        /** Richiesta del PendingIntent dell'avviso «Apro prima l'app» (Piano N° 24). */
        private const val REQ_OPEN_FIRST_LEARNED = 13
        /** Richiesta del PendingIntent «Apri app» della domanda (Piano N° 25). */
        private const val REQ_ASK_OPEN = 14
        /** Seconda lettura dell'auto-apprendimento «apri prima l'app» (Piano N° 24). */
        private val LEARN_TOKEN = Any()
        /** Ricontrollo breve mentre la musica sta partendo da sola e la domanda aspetta (DEFER). */
        private const val ASK_DEFER_MS = 2_000L
        /** Margine dopo la finestra di tolleranza perché l'instradamento torni sul dispositivo del lampo. */
        private const val ASK_BLIP_ROUTING_MS = 1_000L
        private const val LAUNCH_DELAY_MS = 6_000L
        private const val VERIFY_DELAY_MS = 4_000L
        private const val TAG = "AlwaysMu"
        /** Segna i passi dei tentativi di avvio, per annullarli insieme. */
        private val ATTEMPT_TOKEN = Any()
        /** Segna i controlli dopo la perdita di cuffie o auto. */
        private val LOSS_TOKEN = Any()
        /** Segna il secondo controllo dell'uscita dopo una rimozione. */
        private val ROUTING_TOKEN = Any()
        /** Segna i passi della salita graduale del volume (Piano N° 28). */
        private val VOLUME_RAMP_TOKEN = Any()
        /** Segna l'applicazione del volume rimandata a uscita stabilizzata (Piano N° 11). */
        private val VOLUME_SETTLE_TOKEN = Any()
        /** Segna il fuoco della decisione sul volume alla disconnessione (Piano N° 30). */
        private val VOLUME_DISCONNECT_TOKEN = Any()
        /** Segna il ripristino della ri-sincronizzazione del volume (Piano N° 43). */
        private val VOLUME_NUDGE_TOKEN = Any()
        /** Segna la scadenza dell'avviso di ripartenza (Piano N° 39). */
        private val LAUNCH_FALLBACK_TOKEN = Any()
        /** Segna il fuoco della richiesta Home (Piano N° 40). */
        private val HOME_TOKEN = Any()
        /** Segna gli stadi dell'osservazione del brano (Piano N° 22). */
        private val TRACK_TOKEN = Any()
        /** Attesa dopo l'ultimo cambio di riproduzione prima di guardare il flusso audio. */
        private const val PAUSE_PROBE_DELAY_MS = 1_000L

        /** Request code dei PendingIntent (0 = apri l'app). */
        private const val REQ_STOP = 1
        private const val REQ_SNOOZE_15 = 2
        private const val REQ_SNOOZE_60 = 3
        private const val REQ_SNOOZE_RECONNECT = 4
        private const val REQ_RESUME = 5
        private const val REQ_ASK_PLAY = 6
        private const val REQ_ASK_SKIP = 7
        private const val REQ_ASK_DELETE = 8
        private const val REQ_QUIET_TRANSITION = 9
        private const val REQ_SNOOZE_END = 10
        private const val REQ_LAUNCH_FALLBACK_TAP = 11
        private const val REQ_LAUNCH_FALLBACK_DISMISS = 12

        const val ACTION_STOP = "com.alwaysmu.app.STOP"
        const val ACTION_CHECK_NOW = "com.alwaysmu.app.CHECK_NOW"
        const val ACTION_SNOOZE_15 = "com.alwaysmu.app.SNOOZE_15"
        const val ACTION_SNOOZE_60 = "com.alwaysmu.app.SNOOZE_60"
        const val ACTION_SNOOZE_RECONNECT = "com.alwaysmu.app.SNOOZE_RECONNECT"
        const val ACTION_RESUME = "com.alwaysmu.app.RESUME"
        const val ACTION_ASK_PLAY = "com.alwaysmu.app.ASK_PLAY"
        const val ACTION_ASK_SKIP = "com.alwaysmu.app.ASK_SKIP"
        /** «Apri app» della domanda (Piano N° 25): da [AskOpenActivity], vale «Non ora». */
        const val ACTION_ASK_OPEN = "com.alwaysmu.app.ASK_OPEN"
        /** Allarme di inizio/fine ore di silenzio (Piano N° 16), motivo RESTART. */
        const val ACTION_QUIET_TRANSITION = "com.alwaysmu.app.QUIET_TRANSITION"
        /** Allarme di fine pausa a tempo (Piano N° 18), motivo RESTART: solo risveglio. */
        const val ACTION_SNOOZE_END = "com.alwaysmu.app.SNOOZE_END"
        /** Tocco sull'avviso di ripartenza (Piano N° 39), motivo RESTART. */
        const val ACTION_LAUNCH_FALLBACK_TAP = "com.alwaysmu.app.LAUNCH_FALLBACK_TAP"
        /** Chiusura dell'avviso di ripartenza (Piano N° 39), motivo RESTART. */
        const val ACTION_LAUNCH_FALLBACK_DISMISS = "com.alwaysmu.app.LAUNCH_FALLBACK_DISMISS"

        /** Motivo dell'avvio ([StartReason.code]); mancante = dall'app o dalla notifica. */
        const val EXTRA_REASON = "com.alwaysmu.app.extra.START_REASON"

        /** Id dell'episodio «chiedi alla connessione» a cui risponde un'azione della domanda. */
        const val EXTRA_ASK_EPISODE = "com.alwaysmu.app.extra.ASK_EPISODE_ID"

        /** Id dell'episodio dell'avviso di ripartenza a cui risponde tocco o chiusura. */
        const val EXTRA_LAUNCH_FALLBACK_EPISODE = "com.alwaysmu.app.extra.LAUNCH_FALLBACK_EPISODE_ID"

        fun start(context: Context, action: String? = null, reason: StartReason = StartReason.USER) {
            val intent = Intent(context, MusicWatchdogService::class.java).setAction(action)
                .putExtra(EXTRA_REASON, reason.code)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            Prefs(context).apply {
                enabled = false
                clearSnooze()
            }
            // Subito, senza aspettare onDestroy: il live col testo libero non resta a video.
            LiveStatus.clear()
            context.stopService(Intent(context, MusicWatchdogService::class.java))
        }
    }
}
