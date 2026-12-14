"""Guardie sulle snackbar (Piano N° 60): python3 -m unittest discover -s scripts

Alla lettera dell'Excel: i tre casi «Volume al 60% · Annulla» (rimette il
valore di prima, solo se cambiato), «Controllo fermato · Annulla» (riavvia
rimettendo la pausa che c'era) e «Spotify non risponde · Riprova» (controllo
immediato a servizio attivo, solo al primo fallimento di una serie); poi
«Niente finestre di conferma: c'è Annulla»: ogni azione distruttiva agisce
subito con «Annulla» («Dispositivo dimenticato · Annulla», «Fascia eliminata ·
Annulla», pagina cancellata) o, se non si può disfare (azzeramento della
diagnostica, associazioni rimosse), si compie alla chiusura senza «Annulla».
Ogni altro avviso, anche in «Dispositivi», è una snackbar senza azione al
posto dei Toast. Presentazione con UiNotices: sulla radice,
ancorate sopra la barra fissa nella schermata principale, niente
CoordinatorLayout, una alla volta, dismiss in onPause, colori Material di
default, nessun annuncio TalkBack aggiuntivo. La logica (decide,
onAttemptSeqs, restoreAfterUndo) è nei test JVM.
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

    def test_tre_casi_dell_excel_e_azioni_distruttive(self):
        enum = self.policy[self.policy.index("enum class SnackbarCase {"):]
        enum = enum[:enum.index("}")]
        casi = [r.strip().rstrip(",") for r in enum.splitlines()[1:] if r.strip()]
        self.assertEqual(casi, [
            "VOLUME_CHANGE", "SERVICE_STOP", "APP_NOT_RESPONDING",
            "DEVICE_FORGET", "QUIET_WINDOW_DELETE", "BROWSER_URL_DELETE",
            "DIAG_RESET", "COMPANION_REMOVE",
        ])
        # Salvataggi e salto della prima configurazione non sono distruttivi: senza azione.
        for tolto in ("QUIET_HOURS_SAVE", "FIRST_RUN_SKIP", "canUndoQuietHours("):
            self.assertNotIn(tolto, self.policy)
        for funzione in (
            "fun restoreDevice(", "fun canUndoQuietSchedule(", "fun canUndoBrowserUrlDelete(",
            "fun commitsOnDismiss(",
        ):
            self.assertIn(funzione, self.policy)
        self.assertIn("enum class SnackbarActionKind { UNDO, RETRY }", self.policy)
        self.assertIn("durationMs: Int = 12_000", self.policy)
        self.assertIn("const val INFO_DURATION_MS = 4_000", self.policy)
        decide = corpo(self.policy, "fun decide(case: SnackbarCase, changed: Boolean): SnackbarPlan?")
        self.assertIn("if (!changed) return null", decide)
        self.assertIn("SnackbarCase.APP_NOT_RESPONDING -> SnackbarActionKind.RETRY", decide)


class PresentazioneTest(unittest.TestCase):
    def setUp(self):
        self.main = sorgente("MainActivity.kt")
        self.devices = sorgente("DevicesActivity.kt")
        self.notices = sorgente("UiNotices.kt")

    def test_make_sulla_radice_ancorata_sopra_la_barra(self):
        self.assertIn("notices = UiNotices(findViewById(R.id.root), R.id.bottomBar)", self.main)
        # «Dispositivi» non ha barra in basso: radice, senza ancora.
        self.assertIn("notices = UiNotices(findViewById(R.id.devicesRoot))", self.devices)
        self.assertEqual(self.notices.count("Snackbar.make(root, "), 2)
        self.assertEqual(self.notices.count("anchorId?.let { setAnchorView(it) }"), 2)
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
        for vietato in (
            "setBackgroundTint",
            "setTextColor",
            "setActionTextColor",
            "announceForAccessibility",
        ):
            self.assertNotIn(vietato, self.notices)
        # «Dispositivi» passa da UiNotices: niente Snackbar diretta.
        self.assertNotIn("Snackbar.make", self.devices)
        self.assertNotIn("material.snackbar", self.devices)

    def test_dismiss_in_on_pause(self):
        on_pause = corpo(self.main, "override fun onPause()")
        self.assertIn("notices.onPause()", on_pause)
        self.assertIn("AttemptNotice.removeListener(attemptNoticeListener)", on_pause)
        pausa = corpo(self.notices, "fun onPause()")
        # L'azione rinviata si compie subito, prima di chiudere: non dipende dall'animazione.
        self.assertLess(pausa.index("flushPending()"), pausa.index("active?.dismiss()"))
        # Prima delle snackbar la schermata non è più in primo piano: un errore dell'azione
        # rinviata compiuta qui resta per la riapertura.
        self.assertLess(on_pause.index("foreground = false"), on_pause.index("notices.onPause()"))
        self.assertIn("active = null", pausa)
        self.assertIn("notices.onPause()", corpo(self.devices, "override fun onPause()"))

    def test_niente_toast_nelle_due_schermate(self):
        for nome, codice in (("MainActivity", self.main), ("DevicesActivity", self.devices)):
            with self.subTest(attivita=nome):
                self.assertNotIn("Toast.makeText", codice)
                self.assertNotIn("import android.widget.Toast", codice)

    def test_azioni_rinviate_una_volta_sola(self):
        # Regola pura PendingCommit (test JVM PendingCommitTest): token per snackbar.
        pending = sorgente("PendingCommit.kt")
        flush = corpo(pending, "fun flush(): Boolean")
        self.assertLess(flush.index("action = null"), flush.index("pending()"))
        self.assertIn("this.token != token", corpo(pending, "fun cancel(token: Long): Boolean"))
        self.assertIn("private val pending = PendingCommit()", self.notices)
        for firma in ("fun showAction(", "fun showInfo(message: CharSequence)"):
            helper = corpo(self.notices, firma)
            self.assertLess(helper.index("flushPending()"), helper.index("active?.dismiss()"))
            # L'avviso in attesa passa alla snackbar nuova.
            self.assertIn("carryWaitingNotice(snackbar)", helper)
        azione = corpo(self.notices, "fun showAction(")
        # «Annulla» vale solo se l'azione è ancora quella di questa snackbar.
        self.assertIn("val token = ++lastToken", azione)
        self.assertIn("if (!deferred || pending.cancel(token)) onAction()", azione)
        self.assertIn("pending.arm(token, onDismissWithoutAction)", azione)
        self.assertIn("pending.onDismissed(token, byAction = event == DISMISS_EVENT_ACTION)", azione)
        self.assertNotIn("pendingCommit = null", self.notices)

    def test_errore_durante_il_flush_non_sparisce(self):
        # Durante il flush l'avviso va in coda (PendingCommit.deferNotice, test JVM) e si
        # mostra dopo la snackbar nuova o, se il flush nasce dalla chiusura, subito.
        info = corpo(self.notices, "fun showInfo(message: CharSequence)")
        self.assertLess(info.index("if (pending.deferNotice(message)) return"), info.index("flushPending()"))
        flush = corpo(self.notices, "private fun flushPending()")
        self.assertLess(flush.index("pending.flush()"), flush.index("pending.takeQueuedNotice()?.let { waitingNotice = it }"))
        porta = corpo(self.notices, "private fun carryWaitingNotice(snackbar: Snackbar)")
        self.assertIn("event == DISMISS_EVENT_MANUAL || event == DISMISS_EVENT_CONSECUTIVE", porta)
        self.assertIn("showInfo(notice)", porta)
        azione = corpo(self.notices, "fun showAction(")
        self.assertIn("pending.takeQueuedNotice()?.let { showInfo(it) }", azione)
        pending = sorgente("PendingCommit.kt")
        flush_puro = corpo(pending, "fun flush(): Boolean")
        self.assertLess(flush_puro.index("isCommitting = true"), flush_puro.index("pending()"))
        self.assertIn("finally {", flush_puro)

    def test_annulla_nei_casi_dell_excel_e_nelle_azioni_distruttive(self):
        self.assertIn("SnackbarCase.DEVICE_FORGET", self.devices)
        self.assertEqual(self.devices.count("SnackbarPolicy.decide("), 1)
        for caso in (
            "VOLUME_CHANGE", "SERVICE_STOP", "APP_NOT_RESPONDING", "QUIET_WINDOW_DELETE",
            "BROWSER_URL_DELETE", "DIAG_RESET", "COMPANION_REMOVE",
        ):
            self.assertIn(f"SnackbarCase.{caso}", self.main)
        self.assertEqual(self.main.count("SnackbarPolicy.decide("), 7)
        # Niente finestre di conferma prima di un'azione distruttiva.
        for testo in ("device_forget_confirm", "diag_reset_confirm", "companion_remove_confirm"):
            self.assertNotIn(testo, self.main + self.devices)
            self.assertNotIn(testo, stringhe())
        # Nessun'altra attività usa snackbar.
        for path in KT.glob("*.kt"):
            if path.name not in (
                "MainActivity.kt", "DevicesActivity.kt", "SnackbarPolicy.kt", "UiNotices.kt",
                "PendingCommit.kt",
            ):
                self.assertNotIn("Snackbar", path.read_text(encoding="utf-8"), path.name)


class TreCasiExcelTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("MainActivity.kt")

    def test_volume_annulla_rimette_il_valore_di_prima(self):
        volume = corpo(self.code, "private fun commitVolume(")
        self.assertIn(
            "volumeCommit.onStartTouch(prefs.volumePercent)",
            corpo(self.code, "private fun setupVolume()"),
        )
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
            azione.index("!SnackbarPolicy.replaces(activeCase, plan.case, fromService, activeHasAction)"),
            azione.index("active?.dismiss()"),
        )

    def test_rigenerazione_scorciatoie_tolta(self):
        self.assertNotIn("regenerateShortcuts", self.code)
        self.assertNotIn("regenerate = true", self.code)
        self.assertNotIn("shortcutRegenerateButton", (RES / "layout" / "activity_main.xml").read_text(
            encoding="utf-8"))


class DispositiviTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("DevicesActivity.kt")
        self.forget = corpo(self.code, "private fun forget(key: DeviceKey)")

    def test_dimentica_subito_con_annulla_senza_nome(self):
        self.assertIn("SnackbarPolicy.decide(SnackbarCase.DEVICE_FORGET, changed = snapshot != null)", self.forget)
        self.assertIn("R.string.device_speaker_choices_reset", self.forget)
        self.assertIn("R.string.device_forgotten", self.forget)
        for vietato in ("labelText", "row.name", "key.name", "snapshot.key.name"):
            self.assertNotIn(vietato, self.forget)
        # Rimozione prima della snackbar; «Annulla» rilegge la rubrica e rimette lo snapshot.
        self.assertLess(self.forget.index("DeviceProfiles.remove(book, stored)"), self.forget.index("notices.showAction("))
        annulla = self.forget[self.forget.index("notices.showAction("):]
        self.assertIn("SnackbarPolicy.restoreDevice(readBook(), snapshot)", annulla)
        self.assertIn("showInfo(R.string.snackbar_undo_conflict)", annulla)
        self.assertIn("showInfo(R.string.device_restored)", annulla)
        # Niente finestra di conferma prima di «Dimentica».
        self.assertNotIn("confirmForget", self.code)
        self.assertIn("forget(row.key)", self.code)

    def test_altoparlante_solo_scelte_start_output_intatto(self):
        self.assertNotIn("startOutput", self.forget)
        self.assertNotIn("OutputSetting", self.forget)

    def test_salvataggio_profilo_snackbar(self):
        self.assertIn("showInfo(if (clamped) R.string.device_grace_clamped else R.string.device_saved)", self.code)


class OreSilenzioTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("MainActivity.kt")
        self.salva = corpo(self.code, "private fun saveQuietSchedule(")

    def test_conferma_senza_azione_solo_se_salvato_e_cambiato(self):
        ordine = [
            self.salva.index("val before = prefs.quietSchedule"),
            self.salva.index("if (!prefs.setQuietSchedule(newValue)) {"),
            self.salva.index("if (before != newValue) showInfo(messageRes)"),
        ]
        self.assertEqual(ordine, sorted(ordine))
        self.assertNotIn("SnackbarPolicy", self.salva)
        self.assertIn("messageRes: Int = R.string.quiet_hours_saved", self.code)
        self.assertIn("deleteQuietWindow(", corpo(self.code, "private fun refreshQuietHours()"))

    def test_elimina_fascia_subito_con_annulla(self):
        elimina = corpo(self.code, "private fun deleteQuietWindow(")
        ordine = [
            elimina.index("if (!prefs.setQuietSchedule(newValue)) {"),
            elimina.index("SnackbarCase.QUIET_WINDOW_DELETE, changed = snapshot != newValue"),
            elimina.index("R.string.quiet_window_deleted"),
            elimina.index("SnackbarPolicy.canUndoQuietSchedule(prefs.quietSchedule, newValue)"),
            elimina.index("prefs.setQuietSchedule(snapshot)"),
            elimina.index("showInfo(R.string.quiet_window_restored)"),
        ]
        self.assertEqual(ordine, sorted(ordine))
        self.assertIn("showInfo(R.string.snackbar_undo_conflict)", elimina)

    def test_azzeramento_e_associazioni_alla_chiusura_senza_conferma(self):
        # Rinviare o no lo decide SnackbarPolicy.commitsOnDismiss(plan.case).
        distruttiva = corpo(self.code, "private fun showDestructive(")
        self.assertIn("if (!SnackbarPolicy.commitsOnDismiss(plan.case)) {", distruttiva)
        self.assertLess(distruttiva.index("preview()"), distruttiva.index("notices.showAction("))
        self.assertIn("onDismissWithoutAction = commit) { restore() }", distruttiva)
        diag = self.code[self.code.index("findViewById<Button>(R.id.diagResetButton).setOnClickListener {"):]
        diag = diag[:diag.index("    }\n\n")] if "    }\n\n" in diag else diag[:2000]
        self.assertIn("SnackbarCase.DIAG_RESET", diag)
        self.assertIn("showDestructive(", diag)
        ordine = [
            diag.index("preview = {"), diag.index("diagResetPending = true"),
            diag.index("commit = {"), diag.index("prefs.clearDiagnostics("),
            diag.index("restore = {"),
        ]
        self.assertEqual(ordine, sorted(ordine))
        self.assertNotIn("AlertDialog", diag)
        companion = self.code[self.code.index("companionRemove.setOnClickListener {"):]
        companion = companion[:companion.index("refreshCompanionWake()\n        }")]
        self.assertIn("SnackbarCase.COMPANION_REMOVE", companion)
        self.assertIn("companionRemovePending = true", companion)
        self.assertIn("removeCompanionAssociations()", companion)
        self.assertNotIn("AlertDialog", companion)
        # Nell'attesa la schermata mostra già lo stato finale, senza scrivere nulla.
        self.assertIn("MethodStatsCodec.parse(if (diagResetPending) null else prefs.methodStatsRaw)", self.code)
        self.assertIn("if (diagResetPending) emptyList() else EventLog.parse(prefs.eventLogRaw)", self.code)
        self.assertIn(
            "val count = if (companionRemovePending) 0 else companionAssociationCount() ?: return",
            corpo(self.code, "private fun refreshCompanionWake()"),
        )
        # Un errore con la schermata fuori dal primo piano si mostra alla riapertura.
        errore = corpo(self.code, "private fun reportError(messageRes: Int)")
        self.assertIn("if (foreground) showInfo(messageRes) else deferredError = getString(messageRes)", errore)
        self.assertIn("reportError(R.string.companion_error)", corpo(self.code, "private fun showCompanionError()"))
        resume = corpo(self.code, "override fun onResume()")
        self.assertIn("deferredError?.let {", resume)
        self.assertIn("notices.showInfo(it)", resume[resume.index("deferredError?.let {"):])
        # L'avviso in attesa (errore di un flush con la schermata davanti) non resta in
        # UiNotices dopo onPause: passa a MainActivity e si mostra alla riapertura.
        pausa_notices = corpo(sorgente("UiNotices.kt"), "fun onPause(): CharSequence?")
        ordine = [
            pausa_notices.index("flushPending()"),
            pausa_notices.index("val left = waitingNotice"),
            pausa_notices.index("waitingNotice = null"),
            pausa_notices.index("return left"),
        ]
        self.assertEqual(ordine, sorted(ordine))
        self.assertIn("notices.onPause()?.let { deferredError = it }", corpo(self.code, "override fun onPause()"))
        # Il «fatto» lo dice la snackbar: nessun secondo avviso alla rimozione.
        self.assertNotIn("companion_removed", corpo(self.code, "private fun removeCompanionAssociations()"))

    def test_interruttore_senza_snackbar(self):
        refresh = corpo(self.code, "private fun refreshQuietHours()")
        interruttore = refresh[refresh.index("quietHoursCheck.setOnCheckedChangeListener { _, checked ->"):]
        interruttore = interruttore[:interruttore.index("quietHoursSummary.text")]
        self.assertNotIn("showInfo", interruttore)
        self.assertNotIn("saveQuietSchedule", interruttore)


class PrimaConfigurazioneTest(unittest.TestCase):
    def setUp(self):
        self.code = sorgente("MainActivity.kt")
        self.skip = corpo(self.code, "private fun skipFirstRun()")

    def test_salto_snackbar_senza_azione_ne_annuncio_duplicato(self):
        self.assertIn("firstRunSkip.setOnClickListener { skipFirstRun() }", self.code)
        self.assertIn("prefs.firstRunSetupDone = true", self.skip)
        self.assertIn("firstRunVisible = false", self.skip)
        self.assertIn("firstRunCard.visibility = View.GONE", self.skip)
        self.assertIn("showInfo(R.string.first_run_skipped_announce)", self.skip)
        self.assertNotIn("showActionSnackbar", self.skip)
        self.assertNotIn("announceForAccessibility", self.skip)
        # La fine (non il salto) annuncia ancora come prima.
        finish = corpo(self.code, "private fun finishFirstRun(announceRes: Int?)")
        self.assertIn("title.announceForAccessibility(getString(announceRes))", finish)


class StringheTest(unittest.TestCase):
    def test_testi_esatti_senza_segnaposto_nome(self):
        s = stringhe()
        attese = {
            "snackbar_undo": "Annulla",
            "snackbar_retry": "Riprova",
            "device_forgotten": "Dispositivo dimenticato",
            "device_speaker_choices_reset": r"Scelte dell\'altoparlante ripristinate",
            "quiet_hours_saved": "Fascia di silenzio salvata",
            "quiet_window_deleted": "Fascia eliminata",
            "device_restored": "Dispositivo ripristinato",
            "snackbar_service_stopped": "Controllo fermato",
        }
        for nome, testo in attese.items():
            self.assertEqual(s.get(nome), testo, nome)
        # Nessun segnaposto: il nome del dispositivo non può entrarci.
        for nome in attese:
            self.assertNotIn("%", s[nome], nome)
        for tolta in ("quiet_hours_restored", "first_run_restored"):
            self.assertNotIn(tolta, s)
        for annullata in ("snackbar_undo_conflict", "device_restored", "quiet_window_restored", "browser_url_restored"):
            self.assertIn(annullata, s)
        self.assertEqual(s.get("snackbar_volume_changed"), "Volume al %1$d%%")
        # Solo il nome dell'app musicale, mai quello di un dispositivo.
        self.assertEqual(s.get("snackbar_app_not_responding"), "%1$s non risponde")


if __name__ == "__main__":
    unittest.main()
