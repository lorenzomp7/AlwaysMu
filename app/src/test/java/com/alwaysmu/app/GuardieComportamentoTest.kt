package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comportamento che prima controllavano guardie Python cercando testo nel
 * sorgente (test_session_error, test_spotify_broadcast, test_track_resume,
 * test_launch_fallback, test_browser_url, test_compatibility): codici chiusi
 * del registro, registro senza testo libero, diagnostica del brano solo con
 * hash, codici U della pagina scelta.
 */
class GuardieComportamentoTest {

    private val spotify = "com.spotify.music"

    private fun text(type: LogType, pkg: String = "", detail: String = "", value: Long = 0L) =
        EventLogFormat.text(LogEvent(0L, type, pkg, detail, value))

    // ---------- registro: codici chiusi stabili ----------

    @Test
    fun `codici del registro stabili e riconosciuti`() {
        val attesi = mapOf(
            LogType.SESSION_ERROR to "ERR",
            LogType.SPOTIFY to "SPOT",
            LogType.LAUNCH to "LNCH",
            LogType.TRACK to "TRK",
            LogType.HOME to "HOME",
            LogType.COMMAND to "CMD",
            LogType.SESSION_STATE to "SES",
        )
        for ((type, code) in attesi) {
            assertEquals(code, type.code)
            assertEquals(type, LogType.fromCode(code))
        }
        assertEquals("AMLOG1", EventLog.HEADER)
        // Codici unici: nessuna riga si legge come un altro tipo.
        assertEquals(LogType.entries.size, LogType.entries.map { it.code }.toSet().size)
    }

    @Test
    fun `righe ERR SPOT LNCH TRK andata e ritorno nel formato salvato`() {
        val events = listOf(
            LogEvent(1_700_000_000_000L, LogType.SESSION_ERROR, spotify, "MSG", 180_000L),
            LogEvent(1_700_000_001_000L, LogType.SESSION_ERROR, spotify, "NONE", 0L),
            LogEvent(1_700_000_002_000L, LogType.SPOTIFY, spotify, "PLAY", 0L),
            LogEvent(1_700_000_003_000L, LogType.SPOTIFY, spotify, "PAUSE", 0L),
            LogEvent(1_700_000_004_000L, LogType.LAUNCH, spotify, "SHOWN", 0L),
            LogEvent(1_700_000_005_000L, LogType.TRACK, spotify, "PSAME_ID_POS", 2L),
        )
        val raw = EventLog.write(events)
        assertTrue(raw.startsWith("AMLOG1\n"))
        assertTrue(raw.contains("|ERR|$spotify|MSG|180000"))
        assertTrue(raw.contains("|SPOT|$spotify|PAUSE|0"))
        assertTrue(raw.contains("|LNCH|$spotify|SHOWN|0"))
        assertTrue(raw.contains("|TRK|$spotify|PSAME_ID_POS|2"))
        assertEquals(events, EventLog.parse(raw))
    }

    // ---------- registro: mai testo libero ----------

    @Test
    fun `testo libero non entra nel registro salvato`() {
        // Messaggio d'errore di un'app, titolo di un brano, indirizzo di una
        // pagina: nel dettaglio o nel pacchetto vengono scartati alla scrittura.
        val liberi = listOf(
            "Errore di rete: riprova",
            "Bohemian Rhapsody",
            "https://example.com/radio?x=1",
            "Queen – A Night at the Opera",
            "errore",
        )
        for (libero in liberi) {
            val raw = EventLog.write(
                listOf(
                    LogEvent(1L, LogType.SESSION_ERROR, spotify, libero, 0L),
                    LogEvent(2L, LogType.SPOTIFY, libero, "PLAY", 0L),
                ),
            )
            assertFalse(libero, raw.contains(libero))
            val letti = EventLog.parse(raw)
            assertEquals("", letti[0].detail)
            assertEquals("", letti[1].pkg)
        }
        // Una riga a mano con testo libero non si legge proprio.
        assertTrue(EventLog.parse("AMLOG1\n1|ERR|$spotify|Errore di rete|0").isEmpty())
        assertTrue(EventLog.parse("AMLOG1\n1|SPOT|$spotify|Bohemian Rhapsody|0").isEmpty())
    }

    @Test
    fun `il titolo di Spotify sta solo nella riga NAME, mai in dettaglio o pacchetto`() {
        // Piano N° 27 (a): eccezione dichiarata come il nome del dispositivo (registro-e-privacy.md).
        val title = "Bohemian Rhapsody"
        val raw = EventLog.write(listOf(LogEvent(1L, LogType.SPOTIFY, spotify, "PLAY", name = title)))
        val lines = raw.split('\n')
        assertFalse(lines[1].contains(title))
        assertEquals("1|NAME|$title", lines[2])
        // Come testo libero nel dettaglio o nel pacchetto si scarta come prima.
        val libero = EventLog.write(listOf(LogEvent(1L, LogType.SPOTIFY, title, title, 0L, name = title)))
        assertFalse(libero.split('\n')[1].contains(title))
    }

    @Test
    fun `righe LNCH dell'avviso senza etichetta dell'app`() {
        for (detail in listOf("SHOWN", "TAP", "DISMISS", "TIMEOUT", "NONOTIF")) {
            val line = text(LogType.LAUNCH, spotify, detail, 3_000L)
            assertFalse(detail, line.contains("Spotify"))
            assertFalse(detail, line.contains(spotify))
        }
    }

    // ---------- diagnostica del brano (Piano N° 22) ----------

    @Test
    fun `dettagli TRK validi nel registro e testi mai accusatori`() {
        for (detail in TrackCheck.DETAILS) {
            assertTrue(detail, EventLog.isValidDetail(detail))
            assertTrue(detail, detail.length <= 16)
            val line = text(LogType.TRACK, spotify, detail, 1L)
            assertTrue(detail, line.contains(": "))
            for (accusa in listOf("ha riavviato", "ha saltato", "colpa")) {
                assertFalse("$detail: $accusa", line.contains(accusa))
            }
        }
    }

    @Test
    fun `titolo del brano mai nella riga TRK salvata`() {
        val prima = TrackBaseline('P', TrackInfo("Bohemian Rhapsody", "Queen", 600_000L, 3_600_000L))
        val dopo = TrackInfo("Another One", "Queen", 1_000L, 3_600_000L)
        val verdict = TrackCheck.evaluate(prima, dopo, otherAppPlaying = false, finalStage = true, playedMinMs = 15_000L, playedMaxMs = 18_000L)
        val raw = EventLog.write(listOf(LogEvent(1L, LogType.TRACK, spotify, verdict.detail, verdict.resumeAtMs)))
        for (testo in listOf("Bohemian", "bohemian", "Queen", "queen", "Another")) {
            assertFalse(testo, raw.contains(testo))
        }
        assertEquals("PDIFF_TX", EventLog.parse(raw).single().detail)
    }

    // ---------- pagina scelta (Piano N° 33): codici U ----------

    @Test
    fun `pagina scelta codici chiusi U`() {
        assertEquals("SENT_U", HomeReturnPolicy.Source.URL.sentDetail)
        assertEquals('U', CompatibilityMethod.URL_PAGE.code)
        assertTrue(text(LogType.HOME, spotify, "SENT_U", 1_000L).startsWith("Home richiesta dopo l'avvio ("))
        // La pagina non è un metodo classificato: nessuna StartMethod con codice U.
        assertNull(StartMethod.entries.firstOrNull { it.code == 'U' })
    }

    @Test
    fun `comando U nel registro come apertura della pagina scelta`() {
        assertEquals(
            "Comando a Spotify: apertura della pagina scelta",
            text(LogType.COMMAND, spotify, "U"),
        )
    }

    @Test
    fun `riga U del controllo di compatibilita solo coi codici della pagina`() {
        fun urlRow(set: Boolean, handler: Boolean): CompatibilityRow =
            CompatibilityPolicy.rows(
                CompatibilityProbeInput(
                    completa = false,
                    notificationAccess = false,
                    sessionStates = null,
                    notificationPlayPresent = null,
                    browserDeclared = false,
                    mediaButtonDeclared = false,
                    launcherDeclared = true,
                    emptySearchDeclared = false,
                    emptySearchOptIn = false,
                    notificationOptIn = false,
                    installedDetected = true,
                    urlPageSet = set,
                    urlHandlerDeclared = handler,
                ),
            ).single { it.method == CompatibilityMethod.URL_PAGE }
        assertEquals(
            CompatibilityRow(
                CompatibilityMethod.URL_PAGE,
                CompatibilityOutcome.OPT_IN_SPENTO,
                CompatibilityDetail.PAGINA_NON_IMPOSTATA,
            ),
            urlRow(set = false, handler = true),
        )
        assertEquals(
            CompatibilityRow(
                CompatibilityMethod.URL_PAGE,
                CompatibilityOutcome.DICHIARATO,
                CompatibilityDetail.PAGINA_IMPOSTATA_GESTORE_DICHIARATO,
            ),
            urlRow(set = true, handler = true),
        )
        assertEquals(
            CompatibilityRow(
                CompatibilityMethod.URL_PAGE,
                CompatibilityOutcome.NON_DICHIARATO,
                CompatibilityDetail.PAGINA_IMPOSTATA_NESSUN_GESTORE,
            ),
            urlRow(set = true, handler = false),
        )
    }

    // ---------- app musicale predefinita (Piano N° 42) ----------

    @Test
    fun `chiave della predefinita stabile e salvabile nei profili`() {
        // Valore salvato nelle preferenze: cambiarlo romperebbe le scelte già fatte.
        assertEquals("@default_music_app", DefaultMusicAppPolicy.KEY)
        assertTrue(DeviceProfileCodec.isSavableAppKey(DefaultMusicAppPolicy.KEY))
        assertTrue(DeviceProfileCodec.isSavableAppKey(spotify))
        assertFalse(DeviceProfileCodec.isSavableAppKey("@altra_chiave"))
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        val book = listOf(DeviceProfile(key, appKey = DefaultMusicAppPolicy.KEY))
        assertEquals(DefaultMusicAppPolicy.KEY, DeviceProfileCodec.parse(DeviceProfileCodec.write(book)).single().appKey)
    }

    @Test
    fun `predefinita del profilo resta anche se non risolta`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        val g = GlobalSettings(spotify, 50, false, 10, speakerEnabled = false, openAppFirst = false)
        val profilo = DeviceProfile(key, appKey = DefaultMusicAppPolicy.KEY)
        assertEquals(
            DefaultMusicAppPolicy.KEY,
            DeviceProfiles.resolve(profilo, key, g, appInstalled = { false }).appKey,
        )
        // Un'app del profilo non installata lascia invece la globale.
        val altra = DeviceProfile(key, appKey = "com.esempio.app")
        assertEquals(spotify, DeviceProfiles.resolve(altra, key, g, appInstalled = { false }).appKey)
    }

    @Test
    fun `brave solo come nota fissa`() {
        assertEquals("com.brave.browser", CompatibilityPolicy.BRAVE_PACKAGE)
    }
}
