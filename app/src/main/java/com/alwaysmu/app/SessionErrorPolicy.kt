package com.alwaysmu.app

/** Decisione durante l'errore della sessione dell'app scelta (Piano N° 41): riprova senza aprire, aspetta, segnala. */
enum class SessionErrorAction { RETRY, WAIT, REPORT }

/**
 * Reazione a STATE_ERROR della sessione dell'app selezionata (versione completa): annulla il
 * tentativo in corso e, finché l'errore dura, non apre mai l'app (Piano N° 41): riprova senza
 * aprire con le attese crescenti del punto 20 ([decide], [RelaunchBackoff.sessionErrorRemainingMs]).
 * Il messaggio d'errore (`PlaybackState.errorMessage`) si legge solo dalla sessione dell'app
 * scelta, sanificato e troncato ([FreeTextPolicy]), e va solo nello stato live in memoria
 * («<app>: <messaggio>», [LiveStatus]): nel generico persistito (`prefs.lastStatus`) e
 * nella notifica va «<app>: errore dell'app», nel registro «Ultimi comandi» solo il codice
 * chiuso [logDetail], mai il testo libero (il registro si può copiare e condividere).
 */
object SessionErrorPolicy {
    fun isSelectedSessionInError(selectedPackage: String?, sessions: List<SessionSnapshot>): Boolean {
        if (selectedPackage.isNullOrBlank()) return false
        return sessions.any { it.pkg == selectedPackage && it.state == PauseDetector.STATE_ERROR }
    }

    /**
     * Istante (elapsedRealtime) da cui l'errore è visto senza interruzioni: resta quello della prima
     * volta finché la sessione è in errore, null quando non lo è più (un errore nuovo riparte).
     */
    fun errorSince(inError: Boolean, previousSinceMs: Long?, nowMs: Long): Long? =
        if (!inError) null else previousSinceMs?.takeIf { it <= nowMs } ?: nowMs

    /** L'app del tentativo si può aprire: mai con l'app scelta in errore (41), altrimenti vale la risoluzione (42). */
    fun attemptCanOpen(defaultCanOpen: Boolean, inError: Boolean): Boolean = defaultCanOpen && !inError

    /** Stato «predefinita senza icona» (42): vale se la risoluzione non si può aprire, errore o no. */
    fun noLauncherStatus(defaultCanOpen: Boolean): Boolean = !defaultCanOpen

    /** Nessuna apertura (avviso di ripartenza) finché l'app scelta è in errore. */
    fun blocksOpenings(errorSinceMs: Long?): Boolean = errorSinceMs != null

    /**
     * Quando contare un fallimento del punto 20 per l'errore: all'avvio di una riprova
     * ([retryAttempt] = tentativo partito in errore), al cancel solo se il tentativo non lo era già.
     */
    fun countsTry(atCancel: Boolean, retryAttempt: Boolean): Boolean = if (atCancel) !retryAttempt else retryAttempt

    /** Il controllo mostra lo stato d'errore e non avvia: durante l'attesa e quando segnala, non alla riprova. */
    fun showsStatus(action: SessionErrorAction?): Boolean = action == SessionErrorAction.WAIT || action == SessionErrorAction.REPORT

    /** Notifica dei fallimenti del punto 20 solo alla decisione REPORT. */
    fun reports(action: SessionErrorAction?): Boolean = action == SessionErrorAction.REPORT

    /**
     * Cosa fare ora con l'app scelta in errore: null solo senza errore. RETRY prima di REPORT
     * (con le notifiche spente [RelaunchBackoff.State.noticeSent] non si segna). Mai un'apertura.
     */
    fun decide(inError: Boolean, backoff: RelaunchBackoff.State, nowMs: Long): SessionErrorAction? = when {
        !inError -> null
        RelaunchBackoff.sessionErrorRemainingMs(backoff, nowMs) == 0L -> SessionErrorAction.RETRY
        backoff.consecutiveFailures >= RelaunchBackoff.MAX_FAILURES && !backoff.noticeSent -> SessionErrorAction.REPORT
        else -> SessionErrorAction.WAIT
    }

    /**
     * Messaggio da mostrare nello stato: solo se la sessione in STATE_ERROR è quella dell'app
     * scelta; sanificato e troncato, null se assente o vuoto (lo stato dice «errore dell'app»).
     */
    fun messageFor(
        selectedPackage: String?,
        sessionPackage: String?,
        state: Int,
        rawMessage: CharSequence?,
    ): String? {
        if (selectedPackage.isNullOrBlank() || sessionPackage != selectedPackage) return null
        if (state != PauseDetector.STATE_ERROR) return null
        return FreeTextPolicy.sanitize(rawMessage, FreeTextPolicy.MAX_ERROR_MESSAGE_CHARS)
    }

    /** Codice chiuso per la riga del registro: c'era un messaggio (MSG) o no (NONE), mai il testo. */
    fun logDetail(message: String?): String = if (message.isNullOrBlank()) "NONE" else "MSG"

    /** true se l'episodio d'errore è appena iniziato: una sola riga nel registro per episodio. */
    fun shouldLogEpisode(previousSinceMs: Long?, newSinceMs: Long?): Boolean =
        previousSinceMs == null && newSinceMs != null

    fun shouldCancelAttempt(
        sessionPackage: String?,
        selectedPackage: String?,
        state: Int,
        attemptInProgress: Boolean,
    ): Boolean = attemptInProgress &&
        !sessionPackage.isNullOrBlank() &&
        sessionPackage == selectedPackage &&
        state == PauseDetector.STATE_ERROR
}
