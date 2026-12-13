package com.alwaysmu.app

/**
 * Caso di snackbar con azione (Piano N° 60), solo i tre dell'Excel: volume cambiato
 * («Annulla» rimette il valore di prima), controllo fermato («Annulla» lo riavvia) e app
 * musicale che non risponde («Riprova» esegue «Controlla ora»). Tutti gli altri avvisi sono
 * snackbar informative senza azione ([SnackbarPolicy.INFO_DURATION_MS]).
 */
enum class SnackbarCase {
    VOLUME_CHANGE,
    SERVICE_STOP,
    APP_NOT_RESPONDING,
}

/** Azione offerta dalla snackbar: «Annulla» o «Riprova». */
enum class SnackbarActionKind { UNDO, RETRY }

/**
 * Piano di presentazione di una snackbar (Piano N° 60): caso, azione e
 * durata. Dodici secondi, più dei valori Material brevi/lunghi, perché
 * l'azione deve restare raggiungibile anche con TalkBack o con calma;
 * la snackbar si chiude comunque uscendo dalla schermata (`onPause`).
 */
data class SnackbarPlan(
    val case: SnackbarCase,
    val action: SnackbarActionKind,
    val durationMs: Int = 12_000,
)

/**
 * Serie di tentativi falliti vista dall'interfaccia (Piano N° 60): ultimi contatori di
 * [AttemptNotice] visti e se la serie ha già mostrato il suo «non risponde · Riprova».
 */
data class FailureSeries(val failureSeq: Long, val successSeq: Long, val shown: Boolean = false)

/** Esito di [SnackbarPolicy.onAttemptSeqs]: mostrare l'avviso e la serie aggiornata. */
data class FailureNotice(val show: Boolean, val series: FailureSeries)

/**
 * Logica pura delle snackbar con annullamento/riprova (Piano N° 60),
 * senza dipendenze Android (così si testa sulla JVM): quale azione offrire
 * per i tre casi dell'Excel e quando mostrare «non risponde». Testi e
 * presentazione stanno nelle attività ([UiNotices]).
 */
object SnackbarPolicy {

    /** Durata degli avvisi informativi senza azione (al posto dei Toast). */
    const val INFO_DURATION_MS = 4_000

    /**
     * «%1$s non risponde · Riprova» solo al primo fallimento di una serie: un tentativo
     * fallito dopo l'altro non ripete l'avviso. La serie si chiude con un successo nuovo
     * ([successSeq] cresciuto) o con un tocco su «Riprova» ([onRetry]); il fallimento
     * successivo ne apre una nuova e si mostra di nuovo.
     */
    fun onAttemptSeqs(series: FailureSeries, failureSeq: Long, successSeq: Long): FailureNotice {
        val closedBySuccess = successSeq > series.successSeq
        val shownBefore = series.shown && !closedBySuccess
        val newFailure = failureSeq > series.failureSeq
        val show = newFailure && !shownBefore
        return FailureNotice(
            show = show,
            series = FailureSeries(
                failureSeq = maxOf(failureSeq, series.failureSeq),
                successSeq = maxOf(successSeq, series.successSeq),
                shown = shownBefore || show,
            ),
        )
    }

    /** Tocco su «Riprova»: la serie si chiude, il prossimo fallimento si mostra. */
    fun onRetry(series: FailureSeries): FailureSeries = series.copy(shown = false)

    /** L'avviso non è comparso (snackbar con azione ancora visibile): resta da mostrare. */
    fun notDisplayed(series: FailureSeries): FailureSeries = series.copy(shown = false)

    /**
     * Piano per [case], oppure null se [changed] è false: senza un cambio
     * vero non c'è niente da annullare e nessuna snackbar compare (es. volume
     * rilasciato sullo stesso valore). L'app che non risponde offre «Riprova», gli altri casi
     * «Annulla».
     */
    fun decide(case: SnackbarCase, changed: Boolean): SnackbarPlan? {
        if (!changed) return null
        val action = when (case) {
            SnackbarCase.VOLUME_CHANGE,
            SnackbarCase.SERVICE_STOP -> SnackbarActionKind.UNDO
            SnackbarCase.APP_NOT_RESPONDING -> SnackbarActionKind.RETRY
        }
        return SnackbarPlan(case, action)
    }
}
