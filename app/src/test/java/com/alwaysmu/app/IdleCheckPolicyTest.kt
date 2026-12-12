package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IdleCheckPolicyTest {

    @Test
    fun `attesa di uscita o dispositivo spento usa un controllo lento`() {
        for (decision in listOf(OutputDecision.WAIT_FOR_OUTPUT, OutputDecision.DEVICE_OFF)) {
            assertEquals(
                IdleCheckPolicy.WAIT_POLL_INTERVAL_MS,
                IdleCheckPolicy.nextCheckDelayMs(decision, false, false, false, 30_000L),
            )
        }
    }

    @Test
    fun `pausa fino alla connessione non programma controlli periodici`() {
        assertNull(IdleCheckPolicy.nextCheckDelayMs(OutputDecision.ALLOW, true, false, false, 30_000L))
        assertNull(IdleCheckPolicy.nextCheckDelayMs(OutputDecision.WAIT_FOR_OUTPUT, true, false, true, 30_000L))
    }

    @Test
    fun `pausa a tempo mantiene il singolo controllo alla scadenza`() {
        assertEquals(
            300_000L,
            IdleCheckPolicy.nextCheckDelayMs(OutputDecision.WAIT_FOR_OUTPUT, false, true, false, 300_000L),
        )
    }

    @Test
    fun `chiamata senza listener mantiene il controllo necessario a rilevarne la fine`() {
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(OutputDecision.WAIT_FOR_OUTPUT, false, false, true, 30_000L),
        )
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(OutputDecision.DEVICE_OFF, false, false, true, 30_000L),
        )
    }

    @Test
    fun `uscita ammessa e attesa dopo noisy continuano a essere controllate`() {
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(OutputDecision.ALLOW, false, false, false, 30_000L),
        )
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(OutputDecision.HOLD_AFTER_NOISY, false, false, false, 30_000L),
        )
    }

    @Test
    fun `controllo lento non accorcia l'intervallo scelto dall'utente`() {
        assertEquals(
            120_000L,
            IdleCheckPolicy.nextCheckDelayMs(OutputDecision.WAIT_FOR_OUTPUT, false, false, false, 120_000L),
        )
    }
    @Test
    fun `attesa risposta o non ora nessun controllo periodico`() {
        // Piano N° 25: risvegliano risposta, scollegamento o scadenza della domanda, anche
        // con pausa a tempo o chiamata senza listener in corso.
        for (d in OutputDecision.values()) {
            assertNull("$d", IdleCheckPolicy.nextCheckDelayMs(d, false, false, false, 30_000L, askHold = true))
            assertNull("$d timed", IdleCheckPolicy.nextCheckDelayMs(d, false, true, false, 30_000L, askHold = true))
            assertNull("$d call", IdleCheckPolicy.nextCheckDelayMs(d, false, false, true, 30_000L, askHold = true))
        }
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(OutputDecision.ALLOW, false, false, false, 30_000L, askHold = false),
        )
    }

    @Test
    fun `ore di silenzio nessun controllo periodico priorita massima`() {
        // Piano N° 16: anche con pausa a tempo, chiamata senza listener o attesa risposta.
        for (d in OutputDecision.values()) {
            assertNull("$d", IdleCheckPolicy.nextCheckDelayMs(d, false, false, false, 30_000L, quietHold = true))
            assertNull("$d timed", IdleCheckPolicy.nextCheckDelayMs(d, false, true, false, 30_000L, quietHold = true))
            assertNull("$d call", IdleCheckPolicy.nextCheckDelayMs(d, false, false, true, 30_000L, quietHold = true))
            assertNull("$d ask", IdleCheckPolicy.nextCheckDelayMs(d, false, false, false, 30_000L, askHold = true, quietHold = true))
        }
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(OutputDecision.ALLOW, false, false, false, 30_000L, quietHold = false),
        )
    }
}
