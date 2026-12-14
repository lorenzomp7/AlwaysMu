package com.alwaysmu.app

/** Cosa mostrare in attesa di un'uscita o con il dispositivo disattivato (Piano N° 18). */
enum class WaitStatus { SAVING, HOLD_AFTER_NOISY, DEVICE_OFF }

/**
 * Quando tenere il wake lock parziale (logica pura, testata sulla JVM).
 * In attesa di un'uscita, con il dispositivo attivo disattivato (Piano N° 10), con la pausa
 * «fino alla connessione» o in attesa di risposta a «chiedi alla connessione» / dopo un «Non
 * ora» (Piano N° 25, [askHold]) il telefono può dormire: lo risveglia l'evento di sistema
 * (collegamento di cuffie o auto, ingresso in modalità auto, risposta o scollegamento).
 * Nelle ore di silenzio (Piano N° 16, [quietHold]) rilascia allo stesso modo, salvo lavoro
 * in corso: risveglia l'allarme di fine fascia. Con la pausa a tempo e il suo allarme di
 * fine pausa armato (Piano N° 18, [timedSnoozeHold]) rilascia allo stesso modo: risveglia
 * l'allarme alla scadenza, senza wake lock né controlli periodici.
 */
object WakePolicy {
    /**
     * Stato per una decisione che non permette di avviare (null = ammessa). In attesa di
     * un'uscita il telefono non resta sveglio ([shouldHold]): lo stato lo dice, «Risparmio».
     */
    fun waitStatus(decision: OutputDecision): WaitStatus? = when (decision) {
        OutputDecision.ALLOW -> null
        OutputDecision.WAIT_FOR_OUTPUT -> WaitStatus.SAVING
        OutputDecision.HOLD_AFTER_NOISY -> WaitStatus.HOLD_AFTER_NOISY
        OutputDecision.DEVICE_OFF -> WaitStatus.DEVICE_OFF
    }

    /**
     * [busy]: tentativo in corso, sorveglianza dopo una perdita, conferma di pausa in attesa, chiamata.
     * [timedSnoozeHold] lo passa il servizio solo con pausa a tempo attiva, allarme armato
     * alla sua scadenza e nessuna eccezione periodica (tetto al volume attivo sul
     * dispositivo, Piano N° 29: lì i controlli restano e il wake lock li fa scattare;
     * la chiamata è già [busy]). Senza allarme armato la pausa a tempo lo tiene come prima.
     */
    fun shouldHold(
        keepAwake: Boolean, busy: Boolean, reconnectSnooze: Boolean, decision: OutputDecision,
        askHold: Boolean = false,
        quietHold: Boolean = false,
        timedSnoozeHold: Boolean = false,
    ): Boolean = when {
        !keepAwake -> false
        busy -> true
        quietHold -> false
        reconnectSnooze || askHold || timedSnoozeHold -> false
        decision == OutputDecision.WAIT_FOR_OUTPUT || decision == OutputDecision.DEVICE_OFF -> false
        else -> true
    }
}
