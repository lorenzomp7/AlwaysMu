package com.alwaysmu.app

/**
 * Attesa persistente tra due aperture dell'app scelta. Mai una nuova apertura prima di
 * [MIN_GAP_MS] dalla precedente, anche con 0 fallimenti (come la 1.0.13): così un tentativo che
 * finisce in caricamento o annullato dopo un'apertura non fa riaprire l'app a ogni controllo.
 * Sopra questo minimo, il backoff crescente dopo le aperture senza musica (1, 2, 5, 15, 30 min).
 * Si azzera solo con un tentativo riuscito, quando suona l'app scelta o a una connessione vera.
 */
object RelaunchBackoff {
    data class State(
        val consecutiveFailures: Int = 0,
        val lastAttemptAtMs: Long = 0L,
        val noticeSent: Boolean = false,
    )

    data class Update(val state: State, val shouldNotify: Boolean = false)

    private val DELAYS_MS = longArrayOf(60_000L, 2 * 60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L)
    const val MAX_FAILURES = 5

    /** Minimo tra due aperture, anche senza fallimenti. */
    const val MIN_GAP_MS = 5 * 60_000L

    /** Attesa dopo l'ultima apertura: almeno [MIN_GAP_MS], poi il backoff dei fallimenti. */
    fun delayMs(failures: Int): Long = maxOf(MIN_GAP_MS, backoffMs(failures))

    private fun backoffMs(failures: Int): Long =
        if (failures <= 0) 0L else DELAYS_MS[(failures - 1).coerceAtMost(DELAYS_MS.lastIndex)]

    fun canLaunch(state: State, nowMs: Long): Boolean =
        state.lastAttemptAtMs <= 0L || nowMs < state.lastAttemptAtMs ||
            nowMs - state.lastAttemptAtMs >= delayMs(state.consecutiveFailures)

    fun remainingMs(state: State, nowMs: Long): Long =
        if (state.lastAttemptAtMs <= 0L || nowMs < state.lastAttemptAtMs) 0L
        else (delayMs(state.consecutiveFailures) - (nowMs - state.lastAttemptAtMs)).coerceAtLeast(0L)

    fun onLaunch(state: State, nowMs: Long): State = state.copy(lastAttemptAtMs = nowMs)

    fun onConnection(): State = State()

    fun onAttemptFinished(state: State, result: AttemptResult, launches: Int): Update {
        if (result == AttemptResult.PLAYING) return Update(State())
        if (result != AttemptResult.NO_MUSIC || launches <= 0) return Update(state)

        val failures = (state.consecutiveFailures + 1).coerceAtMost(MAX_FAILURES)
        val notify = failures == MAX_FAILURES && !state.noticeSent
        return Update(state.copy(consecutiveFailures = failures), notify)
    }

    fun onNoticeSent(state: State): State = state.copy(noticeSent = true)

    /**
     * Tentativo fallito senza Internet (Piano N° 26): subito l'attesa lunga, cioè l'ultimo
     * gradino (30 min) dall'ora [nowMs], senza la notifica dei fallimenti ripetuti (non è un
     * guasto dell'app). La toglie il ritorno della rete ([NetworkPolicy.clearsOfflineBackoff]).
     */
    fun onOfflineFailure(state: State, nowMs: Long): State =
        state.copy(consecutiveFailures = MAX_FAILURES, lastAttemptAtMs = nowMs)

    /**
     * Musica vista suonare fuori da un tentativo: azzera il backoff solo se suona l'app scelta.
     * Un video, un vocale o un'app sconosciuta (nello standard spesso nessun pacchetto) no.
     */
    fun resetsOnMusicSeen(playingPackage: String?, selectedPackage: String?): Boolean =
        !playingPackage.isNullOrBlank() && playingPackage == selectedPackage
}
