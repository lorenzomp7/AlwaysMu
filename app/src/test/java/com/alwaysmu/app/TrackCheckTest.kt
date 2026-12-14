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

    private fun ms(m: Long, s: Long) = m * min + s * 1_000

    private fun cmp(before: TrackInfo, after: TrackInfo, playedMin: Long = 15_000, playedMax: Long = 18_000) =
        TrackCheck.compare(before, after, playedMin, playedMax)

    private val set = "Set"
    private val base45 = TrackBaseline('P', info(set, pos = 45 * min, dur = 120 * min))

    private fun fin(after: TrackInfo?, pMin: Long = 15_000, pMax: Long = 18_000, base: TrackBaseline? = base45) =
        TrackCheck.evaluate(base, after, false, true, pMin, pMax)

    private fun st1(after: TrackInfo?, pMin: Long = 5_000, pMax: Long = 8_000, base: TrackBaseline? = base45) =
        TrackCheck.evaluate(base, after, false, false, pMin, pMax)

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
            cmp(info("Bohemian Rhapsody", pos = 60_000), info(" bohemian  rhapsody", pos = 65_000)),
        )
    }

    @Test
    fun `titolo o artista diversi sono un altro brano`() {
        assertEquals(TrackCheck.Result.DIFFERENT_TRACK, cmp(info("A"), info("B")))
        assertEquals(TrackCheck.Result.DIFFERENT_TRACK, cmp(info("A", "X"), info("A", "Y")))
        // Artista assente da una parte: decide solo il titolo.
        assertEquals(TrackCheck.Result.SAME, cmp(info("A", null), info("A", "Y")))
    }

    @Test
    fun `senza titolo il confronto e sconosciuto`() {
        assertEquals(TrackCheck.Result.UNKNOWN, cmp(info(null), info("A")))
        assertEquals(TrackCheck.Result.UNKNOWN, cmp(info("A"), info(" ")))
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
    fun `ripartito dallo stadio finale con posizioni realistiche`() {
        val after = info(set, pos = 6_000)
        val s1 = st1(after)
        assertEquals("PSAME_TX_RST", s1.detail)
        assertFalse(s1.conclusive)
        assertEquals(TrackVerdict("PSAME_TX_RST", 1_000, true, true), fin(info(set, pos = 16_000)))
        // Stadio slittato (telefono addormentato): 21 s dall'aggancio, 27 s dall'inizio.
        assertEquals("PSAME_TX_RST", fin(info(set, pos = 24_000), 21_000, 27_000).detail)
        assertTrue(fin(info(set, pos = 24_000), 21_000, 27_000).warning)
        // Durata ignota con partenza a 45 min: lungo.
        val noDur = TrackBaseline('P', info(set, pos = 45 * min))
        assertEquals(TrackVerdict("PSAME_TX_RST", 1_000, true, true), fin(info(set, pos = 16_000), base = noDur))
    }

    @Test
    fun `ripreso nello stesso punto e coerente e riporta la posizione`() {
        assertEquals(
            TrackVerdict("PSAME_TX_POS", ms(45, 2), true, false),
            st1(info(set, pos = ms(45, 7)), 5_000, 9_000),
        )
        assertEquals(
            TrackVerdict("PSAME_TX_POS", ms(45, 2), true, false),
            fin(info(set, pos = ms(45, 17))),
        )
        // Tentativo lento: 30 s di riproduzione al massimo.
        assertEquals(
            TrackCheck.Result.SAME,
            cmp(base45.info, info(set, pos = ms(45, 6)), 5_000, 30_000),
        )
        assertEquals("PSAME_TX_POS", st1(info(set, pos = ms(45, 6)), 5_000, 30_000).detail)
    }

    @Test
    fun `tolleranza di 10 s attorno alla posizione attesa`() {
        val b = 45 * min
        val before = info(set, pos = b, dur = 120 * min)
        assertEquals(TrackCheck.Result.SAME, cmp(before, info(set, pos = b + 25_000), 15_000, 15_000))
        assertEquals(TrackCheck.Result.FORWARD, cmp(before, info(set, pos = b + 25_001), 15_000, 15_000))
        assertEquals(TrackCheck.Result.SAME, cmp(before, info(set, pos = b + 5_000), 15_000, 15_000))
        assertEquals(TrackCheck.Result.BACK, cmp(before, info(set, pos = b + 4_999), 15_000, 15_000))
    }

    @Test
    fun `limite della ripartenza da zero`() {
        val before = info(set, pos = 45 * min, dur = 120 * min)
        assertEquals(TrackCheck.Result.RESTARTED, cmp(before, info(set, pos = 28_000)))
        assertEquals(TrackCheck.Result.BACK, cmp(before, info(set, pos = 28_001)))
    }

    @Test
    fun `indietro e avanti senza avviso`() {
        val back = fin(info(set, pos = ms(30, 16)))
        assertEquals(TrackVerdict("PSAME_TX_BACK", ms(30, 1), true, false), back)
        assertFalse(st1(info(set, pos = ms(30, 6))).conclusive)
        assertEquals("PSAME_TX_BACK", st1(info(set, pos = ms(30, 6))).detail)
        val fwd = fin(info(set, pos = ms(47, 0)))
        assertEquals("PSAME_TX_FWD", fwd.detail)
        assertFalse(fwd.warning)
        assertTrue(fwd.conclusive)
        assertFalse(st1(info(set, pos = ms(47, 0))).conclusive)
    }

    @Test
    fun `contenuto breve o durata ignota allo stadio finale`() {
        val song = TrackBaseline('P', info("Song", pos = 3 * min, dur = 4 * min))
        val short = fin(info("Song", pos = 16_000), base = song)
        assertEquals("PSAME_TX_BACK", short.detail)
        assertFalse(short.warning)
        val nine = TrackBaseline('P', info("Ep", pos = 9 * min))
        assertEquals("PSAME_TX_BACK", fin(info("Ep", pos = 16_000), base = nine).detail)
        val twelve = TrackBaseline('P', info("Ep", pos = 12 * min))
        assertEquals("PSAME_TX_RST", fin(info("Ep", pos = 16_000), base = twelve).detail)
    }

    @Test
    fun `altro brano e avviso senza posizione di ripresa`() {
        val altro = fin(info("Altro", pos = 16_000), base = TrackBaseline('L', base45.info))
        assertEquals(TrackVerdict("LDIFF_TX", 0, true, true), altro)
        assertFalse(st1(info("Altro", pos = 6_000), base = TrackBaseline('L', base45.info)).conclusive)
        assertEquals("PUNK_NOIDENT", fin(info(null)).detail)
        assertEquals("POTHER_APP", TrackCheck.evaluate(base45, null, true, true, 15_000, 18_000).detail)
        assertEquals("PUNK_NOAFTER", fin(null).detail)
        assertEquals(TrackVerdict("NUNK_NOBASE", 0, true, false), fin(null, base = null))
    }

    @Test
    fun `posizioni ignote o contenuto gia all'inizio sono lo stesso brano`() {
        assertEquals(TrackVerdict("PSAME_TX_POS", 0, true, false), fin(info(set)))
        val noBase = TrackBaseline('P', info(set, dur = 120 * min))
        assertEquals(TrackVerdict("PSAME_TX_POS", 0, true, false), fin(info(set), base = noBase))
        val early = TrackBaseline('P', info(set, pos = 5_000, dur = 120 * min))
        assertEquals("PSAME_TX_POS", fin(info(set, pos = 16_000), base = early).detail)
    }

    @Test
    fun `parametri sporchi come normalizzati`() {
        val after = info(set, pos = 45 * min)
        assertEquals(fin(after, 0, 0), fin(after, -5_000, -1_000))
        assertEquals("PSAME_TX_POS", fin(after, -5_000, -1_000).detail)
        val a2 = info(set, pos = 45 * min + 15_000)
        assertEquals(fin(a2, 15_000, 15_000), fin(a2, 15_000, 5_000))
    }

    @Test
    fun `dettagli del registro con BACK e FWD`() {
        assertTrue("PSAME_TX_BACK" in TrackCheck.DETAILS)
        assertTrue("LSAME_TX_FWD" in TrackCheck.DETAILS)
        for (d in TrackCheck.DETAILS) {
            assertTrue(d, d.length <= 16)
            assertTrue(d, EventLog.isValidDetail(d))
        }
        assertEquals(setOf("DIFF_TX", "SAME_TX_RST"), TrackCheck.WARNING_OUTCOMES)
    }

    private val now0 = 100_000_000_000L

    private fun saved(info: TrackInfo, pkg: String? = "a", ageMs: Long = 1_000, gen: Int? = 0, paused: Boolean = true) =
        SavedTrack(info, pkg ?: "", now0 - ageMs, gen ?: -1, paused)

    private fun choose(
        pre: TrackInfo?,
        last: TrackInfo?,
        paused: Boolean = true,
        followed: Boolean = true,
        lastPkg: String? = "a",
        ageMs: Long = 1_000,
        lastGen: Int? = 0,
    ): TrackBaseline? {
        val s = last?.let { saved(it, lastPkg, ageMs, lastGen, paused) }
        return TrackCheck.chooseBaseline(pre, s?.takeIf { paused }, s?.takeIf { !paused }, followed, "a", now0, 0)
    }

    @Test
    fun `brano di confronto prima quello salvato alla pausa`() {
        val last = info(set, pos = 45 * min, dur = 120 * min)
        // Sessione ferma: all'inizio del tentativo la posizione e 0.
        val pre = info(set, pos = 0, dur = 120 * min)
        val chosen = choose(pre, last)
        assertEquals(TrackBaseline('L', last), chosen)
        // Con la sola lettura iniziale la ripartenza non si vedrebbe.
        assertEquals("PSAME_TX_POS", fin(info(set, pos = 16_000), base = TrackBaseline('P', pre)).detail)
        assertEquals(TrackVerdict("LSAME_TX_RST", 1_000, true, true), fin(info(set, pos = 16_000), base = chosen))
        // Senza L vale quello letto prima del tentativo; senza titolo in L idem.
        assertEquals(TrackBaseline('P', pre), choose(pre, null))
        assertEquals(TrackBaseline('P', pre), choose(pre, info(null, pos = 1_000)))
        assertEquals(TrackBaseline('L', last), choose(null, last))
        assertNull(choose(null, null))
        assertNull(choose(info(null), null))
    }

    @Test
    fun `brano salvato alla pausa valido solo per app eta e generazione`() {
        val last = info(set, pos = 45 * min, dur = 120 * min)
        val pre = info("Altro", pos = 10_000)
        assertEquals('P', choose(pre, last, lastPkg = "b")!!.source)
        assertEquals('P', choose(pre, last, lastPkg = null)!!.source)
        assertEquals('L', choose(pre, last, ageMs = TrackCheck.LAST_MAX_AGE_MS)!!.source)
        assertEquals('P', choose(pre, last, ageMs = TrackCheck.LAST_MAX_AGE_MS + 1)!!.source)
        assertEquals('P', choose(pre, last, lastGen = 1)!!.source)
        assertEquals('P', choose(pre, last, lastGen = null)!!.source)
    }

    @Test
    fun `ultimo visto in riproduzione e solo un riferimento`() {
        val last = info(set, pos = 45 * min, dur = 120 * min)
        // Sessione fermata dopo: posizione 0 o titolo diverso, vale ancora L.
        assertEquals('L', choose(info(set, pos = 0), last, paused = false)!!.source)
        assertEquals('L', choose(info("Altro", pos = 99 * min), last, paused = false)!!.source)
        assertEquals('L', choose(null, last, paused = false)!!.source)
        // Lettura piu recente dello stesso brano oltre L: e piu vicina all'istante della fermata.
        val later = info(set, pos = 45 * min + 20_000)
        assertEquals(TrackBaseline('P', later), choose(later, last, paused = false))
        // Anche in pausa: stesso brano con P piu avanti (ripreso a mano) vale P.
        assertEquals(TrackBaseline('P', later), choose(later, last, paused = true))
    }

    @Test
    fun `ultimo visto non piu seguito vale solo se la lettura e lo stesso brano fermo`() {
        val last = info(set, pos = 45 * min, dur = 120 * min)
        // Caso D4: sessione ferma sullo stesso brano a posizione 0.
        assertEquals('L', choose(info(set, pos = 0), last, followed = false)!!.source)
        assertEquals('L', choose(null, last, followed = false)!!.source)
        // Brano diverso o posizione piu avanti: L e vecchio, vale la lettura attuale.
        assertEquals('P', choose(info("Altro", pos = 0), last, followed = false)!!.source)
        assertEquals('P', choose(info(set, pos = 50 * min), last, followed = false)!!.source)
        assertEquals('P', choose(info(set, pos = 20 * min), last, followed = false)!!.source)
        assertEquals('P', choose(info(set), last, followed = false)!!.source)
        // Seguito: L resta il riferimento anche con un brano diverso in P.
        assertEquals('L', choose(info("Altro", pos = 0), last, followed = true)!!.source)
        // Nessun falso avviso: L di un altro brano non seguito, ora un altro brano in P.
        val base = choose(info("Altro", pos = 3_000), last, followed = false)
        assertEquals("PSAME_TX_POS", fin(info("Altro", pos = 18_000), base = base).detail)
    }

    @Test
    fun `si osserva il tentativo riuscito e la ripresa da sola solo se tempestiva dell'app scelta ferma`() {
        fun self(
            eligible: Boolean = true, pkg: String = "a", already: Boolean = false,
            paused: Boolean = true, matches: Boolean = true, timely: Boolean = true, samePkg: Boolean = true,
        ) = TrackCheck.observes(
            eligible, pkg, fromAttempt = false, selfAfterConnect = true, alreadyObserved = already,
            pausedAtConnect = paused, selectedMatches = matches, timely = timely, samePackage = samePkg,
        )
        // Tentativo riuscito (comandato o no): si osserva sempre, con accesso e pacchetto.
        assertTrue(TrackCheck.observes(true, "a", fromAttempt = true, alreadyObserved = true))
        assertFalse(TrackCheck.observes(false, "a", fromAttempt = true))
        assertFalse(TrackCheck.observes(true, "", fromAttempt = true))
        // Ripresa tempestiva dell'app scelta, ferma alla connessione: una volta.
        assertTrue(self())
        assertFalse(self(already = true))
        // Gia in riproduzione alla connessione, altra app, ripresa tardiva: nessuna osservazione.
        assertFalse(self(paused = false))
        assertFalse(self(matches = false))
        assertFalse(self(timely = false))
        assertFalse(self(eligible = false))
        assertFalse(self(pkg = ""))
        // Riferimento letto per un altro pacchetto di quello osservato.
        assertFalse(self(samePkg = false))
        // Tentativo partito da solo (senza comandi): solo se suona l'app scelta.
        assertTrue(TrackCheck.observes(true, "a", fromAttempt = true, commanded = false, selectedMatches = true))
        assertFalse(TrackCheck.observes(true, "a", fromAttempt = true, commanded = false, selectedMatches = false))
        assertTrue(TrackCheck.observes(true, "a", fromAttempt = true, commanded = true, selectedMatches = false))
        // Musica gia in corso senza connessione ne tentativo.
        assertFalse(TrackCheck.observes(true, "a", fromAttempt = false, selfAfterConnect = false))
    }

    @Test
    fun `il brano salvato in pausa non e sovrascritto dalla ripresa`() {
        val pausedAt45 = saved(info(set, pos = 45 * min, dur = 120 * min), ageMs = 600_000)
        // L'app e ripartita prima che AlwaysMu vedesse la connessione: ultimo visto = PLAYING a 3 s.
        val playing = saved(info(set, pos = 3_000, dur = 120 * min), ageMs = 1_000, paused = false)
        val pre = info(set, pos = 3_000, dur = 120 * min)
        val base = TrackCheck.chooseBaseline(pre, pausedAt45, playing, true, "a", now0, 0)
        assertEquals(TrackBaseline('L', pausedAt45.info), base)
        assertEquals("LSAME_TX_RST", fin(info(set, pos = 16_000), base = base).detail)
        // Senza il salvato in pausa vale il PLAYING (comportamento di prima, posizione gia 3 s).
        assertEquals(TrackBaseline('L', playing.info), TrackCheck.chooseBaseline(pre, null, playing, true, "a", now0, 0))
        // Pausa vecchia di oltre 24 h o di un'altra app: non vale.
        val old = pausedAt45.copy(atMs = now0 - TrackCheck.LAST_MAX_AGE_MS - 1)
        assertEquals('P', TrackCheck.chooseBaseline(pre, old, null, true, "a", now0, 0)!!.source)
        assertEquals('P', TrackCheck.chooseBaseline(pre, pausedAt45.copy(pkg = "b"), null, true, "a", now0, 0)!!.source)
    }

    @Test
    fun `ultimo visto piu recente di un altro brano vince sulla pausa vecchia`() {
        val pausedX = saved(info("X", pos = 10 * min, dur = 120 * min), ageMs = 3_600_000)
        val playingY = saved(info("Y", pos = 20 * min, dur = 120 * min), ageMs = 600_000, paused = false)
        // (a) sessione fermata dopo: P = Y a 0 oppure nullo. Il riferimento non e X, niente falso avviso.
        for (pre in listOf(info("Y", pos = 0, dur = 120 * min), null)) {
            val base = TrackCheck.chooseBaseline(pre, pausedX, playingY, true, "a", now0, 0)
            assertEquals(TrackBaseline('L', playingY.info), base)
            assertEquals("LSAME_TX_POS", fin(info("Y", pos = ms(20, 16)), base = base).detail)
            assertFalse(fin(info("Y", pos = ms(20, 16)), base = base).warning)
        }
        // Y gia piu avanti in P: vale P.
        val ahead = info("Y", pos = 30 * min, dur = 120 * min)
        assertEquals(TrackBaseline('P', ahead), TrackCheck.chooseBaseline(ahead, pausedX, playingY, true, "a", now0, 0))
        // Ultimo visto piu vecchio della pausa, o stesso brano: resta la pausa.
        val olderY = playingY.copy(atMs = pausedX.atMs - 1)
        assertEquals(TrackBaseline('L', pausedX.info), TrackCheck.chooseBaseline(null, pausedX, olderY, true, "a", now0, 0))
        val sameX = saved(info("X", pos = 2_000, dur = 120 * min), ageMs = 1_000, paused = false)
        assertEquals(TrackBaseline('L', pausedX.info), TrackCheck.chooseBaseline(null, pausedX, sameX, true, "a", now0, 0))
    }

    @Test
    fun `ripreso a mano oltre la pausa vale la lettura attuale`() {
        // (b) pausa X a 10:00, poi riproduzione; P = X a 45:00, ripresa a 45:00: nessun salto avanti.
        val pausedX = saved(info("X", pos = 10 * min, dur = 120 * min), ageMs = 3_600_000)
        val playingX = saved(info("X", pos = 44 * min, dur = 120 * min), ageMs = 300_000, paused = false)
        val pre = info("X", pos = 45 * min, dur = 120 * min)
        val base = TrackCheck.chooseBaseline(pre, pausedX, playingX, true, "a", now0, 0)
        assertEquals(TrackBaseline('P', pre), base)
        assertEquals("PSAME_TX_POS", fin(info("X", pos = ms(45, 16)), base = base).detail)
    }

    @Test
    fun `posizione di ripresa minima 7 ms se nota e 0 solo se ignota`() {
        // Buffering: osservata 3 s con 15 s di riproduzione attesa.
        val v = fin(info(set, pos = 3_000))
        assertEquals(TrackCheck.MIN_RESUME_MS, v.resumeAtMs)
        assertEquals("PSAME_TX_RST", v.detail)
        assertEquals(0L, fin(info(set)).resumeAtMs)
        assertEquals(0L, fin(info("Altro", pos = 3_000)).resumeAtMs)
        assertEquals("ripreso a 00:00", EventLogFormat.text(
            LogEvent(1L, LogType.TRACK, "com.spotify.music", v.detail, v.resumeAtMs),
        ).substringAfterLast(", "))
    }

    @Test
    fun `ripartenza da zero dopo musica ripartita da sola alla connessione`() {
        // Riferimento letto alla connessione: la sessione e ferma a 0, L e quello della pausa.
        val base = choose(info(set, pos = 0), info(set, pos = 45 * min, dur = 120 * min))
        // Musica vista suonare a 12 s dalla connessione, stadio finale a +15 s: 12 e 27 s.
        assertEquals(TrackVerdict("LSAME_TX_RST", 3_000, true, true), fin(info(set, pos = 18_000), 15_000, 27_000, base))
        assertEquals("LSAME_TX_RST", st1(info(set, pos = 8_000), 5_000, 17_000, base).detail)
        assertFalse(st1(info(set, pos = 8_000), 5_000, 17_000, base).conclusive)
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
