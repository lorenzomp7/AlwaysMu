package com.alwaysmu.app

/** Fase della riproduzione (Piano N° 5): suona, sta partendo (caricamento, connessione) o è ferma. */
enum class PlaybackPhase { PLAYING, STARTING, STOPPED }

/**
 * Stato di una sessione multimediale, senza API Android. [state] è un `PlaybackState.STATE_*`;
 * [updatedAtMs] è `PlaybackState.lastPositionUpdateTime` (elapsedRealtime, 0 = sconosciuto).
 */
data class SessionSnapshot(val pkg: String, val state: Int, val updatedAtMs: Long)

/** Logica pura della fase di riproduzione, testata sulla JVM. */
object PlaybackPhases {
    // Copie di PlaybackState.STATE_* (nessun import android.*).
    const val STATE_NONE = 0
    const val STATE_STOPPED = 1
    const val STATE_PAUSED = 2
    const val STATE_PLAYING = 3
    const val STATE_FAST_FORWARDING = 4
    const val STATE_REWINDING = 5
    const val STATE_BUFFERING = 6
    const val STATE_ERROR = 7
    const val STATE_CONNECTING = 8
    const val STATE_SKIPPING_TO_PREVIOUS = 9
    const val STATE_SKIPPING_TO_NEXT = 10
    const val STATE_SKIPPING_TO_QUEUE_ITEM = 11

    /** Oltre questo tempo dall'ultimo aggiornamento una sessione «che parte» è bloccata: conta come ferma. */
    const val STARTING_FRESH_MS = 30_000L

    private val STARTING_STATES = setOf(
        STATE_FAST_FORWARDING, STATE_REWINDING, STATE_BUFFERING, STATE_CONNECTING,
        STATE_SKIPPING_TO_PREVIOUS, STATE_SKIPPING_TO_NEXT, STATE_SKIPPING_TO_QUEUE_ITEM,
    )

    fun fromState(state: Int): PlaybackPhase = when (state) {
        STATE_PLAYING -> PlaybackPhase.PLAYING
        in STARTING_STATES -> PlaybackPhase.STARTING
        else -> PlaybackPhase.STOPPED
    }

    /**
     * Flusso audio attivo o una sessione che suona (anche Cast/Connect) → PLAYING; altrimenti una
     * sessione che parte aggiornata da non più di [STARTING_FRESH_MS] (un istante nel futuro conta
     * come recente) → STARTING; altrimenti STOPPED.
     */
    fun of(streamActive: Boolean, sessions: List<SessionSnapshot>, nowMs: Long): PlaybackPhase {
        if (streamActive || sessions.any { fromState(it.state) == PlaybackPhase.PLAYING }) return PlaybackPhase.PLAYING
        val starting = sessions.any { isFreshStarting(it, nowMs) }
        return if (starting) PlaybackPhase.STARTING else PlaybackPhase.STOPPED
    }

    /** true se a stare partendo (sessione recente) è proprio [pkg]: solo per i testi di stato. */
    fun isStartingFor(pkg: String, sessions: List<SessionSnapshot>, nowMs: Long): Boolean =
        sessions.any { it.pkg == pkg && isFreshStarting(it, nowMs) }

    private fun isFreshStarting(s: SessionSnapshot, nowMs: Long): Boolean =
        fromState(s.state) == PlaybackPhase.STARTING && s.updatedAtMs > 0 && nowMs - s.updatedAtMs <= STARTING_FRESH_MS
}
