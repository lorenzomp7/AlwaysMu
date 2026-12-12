package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.random.Random

/**
 * Casi limite e fuzz (seme fisso) di registro e metodi ricordati (Piano N° 7 e 9), aggiunti dalla
 * verifica QA: confini non coperti dagli altri test e parser che non devono mai lanciare eccezioni.
 */
class DiagnosticsEdgeTest {

    private val t0 = 1_764_590_400_000L

    private fun outcome(result: AttemptResult, vararg steps: AttemptStep) =
        AttemptOutcome(result, 0, 0, 0, emptyList(), 0L, 1L, steps.toList(), "com.spotify.music")

    private fun play(m: PlayMethod) = AttemptStep(StartCommand.PLAY, m)

    // ---------- Confini ----------

    @Test
    fun `stesso metodo due volte un solo verdetto`() {
        val v = MethodRanker.judge(outcome(AttemptResult.NO_MUSIC, play(PlayMethod.SYSTEM_KEY), play(PlayMethod.SYSTEM_KEY)), null)
        assertEquals(listOf(StartMethod.SYSTEM_KEY to false), v)
        val s = MethodRanker.update(null, v)
        assertEquals(1, s.counts[StartMethod.SYSTEM_KEY]?.streakKo)
    }

    @Test
    fun `serie di fallimenti ferma a 999`() {
        val s = AppMethodStats(counts = mapOf(StartMethod.SESSION to MethodCount(0, 0, 999)))
        val next = MethodRanker.update(s, listOf(StartMethod.SESSION to false))
        assertEquals(999, next.counts[StartMethod.SESSION]?.streakKo)
    }

    @Test
    fun `voce con cinque numeri scartata`() {
        val book = MethodStatsCodec.parse("${MethodStatsCodec.HEADER}\ncom.spotify.music;L;3;S=1,2,3,4,5;L=2,0,0")
        assertEquals(mapOf(StartMethod.LAUNCH to MethodCount(2, 0, 0)), book["com.spotify.music"]?.counts)
    }

    @Test
    fun `write con oltre 30 app scrive le ultime 30`() {
        val book = LinkedHashMap<String, AppMethodStats>()
        for (i in 0 until 35) book["com.app.n$i"] = AppMethodStats(StartMethod.LAUNCH, i)
        val text = MethodStatsCodec.write(book)
        assertEquals(31, text.split('\n').size)
        assertTrue(text.contains("com.app.n34;"))
        assertTrue(!text.contains("com.app.n4;"))
    }

    @Test
    fun `parse di 130 righe valide tiene le ultime 100`() {
        val raw = (listOf(EventLog.HEADER) + (0 until 130).map { "${t0 + it}|NOISY|||0" }).joinToString("\n")
        val back = EventLog.parse(raw)
        assertEquals(100, back.size)
        assertEquals(t0 + 30, back.first().atMs)
    }

    @Test
    fun `riga con sei campi scartata`() {
        val raw = "${EventLog.HEADER}\n$t0|NOISY|||0|x\n${t0 + 1}|NOISY|||0"
        assertEquals(listOf(LogEvent(t0 + 1, LogType.NOISY)), EventLog.parse(raw))
    }

    @Test
    fun `write di 130 eventi scrive 100 righe`() {
        val text = EventLog.write((0 until 130).map { LogEvent(t0 + it, LogType.NOISY) })
        assertEquals(101, text.split('\n').size)
    }

    @Test
    fun `confini delle durate e intestazione con un evento`() {
        assertEquals("999 ms", EventLogFormat.duration(999))
        assertEquals("1,0 s", EventLogFormat.duration(1_000))
        assertEquals("1 min", EventLogFormat.duration(60_000))
        assertEquals("AlwaysMu 1.0 (standard) · Android API 26 · ultimo evento", EventLogFormat.header("1.0", "standard", 26, 1))
    }

    @Test
    fun `sequenza massima sette comandi con N nessun ottavo`() {
        // S, N, R, L, B, PP, Q: il massimo con opt-in completa (Piano N° 12).
        val b = AttemptBudget()
        val stopped = PlaybackPhase.STOPPED
        assertTrue(b.allowsPlay(PlayMethod.SESSION, stopped, inCall = false, notificationEnabled = true))
        b.record(StartCommand.PLAY, PlayMethod.SESSION)
        assertTrue(b.allowsPlay(PlayMethod.NOTIFICATION, stopped, inCall = false, notificationEnabled = true))
        b.record(StartCommand.PLAY, PlayMethod.NOTIFICATION)
        assertTrue(b.allows(StartCommand.RESUME, stopped, inCall = false))
        b.record(StartCommand.RESUME)
        assertTrue(b.allows(StartCommand.LAUNCH, stopped, inCall = false))
        b.record(StartCommand.LAUNCH)
        assertTrue(b.allowsPlay(PlayMethod.APP_BUTTON, stopped, inCall = false, notificationEnabled = true))
        b.record(StartCommand.PLAY, PlayMethod.APP_BUTTON)
        assertTrue(b.allows(StartCommand.PLAY_PAUSE, stopped, inCall = false, playPauseEnabled = true))
        b.record(StartCommand.PLAY_PAUSE, PlayMethod.SYSTEM_KEY)
        assertTrue(b.allows(StartCommand.SEARCH, stopped, inCall = false, searchEnabled = true))
        b.record(StartCommand.SEARCH)
        assertEquals(7, b.steps.size)
        assertEquals(2, b.plays)
        assertEquals(1, b.notificationPlays)
        // Nessun ottavo comando, con nessun metodo e nessun ripiego sul tasto di sistema.
        for (cmd in StartCommand.entries) {
            assertFalse(
                cmd.name,
                b.allows(cmd, stopped, inCall = false, playPauseEnabled = true, searchEnabled = true),
            )
        }
        for (method in PlayMethod.entries) {
            assertFalse(
                method.name,
                b.allowsPlay(method, stopped, inCall = false, notificationEnabled = true),
            )
        }
        assertNull(
            PlayMethods.pick(
                PlayMethod.entries.toSet(),
                avoid = b.avoidMethods(notificationEnabled = true),
                order = MethodRanker.playOrder(MethodRanker.DEFAULT_ORDER),
            ),
        )
    }

    @Test
    fun `PP dopo il solo N e gate chiamata e fase`() {
        val b = AttemptBudget()
        b.record(StartCommand.PLAY, PlayMethod.NOTIFICATION)
        assertTrue(
            b.allows(StartCommand.PLAY_PAUSE, PlaybackPhase.STOPPED, inCall = false, playPauseEnabled = true),
        )
        val fresh = AttemptBudget()
        assertFalse(
            fresh.allowsPlay(PlayMethod.NOTIFICATION, PlaybackPhase.STOPPED, inCall = true, notificationEnabled = true),
        )
        assertFalse(
            fresh.allowsPlay(PlayMethod.NOTIFICATION, PlaybackPhase.PLAYING, inCall = false, notificationEnabled = true),
        )
        assertFalse(
            fresh.allowsPlay(PlayMethod.NOTIFICATION, PlaybackPhase.STARTING, inCall = false, notificationEnabled = true),
        )
        // Pick esaurito: null, non il tasto di sistema.
        assertNull(PlayMethods.pick(setOf(PlayMethod.SYSTEM_KEY), avoid = setOf(PlayMethod.SYSTEM_KEY)))
    }

    // ---------- Fuzz (seme fisso): mai eccezioni, mai oltre i limiti ----------

    private val alphabet = "AMLOG1METHSNRBKLP|;=,.-_ \n\r\t0123456789abcxyzàé€\u0000￿"

    private fun randomText(r: Random, max: Int): String =
        buildString { repeat(r.nextInt(max)) { append(alphabet[r.nextInt(alphabet.length)]) } }

    private fun validLog(r: Random): String = EventLog.write((0 until r.nextInt(150)).map {
        LogEvent(t0 + it, LogType.entries[r.nextInt(LogType.entries.size)], "com.spotify.music", "PLAYING", r.nextLong(0, 100_000))
    })

    private fun validStats(r: Random): String {
        val book = LinkedHashMap<String, AppMethodStats>()
        repeat(r.nextInt(40)) {
            book["com.app.n$it"] = AppMethodStats(
                StartMethod.entries.getOrNull(r.nextInt(StartMethod.entries.size + 1)), r.nextInt(1000),
                StartMethod.entries.associateWith { MethodCount(r.nextInt(1000), r.nextInt(1000), r.nextInt(1000)) },
            )
        }
        return MethodStatsCodec.write(book)
    }

    /** Testo valido rovinato: troncato, con caratteri inseriti o righe duplicate. */
    private fun damage(r: Random, s: String): String = when (r.nextInt(4)) {
        0 -> s.take(r.nextInt(s.length + 1))
        1 -> { val p = r.nextInt(s.length + 1); s.substring(0, p) + randomText(r, 20) + s.substring(p) }
        2 -> s.split('\n').let { l -> (l + l.shuffled(r)).joinToString("\n") }
        else -> s.replace('|', ';').replace('\n', if (r.nextBoolean()) '\r' else '\n')
    }

    private fun candidates(r: Random, header: String, valid: String): List<String> = listOf(
        randomText(r, 200),
        header + "\n" + randomText(r, 400),
        header.dropLast(1) + "9\n" + valid.substringAfter('\n'),
        damage(r, valid),
        " $valid",
        "$valid\n",
    )

    @Test
    fun `fuzz del registro mai eccezioni e al massimo 100 eventi`() {
        val r = Random(7)
        repeat(1500) {
            for (raw in candidates(r, EventLog.HEADER, validLog(r))) {
                val events = EventLog.parse(raw)
                assertTrue(events.size <= EventLog.MAX_EVENTS)
                // Ciò che si legge si riscrive uguale e si mostra senza errori.
                assertEquals(events, EventLog.parse(EventLog.write(events)))
                EventLogFormat.lines(events, ZoneId.of("Europe/Rome"))
            }
        }
    }

    @Test
    fun `fuzz dei metodi mai eccezioni e al massimo 30 app`() {
        val r = Random(11)
        repeat(1500) {
            for (raw in candidates(r, MethodStatsCodec.HEADER, validStats(r))) {
                val book = MethodStatsCodec.parse(raw)
                assertTrue(book.size <= MethodStatsCodec.MAX_APPS)
                assertEquals(book, MethodStatsCodec.parse(MethodStatsCodec.write(book)))
                for (s in book.values) {
                    assertEquals(MethodRanker.DEFAULT_ORDER.toSet(), MethodRanker.order(s).toSet())
                    assertEquals(6, MethodRanker.order(s).size)
                    // Standard: 5 metodi, mai N, statistiche N conservate nel codec.
                    val standard = MethodRanker.order(s, includeNotification = false)
                    assertEquals(5, standard.size)
                    assertFalse(StartMethod.NOTIFICATION in standard)
                    MethodRanker.summary(s)
                    MethodRanker.summary(s, includeNotification = false)
                }
            }
        }
    }

    @Test
    fun `fuzz di eventi qualsiasi scritti e riletti ripuliti`() {
        val r = Random(13)
        repeat(2000) {
            val e = LogEvent(
                r.nextLong(-10, EventLog.MAX_AT_MS + 10), LogType.entries[r.nextInt(LogType.entries.size)],
                if (r.nextBoolean()) "com.spotify.music" else randomText(r, 30), randomText(r, 20), r.nextLong(-5, EventLog.MAX_VALUE + 5),
            )
            val back = EventLog.parse(EventLog.write(listOf(e)))
            val clean = e.sanitized().let { it.copy(atMs = it.atMs.coerceIn(0L, EventLog.MAX_AT_MS)) }
            assertEquals(listOf(clean), back)
        }
    }
}
