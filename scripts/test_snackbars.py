"""Guardie sulle snackbar con annullamento/riprova (Piano N° 60):
python3 -m unittest discover -s scripts

Verifica senza telefono i quattro casi e nient'altro: «Annulla» su
Dimentica/Ripristina in «Dispositivi» (snapshot esatto prima della
rimozione, mai il nome del dispositivo, altoparlante solo scelte del
profilo), «Annulla» sul salvataggio delle ore di silenzio solo se
cambiato, «Annulla» sul salto della prima configurazione senza annuncio
duplicato e «Riprova» sulla rigenerazione scorciatoie fallita, solo al
tocco. Presentazione: Snackbar.make sulla radice, niente
CoordinatorLayout, una alla volta, dismiss in onPause, colori Material
di default, nessun annuncio TalkBack aggiuntivo. La logica (decide,
restoreDevice, canUndoQuietHours) è nei test JVM SnackbarPolicyTest.
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
RES = MAIN / "res"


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
        self.policy = sorgente("SnackbarPolicy.kt")

    def test_policy_pura_senza_android(self):
        self.assertNotIn("import android", self.policy)
        self.assertNotIn("import androidx", self.policy)
        self.assertNotIn("com.google.android.material", self.policy)

    def test_casi_azioni_e_durata(self):
        for caso in (
            "DEVICE_FORGET",
            "QUIET_HOURS_SAVE",
            "FIRST_RUN_SKIP",
            "SHORTCUT_REGENERATE_FAILED",
        ):
            self.assertIn(caso, self.policy)
        self.assertIn("enum class SnackbarActionKind { UNDO, RETRY }", self.policy)
        self.assertIn("durationMs: Int = 12_000", self.policy)
        decide = corpo(self.policy, "fun decide(case: SnackbarCase, changed: Boolean): SnackbarPlan?")
        self.assertIn("if (!changed) return null", decide)
        self.assertIn("SnackbarCase.SHORTCUT_REGENERATE_FAILED -> SnackbarActionKind.RETRY", decide)

    def test_restore_e_can_undo(self):
        restore = corpo(
            self.policy,
            "fun restoreDevice(book: List<DeviceProfile>, snapshot: DeviceProfile): List<DeviceProfile>?",
        )
        # Assente ma rubrica piena: rifiuto, nessuno sfratto.
        self.assertIn("book.size >= DeviceProfiles.MAX_DEVICES", restore)
        self.assertIn("DeviceProfiles.put(book, snapshot)", restore)
        # Ricreato di default: snapshot con la chiave corrente.
        self.assertIn("snapshot.copy(key = current.key)", restore)
        self.assertIn(
            "fun canUndoQuietHours(current: QuietHours, savedNew: QuietHours): Boolean",
            self.policy,
        )
        self.assertIn("current == savedNew", self.policy)


class PresentazioneTest(unittest.TestCase):
    def setUp(self):
        self.main = sorgente("MainActivity.kt")
        self.devices = sorgente("DevicesActivity.kt")

    def test_make_sulla_radice_senza_coordinator(self):
        self.assertIn("Snackbar.make(findViewById(R.id.root), messageRes, plan.durationMs)", self.main)
        self.assertIn(
            "Snackbar.make(findViewById(R.id.devicesRoot), messageRes, plan.durationMs)",
            self.devices,
        )
        # Nessun CoordinatorLayout vero (la parola nei commenti non conta):
        # niente import/classe nel codice, niente tag nei layout.
        for path in KT.glob("*.kt"):
            self.assertNotIn(
                "androidx.coordinatorlayout", path.read_text(encoding="utf-8"), path.name
            )
        for path in (RES / "layout").glob("*.xml"):
            self.assertNotIn("CoordinatorLayout", path.read_text(encoding="utf-8"), path.name)

    def test_helper_per_attivita_una_alla_volta_colori_default(self):
        for code in (self.main, self.devices):
            helper = corpo(
                code,
                "private fun showActionSnackbar(plan: SnackbarPlan, messageRes: Int, onAction: () -> Unit)",
            )
            # La precedente si chiude prima di crearne una nuova.
            self.assertLess(helper.index("activeSnackbar?.dismiss()"), helper.index("Snackbar.make"))
            self.assertIn("activeSnackbar = snackbar", helper)
            self.assertIn("snackbar.show()", helper)
            self.assertIn("SnackbarActionKind.UNDO -> R.string.snackbar_undo", helper)
            self.assertIn("SnackbarActionKind.RETRY -> R.string.snackbar_retry", helper)
            # Colori Material di default, nessun annuncio aggiuntivo.
            for vietato in (
                "setBackgroundTint",
                "setTextColor",
                "setActionTextColor",
                "announceForAccessibility",
            ):
                self.assertNotIn(vietato, helper)
            self.assertIn("private var activeSnackbar: Snackbar? = null", code)

    def test_dismiss_in_on_pause(self):
        for code in (self.main, self.devices):
            on_pause = corpo(code, "override fun onPause()")
            self.assertIn("activeSnackbar?.dismiss()", on_pause)
            self.assertIn("activeSnackbar = null", on_pause)

    def test_solo_i_quattro_casi(self):
        self.assertEqual(self.devices.count("SnackbarPolicy.decide("), 1)
        self.assertIn("SnackbarCase.DEVICE_FORGET", self.devices)
        self.assertEqual(self.main.count("SnackbarPolicy.decide("), 3)
        for caso in ("QUIET_HOURS_SAVE", "FIRST_RUN_SKIP", "SHORTCUT_REGENERATE_FAILED"):
            self.assertIn(f"SnackbarCase.{caso}", self.main)
        # Nessun'altra attività usa snackbar.
        for path in KT.glob("*.kt"):
            if path.name not in ("MainActivity.kt", "DevicesActivity.kt", "SnackbarPolicy.kt"):
                self.assertNotIn("Snackbar", path.read_text(encoding="utf-8"), path.name)


class DispositiviTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("DevicesActivity.kt")
        self.forget = corpo(self.code, "private fun forget(key: DeviceKey)")

    def test_snapshot_esatto_prima_della_rimozione(self):
        ordine = [
            self.forget.index("val snapshot = DeviceProfiles.find(book, key)"),
            self.forget.index("DeviceProfiles.remove(book, stored)"),
            self.forget.index("SnackbarPolicy.decide(SnackbarCase.DEVICE_FORGET, changed = snapshot != null)"),
        ]
        self.assertEqual(ordine, sorted(ordine))

    def test_messaggi_senza_nome_e_conferma_intatta(self):
        self.assertIn("R.string.device_speaker_choices_reset", self.forget)
        self.assertIn("R.string.device_forgotten", self.forget)
        # Mai il nome del dispositivo nella snackbar o nel suo annullamento.
        for vietato in ("labelText", "row.name", "key.name", "snapshot.key.name"):
            self.assertNotIn(vietato, self.forget)
        conferma = corpo(self.code, "private fun confirmForget(key: DeviceKey, name: String)")
        self.assertIn("R.string.device_forget_confirm", conferma)
        self.assertIn(".setPositiveButton(R.string.device_forget) { _, _ -> forget(key) }", conferma)

    def test_altoparlante_solo_scelte_start_output_intatto(self):
        self.assertNotIn("startOutput", self.forget)
        self.assertNotIn("OutputSetting", self.forget)

    def test_annulla_ripristina_o_conflitto(self):
        self.assertIn("SnackbarPolicy.restoreDevice(readBook(), snapshot)", self.forget)
        self.assertIn("prefs.deviceProfilesRaw = DeviceProfileCodec.write(restored)", self.forget)
        self.assertIn("R.string.snackbar_undo_conflict", self.forget)
        self.assertIn("R.string.device_restored", self.forget)
        # checkNow dopo la rimozione e dopo il ripristino.
        self.assertEqual(self.forget.count("checkNowIfRunning()"), 2)


class OreSilenzioTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("MainActivity.kt")
        self.dialogo = corpo(self.code, "private fun showQuietHoursDialog()")

    def test_snapshot_subito_prima_del_salvataggio_solo_se_cambiato(self):
        ordine = [
            self.dialogo.index("val newValue = current()"),
            self.dialogo.index("val snapshot = prefs.quietHours"),
            self.dialogo.index("prefs.setQuietHours(newValue)"),
            self.dialogo.index("changed = snapshot != newValue"),
        ]
        self.assertEqual(ordine, sorted(ordine))
        self.assertIn("SnackbarCase.QUIET_HOURS_SAVE", self.dialogo)
        self.assertIn("R.string.quiet_hours_saved", self.dialogo)

    def test_annulla_solo_se_corrente_e_il_salvato(self):
        self.assertIn(
            "SnackbarPolicy.canUndoQuietHours(prefs.quietHours, newValue)", self.dialogo
        )
        self.assertIn("prefs.setQuietHours(snapshot)", self.dialogo)
        self.assertIn("refreshQuietHours()", self.dialogo)
        self.assertIn("restartIfRunning()", self.dialogo)
        self.assertIn("R.string.quiet_hours_restored", self.dialogo)
        self.assertIn("R.string.snackbar_undo_conflict", self.dialogo)
        self.assertNotIn("announceForAccessibility", self.dialogo)

    def test_interruttore_senza_snackbar(self):
        refresh = corpo(self.code, "private fun refreshQuietHours()")
        self.assertNotIn("Snackbar", refresh)


class PrimaConfigurazioneTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("MainActivity.kt")
        self.skip = corpo(self.code, "private fun skipFirstRun()")

    def test_salto_snackbar_senza_annuncio_duplicato(self):
        self.assertIn("firstRunSkip.setOnClickListener { skipFirstRun() }", self.code)
        self.assertIn("prefs.firstRunSetupDone = true", self.skip)
        self.assertIn("firstRunVisible = false", self.skip)
        self.assertIn("firstRunCard.visibility = View.GONE", self.skip)
        self.assertIn("showActionSnackbar(plan, R.string.first_run_skipped_announce)", self.skip)
        self.assertNotIn("announceForAccessibility", self.skip)
        # La fine (non il salto) annuncia ancora come prima.
        finish = corpo(self.code, "private fun finishFirstRun(announceRes: Int?)")
        self.assertIn("title.announceForAccessibility(getString(announceRes))", finish)

    def test_annulla_rimostra_stesso_passo_scroll_e_focus(self):
        self.assertIn("val step = firstRunStep", self.skip)
        self.assertIn("prefs.firstRunSetupDone = false", self.skip)
        self.assertIn("firstRunVisible = true", self.skip)
        self.assertIn("firstRunStep = step", self.skip)
        ordine = [
            self.skip.index("renderFirstRun()"),
            self.skip.index("scrollToChild(firstRunCard)"),
            self.skip.index("firstRunStepTitle.requestFocus()"),
        ]
        self.assertEqual(ordine, sorted(ordine))
        self.assertIn("R.string.first_run_restored", self.skip)
        self.assertIn("R.string.snackbar_undo_conflict", self.skip)


class ScorciatoieTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("MainActivity.kt")
        self.regen = corpo(self.code, "private fun regenerateShortcuts()")

    def test_successo_toast_invariato_fallimento_riprova_al_tocco(self):
        self.assertIn("ShortcutPublisher.publish(this, regenerate = true)", self.regen)
        self.assertIn("Toast.makeText(this, R.string.shortcut_regenerated, Toast.LENGTH_SHORT)", self.regen)
        self.assertIn("SnackbarCase.SHORTCUT_REGENERATE_FAILED", self.regen)
        self.assertIn(
            "showActionSnackbar(plan, R.string.shortcut_regenerate_failed) { regenerateShortcuts() }",
            self.regen,
        )
        self.assertNotIn("announceForAccessibility", self.regen)
        # Una sola pubblicazione con rigenerazione: la riprova è il tocco,
        # mai un ciclo automatico.
        self.assertEqual(self.code.count("publish(this, regenerate = true)"), 1)
        self.assertIn("ShortcutPublisher.publish(this, regenerate = false)", self.code)
        self.assertIn("R.id.shortcutRegenerateButton", self.code)


class StringheTest(unittest.TestCase):
    def test_testi_esatti_senza_segnaposto_nome(self):
        s = stringhe()
        attese = {
            "snackbar_undo": "Annulla",
            "snackbar_retry": "Riprova",
            "device_forgotten": "Dispositivo dimenticato",
            "device_speaker_choices_reset": r"Scelte dell\'altoparlante ripristinate",
            "device_restored": "Dispositivo ripristinato",
            "quiet_hours_saved": "Ore di silenzio salvate",
            "quiet_hours_restored": "Ore di silenzio ripristinate",
            "first_run_restored": "Prima configurazione ripristinata",
            "shortcut_regenerate_failed": "Impossibile rigenerare le scorciatoie",
        }
        for nome, testo in attese.items():
            self.assertEqual(s.get(nome), testo, nome)
        self.assertIn("snackbar_undo_conflict", s)
        # Nessun segnaposto: il nome del dispositivo non può entrarci.
        for nome in attese:
            self.assertNotIn("%", s[nome], nome)
        self.assertNotIn("%", s["snackbar_undo_conflict"])
        # Il fallimento non dice più «Riprova più tardi»: riprova è l'azione.
        self.assertNotIn("Riprova più tardi", s["shortcut_regenerate_failed"])


if __name__ == "__main__":
    unittest.main()
