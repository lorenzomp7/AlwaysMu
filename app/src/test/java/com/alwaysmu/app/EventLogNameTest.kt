package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Piano N° 7 alla lettera: nome del dispositivo nelle righe di connessione e scollegamento (e LRN)
 * del registro «Ultimi comandi». Andata e ritorno, caratteri strani, righe vecchie e versione vecchia.
 */
class EventLogNameTest {

    private val t0 = 1_764_590_400_000L
    private val sony = "WH-1000XM4"

    private fun raw(vararg lines: String) = (listOf(EventLog.HEADER) + lines).joinToString("\n")

    @Test
    fun `andata e ritorno col nome, riga NAME subito dopo l'evento`() {
        val events = listOf(
            LogEvent(t0, LogType.OUTPUT_ON, detail = "BLUETOOTH", name = sony),
            LogEvent(t0 + 10, LogType.GRACE, value = 10_000),
            LogEvent(t0 + 20, LogType.OUTPUT_OFF, detail = "BLUETOOTH", name = sony),
            LogEvent(t0 + 30, LogType.LEARN, "com.spotify.music", "OPEN_FIRST", 'B'.code.toLong(), name = sony),
            LogEvent(t0 + 40, LogType.OUTPUT_ON, detail = "WIRED"),
        )
        val text = EventLog.write(events)
        val lines = text.split('\n')
        assertEquals("$t0|OUT+||BLUETOOTH|0", lines[1])
        assertEquals("$t0|NAME|$sony", lines[2])
        assertEquals(events, EventLog.parse(text))
    }

    @Test
    fun `caratteri strani - separatori, a capo, percento, lunghezza`() {
        val weird = "Auto|di\nMario 100%\r\u2028x"
        val e = LogEvent(t0, LogType.OUTPUT_OFF, detail = "CAR", name = weird)
        val text = EventLog.write(listOf(e))
        // Una riga per l'evento e una per il nome: nessun separatore o a capo in più.
        assertEquals(3, text.split('\n').size)
        assertEquals(3, text.split('\n')[2].split('|').size)
        val back = EventLog.parse(text).single()
        assertEquals(e.sanitized(), back)
        assertEquals("Auto|di Mario 100% \u2028x", back.name)
        // Al massimo 40 caratteri, come nei profili.
        val long = LogEvent(t0, LogType.OUTPUT_ON, detail = "BLUETOOTH", name = "N".repeat(90))
        assertEquals(40, EventLog.parse(EventLog.write(listOf(long))).single().name.length)
        // Codifica e decodifica.
        assertEquals("a%7Cb%25c%0Ad%u2028", EventLog.encodeName("a|b%c\nd\u2028"))
        assertEquals("a|b%c\nd\u2028", EventLog.decodeName("a%7Cb%25c%0Ad%u2028"))
        assertNull(EventLog.decodeName("a%G1"))
        assertNull(EventLog.decodeName("a%2"))
        assertNull(EventLog.decodeName("a|b"))
    }

    @Test
    fun `nome solo per OUT+, OUT-, LRN e SPOT, mai per gli altri tipi`() {
        val e = LogEvent(t0, LogType.OUTPUT_DUP, detail = "BLUETOOTH", name = sony).sanitized()
        assertEquals("", e.name)
        val text = EventLog.write(listOf(LogEvent(t0, LogType.COMMAND, "com.spotify.music", "S", name = sony)))
        assertFalse(text.contains(sony))
        assertEquals(sony, LogEvent(t0, LogType.OUTPUT_ON, name = "  $sony  ").sanitized().name)
        // Il buffer del servizio ripulisce anche il nome.
        val b = EventLogBuffer()
        b.add(LogEvent(t0, LogType.OUTPUT_ON, detail = "BLUETOOTH", name = "A\nB"))
        assertEquals("A B", b.drain().single().name)
    }

    @Test
    fun `righe vecchie senza nome si leggono come prima`() {
        val old = raw("$t0|OUT+||BLUETOOTH|0", "${t0 + 5}|OUT-||WIRED|0")
        assertEquals(
            listOf(
                LogEvent(t0, LogType.OUTPUT_ON, detail = "BLUETOOTH"),
                LogEvent(t0 + 5, LogType.OUTPUT_OFF, detail = "WIRED"),
            ),
            EventLog.parse(old),
        )
    }

    @Test
    fun `una versione vecchia scarta solo la riga NAME e tiene l'evento`() {
        val text = EventLog.write(listOf(LogEvent(t0, LogType.OUTPUT_ON, detail = "BLUETOOTH", name = sony)))
        // Parser della versione di prima: intestazione uguale, solo righe di 5 campi con codice noto.
        val lines = text.split('\n')
        assertEquals(EventLog.HEADER, lines.first())
        val oldReadable = lines.drop(1).map { it.split('|') }.filter { it.size == 5 && LogType.fromCode(it[1]) != null }
        assertEquals(1, oldReadable.size)
        assertEquals(listOf("$t0", "OUT+", "", "BLUETOOTH", "0"), oldReadable.single())
        assertTrue(lines.drop(1).filter { it.split('|').size != 5 }.all { it.startsWith("$t0|NAME|") })
    }

    @Test
    fun `righe NAME fuori posto si ignorano`() {
        val parsed = EventLog.parse(
            raw(
                "$t0|NAME|Orfana",
                "$t0|GRACE|||10",
                "$t0|NAME|Dopo GRACE",
                "${t0 + 1}|OUT+||BLUETOOTH|0",
                "${t0 + 2}|NAME|Orario diverso",
                "${t0 + 3}|OUT-||BLUETOOTH|0",
                "${t0 + 3}|NAME|Giusto",
                "${t0 + 3}|NAME|Doppione",
                "${t0 + 4}|OUT+||BLUETOOTH|0",
                "${t0 + 4}|NAME|bad%G1",
            ),
        )
        assertEquals(listOf("", "", "Giusto", ""), parsed.map { it.name })
        assertEquals(4, parsed.size)
    }

    @Test
    fun `nomi e pacchetti al massimo su 200 eventi - restano tutti e 200`() {
        // Caso peggiore: 40 caratteri che diventano 6 ciascuno una volta codificati, pacchetti da 100 caratteri.
        val name = "x" + "\u2028".repeat(38) + "y"
        val pkg = "com." + "a".repeat(96)
        assertTrue(MethodStatsCodec.isValidPackage(pkg))
        val events = (0 until 200).map {
            val type = if (it % 2 == 0) LogType.OUTPUT_ON else LogType.LEARN
            LogEvent(EventLog.MAX_AT_MS - it, type, pkg, "ABCDEFGHIJKLMNOP", EventLog.MAX_VALUE, name = name)
        }.sortedBy { it.atMs }
        assertEquals(40, events.first().sanitized().name.length)
        val text = EventLog.write(events)
        assertTrue(text.length <= EventLog.MAX_RAW_CHARS)
        assertTrue(text.length > 32_000)
        assertEquals(200, EventLog.parse(text).size)
        assertEquals(events.map { it.sanitized() }, EventLog.parse(text))
    }

    @Test
    fun `tetto del registro calcolato sul caso peggiore`() {
        // Il codice più lungo è di 6 caratteri (SNOOZE, RESUME): il piano ne contava 5.
        assertTrue(LogType.entries.maxOf { it.code.length } <= 6)
        val pkg = "com." + "a".repeat(96)
        val plain = LogEvent(EventLog.MAX_AT_MS, LogType.SNOOZE, pkg, "ABCDEFGHIJKLMNOP", EventLog.MAX_VALUE)
        assertEquals(EventLog.MAX_EVENT_LINE_CHARS, EventLog.write(listOf(plain)).length - 6)
        val named = plain.copy(type = LogType.OUTPUT_ON, name = "x" + "\u2028".repeat(38) + "y")
        assertTrue(EventLog.write(listOf(named)).length - 6 <= EventLog.MAX_EVENT_LINE_CHARS + EventLog.MAX_NAME_LINE_CHARS)
        assertEquals(6 + EventLog.MAX_EVENTS * (EventLog.MAX_EVENT_LINE_CHARS + EventLog.MAX_NAME_LINE_CHARS), EventLog.MAX_RAW_CHARS)
        assertEquals(82_206, EventLog.MAX_RAW_CHARS)
    }

    @Test
    fun `testo delle righe col tipo e il nome`() {
        assertEquals(
            "Collegato: Bluetooth WH-1000XM4",
            EventLogFormat.text(LogEvent(t0, LogType.OUTPUT_ON, detail = "BLUETOOTH", name = sony)),
        )
        assertEquals(
            "Scollegato: Bluetooth WH-1000XM4",
            EventLogFormat.text(LogEvent(t0, LogType.OUTPUT_OFF, detail = "BLUETOOTH", name = sony)),
        )
        // Senza nome solo il tipo, come prima.
        assertEquals("Collegato: Bluetooth", EventLogFormat.text(LogEvent(t0, LogType.OUTPUT_ON, detail = "BLUETOOTH")))
        val lrn = EventLogFormat.text(
            LogEvent(t0, LogType.LEARN, "com.spotify.music", "OPEN_FIRST", 'B'.code.toLong(), name = sony),
        )
        assertEquals("Imparato: apro prima l'app su WH-1000XM4, l'audio usciva come una chiamata", lrn)
        assertFalse(lrn.contains("("))
    }

    private val spotify = "com.spotify.music"

    @Test
    fun `SPOT con titolo - andata e ritorno, riga NAME dopo l'evento`() {
        val e = LogEvent(t0, LogType.SPOTIFY, spotify, "PLAY", name = "Bohemian Rhapsody")
        val text = EventLog.write(listOf(e))
        val lines = text.split('\n')
        assertEquals("$t0|SPOT|$spotify|PLAY|0", lines[1])
        assertEquals("$t0|NAME|Bohemian Rhapsody", lines[2])
        assertEquals(listOf(e), EventLog.parse(text))
        // La riga dell'evento non contiene mai il titolo.
        assertFalse(lines[1].contains("Bohemian"))
    }

    @Test
    fun `SPOT con titolo strano - barra, percento, a capo, bidi`() {
        val raw = "A|B 100%\nC\u202E"
        val title = SpotifyBroadcastPolicy.logTitle(raw)
        assertFalse(title.contains('\u202E'))
        val e = LogEvent(t0, LogType.SPOTIFY, spotify, "PLAY", name = title)
        val text = EventLog.write(listOf(e))
        assertEquals(3, text.split('\n').size)
        assertEquals(3, text.split('\n')[2].split('|').size)
        assertEquals("A|B 100% C", EventLog.parse(text).single().name)
    }

    @Test
    fun `SPOT vecchie senza titolo si leggono come prima, e una versione vecchia tiene la riga SPOT`() {
        val old = raw("$t0|SPOT|$spotify|PAUSE|0")
        assertEquals(listOf(LogEvent(t0, LogType.SPOTIFY, spotify, "PAUSE")), EventLog.parse(old))
        val text = EventLog.write(listOf(LogEvent(t0, LogType.SPOTIFY, spotify, "PLAY", name = "Brano")))
        val lines = text.split('\n')
        val oldReadable = lines.drop(1).map { it.split('|') }.filter { it.size == 5 && LogType.fromCode(it[1]) != null }
        assertEquals(listOf(listOf("$t0", "SPOT", spotify, "PLAY", "0")), oldReadable)
        assertTrue(lines.drop(1).filter { it.split('|').size != 5 }.all { it.startsWith("$t0|NAME|") })
    }

    @Test
    fun `200 SPOT col titolo massimo restano sotto il tetto`() {
        val title = SpotifyBroadcastPolicy.logTitle("\u2028".repeat(10) + "x".repeat(200))
        assertTrue(title.length <= 40)
        val events = (0 until 200).map {
            LogEvent(EventLog.MAX_AT_MS - it, LogType.SPOTIFY, spotify, "PLAY", EventLog.MAX_VALUE, name = "x" + "\u2028".repeat(38) + "y")
        }.sortedBy { it.atMs }
        val text = EventLog.write(events)
        assertTrue(text.length <= EventLog.MAX_RAW_CHARS)
        assertEquals(200, EventLog.parse(text).size)
    }

    @Test
    fun `testo SPOT con titolo`() {
        assertEquals(
            "Spotify (broadcast): in riproduzione · Bohemian Rhapsody",
            EventLogFormat.text(LogEvent(t0, LogType.SPOTIFY, spotify, "PLAY", name = "Bohemian Rhapsody")),
        )
        assertEquals(
            "Spotify (broadcast): in pausa · Bohemian Rhapsody",
            EventLogFormat.text(LogEvent(t0, LogType.SPOTIFY, spotify, "PAUSE", name = "Bohemian Rhapsody")),
        )
        // Senza titolo come prima.
        assertEquals("Spotify (broadcast): in riproduzione", EventLogFormat.text(LogEvent(t0, LogType.SPOTIFY, spotify, "PLAY")))
    }
}
