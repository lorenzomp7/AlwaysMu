package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA della voce 28 («Alza gradualmente», correzione fix/28): scenari end to end sulle sole
 * funzioni pure. Il modello [Sim] ricalca le decisioni di `applyVolumeWithOverride`,
 * `applyVolumeRampStep`, `suspendVolumeRamp` e `maybeResumeVolumeRamp` del servizio (stesse
 * chiamate alle policy, nello stesso ordine) con un volume finto e un orologio virtuale; il
 * cablaggio vero nel servizio resta da provare sul telefono. Non cerca stringhe nel sorgente.
 */
class Qa28RampaTest {

    private val car = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")
    private val max = 15

    /** Modello del servizio: volume finto, stato override, salita in corso, orologio virtuale. */
    private inner class Sim(var vol: Int, val target: Int = 10, val systemIndex: Int? = null) {
        var override = VolumeOverrideState()
        var ramp: VolumeRamp? = null
        var nowMs = 0L
        var nextStepAtMs: Long? = null
        val log = mutableListOf<String>()
        var guardsOk = true

        fun cancel() { ramp = null; nextStepAtMs = null }

        /** Come applyVolumeWithOverride dopo la finestra e il tetto. */
        fun apply(
            enforce: Boolean = false, atStart: Boolean = false, musicStarted: Boolean, tolerant: Boolean = true,
        ) {
            val plan = VolumeOverridePolicy.plan(
                override, car, 1L, target, vol, enforceVolume = enforce, tolerantPending = tolerant, systemIndex = systemIndex,
            )
            override = plan.state
            val start = VolumeRampPolicy.rampStart(
                guardsOk, atStart, musicStarted, plan.shouldApply, plan.rampFrom, plan.state.userOverride, vol, target, max,
            )
            if (start == null && !plan.shouldApply) return
            cancel()
            val legacy = start == null && guardsOk && VolumeRampPolicy.isGradual(vol, target, max)
            if (start != null || legacy) {
                val pre = start?.index ?: vol
                val before = vol
                if (pre != vol) { vol = pre; log += "set $pre" }
                if (start?.hold == true) {
                    override = VolumeOverridePolicy.onRampPreStart(override, pre)
                    return
                }
                if (start != null) override = VolumeOverridePolicy.onRampStep(override, pre)
                val steps = VolumeRampPolicy.plan(pre, target, max)
                if (steps.isEmpty()) return
                ramp = VolumeRamp(
                    steps, 0, pre, target, car, 1L,
                    echoIndex = VolumeRampPolicy.echoAfterStep(before, pre), systemIndex = systemIndex,
                )
                nextStepAtMs = nowMs + VolumeRampPolicy.firstStepDelayMs(start != null)
            } else {
                vol = target
                override = VolumeOverridePolicy.onApplied(override)
                log += "set $target"
            }
        }

        /** Come applyVolumeRampStep; [reading] = volume letto (default quello finto). */
        fun step(reading: Int = vol) {
            val r = ramp ?: return
            if (!guardsOk) {
                cancel()
                override = VolumeOverridePolicy.onRampSuspended(override, r.outputKey, r.connectionId, r.targetIndex, r.expectedIndex)
                log += "suspend@${r.expectedIndex}"
                return
            }
            val echo = r.echoIndex
            r.echoIndex = null
            if (VolumeRampPolicy.shouldAbortStep(r.expectedIndex, reading, echo, r.systemIndex)) {
                cancel()
                override = override.copy(userOverride = true)
                log += "abort@$reading"
                return
            }
            if (VolumeRampPolicy.reachedTarget(reading, r.targetIndex, echo)) {
                override = VolumeOverridePolicy.onApplied(override)
                cancel()
                log += "done"
                return
            }
            val s = r.steps[r.nextStep]
            vol = s
            log += "step $s"
            r.echoIndex = VolumeRampPolicy.echoAfterStep(r.expectedIndex, s)
            r.expectedIndex = s
            r.nextStep++
            override = VolumeOverridePolicy.onRampStep(override, s)
            if (r.nextStep >= r.steps.size) { cancel(); log += "end" } else nextStepAtMs = nowMs + VolumeRampPolicy.STEP_DELAY_MS
        }

        /** Avanza l'orologio e fa scattare i passi dovuti. */
        fun advance(ms: Long) {
            val end = nowMs + ms
            while (true) {
                val due = nextStepAtMs ?: break
                if (due > end) break
                nowMs = due
                step()
            }
            nowMs = end
        }

        /** Come maybeResumeVolumeRamp (musica che suona, tentativo non in corso, stesso ambito). */
        fun resume(otherApp: Boolean = false) {
            val ok = VolumeRampPolicy.resumesPendingRamp(
                override.rampPending, playing = true, attemptInProgress = false, sameScope = true,
                msSinceAttemptEnd = VolumeSequencePolicy.rampAnchorAgeMs(0L, 1L, nowMs, override.rampSuspended),
                otherAppPlaying = otherApp,
            )
            if (ok && guardsOk) apply(musicStarted = true, tolerant = false)
        }
    }

    // ---- caso 1/6: tempi della salita dopo PLAYING -------------------------------------------

    @Test
    fun `caso 1 - dopo PLAYING il volume e S fino a 499 ms, S+1 a 500, target a 1000, per ogni target`() {
        for (t in 1..max) {
            val s = maxOf(0, t - 2)
            val sim = Sim(vol = 3, target = t)
            // Tentativo prima del play: punto di partenza, nessuna salita.
            sim.apply(atStart = true, musicStarted = false)
            assertEquals("t=$t prima del play", s, sim.vol)
            assertNull("t=$t nessuna salita prima del play", sim.ramp)
            // PLAYING (tentativo): la salita parte, primo passo a +500.
            sim.apply(atStart = true, musicStarted = true)
            assertEquals("t=$t a 0 ms", s, sim.vol)
            sim.advance(499)
            assertEquals("t=$t a 499 ms", s, sim.vol)
            sim.advance(1)
            assertEquals("t=$t a 500 ms", minOf(t, s + 1), sim.vol)
            sim.advance(500)
            assertEquals("t=$t a 1000 ms", t, sim.vol)
            assertNull("t=$t salita conclusa", sim.ramp)
        }
    }

    // ---- caso 2: volume gia al target o sopra -------------------------------------------------

    @Test
    fun `caso 2 - volume gia al target, a un passo o sopra - si abbassa a S e si risale`() {
        for (start in listOf(9, 10, 12, 15)) {
            val sim = Sim(vol = start)
            sim.apply(atStart = true, musicStarted = false)
            assertEquals("da $start", 8, sim.vol)
            sim.apply(atStart = true, musicStarted = true)
            sim.advance(1_000)
            assertEquals("da $start", 10, sim.vol)
            assertFalse(sim.override.userOverride)
        }
    }

    @Test
    fun `caso 2 - secondo avvio della stessa connessione riparte da S, ma non dopo un cambio a mano`() {
        val sim = Sim(vol = 10)
        sim.apply(atStart = true, musicStarted = false)
        sim.apply(atStart = true, musicStarted = true)
        sim.advance(1_000)
        assertEquals(10, sim.vol)
        // La musica si ferma da sola, secondo tentativo: di nuovo da S.
        sim.apply(atStart = true, musicStarted = false)
        assertEquals(8, sim.vol)
        sim.apply(atStart = true, musicStarted = true)
        sim.advance(1_000)
        assertEquals(10, sim.vol)
        // L'utente abbassa a mano (con solo all'avvio): il terzo avvio non tocca il volume.
        sim.vol = 6
        sim.apply(atStart = true, musicStarted = false)
        assertTrue(sim.override.userOverride)
        assertEquals(6, sim.vol)
        sim.apply(atStart = true, musicStarted = true)
        sim.advance(2_000)
        assertEquals(6, sim.vol)
        assertNull(sim.ramp)
    }

    // ---- caso 8: tocco durante la salita -------------------------------------------------------

    @Test
    fun `caso 8 - un solo tocco, su o giu, ferma la salita e il volume resta dell utente`() {
        for (touch in listOf(+1, -1, +3, -3)) {
            val sim = Sim(vol = 3)
            sim.apply(atStart = true, musicStarted = false)
            sim.apply(atStart = true, musicStarted = true)
            sim.advance(500)               // S+1 = 9
            assertEquals(9, sim.vol)
            sim.vol += touch
            val touched = sim.vol
            sim.advance(500)
            assertEquals("touch=$touch", touched, sim.vol)
            assertNull("touch=$touch", sim.ramp)
            assertTrue("touch=$touch", sim.override.userOverride)
            // Nessun passo successivo né ripresa dal controllo.
            sim.advance(5_000)
            sim.resume()
            assertEquals("touch=$touch", touched, sim.vol)
        }
    }

    @Test
    fun `caso 8 - tocco prima del primo passo (a 300 ms) ferma la salita a S`() {
        val sim = Sim(vol = 3)
        sim.apply(atStart = true, musicStarted = false)
        sim.apply(atStart = true, musicStarted = true)
        sim.advance(300)
        sim.vol = 9 // l'utente tocca su di uno proprio verso il passo atteso
        sim.advance(200)
        assertTrue(sim.override.userOverride)
        assertEquals(9, sim.vol)
        assertNull(sim.ramp)
    }

    // ---- caso 9: eco -------------------------------------------------------------------------

    @Test
    fun `caso 9 - eco del volume vecchio dopo il salto a S non ferma la salita, dopo un passo singolo si`() {
        val sim = Sim(vol = 15)
        sim.apply(atStart = true, musicStarted = true) // connessione con musica: da 15 a 8
        assertEquals(8, sim.vol)
        sim.nowMs += 500
        sim.step(reading = 15) // il Bluetooth riporta ancora 15: eco
        assertEquals(9, sim.vol)
        assertFalse(sim.override.userOverride)
        sim.nowMs += 500
        sim.step(reading = 8) // dopo un passo singolo la lettura 8 e un tocco (nessuna tolleranza)
        assertTrue(sim.override.userOverride)
        assertNull(sim.ramp)
    }

    // ---- caso 10: sistema durante la salita ----------------------------------------------------

    @Test
    fun `caso 10 - salto esatto al volume del sistema a meta salita - nessun tocco, i passi continuano senza extra`() {
        val sim = Sim(vol = 15, systemIndex = 15)
        sim.apply(atStart = true, musicStarted = true)
        assertEquals(8, sim.vol)
        sim.advance(500)
        assertEquals(9, sim.vol)
        // L'autoradio rimette il suo 15.
        sim.vol = 15
        sim.advance(500)
        assertFalse(sim.override.userOverride)
        assertEquals(10, sim.vol)
        assertNull(sim.ramp)
        assertEquals(listOf("set 8", "step 9", "step 10", "end"), sim.log)
    }

    // ---- caso 11: guardie e sospensione --------------------------------------------------------

    @Test
    fun `caso 11 - chiamata a meta salita - sospesa senza tocco, ripresa dal volume lasciato con primo passo a 500 ms`() {
        val sim = Sim(vol = 3)
        sim.apply(atStart = true, musicStarted = false)
        sim.apply(atStart = true, musicStarted = true)
        sim.advance(500)               // 9
        sim.guardsOk = false           // squilla il telefono
        sim.advance(500)
        assertNull(sim.ramp)
        assertEquals(9, sim.vol)
        assertFalse(sim.override.userOverride)
        assertTrue(sim.override.rampSuspended)
        // 10 minuti dopo, a chiamata finita, la musica suona: la salita riprende.
        sim.nowMs += 600_000
        sim.guardsOk = true
        sim.resume()
        assertNotNull(sim.ramp)
        assertEquals(9, sim.vol)
        sim.advance(499)
        assertEquals(9, sim.vol)
        sim.advance(1)
        assertEquals(10, sim.vol)
        assertFalse(sim.override.rampSuspended)
    }

    @Test
    fun `caso 11 - un tocco durante la guardia viene rispettato alla ripresa, anche di un solo indice`() {
        for (touched in listOf(8, 12)) {
            val sim = Sim(vol = 3)
            sim.apply(atStart = true, musicStarted = false)
            sim.apply(atStart = true, musicStarted = true)
            sim.advance(500)
            sim.guardsOk = false
            sim.advance(500)
            sim.vol = touched
            sim.guardsOk = true
            sim.nowMs += 10_000
            sim.resume()
            assertEquals("touched=$touched", touched, sim.vol)
            assertNull("touched=$touched", sim.ramp)
            assertTrue("touched=$touched", sim.override.userOverride)
        }
    }

    @Test
    fun `caso 11 - senza musica il prossimo avvio riparte da S, non dal volume lasciato`() {
        val sim = Sim(vol = 3)
        sim.apply(atStart = true, musicStarted = false)
        sim.apply(atStart = true, musicStarted = true)
        sim.advance(500)               // 9
        sim.guardsOk = false
        sim.advance(500)
        assertEquals(9, sim.vol)
        sim.guardsOk = true
        // Nuovo tentativo (musica ferma): punto di partenza S, non 9.
        sim.apply(atStart = true, musicStarted = false)
        assertEquals(8, sim.vol)
        sim.apply(atStart = true, musicStarted = true)
        sim.advance(1_000)
        assertEquals(10, sim.vol)
    }

    @Test
    fun `caso 11 - la salita sospesa non riprende se suona un altra app`() {
        val sim = Sim(vol = 3)
        sim.apply(atStart = true, musicStarted = false)
        sim.apply(atStart = true, musicStarted = true)
        sim.advance(500)
        sim.guardsOk = false
        sim.advance(500)
        sim.guardsOk = true
        sim.resume(otherApp = true)
        assertNull(sim.ramp)
        assertEquals(9, sim.vol)
    }

    // ---- caso 18: scollegamento ----------------------------------------------------------------

    @Test
    fun `caso 18 - connessione nuova dopo una sospensione - ambito nuovo, la vecchia attesa non vale`() {
        val suspended = VolumeOverridePolicy.onRampSuspended(
            VolumeOverrideState(car, 1L, 10, expectedIndex = 9), car, 1L, 10, atIndex = 9,
        )
        assertTrue(suspended.rampPending && suspended.rampSuspended)
        // Nuova connessione (id 2): il piano riparte da zero, nessuna salita in attesa ereditata.
        val plan = VolumeOverridePolicy.plan(suspended, car, 2L, 10, currentIndex = 9)
        assertFalse(plan.state.rampPending)
        assertFalse(plan.state.rampSuspended)
        assertNull(plan.rampFrom)
        assertTrue(plan.shouldApply)
    }

    @Test
    fun `caso 18 - sospendere con un ambito gia cambiato non sporca lo stato nuovo`() {
        val fresh = VolumeOverrideState(car, 2L, 10, expectedIndex = 10)
        assertEquals(fresh, VolumeOverridePolicy.onRampSuspended(fresh, car, 1L, 10, atIndex = 9))
        assertEquals(
            fresh,
            VolumeOverridePolicy.onRampSuspended(fresh, DeviceKey.SPEAKER, 2L, 10, atIndex = 9),
        )
    }

    // ---- caso 19: bordi ------------------------------------------------------------------------

    @Test
    fun `caso 19 - target 0 e opt-in spento non hanno punto di partenza, target 1 parte da 0 e arriva a 1`() {
        assertNull(VolumeRampPolicy.rampStart(true, true, false, true, null, false, 5, 0, max))
        assertNull(VolumeRampPolicy.rampStart(false, true, false, true, null, false, 5, 10, max))
        val sim = Sim(vol = 7, target = 1)
        sim.apply(atStart = true, musicStarted = false)
        assertEquals(0, sim.vol)
        sim.apply(atStart = true, musicStarted = true)
        sim.advance(500)
        assertEquals(1, sim.vol)
        assertNull(sim.ramp)
    }

    // ---- caso 14: tetto -----------------------------------------------------------------------

    @Test
    fun `caso 14 - con il tetto il target e il tetto e i passi non lo superano mai`() {
        // Scelto 15, tetto 6: la policy riceve gia 6.
        val sim = Sim(vol = 15, target = 6)
        sim.apply(atStart = true, musicStarted = true)
        assertEquals(4, sim.vol)
        val seen = mutableListOf(sim.vol)
        repeat(4) { sim.advance(500); seen += sim.vol }
        assertEquals(6, sim.vol)
        assertTrue(seen.all { it <= 6 })
    }

    // ---- caso 17: wake lock (parte pura) ---------------------------------------------------------

    @Test
    fun `caso 17 - il lavoro in corso tiene il wake lock anche in attesa d uscita e in fascia, mai con keepAwake spento`() {
        for (decision in OutputDecision.entries) for (quiet in listOf(false, true)) {
            assertTrue(
                "busy $decision quiet=$quiet",
                WakePolicy.shouldHold(true, busy = true, reconnectSnooze = false, decision = decision, quietHold = quiet),
            )
            assertFalse(
                "keepAwake spento",
                WakePolicy.shouldHold(false, busy = true, reconnectSnooze = false, decision = decision, quietHold = quiet),
            )
        }
    }

    // ---- «sempre» ---------------------------------------------------------------------------------

    @Test
    fun `caso 4 - sempre, musica ferma alla connessione - S tenuto e reimposto, non sale, con la musica sale`() {
        val sim = Sim(vol = 15)
        sim.apply(enforce = true, atStart = true, musicStarted = false)
        assertEquals(8, sim.vol)
        // Il sistema rimette 15: il controllo «sempre» lo riporta a S.
        sim.vol = 15
        sim.apply(enforce = true, musicStarted = false)
        assertEquals(8, sim.vol)
        assertNull(sim.ramp)
        // Parte la musica: il controllo successivo fa salire da S.
        sim.apply(enforce = true, musicStarted = true)
        assertNotNull(sim.ramp)
        sim.advance(1_000)
        assertEquals(10, sim.vol)
    }

    @Test
    fun `caso 5 - dopo la finestra il sistema rimette un altro valore diverso dal suo - e un tocco, rispettato`() {
        val sim = Sim(vol = 15, systemIndex = 15)
        sim.apply(atStart = true, musicStarted = false)
        assertEquals(8, sim.vol)
        sim.vol = 12 // non e il volume del sistema (15): lo ha scelto qualcuno
        sim.nowMs += 20_000
        sim.resume()
        assertEquals(12, sim.vol)
        assertTrue(sim.override.userOverride)
        assertNull(sim.ramp)
    }

    // ---- correzioni dopo la prima QA --------------------------------------------------------------

    @Test
    fun `caso 5 - il sistema rimette esattamente il target - si rimette S e si sale, nessun tocco`() {
        val sim = Sim(vol = 10, target = 10, systemIndex = 10)
        sim.apply(atStart = true, musicStarted = false)
        assertEquals(8, sim.vol)
        sim.vol = 10 // l'autoradio rimette il suo volume, che coincide col target
        sim.nowMs += 20_000
        sim.resume()
        assertFalse(sim.override.userOverride)
        assertEquals(8, sim.vol)
        assertNotNull(sim.ramp)
        sim.advance(499)
        assertEquals(8, sim.vol)
        sim.advance(1)
        assertEquals(9, sim.vol)
        sim.advance(500)
        assertEquals(10, sim.vol)
        assertFalse(sim.override.userOverride)
    }

    @Test
    fun `caso 5 - plan con sistema uguale al target - salto esatto prima di gia al target, in entrambi i rami`() {
        val pending = VolumeOverrideState(car, 1L, 10, expectedIndex = 8, rampPending = true)
        for (enforce in listOf(false, true)) {
            val p = VolumeOverridePolicy.plan(pending, car, 1L, 10, 10, enforceVolume = enforce, tolerantPending = false, systemIndex = 10)
            assertTrue("enforce=$enforce", p.shouldApply)
            assertEquals("enforce=$enforce", 8, p.rampFrom)
            assertFalse("enforce=$enforce", p.state.userOverride)
        }
    }

    @Test
    fun `caso 5 - volume al target senza il sistema di mezzo - salita fatta, nessun tocco, anche con sempre`() {
        val pending = VolumeOverrideState(car, 1L, 10, expectedIndex = 8, rampPending = true)
        for (system in listOf<Int?>(null, 15)) for (enforce in listOf(false, true)) {
            val p = VolumeOverridePolicy.plan(pending, car, 1L, 10, 10, enforceVolume = enforce, tolerantPending = false, systemIndex = system)
            assertFalse("sys=$system enforce=$enforce", p.shouldApply)
            assertEquals("sys=$system enforce=$enforce", 10, p.rampFrom)
            assertFalse("sys=$system enforce=$enforce", p.state.userOverride)
            assertFalse("sys=$system enforce=$enforce", p.state.rampPending)
            assertEquals("sys=$system enforce=$enforce", 10, p.state.expectedIndex)
        }
        // E la salita da quel punto non parte.
        assertNull(VolumeRampPolicy.rampStart(true, false, true, false, 10, false, 10, 10, max))
    }

    @Test
    fun `caso 5 - sistema vicino al punto di partenza (entro 1) non e un salto`() {
        val pending = VolumeOverrideState(car, 1L, 10, expectedIndex = 8, rampPending = true)
        val p = VolumeOverridePolicy.plan(pending, car, 1L, 10, 9, tolerantPending = false, systemIndex = 9)
        assertTrue(p.state.userOverride)
        assertNull(p.rampFrom)
    }

    @Test
    fun `rampGoverns - solo stessa uscita, connessione e target, anche rinominata, mai senza uscita`() {
        val renamed = DeviceKey(DeviceKind.BLUETOOTH, "Auto di Lorenzo", "AB:CD")
        val other = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "11:22")
        assertTrue(VolumeSequencePolicy.rampGoverns(car, 1L, 10, car, 1L, 10))
        assertTrue(VolumeSequencePolicy.rampGoverns(car, 1L, 10, renamed, 1L, 10))
        assertFalse(VolumeSequencePolicy.rampGoverns(car, 1L, 10, other, 1L, 10))
        assertFalse(VolumeSequencePolicy.rampGoverns(car, 1L, 10, car, 2L, 10))
        assertFalse(VolumeSequencePolicy.rampGoverns(car, 1L, 10, car, 1L, 9))
        assertFalse(VolumeSequencePolicy.rampGoverns(null, 1L, 10, car, 1L, 10))
        assertFalse(VolumeSequencePolicy.rampGoverns(car, 1L, 10, null, 1L, 10))
        // Nome uguale, indirizzo vuoto, tipo diverso: non e lo stesso apparecchio.
        val noAddr = DeviceKey(DeviceKind.WIRED, "Jack", "")
        assertTrue(VolumeSequencePolicy.rampGoverns(noAddr, 1L, 10, noAddr, 1L, 10))
        assertFalse(VolumeSequencePolicy.rampGoverns(noAddr, 1L, 10, noAddr.copy(name = "Altro"), 1L, 10))
        assertFalse(VolumeSequencePolicy.rampGoverns(car, 1L, 10, car.copy(kind = DeviceKind.CAR), 1L, 10))
    }
}
