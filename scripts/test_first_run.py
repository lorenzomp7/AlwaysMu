"""Guardie sulla prima configurazione (Piano N° 57): python3 -m unittest discover -s scripts

Verifica senza telefono: carta inline gone di default in cima allo scroll
prima dell'introduzione, pulsanti di almeno 48dp con testi da strings.xml,
decisione presa dallo snapshot prima di setContentView, setup e
ShortcutPublisher, salto e fine che scrivono true, avvio condiviso col
toggle via startServiceFromUi, policy pura senza Android, chiave letterale
e snapshot delle preferenze senza il file delle scorciatoie. La logica
(decide, next, previous, restore) è nei test JVM FirstRunPolicyTest.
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
    "firstRunPrimaryButton",
    "firstRunSecondaryButton",
    "firstRunBackButton",
    "firstRunSkipButton",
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


class CartaLayoutTest(unittest.TestCase):
    def setUp(self):
        self.root = layout_main()
        self.elements = list(self.root.iter())
        self.order = {id(el): index for index, el in enumerate(self.elements)}
        self.parents = {child: parent for parent in self.elements for child in parent}

    def ancestors(self, el: ET.Element) -> list[ET.Element]:
        result = []
        while el in self.parents:
            el = self.parents[el]
            result.append(el)
        return result

    def test_carta_gone_in_cima_allo_scroll_prima_dell_intro(self):
        card = by_id(self.root, "firstRunCard")
        self.assertEqual(card.get(f"{AND}visibility"), "gone")
        # Inline nello scroll, non nell'header fisso (che resta raggiungibile).
        self.assertIn(by_id(self.root, "scroll"), self.ancestors(card))
        self.assertNotIn(by_id(self.root, "header"), self.ancestors(card))
        intros = [el for el in self.elements if el.get(f"{AND}text") == "@string/intro"]
        self.assertEqual(len(intros), 1)
        self.assertLess(self.order[id(card)], self.order[id(intros[0])])
        self.assertLess(
            self.order[id(card)], self.order[id(by_id(self.root, "sectionApp"))]
        )

    def test_pulsanti_almeno_48dp_e_indietro_gone_di_default(self):
        for view_id in BUTTONS:
            with self.subTest(id=view_id):
                el = by_id(self.root, view_id)
                self.assertEqual(el.tag, "Button")
                min_height = el.get(f"{AND}minHeight")
                self.assertIsNotNone(min_height)
                self.assertTrue(min_height.endswith("dp"), min_height)
                self.assertGreaterEqual(float(min_height[:-2]), 48)
        # «Indietro» solo dal secondo passo: nel layout parte gone.
        self.assertEqual(
            by_id(self.root, "firstRunBackButton").get(f"{AND}visibility"), "gone"
        )
        self.assertEqual(by_id(self.root, "firstRunNote").get(f"{AND}visibility"), "gone")

    def test_testi_statici_della_carta_da_strings(self):
        card = by_id(self.root, "firstRunCard")
        for el in card.iter():
            testo = el.get(f"{AND}text")
            if testo is not None:
                with self.subTest(id=el.get(f"{AND}id"), text=testo):
                    self.assertTrue(testo.startswith("@string/first_run_"), testo)
            descrizione = el.get(f"{AND}contentDescription")
            if descrizione is not None:
                with self.subTest(id=el.get(f"{AND}id"), cd=descrizione):
                    self.assertTrue(descrizione.startswith("@string/"), descrizione)

    def test_stringhe_first_run_presenti(self):
        strings = ET.parse(RES / "values" / "strings.xml").getroot()
        nomi = {
            el.get("name")
            for el in strings.iter("string")
            if (el.get("name") or "").startswith("first_run_")
        }
        self.assertGreaterEqual(len(nomi), 20)
        for atteso in (
            "first_run_title",
            "first_run_progress",
            "first_run_choose_app",
            "first_run_go_permissions",
            "first_run_start_and_finish",
            "first_run_finish_without_starting",
            "first_run_done",
            "first_run_continue",
            "first_run_back",
            "first_run_skip",
        ):
            with self.subTest(stringa=atteso):
                self.assertIn(atteso, nomi)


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
            "fun previous(",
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
                "ShortcutPublisher.publish(this, regenerate = false)",
            )
        }
        ordine = [
            "prefs = Prefs(this)",
            "prefs.firstRunSetupDone",
            "FirstRunPolicy.decide(setupDone, prefs.hasAnySavedPreference())",
            "setContentView(R.layout.activity_main)",
            "setupHeadings()",
            "ShortcutPublisher.publish(this, regenerate = false)",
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

    def test_passo_salvato_e_ripristinato_col_nome_dell_enum(self):
        self.assertIn(
            "FirstRunPolicy.restore(savedInstanceState?.getString(KEY_FIRST_RUN_STEP))",
            self.on_create,
        )
        salva = corpo(self.code, "override fun onSaveInstanceState(outState: Bundle)")
        self.assertIn("if (firstRunVisible)", salva)
        self.assertIn("outState.putString(KEY_FIRST_RUN_STEP, firstRunStep.name)", salva)

    def test_titolo_carta_intestazione_talkback(self):
        headings = corpo(self.code, "private fun setupHeadings()")
        self.assertIn("R.id.firstRunTitle", headings)
        self.assertIn("setAccessibilityHeading", headings)


class FlussiTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("MainActivity.kt")
        self.setup = corpo(self.code, "private fun setupFirstRun()")
        self.render = corpo(self.code, "private fun renderFirstRun()")
        self.finish = corpo(self.code, "private fun finishFirstRun(announceRes: Int?)")

    def test_salto_e_fine_scrivono_true_e_nascondono(self):
        self.assertIn("prefs.firstRunSetupDone = true", self.finish)
        self.assertIn("firstRunVisible = false", self.finish)
        self.assertIn("firstRunCard.visibility = View.GONE", self.finish)
        # Salta a ogni passo: il listener salta con snackbar «Annulla»
        # (Piano N° 60), il testo di salto sta nella snackbar senza
        # annuncio duplicato (guardie in test_snackbars.py).
        self.assertIn(
            "firstRunSkip.setOnClickListener { skipFirstRun() }",
            self.setup,
        )
        skip = corpo(self.code, "private fun skipFirstRun()")
        self.assertIn("prefs.firstRunSetupDone = true", skip)
        self.assertIn("firstRunVisible = false", skip)
        self.assertIn("firstRunCard.visibility = View.GONE", skip)
        self.assertIn("R.string.first_run_skipped_announce", skip)
        self.assertNotIn("announceForAccessibility", skip)
        # Il salto non tocca servizio, pause o impostazioni.
        salto = self.setup.split("firstRunSkip.setOnClickListener", 1)[1]
        for vietato in ("clearSnooze", "MusicWatchdogService", "prefs.enabled ="):
            with self.subTest(vietato=vietato):
                self.assertNotIn(vietato, salto)
        self.assertIn("firstRunSkip.visibility = View.VISIBLE", self.render)

    def test_fine_salto_focus_titolo_e_annuncio_tranne_avvio(self):
        self.assertIn("findViewById<TextView>(R.id.mainTitle)", self.finish)
        self.assertIn("title.requestFocus()", self.finish)
        self.assertIn("title.announceForAccessibility(getString(announceRes))", self.finish)
        # Percorso avvio: chiusura senza annuncio, poi avvio condiviso.
        avvio = self.setup.split("finishFirstRun(null)", 1)[1]
        self.assertLess(avvio.index("startServiceFromUi()"), avvio.index("refreshStatus"))
        self.assertNotIn("announceForAccessibility", avvio.split("}", 1)[0])

    def test_avvio_condiviso_col_toggle_via_start_service_from_ui(self):
        body = corpo(self.code, "private fun startServiceFromUi()")
        ordine = [
            body.index("askNotificationPermission()"),
            body.index("prefs.clearSnooze()"),
            body.index("MusicWatchdogService.start(this)"),
        ]
        self.assertEqual(ordine, sorted(ordine))
        # Un solo clearSnooze in MainActivity: dentro startServiceFromUi.
        self.assertEqual(self.code.count("prefs.clearSnooze()"), 1)
        # Toggle della barra in basso e primario della carta passano da lì.
        self.assertGreaterEqual(self.code.count("startServiceFromUi()"), 3)

    def test_gia_attivo_primario_fatto_senza_riavvio(self):
        self.assertIn("if (prefs.enabled)", self.setup)
        self.assertIn("finishFirstRun(R.string.first_run_finished_announce)", self.setup)
        self.assertIn("R.string.first_run_done", self.render)
        self.assertIn("R.string.first_run_start_and_finish", self.render)
        self.assertIn("R.string.first_run_finish_without_starting", self.render)

    def test_avanzamento_sempre_consentito_e_indietro_dal_secondo(self):
        # Il primario non si disabilita mai: app non installata o permessi
        # mancanti non bloccano Continua.
        self.assertNotIn("firstRunPrimary.isEnabled", self.code)
        self.assertIn("FirstRunPolicy.next(firstRunStep)", self.setup)
        self.assertIn("FirstRunPolicy.previous(firstRunStep)", self.setup)
        self.assertIn("if (firstRunStep == FirstRunStep.APP) View.GONE else View.VISIBLE", self.render)

    def test_passo_app_dettaglio_e_scegli_app_scroll_focus_menu(self):
        self.assertIn("R.string.first_run_app_detail", self.render)
        self.assertIn("R.string.first_run_app_detail_not_installed", self.render)
        self.assertIn("app.isInstalled(packageManager)", self.render)
        self.assertIn("scrollToChild(findViewById(R.id.sectionApp))", self.setup)
        self.assertIn("appMenu.requestFocus()", self.setup)

    def test_scelta_app_aggiorna_e_torna_alla_carta_senza_avanzare(self):
        # Definizione più le due chiamate: menù a tendina e «Altra app…».
        self.assertEqual(self.code.count("onFirstRunAppChosen()"), 3)
        body = corpo(self.code, "private fun onFirstRunAppChosen()")
        self.assertIn("renderFirstRun()", body)
        self.assertIn("scrollToChild(firstRunCard)", body)
        self.assertNotIn("FirstRunPolicy.next", body)
        self.assertIsNone(re.search(r"firstRunStep\s*=(?!=)", body))

    def test_passo_permessi_dettaglio_condiviso_e_vai_alla_sezione(self):
        self.assertIn(
            "permissionProgressText(PermissionRows.build(currentPermStates()))",
            self.render,
        )
        self.assertIn("scrollToChild(findViewById(R.id.permSectionTitle))", self.setup)
        helper = corpo(self.code, "private fun permissionProgressText(summary: PermissionSummary): String")
        for atteso in ("R.string.perm_progress_all", "R.string.perm_progress_required", "R.string.perm_progress"):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, helper)
        refresh = corpo(self.code, "private fun refreshPermissions()")
        self.assertIn("permissionProgressText(summary)", refresh)

    def test_passo_avvio_riepilogo_e_nota_uscita(self):
        for atteso in (
            "R.string.first_run_summary",
            "R.string.first_run_summary_not_installed",
            "R.string.first_run_output_note_external",
            "R.string.first_run_output_note_speaker",
            "OutputSetting.ALSO_SPEAKER",
            "prefs.volumePercent",
            "Prefs.formatInterval(prefs.intervalSeconds)",
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, self.render)

    def test_on_resume_aggiorna_senza_riscrollare(self):
        on_resume = corpo(self.code, "override fun onResume()")
        self.assertIn("renderFirstRun()", on_resume)
        self.assertNotIn("scrollToChild", self.render)
        self.assertNotIn("smoothScrollTo", self.render)

    def test_testi_dinamici_solo_da_strings(self):
        # Nessun testo hardcoded assegnato alle viste della carta.
        self.assertIsNone(re.search(r"firstRun\w+\.text\s*=\s*\"", self.code))
        self.assertIsNone(re.search(r"firstRun\w+\.setText\(\s*\"", self.code))
        for atteso in (
            "getString(\n            R.string.first_run_progress",
            "setText(R.string.first_run_continue)",
            "setText(R.string.first_run_choose_app)",
            "setText(R.string.first_run_go_permissions)",
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, self.render)


if __name__ == "__main__":
    unittest.main()
