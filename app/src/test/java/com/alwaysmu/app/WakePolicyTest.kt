package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    @Test
    fun `attesa risposta o non ora rilascia, lavoro in corso tiene`() {
        // Piano N° 25: in attesa di risposta o dopo un «Non ora» il telefono può dormire;
        // risvegliano risposta, scollegamento o scadenza. Come la pausa fino alla connessione,
        // un lavoro in corso (tentativo, chiamata) tiene il wake lock.
        for (d in all) {
            assertFalse("$d", WakePolicy.shouldHold(true, false, false, d, askHold = true))
            assertTrue("$d busy", WakePolicy.shouldHold(true, true, false, d, askHold = true))
        }
        assertTrue(WakePolicy.shouldHold(true, false, false, OutputDecision.ALLOW, askHold = false))
    }

    @Test
    fun `pausa a tempo con allarme armato rilascia salvo lavoro in corso`() {
        // Piano N° 18: risveglia l'allarme di fine pausa; un lavoro in corso
        // (tentativo, conferma di pausa, chiamata) tiene il wake lock.
        for (d in all) {
            assertFalse("$d", WakePolicy.shouldHold(true, false, false, d, timedSnoozeHold = true))
            assertTrue("$d busy", WakePolicy.shouldHold(true, true, false, d, timedSnoozeHold = true))
            assertFalse("$d spento", WakePolicy.shouldHold(false, true, false, d, timedSnoozeHold = true))
        }
        // Senza allarme armato (default) la pausa a tempo tiene come prima su
        // uscita ammessa: mai dormire senza un risveglio programmato. Col tetto al
        // volume attivo il servizio non passa timedSnoozeHold e tiene allo stesso modo.
        assertTrue(WakePolicy.shouldHold(true, false, false, OutputDecision.ALLOW, timedSnoozeHold = false))
        assertTrue(WakePolicy.shouldHold(true, false, false, OutputDecision.ALLOW))
    }

    @Test
    fun `ore di silenzio rilascia salvo lavoro in corso`() {
        // Piano N° 16: nella fascia il telefono dorme, risveglia l'allarme di fine fascia.
        for (d in all) {
            assertFalse("$d", WakePolicy.shouldHold(true, false, false, d, quietHold = true))
            assertTrue("$d busy", WakePolicy.shouldHold(true, true, false, d, quietHold = true))
        }
        assertTrue(WakePolicy.shouldHold(true, false, false, OutputDecision.ALLOW, quietHold = false))
    }

    @Test
    fun `waitStatus - un testo per ogni decisione, solo l'attesa d'uscita e il risparmio`() {
        // Piano N° 18: «Risparmio: in attesa di un dispositivo» solo in attesa di un'uscita.
        assertNull(WakePolicy.waitStatus(OutputDecision.ALLOW))
        assertEquals(WaitStatus.SAVING, WakePolicy.waitStatus(OutputDecision.WAIT_FOR_OUTPUT))
        assertEquals(WaitStatus.HOLD_AFTER_NOISY, WakePolicy.waitStatus(OutputDecision.HOLD_AFTER_NOISY))
        assertEquals(WaitStatus.DEVICE_OFF, WakePolicy.waitStatus(OutputDecision.DEVICE_OFF))
        assertEquals(all.size, all.map { WakePolicy.waitStatus(it) }.toSet().size)
    }

    @Test
    fun `risparmio - mai wake lock senza lavoro in corso, su tutte le combinazioni`() {
        val flags = listOf(true, false)
        for (d in all) if (WakePolicy.waitStatus(d) == WaitStatus.SAVING) {
            for (keep in flags) for (reconnect in flags) for (ask in flags) for (quiet in flags) for (timed in flags) {
                assertFalse(
                    "$d $keep $reconnect $ask $quiet $timed",
                    WakePolicy.shouldHold(keep, false, reconnect, d, ask, quiet, timed),
                )
            }
        }
    }
}
