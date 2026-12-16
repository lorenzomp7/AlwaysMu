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
    fun `pausa a tempo senza allarme armato mantiene la cadenza pianificata`() {
        // Mai dormire senza un risveglio programmato: senza allarme armato (default)
        // la pausa a tempo segue la cadenza pianificata come prima del Piano N° 18.
        assertEquals(
            300_000L,
            IdleCheckPolicy.nextCheckDelayMs(OutputDecision.WAIT_FOR_OUTPUT, false, true, false, 300_000L),
        )
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(
                OutputDecision.ALLOW, false, true, false, 30_000L, timedSnoozeAlarmArmed = false,
            ),
        )
    }

    @Test
    fun `pausa a tempo con allarme armato nessun controllo periodico`() {
        // Piano N° 18: risveglia l'allarme alla scadenza, qualunque sia l'uscita.
        for (d in OutputDecision.values()) {
            assertNull(
                "$d",
                IdleCheckPolicy.nextCheckDelayMs(d, false, true, false, 30_000L, timedSnoozeAlarmArmed = true),
            )
        }
    }

    @Test
    fun `tetto al volume attivo resta periodico in pausa a tempo`() {
        // Piano N° 29 in pausa: cadenza pianificata attuale (ogni intervallo, ultimo
        // alla scadenza), anche con l'allarme armato e anche in attesa di uscita
        // (il servizio passa capPollNeeded solo con uscita ammessa, ma l'eccezione
        // vince comunque sul controllo lento).
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(
                OutputDecision.ALLOW, false, true, false, 30_000L,
                timedSnoozeAlarmArmed = true, capPollNeeded = true,
            ),
        )
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(
                OutputDecision.WAIT_FOR_OUTPUT, false, true, false, 30_000L,
                timedSnoozeAlarmArmed = true, capPollNeeded = true,
            ),
        )
        // Senza allarme armato il tetto non cambia la cadenza già pianificata.
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(
                OutputDecision.ALLOW, false, true, false, 30_000L, capPollNeeded = true,
            ),
        )
    }

    @Test
    fun `chiamata sotto android 12 resta periodica in pausa a tempo`() {
        // Senza listener del modo audio la fine della chiamata si vede solo
        // controllando: eccezione anche con l'allarme armato e col tetto attivo.
        assertEquals(
            5_000L,
            IdleCheckPolicy.nextCheckDelayMs(
                OutputDecision.ALLOW, false, true, true, 5_000L, timedSnoozeAlarmArmed = true,
            ),
        )
        assertEquals(
            5_000L,
            IdleCheckPolicy.nextCheckDelayMs(
                OutputDecision.ALLOW, false, true, true, 5_000L,
                timedSnoozeAlarmArmed = true, capPollNeeded = true,
            ),
        )
    }

    @Test
    fun `allarme armato senza pausa a tempo non ferma i controlli normali`() {
        // Allarme residuo o già consegnato con pausa scaduta/tolta: cadenza normale,
        // controllo lento in attesa di uscita, anche col flag del tetto acceso.
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(
                OutputDecision.ALLOW, false, false, false, 30_000L, timedSnoozeAlarmArmed = true,
            ),
        )
        assertEquals(
            IdleCheckPolicy.WAIT_POLL_INTERVAL_MS,
            IdleCheckPolicy.nextCheckDelayMs(
                OutputDecision.WAIT_FOR_OUTPUT, false, false, false, 30_000L,
                timedSnoozeAlarmArmed = true, capPollNeeded = true,
            ),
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
            // «Chiedi» vince anche sulle eccezioni periodiche della pausa a tempo.
            assertNull(
                "$d cap",
                IdleCheckPolicy.nextCheckDelayMs(
                    d, false, true, true, 30_000L, askHold = true,
                    timedSnoozeAlarmArmed = true, capPollNeeded = true,
                ),
            )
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
            // Silenzio priorità massima anche su allarme di fine pausa e tetto attivo:
            // lì il tetto si applica solo ai controlli da eventi, come prima.
            assertNull(
                "$d cap",
                IdleCheckPolicy.nextCheckDelayMs(
                    d, false, true, true, 30_000L, quietHold = true,
                    timedSnoozeAlarmArmed = true, capPollNeeded = true,
                ),
            )
        }
        // Anche «fino alla connessione» vince sulle eccezioni, come prima.
        assertNull(
            IdleCheckPolicy.nextCheckDelayMs(
                OutputDecision.ALLOW, true, true, true, 30_000L,
                timedSnoozeAlarmArmed = true, capPollNeeded = true,
            ),
        )
        assertEquals(
            30_000L,
            IdleCheckPolicy.nextCheckDelayMs(OutputDecision.ALLOW, false, false, false, 30_000L, quietHold = false),
        )
    }

    private fun playing(
        decision: OutputDecision = OutputDecision.ALLOW,
        snoozedUntilReconnect: Boolean = false,
        timedSnoozeActive: Boolean = false,
        callRequiresPolling: Boolean = false,
        askHold: Boolean = false,
        quietHold: Boolean = false,
        timedSnoozeAlarmArmed: Boolean = false,
        capPollNeeded: Boolean = false,
        watchedSessionPlaying: Boolean = true,
    ) = IdleCheckPolicy.nextCheckDelayMs(
        decision, snoozedUntilReconnect, timedSnoozeActive, callRequiresPolling, 60_000L,
        askHold, quietHold, timedSnoozeAlarmArmed, capPollNeeded, watchedSessionPlaying,
    )

    @Test
    fun `sessione seguita che suona allunga l'intervallo per quattro`() {
        assertEquals(240_000L, playing())
        assertEquals(60_000L, playing(watchedSessionPlaying = false))
    }

    @Test
    fun `il fattore quattro non cambia gli altri rami`() {
        assertNull(playing(quietHold = true))
        assertNull(playing(askHold = true))
        assertNull(playing(snoozedUntilReconnect = true))
        assertNull(playing(timedSnoozeActive = true, timedSnoozeAlarmArmed = true))
        assertEquals(60_000L, playing(timedSnoozeActive = true))
        assertEquals(60_000L, playing(callRequiresPolling = true))
        assertEquals(60_000L, playing(timedSnoozeActive = true, capPollNeeded = true))
        assertEquals(60_000L, playing(decision = OutputDecision.WAIT_FOR_OUTPUT))
        assertEquals(60_000L, playing(decision = OutputDecision.DEVICE_OFF))
    }
}
