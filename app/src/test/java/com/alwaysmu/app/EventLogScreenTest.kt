package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** Contenuto della schermata «Registro» (Piano N° 7). */
class EventLogScreenTest {

    private val t0 = 1_764_590_400_000L
    private val raw3 = EventLog.write((0 until 3).map { LogEvent(t0 + it, LogType.NOISY) })

    @Test
    fun `azzeramento in attesa schermata vuota`() {
        assertTrue(EventLogScreen.events(raw3, resetPending = true).isEmpty())
        assertEquals(3, EventLogScreen.events(raw3, resetPending = false).size)
        assertTrue(EventLogScreen.events(null, false).isEmpty())
    }

    @Test
    fun `copia e condividi solo con righe`() {
        assertNull(EventLogScreen.shareText("H", emptyList()))
        assertEquals("H\na\nb", EventLogScreen.shareText("H", listOf("a", "b")))
    }

    @Test
    fun `riga della data riconosciuta`() {
        assertTrue(EventLogScreen.isDayLine("— 14/12/2026 —"))
        assertFalse(EventLogScreen.isDayLine("08:15:02.517  Controllo avviato"))
        val rome = ZoneId.of("Europe/Rome")
        val lines = EventLogFormat.lines(listOf(LogEvent(t0, LogType.SERVICE_ON)), rome)
        assertTrue(EventLogScreen.isDayLine(lines[0]))
        assertFalse(EventLogScreen.isDayLine(lines[1]))
    }
}
