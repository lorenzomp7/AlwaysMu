"""Guardie sulla salita graduale del volume (Piano N° 28): python3 -m unittest discover -s scripts

Verifica senza telefono: opt-in spento di default (valore corrotto = spento),
per dispositivo con «come le generali» (AMDEV8, scelta a 3 stati in «Dispositivi»),
policy pura senza Android, rampa avviata solo da applyVolumeWithOverride
(unico punto che imposta il volume scelto; il tetto N° 29 resta immediato),
passi con token dedicato cancellati a nuovo controllo/tentativo e ad
annullamento del tentativo, guardie fresche a ogni passo (opt-in ancora
acceso, chiamata, silenzio, domanda, stessa uscita/connessione, indice target
invariato: un cambio di percentuale sullo stesso indice non ferma la rampa;
la pausa temporanea non è una guardia e, se una guardia cade, la salita si
sospende senza cambio a mano), indice atteso sincronizzato a ogni passo
riuscito, passo fallito e opt-in spento a rampa in corso fermati senza
cambio a mano permanente (atteso azzerato, riprova al prossimo controllo),
casella nelle opzioni avanzate del servizio. La logica (plan, shouldAbort,
stop riprovabile) è nei test JVM VolumeRampPolicyTest.
"""

import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
AND = "{http://schemas.android.com/apk/res/android}"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(source: str, firma: str) -> str:
    """Corpo della funzione con quella firma, con conteggio delle graffe."""
    inizio = source.index(firma)
    apertura = source.index("{", inizio)
    profondita = 0
    for i in range(apertura, len(source)):
        if source[i] == "{":
            profondita += 1
        elif source[i] == "}":
            profondita -= 1
            if profondita == 0:
                return source[apertura + 1 : i]
    raise AssertionError(f"corpo non chiuso per {firma!r}")


class PrefsTest(unittest.TestCase):
    def test_opt_in_spento_di_default_e_corrotto_spento(self):
        prefs = sorgente("Prefs.kt")
        self.assertIn(
            'KEY_GRADUAL_VOLUME_ENABLED = "gradual_volume_enabled"', prefs)
        self.assertRegex(
            prefs, r"getBoolean\(KEY_GRADUAL_VOLUME_ENABLED, false\)")
        # Lettura protetta: tipo corrotto vale spento, come il feedback N° 67.
        blocco = prefs[prefs.index("var gradualVolumeEnabled"):]
        blocco = blocco[:blocco.index("set(v)")]
        self.assertIn("try {", blocco)
        self.assertIn("catch (_: ClassCastException)", blocco)


class PolicyTest(unittest.TestCase):
    def test_policy_pura_senza_android(self):
        policy = sorgente("VolumeRampPolicy.kt")
        self.assertNotIn("import android", policy)
        self.assertIn("fun plan(fromIndex: Int, toIndex: Int, maxIndex: Int)",
                      policy)
        self.assertIn("fun shouldAbort(expectedIndex: Int, currentIndex: Int)",
                      policy)
        self.assertIn("STEP_DELAY_MS = 500L", policy)
        self.assertIn("START_BELOW_STEPS = 2", policy)
        self.assertIn("TOLERANCE = 1", policy)


class ServizioTest(unittest.TestCase):
    def setUp(self):
        self.servizio = sorgente("MusicWatchdogService.kt")
        # La salita vive in VolumeRampRunner (Piano N° 69, passo 3).
        self.runner = sorgente("VolumeRampRunner.kt")

    def test_rampa_solo_da_apply_volume_with_override(self):
        # Un solo punto di avvio rampa, dentro applyVolumeWithOverride, e
        # solo con opt-in acceso (per dispositivo, altrimenti generale),
        # salita graduale e guardie già valide.
        # Piano N° 69, passo 5: la chiamata è in VolumeDirector, il servizio non ne ha più.
        self.director = sorgente("VolumeDirector.kt")
        self.assertEqual(self.servizio.count("startVolumeRamp("), 0)
        self.assertEqual(self.director.count("startVolumeRamp("), 1)  # solo la chiamata
        self.assertEqual(self.runner.count("startVolumeRamp("), 1)  # la definizione
        applica = corpo(self.director, "fun applyVolumeWithOverride")
        self.assertIn("VolumeRampPolicy.rampStart(", applica)
        self.assertIn("VolumeRampPolicy.isGradual(", applica)
        self.assertIn("volumeRampRunner.volumeRampGuardsPass(", applica)
        self.assertIn("volumeRampRunner.startVolumeRamp(", applica)
        # Altrimenti applicazione immediata come prima.
        self.assertIn("music.applyVolume(percent)", applica)
        # Il tetto (N° 29) non passa dalla rampa: abbassa subito.
        tetto = corpo(self.director, "fun applyVolumeCap")
        self.assertNotIn("startVolumeRamp", tetto)
        self.assertIn("music.applyVolume(cap)", tetto)

    def test_token_dedicato_e_cancellazione(self):
        self.assertIn("val VOLUME_RAMP_TOKEN = Any()", self.runner)
        self.assertNotIn("VOLUME_RAMP_TOKEN", self.servizio)
        passo = corpo(self.runner, "private fun applyVolumeRampStep")
        self.assertIn("scheduler.postDelayed(", passo)
        self.assertIn("VOLUME_RAMP_TOKEN", passo)
        self.assertIn("VolumeRampPolicy.STEP_DELAY_MS", passo)
        cancella = corpo(self.runner, "fun cancelVolumeRamp")
        self.assertIn("scheduler.cancel(VOLUME_RAMP_TOKEN)", cancella)
        # Niente Android nel runner: il Handler del servizio sta dietro lo Scheduler.
        self.assertNotIn("import android", self.runner)
        # Nuovo controllo/tentativo che riapplica il volume: passi vecchi via.
        applica = corpo(sorgente("VolumeDirector.kt"), "fun applyVolumeWithOverride")
        self.assertIn("volumeRampRunner.cancelVolumeRamp()", applica)
        self.assertLess(applica.index("volumeRampRunner.cancelVolumeRamp()"),
                        applica.index("volumeRampRunner.startVolumeRamp("))
        # Annullamento del tentativo (chiamata, scollegamento, pausa, Ferma):
        # rampa sospesa, volume lasciato dov'è, riprende quando suona.
        annulla = corpo(self.servizio, "private fun cancelAttempt")
        self.assertIn("volumeRampRunner.suspendVolumeRamp", annulla)
        # I passi programmati tengono sveglio il telefono.
        wake = corpo(self.servizio, "private fun updateWakeLock")
        self.assertIn("volumeRampRunner.volumeRamp != null", wake)

    def test_guardie_fresche_a_ogni_passo(self):
        passo = corpo(self.runner, "private fun applyVolumeRampStep")
        self.assertIn("volumeRampGuardsPass(", passo)
        # Piano N° 28: ogni scarto dall'atteso (tocco), anche di un indice, ferma la salita.
        self.assertIn("VolumeRampPolicy.shouldAbortStep(ramp.expectedIndex, currentIndex, echo, ramp.systemIndex)", passo)
        self.assertIn("ramp.echoIndex = VolumeRampPolicy.echoAfterStep(ramp.expectedIndex, step)", passo)
        self.assertNotIn("shouldAbortAfterJump", self.servizio)
        self.assertNotIn("shouldAbortAfterJump", self.runner)
        guardie = corpo(self.runner, "fun volumeRampGuardsPass")
        for attesa in (
            # Opt-in riletto fresco (per dispositivo, altrimenti generale):
            # spegnerlo ferma la rampa al passo dopo.
            "if (!effectiveFor(outputKey).gradualVolume) return false",
            "destroyed || !host.serviceEnabled",
            "music.isInCall()",
            "isQuietNow()",
            "askEpisode.phase != AskPhase.NONE",
            "connectionId != volumeConnectionId",
            "music.currentOutputKind()",
            # Target per indice effettivo, non per percentuale: un cambio
            # di percentuale sullo stesso indice non abortisce né blocca.
            "val effectivePercent = effectiveFor(freshKey).volumePercent",
            "music.volumeIndexFor(effectivePercent) == targetIndex",
        ):
            with self.subTest(guardia=attesa):
                self.assertIn(attesa, guardie)
        # La pausa a tempo non è una guardia: impostare il volume non avvia musica.
        self.assertNotIn("SnoozePolicy.isActive(", guardie)
        self.assertNotIn("targetPercent", guardie)
        self.assertNotIn("volumePercent !=", guardie)
        self.assertNotIn("targetPercent", self.servizio)
        self.assertNotIn("targetPercent", self.runner)

    def test_indice_atteso_sincronizzato_e_abort_cambio_manuale(self):
        passo = corpo(self.runner, "private fun applyVolumeRampStep")
        self.assertIn("music.applyVolumeIndex(step)", passo)
        self.assertIn("VolumeOverridePolicy.onRampStep(volumeOverride, step)",
                      passo)
        abort = corpo(self.runner, "private fun abortVolumeRamp")
        self.assertIn("userOverride = true", abort)
        # L'abort non tocca il volume: nessuna applicazione lì dentro.
        self.assertNotIn("applyVolume", abort)

    def test_passo_fallito_e_opt_in_spento_senza_cambio_manuale(self):
        passo = corpo(self.runner, "private fun applyVolumeRampStep")
        # Passo rifiutato da Android: stop riprovabile, non abort permanente.
        fallito = passo[passo.index("if (!music.applyVolumeIndex(step))"):]
        self.assertIn("stopVolumeRampForRetry(ramp)", fallito)
        self.assertNotIn("abortVolumeRamp(ramp)", fallito)
        # Opt-in spento a rampa in corso: si ferma al passo, stesso stop
        # riprovabile (prossimo controllo immediato), mai abort.
        spento = passo[:passo.index("volumeRampGuardsPass(")]
        self.assertIn("if (!effectiveFor(ramp.outputKey).gradualVolume)", spento)
        self.assertIn("stopVolumeRampForRetry(ramp)", spento)
        self.assertNotIn("abortVolumeRamp(ramp)", spento)
        # Lo stop riprovabile azzera l'atteso senza userOverride.
        stop = corpo(self.runner, "private fun stopVolumeRampForRetry")
        self.assertIn(
            "VolumeOverridePolicy.onRampRetryableStop(volumeOverride)", stop)
        self.assertNotIn("userOverride", stop)
        policy = sorgente("VolumeOverridePolicy.kt")
        blocco = policy[policy.index("fun onRampRetryableStop"):]
        self.assertIn("state.copy(expectedIndex = null, rampPending = false, rampSuspended = false)", blocco)
        self.assertNotIn("userOverride = true", blocco)

    def test_controller_indice_e_massimo(self):
        controller = sorgente("MusicController.kt")
        self.assertIn("fun applyVolumeIndex(index: Int): Boolean", controller)
        self.assertIn("fun maxVolumeIndex(): Int", controller)
        self.assertIn("index.coerceIn(0, maxVolumeIndex())", controller)


class RipresaDopoIlTentativoTest(unittest.TestCase):
    """Piano N° 28: salita in attesa ripresa se la musica parte dopo la fine del tentativo."""

    def setUp(self):
        self.servizio = sorgente("MusicWatchdogService.kt")

    def test_ramo_playing_chiama_resumes_pending_ramp(self):
        ramo = corpo(self.servizio, "private fun maybeResumeVolumeRamp(")
        self.assertIn("VolumeRampPolicy.resumesPendingRamp(", ramo)
        self.assertIn("VolumeRampPolicy.otherAppPlaying(music.playingPackage(), selectedPackage)", ramo)
        self.assertIn("VolumeRampPolicy.samePendingScope(", ramo)
        self.assertIn(
            "applyVolumeWithOverride(eff.volumePercent, enforce = false, tolerantPending = false)", ramo)

    def test_finestra_aperta_solo_da_finish_attempt(self):
        fine = corpo(self.servizio, "private fun finishAttempt(")
        self.assertIn("attemptEndedAtMs = SystemClock.elapsedRealtime()", fine)
        # Azzerata a inizio tentativo; cancelAttempt non la apre.
        self.assertIn("attemptPlayingSeen = false\n        // La finestra", self.servizio)
        self.assertIn("attemptEndedAtMs = 0L", self.servizio)
        annulla = corpo(self.servizio, "private fun cancelAttempt")
        self.assertNotIn("attemptEndedAtMs", annulla)


class InterfacciaTest(unittest.TestCase):
    def test_checkbox_nelle_opzioni_avanzate_del_servizio(self):
        layout = ET.parse(MAIN / "res" / "layout" / "activity_main.xml").getroot()
        ids = [el.get(f"{AND}id") or "" for el in layout.iter()]
        self.assertIn("@+id/gradualVolume", ids)
        self.assertIn("@+id/gradualVolumeNote", ids)
        # Dentro le opzioni avanzate del servizio, prima delle ore di silenzio
        # (contenuto collassabile N° 59; la casella del feedback N° 67 non c'è più).
        self.assertLess(ids.index("@+id/serviceAdvancedContent"),
                        ids.index("@+id/gradualVolume"))
        self.assertLess(ids.index("@+id/gradualVolumeNote"),
                        ids.index("@+id/quietHours"))

    def test_stringhe_italiane_e_wiring(self):
        strings = ET.parse(MAIN / "res" / "values" / "strings.xml").getroot()
        valori = {el.get("name"): el.text or "" for el in strings.iter("string")}
        self.assertEqual(valori["gradual_volume"],
                         "Alza il volume gradualmente")
        self.assertIn("2 passi sotto il volume scelto", valori["gradual_volume_note"])
        self.assertIn("ogni mezzo secondo", valori["gradual_volume_note"])
        self.assertIn("Si ferma se tocchi il volume", valori["gradual_volume_note"])
        # Scelta a 3 stati per dispositivo (Piano N° 28).
        self.assertEqual(valori["device_gradual"], "Alza il volume gradualmente: %1$s")
        devices = sorgente("DevicesActivity.kt")
        self.assertIn("R.id.profGradual", devices)
        self.assertIn("gradualVolume = DeviceRows.keptChoice(start.gradualVolume, chosenGradual, base.gradualVolume)", devices)
        main = sorgente("MainActivity.kt")
        self.assertIn("R.id.gradualVolume", main)
        self.assertIn("prefs.gradualVolumeEnabled", main)
        self.assertIsNotNone(re.search(
            r"isChecked = prefs\.gradualVolumeEnabled", main))


if __name__ == "__main__":
    unittest.main()
