"""Guardie sul Piano N° 21 Fase A: python3 -m unittest discover -s scripts

Controllo di compatibilità in sola lettura («Prova questa app»): nessun
comando, nessuna apertura, nessuna prova attiva; sessione solo nella
completa con accesso, notifiche guardate solo nella completa con accesso e
opt-in per app acceso, standard senza accesso; tabella persistita solo con
pacchetti e codici in `alwaysmu_diag`, azzerata con la diagnostica; manifest
senza permessi o query nuovi e Activity non esportata. Logica pura nei test
JVM CompatibilityPolicyTest; qui le guardie sui sorgenti Android.
"""

import json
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
            "sendPlay", "playVia", "startActivity", "PendingIntent", ".send()",
            "MediaBrowser", "dispatchMediaButtonEvent", "requestPermission",
            "selectedApp =", "setPlayFromSearch", "setNotificationPlay",
            "methodStatsRaw", "eventLogRaw",
        ):
            self.assertNotIn(vietato, self.activity, vietato)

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

    def test_notifiche_solo_completa_accesso_e_opt_in(self):
        guardia = "if (completa && notificationAccess && optInNotifica)"
        self.assertIn(guardia, self.probe)
        self.assertLess(self.probe.index(guardia), self.probe.index("mappedNotifications(pkg)"))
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
        self.assertIn("music.compatibilityProbe(pkg, optInRicercaVuota, optInNotifica, urlPaginaScelta)", run)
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
        testi = stringhe()
        self.assertIn("controlli di compatibilità", testi["diag_reset_confirm"])
        self.assertIn("controlli", testi["diag_reset"])

    def test_codec_solo_pacchetti_e_codici(self):
        policy = sorgente("CompatibilityPolicy.kt")
        self.assertNotIn("import android", policy)
        self.assertIn('const val HEADER = "AMCOMP1"', policy)
        self.assertIn("const val MAX_CHECKS = 32", policy)
        for vietato in ("label", "titolo del brano", "deviceName", "Build.MODEL"):
            self.assertNotIn(vietato, corpo(policy, "object CompatibilityChecksCodec"), vietato)
        # Enum chiuse con i nomi del piano.
        for nome in (
            "DICHIARATO", "NON_DICHIARATO", "PRESENTE_ORA", "ASSENTE_ORA",
            "NON_VERIFICABILE", "PERMESSO_MANCANTE", "OPT_IN_SPENTO",
            "SEMPRE_POSSIBILE", "NON_APPLICABILE",
        ):
            self.assertIn(nome, policy)

    def test_backup_solo_url_esclusi_piano33(self):
        for name in ("backup_rules.xml", "data_extraction_rules.xml"):
            testo = (RES / "xml" / name).read_text(encoding="utf-8")
            self.assertNotIn("compat", testo, name)
            self.assertIn("alwaysmu_devices.xml", testo, name)
            self.assertIn("alwaysmu_shortcuts.xml", testo, name)
            # Piano N° 33: pagine scelte fuori da backup e trasferimento.
            self.assertIn("alwaysmu_urls.xml", testo, name)


class ManifestTest(unittest.TestCase):
    def test_activity_non_esportata_parent_main(self):
        root = ET.parse(MAIN / "AndroidManifest.xml").getroot()
        activities = {
            el.get(f"{AND}name"): el for el in root.iter("activity")
        }
        compat = activities[".CompatibilityActivity"]
        self.assertEqual("false", compat.get(f"{AND}exported"))
        self.assertEqual(".MainActivity", compat.get(f"{AND}parentActivityName"))
        self.assertEqual([], list(compat.iter("intent-filter")))

    def test_nessun_permesso_o_componente_nuovo_query_solo_view_https(self):
        root = ET.parse(MAIN / "AndroidManifest.xml").getroot()
        permessi = {el.get(f"{AND}name") for el in root.iter("uses-permission")}
        self.assertEqual(11, len(permessi))
        queries = root.find("queries")
        azioni = {
            el.get(f"{AND}name")
            for intent in queries.iter("intent")
            for el in intent.iter("action")
        }
        self.assertEqual(
            {
                "android.intent.action.MEDIA_BUTTON",
                "android.intent.action.MAIN",
                "android.media.browse.MediaBrowserService",
                "androidx.media3.session.MediaLibraryService",
                "androidx.media3.session.MediaSessionService",
                "android.media.action.MEDIA_PLAY_FROM_SEARCH",
                # Piano N° 33: gestore https della pagina scelta (sola visibilità).
                "android.intent.action.VIEW",
            },
            azioni,
        )
        componenti = json.loads(
            (ROOT / "scripts" / "componenti-esportati.json").read_text(encoding="utf-8")
        )
        for flavor in ("standard", "completa"):
            self.assertNotIn("com.alwaysmu.app.CompatibilityActivity", componenti[flavor])
        completa = (ROOT / "app" / "src" / "completa" / "AndroidManifest.xml").read_text(
            encoding="utf-8"
        )
        self.assertNotIn("CompatibilityActivity", completa)
        self.assertNotIn("<uses-permission", completa)


class UiTest(unittest.TestCase):
    def test_pulsante_in_app_musicale_sotto_checkbox(self):
        main = layout("activity_main.xml")
        ids = [
            el.get(f"{AND}id").removeprefix("@+id/")
            for el in main.iter()
            if el.get(f"{AND}id")
        ]
        self.assertLess(ids.index("notificationPlay"), ids.index("compatTryButton"))
        self.assertLess(ids.index("compatTryButton"), ids.index("sectionVolume"))
        button = by_id(main, "compatTryButton")
        self.assertEqual("@string/compat_try_button", button.get(f"{AND}text"))
        self.assertGreaterEqual(float(button.get(f"{AND}minHeight")[:-2]), 48)
        main_kt = sorgente("MainActivity.kt")
        self.assertIn("Intent(this, CompatibilityActivity::class.java)", main_kt)

    def test_schermata_sottotitolo_pulsante_e_sezioni(self):
        root = layout("activity_compatibility.xml")
        self.assertEqual(
            "@string/compat_subtitle", by_id(root, "compatSubtitle").get(f"{AND}text")
        )
        button = by_id(root, "compatCheckButton")
        self.assertEqual("@string/compat_check_button", button.get(f"{AND}text"))
        self.assertGreaterEqual(float(button.get(f"{AND}minHeight")[:-2]), 48)
        for view_id in (
            "compatTitle", "compatSynthesisHeading", "compatMethodsHeading",
            "compatPermissionsHeading", "compatNowHeading", "compatTableHeading",
        ):
            by_id(root, view_id)
        activity = sorgente("CompatibilityActivity.kt")
        headings = corpo(activity, "private fun setupHeadings()")
        for view_id in (
            "compatTitle", "compatSynthesisHeading", "compatMethodsHeading",
            "compatPermissionsHeading", "compatNowHeading", "compatTableHeading",
        ):
            self.assertIn(f"R.id.{view_id}", headings)
        self.assertIn("setAccessibilityHeading", headings)
        # Sintesi in regione live polite.
        self.assertEqual(
            "polite",
            by_id(root, "compatSynthesis").get(f"{AND}accessibilityLiveRegion"),
        )
        # Scroll per testo grande, niente troncamenti.
        self.assertEqual("ScrollView", by_id(root, "compatScroll").tag)
        for el in root.iter():
            self.assertIsNone(el.get(f"{AND}maxLines"))
            self.assertIsNone(el.get(f"{AND}ellipsize"))
            size = el.get(f"{AND}textSize")
            if size is not None and not size.startswith("@"):
                self.assertTrue(size.endswith("sp"), size)

    def test_riga_unico_focalizzabile_esito_a_parole(self):
        root = layout("item_compatibility_row.xml")
        self.assertEqual("true", root.get(f"{AND}focusable"))
        self.assertGreaterEqual(float(root.get(f"{AND}minHeight")[:-2]), 48)
        for child in ("compatRowTitle", "compatRowDetail"):
            self.assertEqual(
                "no", by_id(root, child).get(f"{AND}importantForAccessibility")
            )
        activity = sorgente("CompatibilityActivity.kt")
        add = corpo(activity, "private fun addRow(")
        self.assertIn("R.string.compat_row_cd, title, outcome, detail", add)
        self.assertNotIn("setTextColor", activity)
        self.assertNotIn("setImageResource", activity)

    def test_stringhe_italiane_oneste_e_brave(self):
        testi = stringhe()
        self.assertEqual("Prova questa app", testi["compat_try_button"])
        self.assertEqual(
            "Controlla cosa dichiara l\\'app, senza avviare la musica e senza aprirla. "
            "Dichiarato non vuol dire provato: l\\'esito vero si vede solo sul telefono.",
            testi["compat_subtitle"],
        )
        self.assertEqual("Controlla compatibilità", testi["compat_check_button"])
        self.assertIn("scheda con l\\'audio", testi["compat_brave_note"])
        self.assertEqual(
            "App aggiornata dopo il controllo: da ricontrollare", testi["compat_table_stale"]
        )
        self.assertIn("senza icona nel launcher", testi["compat_detail_no_launcher"])
        self.assertIn("garantito", testi["compat_detail_system_key"])
        # Nomi metodo riusati da method_*.
        activity = sorgente("CompatibilityActivity.kt")
        for nome in (
            "method_session", "method_notification", "method_browser",
            "method_app_button", "method_system_key", "method_launch",
        ):
            self.assertIn(f"R.string.{nome}", activity)
        self.assertIn("com.brave.browser", sorgente("CompatibilityPolicy.kt"))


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
        readme = re.sub(r"\s+", " ", (ROOT / "README.md").read_text(encoding="utf-8"))
        self.assertIn("Prova questa app", readme)
        self.assertIn("senza accesso alle notifiche", readme)
        self.assertIn("Controlla compatibilità", readme)


if __name__ == "__main__":
    unittest.main()
