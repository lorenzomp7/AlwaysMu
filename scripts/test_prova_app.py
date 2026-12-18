"""Guardie sulla prova reale dei metodi (Piano N° 21, fase B): python3 -m unittest discover -s scripts

Il servizio di controllo resta in pausa durante la prova (TrialGate) e non scambia le
fermate della prova per pause dell'utente. Le decisioni sono nei test JVM MethodTrialPolicyTest.
"""

import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
KT = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


class ServizioInPausaTest(unittest.TestCase):
    def test_controllo_in_pausa_durante_la_prova(self):
        servizio = sorgente("MusicWatchdogService.kt")
        inizio = servizio.index("private fun runCheck()")
        testa = servizio[inizio:servizio.index("val quietState = quietAndSnoozeAlarms.observeQuietOnCheck()", inizio)]
        self.assertIn("if (TrialGate.holds(SystemClock.elapsedRealtime())) {", testa)
        self.assertIn("if (attemptInProgress) cancelAttempt()", testa)
        self.assertIn("R.string.status_trial_running", testa)
        # Nessuna pausa dell'utente riconosciuta dalle fermate della prova.
        self.assertGreaterEqual(servizio.count("TrialGate.holds(SystemClock.elapsedRealtime())"), 3)


if __name__ == "__main__":
    unittest.main()
