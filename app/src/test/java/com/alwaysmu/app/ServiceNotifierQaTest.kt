package com.alwaysmu.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Test aggiunti dal QA (G15) per uccidere mutazioni sopravvissute su [ServiceNotifier]. */
class ServiceNotifierQaTest {

    private val host = FakeServiceNotifierHost()
    private val n = ServiceNotifier(host)

    @Before
    fun clearBefore() = LiveStatus.clear()

    @After
    fun clearAfter() = LiveStatus.clear()

    /**
     * L'ora è a 24 ore («HH:mm:ss», Locale.ITALY): confronto con lo stesso formato letto subito prima e
     * subito dopo (cambio di minuto o di ora ammesso). Distingue «HH» da «hh» solo dalle 13 a mezzanotte.
     */
    @Test
    fun oraAVentiquattroOre() {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.ITALY)
        val before = fmt.format(Date())
        n.setStatus("x")
        val after = fmt.format(Date())
        val hour = host.lastStatus.substring(1, 3)
        assertTrue("$before $hour $after", hour == before.substring(0, 2) || hour == after.substring(0, 2))
    }
}
