"""Guardie sul residuo Piano N° 41: python3 -m unittest discover -s scripts

Messaggio d'errore letto solo dalla sessione dell'app scelta, sanificato e
troncato per lo stato live in memoria «<app>: <messaggio>» (generico
persistito e notifica «errore dell'app», guardie in test_free_text_status.py);
nel registro «Ultimi
comandi» solo la riga ERR con codice chiuso MSG|NONE, mai il testo libero
(il registro si copia e si condivide). Logica pura nei test JVM
SessionErrorPolicyTest/FreeTextPolicyTest; codice ERR e registro senza testo
libero in GuardieComportamentoTest; testi in test_manifest.py. Qui resta
solo il cablaggio nel controller e nel servizio, che non è una policy pura.
"""

import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
KT = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


class MessaggioTest(unittest.TestCase):
    def test_letto_solo_dal_controller_scelto(self):
        controller = sorgente("MusicController.kt")
        inizio = controller.index("fun selectedSessionErrorMessage")
        corpo = controller[inizio:controller.index("fun watchSession", inizio)]
        self.assertIn("firstOrNull { it.packageName == pkg }", corpo)
        self.assertIn("SessionErrorPolicy.messageFor(pkg, pkg, state.state, state.errorMessage)", corpo)
        # errorMessage si legge solo lì e dal callback della sessione seguita.
        self.assertEqual(controller.count(".errorMessage"), 3)

    def test_stato_con_messaggio_e_fallback(self):
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertIn("R.string.status_session_error_message, selectedApp.label, message, leftText", servizio)


class RegistroTest(unittest.TestCase):
    def test_riga_err_codice_chiuso_senza_testo_libero(self):
        servizio = sorgente("MusicWatchdogService.kt")
        inizio = servizio.index("private fun updateSessionError")
        corpo = servizio[inizio:servizio.index("private fun onSessionState", inizio)]
        self.assertIn("LogType.SESSION_ERROR", corpo)
        self.assertIn("detail = SessionErrorPolicy.logDetail(message)", corpo)
        self.assertIn("shouldLogEpisode(previous, sessionErrorSince)", corpo)
        # Il messaggio non entra mai in una chiamata log( del servizio.
        for riga in servizio.splitlines():
            if "log(" in riga:
                self.assertNotIn("sessionErrorMessage", riga)
                self.assertNotIn("errorMessage", riga)


if __name__ == "__main__":
    unittest.main()
