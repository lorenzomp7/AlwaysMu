package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

/**
 * QA ondata 3: voci 16 (elenco di fasce di silenzio) e 13 (azione quando non c'è niente da
 * riprendere, per profilo), integrate in main_muse al commit 34790a1. Solo logica pura.
 */
class QaOndata3Test {

    private val rome = ZoneId.of("Europe/Rome")
    private val utc = ZoneId.of("UTC")
    private val minute = 60_000L
    private val day = 24 * 60 * minute

    private fun at(zone: ZoneId, y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    private fun sched(vararg w: QuietWindow) = QuietSchedule(enabled = true, windows = w.toList())

    // ------------------------------------------------------------------
    // 16 Oracolo a forza bruta: ora locale → minuto della settimana
    // ------------------------------------------------------------------

    /** Definizione indipendente: minuto della settimana locale dentro un'occorrenza [inizio, fine). */
    private fun oracleQuiet(ws: List<QuietWindow>, t: Long, zone: ZoneId): Boolean {
        val instant = Instant.ofEpochMilli(t)
        val offsetSec = zone.rules.getOffset(instant).totalSeconds.toLong()
        val localSec = Math.floorDiv(t, 1000L) + offsetSec
        val localMin = Math.floorDiv(localSec, 60L)
        // 1970-01-01 è giovedì (indice 3 con lunedì = 0).
        val mow = Math.floorMod(localMin + 3L * 1440, 10080L).toInt()
        for (w in ws) for (d in 0..6) {
            if (w.daysMask and (1 shl d) == 0) continue
            val s = d * 1440 + w.startMinute
            val len = if (w.endMinute > w.startMinute) w.endMinute - w.startMinute
            else w.endMinute + 1440 - w.startMinute
            if (Math.floorMod(mow - s, 10080) < len) return true
        }
        return false
    }

    private val interesting = listOf(0, 1, 30, 60, 90, 120, 150, 179, 180, 210, 420, 540, 720, 1320, 1380, 1438, 1439)

    private fun randomWindow(r: Random, pool: List<Int>): QuietWindow {
        fun pick() = if (r.nextInt(4) == 0) r.nextInt(1440) else pool[r.nextInt(pool.size)]
        val s = pick()
        var e = pick()
        if (e == s) e = (s + 1 + r.nextInt(1438)) % 1440
        val days = when (r.nextInt(7)) {
            0 -> QuietHoursPolicy.ALL_DAYS
            1 -> 0b0011111
            2 -> 0b1100000
            3 -> 1 shl r.nextInt(7)
            else -> 1 + r.nextInt(127)
        }
        return QuietWindow(s, e, days)
    }

    private fun randomSchedule(r: Random): QuietSchedule {
        val n = 1 + r.nextInt(QuietHoursPolicy.MAX_WINDOWS)
        val ws = mutableListOf<QuietWindow>()
        repeat(n) {
            // Spesso una fascia parte dove finisce un'altra: catene che si toccano.
            val pool = if (ws.isNotEmpty() && r.nextBoolean()) interesting + ws.map { it.endMinute } + ws.map { it.startMinute } else interesting
            ws += randomWindow(r, pool)
        }
        return QuietSchedule(true, ws)
    }

    /**
     * Confronto con l'oracolo minuto per minuto su una settimana da [weekStartMs]: isQuiet a ogni
     * minuto e, a campione (anche a secondi non interi), nextTransitionMs, quietUntilMs e state
     * contro il primo cambio dell'oracolo; proprietà: nel futuro, entro 8 giorni, cambio vero.
     */
    private fun checkAgainstOracle(zone: ZoneId, weekStartMs: Long, seed: Int, schedules: Int) {
        val r = Random(seed)
        val t0 = weekStartMs - 2 * day
        val n = (20 * day / minute).toInt()
        repeat(schedules) { k ->
            val s = randomSchedule(r)
            val q = BooleanArray(n) { oracleQuiet(s.windows, t0 + it * minute, zone) }
            val next = IntArray(n)
            next[n - 1] = -1
            for (i in n - 2 downTo 0) next[i] = if (q[i + 1] != q[i]) i + 1 else next[i + 1]
            val first = (2 * day / minute).toInt()
            val last = (9 * day / minute).toInt()
            for (i in first until last) {
                val t = t0 + i * minute
                assertEquals("$zone #$k $s t=${Instant.ofEpochMilli(t)}", q[i], QuietHoursPolicy.isQuiet(s, t, zone))
            }
            var i = first
            var j = 0
            while (i < last) {
                val t = t0 + i * minute + (j % 4) * 15_000L
                val expected = next[i].takeIf { it >= 0 }?.let { t0 + it * minute }
                val ctx = "$zone #$k $s now=${Instant.ofEpochMilli(t)}"
                val got = QuietHoursPolicy.nextTransitionMs(s, t, zone)
                assertEquals(ctx, expected, got)
                if (got != null) {
                    assertTrue(ctx, got > t)
                    assertTrue(ctx, got - t <= 8 * day)
                    assertTrue(ctx, QuietHoursPolicy.isQuiet(s, got, zone) != QuietHoursPolicy.isQuiet(s, t, zone))
                }
                assertEquals(ctx, if (q[i]) expected else null, QuietHoursPolicy.quietUntilMs(s, t, zone))
                assertEquals(ctx, QuietState(q[i], expected), QuietHoursPolicy.state(s, t, zone))
                i += 11
                j++
            }
        }
    }

    @Test
    fun `16 oracolo - fasce casuali, settimana senza ora legale (UTC)`() =
        checkAgainstOracle(utc, at(utc, 2026, 1, 5, 0), seed = 16_001, schedules = 30)

    @Test
    fun `16 oracolo - fasce casuali, Europe Rome in gennaio`() =
        checkAgainstOracle(rome, at(rome, 2026, 1, 5, 0), seed = 16_002, schedules = 30)

    @Test
    fun `16 oracolo - fasce casuali, Europe Rome settimana dell ora legale di marzo`() =
        checkAgainstOracle(rome, at(rome, 2026, 3, 23, 0), seed = 16_003, schedules = 40)

    @Test
    fun `16 oracolo - fasce casuali, Europe Rome settimana del ritorno all ora solare di ottobre`() =
        checkAgainstOracle(rome, at(rome, 2026, 10, 19, 0), seed = 16_004, schedules = 40)

    @Test
    fun `16 oracolo - fuso con ora legale di 30 minuti (Australia Lord_Howe, aprile)`() {
        val z = ZoneId.of("Australia/Lord_Howe")
        checkAgainstOracle(z, at(z, 2026, 3, 30, 0), seed = 16_005, schedules = 20)
    }

    @Test
    fun `16 oracolo - ora legale a mezzanotte (America Santiago, settembre - la mezzanotte non esiste)`() {
        val z = ZoneId.of("America/Santiago")
        checkAgainstOracle(z, at(z, 2026, 8, 31, 0), seed = 16_006, schedules = 20)
    }

    @Test
    fun `16 oracolo - ora solare a mezzanotte (America Havana, novembre - la mezzanotte si ripete)`() {
        val z = ZoneId.of("America/Havana")
        checkAgainstOracle(z, at(z, 2026, 10, 26, 0), seed = 16_007, schedules = 20)
    }

    // ------------------------------------------------------------------
    // 16 Casi scelti
    // ------------------------------------------------------------------

    @Test
    fun `16 catena di fasce attraverso piu giorni - fine al primo buco, giorni dopo`() {
        // 12:00–00:00 tutti i giorni + 00:00–12:00 lun–ven: silenzio da domenica 12:00 a sabato 00:00.
        val s = sched(QuietWindow(720, 0, QuietHoursPolicy.ALL_DAYS), QuietWindow(0, 720, 0b0011111))
        val mon = at(rome, 2026, 1, 5, 1)
        val sat0 = at(rome, 2026, 1, 10, 0)
        assertTrue(QuietHoursPolicy.isQuiet(s, mon, rome))
        assertEquals(sat0, QuietHoursPolicy.quietUntilMs(s, mon, rome))
        assertEquals(at(rome, 2026, 1, 10, 12), QuietHoursPolicy.nextTransitionMs(s, sat0, rome))
        // Domenica 00:00–12:00 libera, poi la catena riparte.
        assertEquals(at(rome, 2026, 1, 11, 12), QuietHoursPolicy.nextTransitionMs(s, at(rome, 2026, 1, 11, 0), rome))
    }

    @Test
    fun `16 fasce che coprono tutta la settimana - sempre silenzio, nessun cambio e nessuna fine`() {
        val s = sched(QuietWindow(720, 0, QuietHoursPolicy.ALL_DAYS), QuietWindow(0, 720, QuietHoursPolicy.ALL_DAYS))
        var t = at(rome, 2026, 3, 23, 0)
        repeat(7 * 24) {
            assertTrue(QuietHoursPolicy.isQuiet(s, t, rome))
            assertNull(QuietHoursPolicy.nextTransitionMs(s, t, rome))
            assertNull(QuietHoursPolicy.quietUntilMs(s, t, rome))
            t += 60 * minute
        }
    }

    @Test
    fun `16 fascia piu lunga possibile 00 00-23 59 - un minuto libero al giorno`() {
        val s = sched(QuietWindow(0, 1439, QuietHoursPolicy.ALL_DAYS))
        val noon = at(rome, 2026, 1, 7, 12)
        assertEquals(at(rome, 2026, 1, 7, 23, 59), QuietHoursPolicy.quietUntilMs(s, noon, rome))
        assertEquals(at(rome, 2026, 1, 8, 0), QuietHoursPolicy.nextTransitionMs(s, at(rome, 2026, 1, 7, 23, 59), rome))
        // 23:59–00:59 (notturna di 23 ore e 1 minuto... no: 60 minuti) come controllo del senso.
        val wrap = sched(QuietWindow(1439, 59, QuietHoursPolicy.ALL_DAYS))
        assertTrue(QuietHoursPolicy.isQuiet(wrap, at(rome, 2026, 1, 8, 0, 30), rome))
        assertFalse(QuietHoursPolicy.isQuiet(wrap, at(rome, 2026, 1, 8, 0, 59), rome))
    }

    @Test
    fun `16 fascia di 24 ore e di 0 minuti (inizio = fine) - invalida, l elenco intero non vale (fail-open)`() {
        for (m in listOf(0, 420, 1439)) {
            val w = QuietWindow(m, m, QuietHoursPolicy.ALL_DAYS)
            assertFalse(QuietHoursPolicy.isValid(w))
            val good = QuietWindow(0, 1439, QuietHoursPolicy.ALL_DAYS)
            // Comportamento documentato: una fascia invalida spegne tutto l'elenco.
            val mixed = sched(good, w)
            assertFalse(QuietHoursPolicy.isValid(mixed))
            assertFalse(QuietHoursPolicy.isQuiet(mixed, at(rome, 2026, 1, 7, 12), rome))
            assertNull(QuietHoursPolicy.nextTransitionMs(mixed, at(rome, 2026, 1, 7, 12), rome))
            // Il codec non la rilegge mai: la riga si scarta da sola.
            assertEquals(listOf(good), QuietScheduleCodec.read("AMQH1\n0;1439;127\n$m;$m;127"))
        }
    }

    @Test
    fun `16 giorni vuoti, bit oltre la domenica e minuti fuori intervallo - invalidi`() {
        val bad = listOf(
            QuietWindow(60, 120, 0), QuietWindow(60, 120, 128), QuietWindow(60, 120, 255), QuietWindow(60, 120, -1),
            QuietWindow(-1, 120, 1), QuietWindow(60, 1440, 1), QuietWindow(1440, 60, 1), QuietWindow(60, -5, 1),
            QuietWindow(Int.MIN_VALUE, 0, 1), QuietWindow(0, Int.MAX_VALUE, 1),
        )
        for (w in bad) {
            assertFalse("$w", QuietHoursPolicy.isValid(w))
            assertFalse("$w", QuietHoursPolicy.isQuiet(sched(w), at(rome, 2026, 1, 5, 1, 30), rome))
            assertNull("$w", QuietHoursPolicy.nextTransitionMs(sched(w), at(rome, 2026, 1, 5, 1, 30), rome))
        }
    }

    @Test
    fun `16 tutti i giorni e fine settimana - notturna del venerdi copre il sabato mattina, quella di domenica il lunedi`() {
        val weekend = sched(QuietWindow(23 * 60, 9 * 60, 0b1100000)) // sab e dom, notturna
        // Venerdì 9 gennaio 23:30: la fascia del venerdì non c'è.
        assertFalse(QuietHoursPolicy.isQuiet(weekend, at(rome, 2026, 1, 9, 23, 30), rome))
        // Sabato 08:00: la notte è iniziata di venerdì, non scelto.
        assertFalse(QuietHoursPolicy.isQuiet(weekend, at(rome, 2026, 1, 10, 8), rome))
        // Lunedì 08:00: la notte è iniziata di domenica, scelta.
        assertTrue(QuietHoursPolicy.isQuiet(weekend, at(rome, 2026, 1, 12, 8), rome))
        assertEquals(at(rome, 2026, 1, 12, 9), QuietHoursPolicy.quietUntilMs(weekend, at(rome, 2026, 1, 12, 8), rome))
        // Prossimo inizio da lunedì 09:00: sabato 23:00.
        assertEquals(at(rome, 2026, 1, 17, 23), QuietHoursPolicy.nextTransitionMs(weekend, at(rome, 2026, 1, 12, 9), rome))
    }

    @Test
    fun `16 marzo - fasce separate solo dal buco dell ora legale si uniscono`() {
        // Domenica 29 marzo 2026: 02:00 → 03:00. 00:00–02:30 e 03:00–06:00 di domenica si toccano.
        val s = sched(QuietWindow(0, 150, 1 shl 6), QuietWindow(180, 360, 1 shl 6))
        val t = at(rome, 2026, 3, 29, 1)
        assertTrue(QuietHoursPolicy.isQuiet(s, t, rome))
        assertEquals(at(rome, 2026, 3, 29, 6), QuietHoursPolicy.quietUntilMs(s, t, rome))
        // Una fascia tutta nel buco (02:00–02:30) quel giorno non vale mai e non dà cambi.
        val gap = sched(QuietWindow(120, 150, 1 shl 6))
        var x = at(rome, 2026, 3, 29, 0)
        while (x < at(rome, 2026, 3, 29, 5)) {
            assertFalse(QuietHoursPolicy.isQuiet(gap, x, rome))
            x += minute
        }
        assertEquals(at(rome, 2026, 4, 5, 2), QuietHoursPolicy.nextTransitionMs(gap, at(rome, 2026, 3, 29, 0), rome))
    }

    @Test
    fun `16 ottobre - l ora ripetuta vale due volte, anche con la notturna e con due fasce`() {
        // Domenica 25 ottobre 2026: 03:00 CEST → 02:00 CET.
        val cest = java.time.ZoneOffset.ofHours(2)
        val cet = java.time.ZoneOffset.ofHours(1)
        fun inst(h: Int, m: Int, off: java.time.ZoneOffset) =
            java.time.OffsetDateTime.of(2026, 10, 25, h, m, 0, 0, off).toInstant().toEpochMilli()
        val s = sched(QuietWindow(120, 150, 1 shl 6))
        assertTrue(QuietHoursPolicy.isQuiet(s, inst(2, 10, cest), rome))
        assertEquals(inst(2, 30, cest), QuietHoursPolicy.quietUntilMs(s, inst(2, 10, cest), rome))
        assertEquals(inst(2, 0, cet), QuietHoursPolicy.nextTransitionMs(s, inst(2, 30, cest), rome))
        assertEquals(inst(2, 30, cet), QuietHoursPolicy.quietUntilMs(s, inst(2, 10, cet), rome))
        // Notturna di sabato 22:00–02:30 più 02:30–05:00 di domenica: un solo silenzio fino alle 05:00 CET.
        val chain = sched(QuietWindow(22 * 60, 150, 1 shl 5), QuietWindow(150, 300, 1 shl 6))
        assertEquals(inst(5, 0, cet), QuietHoursPolicy.quietUntilMs(chain, at(rome, 2026, 10, 24, 23), rome))
    }

    @Test
    fun `16 fromLegacy - equivalente alla fascia singola su configurazioni casuali, anche con l ora legale`() {
        val r = Random(16_010)
        repeat(40) {
            val w = randomWindow(r, interesting)
            val legacy = QuietHours(r.nextInt(5) != 0, w.startMinute, w.endMinute, w.daysMask)
            val s = QuietHoursPolicy.fromLegacy(legacy)
            assertEquals(legacy.enabled, s.enabled)
            assertEquals(listOf(QuietWindow(legacy.startMinute, legacy.endMinute, legacy.daysMask)), s.windows)
            for (start in listOf(at(rome, 2026, 3, 23, 0), at(rome, 2026, 10, 19, 0))) {
                var t = start
                while (t < start + 7 * day) {
                    assertEquals("$legacy", QuietHoursPolicy.isQuiet(legacy, t, rome), QuietHoursPolicy.isQuiet(s, t, rome))
                    assertEquals("$legacy", QuietHoursPolicy.nextTransitionMs(legacy, t, rome), QuietHoursPolicy.nextTransitionMs(s, t, rome))
                    t += 37 * minute
                }
            }
        }
        // Una fascia singola invalida resta invalida (mai silenzio) anche come elenco.
        val bad = QuietHoursPolicy.fromLegacy(QuietHours(true, 60, 60, 127))
        assertFalse(QuietHoursPolicy.isQuiet(bad, at(rome, 2026, 1, 5, 1), rome))
    }

    // ------------------------------------------------------------------
    // 16 QuietScheduleCodec (AMQH1)
    // ------------------------------------------------------------------

    @Test
    fun `16 codec - andata e ritorno su elenchi casuali da 0 a 6 fasce`() {
        val r = Random(16_020)
        repeat(300) {
            val n = r.nextInt(QuietHoursPolicy.MAX_WINDOWS + 1)
            val ws = List(n) { randomWindow(r, interesting) }
            assertEquals(ws, QuietScheduleCodec.read(QuietScheduleCodec.write(ws)))
        }
        // Duplicati conservati, ordine conservato.
        val d = listOf(QuietWindow(1, 2, 3), QuietWindow(1, 2, 3), QuietWindow(0, 1439, 127))
        assertEquals(d, QuietScheduleCodec.read(QuietScheduleCodec.write(d)))
    }

    @Test
    fun `16 codec - oltre 6 fasce la scrittura tiene le prime 6`() {
        val ws = List(9) { QuietWindow(it, it + 100, 127) }
        val back = QuietScheduleCodec.read(QuietScheduleCodec.write(ws))
        assertEquals(ws.take(QuietHoursPolicy.MAX_WINDOWS), back)
        assertTrue(QuietHoursPolicy.isValid(QuietSchedule(true, back!!)))
    }

    @Test
    fun `16 codec - righe corrotte, valori fuori intervallo, CRLF e righe vuote`() {
        val raw = listOf(
            "AMQH1\r",
            "60;120;1\r", // CRLF di Windows: valida
            "", "   ",
            "-1;120;1", "1440;120;1", "60;1440;1", "60;120;0", "60;120;128", "60;120;-1",
            "60;60;1", "60;120", "60;120;1;9", ";;", "a;b;c", "60 ;120;1", "60; 120;1",
            "99999999999;1;1", "0x10;20;1", "1e2;20;1",
            "  0;1439;127  ",
        ).joinToString("\n")
        assertEquals(listOf(QuietWindow(60, 120, 1), QuietWindow(0, 1439, 127)), QuietScheduleCodec.read(raw))
    }

    @Test
    fun `16 codec - intestazione sconosciuta o assente = null, solo intestazione = elenco vuoto`() {
        for (h in listOf("AMQH2", "amqh1", "AMQH", "AMQH10", "AMQH1;", "XAMQH1", "AMDEV8", "60;120;1", "\n60;120;1")) {
            assertNull(h, QuietScheduleCodec.read("$h\n60;120;1"))
        }
        assertNull(QuietScheduleCodec.read("\nAMQH1\n60;120;1"))
        // Spazi intorno all'intestazione tollerati.
        assertEquals(listOf(QuietWindow(60, 120, 1)), QuietScheduleCodec.read(" AMQH1 \n60;120;1"))
        // Solo intestazione o tutte le righe scartate: elenco vuoto (non null) = nessun silenzio,
        // la fascia singola delle versioni precedenti non si ripesca (comportamento documentato).
        assertEquals(emptyList<QuietWindow>(), QuietScheduleCodec.read("AMQH1"))
        assertEquals(emptyList<QuietWindow>(), QuietScheduleCodec.read("AMQH1\nx;y;z\n60;60;1"))
        assertFalse(QuietHoursPolicy.isQuiet(QuietSchedule(true, emptyList()), at(rome, 2026, 1, 5, 1), rome))
    }

    @Test
    fun `16 codec - righe valide oltre la sesta ignorate anche se le prime sono scartate`() {
        val raw = "AMQH1\n" + (listOf("bad", "1;1;1") + (1..8).map { "$it;${it + 10};127" }).joinToString("\n")
        val back = QuietScheduleCodec.read(raw)!!
        assertEquals(6, back.size)
        assertEquals(QuietWindow(1, 11, 127), back.first())
        assertEquals(QuietWindow(6, 16, 127), back.last())
    }

    @Test
    fun `16 codec - il segno piu esplicito si accetta (lettura permissiva, comportamento documentato)`() {
        assertEquals(listOf(QuietWindow(60, 120, 1)), QuietScheduleCodec.read("AMQH1\n+60;+120;+1"))
    }

    // ------------------------------------------------------------------
    // 13 EmptyResumePolicy.resolve: matrice completa
    // ------------------------------------------------------------------

    private val goodUri = "spotify:playlist:abc"
    private val uris = listOf<String?>(
        null, "", "   ", goodUri, " $goodUri\t", "tel:123", "SPOTIFY:playlist:abc",
        "https://open.spotify.com/playlist/x", "HTTPS://OPEN.SPOTIFY.COM:443/playlist/x", "http://open.spotify.com/x",
        "deezer:", "intent:#Intent;end",
    )

    @Test
    fun `13 resolve - matrice completa profilo x opt-in x URI`() {
        val profiles = listOf<EmptyAction?>(null) + EmptyAction.entries
        for (p in profiles) for (optIn in listOf(false, true)) for (u in uris) {
            val expected = when (p) {
                null -> if (optIn) EmptyResume.Search else EmptyResume.None
                EmptyAction.NOTHING -> EmptyResume.None
                EmptyAction.PLAY_SOMETHING -> EmptyResume.Search
                EmptyAction.PLAYLIST -> PlaylistUriPolicy.validate(u)?.let { EmptyResume.Playlist(it) } ?: EmptyResume.None
            }
            val got = EmptyResumePolicy.resolve(p, optIn, u)
            assertEquals("$p $optIn $u", expected, got)
            if (got is EmptyResume.Playlist) assertEquals(got.uri, PlaylistUriPolicy.validate(got.uri))
        }
        assertEquals(EmptyResume.Playlist("https://open.spotify.com/playlist/x"),
            EmptyResumePolicy.resolve(EmptyAction.PLAYLIST, false, "HTTPS://OPEN.SPOTIFY.COM:443/playlist/x"))
    }

    // ------------------------------------------------------------------
    // 13 EmptyCommandPolicy.decide: matrice completa e tetto
    // ------------------------------------------------------------------

    @Test
    fun `13 decide - matrice completa 3 azioni x 64 combinazioni`() {
        val actions = listOf(EmptyResume.None, EmptyResume.Search, EmptyResume.Playlist(goodUri))
        for (a in actions) for (bits in 0 until 64) {
            val inCall = bits and 1 != 0
            val budget = bits and 2 != 0
            val overlay = bits and 4 != 0
            val searchT = bits and 8 != 0
            val priv = bits and 16 != 0
            val plT = bits and 32 != 0
            val expected = when {
                inCall || !budget -> EmptyCommand.NONE
                a is EmptyResume.Search -> if (overlay && searchT) EmptyCommand.SEARCH else EmptyCommand.NONE
                a is EmptyResume.Playlist -> when {
                    !plT -> EmptyCommand.PLAYLIST_NO_TARGET
                    !priv -> EmptyCommand.PLAYLIST_BLOCKED
                    else -> EmptyCommand.PLAYLIST
                }
                else -> EmptyCommand.NONE
            }
            val got = EmptyCommandPolicy.decide(a, inCall, budget, overlay, searchT, priv, plT)
            assertEquals("$a bits=$bits", expected, got)
            // Invarianti: mai un comando in chiamata; mai la ricerca per una playlist e viceversa.
            if (inCall) assertEquals(EmptyCommand.NONE, got)
            if (a !is EmptyResume.Search) assertFalse(got == EmptyCommand.SEARCH)
            if (a !is EmptyResume.Playlist) assertFalse(got == EmptyCommand.PLAYLIST || got == EmptyCommand.PLAYLIST_BLOCKED || got == EmptyCommand.PLAYLIST_NO_TARGET)
        }
    }

    @Test
    fun `13 tetto - un solo comando vuoto per tentativo, solo dopo un apertura, mai dopo una pagina U`() {
        val pl = EmptyResume.Playlist(goodUri)
        fun decide(a: EmptyResume, b: AttemptBudget, phase: PlaybackPhase = PlaybackPhase.STOPPED, inCall: Boolean = false) =
            EmptyCommandPolicy.decide(
                a, inCall, b.allows(StartCommand.SEARCH, phase, inCall, searchEnabled = true),
                true, true, true, true,
            )
        val b = AttemptBudget()
        // Prima di un'apertura L nessun comando vuoto.
        assertEquals(EmptyCommand.NONE, decide(pl, b))
        assertEquals(EmptyCommand.NONE, decide(EmptyResume.Search, b))
        b.record(StartCommand.LAUNCH)
        assertEquals(EmptyCommand.PLAYLIST, decide(pl, b))
        assertEquals(EmptyCommand.SEARCH, decide(EmptyResume.Search, b))
        // Musica che parte o in chiamata: niente.
        assertEquals(EmptyCommand.NONE, decide(pl, b, PlaybackPhase.STARTING))
        assertEquals(EmptyCommand.NONE, decide(pl, b, PlaybackPhase.PLAYING))
        assertEquals(EmptyCommand.NONE, decide(pl, b, inCall = true))
        // La playlist consuma lo slot della ricerca: poi né playlist né ricerca.
        b.record(StartCommand.SEARCH)
        assertEquals(EmptyCommand.NONE, decide(pl, b))
        assertEquals(EmptyCommand.NONE, decide(EmptyResume.Search, b))
        // Con una pagina scelta U al posto di L: mai.
        val u = AttemptBudget()
        u.record(StartCommand.URL)
        assertEquals(EmptyCommand.NONE, decide(pl, u))
        // Il tetto non è un privilegio: un budget esaurito non è un «bloccato» da registrare.
        assertEquals(EmptyCommand.NONE, EmptyCommandPolicy.decide(pl, false, false, true, true, false, false))
    }

    // ------------------------------------------------------------------
    // 13 PlaylistUriPolicy ai bordi
    // ------------------------------------------------------------------

    @Test
    fun `13 validate - ogni schema ammesso col minimo contenuto, maiuscole e prefissi ingannevoli`() {
        for (s in PlaylistUriPolicy.ALLOWED_SCHEMES) {
            assertEquals(s, "$s:x", PlaylistUriPolicy.validate("$s:x"))
            assertNull(s, PlaylistUriPolicy.validate("$s:"))
            assertNull(s, PlaylistUriPolicy.validate("${s}x:y"))
            assertNull(s, PlaylistUriPolicy.validate("x$s:y"))
            assertNull(s, PlaylistUriPolicy.validate("$s.evil:y"))
            // Maiuscole rifiutate (fail-closed, comportamento documentato).
            assertNull(s, PlaylistUriPolicy.validate("${s.uppercase()}:x"))
        }
        assertNull(PlaylistUriPolicy.validate("http:" + "//open.spotify.com/x"))
        assertNull(PlaylistUriPolicy.validate("https:open.spotify.com/x"))
        assertNull(PlaylistUriPolicy.validate("﻿spotify:x"))
        assertNull(PlaylistUriPolicy.validate("spotify:x​"))
    }

    @Test
    fun `13 validate - limite esatto anche per https e normalizzazione che non allunga`() {
        val max = PlaylistUriPolicy.MAX_CHARS
        val prefix = "https://a.com/"
        val exact = prefix + "x".repeat(max - prefix.length)
        assertEquals(exact, PlaylistUriPolicy.validate(exact))
        assertNull(PlaylistUriPolicy.validate(exact + "x"))
        // Maiuscole e :443 tolti: più corto, mai più lungo; il limite vale sull'ingresso tagliato.
        val upper = "HTTPS://A.COM:443/" + "x".repeat(max - 18)
        assertEquals(max, upper.length)
        assertEquals(prefix + "x".repeat(max - 18), PlaylistUriPolicy.validate(upper))
        assertNull(PlaylistUriPolicy.validate(upper + "x"))
    }

    @Test
    fun `13 validate - idempotente, solo ASCII stampabile e mai oltre il limite su ingressi casuali`() {
        val r = Random(13_001)
        val heads = listOf("spotify:", "deezer:", "https://", "HTTPS://", "https://Open.Spotify.com", "youtube:", "vnd.youtube:",
            "ytmusic:", "tel:", " spotify:", "qobuz:", "soundcloud:", "tidal:", "")
        val alphabet = "abcXYZ019:/?#&=%-._~!$'()*+,;@|[]{} \t\n\\\"<>^`é "
        var accepted = 0
        repeat(20_000) {
            val len = when (r.nextInt(4)) { 0 -> r.nextInt(5); 1 -> r.nextInt(40); else -> r.nextInt(PlaylistUriPolicy.MAX_CHARS + 10) }
            val raw = heads[r.nextInt(heads.size)] + String(CharArray(len) { alphabet[r.nextInt(alphabet.length)] })
            val v = PlaylistUriPolicy.validate(raw) ?: return@repeat
            accepted++
            assertEquals(raw, v, PlaylistUriPolicy.validate(v))
            assertTrue(raw, v.length <= PlaylistUriPolicy.MAX_CHARS)
            assertTrue(raw, v.all { it.code in 0x21..0x7E })
        }
        assertTrue("accettati=$accepted", accepted > 100)
    }

    // ------------------------------------------------------------------
    // 13 DeviceRows.emptyToSave e summary
    // ------------------------------------------------------------------

    @Test
    fun `13 emptyToSave - matrice completa contro la regola documentata e invarianti`() {
        val actions = listOf<EmptyAction?>(null) + EmptyAction.entries
        val us = listOf<String?>(null, goodUri, "spotify:other", "tel:1", " $goodUri ", "HTTPS://A.COM/x")
        var cases = 0
        for (sa in actions) for (su in us) for (ca in actions) for (cu in us) for (ba in actions) for (bu in us) {
            val got = DeviceRows.emptyToSave(sa, su, ca, cu, ba, bu)
            val changed = ca != sa || cu != su
            val (a, u) = if (changed) ca to cu else ba to bu
            val expected = when {
                a != EmptyAction.PLAYLIST -> a to null
                PlaylistUriPolicy.validate(u) == null -> null to null
                else -> a to PlaylistUriPolicy.validate(u)
            }
            assertEquals("start=$sa/$su chosen=$ca/$cu base=$ba/$bu", expected, got)
            // URI solo con la playlist, sempre già nella forma validata.
            assertEquals(got.first == EmptyAction.PLAYLIST, got.second != null)
            got.second?.let { assertEquals(it, PlaylistUriPolicy.validate(it)) }
            cases++
        }
        assertEquals(4 * 6 * 4 * 6 * 4 * 6, cases)
    }

    @Test
    fun `13 salvato, riletto, riassunto e azione all avvio coincidono`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
        val g = GlobalSettings("com.spotify.music", 50, false, 0, speakerEnabled = true, openAppFirst = false)
        val actions = listOf<EmptyAction?>(null) + EmptyAction.entries
        for (a in actions) for (u in uris) for (optIn in listOf(false, true)) {
            val (sa, su) = DeviceRows.emptyToSave(null, null, a, u, null, null)
            val p = DeviceRows.edited(DeviceProfile(key), null, false, 0, false, null, null, emptyAction = sa, playlistUri = su)
            val back = DeviceProfiles.find(DeviceProfileCodec.parse(DeviceProfileCodec.write(listOf(p))), key)
            val ctx = "$a $u"
            if (sa == null) {
                // Nessuna scelta: il profilo vuoto può non essere scritto affatto.
                assertNull(ctx, back?.emptyAction)
            } else {
                assertNotNull(ctx, back)
                assertEquals(ctx, sa, back!!.emptyAction)
                assertEquals(ctx, su, back.playlistUri)
            }
            val prof = back ?: p
            val eff = DeviceProfiles.resolve(prof, key, g)
            val action = EmptyResumePolicy.resolve(eff.emptyAction, optIn, eff.playlistUri)
            val row = DeviceRows.build(listOf(prof), null, true).first { it.key == key }
            val shown = DeviceRows.summary(row).emptyAction
            assertEquals(ctx, sa, shown)
            when (shown) {
                EmptyAction.PLAYLIST -> assertEquals(ctx, EmptyResume.Playlist(su!!), action)
                EmptyAction.PLAY_SOMETHING -> assertEquals(ctx, EmptyResume.Search, action)
                EmptyAction.NOTHING -> assertEquals(ctx, EmptyResume.None, action)
                null -> assertEquals(ctx, if (optIn) EmptyResume.Search else EmptyResume.None, action)
            }
        }
    }

    @Test
    fun `13 summary coerente con resolve per ogni URI, anche per l altoparlante`() {
        val g = GlobalSettings("com.spotify.music", 50, false, 0, speakerEnabled = true, openAppFirst = false)
        for (key in listOf(DeviceKey(DeviceKind.BLUETOOTH, "C", "12:34"), DeviceKey.SPEAKER)) for (u in uris) {
            val p = DeviceProfile(key, emptyAction = EmptyAction.PLAYLIST, playlistUri = u)
            val row = DeviceRows.build(listOf(p), null, true).first { it.key == key }
            val shown = DeviceRows.summary(row).emptyAction
            val action = EmptyResumePolicy.resolve(DeviceProfiles.resolve(p, key, g).emptyAction, false,
                DeviceProfiles.resolve(p, key, g).playlistUri)
            assertEquals("$key $u", action is EmptyResume.Playlist, shown == EmptyAction.PLAYLIST)
            assertEquals("$key $u", shown == null, DeviceRows.summary(row).isGlobal)
        }
    }

    @Test
    fun `13 edited - l URI resta solo con la playlist, qualunque azione`() {
        val key = DeviceKey(DeviceKind.WIRED, "USB", "")
        for (a in listOf<EmptyAction?>(null) + EmptyAction.entries) for (u in uris) {
            val e = DeviceRows.edited(DeviceProfile(key), null, false, 0, false, null, null, emptyAction = a, playlistUri = u)
            assertEquals(a, e.emptyAction)
            assertEquals("$a $u", if (a == EmptyAction.PLAYLIST) u else null, e.playlistUri)
        }
    }
}
