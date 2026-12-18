package com.alwaysmu.app

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Caratterizzazione di fasce di silenzio e allarmi (Piano N° 16 e N° 18, Piano N° 69 passo 6.3):
 * il codice spostato da `MusicWatchdogService` gira qui con orologio e host finti. Fascia
 * 23:00-07:00 tutti i giorni (fuso Europe/Rome), venerdì 18/12/2026.
 */
class QuietAndSnoozeAlarmsTest {

    private val rome = ZoneId.of("Europe/Rome")
    private val clock = FakeClock(1_000_000L)
    private val host = FakeQuietAndSnoozeAlarmsHost()
    private val a = QuietAndSnoozeAlarms(clock, host)

    private fun at(day: Int, h: Int, m: Int, zone: ZoneId = rome): Long =
        LocalDateTime.of(2026, 12, day, h, m).atZone(zone).toInstant().toEpochMilli()

    private fun nightSchedule() = QuietSchedule(true, listOf(QuietWindow(23 * 60, 7 * 60)))

    private fun withSchedule(nowMs: Long) {
        host.quietSchedule = nightSchedule()
        host.nowMs = nowMs
    }

    private fun quietLogs() = host.logs.filter { it[0] == LogType.QUIET }

    // 1. Stato iniziale

    @Test
    fun statoIniziale() {
        assertEquals(QuietHoursPolicy.ALARM_UNKNOWN_MS, a.quietAlarmAtMs)
        assertEquals(SnoozePolicy.ALARM_UNKNOWN_MS, a.snoozeAlarmAtMs)
        assertNull(a.lastQuiet)
        assertTrue(host.events.isEmpty())
    }

    // 2-4. observeQuietOnCheck

    @Test
    fun primoControlloInFasciaInizializzaSenzaRigaEProgrammaLaFine() {
        withSchedule(at(18, 23, 30))
        val state = a.observeQuietOnCheck()
        assertTrue(state.quiet)
        assertTrue(quietLogs().isEmpty())
        assertEquals(true, a.lastQuiet)
        assertEquals(listOf<Long?>(at(19, 7, 0)), host.quietPrograms)
        assertEquals(at(19, 7, 0), a.quietAlarmAtMs)
    }

    @Test
    fun primoControlloFuoriFasciaNienteRigaNeEnd() {
        withSchedule(at(18, 12, 0))
        val state = a.observeQuietOnCheck()
        assertFalse(state.quiet)
        assertTrue(host.logs.isEmpty())
        assertEquals(false, a.lastQuiet)
        assertEquals(listOf<Long?>(at(18, 23, 0)), host.quietPrograms)
    }

    @Test
    fun secondoControlloConLoStessoStatoNonFaNulla() {
        withSchedule(at(18, 23, 30))
        a.observeQuietOnCheck()
        val before = host.events.size
        host.nowMs = at(18, 23, 45)
        a.observeQuietOnCheck()
        assertEquals(before, host.events.size)
    }

    @Test
    fun passaggioFuoriFasciaScriveEndPoiProgrammaIlProssimoInizio() {
        withSchedule(at(18, 23, 30))
        a.observeQuietOnCheck()
        host.nowMs = at(19, 7, 5)
        a.observeQuietOnCheck()
        assertEquals(listOf<Any>(LogType.QUIET, "", "END", 0L), quietLogs().single())
        assertEquals(false, a.lastQuiet)
        val iEnd = host.events.indexOf("log:QUIET,,END,0")
        val iProg = host.events.indexOf("programQuiet:${at(19, 23, 0)}")
        assertTrue(iEnd >= 0 && iProg > iEnd)
    }

    @Test
    fun passaggioDentroFasciaScriveStart() {
        withSchedule(at(18, 12, 0))
        a.observeQuietOnCheck()
        host.nowMs = at(18, 23, 5)
        a.observeQuietOnCheck()
        assertEquals(listOf<Any>(LogType.QUIET, "", "START", 0L), quietLogs().single())
        assertEquals(true, a.lastQuiet)
    }

    // 5. Servizio fermo, elenco spento

    @Test
    fun servizioFermoConStatoSconosciutoProgrammaNullUnaVoltaSola() {
        withSchedule(at(18, 23, 30))
        host.serviceEnabled = false
        a.observeQuietOnCheck()
        assertEquals(listOf<Long?>(null), host.quietPrograms)
        assertNull(a.quietAlarmAtMs)
        a.observeQuietOnCheck()
        assertEquals(listOf<Long?>(null), host.quietPrograms)
    }

    @Test
    fun elencoSpentoOVuotoCancellaUnaVoltaSola() {
        host.nowMs = at(18, 23, 30)
        host.quietSchedule = QuietSchedule(false, listOf(QuietWindow()))
        a.observeQuietOnCheck()
        a.observeQuietOnCheck()
        assertEquals(listOf<Long?>(null), host.quietPrograms)
        val b = QuietAndSnoozeAlarms(clock, host)
        host.quietSchedule = QuietSchedule(true, emptyList())
        b.observeQuietOnCheck()
        b.observeQuietOnCheck()
        assertEquals(listOf<Long?>(null, null), host.quietPrograms)
    }

    // 6-7. Consegna e annullamento

    @Test
    fun dopoLaConsegnaRiprogrammaLoStessoIstante() {
        withSchedule(at(18, 23, 30))
        a.observeQuietOnCheck()
        a.quietAlarmAtMs = QuietHoursPolicy.ALARM_UNKNOWN_MS
        a.observeQuietOnCheck()
        assertEquals(listOf<Long?>(at(19, 7, 0), at(19, 7, 0)), host.quietPrograms)
    }

    @Test
    fun cancelQuietAlarmChiamaLIntentAzzeraELoStatoRiprogramma() {
        withSchedule(at(18, 23, 30))
        a.observeQuietOnCheck()
        a.cancelQuietAlarm()
        assertEquals(1, host.quietCancels)
        assertNull(a.quietAlarmAtMs)
        a.observeQuietOnCheck()
        assertEquals(listOf<Long?>(at(19, 7, 0), at(19, 7, 0)), host.quietPrograms)
    }

    // 8. isQuietFor, isQuietNow

    @Test
    fun isQuietForRispettaIgnoraLeOreDiSilenzioEFuoriFascia() {
        val key = DeviceKey(DeviceKind.CAR, "Auto", "AA")
        withSchedule(at(18, 23, 30))
        host.ignoreQuiet = false
        assertTrue(a.isQuietFor(key))
        host.ignoreQuiet = true
        assertFalse(a.isQuietFor(key))
        host.ignoreQuiet = false
        host.nowMs = at(18, 12, 0)
        assertFalse(a.isQuietFor(key))
        assertEquals(listOf<DeviceKey?>(key, key, key), host.effectiveKeys)
    }

    @Test
    fun isQuietNowUsaLaChiaveAttivaDelServizio() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "BB")
        withSchedule(at(18, 23, 30))
        host.activeKey = key
        assertTrue(a.isQuietNow())
        assertEquals(listOf<DeviceKey?>(key), host.effectiveKeys)
        host.activeKey = null
        a.isQuietNow()
        assertEquals(listOf<DeviceKey?>(key, null), host.effectiveKeys)
    }

    // 9. Il fuso conta

    @Test
    fun ilFusoConta() {
        // 22:30 UTC = 23:30 a Roma (d'inverno): in fascia a Roma, non in UTC.
        val nowMs = at(18, 22, 30, ZoneId.of("UTC"))
        withSchedule(nowMs)
        assertTrue(a.isQuietFor(null))
        host.zone = ZoneId.of("UTC")
        assertFalse(a.isQuietFor(null))
        assertEquals(at(18, 23, 0, ZoneId.of("UTC")), a.quietStateNow().nextTransitionMs)
    }

    // 10. syncSnoozeAlarm

    @Test
    fun pausaFuturaProgrammaUnaVoltaEDropStaleVieneSempreRichiamatoPrima() {
        host.snoozeUntil = 5_000_000L
        assertTrue(a.syncSnoozeAlarm(1_000_000L))
        assertEquals(listOf<Long?>(5_000_000L), host.snoozePrograms)
        assertEquals(listOf("dropStaleSnooze:1000000", "programSnooze:5000000"), host.events)
        assertTrue(a.syncSnoozeAlarm(1_000_000L))
        assertEquals(listOf<Long?>(5_000_000L), host.snoozePrograms)
        assertEquals("dropStaleSnooze:1000000", host.events.last())
    }

    @Test
    fun pausaAllungataRiprogramma() {
        host.snoozeUntil = 5_000_000L
        a.syncSnoozeAlarm(1_000_000L)
        host.snoozeUntil = 8_000_000L
        assertTrue(a.syncSnoozeAlarm(1_200_000L))
        assertEquals(listOf<Long?>(5_000_000L, 8_000_000L), host.snoozePrograms)
    }

    @Test
    fun finoAllaConnessioneProgrammaNullERitornaFalse() {
        host.snoozeUntil = Long.MAX_VALUE
        host.snoozeUntilReconnect = true
        assertFalse(a.syncSnoozeAlarm(1_000_000L))
        assertEquals(listOf<Long?>(null), host.snoozePrograms)
        assertNull(a.snoozeAlarmAtMs)
    }

    @Test
    fun pausaScadutaCancellaERitornaFalse() {
        host.snoozeUntil = 5_000_000L
        a.syncSnoozeAlarm(1_000_000L)
        assertFalse(a.syncSnoozeAlarm(5_000_000L))
        assertEquals(listOf<Long?>(5_000_000L, null), host.snoozePrograms)
    }

    @Test
    fun senzaPausaEIdempotente() {
        assertFalse(a.syncSnoozeAlarm(1_000_000L))
        assertFalse(a.syncSnoozeAlarm(1_000_000L))
        assertEquals(listOf<Long?>(null), host.snoozePrograms)
    }

    @Test
    fun senzaArgomentoUsaLOrologio() {
        host.snoozeUntil = 5_000_000L
        a.syncSnoozeAlarm()
        assertEquals(listOf(1_000_000L), host.staleNows)
        clock.advance(500)
        a.syncSnoozeAlarm()
        assertEquals(listOf(1_000_000L, 1_000_500L), host.staleNows)
    }

    @Test
    fun dropStaleSnoozePuoScartareLaPausaPrimaDellArmamento() {
        host.snoozeUntil = 5_000_000L
        host.onDropStale = { host.snoozeUntil = 0L }
        assertFalse(a.syncSnoozeAlarm(1_000_000L))
        assertEquals(listOf<Long?>(null), host.snoozePrograms)
    }

    // 11. Consegna e annullamento della pausa

    @Test
    fun dopoLaConsegnaStessaScadenzaRiprogramma() {
        host.snoozeUntil = 5_000_000L
        a.syncSnoozeAlarm(1_000_000L)
        a.snoozeAlarmAtMs = SnoozePolicy.ALARM_UNKNOWN_MS
        assertTrue(a.syncSnoozeAlarm(1_100_000L))
        assertEquals(listOf<Long?>(5_000_000L, 5_000_000L), host.snoozePrograms)
    }

    @Test
    fun cancelSnoozeAlarmPoiSyncRiarma() {
        host.snoozeUntil = 5_000_000L
        a.syncSnoozeAlarm(1_000_000L)
        a.cancelSnoozeAlarm()
        assertEquals(1, host.snoozeCancels)
        assertNull(a.snoozeAlarmAtMs)
        assertTrue(a.syncSnoozeAlarm(1_100_000L))
        assertEquals(listOf<Long?>(5_000_000L, 5_000_000L), host.snoozePrograms)
    }
}
