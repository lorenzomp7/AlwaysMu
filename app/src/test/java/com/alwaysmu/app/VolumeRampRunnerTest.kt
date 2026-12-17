package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Caratterizzazione della salita graduale (Piano N° 28, Piano N° 69 passo 3): il codice spostato da
 * `MusicWatchdogService` gira qui con orologio, pianificatore, volume e host finti. Volume massimo 15,
 * target 10 (67 %).
 */
class VolumeRampRunnerTest {

    private val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val other = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")
    private val token = VolumeRampRunner.VOLUME_RAMP_TOKEN

    private val clock = FakeClock(0L)
    private val scheduler = ScriptedScheduler(clock)
    private val hw = FakeVolumeHardware(index = 0, max = 15, kind = OutputKind.BLUETOOTH, routedKey = key)
    private val host = FakeVolumeRampHost().also {
        it.activeKey = key
        it.lastConnectedKey = key
    }
    private val r = VolumeRampRunner(hw, scheduler, host).also { host.runner = it }

    private fun pending() = scheduler.pendingCount(token)

    // a. Passi ogni 500 ms da target - 2

    @Test
    fun passiOgniMezzoSecondoDaTargetMenoDue() {
        hw.index = 8
        r.startVolumeRamp(8, 10, 15)
        assertEquals(listOf(9), hw.applied)
        scheduler.advanceBy(499)
        assertEquals(listOf(9), hw.applied)
        scheduler.advanceBy(1)
        assertEquals(listOf(9, 10), hw.applied)
        assertEquals(0, pending())
        assertNull(r.volumeRamp)
        assertEquals(listOf(9, 10), host.noteApplied.map { it.first })
    }

    @Test
    fun dalloZeroOttoNoveDieci() {
        r.startVolumeRamp(0, 10, 15)
        scheduler.advanceBy(500)
        scheduler.advanceBy(500)
        assertEquals(listOf(8, 9, 10), hw.applied)
        assertEquals(0, pending())
        assertEquals(listOf(8, 9, 10), host.noteApplied.map { it.first })
        assertTrue(host.noteApplied.all { it.second == key && it.third == 1L })
    }

    // b. Primo passo 500 ms dopo PLAYING

    @Test
    fun primoPassoMezzoSecondoDopoIlPuntoDiPartenza() {
        hw.index = 8
        r.startVolumeRamp(8, 10, 15, fromStartPoint = true)
        scheduler.advanceBy(499)
        assertTrue(hw.applied.isEmpty())
        scheduler.advanceBy(1)
        assertEquals(listOf(9), hw.applied)
        scheduler.advanceBy(499)
        assertEquals(listOf(9), hw.applied)
        scheduler.advanceBy(1)
        assertEquals(listOf(9, 10), hw.applied)
    }

    // c. Tocco = abort

    @Test
    fun tocchiAbortisconoAncheDiUnSoloIndice() {
        for (touched in listOf(9, 7, 1)) {
            val h = FakeVolumeRampHost().also { it.activeKey = key; it.lastConnectedKey = key }
            val hw2 = FakeVolumeHardware(index = 0, max = 15, kind = OutputKind.BLUETOOTH, routedKey = key)
            val sch = ScriptedScheduler(FakeClock(0L))
            val run = VolumeRampRunner(hw2, sch, h).also { h.runner = it }
            run.startVolumeRamp(0, 10, 15)
            assertEquals(listOf(8), hw2.applied)
            hw2.index = touched
            sch.advanceBy(500)
            assertEquals("tocco a $touched", listOf(8), hw2.applied)
            assertTrue(h.volumeOverride.userOverride)
            assertEquals(0, sch.pendingCount(token))
            assertNull(run.volumeRamp)
        }
    }

    @Test
    fun toccoDiUnIndiceTraDuePassiFermaLaSalita() {
        hw.index = 8
        r.startVolumeRamp(8, 10, 15)
        assertEquals(listOf(9), hw.applied)
        hw.index = 10
        scheduler.advanceBy(500)
        // 10 non è l'atteso (9): tocco, anche se coincide col target dei passi
        assertEquals(listOf(9), hw.applied)
        assertTrue(host.volumeOverride.userOverride)
        assertEquals(0, pending())
    }

    @Test
    fun toccoConSorveglianzaMarcaGuardatoSenzaNudge() {
        r.startVolumeRamp(0, 10, 15, armGuardOnComplete = true)
        hw.index = 9
        scheduler.advanceBy(500)
        assertEquals(listOf<DeviceKey?>(key), host.guarded)
        assertTrue(host.nudges.isEmpty())
        assertTrue(host.volumeOverride.userOverride)
    }

    @Test
    fun toccoDuranteLAttesaDelPrimoPasso() {
        hw.index = 8
        r.startVolumeRamp(8, 10, 15, armGuardOnComplete = true, fromStartPoint = true)
        scheduler.advanceBy(200)
        hw.index = 7
        scheduler.advanceBy(300)
        assertTrue(hw.applied.isEmpty())
        assertTrue(host.volumeOverride.userOverride)
        assertEquals(listOf<DeviceKey?>(key), host.guarded)
        assertTrue(host.nudges.isEmpty())
        assertEquals(0, pending())
    }

    // d. Eco

    @Test
    fun ecoDopoSaltoInSuNonFermaLaPrimaLettura() {
        hw.index = 3
        r.startVolumeRamp(3, 10, 15)
        assertEquals(listOf(8), hw.applied)
        hw.index = 3 // il Bluetooth rimanda ancora il volume vecchio
        scheduler.advanceBy(500)
        assertEquals(listOf(8, 9), hw.applied)
        assertFalse(host.volumeOverride.userOverride)
    }

    @Test
    fun ecoDopoSaltoInGiuNonFermaLaPrimaLettura() {
        hw.index = 8
        r.startVolumeRamp(8, 10, 15, fromStartPoint = true, echoIndex = 14)
        hw.index = 14
        scheduler.advanceBy(500)
        assertEquals(listOf(9), hw.applied)
        assertFalse(host.volumeOverride.userOverride)
    }

    @Test
    fun secondaLetturaDiversaFermaLaSalita() {
        hw.index = 3
        r.startVolumeRamp(3, 10, 15)
        hw.index = 3
        scheduler.advanceBy(500) // eco tollerata, passo 9
        hw.index = 3
        scheduler.advanceBy(500)
        assertEquals(listOf(8, 9), hw.applied)
        assertTrue(host.volumeOverride.userOverride)
        assertEquals(0, pending())
    }

    @Test
    fun saltoEsattoAlVolumeDelSistemaNonETocco() {
        host.firstApplyFromIndex = 12
        hw.index = 8
        r.startVolumeRamp(8, 10, 15, fromStartPoint = true)
        hw.index = 12
        scheduler.advanceBy(500)
        assertEquals(listOf(9), hw.applied)
        assertFalse(host.volumeOverride.userOverride)
    }

    // e. Guardie = sospensione

    private fun sospesaDa(cambia: () -> Unit) {
        host.volumeOverride = VolumeOverrideState(outputKey = key, connectionId = 1L, targetIndex = 10)
        r.startVolumeRamp(0, 10, 15)
        assertEquals(listOf(8), hw.applied)
        val before = host.volumeOverride
        cambia()
        scheduler.advanceBy(500)
        assertEquals(listOf(8), hw.applied)
        assertEquals(VolumeOverridePolicy.onRampSuspended(before, key, 1L, 10, 8), host.volumeOverride)
        assertTrue(host.volumeOverride.rampSuspended)
        assertFalse(host.volumeOverride.userOverride)
        assertEquals(0, pending())
        assertNull(r.volumeRamp)
    }

    @Test fun guardiaChiamata() = sospesaDa { hw.inCall = true }
    @Test fun guardiaSilenzio() = sospesaDa { host.quiet = true }
    @Test fun guardiaDomandaAllaConnessione() = sospesaDa { host.askEpisode = AskEpisode(AskPhase.ARMED, 1L) }
    @Test fun guardiaConnessioneDiversa() = sospesaDa { host.volumeConnectionId = 2L }
    @Test fun guardiaAltraUscita() = sospesaDa { hw.routedKey = other }
    @Test fun guardiaTargetDiverso() = sospesaDa { host.defaultPercent = 40 }
    @Test fun guardiaServizioDistrutto() = sospesaDa { host.destroyed = true }
    @Test fun guardiaServizioSpento() = sospesaDa { host.serviceEnabled = false }

    // e2. Tabella di volumeRampGuardsPass

    @Test
    fun tabellaDelleGuardie() {
        assertTrue(r.volumeRampGuardsPass(key, 1L, 10))
        // stessa uscita rinominata
        hw.routedKey = DeviceKey(DeviceKind.BLUETOOTH, "Altro nome", "12:34")
        assertTrue(r.volumeRampGuardsPass(key, 1L, 10))
        hw.routedKey = key
        // percentuale cambiata ma stesso indice
        host.defaultPercent = 68
        assertTrue(r.volumeRampGuardsPass(key, 1L, 10))
        host.defaultPercent = 66
        assertTrue(r.volumeRampGuardsPass(key, 1L, 10))
        // indice diverso
        host.defaultPercent = 40
        assertFalse(r.volumeRampGuardsPass(key, 1L, 10))
        host.defaultPercent = 67
        assertFalse(r.volumeRampGuardsPass(key, 2L, 10))
        hw.routedKey = other
        assertFalse(r.volumeRampGuardsPass(key, 1L, 10))
        hw.routedKey = key
        host.gradualByKey[key] = false
        assertFalse(r.volumeRampGuardsPass(key, 1L, 10))
    }

    // e3. Ripresa

    @Test
    fun ripresaDaAttesoConPrimoPassoAMezzoSecondo() {
        host.volumeOverride = VolumeOverrideState(outputKey = key, connectionId = 1L, targetIndex = 10)
        r.startVolumeRamp(0, 10, 15)
        host.quiet = true
        scheduler.advanceBy(500)
        assertEquals(listOf(8), hw.applied)
        host.quiet = false
        val expected = host.volumeOverride.expectedIndex!!
        r.startVolumeRamp(expected, 10, 15, fromStartPoint = true)
        scheduler.advanceBy(499)
        assertEquals(listOf(8), hw.applied)
        scheduler.advanceBy(1)
        assertEquals(listOf(8, 9), hw.applied)
    }

    // f. Stop riprovabile

    @Test
    fun passoRifiutatoFermaPerRiprovare() {
        hw.refuseApply = true
        val before = host.volumeOverride
        r.startVolumeRamp(0, 10, 15)
        assertEquals(VolumeOverridePolicy.onRampRetryableStop(before), host.volumeOverride)
        assertFalse(host.volumeOverride.userOverride)
        assertEquals(0, pending())
        assertNull(r.volumeRamp)
        assertTrue(host.noteApplied.isEmpty())
    }

    @Test
    fun opzioneSpentaARampaInCorsoFermaPerRiprovare() {
        r.startVolumeRamp(0, 10, 15)
        host.gradualByKey[key] = false
        val before = host.volumeOverride
        scheduler.advanceBy(500)
        assertEquals(listOf(8), hw.applied)
        assertEquals(VolumeOverridePolicy.onRampRetryableStop(before), host.volumeOverride)
        assertFalse(host.volumeOverride.userOverride)
        assertFalse(host.volumeOverride.rampSuspended)
        assertEquals(0, pending())
    }

    // g. Cancellazione

    @Test
    fun cancellaAMetaSalita() {
        r.startVolumeRamp(0, 10, 15)
        scheduler.advanceBy(500)
        assertEquals(listOf(8, 9), hw.applied)
        val wakeBefore = host.wakeLockCalls
        r.cancelVolumeRamp()
        assertEquals(0, pending())
        assertNull(r.volumeRamp)
        assertEquals(wakeBefore + 1, host.wakeLockCalls)
        assertEquals(false, host.rampSetAtWake.last())
        scheduler.advanceBy(2000)
        assertEquals(listOf(8, 9), hw.applied)
        assertEquals(9, hw.index)
    }

    @Test
    fun cancellaSenzaWakeLockConDistruttoOUpdateWakeFalso() {
        r.startVolumeRamp(0, 10, 15)
        val wake = host.wakeLockCalls
        host.destroyed = true
        r.cancelVolumeRamp()
        assertEquals(wake, host.wakeLockCalls)
        assertNull(r.volumeRamp)
        host.destroyed = false
        r.startVolumeRamp(0, 10, 15)
        val wake2 = host.wakeLockCalls
        r.cancelVolumeRamp(updateWake = false)
        assertEquals(wake2, host.wakeLockCalls)
        assertEquals(0, pending())
    }

    @Test
    fun unPassoVecchioDiUnaRampaSostituitaNonFaNulla() {
        hw.index = 8
        r.startVolumeRamp(8, 10, 15, fromStartPoint = true)
        r.startVolumeRamp(8, 10, 15, fromStartPoint = true)
        assertEquals(2, pending())
        scheduler.advanceBy(500)
        assertEquals(listOf(9), hw.applied)
    }

    @Test
    fun sospendereDaFuoriLasciaLoStatoSospeso() {
        host.volumeOverride = VolumeOverrideState(outputKey = key, connectionId = 1L, targetIndex = 10)
        r.startVolumeRamp(0, 10, 15)
        val ramp = r.volumeRamp!!
        val before = host.volumeOverride
        r.suspendVolumeRamp(ramp)
        assertNull(r.volumeRamp)
        assertEquals(0, pending())
        assertEquals(VolumeOverridePolicy.onRampSuspended(before, key, 1L, 10, 8), host.volumeOverride)
        assertFalse(host.volumeOverride.userOverride)
        // una seconda sospensione della stessa rampa non cambia nulla
        r.suspendVolumeRamp(ramp)
        assertEquals(VolumeOverridePolicy.onRampSuspended(before, key, 1L, 10, 8), host.volumeOverride)
    }

    // h. Fine salita

    @Test
    fun fineSalitaConSorveglianzaChiamaIlNudgeSenzaNoteApplied() {
        hw.index = 8
        r.startVolumeRamp(8, 10, 15, armGuardOnComplete = true)
        scheduler.advanceBy(500)
        assertEquals(listOf(9, 10), hw.applied)
        assertEquals(listOf(Triple(10, true, false)), host.nudges)
        assertEquals(listOf(9), host.noteApplied.map { it.first })
        val wakeAt = host.events.lastIndexOf("wake")
        assertTrue(wakeAt < host.events.indexOf("nudge:10,true,false"))
        assertNull(r.volumeRamp)
    }

    @Test
    fun fineSalitaSenzaSorveglianzaNotaIlDieci() {
        hw.index = 8
        r.startVolumeRamp(8, 10, 15)
        scheduler.advanceBy(500)
        assertEquals(listOf(9, 10), host.noteApplied.map { it.first })
        assertTrue(host.nudges.isEmpty())
    }

    @Test
    fun giaAlTargetConSorveglianzaChiamaNudgeConRitocco() {
        host.volumeOverride = VolumeOverrideState(outputKey = key, connectionId = 1L, targetIndex = 10, expectedIndex = 8)
        host.firstApplyFromIndex = 10 // il sistema rimette il volume al target: non è un tocco
        hw.index = 8
        r.startVolumeRamp(8, 10, 15, armGuardOnComplete = true, fromStartPoint = true)
        hw.index = 10 // portato al target da fuori, non è un'eco
        scheduler.advanceBy(500)
        assertTrue(hw.applied.isEmpty())
        assertEquals(10, host.volumeOverride.expectedIndex)
        assertEquals(listOf(Triple(10, false, true)), host.nudges)
        assertTrue(host.noteApplied.isEmpty())
        assertTrue(host.events.lastIndexOf("wake") < host.events.indexOf("nudge:10,false,true"))
        assertNull(r.volumeRamp)
    }

    @Test
    fun giaAlTargetSenzaSorveglianzaNonChiamaIlNudge() {
        host.firstApplyFromIndex = 10
        hw.index = 8
        r.startVolumeRamp(8, 10, 15, fromStartPoint = true)
        hw.index = 10
        scheduler.advanceBy(500)
        assertTrue(host.nudges.isEmpty())
        assertTrue(hw.applied.isEmpty())
        assertNull(r.volumeRamp)
    }

    // i. Wake lock

    @Test
    fun startChiamaIlWakeLockConLaRampaGiaImpostata() {
        hw.index = 8
        r.startVolumeRamp(8, 10, 15, fromStartPoint = true)
        assertEquals(1, host.wakeLockCalls)
        assertEquals(listOf(true), host.rampSetAtWake)
        assertNotNull(r.volumeRamp)
    }

    @Test
    fun pianoVuotoNonFaNulla() {
        hw.index = 10
        r.startVolumeRamp(10, 10, 15)
        assertNull(r.volumeRamp)
        assertEquals(0, host.wakeLockCalls)
        assertEquals(0, pending())
        assertTrue(hw.applied.isEmpty())
    }
}
