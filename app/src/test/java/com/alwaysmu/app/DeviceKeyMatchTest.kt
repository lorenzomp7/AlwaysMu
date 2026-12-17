package com.alwaysmu.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceKeyMatchTest {

    private val phones = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")

    @Test
    fun nulli() {
        assertFalse(DeviceKeyMatch.same(null, null))
        assertFalse(DeviceKeyMatch.same(null, phones))
        assertFalse(DeviceKeyMatch.same(phones, null))
    }

    @Test
    fun uguali() {
        assertTrue(DeviceKeyMatch.same(phones, phones.copy()))
        assertTrue(DeviceKeyMatch.same(DeviceKey.SPEAKER, DeviceKey.SPEAKER))
    }

    @Test
    fun stessoIndirizzoNomeDiversoENomeRinominato() {
        assertTrue(DeviceKeyMatch.same(phones, phones.copy(name = "Altro nome")))
    }

    @Test
    fun stessoIndirizzoTipoDiverso() {
        assertFalse(DeviceKeyMatch.same(phones, phones.copy(kind = DeviceKind.CAR)))
    }

    @Test
    fun indirizzoVuotoNomiDiversi() {
        val a = DeviceKey(DeviceKind.BLUETOOTH, "A", "")
        val b = DeviceKey(DeviceKind.BLUETOOTH, "B", "")
        assertFalse(DeviceKeyMatch.same(a, b))
    }

    @Test
    fun indirizziDiversi() {
        assertFalse(DeviceKeyMatch.same(phones, phones.copy(addr = "99:99")))
    }
}
