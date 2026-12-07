package com.alwaysmu.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quando tenere il wake lock parziale (decisione C). */
class WakePolicyTest {

    private val all = OutputDecision.values().toList()

    @Test
    fun `opzione spenta o servizio fermo mai`() {
        for (busy in listOf(true, false)) for (reconnect in listOf(true, false)) for (d in all) {
            assertFalse("$busy $reconnect $d", WakePolicy.shouldHold(false, busy, reconnect, d))
        }
    }

    @Test
    fun `lavoro in corso tiene anche in attesa dell'uscita o con la pausa fino alla connessione`() {
        for (reconnect in listOf(true, false)) for (d in all) {
            assertTrue("$reconnect $d", WakePolicy.shouldHold(true, true, reconnect, d))
        }
    }

    @Test
    fun `pausa fino alla connessione rilascia`() {
        for (d in all) assertFalse("$d", WakePolicy.shouldHold(true, false, true, d))
    }

    @Test
    fun `in attesa dell'uscita rilascia`() {
        assertFalse(WakePolicy.shouldHold(true, false, false, OutputDecision.WAIT_FOR_OUTPUT))
    }

    @Test
    fun `dispositivo disattivato rilascia`() {
        // Piano N° 10: come l'attesa di un'uscita, lo risveglia l'evento di sistema (connessione o cambio).
        assertFalse(WakePolicy.shouldHold(true, false, false, OutputDecision.DEVICE_OFF))
        assertTrue(WakePolicy.shouldHold(true, true, false, OutputDecision.DEVICE_OFF))
    }

    @Test
    fun `uscita ammessa o attesa dopo lo scollegamento tiene`() {
        assertTrue(WakePolicy.shouldHold(true, false, false, OutputDecision.ALLOW))
        assertTrue(WakePolicy.shouldHold(true, false, false, OutputDecision.HOLD_AFTER_NOISY))
    }
}
