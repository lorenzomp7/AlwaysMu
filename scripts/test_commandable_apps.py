"""Guardie sulla scoperta delle app comandabili (Piano N° 42):
python3 -m unittest discover -s scripts

Verifica senza telefono: policy pura (evidenze da candidati con i criteri
di BrowserPicker/ReceiverPicker/PlayFromSearchPolicy, capacità ordinate,
punteggio, dedupe, esclusione di AlwaysMu, suggerimento solo con
esattamente una nota comandabile installata), query PackageManager in
MusicController sulle sole azioni già nelle <queries> del manifest
(nessuna query o permesso nuovo, nessuna cache), sottotitolo condizionale
nel dialogo di scelta app con le comandabili prima e ricerca invariata,
suggerimento nella prima configurazione senza mai cambiare l'app scelta
e senza default inventato. La logica è nei test JVM
CommandableAppsPolicyTest.
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
RES = MAIN / "res"
ANDROID = "{http://schemas.android.com/apk/res/android}"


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


def stringhe() -> dict:
    root = ET.parse(RES / "values" / "strings.xml").getroot()
    return {el.get("name"): (el.text or "") for el in root.iter("string")}


class PolicyTest(unittest.TestCase):
    def setUp(self):
        self.policy = sorgente("CommandableAppsPolicy.kt")

    def test_policy_pura_senza_android_ne_preferenze(self):
        self.assertNotIn("import android", self.policy)
        self.assertNotIn("import androidx", self.policy)
        self.assertNotIn("Prefs", self.policy)
        self.assertNotIn("selectedApp", self.policy)
        for pezzo in (
            "enum class CommandCapability",
            "RESUME_WITHOUT_OPENING",
            "DIRECT_BUTTON",
            "EMPTY_SEARCH",
            "data class CommandableEvidence(",
            "val browser: Set<String>",
            "val mediaButton: Set<String>",
            "val playFromSearch: Set<String>",
            "val launcher: Set<String>",
        ):
            self.assertIn(pezzo, self.policy)

    def test_criteri_dei_picker_esportati_senza_permesso(self):
        evidenze = corpo(self.policy, "fun evidenceFromCandidates(")
        self.assertIn("BrowserPicker.pick(browserCandidates, it).isNotEmpty()", evidenze)
        self.assertIn("ReceiverPicker.pick(mediaButtonCandidates, it) != null", evidenze)
        self.assertIn(
            "PlayFromSearchPolicy.pickTarget(playFromSearchCandidates, it) != null",
            evidenze,
        )
        self.assertIn("pkg.isNotBlank() && pkg != ownPackage", evidenze)

    def test_capacita_ordinate_e_launcher_richiesto(self):
        capacita = corpo(self.policy, "fun capabilities(")
        self.assertIn("pkg !in evidence.launcher", capacita)
        self.assertIn("pkg == ownPackage", capacita)
        # Eccezione solo predefinita risolta senza launcher, e la
        # ricerca vuota resta legata al launcher (richiede apertura).
        self.assertIn("allowWithoutLauncher: Boolean = false", self.policy)
        self.assertIn("pkg in evidence.playFromSearch && pkg in evidence.launcher", capacita)
        annota = corpo(self.policy, "fun annotate(")
        self.assertIn("allowWithoutLauncher = isDefault && entry.resolvedWithoutLauncher", annota)
        # Commento aggiornato: la predefinita è una scelta esplicita
        # risolta via selettore, non un default inventato né un ruolo.
        self.assertNotIn("nessun default inventato", self.policy)
        self.assertIn("scelta", self.policy)
        self.assertIn("esplicita dell'utente risolta", self.policy)
        ordine = [
            capacita.index("CommandCapability.RESUME_WITHOUT_OPENING"),
            capacita.index("CommandCapability.DIRECT_BUTTON"),
            capacita.index("CommandCapability.EMPTY_SEARCH"),
        ]
        self.assertEqual(ordine, sorted(ordine))

    def test_punteggio_e_ordinamento_con_spareggi_ricerca(self):
        punteggio = corpo(self.policy, "fun score(")
        for peso in ("-> 4", "-> 2", "-> 1"):
            self.assertIn(peso, punteggio)
        annota = corpo(self.policy, "fun annotate(")
        self.assertIn("it.key == null -> 2", annota)
        self.assertIn("DefaultMusicAppPolicy.isDefaultKey(it.key) -> 1", annota)
        self.assertIn(".thenByDescending { score(it.capabilities) }", annota)
        self.assertIn(".thenBy { AppSearchPolicy.normalize(it.label) }", annota)
        self.assertIn(".thenBy { it.label }", annota)
        self.assertIn(".thenBy { it.key.orEmpty() }", annota)
        self.assertIn("key.isBlank() || key == ownPackage", annota)
        self.assertIn("if (!seen.add(key))", annota)

    def test_suggerimento_esattamente_una(self):
        singolo = corpo(self.policy, "fun singleKnownCommandable(")
        self.assertIn("it.capabilities.isNotEmpty()", singolo)
        self.assertIn("commandable.singleOrNull()", singolo)


class QueryTest(unittest.TestCase):
    def setUp(self):
        self.controller = sorgente("MusicController.kt")
        self.evidenze = corpo(self.controller, "fun commandableEvidence(): CommandableEvidence")
        self.voci = self.controller

    def test_query_sulle_azioni_gia_dichiarate(self):
        for pezzo in (
            "BrowserPicker.ACTIONS.flatMap",
            "pm.queryIntentServices(Intent(action), 0)",
            "pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0)",
            "pm.queryIntentActivities(Intent(PlayFromSearchPolicy.ACTION), 0)",
            "Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)",
            "CommandableAppsPolicy.evidenceFromCandidates(",
            "ownPackage = context.packageName",
        ):
            self.assertIn(pezzo, self.evidenze)
        # Candidati con esportazione e permesso, come per i comandi veri.
        self.assertIn("BrowserCandidate(it.packageName, it.name, it.exported, it.permission, action)", self.evidenze)
        self.assertEqual(2, self.evidenze.count(
            "ReceiverCandidate(it.packageName, it.name, it.exported, it.permission)"
        ))

    def test_nessuna_cache_e_query_fallita_senza_evidenza(self):
        self.assertNotIn("Prefs", self.evidenze)
        self.assertNotIn("SharedPreferences", self.evidenze)
        self.assertGreaterEqual(self.evidenze.count("catch (e: Exception)"), 4)
        self.assertIn("CommandableAppsPolicy.annotate(entries, commandableEvidence(), context.packageName)", self.voci)

    def test_manifest_queries_e_permessi_invariati(self):
        root = ET.parse(MAIN / "AndroidManifest.xml").getroot()
        permessi = {
            el.get(f"{ANDROID}name") for el in root.iter("uses-permission")
        }
        self.assertEqual(
            {
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.RECEIVE_BOOT_COMPLETED",
                "android.permission.WAKE_LOCK",
                "android.permission.SYSTEM_ALERT_WINDOW",
                "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
                "android.permission.MODIFY_AUDIO_SETTINGS",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE",
                "android.permission.REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND",
            },
            permessi,
        )
        queries = root.find("queries")
        self.assertIsNotNone(queries)
        azioni = {
            el.get(f"{ANDROID}name")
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


class UiTest(unittest.TestCase):
    def test_sottotitolo_condizionale_nel_dialogo(self):
        dialogo = sorgente("AppPickerDialog.kt")
        testo = corpo(dialogo, "fun commandCapabilityText(")
        self.assertIn("if (capabilities.isEmpty()) return null", testo)
        for stringa in (
            "R.string.app_capability_resume",
            "R.string.app_capability_direct_button",
            "R.string.app_capability_empty_search",
            "R.string.app_capability_empty_search_off",
        ):
            self.assertIn(stringa, testo)
        self.assertIn("commandCapabilityText(context, entry.capabilities, entry.emptySearchOptIn)", dialogo)
        self.assertIn("R.string.app_picker_commandable", dialogo)
        self.assertIn("RelativeSizeSpan(0.85f)", dialogo)
        # Ricerca invariata: filtro sull'etichetta (dentro le sezioni del
        # Piano N° 63), sottotitolo non cercabile.
        self.assertIn("AppSearchPolicy.sections(entries,", dialogo)
        self.assertIn("for (entry in filter(entries, query))", sorgente("AppSearchPolicy.kt"))

    def test_stringhe_italiane_condizionali(self):
        testi = stringhe()
        self.assertEqual("AlwaysMu può comandarla: %1$s", testi["app_picker_commandable"])
        self.assertEqual(r"ripresa senza aprire l\'app", testi["app_capability_resume"])
        self.assertEqual("tasto diretto", testi["app_capability_direct_button"])
        self.assertEqual("ricerca vuota", testi["app_capability_empty_search"])
        self.assertEqual(
            "ricerca vuota (opzione spenta)", testi["app_capability_empty_search_off"]
        )
        self.assertIn("Unica app nota installata", testi["first_run_commandable_suggestion"])
        self.assertIn("Non viene scelta da sola", testi["first_run_commandable_suggestion"])
        self.assertIn(r"È già l\'app scelta", testi["first_run_commandable_selected"])

    def test_punti_duso_annotano_all_apertura(self):
        main = sorgente("MainActivity.kt")
        pick = corpo(main, "private fun pickOtherApp()")
        self.assertIn("music.commandableEntries(", pick)
        self.assertIn(
            "AppSearchPolicy.mergeKnownAndInstalled(known, installed, packageName)",
            pick,
        )
        devices = sorgente("DevicesActivity.kt")
        edit = corpo(devices, "private fun editProfile(row: DeviceRow)")
        self.assertIn("music.commandableEntries(", edit)
        self.assertIn("checkedIndex = entries.indexOfFirst { it.key == chosenApp }", edit)

    def test_first_run_suggerimento_senza_cambiare_scelta(self):
        main = sorgente("MainActivity.kt")
        render = corpo(main, "private fun renderFirstRun()")
        self.assertIn("CommandableAppsPolicy.singleKnownCommandable(", render)
        self.assertIn("music.commandableEvidence()", render)
        self.assertIn("known.installedPackage(packageManager)", render)
        self.assertIn("R.string.first_run_commandable_suggestion", render)
        self.assertIn("R.string.first_run_commandable_selected", render)
        self.assertIn("if (suggestionText == null) View.GONE else View.VISIBLE", render)
        # Il suggerimento non scrive mai l'app scelta.
        self.assertNotIn("prefs.selectedApp =", render)


if __name__ == "__main__":
    unittest.main()
