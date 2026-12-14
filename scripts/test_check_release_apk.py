"""Test di scripts/check_release_apk.py: python3 -m unittest discover -s scripts"""

import copy
import json
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

import check_release_apk as c

FIXTURES = Path(__file__).parent / "test_fixtures"
# Impronta SHA-256 del certificato in app/debug.keystore (keytool -list -v).
KEYSTORE_FP = "4B:0F:F5:5D:97:56:76:58:01:B0:0E:96:7E:1B:84:3B:98:37:78:B5:9D:32:30:25:55:89:E6:E2:D9:12:50:49"


def release_evidence() -> dict:
    return json.loads((FIXTURES / "rea-firma-1.0.11.json").read_text(encoding="utf-8"))


class FirmaTest(unittest.TestCase):
    def test_release_1_0_11_firmata_con_debug_keystore(self):
        errors = c.check_signature("1.0.11", release_evidence(), c.normalize_fingerprint(KEYSTORE_FP))
        self.assertEqual(errors, [])

    def test_formato_keytool_e_rea_si_equivalgono(self):
        self.assertEqual(
            c.normalize_fingerprint("4B:0F:F5"), c.normalize_fingerprint(" 4b0ff5 ")
        )

    def test_altra_chiave_fa_fallire(self):
        ev = release_evidence()
        ev["normalized_result"]["schemes"]["v2"]["signers"][0]["certificate"]["sha256_fingerprint"] = "ab" * 32
        errors = c.check_signature("nuovo", ev, c.normalize_fingerprint(KEYSTORE_FP))
        self.assertEqual(len(errors), 1)
        self.assertIn("atteso", errors[0])

    def test_due_firmatari_diversi_fanno_fallire(self):
        ev = release_evidence()
        schemes = ev["normalized_result"]["schemes"]
        v3 = copy.deepcopy(schemes["v2"])
        v3["signers"][0]["certificate"]["sha256_fingerprint"] = "cd" * 32
        schemes["v3"] = v3
        errors = c.check_signature("nuovo", ev, c.normalize_fingerprint(KEYSTORE_FP))
        self.assertTrue(any("firmato con" in e for e in errors))

    def test_digest_non_coerente_fa_fallire(self):
        ev = release_evidence()
        ev["normalized_result"]["posture"]["self_consistent"] = False
        errors = c.check_signature("nuovo", ev, c.normalize_fingerprint(KEYSTORE_FP))
        self.assertTrue(any("digest" in e for e in errors))

    def test_apk_non_firmato_fa_fallire(self):
        ev = release_evidence()
        for scheme in ev["normalized_result"]["schemes"].values():
            scheme["present"] = False
        errors = c.check_signature("nuovo", ev, c.normalize_fingerprint(KEYSTORE_FP))
        self.assertTrue(any("nessun certificato" in e for e in errors))


MERGED = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.alwaysmu.app">
  <application>
    <activity android:name="com.alwaysmu.app.MainActivity" android:exported="true">
      <intent-filter><action android:name="android.intent.action.MAIN"/></intent-filter>
    </activity>
    <service android:name="com.alwaysmu.app.MusicWatchdogService" android:exported="false"/>
    <receiver android:name=".BootReceiver" android:exported="true">
      <intent-filter><action android:name="android.intent.action.BOOT_COMPLETED"/></intent-filter>
    </receiver>
    <service android:name=".CompanionWakeService" android:exported="true"
        android:permission="android.permission.BIND_COMPANION_DEVICE_SERVICE">
      <intent-filter><action android:name="android.companion.CompanionDeviceService"/></intent-filter>
    </service>
    <service android:name=".AlwaysMuTileService" android:exported="true"
        android:permission="android.permission.BIND_QUICK_SETTINGS_TILE">
      <intent-filter><action android:name="android.service.quicksettings.action.QS_TILE"/></intent-filter>
    </service>
    <provider android:name="androidx.startup.InitializationProvider" android:exported="false"/>
    <receiver android:name="androidx.profileinstaller.ProfileInstallReceiver" android:exported="true"
        android:permission="android.permission.DUMP">
      <intent-filter><action android:name="androidx.profileinstaller.action.INSTALL_PROFILE"/></intent-filter>
    </receiver>
    {extra}
  </application>
</manifest>
"""

ALLOWED = json.loads((Path(__file__).parent / "componenti-esportati.json").read_text(encoding="utf-8"))


class ComponentiTest(unittest.TestCase):
    def test_manifest_standard_attuale_passa(self):
        found = c.exported_components(MERGED.format(extra=""), "com.alwaysmu.app")
        self.assertEqual(
            found,
            {
                "com.alwaysmu.app.MainActivity",
                "com.alwaysmu.app.BootReceiver",
                "com.alwaysmu.app.CompanionWakeService",
                "com.alwaysmu.app.AlwaysMuTileService",
                "androidx.profileinstaller.ProfileInstallReceiver",
            },
        )
        self.assertEqual(c.check_components("standard", found, ALLOWED), [])

    def test_servizio_esportato_in_piu_fa_fallire(self):
        extra = '<service android:name=".MediaListenerService" android:exported="true"/>'
        found = c.exported_components(MERGED.format(extra=extra), "com.alwaysmu.app")
        self.assertEqual(c.check_components("completa", found, ALLOWED), [])
        errors = c.check_components("standard", found, ALLOWED)
        self.assertEqual(len(errors), 1)
        self.assertIn("MediaListenerService", errors[0])

    def test_libreria_con_intent_filter_senza_exported_conta_come_esportata(self):
        extra = (
            '<receiver android:name="com.example.lib.SomeReceiver">'
            '<intent-filter><action android:name="x"/></intent-filter></receiver>'
        )
        found = c.exported_components(MERGED.format(extra=extra), "com.alwaysmu.app")
        self.assertIn("com.example.lib.SomeReceiver", found)
        self.assertEqual(len(c.check_components("standard", found, ALLOWED)), 1)

    def test_componente_sparito_viene_segnalato(self):
        found = {
            "com.alwaysmu.app.MainActivity",
            "com.alwaysmu.app.CompanionWakeService",
            "com.alwaysmu.app.AlwaysMuTileService",
            "androidx.profileinstaller.ProfileInstallReceiver",
        }
        errors = c.check_components("standard", found, ALLOWED)
        self.assertEqual(len(errors), 1)
        self.assertIn("BootReceiver", errors[0])

    def test_predictive_back_attivo_nel_manifest(self):
        # Piano N° 66: enableOnBackInvokedCallback sul tag application del manifest vero.
        manifest = Path(__file__).parent.parent / "app" / "src" / "main" / "AndroidManifest.xml"
        app = ET.parse(manifest).getroot().find("application")
        self.assertIsNotNone(app)
        attr = "{http://schemas.android.com/apk/res/android}enableOnBackInvokedCallback"
        self.assertEqual(app.get(attr), "true")

    def test_manifest_del_sorgente_corrisponde_all_elenco(self):
        # Manifest veri della repo: main per la standard, main + completa per la completa.
        app = Path(__file__).parent.parent / "app" / "src"
        main = c.exported_components((app / "main" / "AndroidManifest.xml").read_text(encoding="utf-8"), "com.alwaysmu.app")
        extra = c.exported_components((app / "completa" / "AndroidManifest.xml").read_text(encoding="utf-8"), "com.alwaysmu.app")
        lib = {"androidx.profileinstaller.ProfileInstallReceiver"}  # aggiunto dal manifest unito di androidx
        self.assertIn("com.alwaysmu.app.CompanionWakeService", main)
        self.assertEqual(c.check_components("standard", main | lib, ALLOWED), [])
        self.assertEqual(c.check_components("completa", main | extra | lib, ALLOWED), [])



class DexoptTest(unittest.TestCase):
    OK = {"assets/dexopt/baseline.prof": 1200, "assets/dexopt/baseline.profm": 80}

    def test_profilo_presente(self):
        self.assertEqual(c.dexopt_errors("standard", self.OK), [])

    def test_manca_profm(self):
        entries = {"assets/dexopt/baseline.prof": 1200}
        errors = c.dexopt_errors("standard", entries)
        self.assertEqual(len(errors), 1)
        self.assertIn("baseline.profm", errors[0])

    def test_profilo_vuoto(self):
        entries = dict(self.OK, **{"assets/dexopt/baseline.prof": 0})
        errors = c.dexopt_errors("standard", entries)
        self.assertEqual(len(errors), 1)
        self.assertIn("vuoto", errors[0])

    def test_nessun_file(self):
        self.assertEqual(len(c.dexopt_errors("standard", {})), 2)


class ManifestReleaseTest(unittest.TestCase):
    BASE = {"package": "com.alwaysmu.app", "debuggable": False, "version_code": 12}
    PKG = "com.alwaysmu.app"

    def test_aggiornamento_valido(self):
        prev = {"package": self.PKG, "version_code": 11}
        self.assertEqual(c.manifest_errors("standard", self.BASE, self.PKG, prev), [])

    def test_senza_precedente_nessun_controllo_di_versione(self):
        self.assertEqual(c.manifest_errors("standard", self.BASE, self.PKG, None), [])

    def test_stessa_versione_o_piu_bassa_non_si_installa_sopra(self):
        for old in (12, 13):
            prev = {"package": self.PKG, "version_code": old}
            errors = c.manifest_errors("standard", self.BASE, self.PKG, prev)
            self.assertEqual(len(errors), 1, old)
            self.assertIn("aggiornamento", errors[0])

    def test_apk_debuggable_rifiutata(self):
        errors = c.manifest_errors("standard", dict(self.BASE, debuggable=True), self.PKG, None)
        self.assertEqual(len(errors), 1)
        self.assertIn("debuggable", errors[0])

    def test_pacchetto_diverso(self):
        bad = dict(self.BASE, package="com.alwaysmu.app.benchmark")
        errors = c.manifest_errors("standard", bad, self.PKG, None)
        self.assertEqual(len(errors), 1)
        self.assertIn("pacchetto", errors[0])

    def test_precedente_con_altro_pacchetto(self):
        prev = {"package": "altro.app", "version_code": 1}
        self.assertTrue(c.manifest_errors("standard", self.BASE, self.PKG, prev))

    def test_vecchia_apk_debug_1_0_11_viene_rifiutata(self):
        import axml
        manifest = axml.parse_manifest((FIXTURES / "alwaysmu-1.0.11-AndroidManifest.xml").read_bytes())
        errors = c.manifest_errors("1.0.11", manifest, self.PKG, None)
        self.assertEqual(len(errors), 1)
        self.assertIn("debuggable", errors[0])


def manifest_release_bytes() -> bytes:
    """Il manifest 1.0.11 con debuggable = false (dato booleano dell'attributo azzerato)."""
    import struct
    data = bytearray((FIXTURES / "alwaysmu-1.0.11-AndroidManifest.xml").read_bytes())
    res_ids: list[int] = []
    strings_chunk = None
    pos = 8
    while pos + 8 <= len(data):
        kind, header, size = struct.unpack_from("<HHI", data, pos)
        if kind == 0x0180:
            res_ids = list(struct.unpack_from(f"<{(size - header) // 4}I", data, pos + header))
        elif kind == 0x0102:
            attr_start, attr_size, attr_count = struct.unpack_from("<HHH", data, pos + 24)
            for i in range(attr_count):
                a = pos + 16 + attr_start + i * attr_size
                name_idx = struct.unpack_from("<I", data, a + 4)[0]
                if name_idx < len(res_ids) and res_ids[name_idx] == 0x0101000F:
                    struct.pack_into("<I", data, a + 16, 0)
                    strings_chunk = a
        pos += size
    assert strings_chunk is not None, "attributo debuggable non trovato nel fixture"
    return bytes(data)


class CmdReleaseTest(unittest.TestCase):
    def _apk(self, d: str, name: str, manifest: bytes, dexopt: dict[str, bytes]) -> Path:
        import zipfile
        apk = Path(d) / name
        with zipfile.ZipFile(apk, "w") as z:
            z.writestr("AndroidManifest.xml", manifest)
            for entry, content in dexopt.items():
                z.writestr(entry, content)
        return apk

    PROFILE = {"assets/dexopt/baseline.prof": b"prof", "assets/dexopt/baseline.profm": b"profm"}

    def test_manifest_di_prova_non_e_debuggable(self):
        import axml
        r = axml.parse_manifest(manifest_release_bytes())
        self.assertIs(r["debuggable"], False)
        self.assertEqual(r["version_code"], 11)

    def test_apk_debug_senza_profilo_fallisce_e_file_mancante_da_2(self):
        import tempfile
        with tempfile.TemporaryDirectory() as d:
            apk = self._apk(d, "x.apk", (FIXTURES / "alwaysmu-1.0.11-AndroidManifest.xml").read_bytes(), {})
            self.assertEqual(c.main(["release", f"standard={apk}"]), 1)
            self.assertEqual(c.main(["release", f"standard={Path(d) / 'manca.apk'}"]), 2)

    def test_release_senza_profilo_fallisce(self):
        import tempfile
        with tempfile.TemporaryDirectory() as d:
            apk = self._apk(d, "x.apk", manifest_release_bytes(), {})
            self.assertEqual(c.main(["release", f"standard={apk}"]), 1)

    def test_release_con_profilo_vuoto_fallisce(self):
        import tempfile
        with tempfile.TemporaryDirectory() as d:
            vuoto = dict(self.PROFILE, **{"assets/dexopt/baseline.prof": b""})
            apk = self._apk(d, "x.apk", manifest_release_bytes(), vuoto)
            self.assertEqual(c.main(["release", f"standard={apk}"]), 1)

    def test_release_con_profilo_passa(self):
        import tempfile
        with tempfile.TemporaryDirectory() as d:
            apk = self._apk(d, "x.apk", manifest_release_bytes(), self.PROFILE)
            self.assertEqual(c.main(["release", f"standard={apk}", f"completa={apk}"]), 0)

    def test_precedente_con_stessa_versione_fallisce(self):
        import tempfile
        with tempfile.TemporaryDirectory() as d:
            apk = self._apk(d, "x.apk", manifest_release_bytes(), self.PROFILE)
            prev = self._apk(d, "prev.apk", (FIXTURES / "alwaysmu-1.0.11-AndroidManifest.xml").read_bytes(), {})
            self.assertEqual(c.main(["release", "--precedente", str(prev), f"standard={apk}"]), 1)


class BuildApkTest(unittest.TestCase):
    """Guardia sul workflow che pubblica le release (Piano N° 65, D-65b)."""

    WORKFLOW = (Path(__file__).parent.parent / ".github" / "workflows" / "build-apk.yml").read_text(encoding="utf-8")

    def test_pubblica_apk_release_con_gli_stessi_nomi(self):
        w = self.WORKFLOW
        self.assertIn("assembleStandardRelease assembleCompletaRelease", w)
        self.assertNotIn("assembleStandardDebug", w)
        self.assertNotIn("assembleCompletaDebug", w)
        self.assertIn(
            "cp app/build/outputs/apk/standard/release/app-standard-release.apk "
            "AlwaysMu-1.0.${{ github.run_number }}.apk", w)
        self.assertIn(
            "cp app/build/outputs/apk/completa/release/app-completa-release.apk "
            "AlwaysMu-1.0.${{ github.run_number }}-completa.apk", w)

    def test_controlla_profilo_e_manifest_release(self):
        w = self.WORKFLOW
        self.assertIn("check_release_apk.py release", w)
        self.assertIn("manifest standardRelease", w)
        self.assertIn("branches: [main_claude, main]", w)

    def test_rilancio_della_stessa_esecuzione_non_fallisce(self):
        # Stesso run_number = stesso versionCode: il confronto con l'ultima release si salta.
        self.assertIn('PREV_NAME" != "AlwaysMu-1.0.${{ github.run_number }}.apk"', self.WORKFLOW)


if __name__ == "__main__":
    unittest.main()
