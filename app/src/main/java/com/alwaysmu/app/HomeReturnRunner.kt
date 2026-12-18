package com.alwaysmu.app

/**
 * Cosa il servizio mette a disposizione di [HomeReturnRunner] (Piano N° 69, passo 6): stato del
 * tentativo, impostazioni, pausa e silenzio, letture fresche di schermo, blocco, chiamata e
 * riproduzione, richiesta della Home e registro. Nei test è un finto.
 */
interface HomeReturnHost {
    val attemptSeq: Int
    val attemptInProgress: Boolean
    val attemptKey: DeviceKey?
    val lastConnectedKey: DeviceKey?
    val destroyed: Boolean

    /** `prefs.enabled`. */
    val serviceEnabled: Boolean

    /** `prefs.snoozeUntil` e `prefs.snoozeUntilReconnect`. */
    val snoozeUntil: Long
    val snoozeUntilReconnect: Boolean

    /** `BuildConfig.HAS_MEDIA_LISTENER`: vero solo nella versione completa. */
    val hasMediaListener: Boolean

    fun effectiveFor(key: DeviceKey?): EffectiveSettings
    fun effectivePackage(): String?
    fun isQuietNow(): Boolean
    fun dropStaleSnooze(now: Long)
    fun startDecision(now: Long, kind: OutputKind, key: DeviceKey?): OutputDecision
    fun isInteractiveFailClosed(): Boolean
    fun isKeyguardLocked(): Boolean
    fun isCallLikeAudio(): Boolean
    fun hasNotificationAccess(): Boolean
    fun playbackPhase(): PlaybackPhase
    fun playingPackage(): String?
    fun isOwnAppForeground(): Boolean
    fun goHome(): LaunchDispatch
    fun log(type: LogType, pkg: String, detail: String, value: Long)
    fun flushLog()
}

/**
 * Ritorno alla Home (Piano N° 40), tolto da `MusicWatchdogService` (Piano N° 69, passo 6): codice
 * spostato senza cambiare i corpi, senza dipendenze Android. Armamento all'apertura riuscita,
 * programmazione a PLAYING verificato, fuoco a +[HomeReturnPolicy.HOME_DELAY_MS] con le guardie
 * fresche e cooldown; la decisione pura resta in [HomeReturnPolicy].
 */
class HomeReturnRunner(
    private val music: VolumeHardware,
    private val clock: Clock,
    private val scheduler: Scheduler,
    private val host: HomeReturnHost,
) {

    private val attemptSeq: Int get() = host.attemptSeq
    private val attemptInProgress: Boolean get() = host.attemptInProgress
    private val attemptKey: DeviceKey? get() = host.attemptKey
    private val lastConnectedKey: DeviceKey? get() = host.lastConnectedKey
    private val destroyed: Boolean get() = host.destroyed

    private fun matchesKey(a: DeviceKey?, b: DeviceKey?): Boolean = DeviceKeyMatch.same(a, b)
    private fun effectiveFor(key: DeviceKey?): EffectiveSettings = host.effectiveFor(key)
    private fun effectivePackage(): String? = host.effectivePackage()
    private fun isQuietNow(): Boolean = host.isQuietNow()
    private fun dropStaleSnooze(now: Long) = host.dropStaleSnooze(now)
    private fun startDecision(now: Long, kind: OutputKind, key: DeviceKey?): OutputDecision =
        host.startDecision(now, kind, key)
    private fun log(type: LogType, pkg: String, detail: String, value: Long = 0L) =
        host.log(type, pkg, detail, value)
    private fun flushLog() = host.flushLog()

    /**
     * Ritorno alla Home (Piano N° 40, [HomeReturnPolicy]), solo in memoria:
     * candidato armato all'apertura riuscita dell'app musicale nel tentativo
     * in corso, pending consumato a PLAYING verificato e in attesa del fuoco
     * dopo [HomeReturnPolicy.HOME_DELAY_MS] (token [HOME_TOKEN], nessun wake
     * lock: se il telefono dorme il fuoco slitta e la stantietà abortisce) e
     * istante dell'ultimo invio riuscito per il cooldown. Mai etichette o
     * dispositivi nel registro: solo pacchetto, codice chiuso e ms.
     */
    var homeReturnCandidate: HomeReturnPolicy.Candidate? = null
        private set
    var homeReturnPending: HomeReturnPolicy.Pending? = null
        private set
    var homeReturnLastSentAtMs: Long? = null
        private set

    /**
     * Unico punto di azzeramento di candidato e pending Home: nuovo
     * tentativo, tentativo annullato, fine tentativo senza musica,
     * «Ferma», distruzione, ingresso in chiamata, ore di silenzio o pausa.
     * Sempre senza riga HOME: la riga (al massimo una per tentativo
     * riuscito, solo con opt-in e candidato) la scrivono la programmazione
     * scaduta e il fuoco.
     */
    fun clearHomeReturn() {
        homeReturnCandidate = null
        homeReturnPending = null
        scheduler.cancel(HOME_TOKEN)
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
    fun armHomeReturn(source: HomeReturnPolicy.Source, pkg: String) {
        homeReturnCandidate = HomeReturnPolicy.arm(
            attemptSeq = attemptSeq,
            pkg = pkg,
            source = source,
            dispatchedAtElapsedMs = clock.elapsedRealtime(),
            optInEnabled = homeReturnEnabledForAttempt(),
            interactive = host.isInteractiveFailClosed(),
            keyguardLocked = host.isKeyguardLocked(),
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
    fun scheduleHomeReturn(pkg: String) {
        val candidate = homeReturnCandidate ?: return
        homeReturnCandidate = null
        val now = clock.elapsedRealtime()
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
        scheduler.cancel(HOME_TOKEN)
        scheduler.postDelayed(HOME_TOKEN, HomeReturnPolicy.HOME_DELAY_MS) { fireHomeReturn(pending) }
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
        scheduler.cancel(HOME_TOKEN)
        val candidate = pending.candidate
        val now = clock.elapsedRealtime()
        dropStaleSnooze(now)
        val kind = music.currentOutputKind()
        val freshKey = music.activeOutputKey(kind, lastConnectedKey)
        val completeWithAccess =
            host.hasMediaListener && host.hasNotificationAccess()
        val decision = HomeReturnPolicy.decide(
            pending = pending,
            currentAttemptSeq = attemptSeq,
            attemptInProgress = attemptInProgress,
            optInEnabled = homeReturnEnabledForAttempt(),
            serviceEnabled = host.serviceEnabled,
            destroyed = destroyed,
            interactive = host.isInteractiveFailClosed(),
            keyguardLocked = host.isKeyguardLocked(),
            inCall = music.isInCall(),
            callLikeAudio = host.isCallLikeAudio(),
            quiet = isQuietNow(),
            snoozed = SnoozePolicy.isActive(host.snoozeUntil, host.snoozeUntilReconnect, now),
            effectivePackage = effectivePackage(),
            outputAllowed = startDecision(now, kind, freshKey) == OutputDecision.ALLOW,
            deviceKeyChanged = !(attemptKey == freshKey || matchesKey(attemptKey, freshKey)),
            playbackPhase = host.playbackPhase(),
            completeWithAccess = completeWithAccess,
            playingPackage = if (completeWithAccess) host.playingPackage() else null,
            ownAppForeground = host.isOwnAppForeground(),
            nowElapsedMs = now,
            lastSentAtElapsedMs = homeReturnLastSentAtMs,
        )
        if (decision == HomeReturnPolicy.Decision.SEND) {
            val dispatch = host.goHome()
            val sentAt = clock.elapsedRealtime()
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
        if (homeReturnEnabledForAttempt() && host.serviceEnabled && !destroyed) {
            log(
                LogType.HOME, candidate.pkg, decision.logDetail.orEmpty(),
                (now - candidate.dispatchedAtElapsedMs).coerceAtLeast(0L),
            )
            flushLog()
        }
    }

    companion object {
        /** Segna il fuoco della richiesta Home (Piano N° 40). */
        internal val HOME_TOKEN = Any()
    }
}
