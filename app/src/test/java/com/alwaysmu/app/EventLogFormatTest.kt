package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Testi italiani del registro «Ultimi comandi» (Piano N° 7). */
class EventLogFormatTest {

    private val rome = ZoneId.of("Europe/Rome")
    private val spotify = "com.spotify.music"

    private fun text(type: LogType, pkg: String = "", detail: String = "", value: Long = 0L) =
        EventLogFormat.text(LogEvent(0L, type, pkg, detail, value))

    @Test
    fun `durate leggibili`() {
        assertEquals("850 ms", EventLogFormat.duration(850))
        assertEquals("3,2 s", EventLogFormat.duration(3_170))
        assertEquals("3,2 s", EventLogFormat.duration(3_150))
        assertEquals("60,0 s", EventLogFormat.duration(59_999))
        assertEquals("1 min 5 s", EventLogFormat.duration(65_000))
        assertEquals("0 ms", EventLogFormat.duration(-3))
    }

    @Test
    fun `righe con ora al millisecondo e riga della data`() {
        val at = 1_764_590_400_123L
        val lines = EventLogFormat.lines(listOf(LogEvent(at, LogType.SERVICE_ON)), rome)
        val zdt = Instant.ofEpochMilli(at).atZone(rome)
        assertEquals(
            listOf(
                "— " + zdt.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) + " —",
                zdt.format(DateTimeFormatter.ofPattern("HH:mm:ss.SSS")) + "  Controllo avviato",
            ),
            lines,
        )
    }

    @Test
    fun `cambio di giorno a mezzanotte nuova riga della data`() {
        val midnight = java.time.LocalDate.of(2026, 12, 1).atStartOfDay(rome).toInstant().toEpochMilli()
        val lines = EventLogFormat.lines(
            listOf(LogEvent(midnight - 1_000, LogType.NOISY), LogEvent(midnight + 1_000, LogType.NOISY)),
            rome,
        )
        assertEquals(4, lines.size)
        assertEquals("— 30/11/2026 —", lines[0])
        assertTrue(lines[1].startsWith("23:59:59.000  "))
        assertEquals("— 01/12/2026 —", lines[2])
        assertTrue(lines[3].startsWith("00:00:01.000  "))
    }

    @Test
    fun `tentativo con ordine ed esplorazione`() {
        val t = text(LogType.ATTEMPT, spotify, "LSBK", 1)
        assertEquals(
            "Musica ferma: tentativo con Spotify (ordine: apertura dell'app → sessione → tasto all'app → " +
                "tasto di sistema) – prova dell'ordine standard",
            t,
        )
        assertEquals(
            "Musica ferma: tentativo con Spotify (ordine: sessione → tasto all'app → tasto di sistema → apertura dell'app)",
            text(LogType.ATTEMPT, spotify, "SBKL", 0),
        )
    }

    @Test
    fun `comandi con app sconosciuta e tutti i metodi`() {
        assertEquals("Comando a org.x.y: tasto all'app", text(LogType.COMMAND, "org.x.y", "B"))
        assertEquals("Comando a Spotify: sessione", text(LogType.COMMAND, spotify, "S"))
        assertEquals("Comando a Spotify: tasto di sistema", text(LogType.COMMAND, spotify, "K"))
        assertEquals("Comando a Spotify: apertura dell'app", text(LogType.COMMAND, spotify, "L"))
        assertEquals("Comando a Spotify: PLAY_PAUSE di riserva", text(LogType.COMMAND, spotify, "PP"))
        assertEquals("Comando a Spotify: ricerca vuota (play-from-search)", text(LogType.COMMAND, spotify, "Q"))
    }

    @Test
    fun `esiti dei tentativi`() {
        assertEquals("Esito: musica partita (3,2 s)", text(LogType.RESULT, spotify, "PLAYING", 3_170))
        assertEquals("Esito: nessuna musica (11,0 s)", text(LogType.RESULT, spotify, "NO_MUSIC", 11_000))
        assertEquals("Esito: ancora in caricamento (8,0 s)", text(LogType.RESULT, spotify, "STILL_STARTING", 8_000))
        assertEquals("Tentativo annullato (850 ms)", text(LogType.RESULT, spotify, "CANCELLED", 850))
    }

    @Test
    fun `uscite attesa chiamate pause e prima nota`() {
        assertEquals("Collegato: Bluetooth", text(LogType.OUTPUT_ON, detail = "BLUETOOTH"))
        assertEquals("Collegato: cuffie a filo o USB", text(LogType.OUTPUT_ON, detail = "WIRED"))
        assertEquals("Collegamento doppio ignorato: modalità auto", text(LogType.OUTPUT_DUP, detail = "CAR"))
        assertEquals("Scollegato: altra uscita", text(LogType.OUTPUT_OFF, detail = "OTHER"))
        assertEquals("Android: l'audio passa all'altoparlante", text(LogType.NOISY))
        assertEquals("Attesa dopo la connessione: 10,0 s", text(LogType.GRACE, value = 10_000))
        assertEquals("Nessuna attesa dopo la connessione", text(LogType.GRACE, value = 0))
        assertEquals("Chiamata: niente avvii", text(LogType.CALL))
        assertEquals("Chiamata terminata", text(LogType.CALL_END))
        assertEquals("Pausa dalla notifica: 15 min", text(LogType.SNOOZE, detail = "M15", value = 15))
        assertEquals("Pausa dalla notifica: 1 h", text(LogType.SNOOZE, detail = "M60", value = 60))
        assertEquals("Pausa fino alla connessione", text(LogType.SNOOZE, detail = "RECONNECT"))
        assertEquals("Pausa tua riconosciuta: non riavvio per 30 min", text(LogType.SNOOZE, detail = "AUTO", value = 30))
        assertEquals("Pausa tolta", text(LogType.RESUME))
        assertEquals(
            "Fascia di silenzio: inizio, non avvio la musica", text(LogType.QUIET, detail = "START"),
        )
        assertEquals(
            "Fascia di silenzio: fine, riprendo i controlli", text(LogType.QUIET, detail = "END"),
        )
        assertEquals("Fascia di silenzio", text(LogType.QUIET))
        assertEquals(
            "Prima nota 13200 ms dopo la connessione (dopo un comando di AlwaysMu)",
            text(LogType.FIRST_NOTE, detail = "CMD", value = 13_200),
        )
        assertEquals(
            "Prima nota 2000 ms dopo la connessione (partita da sola: autoradio o app)",
            text(LogType.FIRST_NOTE, detail = "SELF", value = 2_000),
        )
        assertEquals(
            "Prima nota 12000 ms dopo la connessione (rilevata oltre la finestra iniziale)",
            text(LogType.FIRST_NOTE, detail = "LATE", value = 12_000),
        )
        assertEquals(
            "Prima nota 12000 ms dopo la connessione (rilevata da un'altra app)",
            text(LogType.FIRST_NOTE, detail = "OTHER", value = 12_000),
        )
        assertEquals(
            "Prima nota 12000 ms dopo la connessione (app non identificata)",
            text(LogType.FIRST_NOTE, detail = "UNKNOWN", value = 12_000),
        )
        assertEquals("Registro e metodi azzerati", text(LogType.CLEARED))
        assertEquals("Controllo fermato", text(LogType.SERVICE_OFF))
    }

    @Test
    fun `millisecondi esatti`() {
        assertEquals("0 ms", EventLogFormat.millis(-5))
        assertEquals("850 ms", EventLogFormat.millis(850))
        assertEquals("13200 ms", EventLogFormat.millis(13_200))
    }

    @Test
    fun `riga SES a parole col nome Android`() {
        val attesi = listOf(
            "nessuno stato (NONE)", "ferma (STOPPED)", "in pausa (PAUSED)", "in riproduzione (PLAYING)",
            "avanti veloce (FAST_FORWARDING)", "indietro veloce (REWINDING)", "in caricamento (BUFFERING)",
            "errore (ERROR)", "in connessione (CONNECTING)", "verso il brano precedente (SKIPPING_TO_PREVIOUS)",
            "verso il brano successivo (SKIPPING_TO_NEXT)", "verso un brano della coda (SKIPPING_TO_QUEUE_ITEM)",
        )
        for ((i, t) in attesi.withIndex()) {
            assertEquals("Stato della sessione di Spotify: $t", text(LogType.SESSION_STATE, spotify, value = i.toLong()))
        }
        assertEquals("Stato della sessione di Spotify: stato 42", text(LogType.SESSION_STATE, spotify, value = 42))
        assertEquals("Stato della sessione di Spotify: stato 10000000000", text(LogType.SESSION_STATE, spotify, value = 10_000_000_000L))
        assertEquals("Stato della sessione di app sconosciuta: in pausa (PAUSED)", text(LogType.SESSION_STATE, "", value = 2))
    }

    @Test
    fun `riconnessione in ordine connessione, attesa, Play, PLAYING con i millisecondi`() {
        val base = java.time.ZonedDateTime.of(2026, 12, 14, 8, 15, 2, 517_000_000, rome).toInstant().toEpochMilli()
        val events = listOf(
            LogEvent(base, LogType.OUTPUT_ON, detail = "BLUETOOTH", name = "WH-1000XM4"),
            LogEvent(base + 4, LogType.GRACE, value = 3_000),
            LogEvent(base + 3_010, LogType.ATTEMPT, spotify, "SBKL"),
            LogEvent(base + 3_012, LogType.COMMAND, spotify, "S"),
            LogEvent(base + 3_391, LogType.SESSION_STATE, spotify, value = 3),
            LogEvent(base + 3_392, LogType.FIRST_NOTE, detail = "CMD", value = 3_391),
            LogEvent(base + 3_400, LogType.RESULT, spotify, "PLAYING", 380),
        )
        assertEquals(
            listOf(
                "— 14/12/2026 —",
                "08:15:02.517  Collegato: Bluetooth WH-1000XM4",
                "08:15:02.521  Attesa dopo la connessione: 3,0 s",
                "08:15:05.527  Musica ferma: tentativo con Spotify (ordine: sessione → tasto all'app → tasto di sistema → apertura dell'app)",
                "08:15:05.529  Comando a Spotify: sessione",
                "08:15:05.908  Stato della sessione di Spotify: in riproduzione (PLAYING)",
                "08:15:05.909  Prima nota 3391 ms dopo la connessione (dopo un comando di AlwaysMu)",
                "08:15:05.917  Esito: musica partita (380 ms)",
            ),
            EventLogFormat.lines(EventLog.parse(EventLog.write(events)), rome),
        )
    }

    @Test
    fun `intestazione esatta`() {
        assertEquals(
            "AlwaysMu 1.0.5 (completa) · Android API 34 · ultimi 37 eventi",
            EventLogFormat.header("1.0.5", "completa", 34, 37),
        )
    }

    // ---------- Ripresa senza aprire l'app (Piano N° 8) ----------

    @Test
    fun `tentativo e comando con la ripresa`() {
        assertEquals(
            "Musica ferma: tentativo con Spotify (ordine: sessione → ripresa senza aprire l'app → tasto all'app → " +
                "tasto di sistema → apertura dell'app)",
            text(LogType.ATTEMPT, spotify, "SRBKL", 0),
        )
        assertEquals("Comando a Spotify: ripresa senza aprire l'app", text(LogType.COMMAND, spotify, "R"))
    }

    @Test
    fun `tentativo e comando con il play dalla notifica`() {
        assertEquals(
            "Musica ferma: tentativo con Spotify (ordine: sessione → Play dalla notifica → " +
                "ripresa senza aprire l'app → tasto all'app → tasto di sistema → apertura dell'app)",
            text(LogType.ATTEMPT, spotify, "SNRBKL", 0),
        )
        assertEquals("Comando a Spotify: Play dalla notifica", text(LogType.COMMAND, spotify, "N"))
    }

    @Test
    fun `righe BRW con esito e tipo di servizio`() {
        assertEquals(
            "Ripresa senza aprire Spotify: comando inviato (classico e Media3, 412 ms)",
            text(LogType.BROWSER, spotify, "PLAY_CM", 412),
        )
        assertEquals(
            "Ripresa senza aprire Spotify: rifiutata dall'app (Media3 library, 1,2 s)",
            text(LogType.BROWSER, spotify, "REFUSED_ML", 1_200),
        )
        assertEquals("Ripresa senza aprire org.x.y: nessuna risposta (servizio classico, 4,0 s)", text(LogType.BROWSER, "org.x.y", "TIMEOUT_C", 4_000))
        assertEquals("Ripresa senza aprire Spotify: musica già in partenza (Media3 session, 300 ms)", text(LogType.BROWSER, spotify, "SKIP_MS", 300))
        assertEquals("Ripresa senza aprire Spotify: collegamento perso (servizio classico, 0 ms)", text(LogType.BROWSER, spotify, "LOST_C", 0))
        assertEquals("Ripresa senza aprire Spotify: errore (servizio classico, 5 ms)", text(LogType.BROWSER, spotify, "ERROR_C", 5))
        assertEquals("Ripresa senza aprire Spotify: annullata (servizio classico, 5 ms)", text(LogType.BROWSER, spotify, "CANCEL_C", 5))
        assertEquals("Ripresa senza aprire l'app", text(LogType.BROWSER, spotify, "BOH_C", 5))
        assertEquals("Ripresa senza aprire l'app", text(LogType.BROWSER, spotify, "", 5))
    }

    @Test
    fun `righe HOLD dell'attesa all'avvio`() {
        assertEquals("Telefono acceso: nessun avvio per 12 s", text(LogType.HOLD, detail = "BOOT", value = 12_000))
        assertEquals("AlwaysMu aggiornato: nessun avvio per 30 s", text(LogType.HOLD, detail = "UPDATE", value = 30_000))
        assertEquals("AlwaysMu aggiornato: nessun avvio per 1 h", text(LogType.HOLD, detail = "UPDATE", value = 3_600_000))
        assertEquals("AlwaysMu aggiornato: nessun avvio per 1 min 30 s", text(LogType.HOLD, detail = "UPDATE", value = 89_001))
        // Secondi arrotondati per eccesso, come nello stato; mai un testo vuoto.
        assertEquals("Telefono acceso: nessun avvio per 12 s", text(LogType.HOLD, detail = "BOOT", value = 11_001))
        assertEquals("Telefono acceso: nessun avvio per 1 s", text(LogType.HOLD, detail = "BOOT", value = 1))
        assertEquals("Telefono acceso: nessun avvio per 0 s", text(LogType.HOLD, detail = "BOOT", value = 0))
        assertEquals("0 s", EventLogFormat.wholeSeconds(-5))
        assertEquals(Prefs.formatInterval(Int.MAX_VALUE), EventLogFormat.wholeSeconds(Long.MAX_VALUE))
        assertEquals("Attesa all'avvio", text(LogType.HOLD, detail = "USER", value = 5_000))
        assertEquals("Attesa all'avvio", text(LogType.HOLD, detail = "", value = 0))
        // Riga scritta e riletta: il codice HOLD si conserva.
        val raw = EventLog.write(listOf(LogEvent(1_764_590_400_000L, LogType.HOLD, "", "BOOT", 12_000)))
        assertEquals(listOf(LogEvent(1_764_590_400_000L, LogType.HOLD, "", "BOOT", 12_000)), EventLog.parse(raw))
    }
    @Test
    fun `righe LNCH apertura con PendingIntent o diretta`() {
        assertEquals(
            "Apertura dell'app: invio con PendingIntent (Android API 34)",
            text(LogType.LAUNCH, spotify, "PI", 34),
        )
        assertEquals(
            "Apertura dell'app: avvio diretto (Android API 33)",
            text(LogType.LAUNCH, spotify, "DIRECT", 33),
        )
        assertEquals(
            "Apertura dell'app: avvio diretto (Android API 34)",
            text(LogType.LAUNCH, spotify, "DIRECT", 34),
        )
        assertEquals(
            "Avviso di ripartenza mostrato: tocco per riprovare l'apertura",
            text(LogType.LAUNCH, spotify, "SHOWN"),
        )
        assertEquals(
            "Avviso di ripartenza toccato dopo 3,2 s: riprovo",
            text(LogType.LAUNCH, spotify, "TAP", 3_200),
        )
        assertEquals(
            "Avviso di ripartenza chiuso senza tocco",
            text(LogType.LAUNCH, spotify, "DISMISS"),
        )
        assertEquals(
            "Avviso di ripartenza scaduto dopo 1 min",
            text(LogType.LAUNCH, spotify, "TIMEOUT", 60_000),
        )
        assertEquals(
            "Notifiche disattivate: avviso di ripartenza non mostrato",
            text(LogType.LAUNCH, spotify, "NONOTIF"),
        )
        assertEquals("Apertura dell'app", text(LogType.LAUNCH, spotify, "ALTRO", 34))
        // Mai etichette o dispositivi nelle righe LNCH: solo codici chiusi.
        for (detail in listOf("PI", "DIRECT", "SHOWN", "TAP", "DISMISS", "TIMEOUT", "NONOTIF")) {
            val line = text(LogType.LAUNCH, spotify, detail, 34)
            assertTrue(detail, !line.contains("Spotify") && !line.contains(spotify))
        }
        val raw = EventLog.write(listOf(LogEvent(1_764_590_400_000L, LogType.LAUNCH, spotify, "PI", 34)))
        assertEquals(
            listOf(LogEvent(1_764_590_400_000L, LogType.LAUNCH, spotify, "PI", 34)),
            EventLog.parse(raw),
        )
    }

    @Test
    fun `righe HOME richiesta e non richiesta senza etichette`() {
        // Piano N° 40: «richiesta» è l'invio accettato, non la Home mostrata.
        for (detail in listOf("SENT_L", "SENT_Q", "SENT_TAP", "SENT_U")) {
            assertEquals(
                "Home richiesta dopo l'avvio (6,5 s dall'apertura)",
                text(LogType.HOME, spotify, detail, 6_500),
            )
        }
        assertEquals(
            "Home non richiesta: schermo spento (6,5 s dall'apertura)",
            text(LogType.HOME, spotify, "SKIP_SCREEN", 6_500),
        )
        assertEquals(
            "Home non richiesta: telefono bloccato (6,5 s dall'apertura)",
            text(LogType.HOME, spotify, "SKIP_LOCKED", 6_500),
        )
        assertEquals(
            "Home non richiesta: chiamata o audio da chiamata (6,5 s dall'apertura)",
            text(LogType.HOME, spotify, "SKIP_CALL", 6_500),
        )
        assertEquals(
            "Home non richiesta: fascia di silenzio (6,5 s dall'apertura)",
            text(LogType.HOME, spotify, "SKIP_QUIET", 6_500),
        )
        assertEquals(
            "Home non richiesta: pausa temporanea (6,5 s dall'apertura)",
            text(LogType.HOME, spotify, "SKIP_SNOOZE", 6_500),
        )
        assertEquals(
            "Home non richiesta: contesto cambiato (6,5 s dall'apertura)",
            text(LogType.HOME, spotify, "SKIP_CHANGED", 6_500),
        )
        assertEquals(
            "Home non richiesta: musica non più in riproduzione (6,5 s dall'apertura)",
            text(LogType.HOME, spotify, "SKIP_NOT_PLAYING", 6_500),
        )
        assertEquals(
            "Home non richiesta: troppo tardi (6,5 s dall'apertura)",
            text(LogType.HOME, spotify, "SKIP_STALE", 6_500),
        )
        assertEquals(
            "Home non richiesta: richiesta recente (6,5 s dall'apertura)",
            text(LogType.HOME, spotify, "SKIP_COOLDOWN", 6_500),
        )
        assertEquals(
            "Home non richiesta: invio rifiutato (6,5 s dall'apertura)",
            text(LogType.HOME, spotify, "FAILED", 6_500),
        )
        assertEquals("Home non richiesta", text(LogType.HOME, spotify, "ALTRO", 6_500))
        // Mai etichette o pacchetti nel testo HOME: solo codici chiusi.
        val details = listOf(
            "SENT_L", "SENT_Q", "SENT_TAP", "SENT_U", "SKIP_SCREEN", "SKIP_LOCKED", "SKIP_CALL",
            "SKIP_QUIET", "SKIP_SNOOZE", "SKIP_CHANGED", "SKIP_NOT_PLAYING", "SKIP_STALE",
            "SKIP_COOLDOWN", "FAILED",
        )
        for (detail in details) {
            val line = text(LogType.HOME, spotify, detail, 6_500)
            assertTrue(detail, !line.contains("Spotify") && !line.contains(spotify))
            assertTrue(detail, EventLog.isValidDetail(detail))
        }
        // Andata e ritorno nel formato salvato, codice HOME conservato.
        val events = details.map { LogEvent(1_700_000_000_000L, LogType.HOME, spotify, it, 6_500) }
        assertEquals(events, EventLog.parse(EventLog.write(events)))
    }

    @Test
    fun `domanda alla connessione - testi ASK senza nome del dispositivo`() {
        assertEquals("Chiesto se avviare la musica alla connessione", text(LogType.ASK, detail = "SHOWN"))
        assertEquals("Risposta alla domanda: avvia la musica", text(LogType.ASK, detail = "YES"))
        assertEquals("Risposta alla domanda: non ora", text(LogType.ASK, detail = "NO"))
        assertEquals("Nessuna risposta alla domanda: musica non avviata", text(LogType.ASK, detail = "TIMEOUT"))
        assertEquals(
            "Notifiche disattivate: domanda non mostrata, musica non avviata",
            text(LogType.ASK, detail = "NONOTIF"),
        )
        assertEquals("Domanda alla connessione", text(LogType.ASK, detail = "ALTRO"))
        // Andata e ritorno nel formato salvato.
        val events = listOf("SHOWN", "YES", "NO", "TIMEOUT", "NONOTIF")
            .map { LogEvent(1_700_000_000_000L, LogType.ASK, detail = it) }
        assertEquals(events, EventLog.parse(EventLog.write(events)))
    }

    // ---------- Diagnostica del brano (Piano N° 22) ----------

    @Test
    fun `righe TRK testi osservato senza accusa`() {
        val pre = "Brano osservato (Spotify, rispetto a prima del tentativo): "
        assertEquals(
            pre + "stesso brano osservato, posizione coerente, ripreso a 45:02",
            text(LogType.TRACK, spotify, "PSAME_TX_POS", 2_702_000),
        )
        assertEquals(
            "Ripresa diversa \u00b7 " + pre +
                "stesso brano osservato, posizione vicino all'inizio, ripreso a 00:01",
            text(LogType.TRACK, spotify, "PSAME_TX_RST", 1_000),
        )
        assertEquals(
            "Ripresa diversa \u00b7 " + pre + "brano diverso osservato",
            text(LogType.TRACK, spotify, "PDIFF_TX", 0),
        )
        assertEquals(
            pre + "stesso brano osservato, posizione indietro, ripreso a 30:01",
            text(LogType.TRACK, spotify, "PSAME_TX_BACK", 30 * 60_000L + 1_000),
        )
        assertEquals(
            pre + "stesso brano osservato, posizione coerente, ripreso a 125:40",
            text(LogType.TRACK, spotify, "PSAME_TX_POS", (125 * 60 + 40) * 1_000L),
        )
        // Righe vecchie (fascia 0-6) o senza posizione: niente «ripreso a» ne fascia.
        for (old in listOf(0L, 2L, 6L)) {
            val line = text(LogType.TRACK, spotify, "PSAME_TX_POS", old)
            assertEquals(pre + "stesso brano osservato, posizione coerente", line)
        }
        // Ripartenza con ripresa sotto il secondo: «00:00», non una riga vecchia.
        assertEquals(
            "Ripresa diversa \u00b7 " + pre +
                "stesso brano osservato, posizione vicino all'inizio, ripreso a 00:00",
            text(LogType.TRACK, spotify, "PSAME_TX_RST", 7),
        )
        assertEquals(
            pre + "stesso brano osservato, posizione coerente, ripreso a 00:00",
            text(LogType.TRACK, spotify, "PSAME_TX_POS", 999),
        )
        assertEquals("Brano osservato (Spotify)", text(LogType.TRACK, spotify, "PSAME_ID_POS", 2))
        assertEquals(
            "Brano osservato (Spotify, rispetto all'ultimo brano visto): " +
                "stesso brano osservato, posizione non confrontabile",
            text(LogType.TRACK, spotify, "LSAME_TX_UNKPOS", 0),
        )
        assertEquals(
            "Brano osservato (Spotify, senza brano di confronto): " +
                "nessun brano di confronto osservato",
            text(LogType.TRACK, spotify, "NUNK_NOBASE", 0),
        )
        assertEquals(
            pre + "altro brano osservato, fine naturale possibile",
            text(LogType.TRACK, spotify, "PNEXT_ENDED", 0),
        )
        assertEquals(
            pre + "in riproduzione un'altra app osservata",
            text(LogType.TRACK, spotify, "POTHER_APP", 0),
        )
        // Ogni detail della policy ha un testo dedicato; «Ripresa diversa» solo per gli avvisi.
        for (detail in TrackCheck.DETAILS) {
            val line = text(LogType.TRACK, spotify, detail, 1)
            assertTrue(detail, line.contains("Brano osservato (Spotify, "))
            assertEquals(detail, detail.drop(1) in TrackCheck.WARNING_OUTCOMES, line.startsWith("Ripresa diversa"))
        }
        assertEquals("Brano osservato (Spotify)", text(LogType.TRACK, spotify, "PALTRO", 0))
        // Andata e ritorno nel formato salvato AMLOG1 invariato.
        val events = listOf(
            LogEvent(1_700_000_000_000L, LogType.TRACK, spotify, "PSAME_TX_POS", 2_702_000),
            LogEvent(1_700_000_001_000L, LogType.TRACK, spotify, "NUNK_NOBASE", 0),
        )
        val raw = EventLog.write(events)
        assertTrue(raw.startsWith("AMLOG1\n"))
        assertTrue(raw.contains("|TRK|$spotify|PSAME_TX_POS|2702000"))
        assertEquals(events, EventLog.parse(raw))
    }

    @Test
    fun `righe VOL del volume alla disconnessione`() {
        assertEquals(
            "Volume alla disconnessione: uscita precedente riportata al volume di prima (indice 4)",
            text(LogType.VOLUME, detail = "RESTORE", value = 4),
        )
        assertEquals(
            "Volume alla disconnessione: volume finale salvato come volume del dispositivo (60%)",
            text(LogType.VOLUME, detail = "LEARN", value = 60),
        )
        assertEquals(
            "Volume alla disconnessione: l'uscita precedente ha già il suo volume, non toccato (indice 5)",
            text(LogType.VOLUME, detail = "KEPT", value = 5),
        )
        assertEquals(
            "Volume alla disconnessione: non salvato, è ancora il volume impostato da AlwaysMu",
            text(LogType.VOLUME, detail = "SKIP_SAME"),
        )
        assertEquals(
            "Volume alla disconnessione: non toccato, volume cambiato da te",
            text(LogType.VOLUME, detail = "SKIP_USER"),
        )
        assertEquals(
            "Volume alla disconnessione: non toccato, chiamata o squillo",
            text(LogType.VOLUME, detail = "SKIP_CALL"),
        )
        assertEquals(
            "Volume alla disconnessione: non toccato, lo avrebbe alzato",
            text(LogType.VOLUME, detail = "SKIP_RAISE"),
        )
        assertEquals(
            "Volume alla disconnessione: non toccato, uscita diversa da quella di ripiego",
            text(LogType.VOLUME, detail = "SKIP_OUTPUT"),
        )
        assertEquals(
            "Volume alla disconnessione: non toccato, dati non sufficienti",
            text(LogType.VOLUME, detail = "SKIP_STALE"),
        )
        assertEquals(
            "Volume alla disconnessione: operazione rifiutata",
            text(LogType.VOLUME, detail = "FAILED", value = 4),
        )
        assertEquals(
            "Volume ri-sincronizzato alla connessione (indice 8)",
            text(LogType.VOLUME, detail = "NUDGE", value = 8),
        )
        assertEquals(
            "Ri-sincronizzazione del volume non riuscita (indice 8)",
            text(LogType.VOLUME, detail = "NUDGE_FAILED", value = 8),
        )
        assertEquals("Volume alla disconnessione", text(LogType.VOLUME, detail = "BOH"))
        // Riga scritta e riletta: il codice VOL si conserva, senza dispositivo.
        // Anche NUDGE si conserva senza dispositivo: solo codice e target.
        val nudgeRaw = EventLog.write(listOf(LogEvent(1_764_590_400_000L, LogType.VOLUME, "", "NUDGE", 8)))
        assertTrue(nudgeRaw.contains("|VOL||NUDGE|8"))
        assertEquals(
            listOf(LogEvent(1_764_590_400_000L, LogType.VOLUME, "", "NUDGE", 8)),
            EventLog.parse(nudgeRaw),
        )
        val raw = EventLog.write(listOf(LogEvent(1_764_590_400_000L, LogType.VOLUME, "", "RESTORE", 4)))
        assertEquals(
            listOf(LogEvent(1_764_590_400_000L, LogType.VOLUME, "", "RESTORE", 4)),
            EventLog.parse(raw),
        )
    }

    @Test
    fun `riga LRN dell apprendimento apri prima l app senza dispositivo`() {
        val t = text(LogType.LEARN, spotify, "OPEN_FIRST", 'B'.code.toLong())
        assertEquals("Imparato: apro prima l'app su questo dispositivo (audio come una chiamata)", t)
        assertEquals(LogType.LEARN, LogType.fromCode("LRN"))
    }

    @Test
    fun `riga ASK OPEN dell apri app`() {
        assertEquals("Risposta alla domanda: apri l'app, AlwaysMu non avvia la musica", text(LogType.ASK, detail = "OPEN"))
    }

    @Test
    fun `righe della playlist senza URI`() {
        assertEquals("Comando a Spotify: apertura della playlist scelta", text(LogType.COMMAND, spotify, "P"))
        assertEquals("Apertura della playlist non riuscita", text(LogType.LAUNCH, spotify, "P_FAILED"))
        assertEquals("Playlist non aperta: AlwaysMu non può aprire l'app da qui", text(LogType.LAUNCH, spotify, "P_BLOCKED"))
        assertEquals("Playlist non aperta: l'app scelta non apre questo indirizzo", text(LogType.LAUNCH, spotify, "P_NOAPP"))
    }

    @Test
    fun `righe VOL del volume chiamata`() {
        assertEquals(
            "Audio come una chiamata: volume della chiamata al 40%",
            text(LogType.VOLUME, detail = "CALL_STREAM", value = 40),
        )
        assertEquals(
            "Audio come una chiamata: volume della chiamata non impostato (40%)",
            text(LogType.VOLUME, detail = "CALL_STREAM_FAILED", value = 40),
        )
    }
}
