package com.alwaysmu.app

/**
 * Quando tenere il wake lock parziale (logica pura, testata sulla JVM).
 * In attesa di un'uscita, con il dispositivo attivo disattivato (Piano N° 10) o con la pausa
 * «fino alla connessione» il telefono può dormire: lo risveglia l'evento di sistema (collegamento
 * di cuffie o auto, ingresso in modalità auto).
 */
object WakePolicy {
    /**
     * [busy]: tentativo in corso, sorveglianza dopo una perdita, conferma di pausa in attesa, chiamata.
     * La pausa a tempo lo tiene: la sua fine la segnala solo il Handler, che conta l'uptime.
     */
    fun shouldHold(keepAwake: Boolean, busy: Boolean, reconnectSnooze: Boolean, decision: OutputDecision): Boolean = when {
        !keepAwake -> false
        busy -> true
        reconnectSnooze -> false
        decision == OutputDecision.WAIT_FOR_OUTPUT || decision == OutputDecision.DEVICE_OFF -> false
        else -> true
    }
}
