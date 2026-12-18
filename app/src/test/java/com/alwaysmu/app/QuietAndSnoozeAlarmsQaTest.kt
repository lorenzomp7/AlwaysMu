package com.alwaysmu.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Test aggiunti dal QA (G15) per uccidere mutazioni sopravvissute su [QuietAndSnoozeAlarms]. */
class QuietAndSnoozeAlarmsQaTest {

    private val clock = FakeClock(1_000_000L)
    private val host = FakeQuietAndSnoozeAlarmsHost()
    private val a = QuietAndSnoozeAlarms(clock, host)

    /** «Fino alla connessione» vale anche con una scadenza salvata nel futuro: nessun allarme a tempo. */
    @Test
    fun finoAllaConnessioneConScadenzaFinitaNonArmaNulla() {
        host.snoozeUntil = 5_000_000L
        host.snoozeUntilReconnect = true
        assertFalse(a.syncSnoozeAlarm(1_000_000L))
        assertNull(a.snoozeAlarmAtMs)
        org.junit.Assert.assertEquals(listOf<Long?>(null), host.snoozePrograms)
    }
}
