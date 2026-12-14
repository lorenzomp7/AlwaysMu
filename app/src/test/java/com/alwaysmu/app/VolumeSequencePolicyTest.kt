package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sequenza del volume alla connessione (Piano N° 11): funzioni pure e scenari combinati. */
class VolumeSequencePolicyTest {

    private val car = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")

    @Test
    fun `applicazione alla connessione - 1,3 s con la connessione di 0,2 s fa`() {
        assertEquals(
            1_300L,
            VolumeSequencePolicy.connectApplyDelayMs(
                firstGuard = true, busy = false, guardsPass = true,
                connectedAtMs = 5_000L, nowMs = 5_200L, graceMs = 5_000L,
            ),
        )
        // Finestra di tolleranza e attesa già passate: subito.
        assertEquals(
            0L,
            VolumeSequencePolicy.connectApplyDelayMs(true, false, true, 5_000L, 8_000L, 5_000L),
        )
    }

    @Test
    fun `applicazione alla connessione - niente se gia sorvegliata, occupata, guardie cadute o fuori tempo`() {
        fun d(first: Boolean = true, busy: Boolean = false, pass: Boolean = true, now: Long = 5_200L, grace: Long = 5_000L) =
            VolumeSequencePolicy.connectApplyDelayMs(first, busy, pass, 5_000L, now, grace)
        assertNull(d(first = false))
        assertNull(d(busy = true))
        assertNull(d(pass = false))
        // Oltre max(attesa, SETTLE) + 2 s dalla connessione: fuori tempo.
        assertEquals(0L, d(now = 5_000L + 5_000L + 2_000L))
        assertNull(d(now = 5_000L + 5_000L + 2_001L))
        // Con la tolleranza a 0 vale almeno SETTLE_MS: 1,5 + 2 s.
        assertEquals(0L, d(now = 5_000L + 3_500L, grace = 0L))
        assertNull(d(now = 5_000L + 3_501L, grace = 0L))
        // Nessuna connessione nota o orologio indietro.
        assertNull(VolumeSequencePolicy.connectApplyDelayMs(true, false, true, 0L, 5_200L, 5_000L))
        assertNull(VolumeSequencePolicy.connectApplyDelayMs(true, false, true, 5_000L, 4_000L, 5_000L))
    }

    @Test
    fun `ancora della salita in attesa - la piu recente tra fine tentativo e connessione`() {
        assertNull(VolumeSequencePolicy.rampAnchorAgeMs(0L, 0L, 50_000L))
        assertEquals(10_000L, VolumeSequencePolicy.rampAnchorAgeMs(40_000L, 0L, 50_000L))
        // Connessione più recente del tentativo: età 0, senza limite di tempo.
        assertEquals(0L, VolumeSequencePolicy.rampAnchorAgeMs(0L, 45_000L, 50_000L))
        assertEquals(0L, VolumeSequencePolicy.rampAnchorAgeMs(40_000L, 45_000L, 50_000L))
        assertEquals(5_000L, VolumeSequencePolicy.rampAnchorAgeMs(45_000L, 40_000L, 50_000L))
    }

    @Test
    fun `applicazione alla connessione annullata - si ripianifica finche non e partita`() {
        // Attesa cancellata (uscita cambiata, ricollegamento, Ferma): nessuna applicazione avvenuta.
        assertTrue(VolumeSequencePolicy.connectApplyPending(null, 5L))
        assertTrue(VolumeSequencePolicy.connectApplyPending(4L, 5L))
        // Partita per questa connessione: non si ripete.
        assertFalse(VolumeSequencePolicy.connectApplyPending(5L, 5L))
    }

    @Test
    fun `ancora - dopo un tentativo piu recente vale il limite di 30 s`() {
        assertEquals(10_000L, VolumeSequencePolicy.rampAnchorAgeMs(40_000L, 2_000L, 50_000L))
    }

    @Test
    fun `tetto - mai dentro la finestra ne nel gap del nudge`() {
        assertTrue(VolumeSequencePolicy.capAllowed(guardActive = false, nudgeSameScope = false, capsVolume = true))
        assertFalse(VolumeSequencePolicy.capAllowed(guardActive = true, nudgeSameScope = false, capsVolume = true))
        assertFalse(VolumeSequencePolicy.capAllowed(guardActive = false, nudgeSameScope = true, capsVolume = true))
        assertFalse(VolumeSequencePolicy.capAllowed(guardActive = false, nudgeSameScope = false, capsVolume = false))
    }

    // ---- scenari combinati con le policy vere ----

    @Test
    fun `a - test della voce - 100 per cento salvato, profilo 60, solo all avvio, dopo 5 s resta 60`() {
        val max = 15
        val target = VolumeMath.indexFor(60, max)
        assertEquals(9, target)
        // Connessione a t=0, volume del sistema a 15, musica ferma, nessun volume graduale.
        val delay = VolumeSequencePolicy.connectApplyDelayMs(true, false, true, 1_000L, 1_000L, 5_000L)
        assertEquals(1_500L, delay)
        val plan = VolumeOverridePolicy.plan(
            VolumeOverrideState(), car, connectionId = 1L, targetIndex = target, currentIndex = 15,
            enforceVolume = false,
        )
        assertTrue(plan.shouldApply)
        var volume = target // applicato a t=1500
        var state = VolumeGuardPolicy.start(1L, car, target, nowMs = 1_500L, systemIndex = 15)
        // Il sistema rimette il suo volume a t=2000: salto esatto.
        volume = 15
        var d = VolumeGuardPolicy.onExactChange(state, 9, 15, 2_000L)
        assertEquals(VolumeGuardAction.REAPPLY, d.action)
        volume = 9
        state = d.state
        // Eco della nostra reimpostazione e riletture fino a 5 s.
        d = VolumeGuardPolicy.onExactChange(state, 15, 9, 2_050L)
        assertEquals(VolumeGuardAction.IGNORE, d.action)
        state = d.state
        var t = 2_500L
        while (t <= 5_500L) {
            d = VolumeGuardPolicy.onObserved(state, volume, t)
            assertTrue(d.action == VolumeGuardAction.IGNORE || d.action == VolumeGuardAction.EXPIRED)
            state = d.state
            t += 500L
        }
        assertEquals(9, volume)
    }

    @Test
    fun `b - tasti in su - mai riabbassato, imposizioni bloccate anche con sempre`() {
        var state = VolumeGuardPolicy.start(1L, car, 9, nowMs = 1_500L, systemIndex = 15)
        state = VolumeGuardPolicy.onExactChange(state, 9, 10, 2_000L).state
        val stop = VolumeGuardPolicy.onExactChange(state, 10, 11, 2_100L)
        assertEquals(VolumeGuardAction.STOP_USER, stop.action)
        var s = stop.state
        for (to in 12..14) {
            val d = VolumeGuardPolicy.onExactChange(s, to - 1, to, 2_100L + to * 10L)
            assertEquals(VolumeGuardAction.IGNORE, d.action)
            s = d.state
        }
        // Letture raggruppate dopo: sempre solo registrate.
        assertEquals(VolumeGuardAction.IGNORE, VolumeGuardPolicy.onObserved(s, 14, 3_000L).action)
        assertTrue(VolumeGuardPolicy.shouldSave(s, saveEnabled = true))
        // «sempre»: il blocco vale per la stessa connessione, dispositivo e target.
        assertTrue(VolumeGuardPolicy.blocksApply(1L, car, 9, 1L, car, 9))
    }

    @Test
    fun `c - tetto al 50 - il target ha il tetto, il tetto tace nella finestra e riabbassa dopo`() {
        val max = 15
        val capIndex = VolumeMath.indexFor(50, max)
        val target = minOf(VolumeMath.indexFor(60, max), capIndex)
        assertEquals(capIndex, target)
        val state = VolumeGuardPolicy.start(1L, car, target, nowMs = 1_500L, systemIndex = 15)
        // Nella finestra il tetto non agisce.
        assertFalse(VolumeSequencePolicy.capAllowed(guardActive = true, nudgeSameScope = false, capsVolume = true))
        // L'utente alza il volume a passi sopra il tetto: la finestra si ferma, mai reimposto.
        var s = VolumeGuardPolicy.onExactChange(state, target, target + 1, 2_000L).state
        val stop = VolumeGuardPolicy.onExactChange(s, target + 1, target + 2, 2_100L)
        assertEquals(VolumeGuardAction.STOP_USER, stop.action)
        // A finestra chiusa il tetto torna ad agire.
        assertTrue(VolumeSequencePolicy.capAllowed(guardActive = false, nudgeSameScope = false, capsVolume = true))
    }

    @Test
    fun `d - rampa con 20 e profilo 60 a musica ferma - punto di partenza, poi passi, finestra alla fine`() {
        val max = 15
        val current = VolumeMath.indexFor(20, max)
        val target = VolumeMath.indexFor(60, max)
        assertTrue(VolumeRampPolicy.isGradual(current, target, max))
        val held = VolumeRampPolicy.rampStart(
            true, atStart = true, musicStarted = VolumeSequencePolicy.musicStarted(false, false, playingNow = false),
            planApplies = true, rampFrom = null, userOverride = false, currentIndex = current,
            targetIndex = target, maxIndex = max,
        )
        assertEquals(VolumeRampPolicy.RampStart(target - 2, true), held)
        // Musica che parte entro 30 s dall'applicazione alla connessione: la salita riprende.
        val age = VolumeSequencePolicy.rampAnchorAgeMs(0L, connectPreStartAtMs = 2_000L, nowMs = 20_000L)
        assertTrue(
            VolumeRampPolicy.resumesPendingRamp(
                rampPending = true, playing = true, attemptInProgress = false, sameScope = true,
                msSinceAttemptEnd = age,
            ),
        )
        // Ancora della connessione: nessun limite di 30 s, finché il servizio vede lo stesso ambito.
        val old = VolumeSequencePolicy.rampAnchorAgeMs(0L, connectPreStartAtMs = 2_000L, nowMs = 400_000L)
        assertTrue(
            VolumeRampPolicy.resumesPendingRamp(
                rampPending = true, playing = true, attemptInProgress = false, sameScope = true,
                msSinceAttemptEnd = old,
            ),
        )
        // La finestra della connessione si apre a rampa finita: parte dal target.
        val state = VolumeGuardPolicy.start(1L, car, target, nowMs = 25_000L, systemIndex = current)
        assertEquals(target, state.lastObservedIndex)
        // Quella sul punto di partenza (musica ferma) ha la base su target - 2.
        val hold = VolumeGuardPolicy.start(1L, car, target - 2, nowMs = 2_000L, systemIndex = current, rampTargetIndex = target)
        assertEquals(target - 2, hold.lastObservedIndex)
    }

    @Test
    fun `e - intervento nel nudge seguito da eventi esatti - mai reimposto`() {
        // Gap del nudge: target 8, passo abbassato 7; l'utente porta il volume a 10.
        var state = VolumeGuardPolicy.startAfterNudgeIntervention(
            connectionId = 1L, outputKey = car, targetIndex = 8, stepIndex = 7, intervenedIndex = 10, nowMs = 10_000L,
        )
        assertTrue(state.userStopped)
        for (to in 11..13) {
            val d = VolumeGuardPolicy.onExactChange(state, to - 1, to, 10_000L + to * 20L)
            assertEquals(VolumeGuardAction.IGNORE, d.action)
            state = d.state
        }
        // Anche un salto esatto, da fermo, è solo registrato.
        assertEquals(
            VolumeGuardAction.IGNORE,
            VolumeGuardPolicy.onExactChange(state, 13, 15, 10_400L).action,
        )
    }

    // ---- voce 28, correzione dopo le revisioni ----

    @Test
    fun `musicStarted - nel tentativo vale il PLAYING visto, fuori la musica ora`() {
        assertFalse(VolumeSequencePolicy.musicStarted(attemptInProgress = true, playingSeen = false, playingNow = true))
        assertTrue(VolumeSequencePolicy.musicStarted(attemptInProgress = true, playingSeen = true, playingNow = false))
        assertTrue(VolumeSequencePolicy.musicStarted(attemptInProgress = false, playingSeen = false, playingNow = true))
        assertFalse(VolumeSequencePolicy.musicStarted(attemptInProgress = false, playingSeen = true, playingNow = false))
    }

    @Test
    fun `ancora sospesa - eta 0 anche dopo 10 minuti`() {
        val now = 40_000L + 600_000L
        assertEquals(0L, VolumeSequencePolicy.rampAnchorAgeMs(40_000L, 0L, now, suspended = true))
        assertEquals(0L, VolumeSequencePolicy.rampAnchorAgeMs(0L, 0L, now, suspended = true))
        assertEquals(600_000L, VolumeSequencePolicy.rampAnchorAgeMs(40_000L, 0L, now, suspended = false))
    }

    @Test
    fun `tetto - mai mentre i passi della salita girano`() {
        assertFalse(
            VolumeSequencePolicy.capAllowed(
                guardActive = false, nudgeSameScope = false, capsVolume = true, rampActive = true,
            ),
        )
        assertTrue(
            VolumeSequencePolicy.capAllowed(
                guardActive = false, nudgeSameScope = false, capsVolume = true, rampActive = false,
            ),
        )
    }

    @Test
    fun `windowGoverns - finestra normale sul target, quella sul punto di partenza solo a musica ferma`() {
        // Finestra normale: governa se il target è lo stesso.
        assertTrue(VolumeSequencePolicy.windowGoverns(10, null, 10, musicStarted = true))
        assertFalse(VolumeSequencePolicy.windowGoverns(9, null, 10, musicStarted = false))
        // Sul punto di partenza (base 8, target vero 10): governa a musica ferma, non quando parte.
        assertTrue(VolumeSequencePolicy.windowGoverns(8, 10, 10, musicStarted = false))
        assertFalse(VolumeSequencePolicy.windowGoverns(8, 10, 10, musicStarted = true))
        assertFalse(VolumeSequencePolicy.windowGoverns(8, 11, 10, musicStarted = false))
    }

    @Test
    fun `afterGuardReapply - sul punto di partenza resta in attesa su quello, altrimenti applicato`() {
        val override = VolumeOverrideState(car, 1L, 10, expectedIndex = 8, rampPending = true, rampSuspended = true)
        val hold = VolumeGuardPolicy.start(1L, car, 8, 1_500L, systemIndex = 15, rampTargetIndex = 10)
        val held = VolumeSequencePolicy.afterGuardReapply(override, hold)
        assertTrue(held.rampPending)
        assertFalse(held.rampSuspended)
        assertEquals(8, held.expectedIndex)
        val normal = VolumeGuardPolicy.start(1L, car, 10, 1_500L, systemIndex = 15)
        val applied = VolumeSequencePolicy.afterGuardReapply(override, normal)
        assertFalse(applied.rampPending)
        assertEquals(10, applied.expectedIndex)
    }

    @Test
    fun `rampResumeAllowed - la pausa a tempo non conta`() {
        assertTrue(VolumeSequencePolicy.rampResumeAllowed(playing = true, inCall = false, quiet = false))
        assertFalse(VolumeSequencePolicy.rampResumeAllowed(playing = false, inCall = false, quiet = false))
        assertFalse(VolumeSequencePolicy.rampResumeAllowed(playing = true, inCall = true, quiet = false))
        assertFalse(VolumeSequencePolicy.rampResumeAllowed(playing = true, inCall = false, quiet = true))
    }

    @Test
    fun `f - il sistema rimette il 100 per cento nella finestra sul punto di partenza, poi parte la musica`() {
        val target = 10
        var override = VolumeOverrideState(car, 1L, target, expectedIndex = 8, rampPending = true)
        var guard = VolumeGuardPolicy.start(1L, car, 8, 1_500L, systemIndex = 15, rampTargetIndex = target)
        assertEquals(target, VolumeGuardPolicy.profileTargetIndex(guard))
        assertTrue(VolumeSequencePolicy.windowGoverns(guard.targetIndex, guard.rampTargetIndex, target, musicStarted = false))
        // Salto esatto del sistema a 15: la finestra reimposta il punto di partenza.
        val d = VolumeGuardPolicy.onExactChange(guard, 8, 15, 2_000L)
        assertEquals(VolumeGuardAction.REAPPLY, d.action)
        guard = d.state
        override = VolumeSequencePolicy.afterGuardReapply(override, guard)
        assertTrue(override.rampPending)
        assertEquals(8, override.expectedIndex)
        // La musica parte: la finestra non governa più, il piano vede il punto di partenza e sale.
        assertFalse(VolumeSequencePolicy.windowGoverns(guard.targetIndex, guard.rampTargetIndex, target, musicStarted = true))
        val plan = VolumeOverridePolicy.plan(override, car, 1L, target, 8, tolerantPending = false, systemIndex = 15)
        assertTrue(plan.shouldApply)
        val start = VolumeRampPolicy.rampStart(
            true, atStart = false, musicStarted = true, planApplies = plan.shouldApply, rampFrom = plan.rampFrom,
            userOverride = plan.state.userOverride, currentIndex = 8, targetIndex = target, maxIndex = 15,
        )
        assertEquals(VolumeRampPolicy.RampStart(8, false), start)
    }

    @Test
    fun `g - il sistema rimette il 100 per cento dopo la finestra, poi parte la musica`() {
        val target = 10
        val override = VolumeOverrideState(car, 1L, target, expectedIndex = 8, rampPending = true)
        val plan = VolumeOverridePolicy.plan(override, car, 1L, target, 15, tolerantPending = false, systemIndex = 15)
        assertTrue(plan.shouldApply)
        assertFalse(plan.state.userOverride)
        assertEquals(8, plan.rampFrom)
        val start = VolumeRampPolicy.rampStart(
            true, atStart = false, musicStarted = true, planApplies = true, rampFrom = plan.rampFrom,
            userOverride = false, currentIndex = 15, targetIndex = target, maxIndex = 15,
        )!!
        assertEquals(8, start.index)
        // L'eco del 15 alla prima lettura dopo il salto in giù non è un tocco.
        val echo = VolumeRampPolicy.echoAfterStep(15, start.index)
        assertEquals(15, echo)
        assertFalse(VolumeRampPolicy.shouldAbortStep(8, 15, echo, systemIndex = 15))
    }

    @Test
    fun `h - chiamata a meta salita, ripresa 10 minuti dopo dal volume lasciato`() {
        val target = 10
        val running = VolumeOverrideState(car, 1L, target, expectedIndex = 9)
        val suspended = VolumeOverridePolicy.onRampSuspended(running, car, 1L, target, atIndex = 9)
        assertFalse(suspended.userOverride)
        val age = VolumeSequencePolicy.rampAnchorAgeMs(40_000L, 0L, 40_000L + 600_000L, suspended.rampSuspended)
        assertTrue(
            VolumeRampPolicy.resumesPendingRamp(
                suspended.rampPending, playing = true, attemptInProgress = false, sameScope = true, msSinceAttemptEnd = age,
            ),
        )
        val plan = VolumeOverridePolicy.plan(suspended, car, 1L, target, 9, tolerantPending = false)
        val start = VolumeRampPolicy.rampStart(
            true, atStart = false, musicStarted = true, planApplies = plan.shouldApply, rampFrom = plan.rampFrom,
            userOverride = plan.state.userOverride, currentIndex = 9, targetIndex = target, maxIndex = 15,
        )
        assertEquals(VolumeRampPolicy.RampStart(9, false), start)
        assertEquals(listOf(10), VolumeRampPolicy.plan(9, target, 15))
    }

    @Test
    fun `i - pausa a tempo alla connessione, punto di partenza e poi ripresa ammessa`() {
        val start = VolumeRampPolicy.rampStart(
            true, atStart = true, musicStarted = false, planApplies = true, rampFrom = null,
            userOverride = false, currentIndex = 15, targetIndex = 10, maxIndex = 15,
        )
        assertEquals(VolumeRampPolicy.RampStart(8, true), start)
        assertTrue(VolumeSequencePolicy.rampResumeAllowed(playing = true, inCall = false, quiet = false))
    }

    @Test
    fun `rampGoverns - la salita in corso governa lo stesso ambito`() {
        val other = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "EF:01")
        assertTrue(VolumeSequencePolicy.rampGoverns(car, 1L, 10, car, 1L, 10))
        assertTrue(VolumeSequencePolicy.rampGoverns(car, 1L, 10, car.copy(name = "Rinominata"), 1L, 10))
        assertFalse(VolumeSequencePolicy.rampGoverns(car, 1L, 10, other, 1L, 10))
        assertFalse(VolumeSequencePolicy.rampGoverns(car, 1L, 10, car, 2L, 10))
        assertFalse(VolumeSequencePolicy.rampGoverns(car, 1L, 10, car, 1L, 11))
        assertFalse(VolumeSequencePolicy.rampGoverns(null, 1L, 10, null, 1L, 10))
    }
}
