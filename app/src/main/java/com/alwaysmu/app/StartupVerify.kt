package com.alwaysmu.app

/** Esito della verifica dopo un comando di avvio. */
enum class VerifyResult { PLAYING, STILL_STARTING, STOPPED }

/** Passo della verifica: [result] != null ⇒ fine; altrimenti si ricontrolla dopo [waitMs]. */
data class VerifyStep(val result: VerifyResult?, val waitMs: Long)

/**
 * Verifica a passi brevi dopo un comando di avvio (Piano N° 5, logica pura): un controllo ogni
 * [STEP_MS], si esce appena la musica suona; con la musica ferma si aspetta la base del passo
 * (3, 4 o 6 s); se sta partendo (caricamento, connessione) si prolunga fino a [MAX_MS].
 * Il tempo trascorso si misura con elapsedRealtime: il Handler (uptime) non anticipa mai la scadenza.
 */
object StartupVerify {
    const val STEP_MS = 500L
    const val MAX_MS = 8_000L
    const val DEFAULT_INITIAL_DELAY_MS = 3_000L
    const val SELF_RESUMING_INITIAL_DELAY_MS = 6_000L
    /** Dopo «sta ancora caricando» il controllo successivo arriva al massimo dopo 30 s. */
    const val RECHECK_AFTER_STARTING_MS = 30_000L

    fun initialDelayMs(pkg: String): Long = initialDelayMs(listOf(pkg))

    /**
     * Attesa iniziale più prudente per i player già noti per riprendere da soli o assestarsi dopo
     * una connessione; riusa il catalogo esistente e non cambia il budget dei comandi.
     */
    fun initialDelayMs(packages: Collection<String>): Long =
        if (ConnectGrace.isSelfResuming(packages)) SELF_RESUMING_INITIAL_DELAY_MS
        else DEFAULT_INITIAL_DELAY_MS

    fun next(phase: PlaybackPhase, elapsedMs: Long, baseMs: Long): VerifyStep = when (phase) {
        PlaybackPhase.PLAYING -> VerifyStep(VerifyResult.PLAYING, 0L)
        PlaybackPhase.STARTING -> {
            val deadline = maxOf(baseMs, MAX_MS)
            if (elapsedMs >= deadline) VerifyStep(VerifyResult.STILL_STARTING, 0L)
            else VerifyStep(null, minOf(STEP_MS, deadline - elapsedMs))
        }
        PlaybackPhase.STOPPED ->
            if (elapsedMs >= baseMs) VerifyStep(VerifyResult.STOPPED, 0L)
            else VerifyStep(null, minOf(STEP_MS, baseMs - elapsedMs))
    }

    fun recheckDelayMs(normalDelayMs: Long): Long = minOf(normalDelayMs, RECHECK_AFTER_STARTING_MS)
}
