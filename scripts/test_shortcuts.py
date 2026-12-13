"""Guardie sulle scorciatoie del launcher (Piano N° 64): python3 -m unittest discover -s scripts

Scorciatoie statiche (res/xml/shortcuts.xml) verso MainActivity con le azioni
CHECK_NOW, PAUSE_1H e STOP; manifest, file xml e testi sono in test_manifest.py
(ScorciatoieTest). Qui solo il cablaggio che un test JVM non vede: MainActivity
gestisce l'azione in onCreate (solo alla prima creazione) e in onNewIntent con
ShortcutPolicy, BootReceiver ritira le vecchie scorciatoie dinamiche
all'aggiornamento, niente più trampolino né token. La regola (azioni, decide,
id ritirati) è nei test JVM ShortcutPolicyTest.
"""

import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(testo: str, firma: str) -> str:
    inizio = testo.index(firma)
    apertura = testo.index("{", inizio)
    livello = 0
    for i in range(apertura, len(testo)):
        if testo[i] == "{":
            livello += 1
        elif testo[i] == "}":
            livello -= 1
            if livello == 0:
                return testo[apertura + 1 : i]
    raise AssertionError(firma)


class MainActivityTest(unittest.TestCase):
    def setUp(self):
        self.main = sorgente("MainActivity.kt")

    def test_azione_in_on_create_e_on_new_intent(self):
        on_create = corpo(self.main, "override fun onCreate(savedInstanceState: Bundle?)")
        # Solo alla prima creazione (non a una rotazione): ritiro delle vecchie scorciatoie,
        # rete di sicurezza, poi l'azione.
        prima = on_create[on_create.index("if (savedInstanceState == null) {"):]
        self.assertLess(prima.index("LegacyShortcuts.retire(this)"), prima.index("handleShortcut(intent)"))
        self.assertEqual(on_create.count("LegacyShortcuts.retire(this)"), 1)
        self.assertEqual(on_create.count("handleShortcut(intent)"), 1)
        on_new = corpo(self.main, "override fun onNewIntent(intent: Intent)")
        self.assertIn("setIntent(intent)", on_new)
        self.assertIn("handleShortcut(intent)", on_new)

    def test_decisione_pura_e_azione_consumata(self):
        handle = corpo(self.main, "private fun handleShortcut(intent: Intent?)")
        self.assertIn("FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY", handle)
        self.assertIn("ShortcutPolicy.decide(", handle)
        self.assertIn("setupDone = prefs.firstRunSetupDone == true", handle)
        # A servizio fermo «Controlla ora» passa dall'avvio dell'interfaccia (permesso notifiche).
        self.assertIn("ShortcutEffect.START_SERVICE -> startServiceFromUi()", handle)
        # Avvio negato in primo piano: mai un crash.
        self.assertLess(handle.index("try {"), handle.index("when (decision.effect)"))
        self.assertIn("catch (_: IllegalStateException)", handle)
        self.assertLess(handle.index("intent.action = Intent.ACTION_MAIN"), handle.index("when (decision.effect)"))
        self.assertIn("MusicWatchdogService.ACTION_CHECK_NOW", handle)
        self.assertIn("MusicWatchdogService.ACTION_SNOOZE_60", handle)
        self.assertIn("MusicWatchdogService.stop(this)", handle)
        self.assertIn("reportShortcutUsed(decision.action.id)", handle)
        self.assertNotIn("Log.", handle)


class VecchieScorciatoieTest(unittest.TestCase):
    def test_niente_trampolino_ne_pubblicazione_dinamica(self):
        for nome in ("ShortcutActivity.kt", "ShortcutPublisher.kt"):
            self.assertFalse((KT / nome).exists(), nome)
        for path in KT.glob("*.kt"):
            testo = path.read_text(encoding="utf-8")
            self.assertNotIn("setDynamicShortcuts", testo, path.name)
            self.assertNotIn("SHORTCUT_TOKEN", testo, path.name)

    def test_ritiro_all_aggiornamento(self):
        boot = sorgente("BootReceiver.kt")
        self.assertIn("if (reason == StartReason.UPDATE) LegacyShortcuts.retire(context)", boot)
        legacy = sorgente("LegacyShortcuts.kt")
        self.assertIn("removeDynamicShortcuts(ShortcutPolicy.RETIRED_IDS)", legacy)
        self.assertIn("disableShortcuts(", legacy)
        self.assertIn("R.string.shortcut_disabled", legacy)
        self.assertIn('LEGACY_TOKENS_FILE = "alwaysmu_shortcuts"', legacy)
        self.assertIn("deleteSharedPreferences(LEGACY_TOKENS_FILE)", legacy)


if __name__ == "__main__":
    unittest.main()
