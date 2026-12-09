package com.alwaysmu.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionCheckPolicyTest {

    private fun check(
        state: Int,
        sessionChanged: Boolean = false,
        enabled: Boolean = true,
        destroyed: Boolean = false,
        attempt: Boolean = false,
    ) = SessionCheckPolicy.shouldCheckImmediately(enabled, destroyed, attempt, state, sessionChanged)

    @Test
    fun `errore o cambio della sessione anticipano il controllo a servizio attivo e senza tentativo`() {
        assertTrue(check(PauseDetector.STATE_ERROR))
        assertTrue(check(PauseDetector.STATE_PAUSED, sessionChanged = true))
        assertFalse(check(PauseDetector.STATE_ERROR, enabled = false))
        assertFalse(check(PauseDetector.STATE_ERROR, destroyed = true))
        assertFalse(check(PauseDetector.STATE_ERROR, attempt = true))
        assertFalse(check(PauseDetector.STATE_PLAYING, sessionChanged = true, attempt = true))
    }

    @Test
    fun `stop nessuna sessione pausa e play seguono l'intervallo`() {
        // Un controllo immediato dopo STOPPED o NONE farebbe ripartire la musica all'istante.
        for (state in listOf(
            PauseDetector.STATE_STOPPED, PauseDetector.STATE_NONE,
            PauseDetector.STATE_PAUSED, PauseDetector.STATE_PLAYING,
        )) {
            assertFalse("$state", check(state))
        }
    }
}
