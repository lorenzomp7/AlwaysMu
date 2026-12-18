"""Guardie sulla sorveglianza del volume (Piano N° 11): python3 -m unittest discover -s scripts

Verifica senza telefono: policy pura senza Android (attesa 1,5 s, finestra
4 s, tolleranza ±1, distinzione passi/salto, salvataggio opzionale, blocco
imposizioni), prima applicazione rimandata a uscita stabilizzata, observer
ContentObserver su Settings.System registrato solo nella finestra e tolto a
fine finestra/destroy/stop, guardie chiamata/silenzio/pausa/domanda/tetto/
rampa/override, codec AMDEV5 solo se l'opzione è usata, scelta «solo
all'avvio / sempre» con chiave preferenze invariata, volume fisso nello
stato e nel dialogo dispositivi, UI italiana. La logica è nei test JVM
VolumeGuardPolicyTest, DeviceProfileCodecTest e DeviceRowsTest.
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


class PolicyTest(unittest.TestCase):
    def test_policy_pura_senza_android(self):
        policy = sorgente("VolumeGuardPolicy.kt")
        self.assertNotIn("import android", policy)
        self.assertIn("SETTLE_MS = 1_500L", policy)
        self.assertIn("WINDOW_MS = 4_000L", policy)
        self.assertIn("TOLERANCE = 1", policy)
        self.assertIn("fun settleDelayMs(", policy)
        self.assertIn("fun onObserved(", policy)
        self.assertIn("fun shouldSave(", policy)
        self.assertIn("fun blocksApply(", policy)
        # Salto del sistema (REAPPLY): azzera il passo visto,
        # così tasto poi salti del sistema non salva il volume del sistema.
        self.assertGreaterEqual(policy.count("stepChangeSeen = false"), 2)
        # Blocco imposizioni anche per dispositivo rinominato (matchesKey).
        self.assertIn("sameKey(stoppedKey, outputKey)", policy)


class CodecTest(unittest.TestCase):
    def test_amdev5_solo_se_save_usato(self):
        profili = sorgente("DeviceProfiles.kt")
        self.assertIn('HEADER_V5 = "AMDEV5"', profili)
        # Scritto solo se un profilo non altoparlante ha l'opzione accesa.
        self.assertIn(
            "val v5 = !v7 && !v6 && written.any { it.saveManualVolume && "
            "it.key.kind != DeviceKind.SPEAKER }",
            profili,
        )
        self.assertIn("saveManualVolume = p?.saveManualVolume == true && !speaker", profili)


class ServizioTest(unittest.TestCase):
    def setUp(self):
        self.servizio = sorgente("MusicWatchdogService.kt")
        self.runner = sorgente("VolumeGuardRunner.kt")

    def test_attesa_stabilizzazione_solo_prima_applicazione(self):
        # Piano N° 69, passo 5: applyVolumeWithOverride sta in VolumeDirector.
        self.director = sorgente("VolumeDirector.kt")
        corpo_apply = corpo(self.director, "fun applyVolumeWithOverride(")
        self.assertIn("isFirstVolumeGuard(activeKey)", corpo_apply)
        self.assertIn("VolumeGuardPolicy.settleDelayMs(", corpo_apply)
        self.assertIn("schedulePendingVolumeApply(delayMs)", corpo_apply)
        # L'applicazione rimandata ricontrolla guardie e impostazioni fresche.
        pending = corpo(self.runner, "private fun onPendingVolumeApply(")
        self.assertIn("volumeGuardGuardsPass(pending.key, pending.connectionId)", pending)
        self.assertIn("bypassSettle = true", pending)

    def test_observer_solo_nella_finestra(self):
        # Observer e broadcast in un solo punto: VolumeGuardWatcher, acceso nella finestra.
        watcher = sorgente("VolumeGuardWatcher.kt")
        self.assertEqual(watcher.count("contentResolver.registerContentObserver("), 1)
        self.assertIn("Settings.System.CONTENT_URI, true", watcher)
        self.assertIn("unregisterContentObserver(it)", corpo(watcher, "fun stop()"))
        self.assertEqual(self.servizio.count("contentResolver.registerContentObserver("), 0)
        start = corpo(self.runner, "fun startVolumeGuard(")
        self.assertIn("volumeGuardWatcher.start(", start)
        # Rimozione a chiusura, chiamata da destroy, stop e nuova connessione.
        finish = corpo(self.runner, "fun finishVolumeGuard(")
        self.assertIn("volumeGuardWatcher.stop()", finish)
        self.assertIn("volumeGuardRunner.finishVolumeGuard()", corpo(self.servizio, "override fun onDestroy()"))
        self.assertGreaterEqual(self.servizio.count("volumeGuardRunner.finishVolumeGuard()"), 4)

    def test_guardie_complete(self):
        guardie = corpo(self.runner, "fun volumeGuardGuardsPass(")
        for atteso in (
            "music.isInCall()",
            "music.isVolumeFixed()",
            "isQuietNow()",
            "askEpisode.phase != AskPhase.NONE",
            "OutputDecision.ALLOW",
            # Instradamento riletto ora, non la chiave in cache.
            "music.currentOutputKind()",
            "music.activeOutputKey(kind, lastConnectedKey)",
            "matchesKey(key, freshKey)",
            "startDecision(now, kind, freshKey)",
        ):
            self.assertIn(atteso, guardie)
        # Tetto N° 29 fermo nella finestra; rampa N° 28 apre la finestra a fine corsa.
        director = sorgente("VolumeDirector.kt")
        cap = corpo(director, "fun applyVolumeCap(")
        self.assertIn("guardActive = volumeGuardRunner.volumeGuard != null", cap)
        self.assertIn("armGuardOnComplete = firstGuard", director)
        # Override esistente: blocco dopo cambio a mano anche con «sempre».
        self.assertIn("VolumeGuardPolicy.blocksApply(", director)

    def test_salvataggio_solo_se_opzione_profilo(self):
        save = corpo(self.runner, "private fun maybeSaveManualVolume(")
        self.assertIn("VolumeGuardPolicy.shouldSave(state, profile.saveManualVolume)", save)
        self.assertIn("profile.copy(volumePercent = percent)", save)
        # Mai nome del dispositivo in stato, registro o log da qui.
        self.assertNotIn("LogType", save)
        self.assertNotIn("setStatus", save)

    def test_volume_fisso_nello_stato(self):
        # Dal passo 6.5 (Piano N° 69) la nota sta in ServiceNotifier.setStatus e le letture
        # (volume fisso, testo) nell'host del servizio.
        status = corpo(sorgente("ServiceNotifier.kt"), "fun setStatus(status: StatusText)")
        self.assertIn("host.isVolumeFixed()", status)
        self.assertIn("host.volumeFixedText()", status)
        host = corpo(self.servizio, "private val serviceNotifierHost = object")
        self.assertIn("music.isVolumeFixed()", host)
        self.assertIn("R.string.status_volume_fixed", host)
        controller = sorgente("MusicController.kt")
        self.assertIn("fun isVolumeFixed(): Boolean = audio.isVolumeFixed", controller)


class UiTest(unittest.TestCase):
    def test_dialogo_dispositivi_italiano(self):
        layout = (MAIN / "res" / "layout" / "dialog_device_profile.xml").read_text(
            encoding="utf-8"
        )
        for view_id in ("profSaveManual", "profSaveManualNote",
                        "profVolumeGuardNote", "profVolumeFixed"):
            self.assertIn(f"@+id/{view_id}", layout)
        strings = (MAIN / "res" / "values" / "strings.xml").read_text(encoding="utf-8")
        for name in ("device_save_manual", "device_volume_guard_note",
                     "device_volume_fixed", "status_volume_fixed",
                     "device_summary_save_manual"):
            self.assertIn(f'name="{name}"', strings)
        # «Solo all'avvio / sempre» in entrambe le schermate, chiave invariata.
        self.assertIn("Volume sempre", strings)
        self.assertIn("solo all", strings)
        prefs = sorgente("Prefs.kt")
        self.assertIn('KEY_ENFORCE_VOLUME = "enforce_volume"', prefs)
        activity = sorgente("DevicesActivity.kt")
        self.assertIn("saveManualVolume = saveManual.isChecked", activity)
        self.assertIn("music.isVolumeFixed()", activity)


if __name__ == "__main__":
    unittest.main()
