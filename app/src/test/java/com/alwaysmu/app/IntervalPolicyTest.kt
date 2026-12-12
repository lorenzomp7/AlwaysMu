package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IntervalPolicyTest {

    @Test
    fun `preset ordinati unici entro i limiti e con il predefinito`() {
        val presets = IntervalPolicy.PRESETS_SECONDS
        assertEquals(listOf(10, 15, 30, 60, 120, 300, 600, 1800, 3600), presets)
        assertEquals(presets.sorted(), presets)
        assertEquals(presets.distinct(), presets)
        assertTrue(presets.all { it in Prefs.MIN_INTERVAL_S..Prefs.MAX_INTERVAL_S })
        assertEquals(Prefs.MIN_INTERVAL_S, presets.first())
        assertEquals(Prefs.MAX_INTERVAL_S, presets.last())
        assertTrue(30 in presets)
    }

    @Test
    fun `stepper da un preset esatto va al preset vicino`() {
        // (preset, salendo, scendendo)
        val casi = listOf(
            Triple(10, 15, 10),
            Triple(15, 30, 10),
            Triple(30, 60, 15),
            Triple(60, 120, 30),
            Triple(120, 300, 60),
            Triple(300, 600, 120),
            Triple(600, 1800, 300),
            Triple(1800, 3600, 600),
            Triple(3600, 3600, 1800),
        )
        for ((preset, su, giu) in casi) {
            assertEquals("$preset salendo", su, IntervalPolicy.stepped(preset, up = true))
            assertEquals("$preset scendendo", giu, IntervalPolicy.stepped(preset, up = false))
        }
    }

    @Test
    fun `stepper da un valore personalizzato va al preset piu vicino nella direzione`() {
        assertEquals(60, IntervalPolicy.stepped(45, up = true))
        assertEquals(30, IntervalPolicy.stepped(45, up = false))
        assertEquals(15, IntervalPolicy.stepped(11, up = true))
        assertEquals(10, IntervalPolicy.stepped(11, up = false))
        assertEquals(3600, IntervalPolicy.stepped(3599, up = true))
        assertEquals(1800, IntervalPolicy.stepped(3599, up = false))
    }

    @Test
    fun `stepper ai limiti resta fermo nella direzione chiusa`() {
        assertEquals(Prefs.MIN_INTERVAL_S, IntervalPolicy.stepped(10, up = false))
        assertEquals(Prefs.MAX_INTERVAL_S, IntervalPolicy.stepped(3600, up = true))
    }

    @Test
    fun `stepper fuori intervallo parte dal limite piu vicino`() {
        assertEquals(15, IntervalPolicy.stepped(0, up = true))
        assertEquals(10, IntervalPolicy.stepped(0, up = false))
        assertEquals(15, IntervalPolicy.stepped(-100, up = true))
        assertEquals(1800, IntervalPolicy.stepped(9999, up = false))
        assertEquals(3600, IntervalPolicy.stepped(9999, up = true))
        assertEquals(3600, IntervalPolicy.stepped(Int.MAX_VALUE, up = true))
        assertEquals(1800, IntervalPolicy.stepped(Int.MAX_VALUE, up = false))
        assertEquals(15, IntervalPolicy.stepped(Int.MIN_VALUE, up = true))
        assertEquals(10, IntervalPolicy.stepped(Int.MIN_VALUE, up = false))
    }

    @Test
    fun `isPreset vero solo per i preset`() {
        for (preset in IntervalPolicy.PRESETS_SECONDS) {
            assertTrue("$preset", IntervalPolicy.isPreset(preset))
        }
        for (custom in listOf(-10, 0, 9, 11, 45, 90, 3599, 3601)) {
            assertFalse("$custom", IntervalPolicy.isPreset(custom))
        }
    }
}
