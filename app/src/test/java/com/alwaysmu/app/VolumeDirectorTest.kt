package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Caratterizzazione dell'applicazione del volume (Piano N° 11, 28, 29, 43, Piano N° 69 passo 5):
 * il codice spostato da `MusicWatchdogService` gira qui con i runner veri (salita, sorveglianza,
 * ritocco) e orologio, pianificatore, volume e host finti. Volume massimo 15, target 10 (67 %),
 * Bluetooth `key`, connessione 1, orologio da 1000 ms; la connessione è «vecchia» (nessuna attesa
 * di stabilizzazione) salvo dove il test lo dice.
 */
class VolumeDirectorTest {

    private val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val other = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")
    private val nudgeToken = VolumeNudgeRunner.VOLUME_NUDGE_TOKEN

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

    /** Con la salita graduale accesa o no per il dispositivo. */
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

    private fun settings(cap: Int? = null, enforce: Boolean = true) = EffectiveSettings(
        enabled = true, appKey = "app", volumePercent = 67, enforceVolume = enforce,
        graceSeconds = 0, openAppFirst = false, maxVolumePercent = cap,
    )

    private fun deferNudge() {
        apply()
        hw.routedKey = other
        nudge.cancelVolumeNudge()
        hw.routedKey = key
    }

    // 1. Al massimo un nudge per connessione

    @Test
    fun applicazioneGiaAlTargetFaIlRitoccoEUnaSolaVoltaPerConnessione() {
        apply()
        assertEquals(listOf(9), hw.applied)
        assertEquals(9, nudge.pendingVolumeNudge!!.stepIndex)
        scheduler.advanceBy(100)
        assertEquals(listOf(9, 10), hw.applied)
        assertEquals(10, guard.volumeGuard!!.targetIndex)
        guard.finishVolumeGuard(save = false)
        apply()
        apply(enforce = true)
        assertEquals(listOf(9, 10), hw.applied)
        assertNull(nudge.pendingVolumeNudge)
    }

    @Test
    fun cancellazioneEPoiNuovaApplicazioneStessaConnessioneNonRifaIlRitocco() {
        apply()
        hw.index = 9
        nudge.cancelVolumeNudge()
        assertNull(host.volumeOverride.expectedIndex)
        apply()
        assertEquals(listOf(9, 10), hw.applied)
        assertNull(nudge.pendingVolumeNudge)
        assertEquals(0, scheduler.pendingCount(nudgeToken))
    }

    @Test
    fun nelGapSullStessoAmbitoSiEsceSenzaApplicare() {
        apply()
        apply()
        apply(enforce = true)
        assertEquals(listOf(9), hw.applied)
        assertEquals(1, scheduler.pendingCount(nudgeToken))
        assertNotNull(nudge.pendingVolumeNudge)
    }

    @Test
    fun targetDiversoNelGapCancellaIlRitoccoPoiApplica() {
        apply()
        apply(percent = 40)
        assertNull(nudge.pendingVolumeNudge)
        assertEquals(0, scheduler.pendingCount(nudgeToken))
        assertEquals(listOf(9, 6), hw.applied)
        assertEquals(listOf(6), nudgeHost.noteApplied.map { it.first })
        assertEquals(6, hw.index)
    }

    // 2. Ordine: la risoluzione del rimando prima del blocco

    @Test
    fun laRisoluzioneDelRimandoAvvieneInPrimaDelBlocco() {
        deferNudge()
        assertNotNull(nudge.cancelledVolumeNudgeAwaitingReturn)
        hw.index = 8
        apply(enforce = true)
        assertNull(nudge.cancelledVolumeNudgeAwaitingReturn)
        assertEquals(1L, guard.guardStoppedConnectionId)
        assertEquals(10, guard.guardStoppedTargetIndex)
        assertEquals(listOf(9), hw.applied)
        assertEquals(8, hw.index)
        assertTrue(host.volumeOverride.userOverride)
    }

    // 3. Casi dell'applicazione

    @Test
    fun cambioAMandoNellaFinestraBloccaAncheConSempre() {
        guard.guardStoppedConnectionId = 1L
        guard.guardStoppedKey = key
        guard.guardStoppedTargetIndex = 10
        hw.index = 5
        apply(enforce = true)
        assertTrue(hw.applied.isEmpty())
        assertEquals(5, hw.index)
    }

    @Test
    fun volumeFissoSegnaSorvegliataENonApplica() {
        hw.fixed = true
        hw.index = 5
        apply()
        assertTrue(hw.applied.isEmpty())
        assertFalse(guard.isFirstVolumeGuard(key))
        assertNull(guard.volumeGuard)
    }

    @Test
    fun primaApplicazioneNonStabilizzataEDifferita() {
        host.connectedAt = clock.now
        hw.index = 5
        guardHost.onApply = { a -> d.applyVolumeWithOverride(a.percent, a.enforce, bypassSettle = a.bypassSettle, atConnect = a.atConnect, atStart = a.atStart) }
        apply()
        assertTrue(hw.applied.isEmpty())
        assertNotNull(guard.pendingVolumeApply)
        scheduler.advanceBy(1499)
        assertTrue(hw.applied.isEmpty())
        scheduler.advanceBy(1)
        assertEquals(1, guardHost.applies.size)
        assertEquals(listOf(10), hw.applied)
        assertEquals(10, hw.index)
    }

    @Test
    fun primaApplicazioneConGuardieCaduteApplicaSubito() {
        host.connectedAt = clock.now
        hw.index = 5
        hw.inCall = true
        apply()
        assertNull(guard.pendingVolumeApply)
        assertEquals(listOf(10), hw.applied)
    }

    @Test
    fun firstApplyFromIndexSiScriveSoloAllaPrimaApplicazione() {
        hw.index = 5
        apply()
        assertEquals(5, host.firstApplyFromIndex)
        hw.index = 7
        apply(percent = 40)
        assertEquals(5, host.firstApplyFromIndex)
    }

    @Test
    fun conCambioAManoRispettatoNientePassoDiRitocco() {
        host.volumeOverride = VolumeOverrideState(
            outputKey = key, connectionId = 1L, targetIndex = 10, expectedIndex = 10, userOverride = true,
        )
        apply()
        assertTrue(hw.applied.isEmpty())
        assertNull(nudge.pendingVolumeNudge)
        assertEquals(10, guard.volumeGuard!!.targetIndex)
        assertTrue(nudgeHost.noteApplied.isEmpty())
    }

    @Test
    fun valoreDiversoInviatoNientePassoENoteAppliedDelTarget() {
        hw.index = 5
        apply()
        assertEquals(listOf(10), hw.applied)
        assertNull(nudge.pendingVolumeNudge)
        assertEquals(listOf(Triple(10, key as DeviceKey?, 1L)), nudgeHost.noteApplied)
        assertEquals(10, guard.volumeGuard!!.targetIndex)
        assertEquals(10, host.volumeOverride.expectedIndex)
    }

    @Test
    fun applicazioneNonPrimaRegistraImpostoSenzaFinestra() {
        guard.markVolumeGuarded(key)
        hw.index = 5
        apply()
        assertEquals(listOf(10), hw.applied)
        assertEquals(listOf(Triple(10, key as DeviceKey?, 1L)), nudgeHost.noteApplied)
        assertNull(guard.volumeGuard)
        assertNull(host.firstApplyFromIndex)
    }

    @Test
    fun applicazioneRifiutataNienteNoteAppliedNeFinestra() {
        hw.index = 5
        hw.refuseApply = true
        apply()
        assertEquals(listOf(10), hw.applied)
        assertTrue(nudgeHost.noteApplied.isEmpty())
        assertNull(guard.volumeGuard)
        assertTrue(guard.isFirstVolumeGuard(key))
        assertNull(nudge.pendingVolumeNudge)
    }

    @Test
    fun puntoDiPartenzaDellaRampaAllaConnessioneApreLaFinestraSuDiLui() {
        gradual = true
        hw.index = 5
        host.musicPlaying = false
        apply(atConnect = true)
        assertEquals(listOf(8), hw.applied)
        assertEquals(1000L, host.connectPreStartAtMs)
        assertEquals(listOf(8), nudgeHost.noteApplied.map { it.first })
        assertTrue(host.volumeOverride.rampPending)
        assertEquals(8, host.volumeOverride.expectedIndex)
        val w = guard.volumeGuard!!
        assertEquals(8, w.targetIndex)
        assertEquals(10, w.rampTargetIndex)
        assertNull(ramp.volumeRamp)
    }

    @Test
    fun conLaMusicaChePartePassaAllaRampa() {
        gradual = true
        hw.index = 5
        host.musicPlaying = true
        apply(atConnect = true)
        assertEquals(8, hw.applied.first())
        assertNotNull(ramp.volumeRamp)
        assertEquals(10, ramp.volumeRamp!!.targetIndex)
        assertEquals(0L, host.connectPreStartAtMs)
    }

    // 4. Tetto

    @Test
    fun sopraIlTettoAbbassaENotaImposto() {
        d.applyVolumeCap(settings(cap = 40), OutputDecision.ALLOW, false)
        assertEquals(listOf(6), hw.applied)
        assertEquals(6, host.volumeOverride.expectedIndex)
        assertEquals(listOf(Triple(6, key as DeviceKey?, 1L)), nudgeHost.noteApplied)
    }

    @Test
    fun sottoIlTettoOSenzaTettoNonFaNulla() {
        hw.index = 5
        d.applyVolumeCap(settings(cap = 40), OutputDecision.ALLOW, false)
        d.applyVolumeCap(settings(cap = null), OutputDecision.ALLOW, false)
        assertTrue(hw.applied.isEmpty())
        assertTrue(nudgeHost.noteApplied.isEmpty())
    }

    @Test
    fun tettoNienteConVolumeFissoFinestraRampaONudgeSulloStessoAmbito() {
        hw.fixed = true
        d.applyVolumeCap(settings(cap = 40), OutputDecision.ALLOW, false)
        assertTrue(hw.applied.isEmpty())
        hw.fixed = false

        guard.startVolumeGuard(10)
        d.applyVolumeCap(settings(cap = 40), OutputDecision.ALLOW, false)
        assertTrue(hw.applied.isEmpty())
        guard.finishVolumeGuard(save = false)

        gradual = true
        hw.index = 8
        ramp.startVolumeRamp(8, 10, 15)
        val rampApplied = hw.applied.size
        assertNotNull(ramp.volumeRamp)
        d.applyVolumeCap(settings(cap = 40), OutputDecision.ALLOW, false)
        assertEquals(rampApplied, hw.applied.size)
        ramp.cancelVolumeRamp()
        hw.applied.clear()
        hw.index = 10

        nudge.maybeNudgeThenArmGuard(10, noteAppliedOnSkip = false)
        assertEquals(listOf(9), hw.applied)
        hw.index = 10
        d.applyVolumeCap(settings(cap = 40), OutputDecision.ALLOW, false)
        assertEquals(listOf(9), hw.applied)
        assertNotNull(nudge.pendingVolumeNudge)
    }

    @Test
    fun tettoNienteSenzaUscitaAmmessaOInChiamata() {
        d.applyVolumeCap(settings(cap = 40), OutputDecision.DEVICE_OFF, false)
        d.applyVolumeCap(settings(cap = 40), OutputDecision.ALLOW, true)
        assertTrue(hw.applied.isEmpty())
    }

    @Test
    fun tettoRisolveIlRimandoPrimaDiTutto() {
        deferNudge()
        hw.index = 8
        hw.fixed = true
        d.applyVolumeCap(settings(cap = null), OutputDecision.ALLOW, false)
        assertNull(nudge.cancelledVolumeNudgeAwaitingReturn)
        assertEquals(9, host.volumeOverride.expectedIndex)
        assertEquals(1L, guard.guardStoppedConnectionId)
        assertEquals(listOf(9), hw.applied)
    }

    // 5. Volume del tentativo

    @Test
    fun applyAttemptVolumeNelSilenzioNonFaNulla() {
        guardHost.quiet = true
        host.attemptEff = settings(enforce = false)
        hw.index = 5
        d.applyAttemptVolume()
        assertTrue(hw.applied.isEmpty())
        assertTrue(host.startDecisionNows.isEmpty())
    }

    @Test
    fun applyAttemptVolumeConSempreEDispositivoSpentoNonFaNulla() {
        guardHost.decision = OutputDecision.DEVICE_OFF
        host.attemptEff = settings(enforce = true)
        hw.index = 5
        d.applyAttemptVolume()
        assertTrue(hw.applied.isEmpty())
        assertEquals(listOf(1000L), host.startDecisionNows)
    }

    @Test
    fun applyAttemptVolumeSenzaSempreApplicaAncheSeSpento() {
        guardHost.decision = OutputDecision.DEVICE_OFF
        host.attemptEff = settings(enforce = false)
        hw.index = 5
        d.applyAttemptVolume()
        assertEquals(listOf(10), hw.applied)
        assertTrue(host.startDecisionNows.isEmpty())
    }

    @Test
    fun applyAttemptVolumeUsaIlVolumeDelTentativoConIlSuoEnforce() {
        host.attemptEff = settings(enforce = true)
        host.attemptVolume = 40
        hw.index = 5
        d.applyAttemptVolume()
        assertEquals(listOf(6), hw.applied)
        assertEquals(6, hw.index)
        assertEquals(6, host.volumeOverride.targetIndex)
    }
}
