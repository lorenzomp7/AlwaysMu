package com.alwaysmu.app

/** Stato della sessione seguita tradotto per il rilevatore di pausa. */
enum class SessionPauseEvent { PLAYING, PAUSED, RESET, IGNORE }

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

    /**
     * Nuovo stato della riproduzione; true se è appena avvenuta una pausa dell'utente.
     * [quick]: la musica l'ha avviata AlwaysMu con un comando da al massimo 15 s
     * ([PauseArming.quickPause]): la fermata conta anche prima di [MIN_PLAY_MS].
     */
    fun onPoll(isPlaying: Boolean, outputConnected: Boolean, inCall: Boolean, nowMs: Long, quick: Boolean = false): Boolean {
        if (!outputConnected) {
            reset()
            return false
        }
        val playedMs = if (wasPlaying) nowMs - playingSinceMs else 0L
        val result = isUserPause(wasPlaying, isPlaying, hasPlayed, playedMs, true, inCall, quick)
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
        const val STATE_NONE = 0
        const val STATE_STOPPED = 1
        const val STATE_PAUSED = 2
        const val STATE_PLAYING = 3
        const val STATE_ERROR = 7

        /** Una fermata conta solo dopo 5 s di musica continua (non la fine di un vocale o di un video). */
        const val MIN_PLAY_MS = 5_000L

        fun isUserPause(
            wasPlaying: Boolean, isPlaying: Boolean, hasPlayed: Boolean, playedMs: Long,
            outputConnected: Boolean, inCall: Boolean, quick: Boolean = false,
        ): Boolean = hasPlayed && wasPlaying && !isPlaying && (playedMs >= MIN_PLAY_MS || quick) &&
            outputConnected && !inCall

        /**
         * Fase della riproduzione → suona (true) / ferma (false); sta partendo → null (neutro):
         * un caricamento mai partito che poi si ferma non è una pausa dell'utente (Piano N° 5).
         */
        fun phaseSignal(phase: PlaybackPhase): Boolean? = when (phase) {
            PlaybackPhase.PLAYING -> true
            PlaybackPhase.STOPPED -> false
            PlaybackPhase.STARTING -> null
        }

        /**
         * Stato della sessione seguita (versione completa): PLAYING e PAUSED passano al rilevatore;
         * STOPPED, NONE ed ERROR (es. errore di rete) azzerano e non sono mai una pausa dell'utente;
         * BUFFERING, CONNECTING, SKIPPING e simili si ignorano.
         */
        fun sessionEvent(state: Int): SessionPauseEvent = when (state) {
            STATE_PLAYING -> SessionPauseEvent.PLAYING
            STATE_PAUSED -> SessionPauseEvent.PAUSED
            STATE_NONE, STATE_STOPPED, STATE_ERROR -> SessionPauseEvent.RESET
            else -> SessionPauseEvent.IGNORE
        }
    }
}

/**
 * Il flusso audio può segnalare una pausa dell'utente solo dopo un avvio di AlwaysMu (decisioni A e B,
 * logica pura): così la fine di un vocale o di un video di un'altra app, o la musica avviata a mano,
 * non mettono la pausa automatica. Armato quando un tentativo con almeno un comando finisce con la
 * musica che suona (o quando la musica parte entro [PENDING_MS] da un tentativo finito in caricamento);
 * o quando riparte da sola appena dopo una connessione (finestra di tolleranza, almeno 10 s, più 5 s); disarmato a una perdita d'uscita, a una
 * connessione e alla scadenza della pausa a tempo con la musica ferma.
 * Gli istanti sono `SystemClock.elapsedRealtime()`.
 */
class PauseArming {
    var armed = false
        private set
    /** Avvio con un comando di AlwaysMu (0 = nessuno o regola rapida già usata). */
    var commandStartAtMs = 0L
        private set
    /** Tentativo con un comando finito con la musica ancora in caricamento (0 = nessuno). */
    var pendingSinceMs = 0L
        private set

    fun onStartedByCommand(nowMs: Long) {
        armed = true
        commandStartAtMs = nowMs
        pendingSinceMs = 0L
    }

    fun onStillStartingAfterCommand(nowMs: Long) {
        pendingSinceMs = nowMs
    }

    /**
     * Musica vista suonare: true (e si arma, regola rapida da adesso) se segue entro [PENDING_MS]
     * un tentativo finito in caricamento dopo un comando; il tentativo in sospeso si consuma.
     */
    fun onPlayingSeen(nowMs: Long): Boolean {
        val pending = pendingSinceMs
        if (pending <= 0L) return false
        pendingSinceMs = 0L
        if (nowMs < pending || nowMs - pending > PENDING_MS) return false
        armed = true
        commandStartAtMs = nowMs
        return true
    }

    /** Musica vista fermarsi: la regola rapida vale una volta sola. */
    fun onStopSeen() {
        commandStartAtMs = 0L
    }

    /**
     * Musica ripartita da sola dopo una connessione (prima nota SELF, es. Spotify o YouTube Music che
     * riprendono alle cuffie): arma solo entro [selfResumeWindowMs] dalla connessione ([graceMs] = finestra
     * di tolleranza effettiva), così un vocale o un video aperto dopo non arma. Nessuna regola rapida
     * (non c'è un comando di AlwaysMu): [commandStartAtMs] e il caricamento in sospeso restano.
     */
    fun onSelfResumeAfterConnect(connectedAtMs: Long, nowMs: Long, graceMs: Long): Boolean {
        if (connectedAtMs <= 0L || nowMs < connectedAtMs) return false
        if (nowMs - connectedAtMs > selfResumeWindowMs(graceMs)) return false
        armed = true
        return true
    }

    fun disarm() {
        armed = false
        commandStartAtMs = 0L
        pendingSinceMs = 0L
    }

    companion object {
        /** Una fermata entro 15 s dall'avvio con un comando è una pausa dell'utente anche sotto i 5 s di musica. */
        const val QUICK_PAUSE_MS = 15_000L
        const val PENDING_MS = StartupVerify.RECHECK_AFTER_STARTING_MS
        /** Margine oltre la finestra di tolleranza per la ripartenza da sola dopo la connessione. */
        const val SELF_RESUME_MARGIN_MS = 5_000L
        /** Finestra minima considerata per la ripartenza da sola (come per le app che riprendono da sole). */
        const val SELF_RESUME_MIN_GRACE_MS = ConnectGrace.SELF_RESUME_MIN_GRACE_S * 1000L

        /** Ultimo istante (ms dalla connessione) in cui una ripartenza da sola arma: max(finestra, 10 s) + 5 s. */
        fun selfResumeWindowMs(graceMs: Long): Long = maxOf(graceMs, SELF_RESUME_MIN_GRACE_MS) + SELF_RESUME_MARGIN_MS

        /** Il flusso decide solo se armato e senza una sessione seguita (che allora decide da sola). */
        fun streamAllowed(hasWatchedSession: Boolean, armed: Boolean): Boolean = armed && !hasWatchedSession

        /**
         * Alla scadenza della pausa a tempo si disarma solo con la musica ferma: se l'utente l'ha
         * ripresa a mano, la sua pausa successiva va ancora riconosciuta.
         */
        fun disarmsAtSnoozeEnd(playingNow: Boolean): Boolean = !playingNow

        fun quickPause(commandStartAtMs: Long, nowMs: Long): Boolean =
            commandStartAtMs > 0 && nowMs >= commandStartAtMs && nowMs - commandStartAtMs <= QUICK_PAUSE_MS
    }
}
