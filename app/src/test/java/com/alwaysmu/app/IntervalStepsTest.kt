package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IntervalStepsTest {

    @Test
    fun `cinque chip come da Excel, ordinate ed entro i limiti`() {
        assertEquals(listOf(30, 60, 300, 900, 3600), IntervalSteps.PRESETS_SECONDS)
        for (preset in IntervalSteps.PRESETS_SECONDS) {
            assertTrue("$preset", preset in Prefs.MIN_INTERVAL_S..Prefs.MAX_INTERVAL_S)
            assertTrue("$preset", IntervalSteps.isPreset(preset))
        }
    }

    @Test
    fun `valori fuori dalle chip sono personalizzati`() {
        for (custom in listOf(10, 15, 45, 120, 600, 1800, 3540)) {
            assertFalse("$custom", IntervalSteps.isPreset(custom))
        }
    }

    @Test
    fun `next a passi di 10 s sotto il minuto e di 1 min sopra`() {
        val cases = mapOf(
            10 to 20, 45 to 50, 50 to 60, 60 to 120, 65 to 120, 90 to 120,
            3540 to 3600, 3600 to 3600, 5 to 20,
        )
        for ((from, to) in cases) assertEquals("next($from)", to, IntervalSteps.next(from))
    }

    @Test
    fun `prev a passi, mai sotto 60 s da sopra il minuto`() {
        val cases = mapOf(
            10 to 10, 20 to 10, 45 to 40, 60 to 50, 65 to 60, 90 to 60, 120 to 60,
            3600 to 3540,
        )
        for ((from, to) in cases) assertEquals("prev($from)", to, IntervalSteps.prev(from))
    }

    @Test
    fun `limiti 10 s e 3600 s anche da valori fuori intervallo`() {
        assertEquals(Prefs.MIN_INTERVAL_S, IntervalSteps.prev(Prefs.MIN_INTERVAL_S))
        assertEquals(Prefs.MAX_INTERVAL_S, IntervalSteps.next(Prefs.MAX_INTERVAL_S))
        assertEquals(20, IntervalSteps.next(Int.MIN_VALUE))
        assertEquals(10, IntervalSteps.prev(Int.MIN_VALUE))
        assertEquals(3600, IntervalSteps.next(Int.MAX_VALUE))
        assertEquals(3540, IntervalSteps.prev(Int.MAX_VALUE))
    }

    @Test
    fun `salendo e scendendo si percorrono tutti i passi senza salti`() {
        val upward = generateSequence(Prefs.MIN_INTERVAL_S) { s ->
            IntervalSteps.next(s).takeIf { it != s }
        }.toList()
        val expected = (10..50 step 10).toList() + (60..3600 step 60).toList()
        assertEquals(expected, upward)
        val downward = generateSequence(Prefs.MAX_INTERVAL_S) { s ->
            IntervalSteps.prev(s).takeIf { it != s }
        }.toList()
        assertEquals(expected.reversed(), downward)
    }
}
