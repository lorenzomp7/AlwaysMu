package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptedSchedulerTest {

    private val clock = FakeClock()
    private val scheduler = ScriptedScheduler(clock)
    private val token = Any()

    @Test
    fun nonScattaAlRitardoMenoUno() {
        var fired = 0
        scheduler.postDelayed(token, 3000L) { fired++ }
        scheduler.advanceBy(2999L)
        assertEquals(0, fired)
        assertEquals(1, scheduler.pendingCount(token))
    }

    @Test
    fun scattaAlRitardo() {
        var fired = 0
        scheduler.postDelayed(token, 3000L) { fired++ }
        scheduler.advanceBy(3000L)
        assertEquals(1, fired)
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(3000L, clock.now)
    }

    @Test
    fun ordinePerScadenzaEPoiPerInserimento() {
        val order = mutableListOf<String>()
        scheduler.postDelayed(token, 20L) { order.add("c") }
        scheduler.postDelayed(token, 10L) { order.add("a") }
        scheduler.postDelayed(token, 10L) { order.add("b") }
        scheduler.advanceBy(50L)
        assertEquals(listOf("a", "b", "c"), order)
    }

    @Test
    fun cancelTogliePerToken() {
        val other = Any()
        var fired = ""
        scheduler.postDelayed(token, 10L) { fired += "t" }
        scheduler.postDelayed(token, 20L) { fired += "t" }
        scheduler.postDelayed(other, 10L) { fired += "o" }
        scheduler.cancel(token)
        assertEquals(0, scheduler.pendingCount(token))
        assertEquals(1, scheduler.pendingCount(other))
        scheduler.advanceBy(100L)
        assertEquals("o", fired)
    }

    @Test
    fun compitoPostatoDaUnCompitoConRitardoZeroScattaNelloStessoAdvance() {
        var inner = 0
        scheduler.postDelayed(token, 5L) {
            scheduler.postDelayed(token, 0L) { inner++ }
        }
        scheduler.advanceBy(5L)
        assertEquals(1, inner)
    }

    @Test
    fun compitoPostatoOltreLaFineNonScatta() {
        var inner = 0
        scheduler.postDelayed(token, 5L) {
            scheduler.postDelayed(token, 10L) { inner++ }
        }
        scheduler.advanceBy(5L)
        assertEquals(0, inner)
        assertEquals(1, scheduler.pendingCount(token))
        scheduler.advanceBy(10L)
        assertEquals(1, inner)
    }

    @Test
    fun pendingCountContaSoloIlToken() {
        scheduler.postDelayed(token, 5L) {}
        scheduler.postDelayed(token, 6L) {}
        scheduler.postDelayed(Any(), 6L) {}
        assertEquals(2, scheduler.pendingCount(token))
    }
}
