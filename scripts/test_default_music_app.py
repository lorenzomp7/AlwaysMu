"""Guardie sulla voce «App musicale predefinita» (Piano N° 42, residuo):
python3 -m unittest discover -s scripts

Verifica senza telefono: chiave speciale salvabile come scelta utente
(preferenze, normalizeKey, profili dispositivo), risoluzione fresca a
ogni tentativo via makeMainSelectorActivity(ACTION_MAIN,
CATEGORY_APP_MUSIC) + resolveActivity con la <queries> nel manifest,
fallback onesto (nessuna / AlwaysMu stessa / selettore di sistema) con
stato chiaro e nessun avvio a vuoto né cambio automatico della scelta,
risolta senza icona nel launcher comandabile solo senza apertura
(niente «non installata», apertura, ricerca vuota o backoff, stato
finale dedicato, capacità ripresa/tasto diretto senza ricerca vuota),
alla connessione risoluzione una sola volta con packages e prima nota
e apprendimento dei tempi attribuiti allo stesso pacchetto risolto
(packages e chiave vuote se non risolta, mai la chiave speciale, altre
chiavi con installedOrAllPackages), voce in testa nei picker
main/dispositivi/prima configurazione con etichetta risolta se nota e capacità annotate se comandabile, e
annotazione ricerca vuota che segnala l'opt-in spento. La logica pura è
nei test JVM DefaultMusicAppPolicyTest e CommandableAppsPolicyTest.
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


def finestra(source: str, firma: str, caratteri: int = 600) -> str:
    """Testo dopo una firma (per le funzioni a corpo espressione)."""
    inizio = source.index(firma)
    return source[inizio : inizio + caratteri]


def stringhe() -> dict:
    root = ET.parse(RES / "values" / "strings.xml").getroot()
    return {el.get("name"): (el.text or "") for el in root.iter("string")}


class PolicyTest(unittest.TestCase):
    def setUp(self):
        self.policy = sorgente("DefaultMusicAppPolicy.kt")

    def test_policy_pura_chiave_speciale_e_fallback(self):
        self.assertNotIn("import android", self.policy)
        self.assertNotIn("Prefs", self.policy)
        for pezzo in (
            'const val KEY = "@default_music_app"',
            "enum class DefaultMusicAppFallback",
            "NONE_SET",
            "SELF",
            "CHOOSER",
            "ResolverActivity",
            "ChooserActivity",
            "fun decide(",
            "val choiceKey: String",
        ):
            self.assertIn(pezzo, self.policy)

    def test_compatibilita_preferenze_e_normalize_key(self):
        music_app = sorgente("MusicApp.kt")
        normalize = finestra(music_app, "fun normalizeKey(")
        self.assertIn("DefaultMusicAppPolicy.isDefaultKey(key)", normalize)
        self.assertIn("LEGACY[key]", normalize)
        prefs = sorgente("Prefs.kt")
        self.assertIn("if (DefaultMusicAppPolicy.isDefaultKey(pkg)) return MusicApp.DEFAULT", prefs)
        self.assertIn("!v.isDefaultChoice", prefs)
        # Nessuna chiave di preferenza nuova: si riusa selected_app.
        self.assertIn('const val KEY_APP = "selected_app"', prefs)

    def test_qa_dispositivi_campiona_anche_spotify(self):
        qa = (ROOT / "app/src/test/java/com/alwaysmu/app/QaDispositiviTest.kt").read_text(
            encoding="utf-8"
        )
        # Quattro chiavi casuali: nextInt(3) escludeva spotify.
        self.assertIn(
            "listOf(null, DefaultMusicAppPolicy.KEY, ytm, spotify)[r.nextInt(4)]", qa
        )

    def test_chiave_salvabile_nei_profili_dispositivo(self):
        profiles = sorgente("DeviceProfiles.kt")
        self.assertIn("fun isSavableAppKey(", profiles)
        self.assertIn("DefaultMusicAppPolicy.isDefaultKey(key)", profiles)
        self.assertIn("f[3].takeIf(::isSavableAppKey)", profiles)
        self.assertIn("p.appKey?.takeIf(::isSavableAppKey)", profiles)
        # La scelta predefinita del profilo non viene scartata per la globale.
        resolve = finestra(profiles, "fun resolve(", 1600)
        self.assertIn("DefaultMusicAppPolicy.isDefaultKey(it) || appInstalled(it)", resolve)
        rows = sorgente("DeviceRows.kt")
        choices = corpo(rows, "fun appChoices(")
        self.assertIn("keys += DefaultMusicAppPolicy.KEY", choices)
        self.assertLess(
            choices.index("keys += DefaultMusicAppPolicy.KEY"),
            choices.index("keys += installedKnown"),
        )


class RisoluzioneTest(unittest.TestCase):
    def test_query_android_e_queries_manifest(self):
        controller = sorgente("MusicController.kt")
        risoluzione = corpo(controller, "fun defaultMusicAppResolution()")
        self.assertIn("Intent.makeMainSelectorActivity(", risoluzione)
        self.assertIn("Intent.ACTION_MAIN", risoluzione)
        self.assertIn("Intent.CATEGORY_APP_MUSIC", risoluzione)
        self.assertIn("pm.resolveActivity(selector, PackageManager.MATCH_DEFAULT_ONLY)", risoluzione)
        self.assertIn("DefaultMusicAppPolicy.decide(", risoluzione)
        self.assertIn("pm.getLaunchIntentForPackage(pkg)", risoluzione)
        self.assertIn("hasLauncher = hasLauncher", risoluzione)
        # Nessuna cache della risoluzione.
        self.assertNotIn("defaultMusicAppCache", controller)

        manifest = ET.parse(MAIN / "AndroidManifest.xml").getroot()
        queries = manifest.find("queries")
        coppie = []
        for intent in queries.findall("intent"):
            azioni = [a.get(f"{ANDROID}name") for a in intent.findall("action")]
            categorie = [c.get(f"{ANDROID}name") for c in intent.findall("category")]
            coppie.append((azioni, categorie))
        self.assertIn(
            (["android.intent.action.MAIN"], ["android.intent.category.APP_MUSIC"]),
            coppie,
        )
        permessi = [p.get(f"{ANDROID}name") for p in manifest.findall("uses-permission")]
        self.assertNotIn("android.permission.QUERY_ALL_PACKAGES", permessi)

    def test_risoluzione_a_ogni_tentativo_e_fallback_onesto(self):
        service = sorgente("MusicWatchdogService.kt")
        start = corpo(service, "private fun startPlayback()")
        self.assertIn("music.defaultMusicAppResolution()", start)
        self.assertIn("defaultMusicAppFallbackStatus(", start)
        # Il fallback esce prima di segnare il tentativo in corso.
        self.assertLess(
            start.index("defaultMusicAppFallbackStatus("),
            start.index("attemptInProgress = true"),
        )
        # Anche il cancello «chiedi» non presenta domande a vuoto.
        gate = corpo(service, "private fun askGateThenStart(")
        self.assertIn("music.defaultMusicAppResolution().decision.fallback", gate)
        # La scelta non viene mai riscritta dal servizio.
        self.assertNotIn("prefs.selectedApp =", service)
        # Risolta senza launcher: pacchetto risolto usato per i comandi
        # senza apertura, mai il ramo «non installata» per lei.
        self.assertIn("attemptCanOpenApp = defaultResolution?.decision?.canOpen ?: true", start)
        self.assertIn(
            "val pkg = defaultResolution?.decision?.packageName ?: app.installedPackage(packageManager)",
            start,
        )
        apri = corpo(service, "private fun openAndPlay(app: MusicApp, pkg: String)")
        self.assertIn("if (!attemptCanOpenApp)", apri)
        self.assertLess(apri.index("if (!attemptCanOpenApp)"), apri.index("RelaunchBackoff.canLaunch"))
        self.assertIn("playThenVerify(app, pkg, budget.methods.toSet())", apri)
        primo = corpo(service, "private fun sendFirstPlay(app: MusicApp, pkg: String)")
        self.assertIn("attemptCanOpenApp && noSession", primo)
        finale = corpo(service, "private fun verifyFinal(app: MusicApp, extra: String")
        self.assertIn("R.string.status_default_music_app_no_launcher", finale)
        # Sessione/pausa/attribuzione vedono il pacchetto risolto.
        self.assertIn("private fun packageFor(appKey: String): String?", service)
        self.assertIn("private fun effectivePackage(): String?", service)
        for stringa in (
            "status_default_music_app_none",
            "status_default_music_app_self",
            "status_default_music_app_chooser",
        ):
            self.assertIn(f"R.string.{stringa}", service)

    def test_connessione_attribuisce_pacchetto_risolto_non_chiave_speciale(self):
        # Fix reviewer #42: packages e connectedAppKey alimentano
        # l'apprendimento dei tempi (ConnectionTimingPolicy), il pkg della
        # prima nota e il confronto col pacchetto che suona; con la
        # predefinita devono derivare dalla stessa risoluzione alla
        # connessione (packages vuota e chiave vuota se non risolta), mai
        # @default_music_app, altrimenti le misure non si ritrovano e il
        # confronto non combacia. Altre chiavi invariate.
        service = sorgente("MusicWatchdogService.kt")
        grace = corpo(service, "private fun openConnectGrace(")
        # Risoluzione una sola volta, solo per la chiave speciale.
        self.assertIn(
            "val isDefault = DefaultMusicAppPolicy.isDefaultKey(eff.appKey)", grace
        )
        self.assertIn(
            "val resolvedPackage = if (isDefault) packageFor(eff.appKey) else null",
            grace,
        )
        self.assertEqual(1, grace.count("packageFor(eff.appKey)"))
        # Packages: risolta = solo il pacchetto risolto, non risolta =
        # vuota (listOfNotNull), normale = installedOrAllPackages.
        self.assertIn(
            "val packages = if (isDefault) {\n"
            "            listOfNotNull(resolvedPackage)\n"
            "        } else {\n"
            "            appFor(eff.appKey).installedOrAllPackages(packageManager)\n"
            "        }",
            grace,
        )
        self.assertNotIn(
            "val packages = appFor(eff.appKey).installedOrAllPackages(packageManager)",
            grace,
        )
        # connectedAppKey coerente con la stessa risoluzione.
        self.assertIn(
            "connectedAppKey = if (isDefault) resolvedPackage.orEmpty() else eff.appKey",
            grace,
        )
        self.assertNotIn("connectedAppKey = eff.appKey\n", service)
        # Derivazione prima degli usi: packages salvate per la prima nota
        # e passate coi tempi di connessione.
        self.assertLess(
            grace.index("val resolvedPackage ="),
            grace.index("val packages ="),
        )
        self.assertLess(grace.index("val packages ="), grace.index("connectedAppKey ="))
        self.assertIn("connectedAppPackages = packages", grace)
        self.assertLess(
            grace.index("connectedAppKey ="),
            grace.index("ConnectionTimingPolicy.timings("),
        )
        self.assertIn("eff.graceSeconds, packages, connectedAppKey,", grace)
        # E la prima nota si registra e si confronta con gli stessi valori.
        nota = corpo(service, "private fun noteFirstMusic(")
        self.assertIn("log(LogType.FIRST_NOTE, pkg = connectedAppKey,", nota)
        self.assertIn("it in connectedAppPackages", nota)


class PickerTest(unittest.TestCase):
    def test_voce_in_testa_main_dialogo_e_first_run(self):
        main = sorgente("MainActivity.kt")
        menu = corpo(main, "private fun refreshAppList()")
        self.assertIn("mutableListOf<MusicApp?>(MusicApp.DEFAULT)", menu)
        self.assertIn("defaultMusicAppLabel(this, music.defaultMusicAppResolution())", menu)
        pick = corpo(main, "private fun pickOtherApp()")
        self.assertIn("defaultMusicAppEntry(", pick)
        self.assertIn("listOf(defaultEntry) +", pick)
        self.assertIn("MusicApp.DEFAULT", pick)
        # La prima configurazione punta allo stesso menù e mostra il fallback.
        render = corpo(main, "private fun renderFirstRun()")
        self.assertIn("R.string.first_run_app_detail_default_unresolved", render)
        self.assertIn("defaultMusicAppLabel(this, defaultResolution)", render)

    def test_voce_dispositivi_etichetta_e_capacita(self):
        devices = sorgente("DevicesActivity.kt")
        edit = corpo(devices, "private fun editProfile(row: DeviceRow)")
        self.assertIn("defaultMusicAppEntry(", edit)
        self.assertIn("music.defaultMusicAppResolution()", edit)
        label = corpo(devices, "private fun appLabel(")
        self.assertIn("defaultMusicAppLabel(this, music.defaultMusicAppResolution())", label)
        # Niente etichetta annidata «generali (predefinita (app))».
        edit_testo = corpo(devices, "private fun editProfile(row: DeviceRow)")
        self.assertIn("R.string.device_app_global_default", edit_testo)
        self.assertIn(
            "DefaultMusicAppPolicy.isDefaultKey(prefs.selectedApp.key)", edit_testo
        )
        dialogo = sorgente("AppPickerDialog.kt")
        entry = finestra(dialogo, "fun defaultMusicAppEntry(")
        self.assertIn("key = DefaultMusicAppPolicy.KEY", entry)
        self.assertIn("resolvedPackage = resolution.decision.packageName", entry)
        policy = sorgente("CommandableAppsPolicy.kt")
        annota = corpo(policy, "fun annotate(")
        self.assertIn("entry.resolvedPackage", annota)
        self.assertIn("DefaultMusicAppPolicy.isDefaultKey(it.key) -> 1", annota)

    def test_annotazione_ricerca_vuota_segnala_opt_in_spento(self):
        policy = sorgente("CommandableAppsPolicy.kt")
        self.assertIn("fun emptySearchNeedsOptInNote(", policy)
        dialogo = sorgente("AppPickerDialog.kt")
        testo = corpo(dialogo, "fun commandCapabilityText(")
        self.assertIn("emptySearchNeedsOptInNote(capabilities, emptySearchOptIn)", testo)
        self.assertIn("R.string.app_capability_empty_search_off", testo)
        # I punti d'uso passano l'opt-in vero dell'app (o del pacchetto risolto).
        main = sorgente("MainActivity.kt")
        self.assertIn("emptySearchOptIn = prefs.playFromSearch(pkg)", main)
        devices = sorgente("DevicesActivity.kt")
        self.assertIn("emptySearchOptIn = prefs.playFromSearch(choice)", devices)

    def test_stringhe_italiane(self):
        testi = stringhe()
        self.assertEqual("App musicale predefinita", testi["default_music_app"])
        self.assertEqual(
            "App musicale predefinita (%1$s)", testi["default_music_app_resolved"]
        )
        self.assertIn("nessuna impostata", testi["default_music_app_none"])
        self.assertIn("AlwaysMu stessa", testi["default_music_app_self"])
        self.assertIn("senza icona nel launcher", testi["default_music_app_resolved_no_launcher"])
        self.assertIn("senza icona nel launcher", testi["default_music_app_no_launcher"])
        self.assertIn("solo inviarle comandi senza aprirla", testi["status_default_music_app_no_launcher"])
        self.assertNotIn("non è installata", testi["status_default_music_app_no_launcher"])
        self.assertEqual(
            "Come le impostazioni generali: %1$s", testi["device_app_global_default"]
        )
        for nome in (
            "status_default_music_app_none",
            "status_default_music_app_self",
            "status_default_music_app_chooser",
        ):
            self.assertIn("non avvio nulla", testi[nome])


if __name__ == "__main__":
    unittest.main()
