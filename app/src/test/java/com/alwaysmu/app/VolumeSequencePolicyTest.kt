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
    fun `rampa tenuta - tentativo prima del play o connessione con musica ferma`() {
        // Come prima: solo il tentativo che non ha ancora visto suonare.
        assertTrue(VolumeSequencePolicy.holdsRamp(true, false, atConnect = false, playingNow = false))
        assertFalse(VolumeSequencePolicy.holdsRamp(true, true, atConnect = false, playingNow = false))
        assertFalse(VolumeSequencePolicy.holdsRamp(false, false, atConnect = false, playingNow = false))
        // Alla connessione senza tentativo: tenuta se la musica è ferma, a passi se suona.
        assertTrue(VolumeSequencePolicy.holdsRamp(false, false, atConnect = true, playingNow = false))
        assertFalse(VolumeSequencePolicy.holdsRamp(false, false, atConnect = true, playingNow = true))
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
    fun `rampa alla connessione - pausa a tempo ignorata solo con la musica ferma`() {
        assertTrue(VolumeSequencePolicy.rampIgnoresSnooze(atConnect = true, playingNow = false))
        assertFalse(VolumeSequencePolicy.rampIgnoresSnooze(atConnect = true, playingNow = true))
        assertFalse(VolumeSequencePolicy.rampIgnoresSnooze(atConnect = false, playingNow = false))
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
        assertTrue(VolumeSequencePolicy.holdsRamp(false, false, atConnect = true, playingNow = false))
        val pre = VolumeRampPolicy.preStartIndex(current, target, max)
        assertEquals(target - 2, pre)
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
        // La finestra si apre a rampa finita: parte dal target.
        val state = VolumeGuardPolicy.start(1L, car, target, nowMs = 25_000L, systemIndex = current)
        assertEquals(target, state.lastObservedIndex)
    }

    @Test
    fun `e - intervento nel nudge seguito da eventi esatti - mai reimposto`() {
        // Gap del nudge: target 8, passo abbassato 7; l'utente porta il volume a 10.
        var state = VolumeGuardPolicy.startAfterNudgeIntervention(
            connectionId = 1L, outputKey = car, targetIndex = 8, intervenedIndex = 10, nowMs = 10_000L,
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
}
