package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Registro «Ultimi comandi» (Piano N° 7): formato a righe, fusione, buffer e prima nota. */
class EventLogTest {

    private val t0 = 1_764_590_400_000L // 2025-12-01 12:00:00 UTC

    private fun five() = listOf(
        LogEvent(t0, LogType.OUTPUT_ON, detail = "BLUETOOTH"),
        LogEvent(t0 + 10, LogType.GRACE, value = 10_000),
        LogEvent(t0 + 20, LogType.ATTEMPT, "com.spotify.music", "LSBK", 1),
        LogEvent(t0 + 30, LogType.COMMAND, "com.spotify.music", "L"),
        LogEvent(t0 + 40, LogType.RESULT, "com.spotify.music", "PLAYING", 3_170),
    )

    private fun raw(vararg lines: String) = (listOf(EventLog.HEADER) + lines).joinToString("\n")

    @Test
    fun `andata e ritorno di 5 eventi`() {
        val text = EventLog.write(five())
        assertTrue(text.startsWith(EventLog.HEADER + "\n"))
        assertEquals(five(), EventLog.parse(text))
    }

    @Test
    fun `oltre 200 eventi restano gli ultimi 200`() {
        val many = (0 until 260).map { LogEvent(t0 + it, LogType.NOISY) }
        val back = EventLog.parse(EventLog.write(many))
        assertEquals(200, back.size)
        assertEquals(t0 + 60, back.first().atMs)
        assertEquals(t0 + 259, back.last().atMs)
    }

    @Test
    fun `testo vuoto intestazione sbagliata o troppo lungo registro vuoto`() {
        assertTrue(EventLog.parse(null).isEmpty())
        assertTrue(EventLog.parse("").isEmpty())
        assertTrue(EventLog.parse("AMLOG9\n$t0|ON|||0").isEmpty())
        val long = raw("$t0|ON|||0") + "\n" + " ".repeat(EventLog.MAX_RAW_CHARS)
        assertTrue(EventLog.parse(long).isEmpty())
    }

    @Test
    fun `righe non valide scartate le altre restano`() {
        val text = raw(
            "$t0|ON||",                  // 4 campi
            "$t0|XXX|||0",               // codice sconosciuto
            "-5|ON|||0",                 // atMs negativo
            "ieri|ON|||0",               // atMs testuale
            "$t0|OUT+||cuffie|0",        // detail minuscolo
            "$t0|CMD|a b.c|S|0",         // pacchetto non valido
            "$t0|RES|com.x.y|PLAYING|-1", // valore negativo
            "${t0 + 1}|OFF|||0",
        )
        assertEquals(listOf(LogEvent(t0 + 1, LogType.SERVICE_OFF)), EventLog.parse(text))
    }

    @Test
    fun `ripulitura di pacchetto dettaglio e valore`() {
        val e = LogEvent(t0, LogType.COMMAND, "a|b", "Cuffie di X", -5).sanitized()
        assertEquals("", e.pkg)
        assertEquals("", e.detail)
        assertEquals(0L, e.value)
        val ok = LogEvent(t0, LogType.COMMAND, "com.spotify.music", "PP", 3)
        assertEquals(ok, ok.sanitized())
        assertEquals(0L, LogEvent(t0, LogType.GRACE, value = 10_000_000_001L).sanitized().value)
    }

    @Test
    fun `nessun nome di dispositivo arriva sul disco`() {
        val text = EventLog.write(listOf(LogEvent(t0, LogType.OUTPUT_ON, detail = "Auto di Mario|x")))
        assertFalse(text.contains("Mario"))
        assertEquals(listOf(LogEvent(t0, LogType.OUTPUT_ON)), EventLog.parse(text))
    }

    @Test
    fun `fusione non guarda l'orologio azzeramento solo riga visibile`() {
        val clr = LogEvent(100, LogType.CLEARED)
        val old = LogEvent(90, LogType.NOISY)
        val new = LogEvent(110, LogType.NOISY)
        assertEquals(listOf(clr, old, new), EventLog.merge(listOf(clr), listOf(old, new)))
    }

    @Test
    fun `generazione uguale tiene i pendenti cambiata li scarta`() {
        assertTrue(DiagGeneration.keepPending(3, 3))
        assertFalse(DiagGeneration.keepPending(3, 4))
        assertTrue(DiagGeneration.mayLearn(0, 0))
        assertFalse(DiagGeneration.mayLearn(0, 1))
    }

    @Test
    fun `buffer scarta gli eventi di prima dell'azzeramento`() {
        val b = EventLogBuffer()
        b.add(LogEvent(t0, LogType.NOISY), gen = 0)
        b.add(LogEvent(t0 + 1, LogType.CALL), gen = 0)
        // Azzerato dall'app (generazione 1): il prossimo evento riparte da solo.
        b.add(LogEvent(t0 + 2, LogType.CALL_END), gen = 1)
        assertEquals(listOf(LogEvent(t0 + 2, LogType.CALL_END)), b.drain(gen = 1))
        // Azzerato tra l'ultimo evento e la scrittura: niente da scrivere.
        b.add(LogEvent(t0 + 3, LogType.NOISY), gen = 1)
        assertTrue(b.drain(gen = 2).isEmpty())
        assertFalse(b.dirty)
        // Anche con l'orologio indietro dopo l'azzeramento gli eventi nuovi restano.
        b.add(LogEvent(t0 - 1_000_000, LogType.NOISY), gen = 2)
        assertEquals(1, b.drain(gen = 2).size)
    }

    @Test
    fun `fusione tiene gli ultimi 200`() {
        val saved = (0 until 195).map { LogEvent(t0 + it, LogType.NOISY) }
        val pending = (195 until 205).map { LogEvent(t0 + it, LogType.NOISY) }
        val merged = EventLog.merge(saved, pending)
        assertEquals(200, merged.size)
        assertEquals(t0 + 5, merged.first().atMs)
        assertEquals(t0 + 204, merged.last().atMs)
    }

    @Test
    fun `buffer svuotato una volta`() {
        val b = EventLogBuffer()
        assertFalse(b.dirty)
        five().take(3).forEach(b::add)
        assertTrue(b.dirty)
        assertEquals(five().take(3), b.drain())
        assertFalse(b.dirty)
        assertTrue(b.drain().isEmpty())
    }

    @Test
    fun `buffer tiene al massimo 200 eventi ripuliti`() {
        val b = EventLogBuffer()
        repeat(220) { b.add(LogEvent(t0 + it, LogType.NOISY, detail = "x")) }
        val out = b.drain()
        assertEquals(200, out.size)
        assertEquals(t0 + 20, out.first().atMs)
        assertEquals("", out.first().detail)
    }

    @Test
    fun `prima nota dopo la connessione`() {
        assertEquals(3_200L, FirstNote.elapsedIfDue(1_000, 4_200, true))
        assertNull(FirstNote.elapsedIfDue(1_000, 4_200, false))
        assertNull(FirstNote.elapsedIfDue(0, 4_200, true))
        assertNull(FirstNote.elapsedIfDue(5_000, 4_200, true))
        assertNull(FirstNote.elapsedIfDue(1_000, 1_000 + FirstNote.MAX_MS + 1, true))
        assertEquals(FirstNote.MAX_MS, FirstNote.elapsedIfDue(1_000, 1_000 + FirstNote.MAX_MS, true))
    }

    @Test
    fun `prima nota di AlwaysMu dopo un comando o dopo un caricamento seguito a un comando`() {
        assertEquals("CMD", FirstNote.who(commandInAttempt = true, afterStillStarting = false))
        assertEquals("CMD", FirstNote.who(commandInAttempt = false, afterStillStarting = true))
        assertEquals("CMD", FirstNote.who(commandInAttempt = true, afterStillStarting = true))
        assertEquals("SELF", FirstNote.who(commandInAttempt = false, afterStillStarting = false))
    }

    // ---------- Ripresa senza aprire l'app (BRW, Piano N° 8) e compatibilità con la 1.0.12 ----------

    @Test
    fun `riga BRW andata e ritorno`() {
        assertEquals(LogType.BROWSER, LogType.fromCode("BRW"))
        val events = listOf(
            LogEvent(t0, LogType.ATTEMPT, "com.spotify.music", "SRBKL"),
            LogEvent(t0 + 1, LogType.COMMAND, "com.spotify.music", "R"),
            LogEvent(t0 + 2, LogType.BROWSER, "com.spotify.music", BrowserResume.logDetail(BrowserOutcome.PLAY_SENT, BrowserKind.CLASSIC_MEDIA3), 412),
        )
        val text = EventLog.write(events)
        assertTrue(text.endsWith("\n${t0 + 2}|BRW|com.spotify.music|PLAY_CM|412"))
        assertEquals(events, EventLog.parse(text))
    }

    @Test
    fun `registro della 1_0_12 letto e riscritto uguale`() {
        val old = raw(
            "$t0|OUT+||BLUETOOTH|0",
            "${t0 + 1}|GRACE|||10000",
            "${t0 + 2}|TRY|com.spotify.music|SBKL|0",
            "${t0 + 3}|CMD|com.spotify.music|S|0",
            "${t0 + 4}|CMD|com.spotify.music|L|0",
            "${t0 + 5}|CMD|com.spotify.music|PP|0",
            "${t0 + 6}|RES|com.spotify.music|PLAYING|9100",
            "${t0 + 7}|NOTE||CMD|13200",
        )
        val events = EventLog.parse(old)
        assertEquals(8, events.size)
        assertEquals(
            listOf(LogType.OUTPUT_ON, LogType.GRACE, LogType.ATTEMPT, LogType.COMMAND, LogType.COMMAND,
                LogType.COMMAND, LogType.RESULT, LogType.FIRST_NOTE),
            events.map { it.type },
        )
        assertEquals(old, EventLog.write(events))
        val lines = EventLogFormat.lines(events, java.time.ZoneId.of("UTC")).map { it.substringAfter("  ") }
        assertEquals(
            listOf(
                "Collegato: Bluetooth",
                "Attesa dopo la connessione: 10,0 s",
                "Musica ferma: tentativo con Spotify (ordine: sessione → tasto all'app → tasto di sistema → apertura dell'app)",
                "Comando a Spotify: sessione",
                "Comando a Spotify: apertura dell'app",
                "Comando a Spotify: PLAY_PAUSE di riserva",
                "Esito: musica partita (9,1 s)",
                "Prima nota 13200 ms dopo la connessione (dopo un comando di AlwaysMu)",
            ),
            lines.drop(1),
        )
    }

    @Test
    fun `registro di prima con 100 righe, ERR 180000 e nomi si legge tutto e cresce fino a 200`() {
        val lines = mutableListOf<String>()
        for (i in 0 until 97) lines += "${t0 + i}|NOISY|||0"
        lines += "${t0 + 97}|ERR|com.spotify.music|MSG|180000"
        lines += "${t0 + 98}|OUT+||BLUETOOTH|0"
        lines += "${t0 + 98}|NAME|WH-1000XM4"
        // 97 + 1 + 1 = 99 eventi; un centesimo evento per arrivare a 100.
        lines += "${t0 + 99}|OUT-||BLUETOOTH|0"
        val old = raw(*lines.toTypedArray())
        val events = EventLog.parse(old)
        assertEquals(100, events.size)
        assertEquals("WH-1000XM4", events[98].name)
        assertEquals(
            "Errore segnalato da Spotify (messaggio nello stato)",
            EventLogFormat.text(events[97]),
        )
        val more = (0 until 150).map { LogEvent(t0 + 1_000 + it, LogType.NOISY) }
        val merged = EventLog.merge(events, more)
        assertEquals(200, merged.size)
        assertEquals(events.takeLast(50), merged.take(50))
        assertEquals(merged, EventLog.parse(EventLog.write(merged)))
        assertEquals(events, EventLog.parse(EventLog.write(events)))
    }

    @Test
    fun `riga SES andata e ritorno`() {
        val e = LogEvent(t0, LogType.SESSION_STATE, "com.spotify.music", value = 3)
        assertEquals("$t0|SES|com.spotify.music||3", EventLog.write(listOf(e)).split('\n')[1])
        assertEquals(listOf(e), EventLog.parse(EventLog.write(listOf(e))))
        val named = EventLog.write(listOf(e.copy(name = "Cuffie")))
        assertEquals(2, named.split('\n').size)
        assertFalse(named.contains("Cuffie"))
        assertEquals(LogType.SESSION_STATE, LogType.fromCode("SES"))
    }

    @Test
    fun `ore di silenzio QUIET START END sopravvivono a scrittura e lettura`() {
        // Piano N° 16: codice QUIET, detail chiuso START|END.
        val events = listOf(
            LogEvent(t0, LogType.QUIET, detail = "START"),
            LogEvent(t0 + 10, LogType.QUIET, detail = "END"),
        )
        assertEquals(events, EventLog.parse(EventLog.write(events)))
        assertEquals(LogType.QUIET, LogType.fromCode("QUIET"))
    }
}
