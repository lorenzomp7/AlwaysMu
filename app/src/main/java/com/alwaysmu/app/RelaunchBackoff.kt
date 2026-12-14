package com.alwaysmu.app

/**
 * Attesa persistente tra due aperture dell'app scelta. Mai una nuova apertura prima di
 * [MIN_GAP_MS] dalla precedente, anche con 0 fallimenti (come la 1.0.13): così un tentativo che
 * finisce in caricamento o annullato dopo un'apertura non fa riaprire l'app a ogni controllo.
 * Sopra questo minimo, il backoff crescente dopo le aperture senza musica (1, 2, 5, 15, 30 min).
 * Si azzera solo con un tentativo riuscito, quando suona l'app scelta o a una connessione vera.
 * Con l'app scelta in errore (Piano N° 41) le riprove senza aperture usano gli stessi fallimenti, senza [MIN_GAP_MS].
 */
object RelaunchBackoff {
    data class State(
        val consecutiveFailures: Int = 0,
        val lastAttemptAtMs: Long = 0L,
        val noticeSent: Boolean = false,
        /**
         * Attesa per la rete (Piano N° 26), ora reale di fine; 0 = nessuna. Separata dal backoff:
         * non tocca contatore, ultima apertura e notifica dei fallimenti.
         */
        val offlineUntilMs: Long = 0L,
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
        (state.lastAttemptAtMs <= 0L || nowMs < state.lastAttemptAtMs ||
            nowMs - state.lastAttemptAtMs >= delayMs(state.consecutiveFailures)) &&
            offlineRemainingMs(state, nowMs) == 0L

    fun remainingMs(state: State, nowMs: Long): Long {
        val backoff = if (state.lastAttemptAtMs <= 0L || nowMs < state.lastAttemptAtMs) 0L
        else (delayMs(state.consecutiveFailures) - (nowMs - state.lastAttemptAtMs)).coerceAtLeast(0L)
        return maxOf(backoff, offlineRemainingMs(state, nowMs))
    }

    /** Attesa per la rete dopo un fallimento senza Internet (Piano N° 26). */
    const val OFFLINE_WAIT_MS = 30 * 60_000L

    /**
     * Resto dell'attesa per la rete; 0 se nessuna, scaduta o se l'orologio è tornato indietro
     * (fine più lontana di [OFFLINE_WAIT_MS] da adesso).
     */
    fun offlineRemainingMs(state: State, nowMs: Long): Long {
        val left = state.offlineUntilMs - nowMs
        return if (state.offlineUntilMs <= 0L || left <= 0L || left > OFFLINE_WAIT_MS) 0L else left
    }

    /**
     * true se un tentativo fallito senza Internet ha messo l'attesa per la rete e nessuno l'ha
     * tolta (rete tornata, connessione, musica vista): vale anche con i 30 min già scaduti.
     */
    fun offlineWaitSet(state: State): Boolean = state.offlineUntilMs > 0L

    /**
     * Rete ancora assente a fine attesa: l'attesa riparte da [nowMs] (come [onOfflineFailure]),
     * così [canLaunch] resta bloccato; viva e non scaduta resta com'è. Un orologio tornato
     * indietro (fine oltre [OFFLINE_WAIT_MS]) conta come scaduta e si rinnova.
     */
    fun renewedOfflineWait(state: State, nowMs: Long): State =
        if (offlineWaitSet(state) && offlineRemainingMs(state, nowMs) == 0L) onOfflineFailure(state, nowMs) else state

    fun onLaunch(state: State, nowMs: Long): State = state.copy(lastAttemptAtMs = nowMs)

    fun onConnection(): State = State()

    fun onAttemptFinished(state: State, result: AttemptResult, launches: Int): Update {
        if (result == AttemptResult.PLAYING) return Update(State())
        if (result != AttemptResult.NO_MUSIC || launches <= 0) return Update(state)

        val failures = (state.consecutiveFailures + 1).coerceAtMost(MAX_FAILURES)
        val notify = failures == MAX_FAILURES && !state.noticeSent
        return Update(state.copy(consecutiveFailures = failures), notify)
    }

    /** Riprova con l'app scelta in STATE_ERROR, o tentativo finito nell'errore (Piano N° 41): conta come fallimento del punto 20 anche senza aperture; ora dell'ultimo tentativo = nowMs. */
    fun onSessionErrorTry(state: State, nowMs: Long): State =
        state.copy(consecutiveFailures = (state.consecutiveFailures + 1).coerceAtMost(MAX_FAILURES), lastAttemptAtMs = nowMs)

    /** Attesa prima della prossima riprova durante l'errore: 1, 2, 5, 15, 30 min dall'ultimo tentativo, senza [MIN_GAP_MS]; 0 se mai tentato, scaduta o orologio indietro. */
    fun sessionErrorRemainingMs(state: State, nowMs: Long): Long =
        if (state.lastAttemptAtMs <= 0L || nowMs < state.lastAttemptAtMs) 0L
        else (backoffMs(state.consecutiveFailures) - (nowMs - state.lastAttemptAtMs)).coerceAtLeast(0L)

    fun onNoticeSent(state: State): State = state.copy(noticeSent = true)

    /**
     * Tentativo fallito senza Internet (Piano N° 26): subito l'attesa lunga (30 min, come
     * l'ultimo gradino del punto 20) dall'ora [nowMs], in un campo a parte: contatore, ultima
     * apertura e notifica dei fallimenti non cambiano (non è un guasto dell'app).
     */
    fun onOfflineFailure(state: State, nowMs: Long): State =
        state.copy(offlineUntilMs = nowMs + OFFLINE_WAIT_MS)

    /**
     * Rete tornata (Piano N° 26): si toglie SOLO l'attesa per la rete. Il minimo di [MIN_GAP_MS]
     * dall'ultima apertura e i fallimenti veri restano, così una rete che va e viene non fa
     * riaprire l'app di continuo.
     */
    fun onNetworkOnline(state: State): State = state.copy(offlineUntilMs = 0L)

    /**
     * Musica vista suonare fuori da un tentativo: azzera il backoff solo se suona l'app scelta.
     * Un video, un vocale o un'app sconosciuta (nello standard spesso nessun pacchetto) no.
     */
    fun resetsOnMusicSeen(playingPackage: String?, selectedPackage: String?): Boolean =
        !playingPackage.isNullOrBlank() && playingPackage == selectedPackage
}
