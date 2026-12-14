"""Guardie sulla playlist senza niente da riprendere (Piano N° 13): python3 -m unittest discover -s scripts

Verifica senza telefono: l'intent della playlist ha sempre setPackage (mai implicito senza
pacchetto) e l'URI ricontrollato da PlaylistUriPolicy; il registro scrive solo CMD «P» e i
codici chiusi P_FAILED/P_BLOCKED, mai l'URI. Le decisioni sono nei test JVM
EmptyResumePolicyTest.
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
KT = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(testo: str, inizio: str, fine: str) -> str:
    return testo[testo.index(inizio):testo.index(fine, testo.index(inizio))]


class IntentTest(unittest.TestCase):
    def test_set_package_obbligatorio_e_uri_ricontrollato(self):
        controller = sorgente("MusicController.kt")
        intent = corpo(controller, "private fun playlistIntent(", "/** Preflight della playlist")
        self.assertIn("if (pkg.isBlank()) return null", intent)
        self.assertIn("PlaylistUriPolicy.validate(uri) ?: return null", intent)
        self.assertIn(".setPackage(pkg)", intent)
        self.assertIn("Intent.FLAG_ACTIVITY_NEW_TASK", intent)
        apri = corpo(controller, "fun openPlaylist(", "private fun browserUrlIntent(")
        self.assertIn("startActivityWithBalOptIn(intent, REQ_PLAYLIST)", apri)
        self.assertIn("catch (_: Exception)", apri)
        self.assertIn("const val REQ_PLAYLIST = 13", controller)


class RicercaVuotaSessioneTest(unittest.TestCase):
    def test_completa_prima_la_sessione_poi_l_intent(self):
        # Piano N° 13: «nella versione completa transportControls.playFromSearch("", null)».
        controller = sorgente("MusicController.kt")
        sessione = corpo(controller, "fun playFromSearchViaSession(", "fun playFromSearch(pkg: String)")
        self.assertIn("transportControls.playFromSearch(PlayFromSearchPolicy.QUERY, null)", sessione)
        servizio = sorgente("MusicWatchdogService.kt")
        send = corpo(servizio, "private fun sendSearch(", "/**\n     * Apre l'app se il tetto")
        self.assertIn("action is EmptyResume.Search && BuildConfig.HAS_MEDIA_LISTENER &&", send)
        self.assertIn("PlayFromSearchPolicy.actionsSupportSearch(music.sessionActions(pkg))", send)
        # Niente «Q» se né la sessione né l'intent sono partiti.
        self.assertLess(send.index("PlayFromSearchPolicy.route("), send.index('log(LogType.COMMAND, pkg, "Q")'))
        self.assertIn("SearchRoute.NONE) return false", send)
        self.assertLess(send.index("music.playFromSearchViaSession(pkg)"), send.index("music.playFromSearch(pkg)"))


class RegistroTest(unittest.TestCase):
    def test_mai_l_uri_nel_registro(self):
        servizio = sorgente("MusicWatchdogService.kt")
        send = corpo(servizio, "private fun sendSearch(", "/**\n     * Apre l'app se il tetto")
        self.assertIn('log(LogType.COMMAND, pkg, "P")', send)
        for riga in send.splitlines():
            if "log(" in riga or "setStatus(" in riga:
                self.assertNotIn("uri", riga.lower().replace("status_opening_playlist", ""), riga)
        # Nessun'altra riga del servizio porta playlistUri nel registro o nello stato.
        for riga in servizio.splitlines():
            if re.search(r"\blog\(|setStatus\(", riga):
                self.assertNotIn("playlistUri", riga, riga)


if __name__ == "__main__":
    unittest.main()
