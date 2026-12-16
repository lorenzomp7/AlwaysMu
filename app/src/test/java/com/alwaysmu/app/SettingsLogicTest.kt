package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Logica pura di impostazioni e catalogo app: gira sulla JVM senza telefono. */
class SettingsLogicTest {

    @Test
    fun `intervallo mostrato in forma leggibile`() {
        assertEquals("10 s", Prefs.formatInterval(10))
        assertEquals("45 s", Prefs.formatInterval(45))
        assertEquals("2 min", Prefs.formatInterval(120))
        assertEquals("1 min 30 s", Prefs.formatInterval(90))
        assertEquals("1 h", Prefs.formatInterval(3600))
    }

    @Test
    fun `limiti dell'intervallo coerenti con la descrizione da 10 s a 1 ora`() {
        assertEquals(10, Prefs.MIN_INTERVAL_S)
        assertEquals(3600, Prefs.MAX_INTERVAL_S)
    }

    @Test
    fun `chiave dell'uscita audio fissa e diversa dalle altre`() {
        assertEquals("selected_app", Prefs.KEY_APP)
        assertEquals("open_app_first", Prefs.KEY_OPEN_FIRST)
        assertEquals("start_output", Prefs.KEY_START_OUTPUT)
        assertEquals("last_noisy_elapsed", Prefs.KEY_LAST_NOISY)
        assertEquals("last_noisy_boot", Prefs.KEY_LAST_NOISY_BOOT)
        assertEquals("snooze_until_elapsed", Prefs.KEY_SNOOZE_UNTIL)
        assertEquals("snooze_until_reconnect", Prefs.KEY_SNOOZE_RECONNECT)
        assertEquals("snooze_is_auto", Prefs.KEY_SNOOZE_AUTO)
        assertEquals("auto_pause_minutes", Prefs.KEY_AUTO_PAUSE_MIN)
        assertEquals("snooze_boot", Prefs.KEY_SNOOZE_BOOT)
        assertEquals("connect_grace_seconds", Prefs.KEY_CONNECT_GRACE_S)
        assertEquals("play_pause_fallback_pkgs", Prefs.KEY_PLAY_PAUSE_FALLBACK)
        assertEquals("event_log", Prefs.KEY_EVENT_LOG)
        assertEquals("method_stats", Prefs.KEY_METHOD_STATS)
        assertEquals("method_memory", Prefs.KEY_METHOD_MEMORY)
        assertEquals("diag_generation", Prefs.KEY_DIAG_GENERATION)
        assertEquals("perm_asked", Prefs.KEY_PERM_ASKED)
        // Registro e statistiche in un file a parte: lo stato scritto a ogni controllo non li riscrive.
        assertEquals("alwaysmu_diag", Prefs.DIAG_NAME)
        // Profili per dispositivo (Piano N° 10) in un terzo file, escluso dal backup.
        assertEquals("alwaysmu_devices", Prefs.DEVICES_NAME)
        assertEquals("device_profiles", Prefs.KEY_DEVICE_PROFILES)
        assertEquals("device_timings", Prefs.KEY_DEVICE_TIMINGS)
        assertTrue(Prefs.DIAG_NAME != Prefs.DEVICES_NAME)
        val keys = listOf(
            Prefs.KEY_APP, Prefs.KEY_CUSTOM_LABEL, Prefs.KEY_VOLUME, Prefs.KEY_ENFORCE_VOLUME,
            Prefs.KEY_KEEP_AWAKE, Prefs.KEY_ENABLED, Prefs.KEY_STATUS, Prefs.KEY_INTERVAL,
            Prefs.KEY_OPEN_FIRST, Prefs.KEY_START_OUTPUT, Prefs.KEY_LAST_NOISY,
            Prefs.KEY_LAST_NOISY_BOOT, Prefs.KEY_SNOOZE_UNTIL, Prefs.KEY_SNOOZE_RECONNECT,
            Prefs.KEY_SNOOZE_AUTO, Prefs.KEY_AUTO_PAUSE_MIN, Prefs.KEY_SNOOZE_BOOT,
            Prefs.KEY_CONNECT_GRACE_S, Prefs.KEY_PLAY_PAUSE_FALLBACK,
            Prefs.KEY_EVENT_LOG, Prefs.KEY_METHOD_STATS, Prefs.KEY_METHOD_MEMORY, Prefs.KEY_DIAG_GENERATION,
            Prefs.KEY_PERM_ASKED, Prefs.KEY_DEVICE_PROFILES, Prefs.KEY_DEVICE_TIMINGS,
        )
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun `opzione per app aggiunta e tolta senza toccare l'insieme salvato`() {
        val saved = setOf("com.spotify.music")
        val added = Prefs.withPackage(saved, "com.aspiro.tidal", true)
        assertEquals(setOf("com.spotify.music", "com.aspiro.tidal"), added)
        assertEquals(setOf("com.spotify.music"), saved)
        val removed = Prefs.withPackage(added, "com.spotify.music", false)
        assertEquals(setOf("com.aspiro.tidal"), removed)
        assertEquals(setOf("com.spotify.music", "com.aspiro.tidal"), added)
        assertEquals(emptySet<String>(), Prefs.withPackage(emptySet(), "org.x", false))
        assertEquals(setOf("org.x"), Prefs.withPackage(setOf("org.x"), "org.x", true))
    }

    @Test
    fun `le chiavi della versione 1_0_1 vengono convertite nel pacchetto`() {
        assertEquals("com.spotify.music", MusicApp.normalizeKey("SPOTIFY"))
        assertEquals("com.google.android.apps.youtube.music", MusicApp.normalizeKey("YOUTUBE_MUSIC"))
        assertEquals("org.esempio.player", MusicApp.normalizeKey("org.esempio.player"))
        assertNull(MusicApp.normalizeKey(null))
    }

    @Test
    fun `app note riconosciute dal pacchetto`() {
        assertEquals("Spotify", MusicApp.labelFor("com.spotify.music"))
        assertEquals("Deezer", MusicApp.findKnown("deezer.android.app")?.label)
        assertNull(MusicApp.findKnown("org.esempio.player"))
    }

    @Test
    fun `catalogo senza duplicati e con Spotify come predefinita`() {
        val packages = MusicApp.KNOWN.flatMap { it.packages }
        assertEquals(packages.size, packages.toSet().size)
        assertEquals("Spotify", MusicApp.KNOWN.first().label)
        assertTrue(MusicApp.KNOWN.all { it.key == it.packages.first() })
    }
}
