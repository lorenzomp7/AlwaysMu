package com.alwaysmu.app

/** Perché l'apertura dell'app non è riuscita o non è stata tentata (Piano N° 39). */
enum class LaunchFallbackReason { NO_PRIVILEGE, DISPATCH_FAILED }

/** Passo di apertura in `openAndPlay` ([LaunchFallbackPolicy.openStep]). */
enum class LaunchOpenStep { TAP_ALREADY_OPEN, LAUNCH, BACKOFF, NO_PRIVILEGE, NOT_OPENABLE }

/** Esito dell'allineamento dell'avviso ([LaunchFallbackPolicy.syncAction]). */
enum class LaunchFallbackSync { NONE, TIMEOUT, CLEAR }

/** Decisione di presentazione dell'avviso di ripartenza a fine tentativo (Piano N° 39). */
enum class LaunchFallbackDecision {
    /** Mostra la notifica toccabile. */
    PRESENT,

    /** Notifiche o canale disattivati: niente avviso (riga NONOTIF), nessun avvio soppresso. */
    NOTIFICATIONS_OFF,

    /** Una guardia fresca blocca la presentazione: niente avviso e nessuna riga. */
    BLOCKED,
}

/**
 * Avviso toccabile quando l'apertura in background è negata (Piano N° 39),
 * logica pura. Il PendingIntent BAL non crea privilegi (Piano N° 23): senza
 * overlay o dispositivo companion associato l'apertura non si tenta e AlwaysMu
 * mostra sempre una notifica nel canale «Avvio» (nessun opt-in, nessuna pausa
 * tra due avvisi). Il tocco passa da un'attività ([LaunchFallbackTapActivity],
 * mai da un servizio: trampolino di notifica), apre l'app e il servizio preme
 * Play senza consumare il backoff delle aperture; pausa, chiamata e ore di
 * silenzio non si saltano. La notifica sparisce quando suona la musica o dopo
 * [NOTIFICATION_TIMEOUT_MS].
 *
 * Il candidato si arma in `openAndPlay` legato al tentativo e al pacchetto e
 * si presenta solo a fine dello stesso tentativo senza musica, con le guardie
 * rilette in quel momento.
 */
object LaunchFallbackPolicy {

    /** Quanto resta visibile la notifica prima di scadere da sola. */
    const val NOTIFICATION_TIMEOUT_MS = 60_000L

    /** Finestra dopo il tocco in cui l'apertura vale come privilegiata. */
    const val TAP_WINDOW_MS = 10_000L

    /** Canale «Avvio» dell'avviso (importanza alta). */
    const val CHANNEL_ID = "avvio"

    /** Canale «Ripartenza musica» delle versioni precedenti: va cancellato. */
    const val LEGACY_CHANNEL_ID = "launch_fallback"

    /**
     * Candidato armato in un tentativo: [attemptSeq] e [pkg] lo legano a quel
     * tentativo, [label] è solo per il testo della notifica (mai nel registro).
     */
    data class Candidate(
        val attemptSeq: Int,
        val pkg: String,
        val label: String,
        val reason: LaunchFallbackReason,
    )

    /**
     * Arma il candidato in `openAndPlay`, o null se non c'è niente da avvisare:
     * solo se l'app si può aprire e il backoff consente l'apertura, e solo
     * senza privilegio noto ([LaunchFallbackReason.NO_PRIVILEGE], apertura
     * non tentata) oppure con privilegio ma invio fallito
     * ([LaunchFallbackReason.DISPATCH_FAILED]). Vale anche per la pagina
     * scelta U (Piano N° 33): [launchIntentPresent] è il bersaglio di
     * apertura presente, intent del launcher per L o gestore VIEW per U
     * (l'indirizzo non entra mai nel candidato: al tocco si rilegge la
     * pagina valida del nuovo tentativo, altrimenti si apre l'app).
     * Bersaglio assente nonostante l'app apribile è escluso per entrambi i
     * motivi: toccare non lo farebbe comparire, e la notifica prometterebbe
     * un'apertura impossibile consumando budget, backoff e CMD al tocco.
     * Un invio mai registrato nel budget (fase o chiamata cambiate) non è un
     * dispatch fallito. [suppressRearm] copre la finestra del tocco scaduta
     * prima dell'invio nello stesso tentativo: niente ri-notifica dell'episodio.
     */
    fun arm(
        attemptSeq: Int,
        pkg: String,
        label: String,
        attemptCanOpenApp: Boolean,
        backoffCanLaunch: Boolean,
        hasPrivilege: Boolean,
        dispatch: LaunchDispatch?,
        launchIntentPresent: Boolean,
        launchRecorded: Boolean,
        suppressRearm: Boolean = false,
    ): Candidate? {
        if (!attemptCanOpenApp || !backoffCanLaunch || suppressRearm ||
            !launchIntentPresent
        ) {
            return null
        }
        val reason = when {
            !hasPrivilege -> LaunchFallbackReason.NO_PRIVILEGE
            launchRecorded && dispatch == LaunchDispatch.FAILED ->
                LaunchFallbackReason.DISPATCH_FAILED
            else -> return null
        }
        return Candidate(attemptSeq, pkg, label, reason)
    }

    /**
     * Matrice di presentazione a fine tentativo, guardie fresche: candidato
     * dello stesso tentativo, esito senza musica e musica non in riproduzione
     * né in partenza, servizio attivo, fuori da chiamata, ore di silenzio e
     * pausa temporanea, nessuna domanda «chiedi» in attesa o rifiutata, uscita
     * ammessa, errore di sessione non bloccante, nessun avviso già presentato.
     * Notifiche o canale spenti danno [LaunchFallbackDecision.NOTIFICATIONS_OFF]
     * solo se tutto il resto consentirebbe la presentazione.
     */
    fun shouldPresent(
        candidate: Candidate?,
        currentAttemptSeq: Int,
        resultNoMusic: Boolean,
        musicPlayingOrStarting: Boolean,
        serviceEnabled: Boolean,
        inCall: Boolean,
        quiet: Boolean,
        snoozed: Boolean,
        askWaitingOrDeclined: Boolean,
        outputAllow: Boolean,
        sessionErrorBlocking: Boolean,
        episodeAlreadyPresented: Boolean,
        notificationsEnabled: Boolean,
    ): LaunchFallbackDecision {
        if (candidate == null || candidate.attemptSeq != currentAttemptSeq || !resultNoMusic ||
            musicPlayingOrStarting || !serviceEnabled || inCall || quiet ||
            snoozed || askWaitingOrDeclined || !outputAllow || sessionErrorBlocking ||
            episodeAlreadyPresented
        ) {
            return LaunchFallbackDecision.BLOCKED
        }
        if (!notificationsEnabled) return LaunchFallbackDecision.NOTIFICATIONS_OFF
        return LaunchFallbackDecision.PRESENT
    }

    /**
     * Il tocco apre l'app (guardie lette dall'attività al momento del tocco):
     * servizio attivo, fuori da chiamata e suoneria, nessuna pausa, nessuna
     * fascia di silenzio e un pacchetto valido. In chiamata niente apertura
     * e niente Play.
     */
    fun tapOpensApp(
        serviceEnabled: Boolean,
        inCall: Boolean,
        snoozed: Boolean,
        quiet: Boolean,
        pkg: String?,
    ): Boolean = serviceEnabled && !inCall && !snoozed && !quiet &&
        AskOnConnectPolicy.openPackage(pkg) != null

    /**
     * Silenzio per il tocco: fascia attiva ora E dispositivo attivo che non la ignora
     * («Ignora le ore di silenzio», letto dal servizio alla presentazione).
     */
    fun tapQuiet(bandActive: Boolean, deviceIgnores: Boolean): Boolean = bandActive && !deviceIgnores

    /**
     * Passo di apertura in `openAndPlay`: il tocco già aperto vince sul backoff; poi app
     * non apribile, backoff chiuso, privilegio noto (overlay o companion) e infine nessun
     * privilegio. La finestra del tocco non è mai un privilegio di apertura.
     */
    fun openStep(
        tapOpened: Boolean,
        canOpenApp: Boolean,
        backoffCanLaunch: Boolean,
        otherPrivilege: Boolean,
    ): LaunchOpenStep = when {
        !canOpenApp -> LaunchOpenStep.NOT_OPENABLE
        tapOpened -> LaunchOpenStep.TAP_ALREADY_OPEN
        !backoffCanLaunch -> LaunchOpenStep.BACKOFF
        otherPrivilege -> LaunchOpenStep.LAUNCH
        else -> LaunchOpenStep.NO_PRIVILEGE
    }

    /**
     * Tocco su un episodio ancora presentato e non scaduto. Un secondo tocco con l'episodio
     * già consumato non è valido e non deve toccare la finestra armata dal primo.
     */
    fun tapEpisodeValid(
        tapEpisodeId: Long,
        currentEpisodeId: Long,
        presentedAtElapsedMs: Long,
        nowElapsedMs: Long,
    ): Boolean = tapEpisodeId != 0L && tapEpisodeId == currentEpisodeId &&
        !episodeExpired(presentedAtElapsedMs, nowElapsedMs)

    /** Esito dell'invio dell'attività del tocco, dal nome nell'extra; sconosciuto = null. */
    fun parseDispatch(raw: String?): LaunchDispatch? =
        LaunchDispatch.values().firstOrNull { it.name == raw }

    /** La finestra del tocco si arma solo con episodio valido e invio accettato (PI o DIRECT). */
    fun tapArmsWindow(episodeValid: Boolean, dispatch: LaunchDispatch?): Boolean =
        episodeValid && (dispatch == LaunchDispatch.PI || dispatch == LaunchDispatch.DIRECT)

    /**
     * Il tocco ha già aperto l'app [pkg]: finestra ancora aperta e stesso
     * pacchetto dell'episodio toccato. Indipendente dal backoff delle aperture.
     */
    fun tapOpened(tapUntilElapsedMs: Long, tapPkg: String, pkg: String, nowElapsedMs: Long): Boolean =
        tapWindowActive(tapUntilElapsedMs, nowElapsedMs) && tapPkg.isNotEmpty() && tapPkg == pkg

    /** Finestra del tocco ancora aperta (base elapsedRealtime, fine esclusa). */
    fun tapWindowActive(tapUntilElapsedMs: Long, nowElapsedMs: Long): Boolean =
        tapUntilElapsedMs > 0L && nowElapsedMs < tapUntilElapsedMs

    /** Episodio presentato scaduto: visibile da almeno [NOTIFICATION_TIMEOUT_MS]. */
    fun episodeExpired(presentedAtElapsedMs: Long, nowElapsedMs: Long): Boolean =
        presentedAtElapsedMs > 0L && nowElapsedMs - presentedAtElapsedMs >= NOTIFICATION_TIMEOUT_MS

    /**
     * Allineamento a ogni controllo e a ogni sonda: episodio scaduto = [LaunchFallbackSync.TIMEOUT]
     * (priorità, anche con la musica che suona); musica in riproduzione, chiamata, ore di silenzio,
     * pausa, uscita non più ammessa (es. cuffie staccate) o servizio fermo = [LaunchFallbackSync.CLEAR]; nessun episodio né finestra del tocco,
     * o niente da togliere = [LaunchFallbackSync.NONE].
     */
    fun syncAction(
        episodeId: Long,
        presentedAtElapsedMs: Long,
        tapUntilElapsedMs: Long,
        nowElapsedMs: Long,
        serviceEnabled: Boolean,
        inCall: Boolean,
        quiet: Boolean,
        snoozed: Boolean,
        musicPlaying: Boolean,
        outputAllowed: Boolean = true,
    ): LaunchFallbackSync {
        if (episodeId == 0L && tapUntilElapsedMs == 0L) return LaunchFallbackSync.NONE
        if (episodeId != 0L && episodeExpired(presentedAtElapsedMs, nowElapsedMs)) {
            return LaunchFallbackSync.TIMEOUT
        }
        return if (!serviceEnabled || inCall || quiet || snoozed || musicPlaying || !outputAllowed) {
            LaunchFallbackSync.CLEAR
        } else {
            LaunchFallbackSync.NONE
        }
    }
}
