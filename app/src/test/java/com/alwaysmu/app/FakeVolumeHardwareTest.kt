package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeVolumeHardwareTest {

    private val phones = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")

    @Test
    fun applicaEPortaInRange() {
        val hw = FakeVolumeHardware()
        assertTrue(hw.applyVolumeIndex(40))
        assertEquals(25, hw.index)
        assertTrue(hw.applyVolumeIndex(-3))
        assertEquals(0, hw.index)
        assertEquals(listOf(25, 0), hw.applied)
    }

    @Test
    fun rifiutoNonCambiaLIndiceMaRegistra() {
        val hw = FakeVolumeHardware(index = 7, refuseApply = true)
        assertFalse(hw.applyVolumeIndex(10))
        assertEquals(7, hw.index)
        assertEquals(listOf(10), hw.applied)
    }

    @Test
    fun percentualiUsanoVolumeMath() {
        val hw = FakeVolumeHardware()
        assertEquals(VolumeMath.indexFor(40, 25), hw.volumeIndexFor(40))
        assertTrue(hw.applyVolume(40))
        assertEquals(VolumeMath.indexFor(40, 25), hw.index)
    }

    @Test
    fun uscitaInstradataOUltimaConnessa() {
        val hw = FakeVolumeHardware()
        assertEquals(phones, hw.activeOutputKey(OutputKind.BLUETOOTH, phones))
        assertNull(hw.activeOutputKey(OutputKind.SPEAKER, null))
        hw.routedKey = DeviceKey.SPEAKER
        assertEquals(DeviceKey.SPEAKER, hw.activeOutputKey(OutputKind.BLUETOOTH, phones))
    }

    @Test
    fun statoEsposto() {
        val hw = FakeVolumeHardware(max = 15, fixed = true, inCall = true, kind = OutputKind.CAR)
        assertEquals(15, hw.maxVolumeIndex())
        assertTrue(hw.isVolumeFixed())
        assertTrue(hw.isInCall())
        assertEquals(OutputKind.CAR, hw.currentOutputKind())
    }
}
