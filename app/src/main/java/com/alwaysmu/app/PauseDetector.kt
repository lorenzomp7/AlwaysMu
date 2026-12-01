package com.alwaysmu.app

/**
 * Riconosce la pausa dell'utente (logica pura, testata sulla JVM): la musica, dopo aver
 * suonato di fila per almeno [MIN_PLAY_MS], passa da «suona» a «ferma» con l'uscita ancora
 * collegata e senza chiamata. Gli istanti sono `SystemClock.elapsedRealtime()`.
 */
class PauseDetector {
    var hasPlayed = false
        private set
    var wasPlaying = false
        private set
    /** Inizio della riproduzione continua in corso o appena finita (0 = nessuna). */
    var playingSinceMs = 0L
        private set

    /** Nuovo stato della riproduzione; true se è appena avvenuta una pausa dell'utente. */
    fun onPoll(isPlaying: Boolean, outputConnected: Boolean, inCall: Boolean, nowMs: Long): Boolean {
        if (!outputConnected) {
            reset()
            return false
        }
        val playedMs = if (wasPlaying) nowMs - playingSinceMs else 0L
        val result = isUserPause(wasPlaying, isPlaying, hasPlayed, playedMs, true, inCall)
        if (isPlaying && !wasPlaying) playingSinceMs = nowMs
        wasPlaying = isPlaying
        if (isPlaying) hasPlayed = true
        return result
    }

    fun reset() {
        hasPlayed = false
        wasPlaying = false
        playingSinceMs = 0L
    }

    companion object {
        /** Costanti `PlaybackState.STATE_*` copiate come Int. */
        const val STATE_PAUSED = 2
        const val STATE_PLAYING = 3

        /** Una fermata conta solo dopo 5 s di musica continua (non la fine di un vocale o di un video). */
        const val MIN_PLAY_MS = 5_000L

        fun isUserPause(
            wasPlaying: Boolean, isPlaying: Boolean, hasPlayed: Boolean, playedMs: Long,
            outputConnected: Boolean, inCall: Boolean,
        ): Boolean = hasPlayed && wasPlaying && !isPlaying && playedMs >= MIN_PLAY_MS && outputConnected && !inCall

        /**
         * Fase della riproduzione → suona (true) / ferma (false); sta partendo → null (neutro):
         * un caricamento mai partito che poi si ferma non è una pausa dell'utente (Piano N° 5).
         */
        fun phaseSignal(phase: PlaybackPhase): Boolean? = when (phase) {
            PlaybackPhase.PLAYING -> true
            PlaybackPhase.STOPPED -> false
            PlaybackPhase.STARTING -> null
        }

        /** Stato della sessione → suona (true) / ferma (false); stati intermedi → null. */
        fun sessionSignal(state: Int): Boolean? = when (state) {
            STATE_PLAYING -> true
            STATE_PAUSED -> false
            else -> null
        }
    }
}
