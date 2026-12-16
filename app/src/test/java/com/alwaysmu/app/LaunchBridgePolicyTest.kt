package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Piano N° 38: attività-ponte per aprire l'app con il telefono bloccato (logica pura). */
class LaunchBridgePolicyTest {

    @Test
    fun `route nelle quattro combinazioni`() {
        assertEquals(LockedRoute.UNLOCKED, LaunchBridgePolicy.route(optionOn = false, keyguardLocked = false))
        assertEquals(LockedRoute.UNLOCKED, LaunchBridgePolicy.route(optionOn = true, keyguardLocked = false))
        assertEquals(LockedRoute.BRIDGE, LaunchBridgePolicy.route(optionOn = true, keyguardLocked = true))
        assertEquals(LockedRoute.LOCKED_OFF, LaunchBridgePolicy.route(optionOn = false, keyguardLocked = true))
    }

    @Test
    fun `il ponte solo con opzione accesa e telefono bloccato`() {
        assertTrue(LaunchBridgePolicy.usesBridge(optionOn = true, keyguardLocked = true))
        assertFalse(LaunchBridgePolicy.usesBridge(optionOn = true, keyguardLocked = false))
        assertFalse(LaunchBridgePolicy.usesBridge(optionOn = false, keyguardLocked = true))
        assertFalse(LaunchBridgePolicy.usesBridge(optionOn = false, keyguardLocked = false))
    }

    @Test
    fun `l'apertura si rimanda solo con opzione spenta e telefono bloccato`() {
        assertTrue(LaunchBridgePolicy.defersOpening(LockedRoute.LOCKED_OFF))
        assertFalse(LaunchBridgePolicy.defersOpening(LockedRoute.BRIDGE))
        assertFalse(LaunchBridgePolicy.defersOpening(LockedRoute.UNLOCKED))
    }

    @Test
    fun `ripresa prima dell'apertura`() {
        for (r in LockedRoute.values()) {
            assertTrue(LaunchBridgePolicy.resumeBeforeOpening(r, rankedBeforeLaunch = true))
        }
        assertTrue(LaunchBridgePolicy.resumeBeforeOpening(LockedRoute.LOCKED_OFF, rankedBeforeLaunch = false))
        assertFalse(LaunchBridgePolicy.resumeBeforeOpening(LockedRoute.BRIDGE, rankedBeforeLaunch = false))
        assertFalse(LaunchBridgePolicy.resumeBeforeOpening(LockedRoute.UNLOCKED, rankedBeforeLaunch = false))
    }

    @Test
    fun `ricerca vuota dalla sessione prima dell'apertura solo se rimandata e con backoff libero`() {
        assertTrue(LaunchBridgePolicy.sessionSearchBeforeOpening(LockedRoute.LOCKED_OFF, backoffCanLaunch = true))
        assertFalse(LaunchBridgePolicy.sessionSearchBeforeOpening(LockedRoute.LOCKED_OFF, backoffCanLaunch = false))
        assertFalse(LaunchBridgePolicy.sessionSearchBeforeOpening(LockedRoute.BRIDGE, backoffCanLaunch = true))
        assertFalse(LaunchBridgePolicy.sessionSearchBeforeOpening(LockedRoute.UNLOCKED, backoffCanLaunch = true))
    }

    @Test
    fun `pacchetto dal data URI`() {
        assertEquals("com.spotify.music", LaunchBridgePolicy.packageFrom("package", "com.spotify.music"))
        assertNull(LaunchBridgePolicy.packageFrom("https", "com.spotify.music"))
        assertNull(LaunchBridgePolicy.packageFrom(null, "com.spotify.music"))
        assertNull(LaunchBridgePolicy.packageFrom("package", null))
        assertNull(LaunchBridgePolicy.packageFrom("package", ""))
        assertNull(LaunchBridgePolicy.packageFrom("package", "../x"))
        assertNull(LaunchBridgePolicy.packageFrom("package", "com.a b"))
    }

    @Test
    fun `dopo la richiesta del blocco si apre l'app con ogni esito`() {
        for (r in DismissResult.values()) {
            assertEquals(BridgeAction.OPEN_APP, LaunchBridgePolicy.afterDismiss(r, serviceEnabled = true, inCall = false))
        }
    }

    @Test
    fun `in chiamata o a servizio fermo si chiude senza aprire`() {
        for (r in DismissResult.values()) {
            assertEquals(BridgeAction.CLOSE, LaunchBridgePolicy.afterDismiss(r, serviceEnabled = true, inCall = true))
            assertEquals(BridgeAction.CLOSE, LaunchBridgePolicy.afterDismiss(r, serviceEnabled = false, inCall = false))
            assertEquals(BridgeAction.CLOSE, LaunchBridgePolicy.afterDismiss(r, serviceEnabled = false, inCall = true))
        }
    }

    @Test
    fun `codice richiesta 38 libero`() {
        assertEquals(38, LaunchBridgePolicy.REQUEST_CODE)
        for (other in listOf(23, 40, 13, 21, 11, 12)) assertNotEquals(other, LaunchBridgePolicy.REQUEST_CODE)
        assertEquals("package", LaunchBridgePolicy.PACKAGE_SCHEME)
    }
}
