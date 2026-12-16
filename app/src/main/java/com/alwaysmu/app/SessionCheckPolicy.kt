package com.alwaysmu.app

/**
 * Un evento della sessione scelta (versione completa) anticipa il controllo periodico solo fuori
 * da tentativi e stop, e solo per ERROR o per il cambio della sessione o dell'app seguita
 * ([shouldCheckImmediately]). PAUSED, STOPPED e sessione sparita (NONE) non fanno un controllo
 * immediato, ma uno dopo [STOP_CHECK_DELAY_MS] ([stopCheckDelayMs], Piano N° 15): il tempo di un
 * cambio di brano e della conferma di una pausa dell'utente (3 s). Mentre suona, il controllo
 * periodico si allunga di [PLAYING_INTERVAL_FACTOR] volte ([IdleCheckPolicy]).
 */
object SessionCheckPolicy {
    /** Attesa prima del controllo dopo PAUSED, STOPPED o sessione sparita. */
    const val STOP_CHECK_DELAY_MS = 5_000L

    /** Moltiplicatore dell'intervallo mentre la sessione seguita suona. */
    const val PLAYING_INTERVAL_FACTOR = 4

    /**
     * Ritocco del controllo già programmato ([nextCheckAtMs], null = nessuno) dopo un evento della sessione:
     * se torna PLAYING mentre è in coda il controllo a [STOP_CHECK_DELAY_MS] (non uno immediato) si
     * riprogramma a [PLAYING_INTERVAL_FACTOR] intervalli; dopo una pausa dell'utente con la pausa
     * automatica spenta, un controllo più lontano di [intervalMs] (il ×4 di prima) torna a [intervalMs],
     * come prima del Piano N° 15. null = nulla da cambiare.
     */
    fun recheckDelayMs(
        state: Int,
        userPause: Boolean,
        autoPauseOn: Boolean,
        intervalMs: Long,
        nowMs: Long,
        nextCheckAtMs: Long?,
    ): Long? {
        val remaining = (nextCheckAtMs ?: return null) - nowMs
        return when {
            state == PauseDetector.STATE_PLAYING && remaining in 1..STOP_CHECK_DELAY_MS ->
                intervalMs * PLAYING_INTERVAL_FACTOR
            state == PauseDetector.STATE_PAUSED && userPause && !autoPauseOn && remaining > intervalMs -> intervalMs
            else -> null
        }
    }

    /**
     * Attesa del controllo dopo uno stop della sessione, o null se non serve. Non si programma:
     * a servizio spento o distrutto, durante un tentativo, con una pausa attiva ([snoozed]), con una
     * pausa appena fatta dall'utente e la pausa automatica spenta (ripartirebbe quasi subito) o se
     * il prossimo controllo ([nextCheckAtMs], null = nessuno) cade già entro l'attesa.
     */
    fun stopCheckDelayMs(
        serviceEnabled: Boolean,
        destroyed: Boolean,
        attemptInProgress: Boolean,
        state: Int,
        snoozed: Boolean,
        userPause: Boolean,
        autoPauseOn: Boolean,
        nowMs: Long,
        nextCheckAtMs: Long?,
    ): Long? {
        if (!serviceEnabled || destroyed || attemptInProgress || snoozed) return null
        if (state != PauseDetector.STATE_PAUSED && state != PauseDetector.STATE_STOPPED &&
            state != PauseDetector.STATE_NONE
        ) return null
        if (userPause && !autoPauseOn) return null
        if (nextCheckAtMs != null && nextCheckAtMs - nowMs <= STOP_CHECK_DELAY_MS) return null
        return STOP_CHECK_DELAY_MS
    }

    fun shouldCheckImmediately(
        serviceEnabled: Boolean,
        destroyed: Boolean,
        attemptInProgress: Boolean,
        state: Int,
        sessionChanged: Boolean,
    ): Boolean = serviceEnabled && !destroyed && !attemptInProgress &&
        (state == PauseDetector.STATE_ERROR || sessionChanged)
}
