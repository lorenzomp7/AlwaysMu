package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionErrorPolicyTest {

    @Test
    fun `l errore blocca solo la sessione selezionata`() {
        val sessions = listOf(SessionSnapshot("com.example.selected", PauseDetector.STATE_ERROR, 1L))

        assertTrue(SessionErrorPolicy.isSelectedSessionInError("com.example.selected", sessions))
        assertFalse(SessionErrorPolicy.isSelectedSessionInError("com.example.other", sessions))
        assertFalse(SessionErrorPolicy.isSelectedSessionInError("com.example.playing", sessions))
        assertFalse(SessionErrorPolicy.isSelectedSessionInError(null, sessions))
        assertFalse(
            SessionErrorPolicy.isSelectedSessionInError(
                "com.example.selected",
                listOf(SessionSnapshot("com.example.selected", PauseDetector.STATE_PLAYING, 1L)),
            ),
        )
    }

    @Test
    fun `lerrore annulla solo il tentativo dell app selezionata`() {
        assertTrue(
            SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage = "com.example.selected",
                selectedPackage = "com.example.selected",
                state = PauseDetector.STATE_ERROR,
                attemptInProgress = true,
            ),
        )
        assertFalse(
            SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage = "com.example.selected",
                selectedPackage = "com.example.selected",
                state = PauseDetector.STATE_ERROR,
                attemptInProgress = false,
            ),
        )
        assertFalse(
            SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage = "com.example.other",
                selectedPackage = "com.example.selected",
                state = PauseDetector.STATE_ERROR,
                attemptInProgress = true,
            ),
        )
        assertFalse(
            SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage = "com.example.selected",
                selectedPackage = "com.example.selected",
                state = PauseDetector.STATE_PAUSED,
                attemptInProgress = true,
            ),
        )
        assertFalse(
            SessionErrorPolicy.shouldCancelAttempt(
                sessionPackage = null,
                selectedPackage = null,
                state = PauseDetector.STATE_ERROR,
                attemptInProgress = true,
            ),
        )
    }

    @Test
    fun `l errore blocca l avvio al massimo per 3 minuti`() {
        val t0 = 1_000_000L
        val since = SessionErrorPolicy.errorSince(inError = true, previousSinceMs = null, nowMs = t0)
        assertEquals(t0, since)
        assertTrue(SessionErrorPolicy.blocksStart(since, t0))
        assertTrue(SessionErrorPolicy.blocksStart(since, t0 + SessionErrorPolicy.ERROR_BLOCK_MS - 1))
        // Dopo 3 minuti, anche se la sessione resta in errore, si torna ai tentativi normali.
        val still = SessionErrorPolicy.errorSince(true, since, t0 + SessionErrorPolicy.ERROR_BLOCK_MS)
        assertEquals(t0, still)
        assertFalse(SessionErrorPolicy.blocksStart(still, t0 + SessionErrorPolicy.ERROR_BLOCK_MS))
        assertFalse(SessionErrorPolicy.blocksStart(still, t0 + 3_600_000L))
        assertEquals(0L, SessionErrorPolicy.remainingMs(still, t0 + 3_600_000L))
        assertEquals(60_000L, SessionErrorPolicy.remainingMs(since, t0 + 2 * 60_000L))
    }

    @Test
    fun `un errore finito e poi ripetuto riparte da capo`() {
        val t0 = 1_000_000L
        var since = SessionErrorPolicy.errorSince(true, null, t0)
        since = SessionErrorPolicy.errorSince(false, since, t0 + 10_000L)
        assertNull(since)
        assertFalse(SessionErrorPolicy.blocksStart(since, t0 + 10_000L))
        since = SessionErrorPolicy.errorSince(true, since, t0 + 5 * 60_000L)
        assertTrue(SessionErrorPolicy.blocksStart(since, t0 + 5 * 60_000L + 1_000L))
        // Istante salvato nel futuro (non dovrebbe succedere con elapsedRealtime): riparte da adesso.
        assertEquals(t0, SessionErrorPolicy.errorSince(true, t0 + 60_000L, t0))
    }
}
