package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Test aggiunti dal QA (Piano N° 69, passo 5) per le mutazioni sopravvissute di [VolumeDirector]:
 * `bypassSettle`, `firstApplyFromIndex` con prima applicazione rifiutata, «sempre» spento nel
 * tentativo, `atStart` di default col tentativo in corso, rampa precedente cancellata, finestra del
 * punto di partenza chiusa quando parte la musica, volume dell'utente alla prima sorveglianza,
 * atteso al primo passo della rampa. Stessa configurazione di [VolumeDirectorTest].
 */
class VolumeDirectorQaTest {

    private val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")

    private val clock = FakeClock(1000L)
    private val scheduler = ScriptedScheduler(clock)
    private val hw = FakeVolumeHardware(index = 10, max = 15, kind = OutputKind.BLUETOOTH, routedKey = key)
    private val guardHost = FakeVolumeGuardHost().also {
        it.activeKey = key
        it.lastConnectedKey = key
    }
    private val observer = FakeVolumeObserver(scheduler, clock, guardHost.events)
    private val guard = VolumeGuardRunner(hw, clock, scheduler, observer, guardHost).also { guardHost.runner = it }
    private val nudgeHost = FakeVolumeNudgeHost(guardHost)
    private val nudge = VolumeNudgeRunner(hw, scheduler, guard, nudgeHost).also { nudgeHost.runner = it }
    private var gradual = false
    private val rampHost = object : VolumeRampHost {
        override val activeKey: DeviceKey? get() = guardHost.activeKey
        override val volumeConnectionId: Long get() = guardHost.volumeConnectionId
        override val lastConnectedKey: DeviceKey? get() = guardHost.lastConnectedKey
        override val destroyed: Boolean get() = guardHost.destroyed
        override val serviceEnabled: Boolean get() = guardHost.serviceEnabled
        override val askEpisode: AskEpisode get() = guardHost.askEpisode
        override val firstApplyFromIndex: Int? get() = guardHost.firstApplyFromIndex
        override var volumeOverride: VolumeOverrideState
            get() = guardHost.volumeOverride
            set(value) {
                guardHost.volumeOverride = value
            }

        override fun effectiveFor(key: DeviceKey?): EffectiveSettings =
            nudgeHost.effectiveFor(key).copy(gradualVolume = gradual)

        override fun isQuietNow(): Boolean = guardHost.quiet
        override fun noteAppliedVolume(index: Int, key: DeviceKey?, connectionId: Long) =
            nudgeHost.noteAppliedVolume(index, key, connectionId)

        override fun maybeNudgeThenArmGuard(targetIndex: Int, noteAppliedOnSkip: Boolean, allowNudge: Boolean) =
            nudge.maybeNudgeThenArmGuard(targetIndex, noteAppliedOnSkip, allowNudge)

        override fun markVolumeGuarded(key: DeviceKey?) = guard.markVolumeGuarded(key)
        override fun updateWakeLock() = Unit
    }
    private val ramp = VolumeRampRunner(hw, scheduler, rampHost)
    private val host = FakeVolumeDirectorHost(guardHost, nudgeHost).also { it.connectedAt = 0L }
    private val d = VolumeDirector(hw, clock, ramp, guard, nudge, host)

    private fun apply(percent: Int = 67, enforce: Boolean = false, atConnect: Boolean = false) =
        d.applyVolumeWithOverride(percent, enforce, atConnect = atConnect)

    private fun userChanged() {
        host.volumeOverride = VolumeOverrideState(
            outputKey = key, connectionId = 1L, targetIndex = 10, expectedIndex = 10, userOverride = true,
        )
    }

    @Test
    fun bypassSettleApplicaSubitoAncheSeLUscitaNonESettata() {
        host.connectedAt = clock.now
        hw.index = 5
        d.applyVolumeWithOverride(67, false, bypassSettle = true)
        assertNull(guard.pendingVolumeApply)
        assertEquals(listOf(10), hw.applied)
    }

    @Test
    fun firstApplyFromIndexResistePerPiuApplicazioniRifiutateDellaStessaConnessione() {
        hw.index = 5
        hw.refuseApply = true
        apply()
        assertEquals(5, host.firstApplyFromIndex)
        hw.index = 7
        apply()
        assertTrue(guard.isFirstVolumeGuard(key))
        assertEquals(5, host.firstApplyFromIndex)
    }

    @Test
    fun applyAttemptVolumeSenzaSempreRispettaIlCambioAMano() {
        host.attemptEff = EffectiveSettings(
            enabled = true, appKey = "app", volumePercent = 67, enforceVolume = false,
            graceSeconds = 0, openAppFirst = false,
        )
        host.volumeOverride = VolumeOverrideState(outputKey = key, connectionId = 1L, targetIndex = 10, expectedIndex = 10)
        guard.markVolumeGuarded(key)
        hw.index = 12
        d.applyAttemptVolume()
        assertTrue(hw.applied.isEmpty())
        assertEquals(12, hw.index)
    }

    @Test
    fun atStartDiDefaultVaConIlTentativoInCorso() {
        gradual = true
        hw.index = 5
        guardHost.attemptInProgress = true
        d.applyVolumeWithOverride(67, false)
        assertEquals(listOf(8), hw.applied)
        assertTrue(host.volumeOverride.rampPending)
    }

    @Test
    fun nuovaApplicazioneConAltroTargetCancellaLaRampaPrecedente() {
        gradual = true
        hw.index = 5
        host.musicPlaying = true
        apply(atConnect = true)
        assertNotNull(ramp.volumeRamp)
        gradual = false
        apply(percent = 40)
        assertNull(ramp.volumeRamp)
        assertEquals(6, hw.index)
    }

    @Test
    fun conLaMusicaChePartePrimaDelPuntoDiPartenzaLaFinestraSiChiude() {
        gradual = true
        hw.index = 5
        host.musicPlaying = false
        apply(atConnect = true)
        assertEquals(10, guard.volumeGuard!!.rampTargetIndex)
        host.musicPlaying = true
        apply()
        assertNull(guard.volumeGuard)
        assertNotNull(ramp.volumeRamp)
    }

    @Test
    fun primaSorveglianzaConVolumeDiversoERispettatoLaSegnaFatta() {
        userChanged()
        hw.index = 12
        apply()
        assertTrue(hw.applied.isEmpty())
        assertFalse(guard.isFirstVolumeGuard(key))
        assertNull(guard.volumeGuard)
    }

    @Test
    fun primoPassoDellaRampaSincronizzaLAtteso() {
        gradual = true
        hw.index = 5
        host.musicPlaying = true
        apply(atConnect = true)
        assertEquals(8, hw.applied.first())
        assertEquals(8, host.volumeOverride.expectedIndex)
    }
}
