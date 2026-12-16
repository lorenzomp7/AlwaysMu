"""Guardie su manifest e risorse: python3 -m unittest discover -s scripts

Raccoglie in un solo file le asserzioni su AndroidManifest.xml (main e
completa), regole di backup e trasferimento, `<queries>`, permessi, testi
in res/values/strings.xml e layout che prima stavano sparse nelle guardie
per voce (test_session_error, test_spotify_broadcast, test_track_resume,
test_snooze_alarm, test_launch_fallback, test_notification_play,
test_browser_url, test_default_music_app, test_commandable_apps,
test_compatibility). Il comportamento delle policy è nei test JVM; qui solo
ciò che vive fuori dal codice Kotlin.
"""

import json
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
COMPLETA = ROOT / "app" / "src" / "completa"
RES = MAIN / "res"
AND = "{http://schemas.android.com/apk/res/android}"
APP = "{http://schemas.android.com/apk/res-auto}"

MANIFEST_MAIN = MAIN / "AndroidManifest.xml"
MANIFEST_COMPLETA = COMPLETA / "AndroidManifest.xml"


def testo(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def stringhe() -> dict:
    root = ET.parse(RES / "values" / "strings.xml").getroot()
    return {el.get("name"): (el.text or "") for el in root.iter("string")}


def strings_xml() -> str:
    return testo(RES / "values" / "strings.xml")


def layout(name: str) -> ET.Element:
    return ET.parse(RES / "layout" / name).getroot()


def permessi(path: Path) -> list:
    return [el.get(f"{AND}name") or "" for el in ET.parse(path).getroot().iter("uses-permission")]


class CompanionFeatureTest(unittest.TestCase):
    """Su Android 14+ senza <uses-feature> companion_device_setup l'app andava in crash
    all'apertura (MainActivity.onCreate): resta dichiarata, non obbligatoria."""

    def test_uses_feature_companion_non_obbligatoria(self):
        root = ET.parse(MANIFEST_MAIN).getroot()
        feature = [f for f in root.findall("uses-feature")
                   if f.get(f"{AND}name") == "android.software.companion_device_setup"]
        self.assertEqual(len(feature), 1)
        self.assertEqual(feature[0].get(f"{AND}required"), "false")


class PermessiTest(unittest.TestCase):
    """Elenco chiuso dei permessi: nessun permesso nuovo senza aggiornare qui."""

    def test_elenco_chiuso_dei_permessi(self):
        tutti = permessi(MANIFEST_MAIN) + permessi(MANIFEST_COMPLETA)
        self.assertEqual(sorted(set(tutti)), sorted([
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.WAKE_LOCK",
            "android.permission.SYSTEM_ALERT_WINDOW",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            "android.permission.MODIFY_AUDIO_SETTINGS",
            "android.permission.ACCESS_NETWORK_STATE",
            # Piano N° 21, fase B: chiusura dell'app provata nella «Prova app».
            "android.permission.KILL_BACKGROUND_PROCESSES",
            "android.permission.REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE",
            "android.permission."
            "REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND",
        ]))

    def test_nessun_allarme_esatto_ne_schermo_intero(self):
        # Piano N° 18 (allarme inesatto) e N° 39 (avviso senza full screen).
        for path in (MANIFEST_MAIN, MANIFEST_COMPLETA):
            with self.subTest(manifest=str(path)):
                self.assertFalse(any("EXACT_ALARM" in p for p in permessi(path)))
                self.assertNotIn("USE_FULL_SCREEN_INTENT", testo(path))
                self.assertNotIn("fullScreenIntent", testo(path))
                self.assertNotIn("launch_fallback", testo(path))


class DiagnosticaBranoTest(unittest.TestCase):
    """Piano N° 22: la diagnostica del brano non aggiunge manifest né testi."""

    def test_nessun_manifest_o_stringa_nuovi(self):
        for path in (MANIFEST_MAIN, MANIFEST_COMPLETA, RES / "values" / "strings.xml"):
            with self.subTest(path=str(path)):
                self.assertNotIn("TrackResume", testo(path))
                self.assertNotIn("track_resume", testo(path))


class ErroreSessioneTest(unittest.TestCase):
    """Piano N° 41: stato con il messaggio dell'app e fallback generico."""

    def test_testi_stato_con_messaggio_e_fallback(self):
        s = strings_xml()
        self.assertIn('name="status_session_error_message">%1$s: %2$s<', s)
        self.assertIn("errore dell\\'app</string>", s)


class SpotifyBroadcastTest(unittest.TestCase):
    """Piano N° 27: nota «Device Broadcast Status» nella schermata principale."""

    def test_nota_device_broadcast(self):
        s = strings_xml()
        self.assertIn('name="spotify_broadcast_note"', s)
        self.assertIn("Device Broadcast Status", s)
        self.assertIn("@+id/spotifyBroadcastNote", testo(RES / "layout" / "activity_main.xml"))


class AvvisoRipartenzaTest(unittest.TestCase):
    """Piano N° 39: testi della notifica e del canale «Avvio»."""

    def test_testi_casella_e_notifica(self):
        s = strings_xml()
        self.assertIn(">Avvio<", s)
        self.assertIn("Tocca per far ripartire %1$s", s)
        self.assertIn(
            "AlwaysMu non può aprire %1$s in background senza «Mostra sopra "
            "altre app». Tocca per riprovare adesso.",
            s,
        )


class AttivitaPonteTest(unittest.TestCase):
    """Piano N° 38: attività-ponte non esportata, trasparente, fuori dai recenti, senza permessi."""

    def test_attivita_e_tema(self):
        manifest = testo(MANIFEST_MAIN)
        att = [a for a in ET.parse(MANIFEST_MAIN).getroot().iter("activity")
               if a.get(f"{AND}name") == ".LaunchBridgeActivity"]
        self.assertEqual(1, len(att))
        self.assertEqual("false", att[0].get(f"{AND}exported"))
        self.assertEqual("true", att[0].get(f"{AND}excludeFromRecents"))
        self.assertEqual("@style/Theme.AlwaysMuBridge", att[0].get(f"{AND}theme"))
        self.assertEqual([], list(att[0].iter("intent-filter")))
        self.assertNotIn("DISABLE_KEYGUARD", manifest)
        temi = testo(RES / "values" / "themes.xml")
        self.assertIn('name="Theme.AlwaysMuBridge" parent="@android:style/Theme.Translucent.NoTitleBar"', temi)
        self.assertIn('<item name="android:windowAnimationStyle">@null</item>', temi)

    def test_non_tra_i_componenti_esportati(self):
        componenti = json.loads(testo(ROOT / "scripts" / "componenti-esportati.json"))
        for flavor in ("standard", "completa"):
            self.assertNotIn("com.alwaysmu.app.LaunchBridgeActivity", componenti[flavor])


class PlayDallaNotificaTest(unittest.TestCase):
    """Piano N° 12: solo la completa dichiara il listener delle notifiche."""

    def test_standard_senza_listener_delle_notifiche(self):
        completa = testo(MANIFEST_COMPLETA)
        self.assertNotIn("<uses-permission", completa)
        self.assertEqual(completa.count("<service"), 1)
        self.assertIn('android:name=".MediaListenerService"', completa)
        self.assertIn("pulsanti della notifica", completa)
        main_manifest = testo(MANIFEST_MAIN)
        self.assertNotIn("MediaListenerService", main_manifest)
        self.assertNotIn("BIND_NOTIFICATION_LISTENER_SERVICE", main_manifest)

    def test_componenti_esportati(self):
        componenti = json.loads(testo(ROOT / "scripts" / "componenti-esportati.json"))
        self.assertEqual(
            componenti["completa"],
            [
                "com.alwaysmu.app.MainActivity",
                "com.alwaysmu.app.BootReceiver",
                "com.alwaysmu.app.CompanionWakeService",
                "com.alwaysmu.app.AlwaysMuTileService",
                "com.alwaysmu.app.MediaListenerService",
                "androidx.profileinstaller.ProfileInstallReceiver",
            ],
        )
        self.assertNotIn("com.alwaysmu.app.MediaListenerService", componenti["standard"])

    def test_nessuna_casella_per_ricerca_vuota_e_play_dalla_notifica(self):
        # Piani N° 12 e 13: niente opzioni per app, ricerca vuota per dispositivo, Play sempre nella completa.
        main = testo(RES / "layout" / "activity_main.xml")
        for tolto in ("playFromSearch", "notificationPlay"):
            self.assertNotIn(tolto, main)
        s = strings_xml()
        for tolta in ("play_from_search", "play_from_search_note", "notification_play", "notification_play_note"):
            self.assertNotIn(f'<string name="{tolta}">', s)

    def test_testi_permessi_e_metodo(self):
        s = strings_xml()
        self.assertIn('<string name="method_notification">Play dalla notifica</string>', s)
        self.assertIn(
            "Così AlwaysMu vede le app musicali attive e preme play su quella giusta. "
            "Per il Play dalla notifica guarda solo i pulsanti delle notifiche dell\\'app scelta; "
            "non legge il contenuto delle altre notifiche.",
            s,
        )
        self.assertNotIn("non legge le tue notifiche", s)


def by_id(root: ET.Element, view_id: str) -> ET.Element:
    for el in root.iter():
        if el.get(f"{AND}id") in (f"@+id/{view_id}", f"@id/{view_id}"):
            return el
    raise AssertionError(f"id {view_id} non trovato nel layout")


ANDROID = AND


class PaginaSceltaTest(unittest.TestCase):
    """Piano N° 33: pagina scelta (backup, <queries> VIEW https, campo, testi)."""

    def setUp(self):
        self.main = layout("activity_main.xml")
        self.testi = stringhe()

    def test_backup_e_trasferimento_escludono_url(self):
        backup = (RES / "xml" / "backup_rules.xml").read_text(encoding="utf-8")
        self.assertEqual(1, backup.count('path="alwaysmu_urls.xml"'))
        extraction = (RES / "xml" / "data_extraction_rules.xml").read_text(encoding="utf-8")
        # Cloud e trasferimento: entrambe le sezioni escludono il file.
        self.assertEqual(2, extraction.count('path="alwaysmu_urls.xml"'))
        root = ET.parse(RES / "xml" / "data_extraction_rules.xml").getroot()
        for sezione in ("cloud-backup", "device-transfer"):
            paths = {
                el.get("path") for el in root.find(sezione).iter("exclude")
            }
            self.assertIn("alwaysmu_urls.xml", paths, sezione)
            self.assertIn("alwaysmu_diag.xml", paths, sezione)

    def test_manifest_queries_view_https_nessun_permesso_o_componente(self):
        root = ET.parse(MAIN / "AndroidManifest.xml").getroot()
        permessi = {el.get(f"{AND}name") for el in root.iter("uses-permission")}
        # 12 con KILL_BACKGROUND_PROCESSES (Piano N° 21, fase B).
        self.assertEqual(12, len(permessi))
        trovata = False
        for intent in root.find("queries").iter("intent"):
            azioni = {el.get(f"{AND}name") for el in intent.iter("action")}
            categorie = {el.get(f"{AND}name") for el in intent.iter("category")}
            schemi = {el.get(f"{AND}scheme") for el in intent.iter("data")}
            if azioni == {"android.intent.action.VIEW"}:
                trovata = True
                self.assertEqual({"android.intent.category.BROWSABLE"}, categorie)
                self.assertEqual({"https"}, schemi)
        self.assertTrue(trovata)
        completa = (ROOT / "app" / "src" / "completa" / "AndroidManifest.xml").read_text(
            encoding="utf-8"
        )
        self.assertNotIn("VIEW", completa)
        self.assertNotIn("<uses-permission", completa)
        baseline = (MAIN / "baseline-prof.txt").read_text(encoding="utf-8")
        self.assertNotIn("UrlFallback", baseline)
        self.assertNotIn("browserUrl", baseline)

    def test_campo_dopo_checkbox_prima_compatibilita(self):
        ids = [
            el.get(f"{AND}id").removeprefix("@+id/")
            for el in self.main.iter()
            if el.get(f"{AND}id")
        ]
        self.assertLess(ids.index("offlineContent"), ids.index("browserUrlLayout"))
        self.assertLess(ids.index("browserUrlLayout"), ids.index("browserUrlSave"))
        self.assertLess(ids.index("browserUrlDelete"), ids.index("compatTryButton"))
        layout_el = by_id(self.main, "browserUrlLayout")
        self.assertEqual(
            "@style/Widget.Material3.TextInputLayout.OutlinedBox",
            layout_el.get("style"),
        )
        self.assertEqual("@string/browser_url_hint", layout_el.get(f"{AND}hint"))
        self.assertEqual("true", layout_el.get(f"{APP}errorEnabled"))
        campo = by_id(self.main, "browserUrlInput")
        self.assertEqual("textUri", campo.get(f"{AND}inputType"))
        self.assertEqual("true", campo.get(f"{AND}singleLine"))
        self.assertEqual("actionDone", campo.get(f"{AND}imeOptions"))
        self.assertEqual("no", campo.get(f"{AND}importantForAutofill"))
        for view_id in ("browserUrlSave", "browserUrlDelete"):
            pulsante = by_id(self.main, view_id)
            self.assertGreaterEqual(float(pulsante.get(f"{AND}minHeight")[:-2]), 48)
        self.assertEqual("false", by_id(self.main, "browserUrlDelete").get(f"{AND}enabled"))
        self.assertEqual(
            "polite", by_id(self.main, "browserUrlStatus").get(f"{AND}accessibilityLiveRegion")
        )
    def test_testi_nota_conferma_errori(self):
        self.assertEqual("Pagina da aprire", self.testi["browser_url_hint"])
        self.assertIn("Indirizzo http o https", self.testi["browser_url_note"])
        self.assertIn("radio web", self.testi["browser_url_note"])
        self.assertIn("senza pagina apre", self.testi["browser_url_note"].lower())
        self.assertEqual(
            "Aprire questa pagina automaticamente?",
            self.testi["browser_url_confirm_title"],
        )
        messaggio = self.testi["browser_url_confirm_message"]
        for atteso in (
            "sostituire o ricaricare la scheda", "perdere posizione",
            "musica potrebbe comunque non partire", "solo su questo telefono",
            "non finisce nel registro",
        ):
            self.assertIn(atteso, messaggio, atteso)
        self.assertEqual("Non attivare", self.testi["browser_url_confirm_cancel"])
        self.assertEqual("Salva e attiva", self.testi["browser_url_confirm_save"])
        self.assertIn("Cancella pagina", self.testi["browser_url_error_empty"])
        self.assertIn("http", self.testi["browser_url_error_scheme"])
        self.assertEqual(
            "Nessuna musica: apro la pagina scelta in %1$s…",
            self.testi["status_opening_chosen_page"],
        )
        # Nessuna interpolazione di indirizzo/host nei testi di stato/registro.
        self.assertNotIn("%2$s", self.testi["status_opening_chosen_page"])

    def test_testi_riga_u_e_brave(self):
        self.assertIn("pagina da aprire per Brave", self.testi["compat_brave_note"])
        self.assertIn("pagina non impostata", self.testi["compat_detail_url_page_not_set"])


class AppMusicalePredefinitaTest(unittest.TestCase):
    """Piano N° 42: <queries> MAIN + APP_MUSIC senza QUERY_ALL_PACKAGES, testi."""

    def test_queries_app_music_senza_query_all_packages(self):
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

    def test_stringhe_italiane(self):
        testi = stringhe()
        self.assertEqual("App musicale predefinita del telefono", testi["default_music_app"])
        self.assertEqual(
            "App musicale predefinita del telefono, ora %1$s", testi["default_music_app_resolved"]
        )
        self.assertIn("nessuna impostata", testi["default_music_app_none"])
        self.assertIn("AlwaysMu stesso", testi["default_music_app_self"])
        self.assertIn("senza icona nel launcher", testi["default_music_app_resolved_no_launcher"])
        self.assertIn("senza icona nel launcher", testi["default_music_app_no_launcher"])
        self.assertIn("solo inviarle comandi senza aprirla", testi["status_default_music_app_no_launcher"])
        self.assertNotIn("non è installata", testi["status_default_music_app_no_launcher"])
        self.assertEqual(
            "Come le impostazioni generali, %1$s", testi["device_app_global_default"]
        )
        for nome in (
            "status_default_music_app_none",
            "status_default_music_app_self",
            "status_default_music_app_chooser",
        ):
            self.assertIn("non avvio nulla", testi[nome])



class AppComandabiliTest(unittest.TestCase):
    """Piano N° 42: <queries> e permessi invariati, testi del sottotitolo."""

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
                "android.permission.KILL_BACKGROUND_PROCESSES",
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

    def test_stringhe_italiane_condizionali(self):
        testi = stringhe()
        self.assertEqual("comandabile senza aprirla", testi["app_picker_commandable"])
        self.assertEqual(r"ripresa senza aprire l\'app", testi["app_capability_resume"])
        self.assertEqual("tasto diretto", testi["app_capability_direct_button"])
        self.assertEqual("ricerca vuota", testi["app_capability_empty_search"])
        self.assertEqual(
            "ricerca vuota, non scelta nel dispositivo", testi["app_capability_empty_search_off"]
        )
        self.assertIn("Unica app nota installata", testi["first_run_commandable_suggestion"])
        self.assertIn("Non viene scelta da sola", testi["first_run_commandable_suggestion"])
        self.assertIn(r"È già l\'app scelta", testi["first_run_commandable_selected"])



class CompatibilitaTest(unittest.TestCase):
    """Piano N° 21: Activity non esportata, backup, layout e testi."""

    def test_backup_solo_url_esclusi_piano33(self):
        for name in ("backup_rules.xml", "data_extraction_rules.xml"):
            testo = (RES / "xml" / name).read_text(encoding="utf-8")
            self.assertNotIn("compat", testo, name)
            self.assertIn("alwaysmu_devices.xml", testo, name)
            self.assertIn("alwaysmu_shortcuts.xml", testo, name)
            # Piano N° 33: pagine scelte fuori da backup e trasferimento.
            self.assertIn("alwaysmu_urls.xml", testo, name)
            # Piano N° 7: il registro ha i nomi dei dispositivi, la diagnostica resta sul telefono.
            self.assertIn('path="alwaysmu_diag.xml"', testo, name)

    def test_activity_non_esportata_parent_main(self):
        root = ET.parse(MAIN / "AndroidManifest.xml").getroot()
        activities = {
            el.get(f"{AND}name"): el for el in root.iter("activity")
        }
        compat = activities[".CompatibilityActivity"]
        self.assertEqual("false", compat.get(f"{AND}exported"))
        self.assertEqual(".MainActivity", compat.get(f"{AND}parentActivityName"))
        self.assertEqual([], list(compat.iter("intent-filter")))
        # «Prova app» (Piano N° 21, fase B): non esportata, senza filtri, aperta da «Prova questa app».
        trial = activities[".AppTrialActivity"]
        self.assertEqual("false", trial.get(f"{AND}exported"))
        self.assertEqual(".CompatibilityActivity", trial.get(f"{AND}parentActivityName"))
        self.assertEqual([], list(trial.iter("intent-filter")))
        # Schermata «Registro» (Piano N° 7): non esportata, senza filtri, aperta da «Ultimi comandi».
        log = activities[".EventLogActivity"]
        self.assertEqual("false", log.get(f"{AND}exported"))
        self.assertEqual(".MainActivity", log.get(f"{AND}parentActivityName"))
        self.assertEqual([], list(log.iter("intent-filter")))

    def test_nessun_permesso_o_componente_nuovo_query_solo_view_https(self):
        root = ET.parse(MAIN / "AndroidManifest.xml").getroot()
        permessi = {el.get(f"{AND}name") for el in root.iter("uses-permission")}
        # 12 con KILL_BACKGROUND_PROCESSES (Piano N° 21, fase B).
        self.assertEqual(12, len(permessi))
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
            self.assertNotIn("com.alwaysmu.app.AppTrialActivity", componenti[flavor])
            self.assertNotIn("com.alwaysmu.app.EventLogActivity", componenti[flavor])
        completa = (ROOT / "app" / "src" / "completa" / "AndroidManifest.xml").read_text(
            encoding="utf-8"
        )
        self.assertNotIn("CompatibilityActivity", completa)
        self.assertNotIn("<uses-permission", completa)

    def test_pulsante_in_app_musicale_sotto_checkbox(self):
        main = layout("activity_main.xml")
        ids = [
            el.get(f"{AND}id").removeprefix("@+id/")
            for el in main.iter()
            if el.get(f"{AND}id")
        ]
        self.assertLess(ids.index("offlineContent"), ids.index("compatTryButton"))
        # Piano N° 59: le opzioni dell'app stanno in «Avanzate», prima di «Risveglio».
        self.assertLess(ids.index("compatTryButton"), ids.index("sectionCompanion"))
        button = by_id(main, "compatTryButton")
        self.assertEqual("@string/compat_try_button", button.get(f"{AND}text"))
        self.assertGreaterEqual(float(button.get(f"{AND}minHeight")[:-2]), 48)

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

    def test_testi_azzeramento_diagnostica(self):
        testi = stringhe()
        # Niente finestra di conferma (Piano N° 60): il pulsante e la snackbar con «Annulla»
        # nominano i controlli di compatibilità.
        self.assertNotIn("diag_reset_confirm", testi)
        self.assertIn("controlli", testi["diag_reset"])
        self.assertIn("controlli", testi["diag_reset_done"])


class ScorciatoieTest(unittest.TestCase):
    """Piano N° 64: tre scorciatoie statiche verso MainActivity, testi italiani."""

    AZIONI = {
        "check_now": ("com.alwaysmu.app.shortcut.CHECK_NOW", "shortcut_controlla_ora"),
        "pause_1h": ("com.alwaysmu.app.shortcut.PAUSE_1H", "shortcut_pausa_1h"),
        "stop": ("com.alwaysmu.app.shortcut.STOP", "shortcut_ferma"),
    }

    def test_meta_data_su_main_activity(self):
        root = ET.parse(MANIFEST_MAIN).getroot()
        main = next(
            el for el in root.iter("activity") if el.get(f"{AND}name") == ".MainActivity"
        )
        meta = [
            (el.get(f"{AND}name"), el.get(f"{AND}resource")) for el in main.iter("meta-data")
        ]
        self.assertEqual([("android.app.shortcuts", "@xml/shortcuts")], meta)
        nomi = {el.get(f"{AND}name") for el in root.iter("activity")}
        self.assertNotIn(".ShortcutActivity", nomi)

    def test_tre_scorciatoie_statiche_verso_main_activity(self):
        root = ET.parse(RES / "xml" / "shortcuts.xml").getroot()
        scorciatoie = list(root.iter("shortcut"))
        self.assertEqual(list(self.AZIONI), [el.get(f"{AND}shortcutId") for el in scorciatoie])
        for el in scorciatoie:
            sid = el.get(f"{AND}shortcutId")
            azione, testo = self.AZIONI[sid]
            with self.subTest(shortcut=sid):
                self.assertEqual(f"@string/{testo}", el.get(f"{AND}shortcutShortLabel"))
                self.assertEqual(f"@string/{testo}_long", el.get(f"{AND}shortcutLongLabel"))
                intenti = list(el.iter("intent"))
                self.assertEqual(1, len(intenti))
                self.assertEqual(azione, intenti[0].get(f"{AND}action"))
                self.assertEqual("com.alwaysmu.app", intenti[0].get(f"{AND}targetPackage"))
                self.assertEqual(
                    "com.alwaysmu.app.MainActivity", intenti[0].get(f"{AND}targetClass")
                )

    def test_testi(self):
        testi = stringhe()
        self.assertEqual("Controlla ora", testi["shortcut_controlla_ora"])
        self.assertEqual("Pausa 1 ora", testi["shortcut_pausa_1h"])
        self.assertEqual("Pausa di 1 ora", testi["shortcut_pausa_1h_long"])
        self.assertEqual("Ferma", testi["shortcut_ferma"])
        self.assertEqual("Scorciatoia non più disponibile: toglila dalla Home", testi["shortcut_disabled"])
        self.assertIn("Controlla ora, Pausa 1 ora e Ferma", testi["shortcut_note"])
