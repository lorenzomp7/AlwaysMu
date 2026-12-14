"""Guardie sulla scoperta delle app comandabili (Piano N° 42):
python3 -m unittest discover -s scripts

Verifica senza telefono: policy pura (evidenze da candidati con i criteri
di BrowserPicker/ReceiverPicker/PlayFromSearchPolicy, capacità ordinate,
punteggio, dedupe, esclusione di AlwaysMu, suggerimento solo con
esattamente una nota comandabile installata), query PackageManager in
MusicController sulle sole azioni già nelle <queries> del manifest
(nessuna query o permesso nuovo, nessuna cache), sottotitolo condizionale
nel dialogo di scelta app con le comandabili prima e ricerca invariata,
suggerimento nella prima configurazione senza mai cambiare l'app scelta
e senza default inventato. La logica (evidenze, capacità, punteggio,
ordinamento, suggerimento) è nei test JVM CommandableAppsPolicyTest;
<queries>, permessi e testi in test_manifest.py. Qui resta il cablaggio in
MusicController, nel pannello di scelta app e in MainActivity/DevicesActivity
(senza policy pura).
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
RES = MAIN / "res"
ANDROID = "{http://schemas.android.com/apk/res/android}"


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


def stringhe() -> dict:
    root = ET.parse(RES / "values" / "strings.xml").getroot()
    return {el.get("name"): (el.text or "") for el in root.iter("string")}


class QueryTest(unittest.TestCase):
    def setUp(self):
        self.controller = sorgente("MusicController.kt")
        self.evidenze = corpo(self.controller, "fun commandableEvidence(): CommandableEvidence")
        self.voci = self.controller

    def test_query_sulle_azioni_gia_dichiarate(self):
        for pezzo in (
            "BrowserPicker.ACTIONS.flatMap",
            "pm.queryIntentServices(Intent(action), 0)",
            "pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)",
            "pm.queryIntentActivities(Intent(PlayFromSearchPolicy.ACTION), 0)",
            "Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)",
            "CommandableAppsPolicy.evidenceFromCandidates(",
            "ownPackage = context.packageName",
        ):
            self.assertIn(pezzo, self.evidenze)
        # Candidati con esportazione e permesso, come per i comandi veri.
        self.assertIn("BrowserCandidate(it.packageName, it.name, it.exported, it.permission, action)", self.evidenze)
        self.assertEqual(2, self.evidenze.count(
            "ReceiverCandidate(it.packageName, it.name, it.exported, it.permission)"
        ))

    def test_nessuna_cache_e_query_fallita_senza_evidenza(self):
        self.assertNotIn("Prefs", self.evidenze)
        self.assertNotIn("SharedPreferences", self.evidenze)
        self.assertGreaterEqual(self.evidenze.count("catch (e: Exception)"), 4)
        self.assertIn("CommandableAppsPolicy.annotate(entries, commandableEvidence(), context.packageName)", self.voci)

class UiTest(unittest.TestCase):
    def test_sottotitolo_condizionale_nel_dialogo(self):
        dialogo = sorgente("AppPickerDialog.kt")
        testo = corpo(dialogo, "fun commandCapabilityText(")
        self.assertIn("if (capabilities.isEmpty()) return null", testo)
        for stringa in (
            "R.string.app_capability_resume",
            "R.string.app_capability_direct_button",
            "R.string.app_capability_empty_search",
            "R.string.app_capability_empty_search_off",
        ):
            self.assertIn(stringa, testo)
        self.assertIn("commandCapabilityText(context, entry.capabilities, entry.emptySearchOptIn)", dialogo)
        self.assertIn("R.string.app_picker_commandable", dialogo)
        self.assertIn("RelativeSizeSpan(0.85f)", dialogo)
        # Ricerca invariata: filtro sull'etichetta dentro le sezioni (Piano
        # N° 63, AppSearchPolicyTest), sottotitolo non cercabile.
        self.assertIn("AppSearchPolicy.sections(entries,", dialogo)

    def test_punti_duso_annotano_all_apertura(self):
        # Il corpo che era in MainActivity.pickOtherApp sta in showMainAppPicker (voci 57 e 63).
        dialogo = sorgente("AppPickerDialog.kt")
        pick = dialogo[dialogo.index("fun showMainAppPicker("):]
        self.assertIn("music.commandableEntries(", pick)
        self.assertIn(
            "AppSearchPolicy.mergeKnownAndInstalled(known, installed, context.packageName)",
            pick,
        )
        devices = sorgente("DevicesActivity.kt")
        edit = corpo(devices, "private fun editProfile(row: DeviceRow)")
        self.assertIn("music.commandableEntries(", edit)
        self.assertIn("isChecked = { it.key == checkedKey }", edit)

    def test_first_run_suggerimento_senza_cambiare_scelta(self):
        first_run = sorgente("FirstRunActivity.kt")
        render = corpo(first_run, "private fun renderApp()")
        self.assertIn("CommandableAppsPolicy.singleKnownCommandable(", render)
        self.assertIn("music.commandableEvidence()", render)
        self.assertIn("known.installedPackage(packageManager)", render)
        self.assertIn("R.string.first_run_commandable_suggestion", render)
        self.assertIn("R.string.first_run_commandable_selected", render)
        self.assertIn("if (suggestionText == null) View.GONE else View.VISIBLE", render)
        # Il suggerimento non scrive mai l'app scelta.
        self.assertNotIn("prefs.selectedApp =", render)


if __name__ == "__main__":
    unittest.main()
