package com.alwaysmu.app

import org.junit.Assert.assertFalse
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
}
