package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Casi in più per [VolumeRampRunner] (QA passo 3 della voce 69): stato dell'override e rampa sostituita. */
class VolumeRampRunnerExtraTest {
    private val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val clock = FakeClock(0L)
    private val scheduler = ScriptedScheduler(clock)
    private val hw = FakeVolumeHardware(index = 0, max = 15, kind = OutputKind.BLUETOOTH, routedKey = key)
    private val host = FakeVolumeRampHost().also { it.activeKey = key; it.lastConnectedKey = key }
    private val r = VolumeRampRunner(hw, scheduler, host).also { host.runner = it }

    @Test
    fun ognPassoAggiornaLAttesoDelOverride() {
        r.startVolumeRamp(0, 10, 15)
        assertEquals(8, host.volumeOverride.expectedIndex)
        scheduler.advanceBy(500)
        assertEquals(9, host.volumeOverride.expectedIndex)
        scheduler.advanceBy(500)
        assertEquals(10, host.volumeOverride.expectedIndex)
        assertFalse(host.volumeOverride.userOverride)
        assertFalse(host.volumeOverride.rampSuspended)
    }

    @Test
    fun passoDiUnaRampaSostituitaNonToccaLaNuova() {
        hw.index = 8
        r.startVolumeRamp(8, 10, 15, fromStartPoint = true)
        r.startVolumeRamp(8, 10, 15, fromStartPoint = true)
        scheduler.advanceBy(500)
        // il passo vecchio non fa nulla: la rampa nuova resta, senza tocco né cancellazione
        assertFalse(host.volumeOverride.userOverride)
        assertNotNull(r.volumeRamp)
        assertEquals(listOf(9), hw.applied)
    }
}
