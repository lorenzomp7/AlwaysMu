package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test aggiunti dal QA (Piano N° 69, passo 5) per le mutazioni sopravvissute di [VolumeNudgeRunner]:
 * guardia sul pending scaduto con pianificatore che non annulla, uscita anticipata con connessione
 * cambiata, risoluzione con attivo in cache diverso dal fresco, nota dell'imposto con target del
 * profilo cambiato. Stessa configurazione di [VolumeNudgeRunnerTest] (max 15, target 10).
 */
class VolumeNudgeRunnerQaTest {

    private val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val other = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")

    /** Pianificatore che esegue ancora i compiti dopo `cancel`: prova la guardia `pendingVolumeNudge !== pending`. */
    private class IgnoreCancelScheduler(val inner: ScriptedScheduler) : Scheduler {
        override fun postDelayed(token: Any, delayMs: Long, block: () -> Unit) = inner.postDelayed(token, delayMs, block)
        override fun cancel(token: Any) = Unit
    }

    private val clock = FakeClock(1000L)
    private val scripted = ScriptedScheduler(clock)
    private var ignoreCancel = false
    private val scheduler: Scheduler by lazy { if (ignoreCancel) IgnoreCancelScheduler(scripted) else scripted }
    private val hw = FakeVolumeHardware(index = 10, max = 15, kind = OutputKind.BLUETOOTH, routedKey = key)
    private val guardHost = FakeVolumeGuardHost().also {
        it.activeKey = key
        it.lastConnectedKey = key
        it.volumeOverride = VolumeOverrideState(outputKey = key, connectionId = 1L, targetIndex = 10, expectedIndex = 10)
    }
    private val observer = FakeVolumeObserver(scripted, clock, guardHost.events)
    private val guard by lazy { VolumeGuardRunner(hw, clock, scheduler, observer, guardHost).also { guardHost.runner = it } }
    private val host = FakeVolumeNudgeHost(guardHost)
    private val r by lazy { VolumeNudgeRunner(hw, scheduler, guard, host).also { host.runner = it } }

    private fun blocks(conn: Long, k: DeviceKey?, target: Int) = VolumeGuardPolicy.blocksApply(
        guard.guardStoppedConnectionId, guard.guardStoppedKey, guard.guardStoppedTargetIndex, conn, k, target,
    )

    @Test
    fun ripristinoScadutoDopoCancellazioneNonFaNullaAncheSeIlPianificatoreNonAnnulla() {
        ignoreCancel = true
        r.maybeNudgeThenArmGuard(10, false)
        assertEquals(9, r.pendingVolumeNudge!!.stepIndex)
        r.cancelVolumeNudge()
        assertNull(r.pendingVolumeNudge)
        scripted.advanceBy(100)
        assertEquals(listOf(9), hw.applied)
        assertTrue(host.logs.isEmpty())
        assertNull(guard.volumeGuard)
    }

    @Test
    fun usciataAnticipataConConnessioneCambiataNonDecideNeBloccaNulla() {
        r.maybeNudgeThenArmGuard(10, false)
        host.nudgeOptIn = false
        guardHost.volumeConnectionId = 2L
        hw.index = 8
        scripted.advanceBy(100)
        assertNull(r.pendingVolumeNudge)
        assertNull(r.cancelledVolumeNudgeAwaitingReturn)
        assertFalse(blocks(1L, key, 10))
        assertFalse(guardHost.volumeOverride.userOverride)
        assertEquals(9, guardHost.volumeOverride.expectedIndex)
        assertEquals(listOf(9), hw.applied)
    }

    @Test
    fun risoluzioneNonDecideConAttivoInCacheDiversoAncheSeIlFrescoEGiusto() {
        r.maybeNudgeThenArmGuard(10, false)
        hw.routedKey = other
        r.cancelVolumeNudge()
        assertNotNull(r.cancelledVolumeNudgeAwaitingReturn)
        hw.routedKey = key
        hw.index = 8
        guardHost.activeKey = other
        r.resolveCancelledVolumeNudgeOnReturn()
        assertNotNull(r.cancelledVolumeNudgeAwaitingReturn)
        assertFalse(blocks(1L, key, 10))
        assertEquals(9, guardHost.volumeOverride.expectedIndex)
    }

    @Test
    fun targetDelProfiloCambiatoRegistraIlImpostoSeRichiesto() {
        guardHost.defaultPercent = 50
        r.maybeNudgeThenArmGuard(10, true)
        assertNull(r.pendingVolumeNudge)
        assertTrue(hw.applied.isEmpty())
        assertEquals(listOf(Triple(10, key as DeviceKey?, 1L)), host.noteApplied)
        assertNotNull(guard.volumeGuard)
    }
}
