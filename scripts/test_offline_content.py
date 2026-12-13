"""Guardia sulla voce 26 lato servizio: python3 -m unittest discover -s scripts

L'interfaccia scrive la scelta per app «Ha contenuti scaricati» (offline_content_pkgs).
Il servizio deve leggerla con Prefs.hasOfflineContent(appKey) tramite la regola pura
NetworkPolicy.waitsForNetwork, e non deve più leggere la vecchia casella globale
networkAwareRetry (chiave network_aware_retry, ora ignorata). Il comportamento della
regola è nei test JVM NetworkPolicyTest.
"""

import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
KT = ROOT / "app" / "src" / "main" / "java" / "com" / "alwaysmu" / "app"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


class ServizioReteTest(unittest.TestCase):
    def test_servizio_legge_contenuti_scaricati_per_app(self):
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertNotIn("networkAwareRetry", servizio)
        # I tre punti: ricontrollo al ritorno della rete, cancello d'avvio, pagina scelta;
        # più il fallimento senza Internet in finishAttempt (attesa lunga, Piano N° 26).
        self.assertEqual(
            servizio.count("NetworkPolicy.waitsForNetwork(prefs.hasOfflineContent("), 4)
        self.assertIn("NetworkPolicy.isOfflineFailure(", servizio)
        # Attesa per la rete tolta a ogni ONLINE, dal callback e dal controllo (persistente).
        # Una sola transizione pura per callback, lettura iniziale e controllo (def + 3 usi).
        self.assertIn(
            "NetworkPolicy.onNetworkState(offlineSeenSinceOnline, lastNetworkState, state, "
            "backoff.offlineUntilMs > 0L)", servizio)
        self.assertEqual(servizio.count("onNetworkSeen("), 4)
        self.assertIn("onNetworkSeen(music.networkState())", servizio)
        self.assertIn("if (networkState != null) onNetworkSeen(networkState)", servizio)
        self.assertNotIn("clearOfflineWaitIfOnline(", servizio)
        self.assertNotIn("lastNetworkState = music.networkState()", servizio)
        self.assertNotIn("offlineBackoffArmed", servizio)
        # Al ritorno della rete solo l'attesa per la rete, mai tutto il backoff.
        self.assertIn("if (t.clear) saveRelaunchBackoff(RelaunchBackoff.onNetworkOnline(backoff))", servizio)

    def test_prefs_chiave_per_app_e_vecchia_casella_tolta(self):
        prefs = sorgente("Prefs.kt")
        self.assertIn('KEY_OFFLINE_CONTENT = "offline_content_pkgs"', prefs)
        self.assertIn("fun hasOfflineContent(appKey: String): Boolean", prefs)
        self.assertNotIn("var networkAwareRetry", prefs)
        policy = sorgente("NetworkPolicy.kt")
        self.assertIn(
            "fun waitsForNetwork(hasOfflineContent: Boolean): Boolean = !hasOfflineContent", policy)


if __name__ == "__main__":
    unittest.main()
