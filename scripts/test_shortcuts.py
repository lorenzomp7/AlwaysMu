"""Guardie sulle scorciatoie del launcher (Piano N° 64): python3 -m unittest discover -s scripts

Verifica senza telefono: solo scorciatoie dinamiche (niente statiche né
meta-data nel manifest), trampolino non esportato e fuori dai recenti, file
dei token escluso da backup e trasferimento, token mai registrati o mostrati.
La logica (parse, codec, legame token-azione, decide) è nei test JVM
ShortcutPolicyTest.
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


class BackupTest(unittest.TestCase):
    def test_token_fuori_da_backup_e_trasferimento(self):
        regole = ET.parse(MAIN / "res" / "xml" / "backup_rules.xml").getroot()
        esclusi = {el.get("path") for el in regole.iter("exclude")}
        self.assertIn("alwaysmu_shortcuts.xml", esclusi)

        estrazione = ET.parse(MAIN / "res" / "xml" / "data_extraction_rules.xml").getroot()
        for sezione in ("cloud-backup", "device-transfer"):
            with self.subTest(sezione=sezione):
                nodo = estrazione.find(sezione)
                self.assertIsNotNone(nodo)
                esclusi = {el.get("path") for el in nodo.iter("exclude")}
                self.assertIn("alwaysmu_shortcuts.xml", esclusi)


class TokenTest(unittest.TestCase):
    def test_file_dedicato_privato_e_commit_sincrono(self):
        prefs = sorgente("Prefs.kt")
        self.assertIn('SHORTCUTS_NAME = "alwaysmu_shortcuts"', prefs)
        self.assertIn("getSharedPreferences(SHORTCUTS_NAME, Context.MODE_PRIVATE)", prefs)
        self.assertIn("editor.commit()", prefs)

    def test_token_mai_registrato_ne_mostrato(self):
        for name in ("ShortcutPolicy.kt", "ShortcutActivity.kt", "ShortcutPublisher.kt"):
            with self.subTest(file=name):
                testo = sorgente(name)
                self.assertNotIn("Log.", testo)
                self.assertNotIn("println", testo)
        # L'extra del token si rimuove appena letto e non si inoltra a MainActivity.
        activity_kt = sorgente("ShortcutActivity.kt")
        self.assertIn("removeExtra(EXTRA_TOKEN)", activity_kt)
        self.assertIn("savedInstanceState == null", activity_kt)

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
            handle.index("catch (_: Exception)"), handle.index("dispatch(prefs")
        )
        self.assertEqual(activity_kt.count("} finally {\n            finish()"), 2)

    def test_pubblicazione_dinamica_con_guardie(self):
        publisher = sorgente("ShortcutPublisher.kt")
        for atteso in (
            "SecureRandom",
            "ShortcutPolicy.TOKEN_BYTES",
            "isRateLimitingActive",
            "maxShortcutCountPerActivity",
            "updateShortcuts",
            "setDynamicShortcuts",
            "reportShortcutUsed",
            "MainActivity::class.java",
            "R.mipmap.ic_launcher",
            "storeShortcutTokens",
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, publisher)


if __name__ == "__main__":
    unittest.main()
