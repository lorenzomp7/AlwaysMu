"""Guardie sulla ri-sincronizzazione del volume Bluetooth (Piano N° 43).

Verifica senza telefono: opt-in stretto per dispositivo Bluetooth spento
di default, direzione giù poi su (mai su poi giù, mai sopra il target già
col tetto), solo dai tre percorsi first-guard (immediata, già al target,
rampa completata), mai da tetto, riapplicazioni della sorveglianza,
applicazioni successive, override rispettato, abort/fallimento rampa o
applicazione rifiutata; guardie fresche a ogni passo, pending con token
dedicato e wake lock, cancellazione a Ferma/destroy/refresh/nuova
connessione/nuovo tentativo con atteso azzerato se ancora al passo
abbassato (target riapplicabile sullo stesso ambito: lampo, routing,
Ferma-Avvia; marcatura mantenuta, snapshot Piano N° 30 intatto) e
decisione rimandata al ritorno del dispositivo quando l'uscita attiva
non è quella del pending (la lettura del ripiego non decide mai),
intervento manuale nel gap a target - 2 / target + 2 mai riclassificato
salto del sistema (finestra specifica con base target - 1 e cambio
utente marcato fuori tolleranza, blocco guardStopped/userOverride anche
nell'uscita anticipata del ripristino con guardie cadute o opt-in
spento e alla cancellazione immediata sul pending e rimandata al
ritorno, subito dopo il ripristino dell'ambito, così «sempre» non
reimpone sopra l'intervento; entro tolleranza nessun blocco e
target - 1 al ritorno riapplicabile senza secondo nudge),
indice atteso sincronizzato nel gap,
indice imposto solo a ripristino riuscito, codec AMDEV7 solo se usato,
UI per le uscite esterne e registro VOL NUDGE/NUDGE_FAILED senza dispositivo.
La logica è nei test JVM VolumeNudgePolicyTest, VolumeGuardPolicyTest,
VolumeOverridePolicyTest, DeviceProfileCodecTest, DeviceRowsTest,
EventLogFormatTest e SnackbarPolicyTest.
"""

import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).parent.parent
MAIN = ROOT / "app" / "src" / "main"
KT = MAIN / "java" / "com" / "alwaysmu" / "app"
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


class PolicyTest(unittest.TestCase):
    def test_policy_pura_senza_android(self):
        policy = sorgente("VolumeNudgePolicy.kt")
        self.assertNotIn("import android", policy)
        self.assertIn("STEP_GAP_MS = 100L", policy)
        self.assertIn("fun decide(", policy)
        self.assertIn("fun restoreDecision(", policy)
        self.assertIn("fun cancelDecision(", policy)
        self.assertIn("fun interventionBlocksApply(", policy)
        for reason in (
            "KIND_EXCLUDED", "OPT_IN_OFF", "FIXED_VOLUME",
            "NOT_EQUAL", "INVALID_MAX", "TARGET_OUT_OF_RANGE",
            "ABORT_INTERVENED", "CLEAR_EXPECTED", "KEEP_EXPECTED",
            "DEFER_UNTIL_RETURN",
        ):
            self.assertIn(reason, policy)
        # Cancellazione: uscita attiva diversa dal pending = rimando,
        # la lettura del ripiego non condiziona l'azzeramento dell'atteso.
        self.assertIn(
            "!activeIsPendingDevice -> VolumeNudgeCancelDecision.DEFER_UNTIL_RETURN",
            policy,
        )
        # Blocco intervento solo fuori tolleranza della sorveglianza.
        self.assertIn(
            "abs(currentIndex - targetIndex) > VolumeGuardPolicy.TOLERANCE", policy
        )
        override = sorgente("VolumeOverridePolicy.kt")
        self.assertIn("fun afterCancelledNudgeReturn(", override)
        self.assertIn(
            "expectedIndex = if (currentIndex == stepIndex) null else stepIndex",
            override,
        )
        # Il passo viene da VolumeMath.nudgeSteps (target - 1, o 1 con target 0), mai target + 1.
        self.assertIn("VolumeMath.nudgeSteps(", policy)
        self.assertNotIn("targetIndex + 1", policy)
        # Ripristino solo dal passo esatto.
        self.assertIn("currentIndex == stepIndex", policy)
        # Finestra specifica dopo intervento nel gap: base target - 1,
        # fuori tolleranza cambio utente marcato (mai REAPPLY a
        # target - 2 / target + 2), passo visto non preimpostato.
        guard = sorgente("VolumeGuardPolicy.kt")
        start = guard[
            guard.index("fun startAfterNudgeIntervention(") : guard.index(
                "fun onObserved("
            )
        ]
        self.assertIn("lastObservedIndex = stepIndex", start)
        self.assertIn(
            "userStopped = abs(intervenedIndex - targetIndex) > TOLERANCE", start
        )
        self.assertNotIn("stepChangeSeen = true", start)


class CodecTest(unittest.TestCase):
    def test_amdev7_solo_se_nudge_bluetooth_acceso(self):
        profili = sorgente("DeviceProfiles.kt")
        self.assertIn('HEADER_V7 = "AMDEV7"', profili)
        self.assertIn("val volumeNudge: Boolean = false", profili)
        self.assertIn(
            "val v7 = v8 || written.any { it.volumeNudge && "
            "VolumeNudgePolicy.appliesTo(it.key.kind) }",
            profili,
        )
        # Senza nudge Bluetooth i formati precedenti restano byte identici.
        self.assertIn("val v6 = !v7 && written.any {", profili)
        # Resolve: falso per tipo diverso da Bluetooth o senza profilo.
        self.assertIn(
            "volumeNudge = p?.volumeNudge == true && "
            "VolumeNudgePolicy.appliesTo(key?.kind)",
            profili,
        )
        # isDefault/hasNoChoices: il nudge acceso è una scelta propria.
        self.assertEqual(profili.count("&& !volumeNudge"), 2)
        # Lettura solo 0/1, non Bluetooth normalizzato spento.
        self.assertIn("val nudge = nudgeRaw && VolumeNudgePolicy.appliesTo(kind)", profili)
        # Downgrade dichiarato: rubrica vuota con una versione vecchia.
        self.assertIn("AMDEV7: al downgrade la rubrica", profili)


class ServizioTest(unittest.TestCase):
    def setUp(self):
        self.servizio = sorgente("MusicWatchdogService.kt")
        # Piano N° 69, passo 5: ritocco in VolumeNudgeRunner, applicazione e tetto in VolumeDirector.
        self.nudge_src = sorgente("VolumeNudgeRunner.kt")
        self.director_src = sorgente("VolumeDirector.kt")
        self.apply_body = corpo(self.director_src, "fun applyVolumeWithOverride(")
        self.maybe = corpo(self.nudge_src, "fun maybeNudgeThenArmGuard(")
        self.restore = corpo(self.nudge_src, "private fun onVolumeNudgeRestore(")
        # La rampa vive in VolumeRampRunner (Piano N° 69, passo 3).
        self.runner = sorgente("VolumeRampRunner.kt")
        self.ramp = corpo(self.runner, "private fun applyVolumeRampStep(")
        self.cap = corpo(self.director_src, "fun applyVolumeCap(")
        self.guard_runner = sorgente("VolumeGuardRunner.kt")
        self.guard = corpo(self.guard_runner, "private fun onVolumeGuardObserved(")

    def test_solo_tre_punti_first_guard(self):
        # Piano N° 69, passo 5. Servizio (2): host della rampa (override + delega al
        # VolumeNudgeRunner). VolumeNudgeRunner (1): la definizione. VolumeDirector (4):
        # scorciatoia (firma + delega) e le due chiamate in applyVolumeWithOverride (già al
        # target e immediata).
        # Runner della rampa (5): dichiarazione dell'host, scorciatoia (firma + delega)
        # e i due rami della rampa completata (già al target a fine rampa e
        # ultimo passo applicato).
        self.assertEqual(self.servizio.count("maybeNudgeThenArmGuard("), 2)
        self.assertEqual(self.nudge_src.count("maybeNudgeThenArmGuard("), 1)
        self.assertEqual(self.director_src.count("maybeNudgeThenArmGuard("), 4)
        self.assertEqual(self.runner.count("maybeNudgeThenArmGuard("), 5)
        self.assertEqual(self.apply_body.count("maybeNudgeThenArmGuard("), 2)
        self.assertEqual(self.ramp.count("maybeNudgeThenArmGuard("), 2)
        # Già al target: caso principale, override rispettato = niente nudge.
        self.assertIn("allowNudge = !plan.state.userOverride", self.apply_body)
        self.assertIn("noteAppliedOnSkip = false", self.apply_body)
        self.assertIn("noteAppliedOnSkip = true", self.apply_body)
        # Rampa: solo se era la prima applicazione della connessione.
        self.assertIn("armGuardOnComplete = firstGuard", self.apply_body)
        self.assertIn("if (armGuard) maybeNudgeThenArmGuard(", self.ramp)
        # armOrMarkVolumeGuard resta solo dentro maybe/restore: i tre
        # punti first-guard non la chiamano più direttamente.
        for body in (self.apply_body, self.ramp, self.cap, self.guard):
            self.assertNotIn("armOrMarkVolumeGuard(", body)
            self.assertNotIn("VolumeNudgePolicy.decide(", body)

    def test_mai_cap_guard_reapply_sempre_successivi(self):
        # Tetto nel gap: no-op sullo stesso ambito, nessun nudge dal cap.
        self.assertIn("pendingVolumeNudge?.let {", self.cap)
        self.assertIn("matchesKey(it.key, activeKey)", self.cap)
        self.assertNotIn("maybeNudge", self.cap)
        # Riapplicazione della sorveglianza: nessun nudge.
        self.assertNotIn("maybeNudge", self.guard)
        self.assertNotIn("NUDGE", self.guard)
        # Applicazione successiva stessa ambito: early-return nel gap,
        # ambito diverso: pending annullato (nuovo tentativo che riapplica).
        self.assertIn("pendingVolumeNudge?.let {", self.apply_body)
        self.assertIn("it.targetIndex == targetIndex", self.apply_body)
        self.assertIn("cancelVolumeNudge()", self.apply_body)
        # Abort rampa: niente finestra né nudge, segnata come fatta.
        abort = corpo(self.runner, "private fun abortVolumeRamp(")
        self.assertNotIn("maybeNudge", abort)
        self.assertIn("markVolumeGuarded(ramp.outputKey)", abort)
        # Applicazione rifiutata: nessun maybe fuori dal successo.
        self.assertLess(
            self.apply_body.index("music.applyVolume(percent)"),
            self.apply_body.index(
                "maybeNudgeThenArmGuard(targetIndex, noteAppliedOnSkip = true, allowNudge = false)"
            ),
        )

    def test_guardie_fresche_a_ogni_passo_e_passo_giu(self):
        for body in (self.maybe, self.restore):
            self.assertIn("volumeGuardGuardsPass(", body)
            self.assertIn(".volumeNudge", body)
            self.assertIn("music.volumeIndexFor(", body)
            self.assertIn(".volumePercent)", body)
            # Mai nome o indirizzo del dispositivo in registro o stato.
            self.assertNotIn(".name", body)
            self.assertNotIn("addr", body)
            self.assertNotIn("setStatus", body)
        # Passo giù solo dal target esatto, altrimenti sorveglianza normale.
        self.assertIn("music.currentVolumeIndex() != targetIndex", self.maybe)
        self.assertIn("music.applyVolumeIndex(decision.stepIndex)", self.maybe)
        # Passo giù rifiutato: una riga FAILED, sorveglianza normale.
        self.assertEqual(self.maybe.count("LogType.VOLUME"), 1)
        self.assertIn('"NUDGE_FAILED"', self.maybe)
        self.assertNotIn('"NUDGE"', self.maybe)
        # Indice atteso sincronizzato nel gap col passo abbassato.
        self.assertIn(
            "VolumeOverridePolicy.onRampStep(volumeOverride, decision.stepIndex)",
            self.maybe,
        )

    def test_pending_token_wake_lock_e_cancellazioni(self):
        # Piano N° 69, passo 5: la classe è pubblica nel package (la leggono runner e direttore).
        self.assertIn("class PendingVolumeNudge(", self.nudge_src)
        self.assertIn("val key: DeviceKey,", self.nudge_src)
        self.assertIn("val connectionId: Long,", self.nudge_src)
        self.assertIn("val targetIndex: Int,", self.nudge_src)
        self.assertIn("val stepIndex: Int,", self.nudge_src)
        self.assertIn("internal val VOLUME_NUDGE_TOKEN = Any()", self.nudge_src)
        self.assertIn(
            "scheduler.postDelayed(VOLUME_NUDGE_TOKEN, VolumeNudgePolicy.STEP_GAP_MS)", self.maybe
        )
        self.assertIn("VOLUME_NUDGE_TOKEN,", self.maybe)
        self.assertIn("VolumeNudgePolicy.STEP_GAP_MS", self.maybe)
        self.assertIn("updateWakeLock()", self.maybe)
        wake = corpo(self.servizio, "private fun updateWakeLock()")
        self.assertIn("pendingVolumeNudge != null", wake)
        cancella = corpo(self.nudge_src, "fun cancelVolumeNudge(")
        self.assertIn("scheduler.cancel(VOLUME_NUDGE_TOKEN)", cancella)
        # Decisione sull'atteso solo sul volume del dispositivo del
        # pending: attivo e ancora target - 1 atteso azzerato senza
        # cambio a mano permanente (target riapplicabile sullo stesso
        # ambito: lampo senza nuova connessione, routing che torna sullo
        # stesso dispositivo, Ferma-Avvia), diverso intervento e atteso
        # resta. Uscita attiva diversa dal pending: la lettura corrente
        # è quella del ripiego e non condiziona l'azzeramento, decisione
        # rimandata al ritorno del dispositivo.
        self.assertIn(
            "var cancelledVolumeNudgeAwaitingReturn: PendingVolumeNudge? = null",
            self.nudge_src,
        )
        self.assertIn("music.activeOutputKey(music.currentOutputKind()", cancella)
        self.assertIn("matchesKey(pending.key, freshKey)", cancella)
        self.assertIn("VolumeNudgePolicy.cancelDecision(", cancella)
        self.assertIn("activeIsPendingDevice = activeIsPending", cancella)
        self.assertIn(
            "if (activeIsPending) music.currentVolumeIndex() else null", cancella
        )
        self.assertIn("VolumeNudgeCancelDecision.CLEAR_EXPECTED", cancella)
        self.assertIn("VolumeNudgeCancelDecision.KEEP_EXPECTED", cancella)
        self.assertIn("VolumeNudgeCancelDecision.DEFER_UNTIL_RETURN", cancella)
        self.assertIn("cancelledVolumeNudgeAwaitingReturn = pending", cancella)
        self.assertIn(
            "VolumeOverridePolicy.afterCancelledNudgeReturn(", cancella
        )
        # Intervento fuori tolleranza nel gap + cancellazione lampo,
        # routing o Ferma: blocco guardStopped/userOverride anche qui,
        # subito dopo afterCancelledNudgeReturn (ambito del pending già
        # ripristinato, helper gated sulla tolleranza), altrimenti
        # l'atteso target - 1 da solo non ferma «sempre», che nel piano
        # ignora l'atteso e reimporrebbe il target sopra l'intervento.
        self.assertIn(
            "markVolumeNudgeInterventionBlock(pending, cancelledIndex)",
            cancella,
        )
        self.assertLess(
            cancella.index("afterCancelledNudgeReturn"),
            cancella.index("markVolumeNudgeInterventionBlock"),
        )
        self.assertNotIn("userOverride = true", cancella)
        # Risoluzione al ritorno: rilegge il volume del dispositivo,
        # stessa decisione sull'atteso (riapplicabile se target - 1,
        # intervento protetto se diverso), marcatura rimessa per niente
        # secondo nudge, nessun nudge nuovo dalla risoluzione.
        risolvi = corpo(
            self.nudge_src, "fun resolveCancelledVolumeNudgeOnReturn("
        )
        self.assertIn("matchesKey(deferred.key, activeKey)", risolvi)
        # Anche instradamento riletto ora: attivo in cache stantio non
        # deve far decidere la lettura del ripiego.
        self.assertIn("matchesKey(deferred.key, freshKey)", risolvi)
        self.assertIn("deferred.connectionId != volumeConnectionId", risolvi)
        self.assertIn("markVolumeGuarded(deferred.key)", risolvi)
        self.assertIn(
            "VolumeOverridePolicy.afterCancelledNudgeReturn(", risolvi
        )
        self.assertIn("val currentIndex = music.currentVolumeIndex()", risolvi)
        # Stesso blocco alla risoluzione rimandata: intervento
        # target - 2 / target + 2 prima dello scollegamento protetto
        # anche con «sempre», subito dopo il ripristino dell'ambito;
        # entro tolleranza l'helper non blocca e target - 1 resta
        # riapplicabile senza secondo nudge.
        self.assertIn(
            "markVolumeNudgeInterventionBlock(deferred, currentIndex)",
            risolvi,
        )
        self.assertLess(
            risolvi.index("afterCancelledNudgeReturn"),
            risolvi.index("markVolumeNudgeInterventionBlock"),
        )
        self.assertNotIn("maybeNudge", risolvi)
        self.assertNotIn("pendingVolumeNudge = ", risolvi)
        # Snapshot e stato del Piano N° 30 non contaminati da
        # cancellazione e risoluzione: il passo abbassato non diventa
        # ultimo osservato, imposto o candidato snapshot.
        for vietato in (
            "volumeConnectionState",
            "lastObservedVolume",
            "noteAppliedVolume(",
            "updateConnectionObserved(",
            "beginVolumeConnection(",
            "VolumeDisconnectPolicy.freeze(",
            "volumeDisconnect.",
        ):
            self.assertNotIn(vietato, cancella)
            self.assertNotIn(vietato, risolvi)
        # Al massimo un nudge per connessione: la cancellazione consuma
        # la prima sorveglianza di quella connessione (marcatura dopo la
        # decisione sull'atteso, mantenuta anche nel rimando).
        self.assertIn("markVolumeGuarded(pending.key)", cancella)
        self.assertLess(
            cancella.index("afterCancelledNudgeReturn"),
            cancella.index("markVolumeGuarded(pending.key)"),
        )
        # La risoluzione gira al ritorno nel refresh, prima
        # dell'osservazione stabile, e come rete di sicurezza prima di
        # applicazione e tetto.
        refresh_risolvi = corpo(self.servizio, "private fun refreshOutput(")
        self.assertIn("resolveCancelledVolumeNudgeOnReturn()", refresh_risolvi)
        self.assertLess(
            refresh_risolvi.index("resolveCancelledVolumeNudgeOnReturn()"),
            refresh_risolvi.index("observeStableVolume("),
        )
        self.assertIn("resolveCancelledVolumeNudgeOnReturn()", self.apply_body)
        self.assertLess(
            self.apply_body.index("resolveCancelledVolumeNudgeOnReturn()"),
            self.apply_body.index("VolumeGuardPolicy.blocksApply("),
        )
        self.assertIn("resolveCancelledVolumeNudgeOnReturn()", self.cap)
        # Ferma (poi Avvia sullo stesso ambito), destroy, refresh cambio
        # uscita/routing o connessione, nuova finestra/lampo: tutti
        # passano dalla stessa cancellazione che azzera l'atteso.
        self.assertIn(
            "cancelVolumeNudge(updateWake = false)",
            corpo(self.servizio, "override fun onDestroy()"),
        )
        self.assertIn(
            "cancelVolumeNudge(updateWake = false)",
            corpo(self.servizio, "override fun onStartCommand("),
        )
        refresh = corpo(self.servizio, "private fun refreshOutput(")
        self.assertIn("pendingVolumeNudge?.let {", refresh)
        self.assertIn("it.connectionId != volumeConnectionId", refresh)
        self.assertIn("cancelVolumeNudge()", refresh)
        # Nel refresh del routing l'osservazione stabile resta ferma se
        # il nudge era attivo a inizio refresh: snapshot N° 30 intatto.
        self.assertIn("volumeGuard != null || volumeNudgeRunner.pendingVolumeNudge != null", refresh)
        grace = corpo(self.servizio, "private fun openConnectGrace(")
        self.assertIn("cancelVolumeNudge(updateWake = false)", grace)
        # Lampo: la cancellazione precede l'eventuale nuova connessione,
        # così la marcatura consuma la connessione del pending e non
        # quella nuova; senza nuova connessione l'ambito resta lo stesso
        # e il target torna riapplicabile grazie all'atteso azzerato.
        self.assertLess(
            grace.index("cancelVolumeNudge(updateWake = false)"),
            grace.index("volumeConnectionId++"),
        )
        # Nuova connessione vera: rimando della connessione precedente
        # scartato; lampo (nessun incremento) lo conserva per il ritorno.
        self.assertIn("cancelledVolumeNudgeAwaitingReturn = null", grace)
        self.assertLess(
            grace.index("volumeConnectionId++"),
            grace.index("cancelledVolumeNudgeAwaitingReturn = null"),
        )

    def test_ripristino_intervento_e_fallimento(self):
        self.assertIn("VolumeNudgePolicy.restoreDecision(", self.restore)
        self.assertIn("VolumeNudgeRestoreDecision.ABORT_INTERVENED", self.restore)
        # Intervento nel gap: nessuna forzatura e finestra specifica con
        # base target - 1, mai la finestra normale con base al target
        # (target - 2 / target + 2 si riclassificherebbero salto del
        # sistema, REAPPLY, annullando la scelta a mano).
        intervenuto = self.restore[
            self.restore.index("ABORT_INTERVENED") : self.restore.index("RESTORE ->")
        ]
        self.assertIn(
            "armOrMarkVolumeGuardAfterNudgeIntervention(pending, currentIndex)",
            intervenuto,
        )
        self.assertNotIn("armOrMarkVolumeGuard(pending.targetIndex)", intervenuto)
        self.assertNotIn("applyVolumeIndex", intervenuto)
        arm = corpo(
            self.nudge_src,
            "private fun armOrMarkVolumeGuardAfterNudgeIntervention(",
        )
        self.assertIn(
            "markVolumeNudgeInterventionBlock(pending, intervenedIndex)", arm
        )
        self.assertIn(
            "startVolumeGuard(pending.targetIndex, intervenedIndex, nudgeStepIndex = pending.stepIndex)", arm
        )
        # Fuori tolleranza: blocco imposizioni stessa connessione/target
        # come dopo STOP_USER, anche con «sempre», in un unico helper.
        # Helper unico in tutti i percorsi in cui l'intervento si legge
        # sul dispositivo del pending: definizione + finestra specifica,
        # uscita anticipata del ripristino, cancellazione immediata e
        # risoluzione rimandata.
        # (Piano N° 69, passo 5: tutti in VolumeNudgeRunner.)
        self.assertEqual(
            self.nudge_src.count("markVolumeNudgeInterventionBlock("), 5
        )
        self.assertEqual(self.servizio.count("markVolumeNudgeInterventionBlock("), 0)
        blocco = corpo(
            self.nudge_src, "private fun markVolumeNudgeInterventionBlock("
        )
        self.assertIn(
            "VolumeNudgePolicy.interventionBlocksApply(", blocco
        )
        self.assertIn("guardStoppedConnectionId = pending.connectionId", blocco)
        self.assertIn("guardStoppedKey = pending.key", blocco)
        self.assertIn("guardStoppedTargetIndex = pending.targetIndex", blocco)
        self.assertIn("userOverride = true", blocco)
        # Uscita anticipata del ripristino (guardie cadute, opt-in
        # spento, target cambiato): niente forzatura né finestra, ma
        # stesso blocco se l'intervento fuori tolleranza si legge sul
        # dispositivo del pending, così «sempre» non reimpone sopra la
        # scelta a mano quando le guardie tornano; atteso deciso lì
        # (azzerato se ancora target - 1). Uscita attiva diversa:
        # lettura del ripiego, decisione rimandata al ritorno.
        anticipata = self.restore[
            self.restore.index("!host.serviceEnabled") : self.restore.index(
                "VolumeNudgePolicy.restoreDecision("
            )
        ]
        self.assertIn("!eff.volumeNudge", anticipata)
        self.assertIn("matchesKey(pending.key, freshKey)", anticipata)
        self.assertIn(
            "VolumeOverridePolicy.afterCancelledNudgeReturn(", anticipata
        )
        self.assertIn(
            "markVolumeNudgeInterventionBlock(pending, currentIndex)", anticipata
        )
        self.assertIn("cancelledVolumeNudgeAwaitingReturn = pending", anticipata)
        self.assertNotIn("applyVolumeIndex", anticipata)
        self.assertNotIn("startVolumeGuard", anticipata)
        self.assertLess(
            anticipata.index("afterCancelledNudgeReturn"),
            anticipata.index("markVolumeNudgeInterventionBlock"),
        )
        start = corpo(self.guard_runner, "fun startVolumeGuard(")
        self.assertIn("VolumeGuardPolicy.startAfterNudgeIntervention(", start)
        self.assertIn("intervenedIndex", start)
        # Ripristino: un solo retry immediato (due applicazioni in tutto).
        self.assertEqual(
            self.restore.count("music.applyVolumeIndex(pending.targetIndex)"), 2
        )
        # Fallimento: atteso azzerato, nessun userOverride permanente,
        # riga FAILED, nessuna finestra sul passo abbassato.
        self.assertIn(
            "VolumeOverridePolicy.onRampRetryableStop(volumeOverride)", self.restore
        )
        self.assertNotIn("userOverride = true", self.restore)
        self.assertIn('"NUDGE_FAILED"', self.restore)
        self.assertIn("markVolumeGuarded(pending.key)", self.restore)
        # Successo: riga NUDGE col target, poi la finestra.
        self.assertIn('"NUDGE"', self.restore)
        self.assertIn("value = pending.targetIndex.toLong()", self.restore)

    def test_collegamento_degli_host_e_niente_android_nei_file_nuovi(self):
        # Revisione E5: gli host del servizio leggono le variabili giuste; i due file nuovi sono puri.
        servizio = sorgente("MusicWatchdogService.kt")
        self.assertIn("override val serviceEnabled: Boolean get() = prefs.enabled", servizio)
        self.assertIn("override val connectedAt: Long get() = this@MusicWatchdogService.connectedAt", servizio)
        self.assertIn("override fun isAnyMusicPlaying(): Boolean = music.isAnyMusicPlaying()", servizio)
        self.assertIn(") = volumeDirector.applyVolumeWithOverride(", servizio)
        for nome in ("VolumeNudgeRunner.kt", "VolumeDirector.kt"):
            self.assertNotIn("import android", sorgente(nome))

    def test_servizio_senza_i_corpi_spostati(self):
        # Piano N° 69, passo 5: ritocco in VolumeNudgeRunner, applicazione in VolumeDirector;
        # il servizio tiene solo creazione, host e chiamate.
        for firma in (
            "fun applyVolumeCap(eff",
            "fun applyAttemptVolume(",
            "private fun maybeNudgeThenArmGuard(",
            "private fun applyVolumeWithOverride(",
            "fun onVolumeNudgeRestore(",
            "fun cancelVolumeNudge(updateWake",
            "fun resolveCancelledVolumeNudgeOnReturn()",
            "class PendingVolumeNudge(",
            "VOLUME_NUDGE_TOKEN = Any()",
            "var pendingVolumeNudge:",
            "var cancelledVolumeNudgeAwaitingReturn:",
        ):
            self.assertNotIn(firma, self.servizio)
        self.assertIn("volumeNudgeRunner = VolumeNudgeRunner(", self.servizio)
        self.assertIn("volumeDirector = VolumeDirector(", self.servizio)

    def test_note_applied_solo_dopo_ripristino_o_senza_nudge(self):
        # Nel maybe l'indice imposto si registra solo nei percorsi senza
        # nudge (noteAppliedOnSkip) e mai dopo la creazione del pending.
        self.assertEqual(
            self.maybe.count("if (noteAppliedOnSkip) noteAppliedVolume("), 3
        )
        dopo_pending = self.maybe[self.maybe.index("pendingVolumeNudge = pending") :]
        self.assertNotIn("noteAppliedVolume(", dopo_pending)
        self.assertNotIn("updateConnectionObserved(", self.maybe)
        # A ripristino riuscito: noteApplied prima della finestra.
        self.assertLess(
            self.restore.index("noteAppliedVolume(pending.targetIndex"),
            self.restore.rindex("armOrMarkVolumeGuard(pending.targetIndex)"),
        )
        # Nel gap: osservazione stabile ferma, ultimo osservato e indice
        # imposto mai target - 1 (LEARN mai abbassato, fail-closed).
        # Piano N° 69: la logica è in VolumeDisconnect.kt, le tre letture dello stato del
        # servizio (nudge, sorveglianza) sono nell'host del servizio.
        vd = sorgente("VolumeDisconnect.kt")
        observe = corpo(vd, "fun observeStableVolume(")
        blocked = corpo(self.servizio, "override fun volumeWorkBlocksObservation(")
        unrestored = corpo(self.servizio, "override fun isUnrestoredNudgeStep(")
        self.assertIn("volumeObservationBlocked(key)", observe)
        self.assertIn("host.volumeWorkBlocksObservation(key)", vd)
        self.assertIn("host.isUnrestoredNudgeStep(key, index)", observe)
        self.assertIn("pendingVolumeNudge != null", blocked)
        # Anche con cancellazione rimandata non risolta su quel
        # dispositivo: passo abbassato mai osservato come stabile.
        self.assertIn("cancelledVolumeNudgeAwaitingReturn?.let {", blocked)
        # E dopo la risoluzione, finché il target non è riapplicato
        # (atteso azzerato nello stesso ambito): mai stabile a target - 1.
        self.assertIn("index == VolumeNudgePolicy.stepIndexFor(overrideTarget, music.maxVolumeIndex())", unrestored)
        self.assertIn("volumeOverride.expectedIndex == null", unrestored)
        refresh = corpo(self.servizio, "private fun refreshOutput(")
        self.assertIn("volumeGuard != null || volumeNudgeRunner.pendingVolumeNudge != null", refresh)
        self.assertIn("cancelledVolumeNudgeAwaitingReturn?.let {", refresh)
        nudge_step = corpo(self.servizio, "override fun isNudgeStep(")
        self.assertIn("pendingVolumeNudge?.let {", nudge_step)
        self.assertIn("cancelledVolumeNudgeAwaitingReturn?.let {", nudge_step)
        self.assertIn("index == it.stepIndex", nudge_step)
        for firma in (
            "fun updateConnectionObserved(",
            "fun noteAppliedVolume(",
        ):
            body = corpo(vd, firma)
            self.assertIn("host.isNudgeStep(key, connectionId, index)", body)


class RegistroTest(unittest.TestCase):
    def test_vol_nudge_codici_chiusi_e_testi_italiani(self):
        registro = sorgente("EventLog.kt")
        self.assertIn('"NUDGE" -> "Volume ri-sincronizzato', registro)
        self.assertIn('"NUDGE_FAILED" -> "Ri-sincronizzazione del volume non', registro)
        self.assertIn("Piano N° 43", registro)


class UiTest(unittest.TestCase):
    def test_switch_solo_bluetooth_vicino_salva_mano_e_disconnessione(self):
        layout = ET.parse(MAIN / "res" / "layout" / "dialog_device_profile.xml").getroot()
        ids = [el.get(f"{AND}id") or "" for el in layout.iter()]
        self.assertIn("@+id/profVolumeNudge", ids)
        self.assertIn("@+id/profVolumeNudgeNote", ids)
        self.assertLess(ids.index("@+id/profSaveManual"), ids.index("@+id/profVolumeNudge"))
        self.assertLess(
            ids.index("@+id/profDisconnectVolume"), ids.index("@+id/profVolumeNudge")
        )
        self.assertLess(ids.index("@+id/profVolumeNudge"), ids.index("@+id/profMaxOwn"))
        switch = [
            el for el in layout.iter() if el.get(f"{AND}id") == "@+id/profVolumeNudge"
        ][0]
        self.assertTrue(switch.tag.endswith("MaterialSwitch"))
        strings = ET.parse(MAIN / "res" / "values" / "strings.xml").getroot()
        valori = {el.get("name"): el.text or "" for el in strings.iter("string")}
        self.assertEqual(
            valori["device_volume_nudge"],
            "Ri-sincronizza il volume alla connessione",
        )
        self.assertEqual(
            valori["device_volume_nudge_note"],
            "Per cuffie o autoradio che ignorano il volume impostato: alla "
            "connessione, se il volume è già quello giusto, lo sposta di un "
            "passo e lo rimette subito, e si può sentire una breve variazione. "
            "Accendilo solo se questo dispositivo suona a un volume diverso "
            "da quello mostrato.",
        )
        self.assertIn("device_summary_volume_nudge", valori)
        activity = sorgente("DevicesActivity.kt")
        self.assertIn("R.id.profVolumeNudge", activity)
        self.assertIn("VolumeNudgePolicy.appliesTo(row.key.kind)", activity)
        self.assertIn("!VolumeNudgePolicy.appliesTo(row.key.kind)", activity)
        self.assertIn("volumeNudge = volumeNudge.isChecked", activity)
        self.assertIn("R.string.device_summary_volume_nudge", activity)
        # Summary, edited e «Annulla» di Dimentica allineati.
        rows = sorgente("DeviceRows.kt")
        self.assertIn("volumeNudge = volumeNudge && VolumeNudgePolicy.appliesTo(p.key.kind)", rows)
        self.assertIn(
            "volumeNudge = VolumeNudgePolicy.appliesTo(row.key.kind) && p?.volumeNudge == true",
            rows,
        )
        snackbar = sorgente("SnackbarPolicy.kt")
        self.assertIn("a.volumeNudge == b.volumeNudge", snackbar)
        self.assertIn("fun restoreDevice(", snackbar)


if __name__ == "__main__":
    unittest.main()
