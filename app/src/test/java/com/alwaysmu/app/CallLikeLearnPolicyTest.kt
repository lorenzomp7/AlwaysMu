package com.alwaysmu.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Piano N° 24: quando AlwaysMu impara da solo «apri prima l'app» per un dispositivo. */
class CallLikeLearnPolicyTest {

    @Test
    fun `audio come una chiamata su Bluetooth senza scelta si impara`() {
        assertTrue(CallLikeLearnPolicy.decide(true, false, DeviceKind.BLUETOOTH, null))
    }

    @Test
    fun `audio normale non si impara`() {
        assertFalse(CallLikeLearnPolicy.decide(false, false, DeviceKind.BLUETOOTH, null))
    }

    @Test
    fun `chiamata vera non si impara`() {
        assertFalse(CallLikeLearnPolicy.decide(true, true, DeviceKind.BLUETOOTH, null))
    }

    @Test
    fun `scelta manuale si o no non si sovrascrive`() {
        assertFalse(CallLikeLearnPolicy.decide(true, false, DeviceKind.BLUETOOTH, true))
        assertFalse(CallLikeLearnPolicy.decide(true, false, DeviceKind.BLUETOOTH, false))
    }

    @Test
    fun `solo Bluetooth e mai senza dispositivo`() {
        assertFalse(CallLikeLearnPolicy.decide(true, false, DeviceKind.CAR, null))
        assertFalse(CallLikeLearnPolicy.decide(true, false, DeviceKind.WIRED, null))
        assertFalse(CallLikeLearnPolicy.decide(true, false, DeviceKind.SPEAKER, null))
        assertFalse(CallLikeLearnPolicy.decide(true, false, null, null))
    }
}
