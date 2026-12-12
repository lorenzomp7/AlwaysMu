package com.alwaysmu.app

/** Perché l'apertura dell'app non è riuscita o non è stata tentata (Piano N° 39). */
enum class LaunchFallbackReason { NO_PRIVILEGE, DISPATCH_FAILED }

/** Decisione di presentazione dell'avviso di ripartenza a fine tentativo (Piano N° 39). */
enum class LaunchFallbackDecision {
    /** Mostra la notifica toccabile. */
    PRESENT,

    /** Nella stessa fine tentativo è già uscita la notifica dei fallimenti ripetuti: niente avviso, cooldown non consumato. */
    SUPPRESSED_BY_FAILURE_NOTICE,

    /** Notifiche o canale disattivati: niente avviso (riga NONOTIF), nessun avvio soppresso. */
    NOTIFICATIONS_OFF,

    /** Una guardia fresca blocca la presentazione: niente avviso e nessuna riga. */
    BLOCKED,
}

/**
 * Avviso toccabile quando l'apertura in background è bloccata (Piano N° 39),
 * logica pura. Il PendingIntent BAL non crea privilegi (Piano N° 23): senza
 * overlay o dispositivo companion associato l'apertura non si tenta, e con
 * l'opt-in acceso AlwaysMu mostra invece una notifica; il tocco dell'utente è
 * la terza sorgente di privilegio e fa riprovare subito, con tutte le guardie
 * fresche (pausa, chiamata e ore di silenzio non si saltano).
 *
 * Il candidato si arma in `openAndPlay` legato al tentativo e al pacchetto e
 * si presenta solo a fine dello stesso tentativo senza musica, con le guardie
 * rilette in quel momento. Anti-spam: una presentazione ogni [COOLDOWN_MS]
 * (ora reale persistita), indipendente da pacchetto e uscita; chiusura o
 * tocco senza avvio non accorciano l'attesa.
 */
object LaunchFallbackPolicy {

    /** Quanto resta visibile la notifica prima di scadere da sola. */
    const val NOTIFICATION_TIMEOUT_MS = 60_000L

    /** Finestra dopo il tocco in cui l'apertura vale come privilegiata. */
    const val TAP_WINDOW_MS = 10_000L

    /** Attesa minima tra due presentazioni, anche per app o uscite diverse. */
    const val COOLDOWN_MS = 30 * 60_000L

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
     * né in partenza, opt-in acceso, servizio attivo, fuori da chiamata, ore
     * di silenzio e pausa temporanea, nessuna domanda «chiedi» in attesa o
     * rifiutata, uscita ammessa, errore di sessione non bloccante, nessun
     * avviso già presentato, cooldown scaduto. La notifica dei fallimenti
     * ripetuti uscita nella stessa fine tentativo sopprime l'avviso senza
     * consumare il cooldown; notifiche o canale spenti danno
     * [LaunchFallbackDecision.NOTIFICATIONS_OFF] solo se tutto il resto
     * consentirebbe la presentazione (cooldown attivo = nessuna riga).
     */
    fun shouldPresent(
        candidate: Candidate?,
        currentAttemptSeq: Int,
        resultNoMusic: Boolean,
        musicPlayingOrStarting: Boolean,
        optInEnabled: Boolean,
        serviceEnabled: Boolean,
        inCall: Boolean,
        quiet: Boolean,
        snoozed: Boolean,
        askWaitingOrDeclined: Boolean,
        outputAllow: Boolean,
        sessionErrorBlocking: Boolean,
        episodeAlreadyPresented: Boolean,
        failureNoticeShownThisFinish: Boolean,
        cooldownActive: Boolean,
        notificationsEnabled: Boolean,
    ): LaunchFallbackDecision {
        if (candidate == null || candidate.attemptSeq != currentAttemptSeq || !resultNoMusic ||
            musicPlayingOrStarting || !optInEnabled || !serviceEnabled || inCall || quiet ||
            snoozed || askWaitingOrDeclined || !outputAllow || sessionErrorBlocking ||
            episodeAlreadyPresented
        ) {
            return LaunchFallbackDecision.BLOCKED
        }
        if (failureNoticeShownThisFinish) {
            return LaunchFallbackDecision.SUPPRESSED_BY_FAILURE_NOTICE
        }
        if (cooldownActive) return LaunchFallbackDecision.BLOCKED
        if (!notificationsEnabled) return LaunchFallbackDecision.NOTIFICATIONS_OFF
        return LaunchFallbackDecision.PRESENT
    }

    /**
     * Cooldown anti-spam sull'ora reale dell'ultima presentazione persistita:
     * mai presentata (0 o negativa) o attesa scaduta = libero. Un'ultima
     * presentazione nel futuro entro il cooldown sopprime (orologio spostato
     * indietro da poco); oltre il cooldown nel futuro è un valore corrotto e
     * non blocca per sempre.
     */
    fun cooldownActive(lastShownAtMs: Long, nowWallMs: Long): Boolean {
        if (lastShownAtMs <= 0L) return false
        val elapsed = nowWallMs - lastShownAtMs
        return if (elapsed >= 0L) elapsed < COOLDOWN_MS else -elapsed <= COOLDOWN_MS
    }

    /** Finestra del tocco ancora aperta (base elapsedRealtime, fine esclusa). */
    fun tapWindowActive(tapUntilElapsedMs: Long, nowElapsedMs: Long): Boolean =
        tapUntilElapsedMs > 0L && nowElapsedMs < tapUntilElapsedMs

    /** Episodio presentato scaduto: visibile da almeno [NOTIFICATION_TIMEOUT_MS]. */
    fun episodeExpired(presentedAtElapsedMs: Long, nowElapsedMs: Long): Boolean =
        presentedAtElapsedMs > 0L && nowElapsedMs - presentedAtElapsedMs >= NOTIFICATION_TIMEOUT_MS
}
