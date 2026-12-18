package com.alwaysmu.app

/**
 * Cosa il servizio mette a disposizione di [LaunchFallbackNotifier] (Piano N° 69, passo 6): stato
 * del tentativo e del servizio, pausa e silenzio, «chiedi alla connessione», errore di sessione,
 * letture fresche della riproduzione, la parte Android della notifica (permessi e canale,
 * costruzione e invio, cancellazione) e il registro. Nei test è un finto.
 */
interface LaunchFallbackHost {
    val attemptSeq: Int
    val attemptInProgress: Boolean
    val destroyed: Boolean

    /** `prefs.enabled`. */
    val serviceEnabled: Boolean

    /** `prefs.snoozeUntil` e `prefs.snoozeUntilReconnect`. */
    val snoozeUntil: Long
    val snoozeUntilReconnect: Boolean
    val askEpisode: AskEpisode
    val askPendingKeys: Set<DeviceKey>
    val sessionErrorSince: Long?

    /** `Build.VERSION.SDK_INT`. */
    val sdkInt: Int

    fun isQuietNow(): Boolean
    fun dropStaleSnooze(now: Long)
    fun startDecisionNow(now: Long): OutputDecision
    fun isAnyMusicPlaying(): Boolean
    fun playbackPhase(): PlaybackPhase

    /** Notifiche dell'app e canale dell'avviso attivi. */
    fun canPresentLaunchFallback(): Boolean

    /**
     * Costruisce e invia la notifica dell'avviso (id [episodeId], solo l'etichetta dell'app):
     * false se l'invio lancia un'eccezione (permesso revocato tra il controllo e la presentazione).
     */
    fun notifyLaunchFallback(episodeId: Long, candidate: LaunchFallbackPolicy.Candidate): Boolean

    /** Toglie la notifica dell'avviso (id `LAUNCH_FALLBACK_NOTIFICATION_ID`). */
    fun cancelLaunchFallbackNotification()
    fun log(type: LogType, pkg: String, detail: String, value: Long)
    fun flushLog()
}

/**
 * Avviso di ripartenza (Piano N° 39), tolto da `MusicWatchdogService` (Piano N° 69, passo 6):
 * codice spostato senza cambiare i corpi, senza dipendenze Android. Episodio presentato,
 * scadenza dei 60 s, finestra del tocco e candidato armato nel tentativo; la parte Android
 * (notifica, canale, permessi) resta nel servizio dietro [LaunchFallbackHost].
 */
class LaunchFallbackNotifier(
    private val music: VolumeHardware,
    private val clock: Clock,
    private val scheduler: Scheduler,
    private val host: LaunchFallbackHost,
) {

    private val attemptSeq: Int get() = host.attemptSeq
    private val attemptInProgress: Boolean get() = host.attemptInProgress
    private val destroyed: Boolean get() = host.destroyed
    private val askEpisode: AskEpisode get() = host.askEpisode
    private val askPendingKeys: Set<DeviceKey> get() = host.askPendingKeys
    private val sessionErrorSince: Long? get() = host.sessionErrorSince

    private fun isQuietNow(): Boolean = host.isQuietNow()
    private fun dropStaleSnooze(now: Long) = host.dropStaleSnooze(now)
    private fun startDecisionNow(now: Long): OutputDecision = host.startDecisionNow(now)
    private fun log(type: LogType, pkg: String, detail: String, value: Long = 0L) =
        host.log(type, pkg, detail, value)
    private fun flushLog() = host.flushLog()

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
    var launchFallbackCandidate: LaunchFallbackPolicy.Candidate? = null
    var launchFallbackSeq = 0L
        private set
    var launchFallbackEpisodeId = 0L
        private set
    var launchFallbackPkg = ""
        private set
    var launchFallbackPresentedAtMs = 0L
        private set
    var launchFallbackTapUntilMs = 0L
    var launchFallbackTapPkg = ""
    var launchFallbackTapAttemptSeq = -1

    /**
     * Unico punto di cancellazione dell'episodio presentato: notifica id
     * [LAUNCH_FALLBACK_NOTIFICATION_ID] tolta, scadenza rimossa, finestra del
     * tocco chiusa. Riga di registro solo per chiusura e scadenza (e tocco,
     * che passa di qui prima di armare la finestra): le altre cancellazioni
     * (musica in riproduzione, «Ferma», distruzione, ingresso in pausa,
     * silenzio o chiamata) sono silenziose.
     */
    fun clearLaunchFallback(logDetail: String? = null) {
        if (logDetail != null && launchFallbackEpisodeId != 0L) {
            val shown = (clock.elapsedRealtime() - launchFallbackPresentedAtMs).coerceAtLeast(0L)
            val value = if (logDetail == "TAP" || logDetail == "TIMEOUT") shown else 0L
            log(LogType.LAUNCH, launchFallbackPkg, logDetail, value)
            flushLog()
        }
        launchFallbackEpisodeId = 0L
        launchFallbackPkg = ""
        launchFallbackPresentedAtMs = 0L
        launchFallbackTapUntilMs = 0L
        launchFallbackTapPkg = ""
        scheduler.cancel(LAUNCH_FALLBACK_TOKEN)
        host.cancelLaunchFallbackNotification()
    }

    /**
     * Allineamento a ogni controllo e a ogni sonda del flusso audio
     * ([LaunchFallbackPolicy.syncAction]): scadenza con riga TIMEOUT, le altre
     * guardie cadute (musica, chiamata, silenzio, pausa, servizio fermo) senza riga.
     */
    fun syncLaunchFallback() {
        if (launchFallbackEpisodeId == 0L && launchFallbackTapUntilMs == 0L) return
        val now = clock.elapsedRealtime()
        dropStaleSnooze(now)
        when (
            LaunchFallbackPolicy.syncAction(
                launchFallbackEpisodeId, launchFallbackPresentedAtMs, launchFallbackTapUntilMs, now,
                serviceEnabled = host.serviceEnabled, inCall = music.isInCall(), quiet = isQuietNow(),
                snoozed = SnoozePolicy.isActive(host.snoozeUntil, host.snoozeUntilReconnect, now),
                musicPlaying = host.isAnyMusicPlaying(),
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
    fun onLaunchFallbackTap(episodeId: Long, dispatch: LaunchDispatch?) {
        val now = clock.elapsedRealtime()
        val pkg = launchFallbackPkg
        // Episodio non valido (già consumato, altro o scaduto): niente da fare e la
        // finestra armata da un primo tocco resta; la scadenza la toglie la sincronizzazione.
        if (!LaunchFallbackPolicy.tapEpisodeValid(
                episodeId, launchFallbackEpisodeId, launchFallbackPresentedAtMs, now,
            )
        ) return
        clearLaunchFallback("TAP")
        if (!LaunchFallbackPolicy.tapArmsWindow(true, dispatch)) return
        log(LogType.LAUNCH, pkg, dispatch?.name.orEmpty(), host.sdkInt.toLong())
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
    fun onLaunchFallbackDismiss(episodeId: Long): Boolean {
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
        val now = clock.elapsedRealtime()
        if (!LaunchFallbackPolicy.episodeExpired(launchFallbackPresentedAtMs, now)) {
            val remaining = LaunchFallbackPolicy.NOTIFICATION_TIMEOUT_MS -
                (now - launchFallbackPresentedAtMs)
            scheduler.postDelayed(LAUNCH_FALLBACK_TOKEN, remaining.coerceAtLeast(1L)) {
                onLaunchFallbackTimeout(episodeId)
            }
            return
        }
        clearLaunchFallback("TIMEOUT")
    }

    /**
     * Presentazione a fine tentativo (solo da [finishAttempt] senza musica):
     * matrice pura con guardie fresche, sempre (nessun opt-in, cooldown o
     * soppressione per la notifica dei fallimenti); notifiche spente = riga NONOTIF.
     */
    fun maybePresentLaunchFallback(result: AttemptResult) {
        val candidate = launchFallbackCandidate ?: return
        launchFallbackCandidate = null
        // Episodio precedente scaduto durante il tentativo: consumato ora,
        // così non blocca come se fosse ancora attivo (mai sostituzione attiva).
        syncLaunchFallback()
        val now = clock.elapsedRealtime()
        dropStaleSnooze(now)
        val decision = LaunchFallbackPolicy.shouldPresent(
            candidate = candidate,
            currentAttemptSeq = attemptSeq,
            resultNoMusic = result == AttemptResult.NO_MUSIC,
            musicPlayingOrStarting = host.playbackPhase() != PlaybackPhase.STOPPED ||
                host.isAnyMusicPlaying(),
            serviceEnabled = host.serviceEnabled && !destroyed,
            inCall = music.isInCall(),
            quiet = isQuietNow(),
            snoozed = SnoozePolicy.isActive(host.snoozeUntil, host.snoozeUntilReconnect, now),
            askWaitingOrDeclined = askEpisode.phase != AskPhase.NONE || askPendingKeys.isNotEmpty(),
            outputAllow = startDecisionNow(now) == OutputDecision.ALLOW,
            sessionErrorBlocking = SessionErrorPolicy.blocksOpenings(sessionErrorSince),
            episodeAlreadyPresented = launchFallbackEpisodeId != 0L,
            notificationsEnabled = host.canPresentLaunchFallback(),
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
        launchFallbackPresentedAtMs = clock.elapsedRealtime()
        if (!host.notifyLaunchFallback(episodeId, candidate)) {
            // Permesso revocato tra il controllo e la presentazione: come
            // notifiche disattivate.
            clearLaunchFallback()
            log(LogType.LAUNCH, candidate.pkg, "NONOTIF")
            flushLog()
            return
        }
        log(LogType.LAUNCH, candidate.pkg, "SHOWN")
        flushLog()
        scheduler.cancel(LAUNCH_FALLBACK_TOKEN)
        scheduler.postDelayed(LAUNCH_FALLBACK_TOKEN, LaunchFallbackPolicy.NOTIFICATION_TIMEOUT_MS) {
            onLaunchFallbackTimeout(episodeId)
        }
    }

    companion object {
        /** Segna la scadenza dell'avviso di ripartenza (Piano N° 39). */
        internal val LAUNCH_FALLBACK_TOKEN = Any()
    }
}
