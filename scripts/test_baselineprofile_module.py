"""Guardie sul modulo :baselineprofile (Piano N° 65): python3 -m unittest discover -s scripts

«Modulo :baselineprofile con Macrobenchmark e plugin androidx.baselineprofile, dipendenza
androidx.profileinstaller (gratuite, Apache-2.0)». Senza Gradle e senza telefono:

- il modulo è incluso in settings.gradle.kts e i plugin sono dichiarati nel build radice
  con versioni fisse (com.android.test alla stessa versione di com.android.application,
  androidx.baselineprofile alla stessa versione di benchmark-macro-junit4);
- :baselineprofile è un com.android.test con targetProjectPath ":app", gli stessi flavor
  dell'app, il tipo debug spento (la CI non lo compila) e i dispositivi collegati;
- generatore (BaselineProfileRule, avvio e «Dispositivi») e benchmark (avvio a freddo con
  CompilationMode.None() e Partial(BaselineProfileMode.Require));
- :app applica il plugin, dipende da profileinstaller e da :baselineprofile, non genera
  nulla durante assemble, firma release con la chiave fissa; il profilo a mano resta;
- la CI di test e di pubblicazione non lancia test strumentali (connected*, generate*BaselineProfile);
  solo il workflow `baseline-profile.yml` (emulatore, solo PR e avvio a mano) li lancia, senza
  pubblicare nulla (D-65a).
"""

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).parent.parent
MODULO = ROOT / "baselineprofile"
SORGENTI = MODULO / "src" / "main" / "java" / "com" / "alwaysmu" / "baselineprofile"


def testo(percorso: Path) -> str:
    return percorso.read_text(encoding="utf-8")


def versione(build: str, plugin: str) -> str:
    m = re.search(r'id\("' + re.escape(plugin) + r'"\) version "([^"]+)" apply false', build)
    if not m:
        raise AssertionError(f"plugin {plugin} senza versione nel build radice")
    return m.group(1)


class ProgettoTest(unittest.TestCase):
    def test_modulo_incluso(self):
        self.assertIn('include(":baselineprofile")', testo(ROOT / "settings.gradle.kts"))
        self.assertTrue((MODULO / "build.gradle.kts").is_file())
        self.assertTrue((MODULO / "src" / "main" / "AndroidManifest.xml").is_file())
        self.assertTrue((MODULO / "README.md").is_file())
        self.assertIn("/baselineprofile/build/", testo(ROOT / ".gitignore"))

    def test_plugin_con_versioni_coerenti(self):
        radice = testo(ROOT / "build.gradle.kts")
        self.assertEqual(versione(radice, "com.android.test"), versione(radice, "com.android.application"))
        plugin = versione(radice, "androidx.baselineprofile")
        modulo = testo(MODULO / "build.gradle.kts")
        self.assertIn(f'"androidx.benchmark:benchmark-macro-junit4:{plugin}"', modulo)
        # 1.3.x: compatibile con AGP 8.x e Kotlin 2.0 del progetto.
        self.assertTrue(plugin.startswith("1.3."), plugin)
        self.assertTrue(versione(radice, "com.android.application").startswith("8."))


class ModuloTest(unittest.TestCase):
    def setUp(self):
        self.build = testo(MODULO / "build.gradle.kts")

    def test_plugin_e_bersaglio(self):
        for plugin in ("com.android.test", "org.jetbrains.kotlin.android", "androidx.baselineprofile"):
            self.assertIn(f'id("{plugin}")', self.build)
        self.assertIn('targetProjectPath = ":app"', self.build)
        self.assertIn("minSdk = 28", self.build)
        self.assertIn('testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"', self.build)
        self.assertIn("useConnectedDevices = true", self.build)

    def test_stessi_flavor_dell_app(self):
        app = testo(ROOT / "app" / "build.gradle.kts")
        for flavor in ("standard", "completa"):
            self.assertIn(f'create("{flavor}")', app)
            self.assertIn(f'create("{flavor}") {{ dimension = "edition" }}', self.build)
        self.assertIn('flavorDimensions += "edition"', self.build)

    def test_debug_spento_per_la_ci(self):
        self.assertIn('beforeVariants(selector().withBuildType("debug"))', self.build)
        self.assertIn("variant.enable = false", self.build)

    def test_dipendenze_androidx(self):
        for dipendenza in (
            "androidx.benchmark:benchmark-macro-junit4:",
            "androidx.test.uiautomator:uiautomator:",
            "androidx.test.ext:junit:",
        ):
            self.assertIn(f'implementation("{dipendenza}', self.build)

    def test_generatore(self):
        gen = testo(SORGENTI / "BaselineProfileGenerator.kt")
        self.assertIn("BaselineProfileRule()", gen)
        self.assertIn("rule.collect(", gen)
        self.assertIn("packageName = TARGET_PACKAGE", gen)
        self.assertIn("startActivityAndWait()", gen)
        self.assertIn("percorsoPrincipale()", gen)
        percorso = testo(SORGENTI / "PercorsoPrincipale.kt")
        # Copia a parte: mai il pacchetto dell'app installata.
        self.assertIn('internal const val TARGET_PACKAGE = "com.alwaysmu.app.benchmark"', percorso)
        # Id reali dei layout: scorrimento della principale e apertura di «Dispositivi».
        for id_, layout in (
            ("firstRunLater", "activity_first_run.xml"),
            ("statusText", "activity_main.xml"),
            ("scroll", "activity_main.xml"),
            ("devicesButton", "activity_main.xml"),
            ("sectionServiceAdvanced", "activity_main.xml"),
            ("devicesTitle", "activity_devices.xml"),
        ):
            self.assertIn(f'By.res(TARGET_PACKAGE, "{id_}")', percorso)
            xml = testo(ROOT / "app" / "src" / "main" / "res" / "layout" / layout)
            self.assertIn(f'android:id="@+id/{id_}"', xml, id_)
        self.assertIn("device.pressBack()", percorso)
        # Il percorso non avvia il servizio né cambia impostazioni.
        self.assertNotIn("toggleButton", percorso)

    def test_benchmark_avvio_a_freddo_prima_e_dopo(self):
        bench = testo(SORGENTI / "StartupBenchmark.kt")
        self.assertIn("MacrobenchmarkRule()", bench)
        self.assertIn("StartupTimingMetric()", bench)
        self.assertIn("startupMode = StartupMode.COLD", bench)
        self.assertIn("CompilationMode.None()", bench)
        self.assertIn("CompilationMode.Partial(BaselineProfileMode.Require)", bench)


class AppTest(unittest.TestCase):
    def setUp(self):
        self.build = testo(ROOT / "app" / "build.gradle.kts")

    def test_plugin_e_dipendenze(self):
        self.assertIn('id("androidx.baselineprofile")', self.build)
        self.assertIn('implementation("androidx.profileinstaller:profileinstaller:', self.build)
        self.assertIn('baselineProfile(project(":baselineprofile"))', self.build)

    def test_niente_generazione_durante_la_build(self):
        blocco = self.build[self.build.index("baselineProfile {"):]
        blocco = blocco[:blocco.index("\ndependencies {")]
        self.assertGreaterEqual(blocco.count("automaticGenerationDuringBuild = false"), 3)
        self.assertGreaterEqual(blocco.count("saveInSrc = true"), 3)
        for flavor in ("standard", "completa"):
            self.assertIn(f'create("{flavor}")', blocco)

    def test_release_installabile_con_la_chiave_fissa(self):
        release = self.build[self.build.index("        release {"):]
        release = release[:release.index("        }")]
        self.assertIn('signingConfig = signingConfigs.getByName("debug")', release)
        self.assertIn("isMinifyEnabled = false", release)

    def test_varianti_del_plugin_come_app_a_parte(self):
        # Sopra l'APK pubblicato (stesso pacchetto, versionCode più alto) l'installazione
        # fallirebbe con INSTALL_FAILED_VERSION_DOWNGRADE; disinstallare cancellerebbe le
        # impostazioni. Le varianti del plugin hanno quindi un pacchetto loro.
        blocco = self.build[self.build.index("androidComponents {"):]
        blocco = blocco[:blocco.index("\ndependencies {")]
        self.assertIn('listOf("benchmarkRelease", "nonMinifiedRelease")', blocco)
        self.assertIn("onVariants(selector().withBuildType(tipo))", blocco)
        self.assertIn('variant.applicationId.set("com.alwaysmu.app.benchmark")', blocco)
        self.assertIn('applicationId = "com.alwaysmu.app"', self.build)
        readme = testo(MODULO / "README.md")
        self.assertIn("com.alwaysmu.app.benchmark", readme)
        self.assertIn("adb uninstall com.alwaysmu.app.benchmark", readme)

    def test_profilo_a_mano_resta(self):
        self.assertTrue((ROOT / "app" / "src" / "main" / "baseline-prof.txt").is_file())


class CiTest(unittest.TestCase):
    def test_la_ci_non_lancia_test_strumentali(self):
        for workflow in (ROOT / ".github" / "workflows").glob("*.yml"):
            if workflow.name == "baseline-profile.yml":
                continue  # è l'unico workflow che li lancia: vedi BaselineWorkflowTest
            contenuto = testo(workflow)
            for vietato in ("connected", "BaselineProfile", "baselineprofile", "BenchmarkRelease"):
                self.assertNotIn(vietato, contenuto, f"{workflow.name}: {vietato}")


class BaselineWorkflowTest(unittest.TestCase):
    """Il workflow dell'emulatore (D-65a): solo PR e avvio a mano, mai pubblica."""

    def setUp(self):
        self.path = ROOT / ".github" / "workflows" / "baseline-profile.yml"
        self.w = testo(self.path)

    def test_trigger_e_percorsi(self):
        self.assertTrue(self.path.is_file())
        for voce in ("pull_request:", "workflow_dispatch:", '"app/**"', '"baselineprofile/**"',
                     '"scripts/**"', '".github/workflows/**"', '"*.gradle.kts"', '"gradle/**"'):
            self.assertIn(voce, self.w)

    def test_copia_solo_la_variante_benchmark(self):
        # I JSON del generatore (NonMinifiedRelease) hanno gli stessi nomi: non vanno mescolati.
        self.assertEqual(self.w.count("-path '*BenchmarkRelease*'"), 2)
        self.assertEqual(self.w.count("-exec cp --parents"), 2)
        self.assertNotIn("-exec cp {} misure", self.w)

    def test_emulatore_profilo_e_artifact(self):
        for voce in ("suppressErrors=EMULATOR", "generateStandardReleaseBaselineProfile",
                     "generateCompletaReleaseBaselineProfile", "upload-artifact",
                     "baselineprofile/build/reports/androidTests/",
                     "baselineprofile/build/outputs/androidTest-results/"):
            self.assertIn(voce, self.w)

    def test_non_pubblica_nulla(self):
        self.assertIn("contents: read", self.w)
        for vietato in ("push:", "contents: write", "gh release"):
            self.assertNotIn(vietato, self.w)


if __name__ == "__main__":
    unittest.main()
