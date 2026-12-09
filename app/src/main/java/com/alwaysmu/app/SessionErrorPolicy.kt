package com.alwaysmu.app

/**
 * Reazione a STATE_ERROR della sessione dell'app selezionata (versione completa): annulla il
 * tentativo in corso e blocca i nuovi avvii, ma al massimo per [ERROR_BLOCK_MS] da quando l'errore
 * è stato visto. Dopo si torna ai tentativi normali, con l'attesa tra le aperture ([RelaunchBackoff]).
 */
object SessionErrorPolicy {
    /** Durata massima del blocco degli avvii dopo un errore della sessione. */
    const val ERROR_BLOCK_MS = 3 * 60_000L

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

    /** true se l'errore blocca ancora l'avvio: solo entro [ERROR_BLOCK_MS] da [errorSinceMs]. */
    fun blocksStart(errorSinceMs: Long?, nowMs: Long): Boolean =
        errorSinceMs != null && nowMs - errorSinceMs in 0 until ERROR_BLOCK_MS

    /** Tempo rimasto del blocco (0 se non blocca). */
    fun remainingMs(errorSinceMs: Long?, nowMs: Long): Long =
        if (!blocksStart(errorSinceMs, nowMs)) 0L else ERROR_BLOCK_MS - (nowMs - errorSinceMs!!)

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
