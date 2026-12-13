"""Guardie sulle sezioni collassabili (Piano N° 59): python3 -m unittest discover -s scripts

Verifica senza telefono: tre gruppi collassabili indipendenti (opzioni
avanzate dentro «Servizio», risveglio companion, diagnostica) con
contenuti gone di default e id interni invariati, toggle a tutta
larghezza con chevron e descrizione TalkBack, parti mai collassate fuori
dai contenitori, intervallo prima del toggle avanzato e «Controlla ora»
nella barra fissa in basso (Piano N° 55), fuori da «Servizio»; precedenza ripristinato > salvato > configurazione attiva >
default nella policy pura; preferenze scritte solo al tocco dell'utente
(mai setup/init, snapshot prima configurazione N° 57 intatto);
espansione di navigazione non persistita e scroll che risale i genitori.
La logica (resolve, toggle, parsing, mappatura first-run) è nei test JVM
SectionCollapsePolicyTest.
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
RES = MAIN / "res"
AND = "{http://schemas.android.com/apk/res/android}"

# toggle -> (contenitore, stringa titolo, id interni attesi nel contenitore)
GROUPS = {
    "sectionServiceAdvanced": (
        "serviceAdvancedContent",
        "@string/section_service_advanced",
        (
            "openAppFirst",
            "gradualVolume", "gradualVolumeNote",
            "quietHours", "quietHoursSummary",
            "quietHoursButton", "startOutputLabel", "startOutputGroup",
            "startOutputExternal", "startOutputAny", "autoPauseLabel",
            "autoPauseInput", "autoPauseButton", "graceLabel", "graceInput",
            "graceButton", "graceNote", "shortcutNote",
        ),
    ),
    "sectionCompanion": (
        "companionContent",
        "@string/section_companion_wake",
        ("companionUnavailable", "companionControls", "companionStatus",
         "companionWake", "companionAssociate", "companionRemove"),
    ),
    "sectionDiag": (
        "diagContent",
        "@string/section_diag",
        ("methodSummary", "methodMemory", "logButton", "diagResetButton"),
    ),
}

# Mai collassati: header, prima configurazione, intro (testo), App
# musicale, Volume, Dispositivi, Per funzionare bene, intervallo, Controlla ora.
NEVER_COLLAPSED = (
    "header", "mainTitle", "statusText", "toggleButton", "firstRunCard",
    "sectionApp", "appMenu", "sectionVolume", "volumeBar",
    "devicesSectionTitle", "devicesButton", "permSectionTitle", "permRows",
    "keepAwake", "sectionService", "intervalLabel", "intervalPresets",
    "intervalStepper", "bottomBar", "checkNowButton",
)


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


class LayoutTest(unittest.TestCase):
    def setUp(self):
        self.root = ET.parse(RES / "layout" / "activity_main.xml").getroot()
        self.elements = list(self.root.iter())
        self.order = {id(el): index for index, el in enumerate(self.elements)}
        self.parents = {child: parent for parent in self.elements for child in parent}

    def by_id(self, view_id: str) -> ET.Element:
        for el in self.elements:
            if el.get(f"{AND}id") in (f"@+id/{view_id}", f"@id/{view_id}"):
                return el
        raise AssertionError(f"id {view_id} non trovato nel layout")

    def ancestors(self, el: ET.Element) -> list[ET.Element]:
        result = []
        while el in self.parents:
            el = self.parents[el]
            result.append(el)
        return result

    def test_toggle_attributi(self):
        for toggle_id, (_, titolo, _) in GROUPS.items():
            with self.subTest(toggle=toggle_id):
                el = self.by_id(toggle_id)
                self.assertEqual(el.tag, "Button")
                self.assertEqual(el.get("style"), "@style/Widget.Material3.Button.TextButton")
                self.assertEqual(el.get(f"{AND}layout_width"), "match_parent")
                self.assertGreaterEqual(float(el.get(f"{AND}minHeight")[:-2]), 48)
                self.assertEqual(el.get(f"{AND}textColor"), "?attr/colorOnSurface")
                self.assertEqual(el.get(f"{AND}gravity"), "start|center_vertical")
                self.assertEqual(el.get(f"{AND}textSize"), "18sp")
                self.assertEqual(el.get(f"{AND}textStyle"), "bold")
                self.assertEqual(el.get(f"{AND}text"), titolo)
                # Collassato di default nel layout: chevron giù.
                self.assertEqual(el.get(f"{AND}drawableEnd"), "@drawable/ic_expand_more")
                self.assertEqual(el.get(f"{AND}drawableTint"), "?attr/colorOnSurface")
                # Il toggle sta fuori dal suo contenitore, subito prima.
                container = self.by_id(GROUPS[toggle_id][0])
                self.assertNotIn(container, self.ancestors(el))
                self.assertLess(self.order[id(el)], self.order[id(container)])

    def test_contenitori_gone_e_id_interni_dentro(self):
        for toggle_id, (container_id, _, interni) in GROUPS.items():
            with self.subTest(contenitore=container_id):
                container = self.by_id(container_id)
                self.assertEqual(container.tag, "LinearLayout")
                self.assertEqual(container.get(f"{AND}visibility"), "gone")
                self.assertEqual(container.get(f"{AND}orientation"), "vertical")
                for view_id in interni:
                    with self.subTest(id=view_id):
                        self.assertIn(container, self.ancestors(self.by_id(view_id)))
        # Descrizione companion (senza id) dentro companionContent.
        descrizioni = [
            el for el in self.elements
            if el.get(f"{AND}text") == "@string/companion_wake_description"
        ]
        self.assertEqual(len(descrizioni), 1)
        self.assertIn(
            self.by_id("companionContent"), self.ancestors(descrizioni[0])
        )

    def test_mai_collassati_fuori_dai_contenitori(self):
        containers = [self.by_id(c) for c, _, _ in GROUPS.values()]
        for view_id in NEVER_COLLAPSED:
            with self.subTest(id=view_id):
                ancestors = self.ancestors(self.by_id(view_id))
                for container in containers:
                    self.assertNotIn(container, ancestors)
        intros = [el for el in self.elements if el.get(f"{AND}text") == "@string/intro"]
        self.assertEqual(len(intros), 1)
        for container in containers:
            self.assertNotIn(container, self.ancestors(intros[0]))

    def test_ordine_servizio_intervallo_controlla_ora_toggle_avanzate(self):
        posizioni = [
            self.order[id(self.by_id(view_id))]
            for view_id in (
                "sectionService", "intervalPresets", "intervalStepper",
                "sectionServiceAdvanced",
                "serviceAdvancedContent", "openAppFirst",
                "shortcutNote", "sectionDiag",
            )
        ]
        self.assertEqual(posizioni, sorted(posizioni))
        self.assertEqual(len(set(posizioni)), len(posizioni))

    def test_chevron_vettori(self):
        for name in ("ic_expand_more", "ic_expand_less"):
            with self.subTest(drawable=name):
                root = ET.parse(RES / "drawable" / f"{name}.xml").getroot()
                self.assertEqual(root.tag, "vector")
                paths = list(root.iter("path"))
                self.assertEqual(len(paths), 1)
                self.assertTrue(paths[0].get(f"{AND}pathData"))

    def test_stringhe_sezioni_e_nota_first_run(self):
        strings = {
            el.get("name"): el.text
            for el in ET.parse(RES / "values" / "strings.xml").getroot().iter("string")
        }
        self.assertEqual(strings["section_service_advanced"], "Opzioni avanzate del servizio")
        self.assertEqual(strings["section_expanded_cd"], "%1$s, sezione espansa")
        self.assertEqual(strings["section_collapsed_cd"], "%1$s, sezione compressa")
        for name in ("first_run_output_note_external", "first_run_output_note_speaker"):
            with self.subTest(stringa=name):
                self.assertIn("«Avvia la musica su»", strings[name])
                self.assertIn("«Opzioni avanzate del servizio»", strings[name])
                self.assertIn("«Servizio»", strings[name])


class PolicyTest(unittest.TestCase):
    def setUp(self):
        self.policy = sorgente("SectionCollapsePolicy.kt")

    def test_policy_pura_senza_android(self):
        self.assertNotIn("import android", self.policy)
        self.assertNotIn("android.", self.policy)

    def test_enum_id_e_chiavi_stabili(self):
        for atteso in (
            "enum class CollapsibleSection(val id: String)",
            'SERVICE_ADVANCED("service_advanced")',
            'COMPANION("companion")',
            'DIAGNOSTICS("diagnostics")',
            '"section_expanded_service_advanced"',
            '"section_expanded_companion"',
            '"section_expanded_diagnostics"',
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, self.policy)

    def test_resolve_toggle_parsing_mappatura(self):
        for atteso in (
            "fun resolve(",
            "restored: Boolean?",
            "saved: Boolean?",
            "hasActiveConfig: Boolean",
            # Precedenza: ripristinato > salvato > attiva (mai diagnostica).
            "restored ?: saved",
            "section != CollapsibleSection.DIAGNOSTICS && hasActiveConfig",
            "fun toggle(expanded: Boolean): Boolean = !expanded",
            "fun parseExpandedIds(ids: Collection<String?>?)",
            "mapNotNull { fromId(it) }",
            "fun sectionForFirstRunStep(step: FirstRunStep): CollapsibleSection?",
            "FirstRunStep.APP -> null",
            "FirstRunStep.PERMISSIONS -> null",
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, self.policy)


class PrefsTest(unittest.TestCase):
    def setUp(self):
        self.prefs = sorgente("Prefs.kt")
        inizio = self.prefs.index("fun sectionExpanded(section: CollapsibleSection)")
        fine = self.prefs.index("fun hasAnySavedPreference", inizio)
        self.blocco = self.prefs[inizio:fine]

    def test_getter_assente_o_corrotto_null(self):
        self.assertIn("Boolean?", self.blocco)
        self.assertIn("sp.contains(key)", self.blocco)
        self.assertIn("catch (_: ClassCastException)", self.blocco)
        self.assertIn("SectionCollapsePolicy.prefKey(section)", self.blocco)

    def test_setter_apply_senza_commit(self):
        self.assertIn("fun setSectionExpanded(section: CollapsibleSection, expanded: Boolean)", self.blocco)
        self.assertIn(".apply()", self.blocco)
        self.assertNotIn(".commit()", self.blocco)


class MainActivityTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("MainActivity.kt")
        self.setup = corpo(
            self.code, "private fun setupCollapsibleSections(savedInstanceState: Bundle?)"
        )
        self.apply = corpo(
            self.code, "private fun applySectionExpanded(section: CollapsibleSection, expanded: Boolean)"
        )
        self.set_expanded = corpo(
            self.code,
            "private fun setSectionExpanded(section: CollapsibleSection, expanded: Boolean, persist: Boolean)",
        )

    def test_setup_risolve_con_precedenza_senza_scrivere(self):
        for atteso in (
            "SectionCollapsePolicy.resolve(",
            "restored = restoredIds?.let { section in it }",
            "saved = prefs.sectionExpanded(section)",
            "hasActiveConfig = hasActiveSectionConfig(section)",
            "savedInstanceState?.containsKey(KEY_EXPANDED_SECTIONS)",
            "SectionCollapsePolicy.parseExpandedIds(",
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, self.setup)
        # Mai scrittura in setup/init: romperebbe lo snapshot N° 57.
        self.assertNotIn("prefs.setSectionExpanded", self.setup)
        self.assertNotIn("prefs.setSectionExpanded", self.apply)

    def test_scrittura_preferenze_solo_al_tocco(self):
        # Un solo punto di scrittura, dietro persist=true del toggle.
        self.assertEqual(self.code.count("prefs.setSectionExpanded("), 1)
        self.assertIn("if (persist) prefs.setSectionExpanded(section, expanded)", self.set_expanded)
        self.assertIn("SectionCollapsePolicy.toggle(section in expandedSections)", self.setup)
        self.assertIn("setSectionExpanded(section, nowExpanded, persist = true)", self.setup)
        # Espansione di navigazione: mai persistita.
        expand = corpo(
            self.code, "private fun expandSection(section: CollapsibleSection, persist: Boolean)"
        )
        self.assertIn("setSectionExpanded(section, expanded = true, persist = persist)", expand)
        self.assertIn("expandSection(it, persist = false)", self.code)
        self.assertNotIn("persist = true)", self.code.replace(
            "setSectionExpanded(section, nowExpanded, persist = true)", ""
        ))

    def test_configurazione_attiva_per_sezione(self):
        body = corpo(
            self.code, "private fun hasActiveSectionConfig(section: CollapsibleSection): Boolean"
        )
        for atteso in (
            "prefs.openAppFirst",
            "prefs.quietSchedule.enabled",
            "prefs.startOutput != OutputSetting.EXTERNAL_ONLY",
            "CollapsibleSection.COMPANION -> prefs.companionWakeEnabled",
            "CollapsibleSection.DIAGNOSTICS -> false",
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, body)

    def test_niente_fisarmonica_ne_animazione(self):
        # Aprire/chiudere una sezione non tocca le altre, senza animazione.
        for body in (self.apply, self.set_expanded):
            self.assertNotIn("CollapsibleSection.entries", body)
            self.assertNotIn("animate", body)
            self.assertNotIn("ValueAnimator", body)
        self.assertIn(
            "views.content.visibility = if (expanded) View.VISIBLE else View.GONE",
            self.apply,
        )

    def test_talkback_descrizione_annuncio_e_intestazioni(self):
        self.assertIn("R.string.section_expanded_cd", self.apply)
        self.assertIn("R.string.section_collapsed_cd", self.apply)
        self.assertIn("views.toggle.contentDescription = getString(", self.apply)
        self.assertIn("toggle.announceForAccessibility(toggle.contentDescription)", self.setup)
        headings = corpo(self.code, "private fun setupHeadings()")
        for view_id in ("sectionServiceAdvanced", "sectionCompanion", "sectionDiag"):
            with self.subTest(id=view_id):
                self.assertIn(f"R.id.{view_id}", headings)
        # Chevron scambiato con lo stato, tinta colorOnSurface riapplicata.
        self.assertIn("R.drawable.ic_expand_less", self.apply)
        self.assertIn("R.drawable.ic_expand_more", self.apply)
        self.assertIn("compoundDrawableTintList", self.apply)

    def test_focus_spostato_sul_toggle_prima_del_gone(self):
        self.assertIn("currentFocus", self.apply)
        self.assertLess(
            self.apply.index("views.toggle.requestFocus()"),
            self.apply.index("views.content.visibility"),
        )

    def test_stato_salvato_in_saved_instance_state(self):
        salva = corpo(self.code, "override fun onSaveInstanceState(outState: Bundle)")
        self.assertIn("outState.putStringArray(", salva)
        self.assertIn("KEY_EXPANDED_SECTIONS", salva)
        self.assertIn("expandedSections.map { it.id }.toTypedArray()", salva)
        self.assertIn('KEY_EXPANDED_SECTIONS = "expanded_sections"', self.code)

    def test_first_run_espande_prima_di_scroll_e_focus(self):
        setup_first = corpo(self.code, "private fun setupFirstRun()")
        self.assertIn("SectionCollapsePolicy.sectionForFirstRunStep(firstRunStep)", setup_first)
        self.assertLess(
            setup_first.index("expandSection(it, persist = false)"),
            setup_first.index("scrollToChild(findViewById(R.id.sectionApp))"),
        )
        self.assertLess(
            setup_first.index("expandSection(it, persist = false)"),
            setup_first.index("scrollToChild(findViewById(R.id.permSectionTitle))"),
        )

    def test_scroll_risale_i_genitori_fino_al_contenuto(self):
        body = corpo(self.code, "private fun scrollToChild(child: View)")
        for atteso in (
            "scroll.post {",
            "val content = scroll.getChildAt(0)",
            "while (view != null && view != content)",
            "y += view.top",
            "view = view.parent as? View",
            "scroll.smoothScrollTo(0, y)",
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, body)
        self.assertNotIn("child.top", body)


class ContenutiScaricatiTest(unittest.TestCase):
    """Piano N° 26: casella per app «Ha contenuti scaricati» in «App musicale» dopo
    notificationPlay; via la casella globale dell'attesa della rete e la sua regola."""

    def test_casella_per_app_e_globale_tolta(self):
        root = ET.parse(RES / "layout" / "activity_main.xml").getroot()
        ids = [el.get(f"{AND}id") or "" for el in root.iter()]
        self.assertNotIn("@+id/networkAwareRetry", ids)
        # Dopo la casella e il suo sottotitolo (Piano N° 61, docs/testi.md regola 2).
        self.assertEqual(ids.index("@+id/notificationPlayNote") + 1, ids.index("@+id/offlineContent"))
        self.assertEqual(ids.index("@+id/notificationPlay") + 1, ids.index("@+id/notificationPlayNote"))
        code = (KT / "MainActivity.kt").read_text(encoding="utf-8")
        self.assertNotIn("networkAwareRetry", code)
        opzioni = corpo(code, "private fun refreshAppOptions()")
        self.assertIn("offlineContent.isChecked = key != null && prefs.hasOfflineContent(key)", opzioni)
        self.assertIn("prefs.setHasOfflineContent(key, checked)", opzioni)


if __name__ == "__main__":
    unittest.main()
