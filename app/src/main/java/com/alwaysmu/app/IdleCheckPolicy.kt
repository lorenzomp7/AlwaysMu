package com.alwaysmu.app

/** Decide se lasciare programmato il prossimo controllo quando il servizio è inattivo. */
object IdleCheckPolicy {
    const val WAIT_POLL_INTERVAL_MS = 60_000L

    /**
     * Con la pausa a tempo e l'allarme di fine pausa armato ([timedSnoozeAlarmArmed],
     * Piano N° 18) nessun controllo periodico: risveglia l'allarme alla scadenza.
     * Due eccezioni restano periodiche alla cadenza pianificata ([plannedDelayMs],
     * ogni intervallo con l'ultimo controllo alla scadenza, come prima):
     * [capPollNeeded], tetto al volume (Piano N° 29) attivo sul dispositivo attivo,
     * così un volume alzato a mano sopra il tetto si abbassa anche in pausa; e
     * [callRequiresPolling], chiamata sotto Android 12 senza listener del modo audio,
     * per vederne la fine. Senza allarme armato la pausa a tempo segue la cadenza
     * pianificata come prima (mai dormire senza un risveglio programmato).
     * L'attesa di uscita usa un controllo lento perché il routing può cambiare senza
     * eventi di aggiunta o rimozione. La pausa fino alla connessione aspetta l'evento
     * di sistema. In attesa di risposta a «chiedi alla connessione» o dopo un «Non
     * ora» (Piano N° 25, [askHold]) nessun controllo periodico: risvegliano la
     * risposta o lo scollegamento. Nelle ore di silenzio
     * ([quietHold], Piano N° 16) nessun controllo periodico, con priorità massima
     * anche su pausa a tempo, tetto al volume e chiamata: risveglia l'allarme di
     * fine fascia (o un evento di sistema, che ricontrolla senza avviare nulla); il
     * tetto lì si applica solo ai controlli innescati da eventi, come prima.
     * Con la sessione seguita che suona ([watchedSessionPlaying], Piano N° 15) il controllo
     * ordinario si allunga di [SessionCheckPolicy.PLAYING_INTERVAL_FACTOR] volte: nessun effetto
     * sugli altri rami.
     */
    fun nextCheckDelayMs(
        decision: OutputDecision,
        snoozedUntilReconnect: Boolean,
        timedSnoozeActive: Boolean,
        callRequiresPolling: Boolean,
        plannedDelayMs: Long,
        askHold: Boolean = false,
        quietHold: Boolean = false,
        timedSnoozeAlarmArmed: Boolean = false,
        capPollNeeded: Boolean = false,
        watchedSessionPlaying: Boolean = false,
    ): Long? = when {
        quietHold -> null
        snoozedUntilReconnect || askHold -> null
        // Eccezioni periodiche in pausa a tempo (e la chiamata anche senza pausa):
        // cadenza pianificata, mai il controllo lento dell'attesa di uscita.
        callRequiresPolling -> plannedDelayMs
        timedSnoozeActive && capPollNeeded -> plannedDelayMs
        timedSnoozeActive && timedSnoozeAlarmArmed -> null
        timedSnoozeActive -> plannedDelayMs
        decision == OutputDecision.WAIT_FOR_OUTPUT || decision == OutputDecision.DEVICE_OFF ->
            maxOf(plannedDelayMs, WAIT_POLL_INTERVAL_MS)
        watchedSessionPlaying -> plannedDelayMs * SessionCheckPolicy.PLAYING_INTERVAL_FACTOR
        else -> plannedDelayMs
    }
}
