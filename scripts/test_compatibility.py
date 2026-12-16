"""Guardie sul Piano N° 21 Fase A: python3 -m unittest discover -s scripts

Controllo di compatibilità in sola lettura («Prova questa app»): nessun
comando, nessuna apertura, nessuna prova attiva; sessione solo nella
completa con accesso, notifiche guardate solo nella completa con accesso e
opt-in per app acceso, standard senza accesso; tabella persistita solo con
pacchetti e codici in `alwaysmu_diag`, azzerata con la diagnostica; manifest
senza permessi o query nuovi e Activity non esportata. Logica pura nei test
JVM CompatibilityPolicyTest (anche codec, intestazione AMCOMP1, tetto) e
GuardieComportamentoTest (riga U, Brave); manifest, backup, layout e testi
in test_manifest.py. Qui restano la sola lettura dell'Activity e del
controller, Prefs e MainActivity (cablaggio senza policy pura) e le guardie
su docs/compatibilita.md e README.it.md.
"""

import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
RES = MAIN / "res"
AND = "{http://schemas.android.com/apk/res/android}"


def sorgente(name: str) -> str:
    return (KT / name).read_text(encoding="utf-8")


def corpo(source: str, firma: str) -> str:
    """Corpo della funzione con quella firma, con conteggio delle graffe."""
    inizio = source.index(firma)
    apertura = source.index("{", inizio)
    profondita = 0
    for i in range(apertura, len(source)):
        if source[i] == "{":
            profondita += 1
        elif source[i] == "}":
            profondita -= 1
            if profondita == 0:
                return source[apertura + 1 : i]
    raise AssertionError(f"corpo non chiuso per {firma!r}")


def layout(name: str) -> ET.Element:
    return ET.parse(RES / "layout" / name).getroot()


def by_id(root: ET.Element, view_id: str) -> ET.Element:
    for el in root.iter():
        if el.get(f"{AND}id") in (f"@+id/{view_id}", f"@id/{view_id}"):
            return el
    raise AssertionError(f"id {view_id} non trovato nel layout")


def stringhe() -> dict:
    root = ET.parse(RES / "values" / "strings.xml").getroot()
    return {el.get("name"): (el.text or "") for el in root.iter("string")}


class SolaLetturaTest(unittest.TestCase):
    def setUp(self):
        self.activity = sorgente("CompatibilityActivity.kt")
        self.controller = sorgente("MusicController.kt")
        self.probe = corpo(self.controller, "fun compatibilityProbe(")

    def test_activity_senza_comandi_aperture_o_permessi(self):
        for vietato in (
            "sendPlay", "playVia", "PendingIntent", ".send()",
            "MediaBrowser", "dispatchMediaButtonEvent", "requestPermission",
            "selectedApp =", "setPlayFromSearch", "setNotificationPlay",
            "methodStatsRaw", "eventLogRaw",
        ):
            self.assertNotIn(vietato, self.activity, vietato)
        # Unica attività aperta da qui: la prova reale (Piano N° 21, fase B), che fa tutto a parte.
        self.assertEqual(1, self.activity.count("startActivity("))
        self.assertIn("startActivity(AppTrialActivity.intent(this, pkg, targetLabel))", self.activity)

    def test_probe_senza_comandi_aperture_o_collegamenti(self):
        for vietato in (
            "sendPlay", "playVia", "startActivity", "PendingIntent", ".send()",
            "MediaBrowser(", ".connect()", "dispatchMediaButtonEvent",
            "KeyEvent", "PLAY_PAUSE", "launchApp", "playFromSearch(",
            "Prefs", "selectedApp",
        ):
            self.assertNotIn(vietato, self.probe, vietato)
        # Evidenze dichiarate riusate dal Piano N° 42, sola lettura.
        self.assertIn("commandableEvidence()", self.probe)
        self.assertIn("pkg in evidence.browser", self.probe)
        self.assertIn("pkg in evidence.mediaButton", self.probe)
        self.assertIn("pkg in evidence.playFromSearch", self.probe)
        self.assertIn("getLaunchIntentForPackage(pkg)", self.probe)
        self.assertIn("canLaunchFromBackground()", self.probe)

    def test_sessione_solo_completa_con_accesso(self):
        self.assertIn("if (completa && notificationAccess)", self.probe)
        self.assertIn("sessionSnapshots().filter { it.pkg == pkg }", self.probe)
        # Nella standard nessun accesso alle notifiche dal probe.
        self.assertIn("val notificationAccess = completa && hasNotificationAccess()", self.probe)
        self.assertIn(
            "notificationAccess = if (completa) notificationAccess else null", self.probe
        )

    def test_notifiche_solo_completa_e_accesso_senza_opzione(self):
        # Piano N° 12: nessuna opzione per app, il probe guarda le notifiche con l'accesso.
        guardia = "if (completa && notificationAccess)"
        self.assertEqual(2, self.probe.count(guardia))
        self.assertLess(self.probe.rindex(guardia), self.probe.index("mappedNotifications(pkg)"))
        self.assertNotIn("optInNotifica", self.probe)
        self.assertNotIn("notificationOptIn", self.probe)
        self.assertIn("NotificationPlayPolicy.pickActionIndex", self.probe)
        # Una sola ispezione delle notifiche nel probe.
        self.assertEqual(1, self.probe.count("mappedNotifications("))

    def test_bersaglio_congelato_e_predefinita_fresca(self):
        freeze = corpo(self.activity, "private fun freezeTarget(")
        self.assertIn("music.defaultMusicAppResolution()", freeze)
        self.assertIn("resolution.decision.packageName", freeze)
        self.assertIn("resolution.decision.fallback", freeze)
        self.assertIn("savedInstanceState", freeze)
        # Non risolta/self/selettore: controllo disabilitato, nessuna persistenza.
        render = corpo(self.activity, "private fun renderTarget(")
        self.assertIn("checkButton.isEnabled = false", render)
        self.assertIn("compat_unresolved_none", render)
        self.assertIn("compat_unresolved_self", render)
        self.assertIn("compat_unresolved_chooser", render)
        # Mai la chiave speciale come pacchetto.
        self.assertIn("DefaultMusicAppPolicy.isDefaultKey(targetPackage)", freeze)

    def test_controllo_fuori_thread_ui_pulsante_disabilitato_scarto(self):
        run = corpo(self.activity, "private fun runCheck()")
        self.assertIn("executor.execute", run)
        self.assertIn("checkButton.isEnabled = false", run)
        self.assertIn("music.compatibilityProbe(pkg, optInRicercaVuota, urlPaginaScelta)", run)
        self.assertIn("if (!destroyed)", run)
        self.assertIn("if (destroyed || isFinishing) return@runOnUiThread", run)
        # Persistenza solo dopo controllo esplicito riuscito, solo codici.
        self.assertIn("CompatibilityChecksCodec.put(existing, check)", run)
        self.assertIn("prefs.compatChecksRaw = CompatibilityChecksCodec.write(updated)", run)
        self.assertIn("checkButton.requestFocus()", run)
        self.assertNotIn("AlertDialog", self.activity)

    def test_tabella_sola_lettura_non_cambia_app(self):
        render = corpo(self.activity, "private fun renderTable(")
        self.assertNotIn("setOnClickListener", render)
        self.assertIn("sortedForTable", render)
        self.assertIn("isVersionChanged", render)
        self.assertIn("compat_table_stale", render)
        # Leggere la tabella non la riscrive mai.
        table_data = corpo(self.activity, "private fun tableData()")
        self.assertNotIn("compatChecksRaw =", table_data)


class PersistenzaTest(unittest.TestCase):
    def test_chiave_nel_file_diag_e_clear_diagnostics(self):
        prefs = sorgente("Prefs.kt")
        self.assertIn('KEY_COMPAT_CHECKS = "compat_checks"', prefs)
        self.assertIn('DIAG_NAME = "alwaysmu_diag"', prefs)
        getter = corpo(prefs, "var compatChecksRaw")
        self.assertIn("diag.getString(KEY_COMPAT_CHECKS, null)", getter)
        clear = prefs[prefs.index("fun clearDiagnostics("):prefs.index("companion object")]
        self.assertIn(".remove(KEY_COMPAT_CHECKS)", clear)
        self.assertIn(".remove(KEY_METHOD_STATS)", clear)


class UiTest(unittest.TestCase):
    def test_pulsante_in_app_musicale_apre_la_schermata(self):
        main_kt = sorgente("MainActivity.kt")
        self.assertIn("Intent(this, CompatibilityActivity::class.java)", main_kt)

    def test_intestazioni_della_schermata(self):
        activity = sorgente("CompatibilityActivity.kt")
        headings = corpo(activity, "private fun setupHeadings()")
        for view_id in (
            "compatTitle", "compatSynthesisHeading", "compatMethodsHeading",
            "compatPermissionsHeading", "compatNowHeading", "compatTableHeading",
        ):
            self.assertIn(f"R.id.{view_id}", headings)
        self.assertIn("setAccessibilityHeading", headings)

    def test_riga_descrizione_unica_senza_colori(self):
        activity = sorgente("CompatibilityActivity.kt")
        add = corpo(activity, "private fun addRow(")
        self.assertIn("R.string.compat_row_cd, title, outcome, detail", add)
        self.assertNotIn("setTextColor", activity)
        self.assertNotIn("setImageResource", activity)

    def test_nomi_metodo_riusati(self):
        # Nomi metodo riusati da method_*.
        activity = sorgente("CompatibilityActivity.kt")
        for nome in (
            "method_session", "method_notification", "method_browser",
            "method_app_button", "method_system_key", "method_launch",
        ):
            self.assertIn(f"R.string.{nome}", activity)


class DocsTest(unittest.TestCase):
    def test_docs_compatibilita_controllo_in_app(self):
        docs = (ROOT / "docs" / "compatibilita.md").read_text(encoding="utf-8")
        self.assertIn("Controllo in app (#21)", docs)
        self.assertIn("presente ora", docs)
        self.assertIn("non verificabile", docs)
        self.assertIn("solo dopo una prova reale", docs)
        # Le celle «provato» restano –: il controllo non le riempie.
        self.assertIn("| Spotify | – | – | – | – | – | – |", docs)

    def test_readme_schermata_standard_e_completa(self):
        readme = re.sub(r"\s+", " ", (ROOT / "README.it.md").read_text(encoding="utf-8"))
        self.assertIn("Prova questa app", readme)
        self.assertIn("senza accesso alle notifiche", readme)
        self.assertIn("Controlla compatibilità", readme)


if __name__ == "__main__":
    unittest.main()
