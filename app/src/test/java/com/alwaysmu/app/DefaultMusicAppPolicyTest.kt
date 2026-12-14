package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Voce «App musicale predefinita del telefono» (Piano N° 42): chiave speciale
 * salvabile, risoluzione a ogni tentativo e fallback onesto senza mai
 * cambiare la scelta dell'utente.
 */
class DefaultMusicAppPolicyTest {

    private val own = "com.alwaysmu.app"
    private val key = DefaultMusicAppPolicy.KEY

    @Test
    fun `chiave speciale non e un pacchetto e normalizeKey la lascia passare`() {
        assertFalse(MethodStatsCodec.isValidPackage(key))
        assertTrue(DefaultMusicAppPolicy.isDefaultKey(key))
        assertFalse(DefaultMusicAppPolicy.isDefaultKey("com.spotify.music"))
        assertFalse(DefaultMusicAppPolicy.isDefaultKey(null))
        assertEquals(key, MusicApp.normalizeKey(key))
        assertEquals(key, MusicApp.DEFAULT.key)
        assertTrue(MusicApp.DEFAULT.isDefaultChoice)
        assertNull(MusicApp.findKnown(key))
        // Le vecchie chiavi restano convertite come prima.
        assertEquals("com.spotify.music", MusicApp.normalizeKey("SPOTIFY"))
    }

    @Test
    fun `risolta - pacchetto da avviare e scelta invariata`() {
        val d = DefaultMusicAppPolicy.decide(key, "com.spotify.music", "com.spotify.music.MainActivity", own)
        assertEquals(key, d.choiceKey)
        assertEquals("com.spotify.music", d.packageName)
        assertNull(d.fallback)
        assertTrue(d.canOpen)
    }

    @Test
    fun `risolta senza launcher - comandabile senza apertura, non fallback`() {
        val d = DefaultMusicAppPolicy.decide(
            key, "com.senza.icona", "com.senza.icona.MusicActivity", own, hasLauncher = false,
        )
        assertEquals(key, d.choiceKey)
        assertEquals("com.senza.icona", d.packageName)
        assertNull(d.fallback)
        assertFalse(d.canOpen)
        // I fallback non si aprono mai, anche con un launcher dichiarato.
        val none = DefaultMusicAppPolicy.decide(key, null, null, own, hasLauncher = true)
        assertFalse(none.canOpen)
        val self = DefaultMusicAppPolicy.decide(key, own, "$own.MainActivity", own, hasLauncher = true)
        assertFalse(self.canOpen)
    }

    @Test
    fun `nessuna risolta - fallback nessuna impostata`() {
        for (pkg in listOf<String?>(null, "", "  ")) {
            val d = DefaultMusicAppPolicy.decide(key, pkg, null, own)
            assertEquals(key, d.choiceKey)
            assertNull(d.packageName)
            assertEquals(DefaultMusicAppFallback.NONE_SET, d.fallback)
        }
    }

    @Test
    fun `AlwaysMu stessa - fallback self senza avvio`() {
        val d = DefaultMusicAppPolicy.decide(key, own, "$own.MainActivity", own)
        assertNull(d.packageName)
        assertEquals(DefaultMusicAppFallback.SELF, d.fallback)
        assertEquals(key, d.choiceKey)
    }

    @Test
    fun `selettore di sistema - fallback chooser`() {
        val resolver = DefaultMusicAppPolicy.decide(
            key, "android", "com.android.internal.app.ResolverActivity", own,
        )
        assertNull(resolver.packageName)
        assertEquals(DefaultMusicAppFallback.CHOOSER, resolver.fallback)
        val chooser = DefaultMusicAppPolicy.decide(
            key, "com.android.systemui", "com.android.systemui.ChooserActivity", own,
        )
        assertEquals(DefaultMusicAppFallback.CHOOSER, chooser.fallback)
        assertEquals(key, chooser.choiceKey)
    }

    @Test
    fun `scelta normale passa invariata qualunque risoluzione`() {
        val d = DefaultMusicAppPolicy.decide(
            "com.spotify.music", "deezer.android.app", "deezer.android.app.MainActivity", own,
        )
        assertEquals("com.spotify.music", d.choiceKey)
        assertEquals("com.spotify.music", d.packageName)
        assertNull(d.fallback)
    }

    @Test
    fun `profilo dispositivo con predefinita resta anche se non installata`() {
        val profile = DeviceProfile(btKey, appKey = key)
        val global = GlobalSettings(
            appKey = "com.spotify.music", volumePercent = 50, enforceVolume = false,
            graceSeconds = 10, speakerEnabled = false, openAppFirst = false,
        )
        val eff = DeviceProfiles.resolve(profile, profile.key, global) { false }
        assertEquals(key, eff.appKey)
    }

    @Test
    fun `chiave speciale salvabile nel profilo andata e ritorno`() {
        assertTrue(DeviceProfileCodec.isSavableAppKey(key))
        assertTrue(DeviceProfileCodec.isSavableAppKey("com.spotify.music"))
        assertFalse(DeviceProfileCodec.isSavableAppKey("non un pacchetto"))
        val book = listOf(DeviceProfile(btKey, appKey = key))
        val parsed = DeviceProfileCodec.parse(DeviceProfileCodec.write(book))
        assertEquals(book, parsed)
    }

    private companion object {
        val btKey = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
    }
}
