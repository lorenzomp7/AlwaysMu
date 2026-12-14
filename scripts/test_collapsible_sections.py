"""Guardie sulla sezione «Avanzate» (Piano N° 59): python3 -m unittest discover -s scripts

Verifica senza telefono: un'unica sezione ripiegabile «Avanzate», subito
sotto «Volume», con contenuto gone di default e id interni invariati
(intervallo, volume sempre, schermo spento, opzioni del servizio,
dispositivi, permessi, opzioni dell'app, risveglio, diagnostica), toggle a
tutta larghezza con chevron e descrizione TalkBack; in vista solo
l'essenziale (elenco chiuso, stima dell'altezza sotto un budget);
precedenza ripristinato > salvato > ripiegata nella policy pura (nessuna
configurazione attiva apre la sezione); preferenze scritte solo al tocco
dell'utente (mai setup/init, snapshot prima configurazione N° 57 intatto);
espansione di navigazione non persistita e scroll che risale i genitori.
La logica (resolve, toggle, parsing, mappatura first-run) è nei test JVM
SectionCollapsePolicyTest.
"""

import math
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
            "sectionService", "intervalLabel", "intervalPresets", "intervalStepper",
            "enforceVolume", "enforceVolumeNote", "applyVolumeButton",
            "keepAwake", "keepAwakeNote",
            "openAppFirst",
            "gradualVolume", "gradualVolumeNote",
            "quietHours", "quietHoursSummary",
            "quietHoursButton", "startOutputLabel", "startOutputGroup",
            "startOutputExternal", "startOutputAny", "autoPauseLabel",
            "autoPauseInput", "autoPauseButton", "graceLabel", "graceInput",
            "graceButton", "graceNote", "shortcutNote",
            "devicesSectionTitle", "devicesNote", "devicesButton",
            "permSectionTitle", "permProgress", "permRows",
            "spotifyBroadcastNote", "playPauseFallback", "playPauseFallbackNote",
            "playFromSearch", "playFromSearchNote", "notificationPlay",
            "notificationPlayNote", "offlineContent", "browserUrlLayout",
            "browserUrlInput", "browserUrlNote", "browserUrlStatus",
            "browserUrlSave", "browserUrlDelete", "compatTryButton",
            "sectionCompanion", "companionContent", "companionUnavailable",
            "companionControls", "companionStatus", "companionWake",
            "companionAssociate", "companionRemove",
            "sectionDiag", "diagContent", "methodSummary", "methodMemory",
            "methodMemoryNote", "logButton", "diagResetButton",
        ),
    ),
}

# In vista (fuori da «Avanzate»): header, prima configurazione, App musicale
# (menù e avviso «app mancante»), Volume (etichetta e slider), il toggle
# «Avanzate» e la barra fissa. Elenco chiuso: ogni altra vista con id nello
# scroll deve stare dentro «Avanzate».
IN_VISTA_SCROLL = (
    "firstRunCard", "firstRunTitle", "firstRunProgress", "firstRunStepTitle",
    "firstRunBody", "firstRunDetail", "firstRunNote", "firstRunPrimaryButton",
    "firstRunSecondaryButton", "firstRunBackButton", "firstRunSkipButton",
    "sectionApp", "appMenuLayout", "appMenu", "appMenuNote",
    "sectionVolume", "volumeLabel", "volumeBar",
    "sectionServiceAdvanced",
)
NEVER_COLLAPSED = (
    "header", "mainTitle", "statusText", "toggleButton", "firstRunCard",
    "sectionApp", "appMenu", "appMenuNote", "sectionVolume", "volumeBar",
    "sectionServiceAdvanced", "bottomBar", "checkNowButton",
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
        # Testo introduttivo (senza id): primo elemento dentro «Avanzate» (voce 59, D-3).
        intro = [el for el in self.elements if el.get(f"{AND}text") == "@string/intro"]
        self.assertEqual(len(intro), 1)
        self.assertIn(self.by_id("serviceAdvancedContent"), self.ancestors(intro[0]))
        self.assertLess(
            self.order[id(intro[0])], self.order[id(self.by_id("sectionService"))]
        )
        # Descrizione del risveglio (senza id) dentro il suo contenuto, sempre visibile.
        descrizioni = [
            el for el in self.elements
            if el.get(f"{AND}text") == "@string/companion_wake_description"
        ]
        self.assertEqual(len(descrizioni), 1)
        self.assertIn(self.by_id("companionContent"), self.ancestors(descrizioni[0]))
        for view_id in ("companionContent", "diagContent"):
            self.assertNotEqual(self.by_id(view_id).get(f"{AND}visibility"), "gone")
        # Risveglio e Diagnostica non sono più toggle: sottotitoli come «Volume».
        for view_id in ("sectionCompanion", "sectionDiag"):
            el = self.by_id(view_id)
            self.assertEqual(el.tag, "TextView")
            self.assertEqual(el.get("style"), "@style/SectionTitle")
            self.assertIsNone(el.get(f"{AND}drawableEnd"))

    def test_mai_collassati_fuori_dai_contenitori(self):
        container = self.by_id("serviceAdvancedContent")
        for view_id in NEVER_COLLAPSED:
            with self.subTest(id=view_id):
                self.assertNotIn(container, self.ancestors(self.by_id(view_id)))

    def test_ordine_in_vista_e_dentro_avanzate(self):
        # Volume, poi «Avanzate», poi il suo contenuto: intervallo, volume sempre,
        # schermo spento, opzioni del servizio, punto 3, punto 10, risveglio, diagnostica.
        posizioni = [
            self.order[id(self.by_id(view_id))]
            for view_id in (
                "sectionApp", "appMenu", "sectionVolume", "volumeBar",
                "sectionServiceAdvanced", "serviceAdvancedContent",
                "intervalPresets", "enforceVolume", "keepAwake",
                "openAppFirst", "graceNote", "devicesButton",
                "sectionCompanion", "sectionDiag", "shortcutNote",
            )
        ]
        self.assertEqual(posizioni, sorted(posizioni))
        self.assertEqual(len(set(posizioni)), len(posizioni))
        # Ordini relativi già garantiti dalle voci 28 e 30.
        ordine = [
            self.order[id(self.by_id(view_id))]
            for view_id in ("gradualVolumeNote", "homeReturn", "quietHours")
        ]
        self.assertEqual(ordine, sorted(ordine))

    def test_in_vista_solo_l_essenziale(self):
        # Ogni vista con id dentro lo scroll e fuori da «Avanzate» sta in un elenco chiuso:
        # una vista nuova va dichiarata qui (in vista) o messa dentro «Avanzate».
        scroll = self.by_id("scroll")
        contenuto = self.by_id("serviceAdvancedContent")
        fuori = []
        for el in scroll.iter():
            view_id = el.get(f"{AND}id")
            if view_id is None or el is contenuto:
                continue
            if contenuto in self.ancestors(el):
                continue
            fuori.append(view_id.split("/")[-1])
        self.assertEqual(sorted(set(fuori) - {"scroll"}), sorted(IN_VISTA_SCROLL))

    # Costanti della stima dell'altezza in vista (dp), conservative per un 5,8".
    SCALA_TESTO = 1.3        # testo al 130 %
    INTERLINEA = 1.2         # altezza di riga / dimensione del carattere
    LARGHEZZA_RIGA_DP = 320  # colonna da 360 dp meno i margini della pagina
    BUDGET_DP = 700          # schermo 5,8" ≈ 760 dp con tre tasti, meno barra di stato

    def _stringhe(self):
        return {
            el.get("name"): el.text or ""
            for el in ET.parse(RES / "values" / "strings.xml").getroot().iter("string")
        }

    def _dimen(self, value, default=0.0):
        if value is None:
            return default
        if value.startswith("@dimen/"):
            nome = value.split("/")[1]
            for el in ET.parse(RES / "values" / "dimens.xml").getroot().iter("dimen"):
                if el.get("name") == nome:
                    return self._dimen(el.text)
            raise AssertionError(f"dimen {nome} non trovata")
        return float(value.rstrip("dpsp"))

    def _altezza(self, el, stringhe):
        """Stima in dp dell'altezza di una vista (e dei figli) non gone."""
        if el.get(f"{AND}visibility") == "gone":
            return 0.0
        margini = self._dimen(el.get(f"{AND}layout_marginTop")) + self._dimen(
            el.get(f"{AND}layout_marginBottom")
        )
        if el.get("style") == "@style/SectionTitle":
            margini += 24 + 6
        padding = self._dimen(el.get(f"{AND}paddingTop"), self._dimen(el.get(f"{AND}paddingVertical"))) + \
            self._dimen(el.get(f"{AND}paddingBottom"), self._dimen(el.get(f"{AND}paddingVertical")))
        if el.get(f"{AND}id") == "@+id/permRows":
            # Righe create in codice: al massimo quattro permessi, ognuno su due o tre righe.
            return margini + 4 * 72.0
        if el.tag.endswith("TextInputLayout"):
            return margini + 64.0  # campo con contorno da 56 dp più l'etichetta
        figli = list(el)
        if figli:
            parti = [self._altezza(figlio, stringhe) for figlio in figli]
            if el.get(f"{AND}orientation") == "horizontal":
                corpo_dp = max(parti)
            else:
                corpo_dp = sum(parti)
            return margini + padding + corpo_dp
        if el.tag == "ImageView":
            return margini + self._dimen(el.get(f"{AND}layout_height"))
        if el.tag == "SeekBar":
            return margini + max(48.0, self._dimen(el.get(f"{AND}minHeight")))
        testo = el.get(f"{AND}text") or ""
        if testo.startswith("@string/"):
            testo = stringhe[testo.split("/")[1]]
        else:
            testo = "x" * 60  # testo dinamico: due righe di stato
        dimensione = self._dimen(
            el.get(f"{AND}textSize"), 18.0 if el.get("style") == "@style/SectionTitle" else 14.0
        ) * self.SCALA_TESTO
        caratteri_riga = max(1, int(self.LARGHEZZA_RIGA_DP / (dimensione * 0.5)))
        righe = max(1, math.ceil(len(testo) / caratteri_riga))
        altezza = righe * dimensione * self.INTERLINEA
        altezza = max(altezza, self._dimen(el.get(f"{AND}minHeight")))
        return margini + padding + altezza

    def _altezza_riga_testo(self, el, stringhe):
        """Una riga di testo dinamico come se non fosse gone."""
        return self._dimen(el.get(f"{AND}textSize")) * self.SCALA_TESTO * self.INTERLINEA

    def test_stima_altezza_in_vista(self):
        # La pagina principale sta in uno schermo senza scorrere (Excel voce 59): la
        # stima somma header, viste in vista nello scroll e barra fissa; la guida della
        # prima configurazione è gone (temporanea, fuori dal test). Il test non
        # sostituisce la prova sul Pixel 9a, ma fa fallire chi rimette opzioni in vista.
        stringhe = self._stringhe()
        scroll = self.by_id("scroll")
        colonna = scroll[0]
        contenuto = self.by_id("serviceAdvancedContent")
        in_vista = 0.0
        # A servizio attivo StatusPanel rende visibile checkTimesText (gone nel layout).
        in_vista += 2 + self._altezza_riga_testo(self.by_id("checkTimesText"), stringhe)
        for figlio in colonna:
            if figlio is contenuto:
                continue
            in_vista += self._altezza(figlio, stringhe)
        totale = (
            self._altezza(self.by_id("header"), stringhe)
            + in_vista
            + self._dimen(colonna.get(f"{AND}paddingBottom"))
            + self._altezza(self.by_id("bottomBar"), stringhe)
        )
        self.assertLess(totale, self.BUDGET_DP, f"stima {totale:.0f} dp")
        # Sanità: se il calcolo non contasse le viste il test passerebbe sempre.
        self.assertGreater(totale, 300, f"stima {totale:.0f} dp: il calcolo non conta le viste")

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
        self.assertEqual(strings["section_service_advanced"], "Avanzate")
        self.assertEqual(strings["section_expanded_cd"], "%1$s, sezione espansa")
        self.assertEqual(strings["section_collapsed_cd"], "%1$s, sezione compressa")
        for name in ("first_run_output_note_external", "first_run_output_note_speaker"):
            with self.subTest(stringa=name):
                self.assertIn("«Avvia la musica su»", strings[name])
                self.assertIn("«Avanzate»", strings[name])
                self.assertNotIn("Opzioni avanzate del servizio", strings[name])


class PolicyTest(unittest.TestCase):
    def setUp(self):
        self.policy = sorgente("SectionCollapsePolicy.kt")

    def test_policy_pura_senza_android(self):
        self.assertNotIn("import android", self.policy)
        self.assertNotIn("android.", self.policy)

    def test_enum_id_e_chiavi_stabili(self):
        for atteso in (
            "enum class CollapsibleSection(val id: String)",
            'ADVANCED("service_advanced")',
            '"section_expanded_service_advanced"',
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, self.policy)
        # Risveglio e Diagnostica non sono più sezioni: nessuna voce di enum, chiavi mai usate.
        for assente in ('COMPANION("companion")', 'DIAGNOSTICS("diagnostics")'):
            with self.subTest(assente=assente):
                self.assertNotIn(assente, self.policy)
        self.assertNotIn('-> "section_expanded_companion"', self.policy)
        self.assertNotIn('-> "section_expanded_diagnostics"', self.policy)

    def test_resolve_toggle_parsing_mappatura(self):
        for atteso in (
            "fun resolve(restored: Boolean?, saved: Boolean?): Boolean = restored ?: saved ?: false",
            "fun toggle(expanded: Boolean): Boolean = !expanded",
            "fun parseExpandedIds(ids: Collection<String?>?)",
            "mapNotNull { fromId(it) }",
            "fun sectionForFirstRunStep(step: FirstRunStep): CollapsibleSection?",
            "FirstRunStep.APP -> null",
            "FirstRunStep.PERMISSIONS -> CollapsibleSection.ADVANCED",
        ):
            with self.subTest(atteso=atteso):
                self.assertIn(atteso, self.policy)
        # Nessuna configurazione attiva apre la sezione da sola.
        self.assertNotIn("hasActiveConfig", self.policy)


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

    def test_nessuna_configurazione_attiva_apre_la_sezione(self):
        # Stato iniziale = ripristinato o salvato, altrimenti ripiegata (voce 59).
        self.assertNotIn("hasActiveSectionConfig", self.code)
        self.assertNotIn("hasActiveConfig", self.code)
        self.assertIn("SectionCollapsePolicy.resolve(", self.setup)
        resolve = self.setup[self.setup.index("SectionCollapsePolicy.resolve("):]
        resolve = resolve[: resolve.index(")")]
        self.assertNotIn("section =", resolve)  # due soli argomenti: restored e saved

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
            self.apply.index("hideKeyboard(it, views.toggle)"),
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
