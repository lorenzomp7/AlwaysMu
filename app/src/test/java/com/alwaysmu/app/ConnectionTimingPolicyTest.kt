package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionTimingPolicyTest {

    private val spotify = "com.spotify.music"
    private val otherApp = "deezer.android.app"

    @Test
    fun `senza abbastanza misure conserva la finestra attuale`() {
        val events = listOf(
            note(spotify, "SELF", 12_000L),
            note(spotify, "SELF", 15_000L),
        )

        assertEquals(
            10_000L,
            ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, events).connectionGraceMs,
        )
    }

    @Test
    fun `usa misure recenti della stessa app e solo ripartenze autonome`() {
        val events = listOf(
            note(spotify, "SELF", 12_000L),
            note(spotify, "SELF", 14_000L),
            note(spotify, "SELF", 16_000L),
            note(spotify, "CMD", 29_000L),
            note(spotify, "LATE", 28_000L),
            note(otherApp, "SELF", 25_000L),
        )

        assertEquals(
            17_000L,
            ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, events).connectionGraceMs,
        )
        assertEquals(
            10_000L,
            ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, events).pauseArmingGraceMs,
        )
    }

    @Test
    fun `non apprende per app che non riprendono da sole`() {
        val events = listOf(
            note(otherApp, "SELF", 20_000L),
            note(otherApp, "SELF", 25_000L),
            note(otherApp, "SELF", 28_000L),
        )

        assertEquals(
            0L,
            ConnectionTimingPolicy.timings(0, listOf(otherApp), otherApp, events).connectionGraceMs,
        )
    }

    @Test
    fun `usa solo le cinque misure autonome piu recenti`() {
        val events = listOf(
            note(spotify, "SELF", 29_000L),
            note(spotify, "SELF", 12_000L),
            note(spotify, "SELF", 13_000L),
            note(spotify, "SELF", 14_000L),
            note(spotify, "SELF", 15_000L),
            note(spotify, "SELF", 16_000L),
        )

        assertEquals(
            16_000L,
            ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, events).connectionGraceMs,
        )
    }

    @Test
    fun `classifica solo la ripartenza autonoma tempestiva come misura valida`() {
        assertEquals(
            "CMD",
            ConnectionTimingPolicy.noteDetail(
                commanded = true, timelySelfResume = true, selectedPackageMatches = true,
            ),
        )
        assertEquals(
            "SELF",
            ConnectionTimingPolicy.noteDetail(
                commanded = false, timelySelfResume = true, selectedPackageMatches = true,
            ),
        )
        assertEquals(
            "OTHER",
            ConnectionTimingPolicy.noteDetail(
                commanded = false, timelySelfResume = true, selectedPackageMatches = false,
            ),
        )
        assertEquals(
            "UNKNOWN",
            ConnectionTimingPolicy.noteDetail(
                commanded = false, timelySelfResume = true, selectedPackageMatches = null,
            ),
        )
        assertEquals(
            "LATE",
            ConnectionTimingPolicy.noteDetail(
                commanded = false, timelySelfResume = false, selectedPackageMatches = true,
            ),
        )
    }

    @Test
    fun `attesa scelta dall'utente resta il minimo e il massimo resta limitato`() {
        val events = listOf(
            note(spotify, "SELF", 12_000L),
            note(spotify, "SELF", 14_000L),
            note(spotify, "SELF", 16_000L),
        )

        assertEquals(
            20_000L,
            ConnectionTimingPolicy.timings(20, listOf(spotify), spotify, events).connectionGraceMs,
        )
        val slowEvents = events.map { it.copy(value = 40_000L) }
        assertEquals(
            30_000L,
            ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, slowEvents).connectionGraceMs,
        )
    }

    @Test
    fun `predefinita - packages risolto, vuota se non risolta, normale invariata`() {
        // Piano N° 42: alla connessione il servizio deriva resolvedPackage
        // una volta e passa packages = listOfNotNull(resolvedPackage) con
        // chiave = resolvedPackage (vuoti se non risolta), non
        // @default_music_app; per le chiavi normali packages resta
        // installedOrAllPackages e la chiave è quella scelta. Qui gli
        // ingressi sono quelli derivati da openConnectGrace (guardia in
        // scripts/test_default_music_app.py).
        val events = listOf(
            note(spotify, "SELF", 12_000L),
            note(spotify, "SELF", 14_000L),
            note(spotify, "SELF", 16_000L),
        )
        // Risolta: packages e chiave sul pacchetto vero, misure apprese.
        assertEquals(
            17_000L,
            ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, events).connectionGraceMs,
        )
        for (key in listOf(DefaultMusicAppPolicy.KEY, "")) {
            assertEquals(
                10_000L,
                ConnectionTimingPolicy.timings(0, listOf(spotify), key, events).connectionGraceMs,
            )
        }
        // Misure vecchie registrate sulla chiave speciale non si apprendono.
        val specialEvents = events.map { it.copy(pkg = DefaultMusicAppPolicy.KEY) }
        assertEquals(
            10_000L,
            ConnectionTimingPolicy.timings(0, listOf(spotify), spotify, specialEvents)
                .connectionGraceMs,
        )
        // Non risolta: packages vuota e chiave vuota, solo l'attesa
        // dell'utente (niente minimo da app auto-riprendente né misure).
        val unresolved = ConnectionTimingPolicy.timings(5, emptyList(), "", events)
        assertEquals(5_000L, unresolved.connectionGraceMs)
        assertEquals(5_000L, unresolved.pauseArmingGraceMs)
        assertEquals(
            0L,
            ConnectionTimingPolicy.timings(0, emptyList(), "", events).connectionGraceMs,
        )
        // Normale: packages da installedOrAllPackages e chiave scelta,
        // comportamento di sempre (Deezer non riprende da sola).
        val normalEvents = listOf(
            note(otherApp, "SELF", 12_000L),
            note(otherApp, "SELF", 14_000L),
            note(otherApp, "SELF", 16_000L),
        )
        assertEquals(
            5_000L,
            ConnectionTimingPolicy.timings(5, listOf(otherApp), otherApp, normalEvents)
                .connectionGraceMs,
        )
    }

    private fun note(pkg: String, detail: String, value: Long) =
        LogEvent(1_000L, LogType.FIRST_NOTE, pkg = pkg, detail = detail, value = value)
}
