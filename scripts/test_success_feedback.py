"""Guardie sul feedback di successo (Piano N° 67): python3 -m unittest discover -s scripts

Verifica senza telefono: nessun permesso di vibrazione e nessuna API di
vibrazione diretta (solo il feedback aptico della vista, con flags 0, così
valgono le impostazioni di sistema), opt-in spento di default, emissione solo
dal servizio dopo lo stato nuovo, baseline in primo piano senza rigioco dei
successi in secondo piano. La logica (shouldEmit/present, cooldown) è nei
test JVM FeedbackPolicyTest.
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
AND = "{http://schemas.android.com/apk/res/android}"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def manifest(path: Path) -> ET.Element:
    return ET.parse(path).getroot()


class NessunPermessoTest(unittest.TestCase):
    def test_nessun_permesso_vibrazione_nei_manifest(self):
        for path in (MAIN / "AndroidManifest.xml",
                     ROOT / "app" / "src" / "completa" / "AndroidManifest.xml"):
            with self.subTest(manifest=str(path)):
                permessi = [el.get(f"{AND}name") or ""
                            for el in manifest(path).iter("uses-permission")]
                self.assertFalse(any("VIBRATE" in p for p in permessi), permessi)

    def test_nessuna_api_vibrazione_diretta(self):
        # Solo performHapticFeedback sulla vista: niente servizio di sistema
        # di vibrazione, che richiederebbe il permesso e ignorerebbe le
        # impostazioni aptiche dell'utente.
        for path in sorted(KT.glob("*.kt")):
            with self.subTest(file=path.name):
                testo = path.read_text(encoding="utf-8")
                self.assertNotIn("Vibrator", testo)
                self.assertNotIn("VIBRATE", testo)

    def test_nessuna_forzatura_aptica(self):
        # Flags 0 sempre: niente FLAG_IGNORE_* che scavalchi le impostazioni
        # di sistema o della vista.
        for path in sorted(KT.glob("*.kt")):
            with self.subTest(file=path.name):
                self.assertNotIn("FLAG_IGNORE", path.read_text(encoding="utf-8"))


class PrefsTest(unittest.TestCase):
    def test_opt_in_spento_di_default_e_chiavi(self):
        prefs = sorgente("Prefs.kt")
        self.assertIn('KEY_SUCCESS_FEEDBACK_ENABLED = "success_feedback_enabled"', prefs)
        self.assertIn('KEY_SUCCESS_SEQ = "success_seq"', prefs)
        self.assertRegex(
            prefs, r"getBoolean\(KEY_SUCCESS_FEEDBACK_ENABLED, false\)")
        self.assertRegex(prefs, r"getLong\(KEY_SUCCESS_SEQ, 0L\)")


class EmissioneTest(unittest.TestCase):
    def test_emissione_solo_dopo_finish_attempt_con_guardie_fresche(self):
        servizio = sorgente("MusicWatchdogService.kt")
        inizio = servizio.index("private fun finishPlaying")
        fine = servizio.index("private fun finishAttempt")
        corpo = servizio[inizio:fine]
        # Solo musica partita con un comando, guardie rilette fresche.
        self.assertIn("val commanded = budget.steps.isNotEmpty()", corpo)
        self.assertIn(
            "FeedbackPolicy.shouldEmit(commanded, prefs.successFeedbackEnabled, "
            "music.isInCall(), isQuietNow())",
            corpo,
        )
        # La sequenza si incrementa dopo finishAttempt (che scrive lo stato),
        # così la presentazione trova già lo stato nuovo a video.
        self.assertLess(corpo.index("finishAttempt("),
                        corpo.index("prefs.incrementSuccessSeq()"))
        # Un solo punto di emissione in tutto il servizio.
        self.assertEqual(servizio.count("incrementSuccessSeq()"), 1)


class PresentazioneTest(unittest.TestCase):
    def test_baseline_prima_del_listener(self):
        main = sorgente("MainActivity.kt")
        on_resume = main[main.index("override fun onResume()"):]
        on_resume = on_resume[:on_resume.index("override fun onPause()")]
        # Baseline prima di registrare il listener: i successi in secondo
        # piano non si rigiocano alla riapertura.
        self.assertLess(
            on_resume.index("lastSeenSuccessSeq = prefs.successSeq"),
            on_resume.index("registerOnSharedPreferenceChangeListener"),
        )

    def test_ramo_sequenza_e_aptica_flags_zero(self):
        main = sorgente("MainActivity.kt")
        self.assertIn("Prefs.KEY_SUCCESS_SEQ ->", main)
        self.assertIn("statusText.performHapticFeedback(constant, 0)", main)
        self.assertIn("HapticFeedbackConstants.CONFIRM", main)
        self.assertIn("HapticFeedbackConstants.KEYBOARD_TAP", main)
        self.assertIn("Build.VERSION_CODES.R", main)

    def test_scale_di_sistema_rispettate(self):
        main = sorgente("MainActivity.kt")
        self.assertIn("Settings.Global.ANIMATOR_DURATION_SCALE", main)
        self.assertIn("Settings.System.HAPTIC_FEEDBACK_ENABLED", main)

    def test_nessun_annuncio_talkback_extra(self):
        # announceForAccessibility solo per stato (N° 62, due sullo statusText),
        # prima configurazione (N° 57, passo e chiusura) e toggle delle
        # sezioni collassabili (N° 59, stato al tocco): il feedback di
        # successo non ne aggiunge nessuno suo, e nemmeno le snackbar
        # con annullamento/riprova (N° 60, nessun annuncio aggiuntivo).
        main = sorgente("MainActivity.kt")
        self.assertEqual(main.count("statusText.announceForAccessibility"), 2)
        self.assertEqual(main.count("firstRunCard.announceForAccessibility"), 1)
        self.assertEqual(main.count("title.announceForAccessibility"), 1)
        self.assertEqual(main.count("toggle.announceForAccessibility"), 1)
        # Piano N° 33: quattro annunci propri della pagina scelta (errore,
        # già attiva, salvata, cancellata), nessuno del feedback.
        self.assertEqual(main.count("announceForAccessibility"), 9)

    def test_cooldown_20_secondi(self):
        policy = sorgente("FeedbackPolicy.kt")
        self.assertIn("HAPTIC_COOLDOWN_MS = 20_000L", policy)


class InterfacciaTest(unittest.TestCase):
    def test_checkbox_e_nota_in_servizio(self):
        layout = ET.parse(MAIN / "res" / "layout" / "activity_main.xml").getroot()
        ids = [el.get(f"{AND}id") or "" for el in layout.iter()]
        self.assertIn("@+id/successFeedback", ids)
        self.assertIn("@+id/successFeedbackNote", ids)
        # Nella sezione Servizio, dopo «Aspetta la connessione».
        self.assertLess(ids.index("@+id/networkAwareRetry"),
                        ids.index("@+id/successFeedback"))
        self.assertLess(ids.index("@+id/successFeedback"),
                        ids.index("@+id/quietHours"))

    def test_stringhe_italiane(self):
        strings = ET.parse(MAIN / "res" / "values" / "strings.xml").getroot()
        valori = {el.get("name"): el.text or "" for el in strings.iter("string")}
        self.assertEqual(valori["success_feedback"],
                         "Feedback quando la musica parte")
        self.assertIn("app aperta", valori["success_feedback_note"])


if __name__ == "__main__":
    unittest.main()
