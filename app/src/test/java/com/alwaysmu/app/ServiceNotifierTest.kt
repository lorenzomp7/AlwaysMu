package com.alwaysmu.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Caratterizzazione della scrittura dello stato (Piano N° 69, passo 6.5): il codice spostato da
 * `MusicWatchdogService` gira qui con host finto. [LiveStatus] è globale: si azzera prima e dopo
 * ogni test.
 */
class ServiceNotifierTest {

    private val host = FakeServiceNotifierHost()
    private val n = ServiceNotifier(host)
    private val line = Regex("""^\[\d\d:\d\d:\d\d] (.*)$""")

    @Before
    fun clearBefore() = LiveStatus.clear()

    @After
    fun clearAfter() = LiveStatus.clear()

    private fun body(s: String): String = line.matchEntire(s)!!.groupValues[1]

    @Test
    fun statoSempliceContaScritturaPersisteENotificaSenzaLive() {
        assertEquals(0L, n.statusSeq)
        n.setStatus("Testo")
        assertEquals(1L, n.statusSeq)
        assertTrue(host.lastStatus, line.matches(host.lastStatus))
        assertEquals("Testo", body(host.lastStatus))
        assertEquals(listOf(host.lastStatus), host.notified)
        assertNull(LiveStatus.current())
        n.setStatus("Altro")
        assertEquals(2L, n.statusSeq)
    }

    @Test
    fun conTestoLiberoIlLiveRestaInMemoriaEIlPersistitoVaAlHost() {
        n.setStatus(StatusText(live = "L", persisted = "P"))
        assertEquals("L", body(LiveStatus.current()!!))
        assertEquals("P", body(host.lastStatus))
        assertEquals(listOf(host.lastStatus), host.notified)
        assertTrue(host.notified.none { it.contains("L") })
        assertTrue(host.lastStatus != LiveStatus.current())
    }

    @Test
    fun conControlloFermoLiveNonPubblicatoNienteNotificaMaStatoScrittoEContato() {
        host.serviceEnabled = false
        n.setStatus(StatusText(live = "L", persisted = "P"))
        assertNull(LiveStatus.current())
        assertEquals("P", body(host.lastStatus))
        assertTrue(host.notified.isEmpty())
        assertEquals(1L, n.statusSeq)
    }

    @Test
    fun volumeFissoAggiungeLaNotaUnaVoltaSolaInLiveEPersistito() {
        host.volumeFixed = true
        n.setStatus(StatusText(live = "L", persisted = "P"))
        assertEquals("L · Volume fisso", body(LiveStatus.current()!!))
        assertEquals("P · Volume fisso", body(host.lastStatus))
        n.setStatus("Già Volume fisso presente")
        assertEquals("Già Volume fisso presente", body(host.lastStatus))
    }

    @Test
    fun senzaVolumeFissoNessunaNotaENessunaLetturaDelTesto() {
        host.volumeFixed = false
        n.setStatus(StatusText(live = "L", persisted = "P"))
        assertEquals("P", body(host.lastStatus))
        assertEquals("L", body(LiveStatus.current()!!))
        assertEquals(0, host.volumeFixedTextReads)
    }

    @Test
    fun ordineLivePoiLastStatusPoiNotifica() {
        val listener: () -> Unit = { host.events.add("live") }
        LiveStatus.addListener(listener)
        try {
            n.setStatus(StatusText(live = "L", persisted = "P"))
        } finally {
            LiveStatus.removeListener(listener)
        }
        assertEquals(listOf("live", "lastStatus", "notifyStatus"), host.events)
    }

    @Test
    fun unStatoGenericoAzzeraIlLivePrecedente() {
        n.setStatus(StatusText(live = "L", persisted = "P"))
        assertTrue(LiveStatus.current() != null)
        n.setStatus("Generico")
        assertNull(LiveStatus.current())
    }
}
