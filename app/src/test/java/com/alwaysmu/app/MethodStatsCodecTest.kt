package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Formato a righe delle statistiche dei metodi (Piano N° 9), senza org.json. */
class MethodStatsCodecTest {

    private val spotify = "com.spotify.music"
    private val tidal = "com.aspiro.tidal"

    private fun raw(vararg lines: String) = (listOf(MethodStatsCodec.HEADER) + lines).joinToString("\n")

    @Test
    fun `andata e ritorno di due app`() {
        val book = linkedMapOf(
            spotify to AppMethodStats(
                preferred = StartMethod.LAUNCH, attempts = 12,
                counts = mapOf(
                    StartMethod.SESSION to MethodCount(0, 4, 4),
                    StartMethod.LAUNCH to MethodCount(8, 1, 0, 3),
                ),
            ),
            tidal to AppMethodStats(preferred = null, attempts = 0, counts = emptyMap()),
        )
        val text = MethodStatsCodec.write(book)
        assertTrue(text.startsWith(MethodStatsCodec.HEADER + "\n"))
        val back = MethodStatsCodec.parse(text)
        assertEquals(book, back)
        assertEquals(listOf(spotify, tidal), back.keys.toList())
    }

    @Test
    fun `testo vuoto o intestazione sbagliata mappa vuota`() {
        assertTrue(MethodStatsCodec.parse(null).isEmpty())
        assertTrue(MethodStatsCodec.parse("").isEmpty())
        assertTrue(MethodStatsCodec.parse("xyz").isEmpty())
        assertTrue(MethodStatsCodec.parse("AMMETH9\n$spotify;-;1").isEmpty())
    }

    @Test
    fun `pacchetto non valido riga scartata`() {
        val book = MethodStatsCodec.parse(raw("a|b;-;1", "nopunto;-;1", "$spotify;-;1"))
        assertEquals(listOf(spotify), book.keys.toList())
        assertFalse(MethodStatsCodec.isValidPackage("a|b"))
        assertFalse(MethodStatsCodec.isValidPackage("nopunto"))
        assertFalse(MethodStatsCodec.isValidPackage("1com.x"))
        assertFalse(MethodStatsCodec.isValidPackage("com." + "a".repeat(100)))
        assertTrue(MethodStatsCodec.isValidPackage(spotify))
        assertTrue(MethodStatsCodec.isValidPackage("deezer.android.app"))
    }

    @Test
    fun `preferito sconosciuto diventa nullo e la riga resta`() {
        val book = MethodStatsCodec.parse(raw("$spotify;Z;3;S=1,0,0"))
        assertNull(book[spotify]?.preferred)
        assertEquals(3, book[spotify]?.attempts)
        assertEquals(MethodCount(1, 0, 0), book[spotify]?.counts?.get(StartMethod.SESSION))
    }

    @Test
    fun `voce malformata scartata da sola`() {
        val book = MethodStatsCodec.parse(raw("$spotify;K;3;X=1,2,3;S=1,2;B=-1,0,0;K=2,1,0;L=1000,0,0"))
        val counts = book[spotify]!!.counts
        assertEquals(mapOf(StartMethod.SYSTEM_KEY to MethodCount(2, 1, 0)), counts)
        assertEquals(StartMethod.SYSTEM_KEY, book[spotify]?.preferred)
    }

    @Test
    fun `righe vecchie senza serie di successi valgono 0`() {
        val book = MethodStatsCodec.parse(raw("$spotify;L;3;L=2,0,0;S=0,1,1"))
        assertEquals(MethodCount(2, 0, 0, 0), book[spotify]?.counts?.get(StartMethod.LAUNCH))
        val new = MethodStatsCodec.parse(raw("$spotify;L;3;L=2,0,0,2"))
        assertEquals(2, new[spotify]?.counts?.get(StartMethod.LAUNCH)?.streakOk)
        assertTrue(MethodStatsCodec.parse(raw("$spotify;L;3;L=2,0,0,1000"))[spotify]!!.counts.isEmpty())
    }

    @Test
    fun `tentativi non validi riga scartata`() {
        assertTrue(MethodStatsCodec.parse(raw("$spotify;-;abc")).isEmpty())
        assertTrue(MethodStatsCodec.parse(raw("$spotify;-;5000")).isEmpty())
        assertTrue(MethodStatsCodec.parse(raw("$spotify;-")).isEmpty())
    }

    @Test
    fun `oltre 30 app restano le ultime 30`() {
        val lines = (1..35).map { "org.app$it.player;-;$it" }.toTypedArray()
        val book = MethodStatsCodec.parse(raw(*lines))
        assertEquals(30, book.size)
        assertEquals("org.app6.player", book.keys.first())
        assertEquals("org.app35.player", book.keys.last())
    }

    @Test
    fun `put sposta in fondo e non tocca l'originale`() {
        val original = linkedMapOf(spotify to AppMethodStats(attempts = 1), tidal to AppMethodStats(attempts = 2))
        val updated = MethodStatsCodec.put(original, spotify, AppMethodStats(attempts = 5))
        assertEquals(listOf(tidal, spotify), updated.keys.toList())
        assertEquals(5, updated[spotify]?.attempts)
        assertEquals(listOf(spotify, tidal), original.keys.toList())
        assertEquals(1, original[spotify]?.attempts)
    }

    @Test
    fun `put oltre 30 toglie le più vecchie`() {
        var book: Map<String, AppMethodStats> = linkedMapOf()
        for (i in 1..31) book = MethodStatsCodec.put(book, "org.app$i.player", AppMethodStats())
        assertEquals(30, book.size)
        assertEquals("org.app2.player", book.keys.first())
    }

    @Test
    fun `pacchetto doppio vale l'ultimo`() {
        val book = MethodStatsCodec.parse(raw("$spotify;-;1", "$tidal;-;2", "$spotify;-;3"))
        assertEquals(3, book[spotify]?.attempts)
        assertEquals(listOf(tidal, spotify), book.keys.toList())
    }

    @Test
    fun `testo troppo lungo mappa vuota`() {
        val base = raw("$spotify;-;1") + "\n"
        val at8000 = base + "\n".repeat(MethodStatsCodec.MAX_RAW_CHARS - base.length)
        assertEquals(8_000, at8000.length)
        assertEquals(1, MethodStatsCodec.parse(at8000).size)
        assertTrue(MethodStatsCodec.parse(at8000 + "\n").isEmpty())
    }

    // ---------- Compatibilità con la 1.0.12 (senza R) e voce R (Piano N° 8) ----------

    @Test
    fun `statistiche della 1_0_12 lette e riscritte uguali byte per byte`() {
        val old = "AMMETH1\ncom.spotify.music;L;12;S=0,4,4,0;B=1,2,0,0;K=0,1,1,0;L=8,1,0,3"
        val book = MethodStatsCodec.parse(old)
        val s = book[spotify]!!
        assertEquals(StartMethod.LAUNCH, s.preferred)
        assertEquals(12, s.attempts)
        assertEquals(MethodCount(0, 4, 4, 0), s.counts[StartMethod.SESSION])
        assertEquals(MethodCount(8, 1, 0, 3), s.counts[StartMethod.LAUNCH])
        assertNull(s.counts[StartMethod.BROWSER])
        // Nessuna voce R aggiunta: la 1.0.12 rilegge lo stesso testo.
        assertEquals(old, MethodStatsCodec.write(book))
        // L ricordato; S con 3 fallimenti di fila in fondo; N e R mai provati restano tra i buoni.
        assertEquals(
            listOf(
                StartMethod.LAUNCH, StartMethod.NOTIFICATION, StartMethod.BROWSER,
                StartMethod.APP_BUTTON, StartMethod.SYSTEM_KEY, StartMethod.SESSION,
            ),
            MethodRanker.order(s),
        )
        // Standard: stesso ordine senza N.
        assertEquals(
            listOf(StartMethod.LAUNCH, StartMethod.BROWSER, StartMethod.APP_BUTTON, StartMethod.SYSTEM_KEY, StartMethod.SESSION),
            MethodRanker.order(s, includeNotification = false),
        )
    }

    @Test
    fun `voce R e preferito R andata e ritorno`() {
        val text = "AMMETH1\ncom.spotify.music;R;4;S=0,1,1,0;R=1,0,0,1;L=0,1,0,0"
        val book = MethodStatsCodec.parse(text)
        assertEquals(StartMethod.BROWSER, book[spotify]?.preferred)
        assertEquals(MethodCount(1, 0, 0, 1), book[spotify]?.counts?.get(StartMethod.BROWSER))
        assertEquals(text, MethodStatsCodec.write(book))
        // Ordine di scrittura: S, N, R, B, K, L.
        val all = AppMethodStats(null, 1, StartMethod.entries.associateWith { MethodCount(1, 0, 0, 0) })
        assertEquals(
            "AMMETH1\ncom.spotify.music;-;1;S=1,0,0,0;N=1,0,0,0;R=1,0,0,0;B=1,0,0,0;K=1,0,0,0;L=1,0,0,0",
            MethodStatsCodec.write(linkedMapOf(spotify to all)),
        )
    }

    @Test
    fun `voce N e preferito N andata e ritorno conservati anche per la standard`() {
        // Formato AMMETH1 invariato: una versione vecchia senza N scarterebbe la
        // voce N e il preferito N diventerebbe nullo, come già per R sulla 1.0.12.
        val text = "AMMETH1\ncom.spotify.music;N;4;S=0,1,1,0;N=2,1,0,2;L=0,1,0,0"
        val book = MethodStatsCodec.parse(text)
        assertEquals(StartMethod.NOTIFICATION, book[spotify]?.preferred)
        assertEquals(MethodCount(2, 1, 0, 2), book[spotify]?.counts?.get(StartMethod.NOTIFICATION))
        assertEquals(text, MethodStatsCodec.write(book))
        assertEquals(8_000, MethodStatsCodec.MAX_RAW_CHARS)
    }
}
