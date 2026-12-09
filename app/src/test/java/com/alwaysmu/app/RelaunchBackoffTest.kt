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
        val expectedDelays = listOf(1, 2, 5, 15, 30, 30).map { it * 60_000L }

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
    fun `un orologio arretrato non blocca l'apertura`() {
        val state = RelaunchBackoff.State(consecutiveFailures = 3, lastAttemptAtMs = 50_000L)

        assertTrue(RelaunchBackoff.canLaunch(state, 49_999L))
    }
}
