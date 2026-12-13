"""Testi richiesti alla lettera dalla colonna «Cosa fare» del Piano: python3 -m unittest discover -s scripts

16: «Fascia di silenzio fino alle HH:MM» (stato e riquadro rapido); 26: «Nessuna rete: riprendo
quando torna»; 24: «Per le cuffie X apro prima l'app: l'audio usciva come chiamata».
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
STRINGS = ROOT / "app" / "src" / "main" / "res" / "values" / "strings.xml"


def testi() -> dict:
    root = ET.parse(STRINGS).getroot()
    return {el.get("name"): (el.text or "").replace("\\'", "'") for el in root.iter("string")}


class TestiPianoTest(unittest.TestCase):
    def setUp(self):
        self.t = testi()

    def test_16_fascia_di_silenzio(self):
        self.assertEqual(self.t["status_quiet_until"], "Fascia di silenzio fino alle %1$s")
        self.assertEqual(self.t["tile_subtitle_quiet_until"], "Fascia di silenzio fino alle %1$s")

    def test_26_nessuna_rete(self):
        self.assertEqual(self.t["status_no_network"], "Nessuna rete: riprendo quando torna")

    def test_24_per_le_cuffie(self):
        self.assertEqual(
            self.t["notif_open_first_text"],
            "Per le cuffie %1$s apro prima l'app: l'audio usciva come chiamata")


if __name__ == "__main__":
    unittest.main()
