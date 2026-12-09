package com.alwaysmu.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionWakePolicyTest {

    @Test
    fun `risveglio solo se abilitato dall'utente e servizio attivo`() {
        assertFalse(CompanionWakePolicy.shouldWake(false, true))
        assertFalse(CompanionWakePolicy.shouldWake(true, false))
        assertFalse(CompanionWakePolicy.shouldWake(false, false))
        assertTrue(CompanionWakePolicy.shouldWake(true, true))
    }
}
