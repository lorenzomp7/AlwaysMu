"""Controlli di accessibilità sui layout (Piano N° 62): python3 -m unittest discover -s scripts

Verifica senza telefono: bersagli tattili di almeno 48dp, etichette collegate ai campi,
niente troncamenti che rompano il testo grande, intestazioni TalkBack, regioni live,
stato annunciato solo dalla regione live «polite» di statusText (una volta per
cambio, aggiornamento ritardato per i cambi col dettaglio vecchio), header fisso con stato e ultimo/prossimo controllo
sopra lo scroll e barra fissa in basso con Avvia/Ferma e «Controlla ora»
(Piano N° 55).
"""

import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
RES = ROOT / "app" / "src" / "main" / "res"
MAIN_KT = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app" / "MainActivity.kt"
ANNOUNCE_KT = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app" / "StatusAnnounce.kt"
AND = "{http://schemas.android.com/apk/res/android}"


def layout(name: str) -> ET.Element:
    return ET.parse(RES / "layout" / name).getroot()


def by_id(root: ET.Element, view_id: str) -> ET.Element:
    for el in root.iter():
        if el.get(f"{AND}id") in (f"@+id/{view_id}", f"@id/{view_id}"):
            return el
    raise AssertionError(f"id {view_id} non trovato nel layout")


def dp(value: str | None) -> float:
    assert value is not None and value.endswith("dp"), f"misura non in dp: {value!r}"
    return float(value[:-2])


class BersagliTattiliTest(unittest.TestCase):
    def test_ogni_button_almeno_48dp(self):
        for name in (
            "activity_main.xml", "item_permission.xml", "dialog_device_profile.xml",
            "activity_compatibility.xml", "item_quiet_window.xml", "activity_app_trial.xml",
            "activity_event_log.xml",
        ):
            for el in layout(name).iter("Button"):
                with self.subTest(layout=name, id=el.get(f"{AND}id")):
                    self.assertGreaterEqual(dp(el.get(f"{AND}minHeight")), 48)

    def test_seekbar_e_interruttore_dispositivo_almeno_48dp(self):
        seekbars = [
            (layout("activity_main.xml"), "volumeBar"),
            (layout("dialog_device_profile.xml"), "profVolume"),
            (layout("dialog_device_profile.xml"), "profMax"),
        ]
        for root, view_id in seekbars:
            with self.subTest(id=view_id):
                self.assertGreaterEqual(dp(by_id(root, view_id).get(f"{AND}minHeight")), 48)
        switch = by_id(layout("item_device.xml"), "deviceSwitch")
        self.assertGreaterEqual(dp(switch.get(f"{AND}minHeight")), 48)

    def test_chip_preset_almeno_48dp_nell_overlay(self):
        themes = ET.parse(RES / "values" / "themes.xml").getroot()
        overlay = next(
            s for s in themes.iter("style") if s.get("name") == "ThemeOverlay.AlwaysMu.IntervalChip"
        )
        chip_min = next(i for i in overlay.iter("item") if i.get("name") == "chipMinHeight")
        self.assertGreaterEqual(dp(chip_min.text), 48)

    def test_campi_numerici_alti_48dp_e_larghi_abbastanza(self):
        main = layout("activity_main.xml")
        for view_id, min_width in (
            ("autoPauseInput", 56),
            ("graceInput", 56),
        ):
            with self.subTest(id=view_id):
                el = by_id(main, view_id)
                self.assertGreaterEqual(dp(el.get(f"{AND}minHeight")), 48)
                self.assertGreaterEqual(dp(el.get(f"{AND}minWidth")), min_width)
        grace = by_id(layout("dialog_device_profile.xml"), "profGrace")
        self.assertGreaterEqual(dp(grace.get(f"{AND}minHeight")), 48)


class EtichetteTest(unittest.TestCase):
    def test_label_for_dei_campi_numerici(self):
        main = layout("activity_main.xml")
        for label, field in (
            ("autoPauseLabel", "autoPauseInput"),
            ("graceLabel", "graceInput"),
        ):
            with self.subTest(label=label):
                self.assertEqual(by_id(main, label).get(f"{AND}labelFor"), f"@+id/{field}")

    def test_volume_con_descrizione_senza_label_for_sulla_seekbar(self):
        main = layout("activity_main.xml")
        self.assertEqual(
            by_id(main, "volumeBar").get(f"{AND}contentDescription"), "@string/volume_cd"
        )
        self.assertIsNone(by_id(main, "volumeLabel").get(f"{AND}labelFor"))

    def test_figli_delle_righe_fuori_dall_albero_accessibile(self):
        # Il genitore (permRow/deviceText) ha già la descrizione completa: i figli
        # non devono essere letti una seconda volta.
        for name, children in (
            ("item_permission.xml", ("permTitle", "permReason")),
            ("item_device.xml", ("deviceName", "deviceConnected", "deviceSummary")),
            ("item_compatibility_row.xml", ("compatRowTitle", "compatRowDetail")),
        ):
            root = layout(name)
            for child in children:
                with self.subTest(layout=name, id=child):
                    self.assertEqual(
                        by_id(root, child).get(f"{AND}importantForAccessibility"), "no"
                    )


class FasceSilenzioTest(unittest.TestCase):
    """Piano N° 16: elenco di fasce con «Aggiungi fascia», «Modifica» ed «Elimina»;
    giorni come chip Lu…Do da 48dp con il nome intero del giorno per TalkBack."""

    def test_chip_dei_giorni(self):
        dialogo = layout("dialog_quiet_hours.xml")
        giorni = ("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        app = "{http://schemas.android.com/apk/res-auto}"
        for i, giorno in enumerate(giorni):
            with self.subTest(giorno=giorno):
                chip = by_id(dialogo, f"quietDay{i}")
                self.assertEqual(chip.tag, "com.google.android.material.chip.Chip")
                self.assertEqual(chip.get(f"{AND}contentDescription"), f"@string/quiet_day_{giorno}")
                self.assertEqual(chip.get(f"{AND}text"), f"@string/quiet_day_short_{giorno}")
                self.assertGreaterEqual(dp(chip.get(f"{app}chipMinHeight")), 48)

    def test_elenco_e_descrizioni(self):
        main = layout("activity_main.xml")
        by_id(main, "quietWindows")
        self.assertEqual(by_id(main, "quietHoursButton").get(f"{AND}text"), "@string/quiet_add")
        code = MAIN_KT.read_text(encoding="utf-8")
        self.assertIn("getString(R.string.quiet_window_edit_cd, summary)", code)
        self.assertIn("getString(R.string.quiet_window_delete_cd, summary)", code)
        self.assertIn("schedule.windows.size < QuietHoursPolicy.MAX_WINDOWS", code)
        dialogo = re.search(r"private fun showQuietHoursDialog\(index: Int\?\) \{(.*?)\n    \}", code, re.S)
        self.assertIsNotNone(dialogo, "showQuietHoursDialog non trovata")
        self.assertLess(dialogo.group(1).index("openDialogs += dialog"), dialogo.group(1).index("dialog.show()"))
        self.assertIn("dialog.setOnDismissListener { openDialogs.remove(it) }", dialogo.group(1))


class IntervalloTest(unittest.TestCase):
    """Piano N° 58: 5 chip più «Personalizza», contatore −/+ a passi, niente
    campo numerico, niente «Imposta» e niente Toast di conferma o d'errore."""

    def setUp(self):
        self.main = layout("activity_main.xml")
        # Sezione spostata in IntervalSection.kt (MainActivity la crea e la chiama).
        self.code = (MAIN_KT.parent / "IntervalSection.kt").read_text(encoding="utf-8")
        self.setup = self.code
        main = MAIN_KT.read_text(encoding="utf-8")
        self.assertIn("interval = IntervalSection(this, prefs) { restartIfRunning() }", main)
        self.assertIn("interval.setup(savedInstanceState)", main)
        self.assertNotIn("flushRestart", main)

    def test_niente_campo_ne_imposta(self):
        for view_id in ("intervalInput", "intervalButton"):
            with self.subTest(id=view_id):
                with self.assertRaises(AssertionError):
                    by_id(self.main, view_id)
        self.assertIsNone(by_id(self.main, "intervalLabel").get(f"{AND}labelFor"))
        for vietato in ("Toast", "interval_saved", "interval_invalid", "R.id.intervalInput"):
            with self.subTest(vietato=vietato):
                self.assertNotIn(vietato, self.setup)

    def test_contatore_con_valore_in_regione_live(self):
        stepper = by_id(self.main, "intervalStepper")
        self.assertEqual(stepper.get(f"{AND}visibility"), "gone")
        figli = [el.get(f"{AND}id") for el in stepper]
        self.assertEqual(
            figli, ["@+id/intervalMinus", "@+id/intervalValue", "@+id/intervalPlus"]
        )
        valore = by_id(self.main, "intervalValue")
        self.assertEqual(valore.get(f"{AND}accessibilityLiveRegion"), "polite")
        self.assertGreaterEqual(dp(valore.get(f"{AND}minHeight")), 48)
        for view_id in ("intervalMinus", "intervalPlus"):
            with self.subTest(id=view_id):
                self.assertGreaterEqual(dp(by_id(self.main, view_id).get(f"{AND}minWidth")), 48)

    def test_chip_da_interval_steps_e_passi(self):
        self.assertIn("IntervalSteps.PRESETS_SECONDS", self.setup)
        self.assertIn("R.string.interval_custom", self.setup)
        self.assertIn("IntervalSteps.prev(", self.setup)
        self.assertIn("IntervalSteps.next(", self.setup)
        # Excel: «Salvataggio immediato»: niente riavvio ritardato.
        self.assertIn("if (changed) restartIfRunning()", self.setup)
        for vecchio in ("scheduleRestart", "INTERVAL_RESTART_DELAY_MS", "postDelayed"):
            self.assertNotIn(vecchio, self.code)
        # Excel: «30 s · 1 min · 5 min · 15 min · 1 h».
        steps = (MAIN_KT.parent / "IntervalSteps.kt").read_text(encoding="utf-8")
        self.assertIn("val PRESETS_SECONDS = listOf(30, 60, 300, 900, 3600)", steps)


class ColonnaTest(unittest.TestCase):
    """Piano N° 66: colonna del contenuto al massimo 600dp in orizzontale (ContentColumnLayout,
    dimen content_max_width), senza uscire dalla finestra, su scroll, intestazione e barra."""

    TAG = "com.alwaysmu.app.ContentColumnLayout"

    def dimen(self, cartella: str) -> str:
        root = ET.parse(RES / cartella / "dimens.xml").getroot()
        return next(d.text for d in root.iter("dimen") if d.get("name") == "content_max_width")

    def test_larghezze_per_orientamento(self):
        self.assertEqual(self.dimen("values"), "0dp")
        self.assertEqual(self.dimen("values-land"), "600dp")
        # Né values-w720dp-land né values-land/themes.xml: il limite è dimen + ContentColumnLayout,
        # che non esce mai dalla finestra (schermo diviso, telefoni compatti).
        self.assertFalse((RES / "values-w720dp-land").exists())
        self.assertFalse((RES / "values-land" / "themes.xml").exists())
        root = ET.parse(RES / "values" / "themes.xml").getroot()
        style = next(s for s in root.iter("style") if s.get("name") == "ContentColumn")
        items = {i.get("name"): i.text for i in style.iter("item")}
        self.assertEqual(items["android:layout_width"], "match_parent")
        self.assertEqual(items["android:layout_gravity"], "center_horizontal")

    def test_applicata_senza_larghezza_propria(self):
        for nome in (
            "activity_main.xml", "activity_devices.xml", "activity_first_run.xml",
            "activity_event_log.xml", "activity_compatibility.xml", "activity_app_trial.xml",
        ):
            colonne = [
                el for el in layout(nome).iter() if el.get("style") == "@style/ContentColumn"
            ]
            self.assertGreaterEqual(len(colonne), 2, nome)
            for el in colonne:
                with self.subTest(layout=nome, tag=el.tag):
                    self.assertEqual(el.tag, self.TAG)
                    self.assertIsNone(el.get(f"{AND}layout_width"))
        main = layout("activity_main.xml")
        for nome, el in (
            ("header", by_id(main, "header")),
            ("scroll", list(by_id(main, "scroll"))[0]),
            ("bottomBar", by_id(main, "bottomBar")),
        ):
            with self.subTest(view=nome):
                self.assertEqual(el.tag, self.TAG)


class TestoGrandeTest(unittest.TestCase):
    def test_niente_max_lines_ne_ellipsize(self):
        for path in sorted((RES / "layout").glob("*.xml")):
            for el in ET.parse(path).getroot().iter():
                for attr in ("maxLines", "ellipsize"):
                    with self.subTest(layout=path.name, attr=attr):
                        self.assertIsNone(el.get(f"{AND}{attr}"))

    def test_text_size_mai_in_dp(self):
        paths = sorted((RES / "layout").glob("*.xml")) + sorted((RES / "values").glob("*.xml"))
        for path in paths:
            for el in ET.parse(path).getroot().iter():
                size = el.get(f"{AND}textSize")
                if size is not None:
                    with self.subTest(file=path.name, textSize=size):
                        self.assertFalse(size.endswith("dp"), size)
                if el.tag == "item" and el.get("name") == "android:textSize":
                    with self.subTest(file=path.name, textSize=el.text):
                        self.assertFalse((el.text or "").endswith("dp"), el.text)
                if el.tag == "dimen" and "text_size" in (el.get("name") or ""):
                    with self.subTest(file=path.name, dimen=el.get("name")):
                        self.assertTrue((el.text or "").endswith("sp"), el.text)


class IntestazioniERegioniLiveTest(unittest.TestCase):
    def test_id_intestazioni_e_setup_in_main(self):
        main = layout("activity_main.xml")
        heading_ids = (
            "mainTitle", "sectionApp", "sectionVolume",
            "devicesSectionTitle", "sectionCompanion", "permSectionTitle",
            "sectionService", "sectionServiceAdvanced", "sectionDiag",
        )
        for view_id in heading_ids:
            by_id(main, view_id)  # solleva se manca
        code = MAIN_KT.read_text(encoding="utf-8")
        setup = re.search(r"private fun setupHeadings\(\) \{(.*?)\n    \}", code, re.S)
        self.assertIsNotNone(setup, "setupHeadings non trovata in MainActivity")
        for view_id in heading_ids:
            with self.subTest(id=view_id):
                self.assertIn(f"R.id.{view_id}", setup.group(1))
        self.assertIn("setAccessibilityHeading", setup.group(1))

    def test_giorni_ore_di_silenzio_intestazione(self):
        by_id(layout("dialog_quiet_hours.xml"), "quietDaysLabel")
        code = MAIN_KT.read_text(encoding="utf-8")
        self.assertIn("setAccessibilityHeading(view.findViewById(R.id.quietDaysLabel), true)", code)

    def test_regioni_live_polite(self):
        for name, view_id in (
            ("dialog_quiet_hours.xml", "quietInvalidNote"),
            ("dialog_device_profile.xml", "profAskNoNotif"),
            ("activity_compatibility.xml", "compatSynthesis"),
        ):
            with self.subTest(id=view_id):
                self.assertEqual(
                    by_id(layout(name), view_id).get(f"{AND}accessibilityLiveRegion"), "polite"
                )


class HeaderFissoTest(unittest.TestCase):
    """Piano N° 55: titolo, stato e ultimo/prossimo controllo fissi in alto;
    Avvia/Ferma e «Controlla ora» nella barra fissa in basso; il resto scorre."""

    def setUp(self):
        self.root = layout("activity_main.xml")
        self.elements = list(self.root.iter())
        self.order = {id(el): index for index, el in enumerate(self.elements)}
        self.parents = {child: parent for parent in self.elements for child in parent}

    def ancestors(self, el: ET.Element) -> list[ET.Element]:
        result = []
        while el in self.parents:
            el = self.parents[el]
            result.append(el)
        return result

    def test_stato_nell_header_fuori_dallo_scroll(self):
        header = by_id(self.root, "header")
        scroll = by_id(self.root, "scroll")
        for view_id in ("statusText", "statusIcon", "checkTimesText"):
            with self.subTest(id=view_id):
                ancestors = self.ancestors(by_id(self.root, view_id))
                self.assertIn(header, ancestors)
                self.assertNotIn(scroll, ancestors)

    def test_icona_di_stato_sempre_presente(self):
        # Piano N° 55: «In alto un riquadro di stato: icona, «Attivo · …», ultimo e
        # prossimo controllo».
        icona = by_id(self.root, "statusIcon")
        self.assertIsNone(icona.get(f"{AND}visibility"))
        self.assertEqual(icona.get(f"{AND}src"), "@drawable/ic_status_stopped")
        self.assertEqual(icona.get(f"{AND}contentDescription"), "@string/status_icon_stopped_cd")
        for nome in ("ic_status_active", "ic_status_stopped"):
            with self.subTest(drawable=nome):
                self.assertTrue((RES / "drawable" / f"{nome}.xml").exists())
        panel = (MAIN_KT.parent / "StatusPanel.kt").read_text(encoding="utf-8")
        self.assertIn("StatusIconPolicy.icon(", panel)
        # Testo come nell'Excel: «Attivo · Spotify in riproduzione».
        strings = ET.parse(RES / "values" / "strings.xml").getroot()
        values = {e.get("name"): e.text for e in strings.iter("string")}
        self.assertEqual(values["status_playing_app"], "%1$s in riproduzione")
        self.assertEqual(values["check_times_last"], "Ultimo controllo %1$s fa")
        code = MAIN_KT.read_text(encoding="utf-8")
        controls = re.search(r"private fun refreshControls\(\) \{(.*?)\n    \}", code, re.S)
        self.assertIn("statusPanel.refreshIcon()", controls.group(1))

    def test_toggle_e_controlla_ora_nella_barra_fissa(self):
        bar = by_id(self.root, "bottomBar")
        self.assertIs(list(self.root)[-1], bar, "bottomBar deve essere l'ultimo figlio della radice")
        for view_id in ("toggleButton", "checkNowButton"):
            with self.subTest(id=view_id):
                ancestors = self.ancestors(by_id(self.root, view_id))
                self.assertIn(bar, ancestors)
                self.assertNotIn(by_id(self.root, "scroll"), ancestors)
                self.assertNotIn(by_id(self.root, "header"), ancestors)

    def test_ordine_titolo_stato_scroll_barra(self):
        positions = [
            self.order[id(by_id(self.root, view_id))]
            for view_id in (
                "mainTitle", "statusText", "checkTimesText", "scroll",
                "bottomBar", "toggleButton", "checkNowButton",
            )
        ]
        self.assertEqual(positions, sorted(positions))
        self.assertEqual(len(set(positions)), len(positions))

    def test_intro_in_cima_allo_scroll_e_controlla_ora_fuori_da_servizio(self):
        scroll = by_id(self.root, "scroll")
        intros = [el for el in self.elements if el.get(f"{AND}text") == "@string/intro"]
        self.assertEqual(len(intros), 1)
        intro = intros[0]
        self.assertIn(scroll, self.ancestors(intro))
        # Piano N° 59 (D-3): il testo introduttivo è il primo elemento di «Avanzate»,
        # prima del suo primo sottotitolo.
        self.assertIn(by_id(self.root, "serviceAdvancedContent"), self.ancestors(intro))
        self.assertLess(
            self.order[id(intro)], self.order[id(by_id(self.root, "sectionService"))]
        )
        check_now = by_id(self.root, "checkNowButton")
        self.assertNotIn(scroll, self.ancestors(check_now))

    def test_controlla_ora_non_riaccende_il_servizio(self):
        code = MAIN_KT.read_text(encoding="utf-8")
        self.assertIn(
            "findViewById<Button>(R.id.checkNowButton).setOnClickListener { restartIfRunning() }", code
        )
        refresh = re.search(r"private fun refreshControls\(.*?\n    \}", code, re.S)
        self.assertIn("findViewById<Button>(R.id.checkNowButton).isEnabled = prefs.enabled", refresh.group(0))

    def test_insets_sulla_radice_e_scroll_senza_padding(self):
        code = MAIN_KT.read_text(encoding="utf-8")
        insets = re.search(r"private fun applyInsets\(\) \{(.*?)\n    \}", code, re.S)
        self.assertIsNotNone(insets, "applyInsets non trovata")
        self.assertIn(
            "v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))",
            insets.group(1),
        )
        self.assertIn("findViewById<View>(R.id.scroll).setPadding(0, 0, 0, 0)", insets.group(1))

    def test_orari_controllo_ascoltati_solo_in_primo_piano(self):
        main = MAIN_KT.read_text(encoding="utf-8")
        on_resume = re.search(r"override fun onResume\(\) \{(.*?)\n    \}", main, re.S)
        on_pause = re.search(r"override fun onPause\(\) \{(.*?)\n    \}", main, re.S)
        self.assertIn("statusPanel.onResume()", on_resume.group(1))
        self.assertIn("statusPanel.onPause()", on_pause.group(1))
        # Riga ultimo/prossimo controllo spostata in StatusPanel.kt.
        code = (MAIN_KT.parent / "StatusPanel.kt").read_text(encoding="utf-8")
        resume = re.search(r"fun onResume\(\) \{(.*?)\n    \}", code, re.S)
        pause = re.search(r"fun onPause\(\) \{(.*?)\n    \}", code, re.S)
        self.assertIn("CheckSchedule.addListener(checkScheduleListener)", resume.group(1))
        self.assertIn("updateCheckTimesTicker()", resume.group(1))
        self.assertIn("CheckSchedule.removeListener(checkScheduleListener)", pause.group(1))
        self.assertIn("checkTimesText.removeCallbacks(checkTimesTicker)", pause.group(1))
        ticker = re.search(r"fun updateCheckTimesTicker\(\) \{(.*?)\n    \}", code, re.S)
        self.assertIsNotNone(ticker, "updateCheckTimesTicker non trovata")
        self.assertIn("if (isForeground() && prefs.enabled)", ticker.group(1))
        # Ascoltatori chiamati dal servizio: sempre view.post, mai runOnUiThread
        # (che sul thread principale esegue subito, dentro la chiamata del servizio).
        for nome, sorgente in (("checkScheduleListener", code), ("attemptNoticeListener", main)):
            with self.subTest(listener=nome):
                corpo = re.search(rf"private val {nome}.*?\n    \}}\n", sorgente, re.S)
                self.assertIsNotNone(corpo, nome)
                self.assertIn(".post {", corpo.group(0))
                self.assertNotIn("runOnUiThread", corpo.group(0))
        self.assertIn("CheckTimesPolicy.describe(", code)
        times = by_id(self.root, "checkTimesText")
        self.assertIsNone(times.get(f"{AND}accessibilityLiveRegion"))
        self.assertEqual(times.get(f"{AND}visibility"), "gone")

    def test_id_unici(self):
        ids = [
            el.get(f"{AND}id").removeprefix("@+id/").removeprefix("@id/")
            for el in self.elements
            if el.get(f"{AND}id") is not None
        ]
        duplicates = sorted({view_id for view_id in ids if ids.count(view_id) > 1})
        self.assertEqual(duplicates, [])

    def test_pulsanti_della_barra_a_peso_uguale_almeno_48dp(self):
        for view_id in ("toggleButton", "checkNowButton"):
            with self.subTest(id=view_id):
                button = by_id(self.root, view_id)
                self.assertEqual(button.get(f"{AND}layout_width"), "0dp")
                self.assertEqual(button.get(f"{AND}layout_weight"), "1")
                self.assertGreaterEqual(dp(button.get(f"{AND}minHeight")), 48)
        self.assertEqual(
            by_id(self.root, "checkNowButton").get("style"),
            "@style/Widget.Material3.Button.OutlinedButton",
        )
        self.assertIsNone(by_id(self.root, "toggleButton").get("style"))

    def test_status_regione_live_polite_senza_troncamento_ne_intestazione(self):
        # Piano N° 62: «statusText con accessibilityLiveRegion="polite"».
        status = by_id(self.root, "statusText")
        self.assertEqual(status.get(f"{AND}accessibilityLiveRegion"), "polite")
        self.assertEqual(status.get(f"{AND}textSize"), "14sp")
        self.assertEqual(dp(status.get(f"{AND}layout_marginTop")), 8)
        for attr in ("maxLines", "ellipsize"):
            with self.subTest(attr=attr):
                self.assertIsNone(status.get(f"{AND}{attr}"))
        code = MAIN_KT.read_text(encoding="utf-8")
        setup = re.search(r"private fun setupHeadings\(\) \{(.*?)\n    \}", code, re.S)
        self.assertIsNotNone(setup, "setupHeadings non trovata in MainActivity")
        self.assertNotIn("R.id.statusText", setup.group(1))


class AnnuncioStatoTest(unittest.TestCase):
    """Piano N° 62: lo stato lo annuncia solo la regione live di statusText, una volta
    per cambio: niente announceForAccessibility per lo stato, testo riscritto solo se
    cambia (senza orario), aggiornamento ritardato per i cambi col dettaglio vecchio."""

    def setUp(self):
        self.code = MAIN_KT.read_text(encoding="utf-8")

    def corpo(self, firma: str) -> str:
        m = re.search(re.escape(firma) + r".*?\n    \}\n", self.code, re.S)
        self.assertIsNotNone(m, firma)
        return m.group(0)

    def test_nessun_annuncio_manuale_dello_stato(self):
        self.assertNotIn("statusText.announceForAccessibility", self.code)
        for vecchio in (
            "scheduleEnabledAnnounce", "cancelPendingEnabledAnnounce",
            "enabledChangeFromToggle", "lastShownStatus",
        ):
            with self.subTest(vecchio=vecchio):
                self.assertNotIn(vecchio, self.code)
        self.assertNotIn("announceAfterEnabledChange", ANNOUNCE_KT.read_text(encoding="utf-8"))

    def test_testo_riscritto_solo_se_cambia_senza_orario(self):
        refresh = self.corpo("private fun refreshStatus()")
        self.assertIn("cancelPendingStatusRefresh()", refresh)
        self.assertIn("StatusAnnounce.cleaned(", refresh)
        self.assertIn("if (statusText.text.toString() != shown) statusText.text = shown", refresh)

    def test_listener_stato_subito_enabled_ritardato(self):
        status = re.search(r"Prefs\.KEY_STATUS -> runOnUiThread \{ refreshStatus\(\) \}", self.code)
        self.assertIsNotNone(status, "ramo KEY_STATUS non trovato")
        enabled = re.search(
            r"Prefs\.KEY_ENABLED -> runOnUiThread \{(.*?)\n            \}", self.code, re.S
        )
        self.assertIsNotNone(enabled, "ramo KEY_ENABLED non trovato")
        self.assertIn("refreshControls()", enabled.group(1))
        self.assertIn("scheduleStatusRefresh()", enabled.group(1))
        self.assertNotIn("refreshStatus()", enabled.group(1))
        schedule = self.corpo("private fun scheduleStatusRefresh()")
        self.assertIn(
            "statusText.postDelayed(refresh, StatusAnnounce.ENABLED_ANNOUNCE_DELAY_MS)", schedule
        )
        announce = ANNOUNCE_KT.read_text(encoding="utf-8")
        delay = re.search(r"ENABLED_ANNOUNCE_DELAY_MS = (\d+)L", announce)
        self.assertIsNotNone(delay, "ENABLED_ANNOUNCE_DELAY_MS non trovata")
        self.assertTrue(300 <= int(delay.group(1)) <= 1500, delay.group(1))

    def test_listener_live_nuovo_subito_azzerato_ritardato(self):
        listener = self.corpo("private val liveStatusListener")
        self.assertIn("StatusAnnounce.shouldAnnounceLiveChange(LiveStatus.current())", listener)
        ramo_live, ramo_azzerato = listener.split("} else {", 1)
        self.assertIn("refreshStatus()", ramo_live)
        self.assertIn("scheduleStatusRefresh()", ramo_azzerato)
        self.assertNotIn("refreshStatus()", ramo_azzerato)

    def test_tocco_senza_annuncio_proprio(self):
        toggle = self.code[self.code.index("toggleButton.setOnClickListener {"):]
        toggle = toggle[:toggle.index("refreshControls()") + len("refreshControls()")]
        self.assertNotIn("announceForAccessibility", toggle)
        self.assertNotIn("refreshStatus()", toggle)

    def test_state_description_sul_pulsante_principale(self):
        # Piano N° 62: «attivo»/«fermo» come stato del pulsante, aggiornato
        # insieme al testo del pulsante in refreshControls.
        refresh = self.corpo("private fun refreshControls()")
        self.assertIn("ViewCompat.setStateDescription(", refresh)
        self.assertIn("toggleButton", refresh)
        self.assertIn("R.string.state_active", refresh)
        self.assertIn("R.string.state_stopped", refresh)
        strings = ET.parse(RES / "values" / "strings.xml").getroot()
        values = {s.get("name"): s.text for s in strings.iter("string")}
        self.assertEqual(values["state_active"], "attivo")
        self.assertEqual(values["state_stopped"], "fermo")

    def test_righe_permessi_concesso_da_concedere(self):
        strings = ET.parse(RES / "values" / "strings.xml").getroot()
        values = {s.get("name"): s.text for s in strings.iter("string")}
        self.assertEqual(values["perm_state_done"], "concesso")
        self.assertEqual(values["perm_state_todo"], "da concedere")
        self.assertTrue(values["perm_state_optional"].startswith("da concedere"))
        panel = (MAIN_KT.parent / "PermissionPanel.kt").read_text(encoding="utf-8")
        self.assertIn("R.string.perm_row_cd, title, stateLabel", panel)

    def test_aggiornamento_ritardato_cancellato_in_on_pause(self):
        on_pause = re.search(r"override fun onPause\(\) \{(.*?)\n    \}", self.code, re.S)
        self.assertIsNotNone(on_pause, "onPause non trovata")
        self.assertIn("cancelPendingStatusRefresh()", on_pause.group(1))


if __name__ == "__main__":
    unittest.main()
