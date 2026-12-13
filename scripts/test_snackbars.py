"""Guardie sulle snackbar con annullamento/riprova (Piano N° 60):
python3 -m unittest discover -s scripts

Verifica senza telefono i tre casi dell'Excel: «Volume al 60% · Annulla»
(rimette il valore di prima, solo se cambiato), «Controllo fermato ·
Annulla» (riavvia senza togliere pause) e «Spotify non risponde · Riprova»
(esegue «Controlla ora», solo per un fallimento nuovo visto in primo
piano); restano «Annulla» su Dimentica/Ripristina in «Dispositivi», sulle
ore di silenzio e sul salto della prima configurazione. Via la
rigenerazione delle scorciatoie e il suo pulsante. In MainActivity niente
Toast: avvisi informativi da 4 s con UiNotices. Presentazione: snackbar
ancorate sopra la barra fissa (Piano N° 55), niente CoordinatorLayout,
una alla volta, dismiss in onPause, colori Material di default, nessun
annuncio TalkBack aggiuntivo. La logica (decide, restoreDevice,
canUndoQuietHours, AttemptNotice.isNew) è nei test JVM.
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
            "VOLUME_CHANGE",
            "SERVICE_STOP",
            "APP_NOT_RESPONDING",
        ):
            self.assertIn(caso, self.policy)
        self.assertNotIn("SHORTCUT_REGENERATE_FAILED", self.policy)
        self.assertIn("enum class SnackbarActionKind { UNDO, RETRY }", self.policy)
        self.assertIn("durationMs: Int = 12_000", self.policy)
        self.assertIn("const val INFO_DURATION_MS = 4_000", self.policy)
        decide = corpo(self.policy, "fun decide(case: SnackbarCase, changed: Boolean): SnackbarPlan?")
        self.assertIn("if (!changed) return null", decide)
        self.assertIn("SnackbarCase.APP_NOT_RESPONDING -> SnackbarActionKind.RETRY", decide)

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
        self.notices = sorgente("UiNotices.kt")

    def test_make_sulla_radice_ancorata_sopra_la_barra(self):
        self.assertIn("notices = UiNotices(findViewById(R.id.root), R.id.bottomBar)", self.main)
        self.assertEqual(self.notices.count("Snackbar.make(root, "), 2)
        self.assertEqual(self.notices.count(".setAnchorView(anchorId)"), 2)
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

    def test_una_alla_volta_colori_default_nessun_annuncio(self):
        for firma in (
            "fun showAction(",
            "fun showInfo(message: CharSequence)",
        ):
            helper = corpo(self.notices, firma)
            self.assertLess(helper.index("active?.dismiss()"), helper.index("Snackbar.make"))
            self.assertIn("active = snackbar", helper)
            self.assertIn("snackbar.show()", helper)
        azione = corpo(self.notices, "fun showAction(")
        self.assertIn("SnackbarActionKind.UNDO -> R.string.snackbar_undo", azione)
        self.assertIn("SnackbarActionKind.RETRY -> R.string.snackbar_retry", azione)
        info = corpo(self.notices, "fun showInfo(message: CharSequence)")
        self.assertIn("SnackbarPolicy.INFO_DURATION_MS", info)
        self.assertNotIn("setAction", info)
        for codice in (self.notices, corpo(
            self.devices,
            "private fun showActionSnackbar(plan: SnackbarPlan, messageRes: Int, onAction: () -> Unit)",
        )):
            for vietato in (
                "setBackgroundTint",
                "setTextColor",
                "setActionTextColor",
                "announceForAccessibility",
            ):
                self.assertNotIn(vietato, codice)
        self.assertIn("private var activeSnackbar: Snackbar? = null", self.devices)

    def test_dismiss_in_on_pause(self):
        on_pause = corpo(self.main, "override fun onPause()")
        self.assertIn("notices.onPause()", on_pause)
        self.assertIn("AttemptNotice.removeListener(attemptNoticeListener)", on_pause)
        pausa = corpo(self.notices, "fun onPause()")
        self.assertIn("active?.dismiss()", pausa)
        self.assertIn("active = null", pausa)
        on_pause = corpo(self.devices, "override fun onPause()")
        self.assertIn("activeSnackbar?.dismiss()", on_pause)
        self.assertIn("activeSnackbar = null", on_pause)

    def test_niente_toast_in_main(self):
        self.assertNotIn("Toast", self.main.replace("al posto dei Toast", "").replace(
            "al posto di un Toast", ""))

    def test_casi_per_attivita(self):
        self.assertEqual(self.devices.count("SnackbarPolicy.decide("), 1)
        self.assertIn("SnackbarCase.DEVICE_FORGET", self.devices)
        for caso in (
            "QUIET_HOURS_SAVE", "FIRST_RUN_SKIP", "VOLUME_CHANGE", "SERVICE_STOP",
            "APP_NOT_RESPONDING",
        ):
            self.assertIn(f"SnackbarCase.{caso}", self.main)
        self.assertEqual(self.main.count("SnackbarPolicy.decide("), 5)
        # Nessun'altra attività usa snackbar.
        for path in KT.glob("*.kt"):
            if path.name not in (
                "MainActivity.kt", "DevicesActivity.kt", "SnackbarPolicy.kt", "UiNotices.kt",
            ):
                self.assertNotIn("Snackbar", path.read_text(encoding="utf-8"), path.name)


class TreCasiExcelTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("MainActivity.kt")

    def test_volume_annulla_rimette_il_valore_di_prima(self):
        volume = corpo(self.code, "private fun setupVolume()")
        self.assertIn("volumeBeforeTouch = prefs.volumePercent", volume)
        self.assertIn(
            "SnackbarPolicy.decide(SnackbarCase.VOLUME_CHANGE, changed = chosen != before)", volume
        )
        self.assertIn("R.string.snackbar_volume_changed, chosen", volume)
        annulla = volume[volume.index("R.string.snackbar_volume_changed"):]
        for atteso in (
            "prefs.volumePercent = before",
            "volumeBar.progress = before",
            "updateVolumeLabel(before)",
            "restartIfRunning()",
        ):
            self.assertIn(atteso, annulla)

    def test_ferma_annulla_rimette_la_pausa_e_riavvia(self):
        toggle = self.code[self.code.index("toggleButton.setOnClickListener {"):]
        ferma = toggle[:toggle.index("startServiceFromUi()")]
        # Pausa fotografata prima di stop(), che la toglie.
        self.assertLess(ferma.index("val snooze = SnoozeSnapshot("), ferma.index("MusicWatchdogService.stop(this)"))
        self.assertIn("SnackbarCase.SERVICE_STOP", ferma)
        self.assertIn("R.string.snackbar_service_stopped", ferma)
        annulla = ferma[ferma.index("R.string.snackbar_service_stopped"):]
        self.assertIn("if (!prefs.enabled)", annulla)
        self.assertLess(
            annulla.index("SnoozePolicy.restoreAfterUndo("),
            annulla.index("MusicWatchdogService.start(this)"),
        )
        self.assertIn("prefs.setReconnectSnooze(restored.boot)", annulla)
        self.assertIn("prefs.setTimedSnooze(restored.untilElapsedMs, restored.isAuto, restored.boot)", annulla)
        self.assertNotIn("clearSnooze", annulla)

    def test_app_non_risponde_solo_primo_della_serie(self):
        resume = corpo(self.code, "override fun onResume()")
        self.assertLess(
            resume.index("failureSeries = FailureSeries(AttemptNotice.failure.seq, AttemptNotice.successSeq)"),
            resume.index("AttemptNotice.addListener(attemptNoticeListener)"),
        )
        avviso = corpo(self.code, "private fun onAttemptNotice()")
        self.assertIn("SnackbarPolicy.onAttemptSeqs(", avviso)
        # Istantanea atomica: numero e nome dello stesso fallimento, mai due letture.
        self.assertIn("val failure = AttemptNotice.failure", avviso)
        self.assertIn("val label = failure.appLabel", avviso)
        self.assertNotIn("AttemptNotice.failureSeq", self.code)
        self.assertNotIn("AttemptNotice.failureAppLabel", self.code)
        # Fuori dal primo piano: contatori aggiornati, avviso segnato non mostrato.
        self.assertLess(avviso.index("failureSeries = notice.series"), avviso.index("if (!foreground) {"))
        self.assertLess(avviso.index("if (!foreground) {"), avviso.index("notices.showAction("))
        self.assertIn("SnackbarCase.APP_NOT_RESPONDING", avviso)
        self.assertIn("R.string.snackbar_app_not_responding, label), fromService = true", avviso)
        self.assertIn("SnackbarPolicy.onRetry(failureSeries)", avviso)
        # «Riprova» non riaccende un servizio fermo.
        self.assertIn("restartIfRunning()", avviso)
        self.assertNotIn("MusicWatchdogService.start(", avviso)
        self.assertIn("if (!shown) failureSeries = SnackbarPolicy.notDisplayed(failureSeries)", avviso)
        policy = sorgente("SnackbarPolicy.kt")
        self.assertIn("fun onAttemptSeqs(series: FailureSeries, failureSeq: Long, successSeq: Long): FailureNotice", policy)

    def test_avviso_dal_servizio_non_sostituisce_azione_visibile(self):
        notices = sorgente("UiNotices.kt")
        azione = corpo(notices, "fun showAction(")
        self.assertLess(
            azione.index("if (fromService && activeHasAction && active?.isShownOrQueued == true) return false"),
            azione.index("active?.dismiss()"),
        )

    def test_rigenerazione_scorciatoie_tolta(self):
        self.assertNotIn("regenerateShortcuts", self.code)
        self.assertNotIn("regenerate = true", self.code)
        self.assertIn("ShortcutPublisher.publish(this)", self.code)
        self.assertNotIn("shortcutRegenerateButton", (RES / "layout" / "activity_main.xml").read_text(
            encoding="utf-8"))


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
    """Elenco di fasce (Piano N° 16): aggiunta, modifica ed eliminazione passano tutte da
    saveQuietSchedule, con snapshot e «Annulla» solo se l'elenco è cambiato."""

    def setUp(self):
        self.code = sorgente("MainActivity.kt")
        self.salva = corpo(self.code, "private fun saveQuietSchedule(")
        self.dialogo = corpo(self.code, "private fun showQuietHoursDialog(index: Int?)")

    def test_snapshot_subito_prima_del_salvataggio_solo_se_cambiato(self):
        ordine = [
            self.salva.index("val snapshot = prefs.quietSchedule"),
            self.salva.index("if (!prefs.setQuietSchedule(newValue)) {"),
            self.salva.index("changed = snapshot != newValue"),
        ]
        self.assertEqual(ordine, sorted(ordine))
        self.assertIn("SnackbarCase.QUIET_HOURS_SAVE", self.salva)
        self.assertIn("messageRes: Int = R.string.quiet_hours_saved", self.code)
        self.assertIn("showActionSnackbar(plan, messageRes)", self.salva)
        # Solo se salvato davvero; l'eliminazione ha il suo testo.
        self.assertLess(
            self.salva.index("if (!prefs.setQuietSchedule(newValue)) {"),
            self.salva.index("SnackbarPolicy.decide("),
        )
        self.assertIn("R.string.quiet_window_deleted", corpo(self.code, "private fun refreshQuietHours()"))
        self.assertIn("saveQuietSchedule(now.copy(windows = windows))", self.dialogo)
        refresh = corpo(self.code, "private fun refreshQuietHours()")
        self.assertIn("saveQuietSchedule(", refresh)

    def test_annulla_solo_se_corrente_e_il_salvato(self):
        self.assertIn(
            "SnackbarPolicy.canUndoQuietSchedule(prefs.quietSchedule, newValue)", self.salva
        )
        self.assertIn("prefs.setQuietSchedule(snapshot)", self.salva)
        self.assertIn("refreshQuietHours()", self.salva)
        self.assertIn("restartIfRunning()", self.salva)
        self.assertIn("R.string.quiet_hours_restored", self.salva)
        self.assertIn("R.string.snackbar_undo_conflict", self.salva)
        self.assertNotIn("announceForAccessibility", self.salva)

    def test_interruttore_senza_snackbar(self):
        refresh = corpo(self.code, "private fun refreshQuietHours()")
        interruttore = refresh[refresh.index("quietHoursCheck.setOnCheckedChangeListener { _, checked ->"):]
        interruttore = interruttore[:interruttore.index("quietHoursSummary.text")]
        self.assertNotIn("Snackbar", interruttore)
        self.assertNotIn("saveQuietSchedule", interruttore)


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
            "snackbar_service_stopped": "Controllo fermato",
        }
        for nome, testo in attese.items():
            self.assertEqual(s.get(nome), testo, nome)
        self.assertIn("snackbar_undo_conflict", s)
        # Nessun segnaposto: il nome del dispositivo non può entrarci.
        for nome in attese:
            self.assertNotIn("%", s[nome], nome)
        self.assertNotIn("%", s["snackbar_undo_conflict"])
        self.assertEqual(s.get("snackbar_volume_changed"), "Volume al %1$d%%")
        # Solo il nome dell'app musicale, mai quello di un dispositivo.
        self.assertEqual(s.get("snackbar_app_not_responding"), "%1$s non risponde")


if __name__ == "__main__":
    unittest.main()
