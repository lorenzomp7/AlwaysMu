"""Guardie sulle scorciatoie del launcher (Piano N° 64): python3 -m unittest discover -s scripts

Verifica senza telefono di manifest e risorse: solo scorciatoie dinamiche
(niente statiche né meta-data nel manifest), trampolino non esportato,
traslucido e fuori dai recenti, testi «Controlla ora · Pausa 1 ora ·
Ferma», niente più token, trampolino che si chiude sempre. La logica
(azioni, ritirate, decide, troncamento) è nei test JVM ShortcutPolicyTest.
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
AND = "{http://schemas.android.com/apk/res/android}"


def manifest() -> ET.Element:
    return ET.parse(MAIN / "AndroidManifest.xml").getroot()


def activity(name: str) -> ET.Element:
    for el in manifest().iter("activity"):
        if el.get(f"{AND}name") == name:
            return el
    raise AssertionError(f"activity {name} non trovata nel manifest")


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


class ManifestTest(unittest.TestCase):
    def test_trampolino_non_esportato_traslucido_senza_storia(self):
        el = activity(".ShortcutActivity")
        self.assertEqual(el.get(f"{AND}exported"), "false")
        self.assertEqual(el.get(f"{AND}excludeFromRecents"), "true")
        self.assertEqual(el.get(f"{AND}noHistory"), "true")
        self.assertNotEqual(el.get(f"{AND}directBootAware"), "true")
        tema = el.get(f"{AND}theme") or ""
        self.assertTrue("Translucent" in tema or "NoDisplay" in tema, tema)

    def test_nessuna_scorciatoia_statica(self):
        # Niente meta-data android.app.shortcuts e niente res/xml/shortcuts.xml:
        # solo dinamiche, così i token segreti restano nascosti.
        for el in manifest().iter("meta-data"):
            self.assertNotEqual(el.get(f"{AND}name"), "android.app.shortcuts")
        self.assertFalse((MAIN / "res" / "xml" / "shortcuts.xml").exists())
        self.assertEqual(list(activity(".MainActivity").iter("meta-data")), [])


def stringhe() -> dict:
    root = ET.parse(MAIN / "res" / "values" / "strings.xml").getroot()
    return {el.get("name"): (el.text or "") for el in root.iter("string")}


class TestiTest(unittest.TestCase):
    def test_controlla_ora_pausa_1_ora_ferma(self):
        testi = stringhe()
        self.assertEqual("Controlla ora", testi["shortcut_controlla_ora"])
        self.assertEqual("Pausa 1 ora", testi["shortcut_pausa_1h"])
        self.assertEqual("Pausa di 1 ora", testi["shortcut_pausa_1h_long"])
        self.assertEqual("Ferma", testi["shortcut_ferma"])
        self.assertEqual("Scorciatoia non più disponibile", testi["shortcut_disabled"])
        self.assertEqual("AlwaysMu è fermo", testi["shortcut_stopped"])
        nota = testi["shortcut_note"]
        self.assertIn("Controlla ora, Pausa 1 ora e Ferma", nota)
        self.assertNotIn("codice", nota)


class SenzaTokenTest(unittest.TestCase):
    def test_nessun_token_e_nessun_registro(self):
        for name in ("ShortcutPolicy.kt", "ShortcutActivity.kt", "ShortcutPublisher.kt"):
            with self.subTest(file=name):
                testo = sorgente(name)
                self.assertNotIn("Log.", testo)
                self.assertNotIn("println", testo)
                self.assertNotIn("SecureRandom", testo)
                self.assertNotIn("shortcutTokens", testo)
                self.assertNotIn("storeShortcutTokens", testo)
        publisher = sorgente("ShortcutPublisher.kt")
        self.assertIn("fun publish(context: Context, regenerate: Boolean = false): Boolean", publisher)
        self.assertIn('deleteSharedPreferences(LEGACY_TOKENS_FILE)', publisher)
        self.assertIn('LEGACY_TOKENS_FILE = "alwaysmu_shortcuts"', publisher)
        # Le ritirate si tolgono e, se salvate sulla Home, si disattivano.
        self.assertIn("removeDynamicShortcuts(ShortcutPolicy.RETIRED_IDS)", publisher)
        self.assertIn("disableShortcuts(", publisher)
        self.assertIn("R.string.shortcut_disabled", publisher)
        self.assertIn("ACTION_SNOOZE_60", sorgente("ShortcutActivity.kt"))

    def test_trampolino_silenzioso_e_chiuso_sempre(self):
        # handle() è avvolta in try/catch (silenzio) a copertura di lettura
        # extra, Prefs, decide e dispatch; finish() sta nel finally sia in
        # onCreate sia in onNewIntent, così il trampolino si chiude sempre.
        activity_kt = sorgente("ShortcutActivity.kt")
        handle = activity_kt.split("private fun handle", 1)[1].split(
            "private fun dispatch", 1
        )[0]
        self.assertLess(handle.index("try {"), handle.index("getStringExtra"))
        self.assertIn("catch (_: Exception)", handle)
        self.assertGreater(
            handle.index("catch (_: Exception)"), handle.index("dispatch(decision.effect)")
        )
        self.assertIn("savedInstanceState == null", activity_kt)
        self.assertEqual(activity_kt.count("} finally {\n            finish()"), 2)

    def test_pubblicazione_dinamica_con_guardie(self):
        publisher = sorgente("ShortcutPublisher.kt")
        for atteso in (
            "isRateLimitingActive",
            "maxShortcutCountPerActivity",
            "updateShortcuts",
            "setDynamicShortcuts",
            "reportShortcutUsed",
            "MainActivity::class.java",
            "ShortcutActivity::class.java",
            "R.mipmap.ic_launcher",
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, publisher)


if __name__ == "__main__":
    unittest.main()
