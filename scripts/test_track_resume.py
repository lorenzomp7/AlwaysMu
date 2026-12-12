"""Guardie sulla diagnostica di ripresa del brano (Piano N° 22):
python3 -m unittest discover -s scripts

Solo osservazione, solo completa con accesso alle notifiche: una riga TRK
per tentativo comandato riuscito, nessun comando correttivo (seek, skip,
playFromMediaId), titolo/artista/mediaId solo input transitorio per hash
salati in memoria, mai persistiti o in log/registro/stato/notifica.
Logica pura nei test JVM TrackResumePolicyTest/EventLogFormatTest.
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
            "METADATA_KEY_MEDIA_ID",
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
        snapshot = corpo(controller, "fun trackSnapshot(", "private fun trackRank")
        guardia = snapshot.index(
            "if (!BuildConfig.HAS_MEDIA_LISTENER || !hasNotificationAccess()) return null"
        )
        self.assertLess(guardia, snapshot.index("activeControllers()"))
        self.assertLess(guardia, snapshot.index("trackSnapshotOf"))
        # Aggiornamento dell'ultimo brano: stesse guardie prima dell'istantanea.
        ultimo = corpo(controller, "private fun updateLastTrack", "fun clearLastTrack")
        self.assertLess(
            ultimo.index("BuildConfig.HAS_MEDIA_LISTENER"),
            ultimo.index("trackSnapshot(pkg)"),
        )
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
        # Policy pura: nessun import android, nessun log o preferenza.
        policy = sorgente("TrackResumePolicy.kt")
        self.assertFalse(any(r.startswith("import android") for r in policy.splitlines()))
        for vietato in ("Log.", "SharedPreferences", "prefs"):
            self.assertNotIn(vietato, policy, vietato)
        # Istantanea: solo hash, mai campi in chiaro.
        snapshot = corpo(policy, "data class TrackSnapshot", "enum class TrackBaselineSource")
        for campo in ("val title", "val artist", "val mediaId:", "val album"):
            self.assertNotIn(campo, snapshot, campo)
        self.assertIn("val mediaIdHash: String?", snapshot)
        self.assertIn("val textHash: String?", snapshot)

    def test_sale_casuale_mai_persistito(self):
        controller = sorgente("MusicController.kt")
        self.assertIn("ByteArray(16).also { SecureRandom().nextBytes(it) }", controller)
        self.assertIn("nextTrackSaltEpoch.getAndIncrement()", controller)
        for riga in controller.splitlines():
            if "prefs" in riga or "Log." in riga:
                self.assertNotIn("trackSalt", riga)
                self.assertNotIn("mediaIdHash", riga)
                self.assertNotIn("textHash", riga)


class RegistroTest(unittest.TestCase):
    def test_detail_policy_uguali_a_event_log_format(self):
        policy = sorgente("TrackResumePolicy.kt")
        blocco = corpo(policy, "val OUTCOMES = listOf(", "val DETAILS")
        esiti_policy = set(re.findall(r'"([A-Z_]+)"', blocco))
        event_log = sorgente("EventLog.kt")
        self.assertIn('TRACK("TRK")', event_log)
        self.assertIn('const val HEADER = "AMLOG1"', event_log)
        formato = corpo(event_log, "private fun trackText", "private fun browserOutcome")
        blocco_esiti = corpo(formato, "val osservato = when (outcome)", "val fascia")
        esiti_formato = set()
        for riga in blocco_esiti.splitlines():
            if "->" in riga:
                esiti_formato.update(re.findall(r'"([A-Z_]+)"', riga.split("->")[0]))
        self.assertEqual(esiti_policy, esiti_formato)
        for esito in esiti_policy:
            self.assertLessEqual(len("P" + esito), 16, esito)
        # Testi «osservato», mai un'accusa.
        self.assertIn("osservato", formato)
        for accusa in ("ha riavviato", "ha saltato", "colpa"):
            self.assertNotIn(accusa, formato)

    def test_nessun_manifest_prefs_stringhe_nuovi(self):
        for percorso in (
            ROOT / "app/src/main/AndroidManifest.xml",
            ROOT / "app/src/completa/AndroidManifest.xml",
            ROOT / "app/src/main/res/values/strings.xml",
        ):
            testo = percorso.read_text(encoding="utf-8")
            self.assertNotIn("TrackResume", testo, str(percorso))
            self.assertNotIn("track_resume", testo, str(percorso))
        prefs = sorgente("Prefs.kt")
        self.assertNotIn("TrackResume", prefs)
        self.assertNotIn("track_resume", prefs)
        self.assertNotIn("TRK", prefs)

    def test_annullamenti_e_token_dedicato(self):
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertIn("private val TRACK_TOKEN = Any()", servizio)
        self.assertIn("TrackResumePolicy.STAGE1_MS", servizio)
        self.assertIn("TrackResumePolicy.STAGE2_MS - TrackResumePolicy.STAGE1_MS", servizio)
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


if __name__ == "__main__":
    unittest.main()
