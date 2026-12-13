package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelaunchBackoffTest {

    @Test
    fun `l'attesa cresce dopo ogni apertura fallita e si ferma a 30 minuti`() {
        var state = RelaunchBackoff.State()
        var now = 1_000_000L
        // Mai meno di 5 minuti tra due aperture (1.0.13), poi il backoff: 1 e 2 min restano sotto il minimo.
        val expectedDelays = listOf(5, 5, 5, 15, 30, 30).map { it * 60_000L }

        for (delay in expectedDelays) {
            assertTrue(RelaunchBackoff.canLaunch(state, now))
            state = RelaunchBackoff.onLaunch(state, now)
            val update = RelaunchBackoff.onAttemptFinished(state, AttemptResult.NO_MUSIC, launches = 1)
            state = update.state
            now += delay
            assertTrue(RelaunchBackoff.canLaunch(state, now))
            assertFalse(RelaunchBackoff.canLaunch(state, now - 1))
        }

        assertEquals(5, state.consecutiveFailures)
    }

    @Test
    fun `avvio riuscito e nuova connessione azzerano i tentativi`() {
        val state = RelaunchBackoff.State(consecutiveFailures = 4, lastAttemptAtMs = 10_000L, noticeSent = true)

        assertEquals(
            RelaunchBackoff.State(),
            RelaunchBackoff.onAttemptFinished(state, AttemptResult.PLAYING, launches = 1).state,
        )
        assertEquals(RelaunchBackoff.State(), RelaunchBackoff.onConnection())
    }

    @Test
    fun `solo un'apertura fallita conta e l'avviso viene inviato una volta`() {
        var state = RelaunchBackoff.State()
        repeat(4) {
            state = RelaunchBackoff.onAttemptFinished(state, AttemptResult.NO_MUSIC, launches = 0).state
        }
        assertEquals(0, state.consecutiveFailures)
        assertEquals(
            0,
            RelaunchBackoff.onAttemptFinished(state, AttemptResult.STILL_STARTING, launches = 1)
                .state.consecutiveFailures,
        )
        assertEquals(
            0,
            RelaunchBackoff.onAttemptFinished(state, AttemptResult.CANCELLED, launches = 1)
                .state.consecutiveFailures,
        )

        repeat(4) {
            val update = RelaunchBackoff.onAttemptFinished(state, AttemptResult.NO_MUSIC, launches = 1)
            state = update.state
            assertFalse(update.shouldNotify)
        }
        val fifth = RelaunchBackoff.onAttemptFinished(state, AttemptResult.NO_MUSIC, launches = 1)
        assertTrue(fifth.shouldNotify)
        assertEquals(5, fifth.state.consecutiveFailures)
        assertFalse(fifth.state.noticeSent)

        val stillPending = RelaunchBackoff.onAttemptFinished(fifth.state, AttemptResult.NO_MUSIC, launches = 1)
        assertTrue(stillPending.shouldNotify)

        val notified = RelaunchBackoff.onNoticeSent(fifth.state)
        val sixth = RelaunchBackoff.onAttemptFinished(notified, AttemptResult.NO_MUSIC, launches = 1)
        assertFalse(sixth.shouldNotify)
        assertTrue(sixth.state.noticeSent)
    }

    @Test
    fun `dopo un'apertura finita in caricamento o annullata niente nuova apertura per 5 minuti`() {
        val now = 1_000_000L
        for (result in listOf(AttemptResult.STILL_STARTING, AttemptResult.CANCELLED, AttemptResult.NO_MUSIC)) {
            val launched = RelaunchBackoff.onLaunch(RelaunchBackoff.State(), now)
            val state = RelaunchBackoff.onAttemptFinished(launched, result, launches = 1).state
            // Il controllo successivo (30 s) non riapre l'app.
            assertFalse("$result", RelaunchBackoff.canLaunch(state, now + 30_000L))
            assertFalse("$result", RelaunchBackoff.canLaunch(state, now + RelaunchBackoff.MIN_GAP_MS - 1))
            assertTrue("$result", RelaunchBackoff.canLaunch(state, now + RelaunchBackoff.MIN_GAP_MS))
        }
        // Mai aperta: nessuna attesa.
        assertTrue(RelaunchBackoff.canLaunch(RelaunchBackoff.State(), now))
        assertEquals(RelaunchBackoff.MIN_GAP_MS, RelaunchBackoff.delayMs(0))
        assertEquals(15 * 60_000L, RelaunchBackoff.delayMs(4))
    }

    @Test
    fun `solo l'app scelta che suona azzera il backoff`() {
        val spotify = "com.spotify.music"
        assertTrue(RelaunchBackoff.resetsOnMusicSeen(spotify, spotify))
        // Un video, un vocale o un'altra app non azzerano.
        assertFalse(RelaunchBackoff.resetsOnMusicSeen("com.google.android.youtube", spotify))
        assertFalse(RelaunchBackoff.resetsOnMusicSeen("com.whatsapp", spotify))
        // Nello standard spesso nessun pacchetto: audio locale qualunque, non azzera.
        assertFalse(RelaunchBackoff.resetsOnMusicSeen(null, spotify))
        assertFalse(RelaunchBackoff.resetsOnMusicSeen("", ""))
        assertFalse(RelaunchBackoff.resetsOnMusicSeen(spotify, null))
    }

    @Test
    fun `un orologio arretrato non blocca l'apertura`() {
        val state = RelaunchBackoff.State(consecutiveFailures = 3, lastAttemptAtMs = 50_000L)

        assertTrue(RelaunchBackoff.canLaunch(state, 49_999L))
    }

    @Test
    fun `fallimento senza Internet - attesa per la rete a parte, mai la notifica dei fallimenti`() {
        val before = RelaunchBackoff.State(consecutiveFailures = 2, lastAttemptAtMs = 500L, noticeSent = false)
        val offline = RelaunchBackoff.onOfflineFailure(before, 1_000L)
        assertEquals(2, offline.consecutiveFailures)
        assertEquals(500L, offline.lastAttemptAtMs)
        assertFalse(offline.noticeSent)
        assertEquals(1_000L + RelaunchBackoff.OFFLINE_WAIT_MS, offline.offlineUntilMs)
        // Come il servizio a ogni controllo: la notifica parte solo con MAX_FAILURES.
        assertFalse(offline.consecutiveFailures >= RelaunchBackoff.MAX_FAILURES && !offline.noticeSent)
        // Anche da zero fallimenti.
        val zero = RelaunchBackoff.onOfflineFailure(RelaunchBackoff.State(), 1_000L)
        assertFalse(zero.consecutiveFailures >= RelaunchBackoff.MAX_FAILURES)
        assertFalse(RelaunchBackoff.canLaunch(zero, 2_000L))
        assertEquals(RelaunchBackoff.OFFLINE_WAIT_MS - 1_000L, RelaunchBackoff.remainingMs(zero, 2_000L))
        // Orologio tornato indietro di molto: l'attesa non vale più.
        assertEquals(0L, RelaunchBackoff.offlineRemainingMs(zero, -10 * RelaunchBackoff.OFFLINE_WAIT_MS))
    }

    @Test
    fun `rete che va e viene - nessuna nuova apertura prima di 5 minuti`() {
        val t0 = 1_000_000L
        // Apertura dell'app, poi il tentativo fallisce senza rete.
        var state = RelaunchBackoff.onLaunch(RelaunchBackoff.State(consecutiveFailures = 1), t0)
        state = RelaunchBackoff.onOfflineFailure(state, t0 + 10_000L)
        // Rete su dopo 30 s: via solo l'attesa per la rete.
        state = RelaunchBackoff.onNetworkOnline(state)
        assertEquals(0L, state.offlineUntilMs)
        assertEquals(1, state.consecutiveFailures)
        assertEquals(t0, state.lastAttemptAtMs)
        // Prima di 5 min dall'apertura non si riapre, nemmeno con la rete tornata.
        assertFalse(RelaunchBackoff.canLaunch(state, t0 + 40_000L))
        assertFalse(RelaunchBackoff.canLaunch(state, t0 + RelaunchBackoff.MIN_GAP_MS - 1))
        assertTrue(RelaunchBackoff.canLaunch(state, t0 + RelaunchBackoff.MIN_GAP_MS))
        // Rete giù e su di nuovo: stesso risultato.
        state = RelaunchBackoff.onNetworkOnline(RelaunchBackoff.onOfflineFailure(state, t0 + 60_000L))
        assertFalse(RelaunchBackoff.canLaunch(state, t0 + 90_000L))
        // Una connessione vera azzera tutto, attesa per la rete compresa.
        assertEquals(RelaunchBackoff.State(), RelaunchBackoff.onConnection())
    }
}
