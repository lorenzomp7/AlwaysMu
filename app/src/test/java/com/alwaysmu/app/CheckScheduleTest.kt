package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Piano N° 55: orari dell'ultimo e del prossimo controllo condivisi tra servizio e interfaccia. */
class CheckScheduleTest {

    @Test
    fun `inizio del controllo diventa l ultimo e toglie il prossimo`() {
        CheckSchedule.clear()
        CheckSchedule.onScheduled(1_000L, 30_000L)
        CheckSchedule.onCheckStarted(31_000L)
        assertEquals(31_000L, CheckSchedule.lastCheckAtMs)
        assertNull(CheckSchedule.nextCheckAtMs)
        CheckSchedule.clear()
    }

    @Test
    fun `programmazione e annullamento del prossimo`() {
        CheckSchedule.clear()
        CheckSchedule.onScheduled(5_000L, 30_000L)
        assertEquals(35_000L, CheckSchedule.nextCheckAtMs)
        CheckSchedule.onScheduled(6_000L, -10L)
        assertEquals(6_000L, CheckSchedule.nextCheckAtMs)
        CheckSchedule.onCancelled()
        assertNull(CheckSchedule.nextCheckAtMs)
        CheckSchedule.clear()
    }

    @Test
    fun `clear toglie tutto e gli ascoltatori sono avvisati finche registrati`() {
        var calls = 0
        val l: () -> Unit = { calls++ }
        CheckSchedule.addListener(l)
        CheckSchedule.addListener(l)
        CheckSchedule.onCheckStarted(1L)
        CheckSchedule.clear()
        assertEquals(2, calls)
        assertNull(CheckSchedule.lastCheckAtMs)
        assertNull(CheckSchedule.nextCheckAtMs)
        CheckSchedule.removeListener(l)
        CheckSchedule.onCheckStarted(2L)
        assertEquals(2, calls)
        CheckSchedule.clear()
    }

    @Test
    fun `ritardo enorme saturato senza traboccare nel passato`() {
        assertEquals(Long.MAX_VALUE, CheckSchedule.nextAt(1_000L, Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, CheckSchedule.nextAt(Long.MAX_VALUE, 1L))
        assertEquals(31_000L, CheckSchedule.nextAt(1_000L, 30_000L))
        assertEquals(1_000L, CheckSchedule.nextAt(1_000L, -5L))
        CheckSchedule.onScheduled(1_000L, Long.MAX_VALUE)
        assertEquals(Long.MAX_VALUE, CheckSchedule.nextCheckAtMs)
        CheckSchedule.clear()
    }
}
