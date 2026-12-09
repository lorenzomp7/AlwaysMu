package com.alwaysmu.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionCheckPolicyTest {

    @Test
    fun `una sessione richiede un controllo immediato solo a servizio attivo e senza tentativo`() {
        assertTrue(
            SessionCheckPolicy.shouldCheckImmediately(
                serviceEnabled = true,
                destroyed = false,
                attemptInProgress = false,
            ),
        )
        assertFalse(
            SessionCheckPolicy.shouldCheckImmediately(
                serviceEnabled = false,
                destroyed = false,
                attemptInProgress = false,
            ),
        )
        assertFalse(
            SessionCheckPolicy.shouldCheckImmediately(
                serviceEnabled = true,
                destroyed = true,
                attemptInProgress = false,
            ),
        )
        assertFalse(
            SessionCheckPolicy.shouldCheckImmediately(
                serviceEnabled = true,
                destroyed = false,
                attemptInProgress = true,
            ),
        )
    }
}
