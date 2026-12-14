"""Guardie sulla conferma di successo (Piano N° 67): python3 -m unittest discover -s scripts

Verifica senza telefono: spunta animata avd_check (trimPathEnd 0 → 1 in
400 ms, colore dal tema) nell'icona del riquadro di stato quando lo stato
passa a «in riproduzione», nessuna spunta con le animazioni di sistema
spente;
vibrazione di conferma al tocco di Avvia/Ferma (CONFIRM da API 30,
VIRTUAL_KEY prima) senza forzature; niente più opt-in «Feedback quando la
musica parte» (casella, nota, regola delle sezioni); nessun permesso di
vibrazione e nessuna API di vibrazione diretta. L'emissione nel servizio
(incrementSuccessSeq) la toglie il Coder B: qui non si guarda.
"""

import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
RES = MAIN / "res"
AND = "{http://schemas.android.com/apk/res/android}"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(source: str, firma: str) -> str:
    inizio = source.index(firma)
    apertura = source.index("{", inizio)
    profondita = 0
    for i in range(apertura, len(source)):
        if source[i] == "{":
            profondita += 1
        elif source[i] == "}":
            profondita -= 1
            if profondita == 0:
                return source[apertura + 1:i]
    raise AssertionError(f"corpo non chiuso per {firma!r}")


class NessunPermessoTest(unittest.TestCase):
    def test_nessun_permesso_vibrazione_nei_manifest(self):
        for path in (MAIN / "AndroidManifest.xml",
                     ROOT / "app" / "src" / "completa" / "AndroidManifest.xml"):
            with self.subTest(manifest=str(path)):
                permessi = [el.get(f"{AND}name") or ""
                            for el in ET.parse(path).getroot().iter("uses-permission")]
                self.assertFalse(any("VIBRATE" in p for p in permessi), permessi)

    def test_nessuna_api_vibrazione_diretta(self):
        # Solo performHapticFeedback sulla vista: niente servizio di vibrazione,
        # che vorrebbe il permesso e ignorerebbe le impostazioni aptiche.
        for path in sorted(KT.glob("*.kt")):
            with self.subTest(file=path.name):
                testo = path.read_text(encoding="utf-8")
                self.assertNotIn("Vibrator", testo)
                self.assertNotIn("VIBRATE", testo)

    def test_nessuna_forzatura_aptica(self):
        for path in sorted(KT.glob("*.kt")):
            with self.subTest(file=path.name):
                self.assertNotIn("FLAG_IGNORE", path.read_text(encoding="utf-8"))


class SpuntaTest(unittest.TestCase):
    def setUp(self):
        self.main = sorgente("MainActivity.kt")

    def test_avd_check_tratto_in_400_ms_col_colore_del_tema(self):
        testo = (RES / "drawable" / "avd_check.xml").read_text(encoding="utf-8")
        root = ET.fromstring(testo)
        self.assertEqual(root.tag, "animated-vector")
        path = next(el for el in root.iter("path"))
        self.assertEqual(path.get(f"{AND}strokeColor"), "?attr/colorPrimary")
        # Fermo il tratto è completo: con le animazioni spente si vede la spunta.
        self.assertEqual(path.get(f"{AND}trimPathEnd"), "1")
        anim = next(el for el in root.iter("objectAnimator"))
        self.assertEqual(anim.get(f"{AND}propertyName"), "trimPathEnd")
        self.assertEqual(anim.get(f"{AND}valueFrom"), "0")
        self.assertEqual(anim.get(f"{AND}valueTo"), "1")
        self.assertEqual(anim.get(f"{AND}duration"), "400")

    def test_spunta_quando_lo_stato_passa_a_in_riproduzione(self):
        # Excel: «Spunta animata nel riquadro di stato (punto 55) quando lo stato passa a
        # «in riproduzione» … Tutto spento se Android ha le animazioni disattivate».
        panel = sorgente("StatusPanel.kt")
        icona = corpo(panel, "fun refreshIcon()")
        self.assertIn("StatusIconPolicy.isPlayingStatus(StatusAnnounce.cleaned(prefs.lastStatus), playingFormats)", icona)
        self.assertIn("val animationsOn = animationsOn()", icona)
        self.assertIn("StatusIconPolicy.animateCheck(lastPlaying, playing, animationsOn)", icona)
        self.assertIn("StatusIconPolicy.icon(prefs.enabled, playing, animationsOn)", icona)
        self.assertIn("R.drawable.avd_check", icona)
        self.assertIn("if (animate) (check as? Animatable)?.start()", icona)
        self.assertNotIn("announceForAccessibility", icona)
        self.assertIn("fun animationsOn(): Boolean = StatusIconPolicy.animationsOn(animatorDurationScale())", panel)
        self.assertIn("Settings.Global.ANIMATOR_DURATION_SCALE", panel)
        for testo in ("status_playing", "status_playing_app", "status_started"):
            self.assertIn(f"R.string.{testo}", panel)
        # Non più legata al solo successo di un tentativo.
        for vecchio in ("successSeq", "onAttemptSuccess", "SUCCESS_CHECK_VISIBLE_MS"):
            self.assertNotIn(vecchio, panel)
            self.assertNotIn(vecchio.replace("successSeq", "statusPanel.onAttemptSuccess"), self.main)
        policy = sorgente("StatusIconPolicy.kt")
        # Animazioni spente: nessuna spunta, nemmeno ferma.
        self.assertIn("playing && animationsOn -> StatusIcon.PLAYING", policy)
        pausa = corpo(panel, "fun onPause()")
        self.assertIn("lastPlaying = null", pausa)
        # Icona sempre presente (Piano N° 55): mai GONE né INVISIBLE, lo stato non si sposta.
        self.assertNotIn("statusIcon.visibility", panel)
        layout = ET.parse(RES / "layout" / "activity_main.xml").getroot()
        icona_xml = next(el for el in layout.iter() if el.get(f"{AND}id") == "@+id/statusIcon")
        self.assertIsNone(icona_xml.get(f"{AND}visibility"))
        self.assertEqual(icona_xml.get(f"{AND}contentDescription"), "@string/status_icon_stopped_cd")

    def test_vibrazione_al_tocco_di_avvia_ferma(self):
        toggle = self.main[self.main.index("toggleButton.setOnClickListener {"):]
        toggle = toggle[:toggle.index("if (prefs.enabled)")]
        # Nessuna vibrazione con le animazioni spente (Piano N° 67): decide ConfirmHapticPolicy.
        self.assertIn("ConfirmHapticPolicy.decide(Build.VERSION.SDK_INT, statusPanel.animationsOn())", toggle)
        self.assertIn("toggleButton.performHapticFeedback(", toggle)
        self.assertIn("HapticFeedbackConstants.CONFIRM", toggle)
        self.assertIn("HapticFeedbackConstants.VIRTUAL_KEY", toggle)


class OptInToltoTest(unittest.TestCase):
    def test_niente_casella_nota_ne_regola(self):
        layout = (RES / "layout" / "activity_main.xml").read_text(encoding="utf-8")
        self.assertNotIn("successFeedback", layout)
        main = sorgente("MainActivity.kt")
        self.assertNotIn("successFeedbackEnabled", main)
        self.assertNotIn("KEY_SUCCESS_SEQ", main)
        self.assertNotIn("FeedbackPolicy", main)
        # «Avanzate» non si apre più da sola (Piano N° 59): niente configurazione attiva.
        self.assertNotIn("hasActiveSectionConfig", main)

    def test_chiave_resta_in_prefs(self):
        # Compatibilità: la chiave resta, solo non si legge più dall'interfaccia.
        self.assertIn('KEY_SUCCESS_FEEDBACK_ENABLED = "success_feedback_enabled"', sorgente("Prefs.kt"))




class EmissioneServizioTest(unittest.TestCase):
    def test_emissione_solo_da_attempt_notice_dopo_finish_attempt(self):
        # Piano N° 67, ondata 2: il successo lo segnala AttemptNotice.onSuccess, solo dopo
        # un comando e dopo finishAttempt (che scrive lo stato); il servizio non incrementa
        # più la vecchia sequenza nelle preferenze.
        servizio = sorgente("MusicWatchdogService.kt")
        inizio = servizio.index("private fun finishPlaying")
        fine = servizio.index("private fun finishAttempt")
        tratto = servizio[inizio:fine]
        self.assertIn("val commanded = budget.steps.isNotEmpty()", tratto)
        self.assertIn(
            "if (AttemptNotice.reports(AttemptResult.PLAYING, commanded)) AttemptNotice.onSuccess()",
            tratto,
        )
        self.assertLess(tratto.index("finishAttempt("), tratto.index("AttemptNotice.onSuccess()"))
        self.assertEqual(servizio.count("incrementSuccessSeq()"), 0)


if __name__ == "__main__":
    unittest.main()
