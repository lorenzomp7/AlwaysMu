package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Caratterizzazione della ri-sincronizzazione del volume (Piano N° 43, Piano N° 69 passo 5): il
 * codice spostato da `MusicWatchdogService` gira qui con orologio, pianificatore, volume e host
 * finti, con la sorveglianza ([VolumeGuardRunner]) vera. Volume massimo 15, target 10 (67 %),
 * Bluetooth `key`, connessione 1, orologio da 1000 ms.
 */
class VolumeNudgeRunnerTest {

    private val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val other = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")
    private val token = VolumeNudgeRunner.VOLUME_NUDGE_TOKEN

    /** Volume vero con in più: rifiuti programmati per numero di chiamata a applyVolumeIndex e conteggio delle letture. */
    private class FlakyHardware(val inner: FakeVolumeHardware) : VolumeHardware by inner {
        var calls = 0
        val refuseCalls = mutableSetOf<Int>()
        val attempts = mutableListOf<Int>()
        var reads = 0

        override fun currentVolumeIndex(): Int {
            reads++
            return inner.currentVolumeIndex()
        }

        override fun applyVolumeIndex(index: Int): Boolean {
            calls++
            attempts.add(index)
            return if (calls in refuseCalls) false else inner.applyVolumeIndex(index)
        }
    }

    private val clock = FakeClock(1000L)
    private val scheduler = ScriptedScheduler(clock)
    private val hw = FakeVolumeHardware(index = 10, max = 15, kind = OutputKind.BLUETOOTH, routedKey = key)
    private val music = FlakyHardware(hw)
    private val guardHost = FakeVolumeGuardHost().also {
        it.activeKey = key
        it.lastConnectedKey = key
        it.volumeOverride = VolumeOverrideState(outputKey = key, connectionId = 1L, targetIndex = 10, expectedIndex = 10)
    }
    private val observer = FakeVolumeObserver(scheduler, clock, guardHost.events)
    private val guard = VolumeGuardRunner(music, clock, scheduler, observer, guardHost).also { guardHost.runner = it }
    private val host = FakeVolumeNudgeHost(guardHost)
    private val r = VolumeNudgeRunner(music, scheduler, guard, host).also { host.runner = it }

    private fun nudge(target: Int = 10, noteApplied: Boolean = false, allow: Boolean = true) =
        r.maybeNudgeThenArmGuard(target, noteApplied, allow)

    private fun blocks(conn: Long, k: DeviceKey?, target: Int) = VolumeGuardPolicy.blocksApply(
        guard.guardStoppedConnectionId, guard.guardStoppedKey, guard.guardStoppedTargetIndex, conn, k, target,
    )

    private fun stepStarted() {
        nudge()
        assertEquals(9, r.pendingVolumeNudge!!.stepIndex)
    }

    // 1. Passo solo dal target esatto

    @Test
    fun passoSoloDalTargetEsatto() {
        nudge()
        val p = r.pendingVolumeNudge!!
        assertEquals(listOf(9), hw.applied)
        assertEquals(key, p.key)
        assertEquals(1L, p.connectionId)
        assertEquals(10, p.targetIndex)
        assertEquals(9, p.stepIndex)
        assertEquals(1, scheduler.pendingCount(token))
        assertEquals(9, host.volumeOverride.expectedIndex)
        assertEquals(listOf("wake:pending=true"), host.events)
        assertTrue(host.noteApplied.isEmpty())
        assertNull(guard.volumeGuard)
        assertNull(r.cancelledVolumeNudgeAwaitingReturn)
    }

    @Test
    fun targetZeroFaUnPassoDiUno() {
        hw.index = 0
        guardHost.defaultPercent = 0
        nudge(target = 0)
        assertEquals(listOf(1), hw.applied)
        assertEquals(1, r.pendingVolumeNudge!!.stepIndex)
        assertEquals(0, r.pendingVolumeNudge!!.targetIndex)
    }

    @Test
    fun indiceDiversoDalTargetNonFaIlPassoEApreLaFinestra() {
        hw.index = 11
        nudge(noteApplied = true)
        assertNull(r.pendingVolumeNudge)
        assertTrue(hw.applied.isEmpty())
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(listOf(Triple(10, key as DeviceKey?, 1L)), host.noteApplied)
        assertEquals(10, guard.volumeGuard!!.targetIndex)
    }

    @Test
    fun nessunPassoConOptInSpentoAltoparlanteVolumeFissoENoAllow() {
        host.nudgeOptIn = false
        nudge()
        assertNull(r.pendingVolumeNudge)
        assertTrue(hw.applied.isEmpty())
        assertNotNull(guard.volumeGuard)
        assertTrue(host.noteApplied.isEmpty())

        host.nudgeOptIn = true
        guard.finishVolumeGuard(save = false)
        nudge(allow = false, noteApplied = true)
        assertNull(r.pendingVolumeNudge)
        assertTrue(hw.applied.isEmpty())
        assertEquals(listOf(Triple(10, key as DeviceKey?, 1L)), host.noteApplied)
        assertNotNull(guard.volumeGuard)

        guard.finishVolumeGuard(save = false)
        val speaker = DeviceKey(DeviceKind.SPEAKER, "Telefono", "")
        guardHost.activeKey = speaker
        hw.routedKey = speaker
        hw.kind = OutputKind.SPEAKER
        nudge(noteApplied = true)
        assertNull(r.pendingVolumeNudge)
        assertTrue(hw.applied.isEmpty())
        assertEquals(2, host.noteApplied.size)
        assertEquals(speaker, host.noteApplied[1].second)

        guardHost.activeKey = key
        hw.routedKey = key
        hw.kind = OutputKind.BLUETOOTH
        guard.finishVolumeGuard(save = false)
        hw.fixed = true
        nudge(noteApplied = true)
        assertNull(r.pendingVolumeNudge)
        assertTrue(hw.applied.isEmpty())
        assertNull(guard.volumeGuard)
        assertFalse(guard.isFirstVolumeGuard(key))
    }

    @Test
    fun chiaveNullaNessunPasso() {
        guardHost.activeKey = null
        nudge(noteApplied = true)
        assertNull(r.pendingVolumeNudge)
        assertTrue(hw.applied.isEmpty())
        assertEquals(listOf(Triple(10, null as DeviceKey?, 1L)), host.noteApplied)
        assertNull(guard.volumeGuard)
    }

    @Test
    fun guardieCaduteSegnaSorvegliataSenzaFinestraNeRitocco() {
        hw.inCall = true
        nudge(noteApplied = true)
        assertNull(r.pendingVolumeNudge)
        assertTrue(hw.applied.isEmpty())
        assertNull(guard.volumeGuard)
        assertFalse(guard.isFirstVolumeGuard(key))
        assertEquals(1, host.noteApplied.size)
    }

    @Test
    fun targetDelProfiloCambiatoApreLaFinestraNormale() {
        guardHost.defaultPercent = 40
        nudge()
        assertNull(r.pendingVolumeNudge)
        assertTrue(hw.applied.isEmpty())
        assertEquals(10, guard.volumeGuard!!.targetIndex)
    }

    // 2. NUDGE_FAILED senza ripiego

    @Test
    fun passoRifiutatoUnaRigaNudgeFailedESorveglianzaNormale() {
        music.refuseCalls.add(1)
        nudge()
        assertEquals(listOf(9), music.attempts)
        assertNull(r.pendingVolumeNudge)
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(listOf(Triple(LogType.VOLUME, "NUDGE_FAILED", 10L)), host.logs)
        assertEquals(listOf("log:VOLUME,NUDGE_FAILED,10", "flush"), host.events)
        assertEquals(10, guard.volumeGuard!!.targetIndex)
    }

    // 3. Ripristino a +100 ms

    @Test
    fun ripristinoDopoCentoMillisecondi() {
        stepStarted()
        scheduler.advanceBy(99)
        assertEquals(listOf(9), hw.applied)
        assertNotNull(r.pendingVolumeNudge)
        scheduler.advanceBy(1)
        assertEquals(listOf(9, 10), hw.applied)
        assertNull(r.pendingVolumeNudge)
        assertEquals(listOf(Triple(LogType.VOLUME, "NUDGE", 10L)), host.logs)
        assertEquals(listOf(Triple(10, key as DeviceKey?, 1L)), host.noteApplied)
        assertEquals(10, host.volumeOverride.expectedIndex)
        assertEquals(10, guard.volumeGuard!!.targetIndex)
        assertEquals(
            listOf("wake:pending=true", "noteApplied:10", "log:VOLUME,NUDGE,10", "flush", "wake:pending=false"),
            host.events,
        )
    }

    @Test
    fun dueRifiutiDelRipristinoLasciaIlPassoSenzaFinestra() {
        music.refuseCalls.addAll(listOf(2, 3))
        stepStarted()
        scheduler.advanceBy(100)
        assertEquals(listOf(9, 10, 10), music.attempts)
        assertNull(r.pendingVolumeNudge)
        assertEquals(listOf(Triple(LogType.VOLUME, "NUDGE_FAILED", 10L)), host.logs)
        assertNull(host.volumeOverride.expectedIndex)
        assertFalse(host.volumeOverride.userOverride)
        assertTrue(host.noteApplied.isEmpty())
        assertNull(guard.volumeGuard)
        assertFalse(guard.isFirstVolumeGuard(key))
    }

    @Test
    fun primoRifiutoPoiSuccessoRegistraUnaSolaVolta() {
        music.refuseCalls.add(2)
        stepStarted()
        scheduler.advanceBy(100)
        assertEquals(listOf(9, 10, 10), music.attempts)
        assertEquals(listOf(9, 10), hw.applied)
        assertEquals(10, hw.index)
        assertEquals(1, host.noteApplied.size)
        assertEquals(listOf(Triple(LogType.VOLUME, "NUDGE", 10L)), host.logs)
        assertEquals(10, host.volumeOverride.expectedIndex)
        assertNotNull(guard.volumeGuard)
    }

    // 4. ABORT_INTERVENED

    @Test
    fun interventoNelGapFuoriToleranzaBloccaEApreLaFinestraSulPasso() {
        stepStarted()
        hw.index = 8
        scheduler.advanceBy(100)
        assertEquals(listOf(9), hw.applied)
        assertEquals(Triple(1L, key, 10), Triple(guard.guardStoppedConnectionId, guard.guardStoppedKey, guard.guardStoppedTargetIndex))
        assertTrue(host.volumeOverride.userOverride)
        val w = guard.volumeGuard!!
        assertEquals(10, w.targetIndex)
        assertEquals(9, w.lastObservedIndex)
        assertTrue(w.userStopped)
        assertTrue(host.noteApplied.isEmpty())
    }

    @Test
    fun interventoEntroToleranzaNessunBloccoFinestraSulPasso() {
        stepStarted()
        hw.index = 11
        scheduler.advanceBy(100)
        assertEquals(listOf(9), hw.applied)
        assertNull(guard.guardStoppedConnectionId)
        assertFalse(host.volumeOverride.userOverride)
        val w = guard.volumeGuard!!
        assertEquals(10, w.targetIndex)
        assertEquals(9, w.lastObservedIndex)
        assertFalse(w.userStopped)
    }

    private fun earlyExit(change: () -> Unit, index: Int) {
        stepStarted()
        change()
        hw.index = index
        scheduler.advanceBy(100)
        assertNull(r.pendingVolumeNudge)
        assertEquals(listOf(9), hw.applied)
        assertNull(guard.volumeGuard)
    }

    @Test
    fun usciteAnticipateConVolumeAlPassoAzzeranoLAtteso() {
        val exits = listOf<() -> Unit>({ host.nudgeOptIn = false }, { hw.inCall = true }, { guardHost.defaultPercent = 40 })
        for (change in exits) {
            setUpFresh()
            earlyExit(change, 9)
            assertNull(host.volumeOverride.expectedIndex)
            assertNull(guard.guardStoppedConnectionId)
            assertFalse(guard.isFirstVolumeGuard(key))
        }
    }

    @Test
    fun usciteAnticipateConInterventoFuoriToleranzaBloccano() {
        val exits = listOf<() -> Unit>({ host.nudgeOptIn = false }, { hw.inCall = true }, { guardHost.defaultPercent = 40 })
        for (change in exits) {
            setUpFresh()
            earlyExit(change, 8)
            assertEquals(9, host.volumeOverride.expectedIndex)
            assertEquals(1L, guard.guardStoppedConnectionId)
            assertEquals(10, guard.guardStoppedTargetIndex)
            assertTrue(host.volumeOverride.userOverride)
        }
    }

    @Test
    fun usciteAnticipataConAltraUscitaAttivaRimandaAlRitorno() {
        val pending = run { stepStarted(); r.pendingVolumeNudge!! }
        hw.routedKey = other
        hw.index = 8
        scheduler.advanceBy(100)
        assertNull(r.pendingVolumeNudge)
        // Con un'altra uscita attiva le guardie cadono: uscita anticipata, lettura del ripiego mai usata.
        assertSame(pending, r.cancelledVolumeNudgeAwaitingReturn)
        assertEquals(9, host.volumeOverride.expectedIndex)
        assertNull(guard.guardStoppedConnectionId)
        assertFalse(guard.isFirstVolumeGuard(key))
        assertNull(guard.volumeGuard)
    }

    /** Riporta allo stato di partenza i test che ripetono lo scenario con varianti. */
    private fun setUpFresh() {
        // Runner e fake sono campi finali: si riportano allo stato iniziale.
        scheduler.cancel(token)
        r.cancelVolumeNudge(updateWake = false)
        r.cancelledVolumeNudgeAwaitingReturn = null
        guard.finishVolumeGuard(save = false)
        guard.cancelPendingVolumeApply()
        guard.guardStoppedConnectionId = null
        guard.guardStoppedKey = null
        guard.guardStoppedTargetIndex = null
        guard.markVolumeGuarded(null)
        hw.applied.clear()
        hw.index = 10
        hw.inCall = false
        hw.routedKey = key
        host.nudgeOptIn = true
        guardHost.defaultPercent = 67
        guardHost.volumeOverride = VolumeOverrideState(outputKey = key, connectionId = 1L, targetIndex = 10, expectedIndex = 10)
        music.calls = 0
        music.attempts.clear()
        host.noteApplied.clear()
    }

    // 5. Cancellazione immediata

    @Test
    fun cancellazioneConVolumeAlPassoAzzeraLAttesoSenzaBlocco() {
        stepStarted()
        hw.index = 9
        r.cancelVolumeNudge()
        assertNull(r.pendingVolumeNudge)
        assertNull(host.volumeOverride.expectedIndex)
        assertFalse(host.volumeOverride.userOverride)
        assertNull(guard.guardStoppedConnectionId)
        assertEquals(0, scheduler.pendingCount(token))
        assertFalse(guard.isFirstVolumeGuard(key))
        assertNull(r.cancelledVolumeNudgeAwaitingReturn)
    }

    @Test
    fun cancellazioneEntroToleranzaTieneLAttesoSenzaBlocco() {
        stepStarted()
        hw.index = 11
        r.cancelVolumeNudge()
        assertEquals(9, host.volumeOverride.expectedIndex)
        assertNull(guard.guardStoppedConnectionId)
        assertFalse(host.volumeOverride.userOverride)
    }

    @Test
    fun cancellazioneFuoriToleranzaTieneLAttesoEBlocca() {
        for (index in listOf(8, 12)) {
            setUpFresh()
            stepStarted()
            hw.index = index
            r.cancelVolumeNudge()
            assertEquals(9, host.volumeOverride.expectedIndex)
            assertEquals(1L, guard.guardStoppedConnectionId)
            assertEquals(key, guard.guardStoppedKey)
            assertEquals(10, guard.guardStoppedTargetIndex)
            assertTrue(host.volumeOverride.userOverride)
            assertTrue(blocks(1L, key, 10))
        }
    }

    @Test
    fun updateWakeFalseNonChiamaIlWakeLockETrueSi() {
        stepStarted()
        val before = host.wakeLockCalls
        r.cancelVolumeNudge(updateWake = false)
        assertEquals(before, host.wakeLockCalls)
        setUpFresh()
        stepStarted()
        val before2 = host.wakeLockCalls
        r.cancelVolumeNudge()
        assertEquals(before2 + 1, host.wakeLockCalls)
        assertEquals("wake:pending=false", host.events.last())
    }

    @Test
    fun ripristinoScadutoDopoLaCancellazioneNonFaNulla() {
        stepStarted()
        r.cancelVolumeNudge()
        scheduler.advanceBy(500)
        assertEquals(listOf(9), hw.applied)
        assertTrue(host.logs.isEmpty())
        assertTrue(host.noteApplied.isEmpty())
    }

    @Test
    fun cancellazioneSenzaPendingNonFaNulla() {
        val before = host.events.size
        r.cancelVolumeNudge()
        assertEquals(before, host.events.size)
        assertTrue(guard.isFirstVolumeGuard(key))
    }

    // 6. DEFER_UNTIL_RETURN e risoluzione al ritorno

    @Test
    fun cancellazioneConAltraUscitaRimandaSenzaLeggere() {
        stepStarted()
        val pending = r.pendingVolumeNudge!!
        hw.routedKey = other
        val reads = music.reads
        r.cancelVolumeNudge()
        assertEquals(reads, music.reads)
        assertSame(pending, r.cancelledVolumeNudgeAwaitingReturn)
        assertNull(r.pendingVolumeNudge)
        assertEquals(9, host.volumeOverride.expectedIndex)
        assertFalse(guard.isFirstVolumeGuard(key))
    }

    @Test
    fun risoluzioneNonFaNullaConAttivoDiversoOInstradamentoDiverso() {
        stepStarted()
        val pending = r.pendingVolumeNudge!!
        hw.routedKey = other
        r.cancelVolumeNudge()
        guardHost.activeKey = other
        r.resolveCancelledVolumeNudgeOnReturn()
        assertSame(pending, r.cancelledVolumeNudgeAwaitingReturn)
        guardHost.activeKey = key
        r.resolveCancelledVolumeNudgeOnReturn()
        assertSame(pending, r.cancelledVolumeNudgeAwaitingReturn)
        assertEquals(9, host.volumeOverride.expectedIndex)
    }

    @Test
    fun alRitornoVeroIlRimandoSiRisolveConVolumeAlPasso() {
        stepStarted()
        hw.routedKey = other
        r.cancelVolumeNudge()
        hw.routedKey = key
        hw.index = 9
        r.resolveCancelledVolumeNudgeOnReturn()
        assertNull(r.cancelledVolumeNudgeAwaitingReturn)
        assertNull(host.volumeOverride.expectedIndex)
        assertNull(guard.guardStoppedConnectionId)
        assertFalse(guard.isFirstVolumeGuard(key))
    }

    @Test
    fun alRitornoVeroConInterventoFuoriToleranzaBlocca() {
        stepStarted()
        hw.routedKey = other
        r.cancelVolumeNudge()
        hw.routedKey = key
        hw.index = 8
        r.resolveCancelledVolumeNudgeOnReturn()
        assertNull(r.cancelledVolumeNudgeAwaitingReturn)
        assertEquals(9, host.volumeOverride.expectedIndex)
        assertEquals(1L, guard.guardStoppedConnectionId)
        assertEquals(10, guard.guardStoppedTargetIndex)
        assertTrue(host.volumeOverride.userOverride)
    }

    @Test
    fun connessioneCambiataScartaIlRimando() {
        stepStarted()
        hw.routedKey = other
        r.cancelVolumeNudge()
        guardHost.volumeConnectionId = 2L
        r.resolveCancelledVolumeNudgeOnReturn()
        assertNull(r.cancelledVolumeNudgeAwaitingReturn)
        assertEquals(9, host.volumeOverride.expectedIndex)
    }

    @Test
    fun cancellazioneSuAltraConnessioneNonRimanda() {
        stepStarted()
        hw.routedKey = other
        guardHost.volumeConnectionId = 2L
        r.cancelVolumeNudge()
        assertNull(r.cancelledVolumeNudgeAwaitingReturn)
        assertTrue(guard.isFirstVolumeGuard(key))
    }

    @Test
    fun unNuovoNudgeTogliIlRimando() {
        stepStarted()
        hw.routedKey = other
        r.cancelVolumeNudge()
        assertNotNull(r.cancelledVolumeNudgeAwaitingReturn)
        hw.routedKey = key
        hw.index = 10
        nudge()
        assertNull(r.cancelledVolumeNudgeAwaitingReturn)
        assertNotNull(r.pendingVolumeNudge)
    }

    @Test
    fun ilRimandoSiPuoAzzerareDalServizio() {
        stepStarted()
        hw.routedKey = other
        r.cancelVolumeNudge()
        r.cancelledVolumeNudgeAwaitingReturn = null
        assertNull(r.cancelledVolumeNudgeAwaitingReturn)
    }

    // 7. Mai il passo abbassato come osservato o imposto

    @Test
    fun ilPassoNonEMaiOsservatoNeImposto() {
        stepStarted()
        assertTrue(guardHost.observed.isEmpty())
        r.cancelVolumeNudge()
        hw.index = 9
        hw.routedKey = other
        setUpFresh()
        stepStarted()
        hw.routedKey = other
        r.cancelVolumeNudge()
        hw.routedKey = key
        hw.index = 9
        r.resolveCancelledVolumeNudgeOnReturn()
        assertTrue(host.noteApplied.isEmpty())
        assertTrue(guardHost.noteApplied.isEmpty())
        assertTrue(guardHost.observed.isEmpty())
        assertTrue(host.events.none { it == "noteApplied:9" })
    }

    @Test
    fun ilPassoNonEMaiImpostoNelPercorsoNormale() {
        stepStarted()
        scheduler.advanceBy(100)
        assertTrue(host.noteApplied.none { it.first == 9 })
        assertTrue(guardHost.observed.none { it.index == 9 })
    }

    // 8. Distruzione al ripristino

    @Test
    fun distruzioneAlRipristinoTogliSoloIlPending() {
        stepStarted()
        val wakes = host.wakeLockCalls
        guardHost.destroyed = true
        scheduler.advanceBy(100)
        assertNull(r.pendingVolumeNudge)
        assertEquals(listOf(9), hw.applied)
        assertEquals(wakes, host.wakeLockCalls)
        assertTrue(host.noteApplied.isEmpty())
        assertTrue(host.logs.isEmpty())
        assertNull(guard.volumeGuard)
        assertEquals(9, host.volumeOverride.expectedIndex)
    }

    @Test
    fun ripristinoConServizioSpentoNonForzaNulla() {
        stepStarted()
        guardHost.serviceEnabled = false
        hw.index = 9
        scheduler.advanceBy(100)
        assertEquals(listOf(9), hw.applied)
        assertNull(host.volumeOverride.expectedIndex)
        assertNull(guard.volumeGuard)
    }
}
