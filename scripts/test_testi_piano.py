"""Testi richiesti alla lettera dalla colonna «Cosa fare» del Piano: python3 -m unittest discover -s scripts

16: «Fascia di silenzio fino alle HH:MM» (stato e riquadro rapido), «Fasce di silenzio» la sezione e
«Fascia di silenzio» la singola fascia in tutta l'interfaccia, mai «ore di silenzio»; 26: «Nessuna rete: riprendo
quando torna»; 24: «Per le cuffie X apro prima l'app: l'audio usciva come chiamata».
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
STRINGS = ROOT / "app" / "src" / "main" / "res" / "values" / "strings.xml"
EVENT_LOG = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app" / "EventLog.kt"


def testi() -> dict:
    root = ET.parse(STRINGS).getroot()
    return {el.get("name"): (el.text or "").replace("\\'", "'") for el in root.iter("string")}


class TestiPianoTest(unittest.TestCase):
    def setUp(self):
        self.t = testi()

    def test_16_fascia_di_silenzio(self):
        self.assertEqual(self.t["status_quiet_until"], "Fascia di silenzio fino alle %1$s")
        self.assertEqual(self.t["tile_subtitle_quiet_until"], "Fascia di silenzio fino alle %1$s")

    def test_16_nomi_uniformi(self):
        # Sezione al plurale, singola fascia al singolare.
        # Etichetta corta (Piano N° 61, docs/testi.md regola 1): la spiegazione è nel sottotitolo.
        self.assertEqual(self.t["quiet_hours"], "Fasce di silenzio")
        self.assertEqual(self.t["quiet_window_title"], "Fascia di silenzio")
        self.assertEqual(self.t["quiet_hours_saved"], "Fascia di silenzio salvata")
        self.assertEqual(self.t["device_ignore_quiet"], "Ignora le fasce di silenzio")
        # Il vecchio nome non compare in nessun testo dell'interfaccia né del registro.
        for nome, testo in self.t.items():
            self.assertNotIn("ore di silenzio", testo.lower(), nome)
        registro = EVENT_LOG.read_text(encoding="utf-8")
        self.assertNotIn("ore di silenzio", registro.lower())
        self.assertIn('"Fascia di silenzio: inizio, non avvio la musica"', registro)

    def test_26_nessuna_rete(self):
        self.assertEqual(self.t["status_no_network"], "Nessuna rete: riprendo quando torna")

    def test_24_per_le_cuffie(self):
        self.assertEqual(
            self.t["notif_open_first_text"],
            "Per le cuffie %1$s apro prima l'app: l'audio usciva come chiamata")


class Privacy24Test(unittest.TestCase):
    def test_nome_solo_nell_avviso_privato_e_nello_stato_live(self):
        servizio = (ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"
                    / "MusicWatchdogService.kt").read_text(encoding="utf-8")
        inizio = servizio.index("private fun notifyOpenFirstLearned(")
        avviso = servizio[inizio:servizio.index("manager.notify(OPEN_FIRST_NOTIFICATION_ID", inizio)]
        self.assertIn(".setVisibility(NotificationCompat.VISIBILITY_PRIVATE)", avviso)
        self.assertIn(".setPublicVersion(publicVersion)", avviso)
        self.assertIn("getString(R.string.notif_open_first_text, kind)", avviso)
        self.assertIn("persisted = getString(R.string.status_started_learned, app.label, kind)", servizio)


if __name__ == "__main__":
    unittest.main()
