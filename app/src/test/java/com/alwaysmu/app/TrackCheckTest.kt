package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackCheckTest {

    private val min = 60_000L

    private fun info(title: String?, artist: String? = "Artista", pos: Long? = null, dur: Long? = null) =
        TrackInfo(title, artist, pos, dur)

    @Test
    fun `normalizzazione trim minuscolo spazi compattati`() {
        assertEquals("bohemian rhapsody", TrackCheck.normalize("  Bohemian   RHAPSODY \n"))
        assertNull(TrackCheck.normalize("   "))
        assertNull(TrackCheck.normalize(null))
    }

    @Test
    fun `stesso titolo normalizzato e stesso brano`() {
        assertEquals(
            TrackCheck.Result.SAME,
            TrackCheck.compare(info("Bohemian Rhapsody", pos = 60_000), info(" bohemian  rhapsody", pos = 65_000)),
        )
    }

    @Test
    fun `titolo o artista diversi sono un altro brano`() {
        assertEquals(TrackCheck.Result.DIFFERENT_TRACK, TrackCheck.compare(info("A"), info("B")))
        assertEquals(TrackCheck.Result.DIFFERENT_TRACK, TrackCheck.compare(info("A", "X"), info("A", "Y")))
        // Artista assente da una parte: decide solo il titolo.
        assertEquals(TrackCheck.Result.SAME, TrackCheck.compare(info("A", null), info("A", "Y")))
    }

    @Test
    fun `senza titolo il confronto e sconosciuto`() {
        assertEquals(TrackCheck.Result.UNKNOWN, TrackCheck.compare(info(null), info("A")))
        assertEquals(TrackCheck.Result.UNKNOWN, TrackCheck.compare(info("A"), info(" ")))
    }

    @Test
    fun `ripartito solo per contenuti lunghi tornati entro 10 s`() {
        // Podcast di 60 min a 25 min, dopo la ripresa a 3 s: ripartito.
        assertEquals(
            TrackCheck.Result.RESTARTED,
            TrackCheck.compare(info("Ep", pos = 25 * min, dur = 60 * min), info("Ep", pos = 3_000, dur = 60 * min)),
        )
        // Esattamente 10 s dopo: ancora ripartito; 10,001 s: no.
        assertEquals(
            TrackCheck.Result.RESTARTED,
            TrackCheck.compare(info("Ep", pos = 25 * min, dur = 60 * min), info("Ep", pos = 10_000)),
        )
        assertEquals(
            TrackCheck.Result.SAME,
            TrackCheck.compare(info("Ep", pos = 25 * min, dur = 60 * min), info("Ep", pos = 10_001)),
        )
        // Canzone di 4 min tornata all'inizio: non conta (contenuto breve).
        assertEquals(
            TrackCheck.Result.SAME,
            TrackCheck.compare(info("Song", pos = 3 * min, dur = 4 * min), info("Song", pos = 1_000)),
        )
        // Durata esattamente 10 min: lungo.
        assertEquals(
            TrackCheck.Result.RESTARTED,
            TrackCheck.compare(info("Ep", pos = 5 * min, dur = 10 * min), info("Ep", pos = 0)),
        )
    }

    @Test
    fun `durata ignota lunga solo con partenza oltre 10 min`() {
        assertEquals(
            TrackCheck.Result.RESTARTED,
            TrackCheck.compare(info("Ep", pos = 12 * min), info("Ep", pos = 2_000)),
        )
        assertEquals(
            TrackCheck.Result.SAME,
            TrackCheck.compare(info("Ep", pos = 9 * min), info("Ep", pos = 2_000)),
        )
    }

    @Test
    fun `gia vicino all'inizio o posizioni ignote non e ripartito`() {
        assertEquals(
            TrackCheck.Result.SAME,
            TrackCheck.compare(info("Ep", pos = 5_000, dur = 60 * min), info("Ep", pos = 1_000)),
        )
        assertEquals(TrackCheck.Result.SAME, TrackCheck.compare(info("Ep", dur = 60 * min), info("Ep", pos = 0)))
        assertEquals(TrackCheck.Result.SAME, TrackCheck.compare(info("Ep", pos = 25 * min, dur = 60 * min), info("Ep")))
    }

    @Test
    fun `tolleranza configurabile`() {
        val before = info("Ep", pos = 25 * min, dur = 60 * min)
        assertEquals(TrackCheck.Result.SAME, TrackCheck.compare(before, info("Ep", pos = 8_000), toleranceMs = 5_000))
        assertEquals(TrackCheck.Result.RESTARTED, TrackCheck.compare(before, info("Ep", pos = 4_000), toleranceMs = 5_000))
    }

    @Test
    fun `posizione attuale dal punto riportato`() {
        assertEquals(15_000L, TrackCheck.positionAt(10_000, 1_000, 6_000, 1f, playing = true))
        assertEquals(10_000L, TrackCheck.positionAt(10_000, 1_000, 6_000, 1f, playing = false))
        assertEquals(10_000L, TrackCheck.positionAt(10_000, 0, 6_000, 1f, playing = true))
        assertNull(TrackCheck.positionAt(null, 1_000, 6_000, 1f, playing = true))
        assertNull(TrackCheck.positionAt(-1, 1_000, 6_000, 1f, playing = true))
    }

    @Test
    fun `esito della riga TRK`() {
        val base = TrackBaseline('P', info("Ep", pos = 25 * min, dur = 60 * min))
        val stesso = TrackCheck.evaluate(base, info("Ep", pos = 25 * min + 5_000), false, finalStage = false)
        assertEquals(TrackVerdict("PSAME_TX_POS", 1, conclusive = true, warning = false), stesso)
        val ripartito = TrackCheck.evaluate(base, info("Ep", pos = 2_000), false, finalStage = false)
        assertEquals("PSAME_TX_RST", ripartito.detail)
        assertFalse(ripartito.conclusive)
        assertTrue(TrackCheck.evaluate(base, info("Ep", pos = 2_000), false, finalStage = true).warning)
        val altro = TrackCheck.evaluate(TrackBaseline('L', base.info), info("Altro"), false, true)
        assertEquals(TrackVerdict("LDIFF_TX", 0, conclusive = true, warning = true), altro)
        assertEquals("PUNK_NOIDENT", TrackCheck.evaluate(base, info(null), false, true).detail)
        assertEquals("POTHER_APP", TrackCheck.evaluate(base, null, true, true).detail)
        assertEquals("PUNK_NOAFTER", TrackCheck.evaluate(base, null, false, true).detail)
        assertEquals(TrackVerdict("NUNK_NOBASE", 0, true, false), TrackCheck.evaluate(null, null, false, false))
        for (v in listOf(stesso, ripartito, altro)) assertTrue(v.detail, v.detail in TrackCheck.DETAILS)
    }

    @Test
    fun `fasce dello scarto`() {
        val scarti: List<Long?> = listOf(null, 0L, 10_000L, 30_000L, 120_000L, 600_000L, 3_600_000L, 3_600_001L)
        assertEquals(listOf(0L, 1L, 1L, 2L, 3L, 4L, 5L, 6L), scarti.map { TrackCheck.bucket(it) })
    }

    // ---------- contatore AMTRK1 ----------

    private val spotify = "com.spotify.music"

    @Test
    fun `contatore andata e ritorno solo per la generazione corrente`() {
        val counts = TrackWarningsCodec.increment(TrackWarningsCodec.increment(emptyMap(), spotify), spotify)
        assertEquals(mapOf(spotify to 2), counts)
        val raw = TrackWarningsCodec.write(counts, 3)
        assertEquals("AMTRK1|3\n$spotify|2", raw)
        assertEquals(counts, TrackWarningsCodec.parse(raw, 3))
        // «Azzera metodi ricordati e registro» cambia la generazione: contatore azzerato.
        assertEquals(emptyMap<String, Int>(), TrackWarningsCodec.parse(raw, 4))
    }

    @Test
    fun `contatore scarta righe corrotte e testo libero`() {
        val raw = "AMTRK1|0\n$spotify|2\nBohemian Rhapsody|3\ncom.esempio.app|0\ncom.esempio.app|x\ncom.altra.app|5"
        assertEquals(mapOf(spotify to 2, "com.altra.app" to 5), TrackWarningsCodec.parse(raw, 0))
        assertEquals(emptyMap<String, Int>(), TrackWarningsCodec.parse("ALTRO|0\n$spotify|2", 0))
        assertEquals(emptyMap<String, Int>(), TrackWarningsCodec.parse(null, 0))
        assertFalse(TrackWarningsCodec.write(mapOf("Bohemian Rhapsody" to 1), 0).contains("Bohemian"))
    }

    @Test
    fun `contatore con tetti`() {
        var counts: Map<String, Int> = mapOf(spotify to TrackWarningsCodec.MAX_COUNT)
        counts = TrackWarningsCodec.increment(counts, spotify)
        assertEquals(TrackWarningsCodec.MAX_COUNT, counts[spotify])
        val many = (1..40).associate { "com.app.n$it" to 1 }
        val parsed = TrackWarningsCodec.parse(TrackWarningsCodec.write(many, 0), 0)
        assertEquals(TrackWarningsCodec.MAX_APPS, parsed.size)
        assertTrue("com.app.n40" in parsed)
    }
}
