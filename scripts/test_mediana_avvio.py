"""Test di scripts/mediana_avvio.py: python3 -m unittest discover -s scripts"""

import json
import tempfile
import unittest
from pathlib import Path

import mediana_avvio as m


def bench(nome: str, **valori) -> dict:
    return {"name": nome, "metrics": {"timeToInitialDisplayMs": valori}}


def scrivi(cartella: Path, nome_file: str, *benchmarks: dict) -> None:
    cartella.mkdir(parents=True, exist_ok=True)
    (cartella / nome_file).write_text(json.dumps({"benchmarks": list(benchmarks)}), encoding="utf-8")


class MedianaTest(unittest.TestCase):
    def test_dispari_e_pari(self):
        self.assertEqual(m.mediana([300, 100, 200]), 200)
        self.assertEqual(m.mediana([100, 200, 300, 400]), 250)

    def test_json_con_median(self):
        dati = {"benchmarks": [bench("startupConProfilo", median=250.5, runs=[1, 2, 3])]}
        self.assertEqual(m.mediane(dati), {"startupConProfilo": 250.5})

    def test_senza_median_si_calcola_dalle_esecuzioni(self):
        dati = {"benchmarks": [bench("startupConProfilo", runs=[400.0, 100.0, 200.0, 300.0])]}
        self.assertEqual(m.mediane(dati), {"startupConProfilo": 250.0})

    def test_benchmark_senza_la_metrica_si_salta(self):
        dati = {"benchmarks": [{"name": "altro", "metrics": {"frameCount": {"median": 3}}},
                               {"name": "senzaMetriche"},
                               bench("startupConProfilo", median=10)]}
        self.assertEqual(m.mediane(dati), {"startupConProfilo": 10.0})


class RiepilogoTest(unittest.TestCase):
    def test_migliorato(self):
        testo, ok = m.riepilogo({"startupConProfilo": 300, "startupSenzaProfilo": 400},
                                {"startupConProfilo": 270, "startupSenzaProfilo": 405})
        self.assertTrue(ok)
        self.assertIn("| startupConProfilo | 300,0 | 270,0 | -30,0 (-10,0%) |", testo)
        self.assertIn("| startupSenzaProfilo | 400,0 | 405,0 | +5,0 (+1,2%) |", testo)
        self.assertIn("più basso", testo)
        self.assertNotIn("non più basso", testo)

    def test_non_migliorato(self):
        testo, ok = m.riepilogo({"startupConProfilo": 300}, {"startupConProfilo": 310})
        self.assertFalse(ok)
        self.assertIn("non più basso", testo)

    def test_dice_che_non_e_il_pixel(self):
        testo, _ = m.riepilogo({"startupConProfilo": 300}, {"startupConProfilo": 290})
        self.assertIn("non del Pixel", testo)
        self.assertIn("| Test | Prima (ms) | Dopo (ms) | Differenza |", testo)


class ChiaviMancantiTest(unittest.TestCase):
    def test_riga_saltata_se_manca_in_prima_o_dopo(self):
        prima = {"startupConProfilo": 300, "startupSenzaProfilo": 400}
        dopo = {"startupConProfilo": 270}
        testo, ok = m.riepilogo(prima, dopo)
        self.assertTrue(ok)
        self.assertIn("| startupConProfilo |", testo)
        self.assertNotIn("startupSenzaProfilo", testo)
        testo, _ = m.riepilogo(dopo, prima)
        self.assertNotIn("| startupSenzaProfilo |", testo)

    def test_leggi_cartella_legge_le_sottocartelle(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            scrivi(root / "a" / "b" / "c", "x-benchmarkData.json", bench("startupConProfilo", median=7))
            self.assertEqual(m.leggi_cartella(root), {"startupConProfilo": 7.0})


class MainTest(unittest.TestCase):
    def test_senza_dati_esce_con_2(self):
        with tempfile.TemporaryDirectory() as d:
            prima, dopo = Path(d) / "prima", Path(d) / "dopo"
            prima.mkdir(), dopo.mkdir()
            self.assertEqual(m.main(["--prima", str(prima), "--dopo", str(dopo)]), 2)

    def test_con_dati_esce_con_0_e_scrive_il_riepilogo(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            scrivi(root / "prima", "a-benchmarkData.json",
                   bench("startupConProfilo", median=300), bench("startupSenzaProfilo", median=400))
            scrivi(root / "dopo", "a-benchmarkData.json",
                   bench("startupConProfilo", median=270), bench("startupSenzaProfilo", median=405))
            out = root / "riepilogo.md"
            self.assertEqual(m.main(["--prima", str(root / "prima"), "--dopo", str(root / "dopo"),
                                     "--riepilogo", str(out)]), 0)
            self.assertIn("-30,0 (-10,0%)", out.read_text(encoding="utf-8"))

    def test_tempo_non_sceso_non_fa_fallire(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            scrivi(root / "prima", "x-benchmarkData.json", bench("startupConProfilo", median=300))
            scrivi(root / "dopo", "x-benchmarkData.json", bench("startupConProfilo", median=320))
            self.assertEqual(m.main(["--prima", str(root / "prima"), "--dopo", str(root / "dopo")]), 0)


if __name__ == "__main__":
    unittest.main()
