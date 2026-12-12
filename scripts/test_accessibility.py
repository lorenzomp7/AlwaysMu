"""Controlli di accessibilità sui layout (Piano N° 62): python3 -m unittest discover -s scripts

Verifica senza telefono: bersagli tattili di almeno 48dp, etichette collegate ai campi,
niente troncamenti che rompano il testo grande, intestazioni TalkBack, regioni live e
annuncio di stato senza doppio annuncio enabled → stato stantio.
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
        for name in ("activity_main.xml", "item_permission.xml", "dialog_device_profile.xml"):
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
            ("intervalInput", 64),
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
            ("intervalLabel", "intervalInput"),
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
        # Il genitore (permText/deviceText) ha già la descrizione completa: i figli
        # non devono essere letti una seconda volta.
        for name, children in (
            ("item_permission.xml", ("permTitle", "permReason")),
            ("item_device.xml", ("deviceName", "deviceConnected", "deviceSummary")),
        ):
            root = layout(name)
            for child in children:
                with self.subTest(layout=name, id=child):
                    self.assertEqual(
                        by_id(root, child).get(f"{AND}importantForAccessibility"), "no"
                    )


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
            "mainTitle", "sectionApp", "sectionVolume", "devicesSectionTitle",
            "sectionCompanion", "permSectionTitle", "sectionService", "sectionDiag",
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
        ):
            with self.subTest(id=view_id):
                self.assertEqual(
                    by_id(layout(name), view_id).get(f"{AND}accessibilityLiveRegion"), "polite"
                )


class AnnuncioStatoTest(unittest.TestCase):
    """Niente doppio annuncio: pieno solo da KEY_STATUS, da KEY_ENABLED solo il titolo ritardato."""

    def setUp(self):
        self.code = MAIN_KT.read_text(encoding="utf-8")

    def test_listener_separa_status_ed_enabled(self):
        # La vecchia forma combinata annunciava a enabled lo stato ancora stantio.
        self.assertNotIn("KEY_STATUS || key == Prefs.KEY_ENABLED", self.code)
        self.assertNotIn("KEY_ENABLED || key == Prefs.KEY_STATUS", self.code)
        status = re.search(
            r"Prefs\.KEY_STATUS -> runOnUiThread \{(.*?)\n            \}", self.code, re.S
        )
        self.assertIsNotNone(status, "ramo KEY_STATUS non trovato nel listener")
        self.assertIn("cancelPendingEnabledAnnounce()", status.group(1))
        self.assertIn("refreshStatus(announceChange = true", status.group(1))
        enabled = re.search(
            r"Prefs\.KEY_ENABLED -> runOnUiThread \{(.*?)\n            \}", self.code, re.S
        )
        self.assertIsNotNone(enabled, "ramo KEY_ENABLED non trovato nel listener")
        self.assertIn("refreshStatus(announceChange = false)", enabled.group(1))
        self.assertIn("scheduleEnabledAnnounce()", enabled.group(1))
        self.assertNotIn("announceChange = true", enabled.group(1))

    def test_annuncio_enabled_solo_titolo_dopo_breve_attesa(self):
        schedule = re.search(
            r"private fun scheduleEnabledAnnounce\(\) \{(.*?)\n    \}", self.code, re.S
        )
        self.assertIsNotNone(schedule, "scheduleEnabledAnnounce non trovata")
        self.assertIn("StatusAnnounce.heading(", schedule.group(1))
        self.assertIn(
            "postDelayed(announce, StatusAnnounce.ENABLED_ANNOUNCE_DELAY_MS)", schedule.group(1)
        )
        announce = ANNOUNCE_KT.read_text(encoding="utf-8")
        delay = re.search(r"ENABLED_ANNOUNCE_DELAY_MS = (\d+)L", announce)
        self.assertIsNotNone(delay, "ENABLED_ANNOUNCE_DELAY_MS non trovata")
        self.assertTrue(300 <= int(delay.group(1)) <= 1500, delay.group(1))

    def test_annuncio_ritardato_cancellato_in_on_pause(self):
        on_pause = re.search(r"override fun onPause\(\) \{(.*?)\n    \}", self.code, re.S)
        self.assertIsNotNone(on_pause, "onPause non trovata")
        self.assertIn("cancelPendingEnabledAnnounce()", on_pause.group(1))


if __name__ == "__main__":
    unittest.main()
