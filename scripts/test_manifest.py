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
        self.assertIn('name="status_session_error_message">%1$s: %2$s (non riavvio per %3$s', s)
        self.assertIn("errore dell\\'app (non riavvio per %2$s", s)


class SpotifyBroadcastTest(unittest.TestCase):
    """Piano N° 27: nota «Device Broadcast Status» nella schermata principale."""

    def test_nota_device_broadcast(self):
        s = strings_xml()
        self.assertIn('name="spotify_broadcast_note"', s)
        self.assertIn("Device Broadcast Status", s)
        self.assertIn("@+id/spotifyBroadcastNote", testo(RES / "layout" / "activity_main.xml"))


class AvvisoRipartenzaTest(unittest.TestCase):
    """Piano N° 39: casella nelle opzioni avanzate e testi della notifica."""

    def test_casella_nelle_avanzate(self):
        main = testo(RES / "layout" / "activity_main.xml")
        inizio = main.index('android:id="@+id/serviceAdvancedContent"')
        avanzate = main[inizio:main.index('android:id="@+id/quietHours"', inizio)]
        self.assertIn('android:id="@+id/launchFallbackNotification"', avanzate)
        self.assertIn("@string/launch_fallback_notification", avanzate)
        self.assertIn("@string/launch_fallback_notification_note", avanzate)

    def test_testi_casella_e_notifica(self):
        s = strings_xml()
        self.assertIn("Avvisami se non posso aprire l\\'app musicale", s)
        self.assertIn(
            "Se l\\'apertura in background è bloccata, mostro una notifica: "
            "toccandola riprovo subito. In pausa, in chiamata o nelle ore di "
            "silenzio il tocco non avvia la musica.",
            s,
        )
        self.assertIn(">Ripartenza musica<", s)
        self.assertIn("Tocca per far ripartire %1$s", s)
        self.assertIn(
            "AlwaysMu non può aprire %1$s in background senza «Mostra sopra "
            "altre app». Tocca per riprovare adesso.",
            s,
        )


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
        import json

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

    def test_casella_dopo_ricerca_vuota_nascosta_di_default(self):
        main = testo(RES / "layout" / "activity_main.xml")
        self.assertLess(main.index("@+id/playFromSearch"), main.index("@+id/notificationPlay"))
        blocco = main[main.index("@+id/notificationPlay"):]
        blocco = blocco[:blocco.index("/>")]
        self.assertIn('android:visibility="gone"', blocco)
        self.assertIn("@string/notification_play", blocco)

    def test_testi_permessi_e_metodo(self):
        s = strings_xml()
        self.assertIn(
            "Se la sessione non basta, premi Play sulla notifica multimediale di questa app "
            "(solo versione completa: AlwaysMu guarda solo i pulsanti della notifica di questa "
            "app, una volta per tentativo e mai durante una chiamata)",
            s,
        )
        self.assertIn('<string name="method_notification">Play dalla notifica</string>', s)
        self.assertIn(
            "Così AlwaysMu vede le app musicali attive e preme play su quella giusta. "
            "Solo se accendi l\\'opzione per un\\'app, guarda i pulsanti della sua notifica "
            "multimediale; non legge il contenuto delle altre notifiche.",
            s,
        )
        self.assertNotIn("non legge le tue notifiche", s)
