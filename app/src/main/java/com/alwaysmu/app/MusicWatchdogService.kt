package com.alwaysmu.app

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
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.os.HandlerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Servizio in primo piano: ogni 30 secondi controlla se c'è musica in riproduzione.
 * Se non c'è, avvia l'app musicale scelta, manda "play" e imposta il volume scelto.
 */
class MusicWatchdogService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: Prefs
    private lateinit var music: MusicController
    private var wakeLock: PowerManager.WakeLock? = null
    private var attemptInProgress = false
    /** Quando AlwaysMu ha aperto l'app l'ultima volta (0 = mai / musica partita). */
    private var lastLaunchAt = 0L

    private val checkRunnable = Runnable { runCheck() }

    /** Uscita audio attuale e uscite già note (per riconoscere una nuova connessione). */
    private var outputKind = OutputKind.SPEAKER
    private val knownOutputIds = mutableSetOf<Int>()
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

    /** Ultima perdita di cuffie o auto (elapsedRealtime, 0 = nessuna) e se la pausa è già stata data. */
    private var lossAt = 0L
    private var lossPaused = false
    /** Perdita vista senza un evento recente, in attesa che un evento la confermi (0 = nessuna). */
    private var unconfirmedLossAt = 0L

    /**
     * Android avvisa che l'audio sta per passare all'altoparlante (niente tentativi in corso),
     * oppure il telefono entra o esce dalla modalità auto (si ricalcola l'uscita).
     */
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (destroyed) return
            val now = SystemClock.elapsedRealtime()
            when (intent.action) {
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    lastOutputEventAt = now
                    lastNoisyAt = now
                    refreshOutput()
                    cancelAttempt(statusFor(OutputPolicy.decide(outputKind, prefs.startOutput, lastNoisyAt, now), now))
                    confirmPendingLoss(now)
                }
                UiModeManager.ACTION_EXIT_CAR_MODE -> {
                    lastOutputEventAt = now
                    val before = outputKind
                    refreshOutput()
                    // Come un'auto solo Bluetooth che si scollega: 5 minuti di attesa.
                    if (OutputPolicy.carExitHolds(before, outputKind)) lastNoisyAt = now
                    confirmPendingLoss(now)
                }
                UiModeManager.ACTION_ENTER_CAR_MODE -> refreshOutput()
            }
        }
    }

    /** Secondo controllo dell'uscita dopo una rimozione (instradamento aggiornato in ritardo). */
    private val routingRetryRunnable = Runnable {
        if (!destroyed) refreshOutput()
    }

    /** Controllo programmato dopo una perdita: al massimo una pausa per perdita. */
    private val lossCheckRunnable = Runnable {
        if (destroyed) return@Runnable
        refreshOutput()
        checkLossPause()
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        music = MusicController(this)
        createChannel()
        // Valore salvato prima di un riavvio del telefono: non vale più.
        val keepNoisy = OutputPolicy.keepsSavedNoisy(
            prefs.lastNoisyElapsed, SystemClock.elapsedRealtime(), prefs.lastNoisyBoot, bootCount()
        )
        if (!keepNoisy) prefs.lastNoisyElapsed = 0L
        // Le uscite presenti all'avvio non sono "nuove connessioni".
        knownOutputIds += music.outputDevices().map { it.id }
        outputKind = music.currentOutputKind()
        outputCallback = music.registerOutputCallback(handler, ::onOutputsAdded, ::onOutputsRemoved)
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY).apply {
            addAction(UiModeManager.ACTION_ENTER_CAR_MODE)
            addAction(UiModeManager.ACTION_EXIT_CAR_MODE)
        }
        ContextCompat.registerReceiver(this, noisyReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.enabled = false
            setStatus("Servizio fermato")
            stopSelf()
            return START_NOT_STICKY
        }

        startInForeground(getString(R.string.notif_starting))
        prefs.enabled = true

        // Avvio, riavvio (START_STICKY → intent null) o "Controlla ora": controllo subito.
        handler.removeCallbacks(checkRunnable)
        handler.post(checkRunnable)
        return START_STICKY
    }

    override fun onDestroy() {
        destroyed = true
        outputCallback?.let { music.unregisterOutputCallback(it) }
        outputCallback = null
        try {
            unregisterReceiver(noisyReceiver)
        } catch (_: IllegalArgumentException) {
        }
        handler.removeCallbacksAndMessages(null)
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
        refreshOutput()
        if (fresh.isNotEmpty()) onOutputConnected(fresh.first())
    }

    private fun onOutputsRemoved(removed: List<OutputDevice>) {
        if (destroyed) return
        val now = SystemClock.elapsedRealtime()
        lastOutputEventAt = now
        knownOutputIds -= removed.map { it.id }.toSet()
        val before = outputKind
        refreshOutput()
        confirmPendingLoss(now)
        if (OutputPolicy.needsRoutingRetry(removed, before, outputKind, Build.VERSION.SDK_INT)) {
            handler.removeCallbacksAndMessages(ROUTING_TOKEN)
            HandlerCompat.postDelayed(handler, routingRetryRunnable, ROUTING_TOKEN, ROUTING_RETRY_MS)
        }
    }

    private fun refreshOutput() {
        val before = outputKind
        outputKind = music.currentOutputKind()
        val now = SystemClock.elapsedRealtime()
        if (OutputPolicy.clearsNoisyHold(before, outputKind)) lastNoisyAt = 0L
        val decision = OutputPolicy.decide(outputKind, prefs.startOutput, lastNoisyAt, now)
        if (attemptInProgress && decision != OutputDecision.ALLOW) {
            cancelAttempt(statusFor(decision, now))
        }
        if (OutputPolicy.isAllowedOutput(outputKind, prefs.startOutput)) {
            resetLossWatch()
            unconfirmedLossAt = 0L
        } else if (OutputPolicy.lostAllowedOutput(before, outputKind, prefs.startOutput)) {
            // Solo perdite dovute a un evento reale: non chi sposta di proposito l'audio sull'altoparlante.
            // Senza evento recente la perdita resta in sospeso finché un evento non la conferma.
            if (OutputPolicy.lossFromEvent(lastOutputEventAt, now)) startLossWatch(now, now)
            else unconfirmedLossAt = now
        }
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
        music.pausePlayback(prefs.selectedApp.installedPackage(packageManager))
        setStatus(getString(R.string.status_paused_on_loss))
        return true
    }

    /** Numero di boot del telefono (-1 se non disponibile). */
    private fun bootCount(): Int = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)

    /** Testo di stato per una decisione che non permette di avviare la musica. */
    private fun statusFor(decision: OutputDecision, now: Long): String? = when (decision) {
        OutputDecision.ALLOW -> null
        OutputDecision.WAIT_FOR_OUTPUT -> getString(R.string.status_wait_output)
        OutputDecision.HOLD_AFTER_NOISY -> {
            val leftS = ((OutputPolicy.holdRemainingMs(lastNoisyAt, now) + 999) / 1000).toInt()
            getString(R.string.status_hold_after_noisy, Prefs.formatInterval(leftS))
        }
    }

    /** Cuffie o auto appena collegate: l'attesa dopo lo scollegamento non serve più. */
    @Suppress("UNUSED_PARAMETER")
    private fun onOutputConnected(device: OutputDevice) {
        lastNoisyAt = 0L
    }

    // ------------------------------------------------------------------
    // Ciclo di controllo
    // ------------------------------------------------------------------

    private fun scheduleNext() {
        handler.removeCallbacks(checkRunnable)
        handler.postDelayed(checkRunnable, prefs.intervalSeconds * 1000L)
    }

    private fun runCheck() {
        updateWakeLock()
        scheduleNext()
        if (attemptInProgress) return
        refreshOutput()

        if (prefs.enforceVolume) music.applyVolume(prefs.volumePercent)

        when {
            music.isInCall() -> setStatus(getString(R.string.status_in_call))
            music.isAnyMusicPlaying() -> {
                if (checkLossPause()) return
                val who = music.playingPackage()?.let { MusicApp.labelFor(it) ?: it }
                setStatus(if (who != null) "Musica in riproduzione ($who)" else "Musica in riproduzione")
            }
            else -> {
                val now = SystemClock.elapsedRealtime()
                val decision = OutputPolicy.decide(outputKind, prefs.startOutput, lastNoisyAt, now)
                val status = statusFor(decision, now)
                if (status == null) startPlayback() else setStatus(status)
            }
        }
    }

    /**
     * Come nella prima versione: prima si preme PLAY senza aprire nulla
     * (sessione multimediale, tasto PLAY all'app). Solo se dopo qualche secondo
     * non suona ancora si apre l'app. Con l'opzione "Apri l'app prima di premere play"
     * si apre subito (utile se il play "al buio" fa partire l'audio come una chiamata).
     */
    private fun startPlayback() {
        val app = prefs.selectedApp
        val pkg = app.installedPackage(packageManager)
        if (pkg == null) {
            setStatus("${app.label} non è installata")
            return
        }
        attemptInProgress = true
        music.applyVolume(prefs.volumePercent)

        if (prefs.openAppFirst && !music.hasSession(pkg)) {
            openAndPlay(app, pkg)
            return
        }
        setStatus("Nessuna musica rilevata: invio play a ${app.label}…")
        if (!music.playViaSession(pkg) && !music.playViaMediaButton(pkg)) music.dispatchSystemPlay()
        postAttempt(FIRST_VERIFY_DELAY_MS) {
            if (music.isAnyMusicPlaying()) finishPlaying(app) else openAndPlay(app, pkg)
        }
    }

    /** Apre l'app e poi preme play. Non la riapre se è stata aperta da poco senza successo. */
    private fun openAndPlay(app: MusicApp, pkg: String) {
        val now = SystemClock.elapsedRealtime()
        val openedRecently = lastLaunchAt != 0L && now - lastLaunchAt < RELAUNCH_COOLDOWN_MS
        if (openedRecently) {
            // Evita di riaprire l'app ad ogni controllo: solo tasto PLAY di sistema.
            music.dispatchSystemPlay()
            postAttempt(VERIFY_DELAY_MS) {
                verifyFinal(app, " (${app.label} già aperta da poco: la riapro tra qualche minuto)")
            }
            return
        }
        if (music.canLaunchFromBackground() && music.launchApp(pkg)) {
            lastLaunchAt = now
            setStatus("Nessuna musica: apro ${app.label}…")
            postAttempt(LAUNCH_DELAY_MS) {
                if (music.isAnyMusicPlaying()) {
                    finishPlaying(app)
                    return@postAttempt
                }
                if (!music.playViaSession(pkg) && !music.playViaMediaButton(pkg)) music.dispatchSystemPlay()
                postAttempt(VERIFY_DELAY_MS) {
                    if (music.isAnyMusicPlaying()) {
                        finishPlaying(app)
                    } else {
                        music.dispatchSystemPlay()
                        postAttempt(VERIFY_DELAY_MS) { verifyFinal(app) }
                    }
                }
            }
            return
        }
        // Senza "Mostra sopra altre app" Android non ci lascia aprire l'app: ultimo tentativo col tasto PLAY.
        if (music.playViaMediaButton(pkg)) {
            postAttempt(VERIFY_DELAY_MS) { verifyFinal(app) }
        } else {
            finishAttempt("Impossibile avviare ${app.label}: concedi \"Mostra sopra altre app\"")
        }
    }

    private fun verifyFinal(app: MusicApp, extra: String = "") {
        if (music.isAnyMusicPlaying()) {
            finishPlaying(app)
        } else {
            val hint = when {
                !music.canLaunchFromBackground() -> " (concedi \"Mostra sopra altre app\")"
                BuildConfig.HAS_MEDIA_LISTENER && !music.hasNotificationAccess() -> " (attiva l'accesso alle notifiche)"
                else -> ""
            }
            finishAttempt("Nessuna musica rilevata dopo il play su ${app.label}$hint$extra")
        }
    }

    private fun finishPlaying(app: MusicApp) {
        lastLaunchAt = 0L
        music.applyVolume(prefs.volumePercent)
        val warn = if (music.isCallLikeAudio()) " ⚠ audio in modalità chiamata (Bluetooth HFP)" else ""
        finishAttempt("${app.label} avviata$warn")
    }

    private fun finishAttempt(status: String) {
        attemptInProgress = false
        setStatus(status)
    }

    /** Passo di un tentativo di avvio: annullabile tutto insieme con [cancelAttempt]. */
    private fun postAttempt(delayMs: Long, block: () -> Unit) {
        HandlerCompat.postDelayed(handler, {
            if (!destroyed) {
                if (music.isInCall()) {
                    // Una chiamata arrivata durante il tentativo lo ferma: mai musica in chiamata.
                    cancelAttempt(getString(R.string.status_in_call))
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
        handler.removeCallbacksAndMessages(ATTEMPT_TOKEN)
        if (attemptInProgress) {
            attemptInProgress = false
            status?.let(::setStatus)
        }
    }

    // ------------------------------------------------------------------
    // Wakelock
    // ------------------------------------------------------------------

    private fun updateWakeLock() {
        if (!prefs.keepAwake) {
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

    private fun setStatus(text: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(Date())
        val line = "[$time] $text"
        prefs.lastStatus = line
        if (prefs.enabled) {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(line))
        }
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
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MusicWatchdogService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(
                R.string.notif_title, prefs.selectedApp.label, prefs.volumePercent,
                Prefs.formatInterval(prefs.intervalSeconds)
            ))
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, getString(R.string.stop), stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "watchdog"
        private const val NOTIF_ID = 1
        private const val FIRST_VERIFY_DELAY_MS = 3_000L
        private const val LAUNCH_DELAY_MS = 6_000L
        private const val VERIFY_DELAY_MS = 4_000L
        /** Dopo un'apertura senza musica, non riaprire l'app prima di 5 minuti. */
        private const val RELAUNCH_COOLDOWN_MS = 5 * 60_000L
        /** Segna i passi dei tentativi di avvio, per annullarli insieme. */
        private val ATTEMPT_TOKEN = Any()
        /** Segna i controlli dopo la perdita di cuffie o auto. */
        private val LOSS_TOKEN = Any()
        /** Segna il secondo controllo dell'uscita dopo una rimozione. */
        private val ROUTING_TOKEN = Any()
        private const val ROUTING_RETRY_MS = 500L

        const val ACTION_STOP = "com.alwaysmu.app.STOP"
        const val ACTION_CHECK_NOW = "com.alwaysmu.app.CHECK_NOW"

        fun start(context: Context, action: String? = null) {
            val intent = Intent(context, MusicWatchdogService::class.java).setAction(action)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            Prefs(context).enabled = false
            context.stopService(Intent(context, MusicWatchdogService::class.java))
        }
    }
}
