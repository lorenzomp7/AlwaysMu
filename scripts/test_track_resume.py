"""Guardie sulla diagnostica di ripresa del brano (Piano N° 22):
python3 -m unittest discover -s scripts

Solo osservazione, solo completa con accesso alle notifiche: una riga TRK
per tentativo comandato riuscito, nessun comando correttivo (seek, skip,
playFromMediaId); confronto semplice TrackCheck, senza hash dal 13/12/2026:
titolo e artista solo in memoria, mai persistiti o in log/registro/stato/
notifica; sul disco solo il contatore per app AMTRK1 (pacchetti e numeri).
Logica pura nei test JVM TrackCheckTest/EventLogFormatTest; dettagli TRK
validi, testi mai accusatori e titolo mai nella riga TRK in
GuardieComportamentoTest; manifest e testi in test_manifest.py. Qui resta il
cablaggio in controller e servizio (chiavi metadata lette, guardie prima
della lettura, punti di annullamento, niente log del testo), che non è una
policy pura.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
KT = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(sorgente_testo: str, inizio: str, fine: str) -> str:
    start = sorgente_testo.index(inizio)
    return sorgente_testo[start:sorgente_testo.index(fine, start)]


class MetadataTest(unittest.TestCase):
    def test_chiavi_metadata_solo_music_controller(self):
        consentite = {
            "METADATA_KEY_TITLE",
            "METADATA_KEY_DISPLAY_TITLE",
            "METADATA_KEY_ARTIST",
            "METADATA_KEY_ALBUM_ARTIST",
            "METADATA_KEY_DURATION",
        }
        for path in sorted(KT.glob("*.kt")):
            chiavi = set(re.findall(r"METADATA_KEY_[A-Z_]+", path.read_text(encoding="utf-8")))
            if path.name == "MusicController.kt":
                self.assertEqual(chiavi, consentite)
            else:
                self.assertEqual(chiavi, set(), path.name)
        controller = sorgente("MusicController.kt")
        # Mai display subtitle, album o activeQueueItemId.
        self.assertNotIn("METADATA_KEY_DISPLAY_SUBTITLE", controller)
        self.assertNotIn("METADATA_KEY_ALBUM)", controller)
        for path in sorted(KT.glob("*.kt")):
            testo = path.read_text(encoding="utf-8")
            self.assertNotIn(".activeQueueItemId", testo, path.name)
            self.assertNotIn("getActiveQueueItemId", testo, path.name)

    def test_nessun_comando_correttivo(self):
        for path in sorted(KT.glob("*.kt")):
            testo = path.read_text(encoding="utf-8")
            for vietato in ("seekTo", "skipToNext", "skipToPrevious",
                            "skipToQueueItem", "playFromMediaId"):
                self.assertNotIn(vietato + "(", testo, f"{path.name}: {vietato}")

    def test_guardie_prima_della_lettura(self):
        controller = sorgente("MusicController.kt")
        lettura = corpo(controller, "private fun trackRead(", "private fun trackRank")
        guardia = lettura.index(
            "if (!BuildConfig.HAS_MEDIA_LISTENER || !hasNotificationAccess()) return null"
        )
        self.assertLess(guardia, lettura.index("activeControllers()"))
        self.assertLess(guardia, lettura.index("trackInfoOf"))
        # Istantanea e ultimo brano passano entrambi dalla lettura con le guardie.
        self.assertIn("fun trackSnapshot(pkg: String): TrackInfo? = trackRead(pkg)?.second", controller)
        ultimo = corpo(controller, "private fun updateLastTrack", "fun clearLastTrack")
        self.assertIn("trackRead(pkg)", ultimo)
        self.assertNotIn("activeControllers()", ultimo)
        # Servizio: baseline e armamento solo completa con accesso.
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertIn(
            "attemptTrackEligible = BuildConfig.HAS_MEDIA_LISTENER && music.hasNotificationAccess()",
            servizio,
        )
        armamento = corpo(servizio, "private fun armTrackObservation", "private fun checkTrackObservation")
        self.assertIn(
            "if (!BuildConfig.HAS_MEDIA_LISTENER || !music.hasNotificationAccess()) return",
            armamento,
        )
        # Baseline prima di comandi e riga TRY in startPlayback.
        avvio = corpo(servizio, "private fun startPlayback()", "private fun notificationPlayEnabled")
        self.assertLess(avvio.index("music.trackSnapshot(pkg)"), avvio.index("LogType.ATTEMPT"))
        self.assertLess(avvio.index("music.trackBaseline"), avvio.index("LogType.ATTEMPT"))
        # Armamento solo tentativo comandato in finishPlaying.
        fine = corpo(servizio, "private fun finishPlaying", "private fun clearAttemptTrack")
        self.assertIn("if (commanded) armTrackObservation(budget.pkg)", fine)

    def test_callback_sola_istantanea_semantica_intatta(self):
        controller = sorgente("MusicController.kt")
        watch = corpo(controller, "fun watchSession(", "fun hasWatchedSession")
        self.assertIn("override fun onMetadataChanged", watch)
        metadata = corpo(watch, "override fun onMetadataChanged", "override fun onSessionDestroyed")
        self.assertIn("updateLastTrack", metadata)
        self.assertNotIn("onState(", metadata)
        stato = corpo(watch, "override fun onPlaybackStateChanged", "override fun onMetadataChanged")
        self.assertIn("updateLastTrack", stato)
        self.assertIn("onState(it.state, false, it.errorMessage)", stato)
        self.assertIn("onState(it.state, true, it.errorMessage)", watch)


class PrivacyTest(unittest.TestCase):
    def test_nessuna_variabile_testo_in_log_registro_prefs_stato(self):
        # Nelle funzioni della diagnostica niente log Android, registro,
        # preferenze, stato o notifica: solo hash in memoria e riga TRK.
        controller = sorgente("MusicController.kt")
        for inizio, fine in (
            ("fun trackSnapshot(", "fun selectedSessionErrorMessage"),
        ):
            testo = corpo(controller, inizio, fine)
            for vietato in ("Log.", "log(", "prefs", "setStatus", "LiveStatus", "notify("):
                self.assertNotIn(vietato, testo, vietato)
        servizio = sorgente("MusicWatchdogService.kt")
        osservazione = corpo(
            servizio, "private fun clearAttemptTrack", "private fun finishAttempt"
        )
        for vietato in ("Log.", "setStatus", "LiveStatus", "notify(",
                        "rawTitle", "rawArtist", "rawMediaId",
                        "mediaIdHash", "textHash", "wakeLock", "acquire("):
            self.assertNotIn(vietato, osservazione, vietato)
        # Preferenze solo lette (enabled, generazione), mai scritte da qui.
        self.assertIsNone(re.search(r"prefs\.[A-Za-z]+\s*=[^=]", osservazione))
        # L'unica riga del registro è TRK con pacchetto, codice e fascia.
        self.assertEqual(osservazione.count("log(LogType.TRACK"), 1)
        self.assertIn(
            "log(LogType.TRACK, observation.pkg, verdict.detail, verdict.bucket)",
            osservazione,
        )
        self.assertIn("flushLog()", osservazione)

    def test_titolo_solo_in_memoria_senza_hash(self):
        # Piano N° 22 semplificato: niente hash né sale; titolo e artista solo
        # in memoria (TrackInfo), mai nelle preferenze, nel log Android o nel
        # contatore delle riprese diverse.
        controller = sorgente("MusicController.kt")
        for vietato in ("SecureRandom", "MessageDigest", "trackSalt", "Hash("):
            self.assertNotIn(vietato, controller)
        for riga in controller.splitlines():
            if "prefs" in riga or "Log." in riga:
                self.assertNotIn("title", riga.lower())
                self.assertNotIn("lastTrack", riga)
        contatore = sorgente("TrackWarnings.kt")
        self.assertNotIn("title", contatore.lower())
        self.assertNotIn("TrackInfo", contatore)


class RegistroTest(unittest.TestCase):
    def test_nessuna_preferenza_nuova(self):
        prefs = sorgente("Prefs.kt")
        self.assertNotIn("TrackResume", prefs)
        self.assertNotIn("track_resume", prefs)
        self.assertNotIn("TRK", prefs)

    def test_annullamenti_e_token_dedicato(self):
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertIn("private val TRACK_TOKEN = Any()", servizio)
        self.assertIn("TrackCheck.STAGE1_MS", servizio)
        self.assertIn("TrackCheck.STAGE2_MS - TrackCheck.STAGE1_MS", servizio)
        # Annullamenti senza riga: nuovo tentativo, Ferma, distruzione,
        # chiamata, quiet, perdita uscita, cambio app, revoca accesso.
        self.assertGreaterEqual(servizio.count("clearTrackObservation()"), 8)
        self.assertGreaterEqual(servizio.count("music.clearLastTrack()"), 3)
        controllo = corpo(
            servizio, "private fun checkTrackObservation", "private fun finishAttempt"
        )
        for guardia in ("music.isInCall()", "isQuietNow()", "music.hasNotificationAccess()",
                        "prefs.diagGeneration != observation.diagGen",
                        "effectivePackage() != observation.pkg",
                        "OutputDecision.ALLOW", "observation.seq != attemptSeq"):
            self.assertIn(guardia, controllo, guardia)
        # Statistiche e verdetto invariati: l'osservazione non tocca metodi.
        for vietato in ("learnMethod", "methodStats", "AttemptResult", "budget."):
            self.assertNotIn(vietato, controllo, vietato)


class StatisticheAppTest(unittest.TestCase):
    """Piano N° 22: «Ripresa diversa: N volte» anche con «Ricorda il metodo» spento,
    in una frase senza simboli (le voci 61 e 62 vincono sulla 22)."""

    def test_riga_prima_del_ritorno_a_memoria_spenta(self):
        main = (ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app" / "MainActivity.kt").read_text(encoding="utf-8")
        corpo = main[main.index("private fun refreshMethodSummary()"):]
        corpo = corpo[:corpo.index("\n    }\n")]
        self.assertLess(corpo.index("AppStatsText.warningsLine("), corpo.index("if (!prefs.methodMemory) {"))
        spento = corpo[corpo.index("if (!prefs.methodMemory) {"):corpo.index("return")]
        self.assertIn("AppStatsText.compose(getString(R.string.method_summary_off), warnings)", spento)
        stringhe = (ROOT / "app" / "src" / "main" / "res" / "values" / "strings.xml").read_text(encoding="utf-8")
        self.assertIn('<string name="track_warnings_summary">Ripresa diversa: %1$d volte</string>', stringhe)


if __name__ == "__main__":
    unittest.main()
