package com.alwaysmu.app

/** Attesa persistente tra i tentativi di apertura dell'app che non avviano la musica. */
object RelaunchBackoff {
    data class State(
        val consecutiveFailures: Int = 0,
        val lastAttemptAtMs: Long = 0L,
        val noticeSent: Boolean = false,
    )

    data class Update(val state: State, val shouldNotify: Boolean = false)

    private val DELAYS_MS = longArrayOf(60_000L, 2 * 60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L)
    const val MAX_FAILURES = 5

    fun delayMs(failures: Int): Long =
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
}
