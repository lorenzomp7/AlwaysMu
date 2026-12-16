package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionTimingPolicyTest {

    private val spotify = "com.spotify.music"
    private val deezer = "deezer.android.app"

    private fun timings(
        manual: Int? = null,
        general: Int = 0,
        packages: Collection<String> = listOf(deezer),
        samples: List<Long> = emptyList(),
    ) = ConnectionTimingPolicy.timings(manual, general, packages, samples)

    @Test
    fun `mediana con numero dispari di misure`() {
        assertEquals(7_000L, ConnectionTimingPolicy.median(listOf(9_000L, 6_000L, 7_000L)))
        assertEquals(5_000L, ConnectionTimingPolicy.median(listOf(5_000L)))
    }

    @Test
    fun `mediana con numero pari di misure e la media intera dei due centrali`() {
        assertEquals(7_000L, ConnectionTimingPolicy.median(listOf(8_000L, 5_000L, 9_000L, 6_000L)))
        assertEquals(1_001L, ConnectionTimingPolicy.median(listOf(1_000L, 1_003L)))
    }

    @Test
    fun `finestra imparata e la mediana piu 2 secondi`() {
        assertEquals(9_000L, ConnectionTimingPolicy.learnedWindowMs(listOf(6_900L, 7_000L, 7_200L, 6_800L, 7_500L)))
        assertEquals(6_000L, ConnectionTimingPolicy.learnedWindowMs(listOf(4_000L, 4_000L, 4_000L)))
    }

    @Test
    fun `finestra imparata resta tra 3 e 20 secondi`() {
        assertEquals(3_000L, ConnectionTimingPolicy.learnedWindowMs(listOf(0L, 100L, 200L)))
        assertEquals(20_000L, ConnectionTimingPolicy.learnedWindowMs(listOf(40_000L, 50_000L, 60_000L)))
        assertEquals(20_000L, ConnectionTimingPolicy.learnedWindowMs(listOf(18_000L, 18_000L, 18_000L)))
    }

    @Test
    fun `sotto 3 misure non c'e finestra imparata e vale quella generale`() {
        assertNull(ConnectionTimingPolicy.learnedWindowMs(emptyList()))
        assertNull(ConnectionTimingPolicy.learnedWindowMs(listOf(8_000L, 9_000L)))
        assertEquals(5_000L, timings(general = 5, samples = listOf(8_000L, 9_000L)).connectionGraceMs)
    }

    @Test
    fun `contano solo le ultime 10 misure`() {
        val old = List(5) { 30_000L }
        val recent = List(10) { 5_000L }
        assertEquals(7_000L, ConnectionTimingPolicy.learnedWindowMs(old + recent))
    }

    @Test
    fun `misure fuori scala sono scartate`() {
        assertNull(ConnectionTimingPolicy.learnedWindowMs(listOf(-1L, FirstNote.MAX_MS + 1, 5_000L)))
    }

    @Test
    fun `la finestra imparata vale sulla generale anche senza app che riprendono da sole`() {
        val samples = listOf(6_900L, 7_000L, 7_200L, 6_800L, 7_500L)
        assertEquals(9_000L, timings(general = 15, samples = samples).connectionGraceMs)
        assertEquals(9_000L, timings(packages = listOf(spotify), samples = samples).connectionGraceMs)
    }

    @Test
    fun `l'attesa imparata vale 3-20 secondi alla lettera anche per le app che riprendono da sole`() {
        // Niente minimo di 10 s per l'imparata (Piano N° 17, risposta di Lorenzo).
        assertEquals(
            4_000L,
            timings(packages = listOf(spotify), samples = listOf(1_000L, 2_000L, 2_000L)).connectionGraceMs,
        )
    }

    @Test
    fun `l'attesa fissata a mano vince su quella imparata`() {
        val samples = listOf(6_900L, 7_000L, 7_200L)
        assertEquals(4_000L, timings(manual = 4, general = 15, samples = samples).connectionGraceMs)
        assertEquals(0L, timings(manual = 0, general = 15, samples = samples).connectionGraceMs)
        // Con l'app che riprende da sola vale ancora il minimo di ConnectGrace.
        assertEquals(10_000L, timings(manual = 4, packages = listOf(spotify), samples = samples).connectionGraceMs)
    }

    @Test
    fun `senza misure vale la generale con il minimo delle app che riprendono da sole`() {
        assertEquals(0L, timings().connectionGraceMs)
        assertEquals(5_000L, timings(general = 5).connectionGraceMs)
        assertEquals(10_000L, timings(packages = listOf(spotify)).connectionGraceMs)
        assertEquals(5_000L, timings(general = 5, packages = emptyList()).connectionGraceMs)
    }

    @Test
    fun `la finestra per armare la pausa resta il valore generale`() {
        val samples = listOf(6_900L, 7_000L, 7_200L)
        assertEquals(5_000L, timings(general = 5, samples = samples).pauseArmingGraceMs)
        assertEquals(10_000L, timings(packages = listOf(spotify), samples = samples).pauseArmingGraceMs)
        assertEquals(5_000L, timings(manual = 3, general = 5, samples = samples).pauseArmingGraceMs)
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
}
