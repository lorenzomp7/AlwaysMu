package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Vibrazione di conferma su Avvia/Ferma (Piano N° 67): spenta con le animazioni spente. */
class ConfirmHapticPolicyTest {

    @Test
    fun `soglia di CONFIRM e Android 11`() {
        assertEquals(30, ConfirmHapticPolicy.CONFIRM_MIN_SDK)
    }

    @Test
    fun `con le animazioni accese CONFIRM da Android 11`() {
        assertEquals(ConfirmHaptic.CONFIRM, ConfirmHapticPolicy.decide(30, animationsOn = true))
        assertEquals(ConfirmHaptic.CONFIRM, ConfirmHapticPolicy.decide(35, animationsOn = true))
    }

    @Test
    fun `con le animazioni accese tocco leggero sotto Android 11`() {
        assertEquals(ConfirmHaptic.LIGHT, ConfirmHapticPolicy.decide(26, animationsOn = true))
        assertEquals(ConfirmHaptic.LIGHT, ConfirmHapticPolicy.decide(29, animationsOn = true))
    }

    @Test
    fun `con le animazioni spente nessuna vibrazione`() {
        for (sdk in listOf(26, 29, 30, 35)) {
            assertEquals("sdk $sdk", ConfirmHaptic.NONE, ConfirmHapticPolicy.decide(sdk, animationsOn = false))
        }
    }
}
