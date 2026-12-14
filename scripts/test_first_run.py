"""Guardie sulla prima configurazione (Piano N° 57): python3 -m unittest discover -s scripts

Verifica senza telefono: layout delle tre schermate (contenitori di passo,
pulsanti di almeno 48dp con testi da strings.xml), activity non esportata,
decisione presa dallo snapshot prima di setContentView e dei setup, policy
pura senza Android, chiave letterale e snapshot delle preferenze senza il file
delle scorciatoie. La logica (decide, next, back, primary, restore) è nei
test JVM FirstRunPolicyTest.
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

BUTTONS = (
    "firstRunPrimary",
    "firstRunBack",
    "firstRunLater",
)


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def layout_main() -> ET.Element:
    return ET.parse(RES / "layout" / "activity_main.xml").getroot()


def by_id(root: ET.Element, view_id: str) -> ET.Element:
    for el in root.iter():
        if el.get(f"{AND}id") in (f"@+id/{view_id}", f"@id/{view_id}"):
            return el
    raise AssertionError(f"id {view_id} non trovato nel layout")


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


def layout_first_run() -> ET.Element:
    return ET.parse(RES / "layout" / "activity_first_run.xml").getroot()


def stringhe() -> dict:
    root = ET.parse(RES / "values" / "strings.xml").getroot()
    return {el.get("name"): el.text for el in root.iter("string")}


class SchermateLayoutTest(unittest.TestCase):
    def setUp(self):
        self.root = layout_first_run()

    def test_tre_contenitori_di_passo_e_barra_fissa(self):
        for view_id in ("firstRunStepApp", "firstRunStepPermissions", "firstRunStepStart"):
            with self.subTest(id=view_id):
                by_id(self.root, view_id)
        # Solo il primo passo è visibile di default; la barra sta fuori dallo scroll.
        self.assertIsNone(by_id(self.root, "firstRunStepApp").get(f"{AND}visibility"))
        self.assertEqual(by_id(self.root, "firstRunStepPermissions").get(f"{AND}visibility"), "gone")
        self.assertEqual(by_id(self.root, "firstRunStepStart").get(f"{AND}visibility"), "gone")
        scroll = by_id(self.root, "firstRunScroll")
        bar = by_id(self.root, "firstRunBottomBar")
        self.assertNotIn(bar, list(scroll.iter()))
        self.assertEqual(by_id(self.root, "firstRunProgressBar").get(f"{AND}max"), "3")

    def test_pulsanti_almeno_48dp_con_testi_da_strings(self):
        for view_id in BUTTONS:
            with self.subTest(id=view_id):
                el = by_id(self.root, view_id)
                self.assertEqual(el.tag, "Button")
                min_height = el.get(f"{AND}minHeight")
                self.assertIsNotNone(min_height)
                self.assertTrue(min_height.endswith("dp"), min_height)
                self.assertGreaterEqual(float(min_height[:-2]), 48)
                self.assertTrue(el.get(f"{AND}text").startswith("@string/first_run_"))
        # «Indietro» solo dal secondo passo: nel layout parte gone.
        self.assertEqual(by_id(self.root, "firstRunBack").get(f"{AND}visibility"), "gone")

    def test_testi_e_descrizioni_statici_da_strings(self):
        for el in self.root.iter():
            for attr in ("text", "contentDescription", "hint"):
                valore = el.get(f"{AND}{attr}")
                if valore is not None:
                    with self.subTest(id=el.get(f"{AND}id"), attr=attr):
                        self.assertTrue(valore.startswith("@string/"), valore)

    def test_testi_della_guida(self):
        testi = stringhe()
        self.assertEqual(testi["first_run_later"], "Più tardi")
        self.assertEqual(testi["first_run_start"], "Avvia AlwaysMu")
        for vecchia in ("first_run_skip", "first_run_start_and_finish", "first_run_finish_without_starting"):
            with self.subTest(vecchia=vecchia):
                self.assertNotIn(vecchia, testi)

    def test_activity_non_esportata_e_fuori_dai_componenti_esportati(self):
        manifest = ET.parse(MAIN / "AndroidManifest.xml").getroot()
        trovate = [
            el for el in manifest.iter("activity") if el.get(f"{AND}name") == ".FirstRunActivity"
        ]
        self.assertEqual(len(trovate), 1)
        self.assertEqual(trovate[0].get(f"{AND}exported"), "false")
        elenco = ROOT / "scripts" / "componenti-esportati.json"
        self.assertNotIn("FirstRunActivity", elenco.read_text(encoding="utf-8"))


class PolicyTest(unittest.TestCase):
    def test_policy_pura_senza_android(self):
        policy = sorgente("FirstRunPolicy.kt")
        self.assertNotIn("import android", policy)
        self.assertNotIn("android.", policy)
        for atteso in (
            "enum class FirstRunStep",
            "APP(1)",
            "PERMISSIONS(2)",
            "START(3)",
            "SHOW",
            "HIDE_DONE",
            "HIDE_LEGACY_MARK_DONE",
            "fun decide(setupDone: Boolean?, hasAnySavedPreference: Boolean)",
            "fun next(",
            "fun back(",
            "fun showBack(",
            "fun shouldLaunch(",
            "fun primary(",
            "fun restore(name: String?)",
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, policy)


class PrefsTest(unittest.TestCase):
    def setUp(self):
        self.prefs = sorgente("Prefs.kt")

    def test_chiave_letterale_getter_null_e_corrotto_true_setter_commit(self):
        self.assertIn('KEY_FIRST_RUN_SETUP_DONE = "first_run_setup_done"', self.prefs)
        inizio = self.prefs.index("var firstRunSetupDone")
        # Fine blocco prima delle sezioni collassabili (Piano N° 59), che
        # scrivono con apply() solo al tocco dell'utente.
        fine = self.prefs.index("fun sectionExpanded", inizio)
        blocco = self.prefs[inizio:fine]
        # Assente = null (contains), tipo corrotto = true, scrittura sincrona.
        self.assertIn("sp.contains(KEY_FIRST_RUN_SETUP_DONE)", blocco)
        self.assertIn("catch (_: ClassCastException)", blocco)
        self.assertIn("editor.commit()", blocco)
        self.assertNotIn(".apply()", blocco)

    def test_snapshot_esclude_il_file_delle_scorciatoie(self):
        # Corpo a espressione su una riga: si guarda quella, non le graffe dopo.
        match = re.search(r"fun hasAnySavedPreference\(\): Boolean =\s*\n\s*(.+)", self.prefs)
        self.assertIsNotNone(match, "hasAnySavedPreference non trovata in Prefs")
        body = match.group(1)
        for atteso in ("sp.all.isNotEmpty()", "diag.all.isNotEmpty()", "devices.all.isNotEmpty()"):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, body)
        self.assertNotIn("shortcuts", body)


class DecisioneSnapshotTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("MainActivity.kt")
        self.on_create = corpo(self.code, "override fun onCreate(savedInstanceState: Bundle?)")

    def test_snapshot_subito_dopo_prefs_prima_di_tutto_il_resto(self):
        posizioni = {
            nome: self.on_create.index(nome)
            for nome in (
                "prefs = Prefs(this)",
                "prefs.firstRunSetupDone",
                "FirstRunPolicy.decide(setupDone, prefs.hasAnySavedPreference())",
                "setContentView(R.layout.activity_main)",
                "setupHeadings()",
            )
        }
        ordine = [
            "prefs = Prefs(this)",
            "prefs.firstRunSetupDone",
            "FirstRunPolicy.decide(setupDone, prefs.hasAnySavedPreference())",
            "setContentView(R.layout.activity_main)",
            "setupHeadings()",
        ]
        valori = [posizioni[nome] for nome in ordine]
        self.assertEqual(valori, sorted(valori), posizioni)
        # Nessun setup prima della decisione: i setup scrivono preferenze.
        prima_setup = re.search(r"\bsetup\w+\(\)", self.on_create)
        self.assertIsNotNone(prima_setup)
        self.assertGreater(
            prima_setup.start(), posizioni["FirstRunPolicy.decide(setupDone, prefs.hasAnySavedPreference())"]
        )

    def test_show_da_null_scrive_false_legacy_scrive_true_in_silenzio(self):
        self.assertIn(
            "FirstRunDecision.SHOW -> if (setupDone == null) prefs.firstRunSetupDone = false",
            self.on_create,
        )
        self.assertIn(
            "FirstRunDecision.HIDE_LEGACY_MARK_DONE -> prefs.firstRunSetupDone = true",
            self.on_create,
        )
        self.assertIn("FirstRunDecision.HIDE_DONE -> Unit", self.on_create)
        # Silenzio per il legacy: niente toast né annuncio nella decisione.
        decisione = self.on_create.split("setContentView", 1)[0]
        self.assertNotIn("Toast", decisione)
        self.assertNotIn("announceForAccessibility", decisione)


if __name__ == "__main__":
    unittest.main()
