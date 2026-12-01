package com.alwaysmu.app

/**
 * Dopo una chiamata (Piano N° 36, logica pura): breve attesa per lasciare riprendere il player
 * da solo, poi un controllo subito invece di aspettare un intero intervallo.
 * Gli istanti sono `SystemClock.elapsedRealtime()`.
 */
object AfterCall {
    // Copie di AudioManager.MODE_* (nessun import android.*).
    const val MODE_NORMAL = 0
    const val MODE_RINGTONE = 1
    const val MODE_IN_CALL = 2
    const val MODE_IN_COMMUNICATION = 3
    const val MODE_CALL_SCREENING = 4
    const val MODE_CALL_REDIRECT = 5
    const val MODE_COMMUNICATION_REDIRECT = 6

    /** Attesa dopo la fine della chiamata (come Poweramp, il player può riprendere da solo). */
    const val SETTLE_MS = 4_000L
    /** Controllo durante una chiamata senza listener (sotto Android 12): = Prefs.MIN_INTERVAL_S (test). */
    const val IN_CALL_POLL_MS = 10_000L

    /** Suoneria, chiamata, comunicazione (VoIP), screening e reindirizzamenti. */
    fun isCallMode(mode: Int): Boolean = mode in MODE_RINGTONE..MODE_COMMUNICATION_REDIRECT

    /**
     * Chiamata vista fuori dal controllo periodico (tentativo annullato, cambio di riproduzione)
     * senza listener: prossimo controllo al massimo dopo [IN_CALL_POLL_MS], così la fine si vede presto.
     */
    fun pollDuringCallMs(normalDelayMs: Long): Long = minOf(normalDelayMs, IN_CALL_POLL_MS)

    fun isCallEnd(wasInCall: Boolean, inCall: Boolean): Boolean = wasInCall && !inCall

    /** Millisecondi che restano dell'attesa (0 = nessuna chiamata finita, attesa finita o orologio indietro). */
    fun settleRemainingMs(callEndedAtMs: Long, nowMs: Long): Long {
        if (callEndedAtMs <= 0 || nowMs < callEndedAtMs) return 0L
        return maxOf(0L, SETTLE_MS - (nowMs - callEndedAtMs))
    }

    /**
     * In chiamata senza listener del modo audio → min(intervallo, 10 s); chiamata appena finita
     * → min(intervallo, 4 s); altrimenti l'intervallo.
     */
    fun nextCheckDelayMs(inCall: Boolean, wasInCall: Boolean, intervalMs: Long, hasModeListener: Boolean): Long = when {
        inCall && !hasModeListener -> minOf(intervalMs, IN_CALL_POLL_MS)
        // Oggi non raggiungibile dal servizio: alla fine della chiamata holdAfterCall programma già
        // il controllo dopo 4 s e ritorna prima. Resta come rete di sicurezza se holdAfterCall cambia.
        !inCall && wasInCall -> minOf(intervalMs, SETTLE_MS)
        else -> intervalMs
    }
}
