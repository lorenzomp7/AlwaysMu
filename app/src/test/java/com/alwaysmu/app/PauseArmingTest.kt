package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Il flusso audio segnala una pausa solo dopo un avvio di AlwaysMu (decisioni A e B). */
class PauseArmingTest {

    private val t0 = 20_000_000L

    @Test
    fun `flusso ammesso solo se armato e senza sessione seguita`() {
        assertTrue(PauseArming.streamAllowed(hasWatchedSession = false, armed = true))
        assertFalse(PauseArming.streamAllowed(hasWatchedSession = true, armed = true))
        assertFalse(PauseArming.streamAllowed(hasWatchedSession = false, armed = false))
        assertFalse(PauseArming.streamAllowed(hasWatchedSession = true, armed = false))
    }

    @Test
    fun `regola rapida entro 15 s dall'avvio con un comando`() {
        assertFalse(PauseArming.quickPause(0L, t0))
        assertTrue(PauseArming.quickPause(t0, t0 + 15_000L))
        assertFalse(PauseArming.quickPause(t0, t0 + 15_001L))
        assertFalse(PauseArming.quickPause(t0, t0 - 1L))
        assertEquals(15_000L, PauseArming.QUICK_PAUSE_MS)
    }

    @Test
    fun `avvio con un comando arma e apre la regola rapida`() {
        val a = PauseArming()
        assertFalse(a.armed)
        a.onStartedByCommand(t0)
        assertTrue(a.armed)
        assertEquals(t0, a.commandStartAtMs)
        assertEquals(0L, a.pendingSinceMs)
    }

    @Test
    fun `regola rapida una volta sola - la seconda fermata dopo 4 s di musica non e pausa`() {
        val a = PauseArming()
        val d = PauseDetector()
        a.onStartedByCommand(t0)
        d.onPoll(true, true, false, t0)
        // Fermata a +3 s: rapida.
        assertTrue(d.onPoll(false, true, false, t0 + 3_000L, PauseArming.quickPause(a.commandStartAtMs, t0 + 3_000L)))
        a.onStopSeen()
        assertEquals(0L, a.commandStartAtMs)
        // Ripresa a +6 s e nuova fermata a +10 s (4 s suonati): non più rapida.
        d.onPoll(true, true, false, t0 + 6_000L)
        val quick = PauseArming.quickPause(a.commandStartAtMs, t0 + 10_000L)
        assertFalse(quick)
        assertFalse(d.onPoll(false, true, false, t0 + 10_000L, quick))
        // L'armamento resta.
        assertTrue(a.armed)
    }

    @Test
    fun `musica partita entro 30 s da un tentativo finito in caricamento arma`() {
        val a = PauseArming()
        a.onStillStartingAfterCommand(t0)
        assertEquals(t0, a.pendingSinceMs)
        assertTrue(a.onPlayingSeen(t0 + 20_000L))
        assertTrue(a.armed)
        assertEquals(t0 + 20_000L, a.commandStartAtMs)
        assertEquals(0L, a.pendingSinceMs)
    }

    @Test
    fun `musica partita oltre 30 s dal caricamento non arma`() {
        val a = PauseArming()
        a.onStillStartingAfterCommand(t0)
        assertFalse(a.onPlayingSeen(t0 + 31_000L))
        assertFalse(a.armed)
        assertEquals(0L, a.commandStartAtMs)
        assertEquals(30_000L, PauseArming.PENDING_MS)
    }

    @Test
    fun `musica vista senza un caricamento in sospeso non arma`() {
        val a = PauseArming()
        assertFalse(a.onPlayingSeen(t0))
        assertFalse(a.armed)
    }

    @Test
    fun `disarmo azzera tutto`() {
        val a = PauseArming()
        a.onStartedByCommand(t0)
        a.onStillStartingAfterCommand(t0 + 1_000L)
        a.disarm()
        assertFalse(a.armed)
        assertEquals(0L, a.commandStartAtMs)
        assertEquals(0L, a.pendingSinceMs)
    }

    // ---------- scadenza della pausa a tempo (correzione 1) ----------

    @Test
    fun `alla scadenza della pausa si disarma solo con la musica ferma`() {
        assertTrue(PauseArming.disarmsAtSnoozeEnd(playingNow = false))
        assertFalse(PauseArming.disarmsAtSnoozeEnd(playingNow = true))
    }

    // ---------- musica ripartita da sola dopo una connessione (correzione 2) ----------

    @Test
    fun `musica ripartita da sola dopo la connessione arma senza regola rapida`() {
        val a = PauseArming()
        assertTrue(a.onSelfResumeAfterConnect(t0, t0 + 3_000L, graceMs = 10_000L))
        assertTrue(a.armed)
        assertEquals(0L, a.commandStartAtMs)
    }

    @Test
    fun `vocale o video aperto 60 s dopo la connessione non arma`() {
        val a = PauseArming()
        assertFalse(a.onSelfResumeAfterConnect(t0, t0 + 60_000L, graceMs = 10_000L))
        assertFalse(a.armed)
    }

    @Test
    fun `ripartenza da sola - finestra di tolleranza (almeno 10 s) piu 5 s, confini esatti`() {
        assertEquals(5_000L, PauseArming.SELF_RESUME_MARGIN_MS)
        // graceMs → ultimo istante valido dalla connessione.
        for ((grace, last) in listOf(0L to 15_000L, 10_000L to 15_000L, 30_000L to 35_000L)) {
            assertEquals("grace $grace", last, PauseArming.selfResumeWindowMs(grace))
            assertTrue("grace $grace", PauseArming().onSelfResumeAfterConnect(t0, t0, grace))
            assertTrue("grace $grace", PauseArming().onSelfResumeAfterConnect(t0, t0 + last, grace))
            val late = PauseArming()
            assertFalse("grace $grace", late.onSelfResumeAfterConnect(t0, t0 + last + 1, grace))
            assertFalse(late.armed)
        }
    }

    @Test
    fun `ripartenza da sola senza connessione o con orologio indietro non arma`() {
        val a = PauseArming()
        assertFalse(a.onSelfResumeAfterConnect(0L, t0, 10_000L))
        assertFalse(a.onSelfResumeAfterConnect(t0, t0 - 1L, 10_000L))
        assertFalse(a.armed)
    }

    @Test
    fun `ripartenza da sola non tocca regola rapida ne caricamento in sospeso`() {
        val a = PauseArming()
        a.onStartedByCommand(t0)
        a.onStillStartingAfterCommand(t0 + 1_000L)
        assertTrue(a.onSelfResumeAfterConnect(t0, t0 + 2_000L, 10_000L))
        assertEquals(t0, a.commandStartAtMs)
        assertEquals(t0 + 1_000L, a.pendingSinceMs)
    }
}
