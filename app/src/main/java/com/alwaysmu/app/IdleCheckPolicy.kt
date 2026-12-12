package com.alwaysmu.app

/** Decide se lasciare programmato il prossimo controllo quando il servizio è inattivo. */
object IdleCheckPolicy {
    const val WAIT_POLL_INTERVAL_MS = 60_000L

    /**
     * La pausa a tempo mantiene il ritmo di [SnoozePolicy.nextCheckDelayMs] (ogni intervallo, l'ultimo
     * alla scadenza); l'attesa di uscita usa un
     * controllo lento perché il routing può cambiare senza eventi di aggiunta o rimozione.
     * La pausa fino alla connessione aspetta l'evento di sistema. In attesa di risposta a
     * «chiedi alla connessione» o dopo un «Non ora» (Piano N° 25, [askHold]) nessun controllo
     * periodico: risvegliano la risposta, lo scollegamento o la scadenza della domanda. Sotto
     * API 31 la chiamata richiede controlli periodici perché manca il listener del modo audio.
     * Nelle ore di silenzio ([quietHold], Piano N° 16) nessun controllo periodico, con
     * priorità massima anche su pausa a tempo e chiamata: risveglia l'allarme di fine fascia
     * (o un evento di sistema, che ricontrolla senza avviare nulla).
     */
    fun nextCheckDelayMs(
        decision: OutputDecision,
        snoozedUntilReconnect: Boolean,
        timedSnoozeActive: Boolean,
        callRequiresPolling: Boolean,
        plannedDelayMs: Long,
        askHold: Boolean = false,
        quietHold: Boolean = false,
    ): Long? = when {
        quietHold -> null
        snoozedUntilReconnect || askHold -> null
        callRequiresPolling || timedSnoozeActive -> plannedDelayMs
        decision == OutputDecision.WAIT_FOR_OUTPUT || decision == OutputDecision.DEVICE_OFF ->
            maxOf(plannedDelayMs, WAIT_POLL_INTERVAL_MS)
        else -> plannedDelayMs
    }
}
