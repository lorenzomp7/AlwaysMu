package com.alwaysmu.app

/**
 * Quando tenere il wake lock parziale (logica pura, testata sulla JVM).
 * In attesa di un'uscita, con il dispositivo attivo disattivato (Piano N° 10), con la pausa
 * «fino alla connessione» o in attesa di risposta a «chiedi alla connessione» / dopo un «Non
 * ora» (Piano N° 25, [askHold]) il telefono può dormire: lo risveglia l'evento di sistema
 * (collegamento di cuffie o auto, ingresso in modalità auto, risposta o scollegamento).
 * Nelle ore di silenzio (Piano N° 16, [quietHold]) rilascia allo stesso modo, salvo lavoro
 * in corso: risveglia l'allarme di fine fascia.
 */
object WakePolicy {
    /**
     * [busy]: tentativo in corso, sorveglianza dopo una perdita, conferma di pausa in attesa, chiamata.
     * La pausa a tempo lo tiene: la sua fine la segnala solo il Handler, che conta l'uptime.
     */
    fun shouldHold(
        keepAwake: Boolean, busy: Boolean, reconnectSnooze: Boolean, decision: OutputDecision,
        askHold: Boolean = false,
        quietHold: Boolean = false,
    ): Boolean = when {
        !keepAwake -> false
        busy -> true
        quietHold -> false
        reconnectSnooze || askHold -> false
        decision == OutputDecision.WAIT_FOR_OUTPUT || decision == OutputDecision.DEVICE_OFF -> false
        else -> true
    }
}
