package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** Ore di silenzio (Piano N° 16): fascia [inizio, fine), notturna, giorni dell'inizio, DST. */
class QuietHoursPolicyTest {

    private val rome: ZoneId = ZoneId.of("Europe/Rome")

    private fun ms(local: String, zone: ZoneId = rome): Long =
        LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()

    private fun utc(instant: String): Long = Instant.parse(instant).toEpochMilli()

    private fun quiet(q: QuietHours, local: String, zone: ZoneId = rome): Boolean =
        QuietHoursPolicy.isQuiet(q, ms(local, zone), zone)

    private fun next(q: QuietHours, local: String, zone: ZoneId = rome): Long? =
        QuietHoursPolicy.nextTransitionMs(q, ms(local, zone), zone)

    // 2026-12-14 è lunedì, 18 venerdì, 19 sabato, 20 domenica.
    private val night = QuietHours(enabled = true) // 23:00–07:00 tutti i giorni

    @Test
    fun `default spento 23-07 tutti i giorni e fail-open se invalido`() {
        assertEquals(QuietHours(false, 1380, 420, 127), QuietHours())
        assertFalse(quiet(QuietHours(), "2026-12-14T23:30"))
        assertNull(next(QuietHours(), "2026-12-14T22:00"))
        // Corrotti: inizio = fine, nessun giorno, minuti fuori range, bit fuori lun–dom.
        for (bad in listOf(
            QuietHours(true, 1380, 1380, 127),
            QuietHours(true, 1380, 420, 0),
            QuietHours(true, -1, 420, 127),
            QuietHours(true, 1380, 1440, 127),
            QuietHours(true, 1380, 420, 128),
            QuietHours(true, 1380, 420, -1),
        )) {
            assertFalse("$bad", QuietHoursPolicy.isValid(bad))
            assertFalse("$bad", quiet(bad, "2026-12-14T23:30"))
            assertNull("$bad", next(bad, "2026-12-14T22:00"))
            assertEquals("$bad", QuietState(false, null), QuietHoursPolicy.state(bad, ms("2026-12-14T23:30"), rome))
        }
        assertTrue(QuietHoursPolicy.isValid(night))
        assertTrue(QuietHoursPolicy.isValid(QuietHours(true, 0, 1439, 1)))
    }

    @Test
    fun `fascia notturna confini inizio incluso fine esclusa`() {
        assertFalse(quiet(night, "2026-12-14T22:59:59"))
        assertTrue(quiet(night, "2026-12-14T23:00"))
        assertTrue(quiet(night, "2026-12-15T00:30"))
        assertTrue(quiet(night, "2026-12-15T06:59:59"))
        assertFalse(quiet(night, "2026-12-15T07:00"))
        assertFalse(quiet(night, "2026-12-15T12:00"))
        assertEquals(ms("2026-12-14T23:00"), next(night, "2026-12-14T22:00"))
        assertEquals(ms("2026-12-15T07:00"), next(night, "2026-12-14T23:00"))
        assertEquals(ms("2026-12-15T07:00"), next(night, "2026-12-15T06:00"))
        assertEquals(ms("2026-12-15T23:00"), next(night, "2026-12-15T07:00"))
        assertEquals(
            QuietState(true, ms("2026-12-15T07:00")),
            QuietHoursPolicy.state(night, ms("2026-12-14T23:30"), rome),
        )
    }

    @Test
    fun `notturna i giorni sono quelli dell'inizio`() {
        val friday = QuietHours(true, 1380, 420, 1 shl 4) // solo venerdì
        assertFalse(quiet(friday, "2026-12-18T22:59"))
        assertTrue(quiet(friday, "2026-12-18T23:30"))
        assertTrue(quiet(friday, "2026-12-19T06:30")) // sabato mattina: iniziata venerdì
        assertFalse(quiet(friday, "2026-12-19T07:00"))
        assertFalse(quiet(friday, "2026-12-19T23:30")) // sabato sera non scelto
        assertFalse(quiet(friday, "2026-12-20T06:30"))
        assertFalse(quiet(friday, "2026-12-18T06:30")) // venerdì mattina: inizio giovedì
        assertEquals(ms("2026-12-18T23:00"), next(friday, "2026-12-18T22:00"))
        assertEquals(ms("2026-12-19T07:00"), next(friday, "2026-12-19T06:00"))
        // Prossima occorrenza la settimana dopo, dentro la finestra dei candidati.
        assertEquals(ms("2026-12-25T23:00"), next(friday, "2026-12-19T07:00"))
    }

    @Test
    fun `fascia diurna giorni feriali e prossima settimana`() {
        val work = QuietHours(true, 9 * 60, 17 * 60, 0b0011111) // lun–ven
        assertFalse(quiet(work, "2026-12-14T08:59:59"))
        assertTrue(quiet(work, "2026-12-14T09:00"))
        assertTrue(quiet(work, "2026-12-14T16:59:59"))
        assertFalse(quiet(work, "2026-12-14T17:00"))
        assertFalse(quiet(work, "2026-12-19T10:00")) // sabato
        assertEquals(ms("2026-12-14T17:00"), next(work, "2026-12-14T09:00"))
        assertEquals(ms("2026-12-21T09:00"), next(work, "2026-12-18T17:00")) // lunedì dopo
    }

    @Test
    fun `fine a mezzanotte e inizio a mezzanotte`() {
        val toMidnight = QuietHours(true, 1380, 0, 127)
        assertTrue(quiet(toMidnight, "2026-12-14T23:30"))
        assertFalse(quiet(toMidnight, "2026-12-15T00:00"))
        assertEquals(ms("2026-12-15T00:00"), next(toMidnight, "2026-12-14T23:30"))

        val mondayEarly = QuietHours(true, 0, 420, 1) // lunedì 00:00–07:00, diurna
        assertTrue(quiet(mondayEarly, "2026-12-14T00:00"))
        assertFalse(quiet(mondayEarly, "2026-12-13T23:30")) // domenica sera
        assertFalse(quiet(mondayEarly, "2026-12-15T00:30")) // martedì mattina
    }

    @Test
    fun `confine anno e bisestile`() {
        // 2026-12-31 giovedì, 2027-01-01 venerdì.
        val thursday = QuietHours(true, 1380, 420, 1 shl 3)
        assertTrue(quiet(thursday, "2026-12-31T23:30"))
        assertTrue(quiet(thursday, "2027-01-01T06:30"))
        assertFalse(quiet(thursday, "2027-01-01T23:30"))
        assertEquals(ms("2027-01-01T07:00"), next(thursday, "2026-12-31T23:30"))
        assertEquals(ms("2027-01-01T07:00"), next(night, "2026-12-31T23:30"))
        // 2028-02-28 lunedì, 29 martedì (bisestile).
        val monday = QuietHours(true, 1380, 420, 1)
        assertTrue(quiet(monday, "2028-02-28T23:30"))
        assertTrue(quiet(monday, "2028-02-29T06:30"))
        assertEquals(ms("2028-02-29T07:00"), next(monday, "2028-02-28T23:30"))
    }

    @Test
    fun `ora legale primavera Roma notte piu corta`() {
        // 2026-03-29 domenica: 02:00 CET → 03:00 CEST (01:00Z).
        assertTrue(quiet(night, "2026-03-28T23:30"))
        assertTrue(quiet(night, "2026-03-29T06:30"))
        assertFalse(quiet(night, "2026-03-29T07:00"))
        assertEquals(utc("2026-03-29T05:00:00Z"), next(night, "2026-03-28T23:30"))
    }

    @Test
    fun `confine nel buco dell'ora legale cade sul salto`() {
        val sunday = 1 shl 6
        val startsInGap = QuietHours(true, 150, 420, sunday) // dom 02:30–07:00
        assertFalse(QuietHoursPolicy.isQuiet(startsInGap, utc("2026-03-29T00:59:59Z"), rome))
        // Alle 03:00 CEST (01:00Z) l'ora locale è già oltre le 02:30: silenzio da lì.
        assertTrue(QuietHoursPolicy.isQuiet(startsInGap, utc("2026-03-29T01:00:00Z"), rome))
        assertEquals(
            utc("2026-03-29T01:00:00Z"),
            QuietHoursPolicy.nextTransitionMs(startsInGap, utc("2026-03-29T00:00:00Z"), rome),
        )

        val endsInGap = QuietHours(true, 30, 150, sunday) // dom 00:30–02:30
        assertTrue(QuietHoursPolicy.isQuiet(endsInGap, utc("2026-03-29T00:30:00Z"), rome))
        assertFalse(QuietHoursPolicy.isQuiet(endsInGap, utc("2026-03-29T01:00:00Z"), rome))
        assertEquals(
            utc("2026-03-29T01:00:00Z"),
            QuietHoursPolicy.nextTransitionMs(endsInGap, utc("2026-03-29T00:30:00Z"), rome),
        )

        // Fascia tutta nel buco: quella domenica non esiste, prossima la settimana dopo.
        val onlyGap = QuietHours(true, 120, 150, sunday) // dom 02:00–02:30
        assertFalse(QuietHoursPolicy.isQuiet(onlyGap, utc("2026-03-29T00:59:59Z"), rome))
        assertFalse(QuietHoursPolicy.isQuiet(onlyGap, utc("2026-03-29T01:00:00Z"), rome))
        assertEquals(ms("2026-04-05T02:00"), next(onlyGap, "2026-03-28T12:00"))
    }

    @Test
    fun `ora ripetuta autunno Roma entrambe le passate`() {
        // 2026-10-25 domenica: 03:00 CEST → 02:00 CET (01:00Z); 02:xx due volte.
        assertTrue(quiet(night, "2026-10-24T23:30"))
        assertEquals(utc("2026-10-25T06:00:00Z"), next(night, "2026-10-24T23:30")) // 07:00 CET

        val sunday = 1 shl 6
        val startsRepeated = QuietHours(true, 150, 420, sunday) // dom 02:30–07:00
        assertFalse(QuietHoursPolicy.isQuiet(startsRepeated, utc("2026-10-25T00:29:59Z"), rome)) // 02:29 CEST
        assertTrue(QuietHoursPolicy.isQuiet(startsRepeated, utc("2026-10-25T00:30:00Z"), rome)) // 02:30 CEST
        assertFalse(QuietHoursPolicy.isQuiet(startsRepeated, utc("2026-10-25T01:00:00Z"), rome)) // 02:00 CET
        assertTrue(QuietHoursPolicy.isQuiet(startsRepeated, utc("2026-10-25T01:30:00Z"), rome)) // 02:30 CET
        assertEquals(
            utc("2026-10-25T00:30:00Z"),
            QuietHoursPolicy.nextTransitionMs(startsRepeated, utc("2026-10-25T00:00:00Z"), rome),
        )
        // Uscita al salto indietro, rientro alla seconda passata delle 02:30.
        assertEquals(
            utc("2026-10-25T01:00:00Z"),
            QuietHoursPolicy.nextTransitionMs(startsRepeated, utc("2026-10-25T00:45:00Z"), rome),
        )
        assertEquals(
            utc("2026-10-25T01:30:00Z"),
            QuietHoursPolicy.nextTransitionMs(startsRepeated, utc("2026-10-25T01:15:00Z"), rome),
        )

        // Rientro nella fascia al salto indietro senza toccare un confine.
        val reenter = QuietHours(true, 90, 150, sunday) // dom 01:30–02:30
        assertTrue(QuietHoursPolicy.isQuiet(reenter, utc("2026-10-25T00:15:00Z"), rome)) // 02:15 CEST
        assertFalse(QuietHoursPolicy.isQuiet(reenter, utc("2026-10-25T00:45:00Z"), rome)) // 02:45 CEST
        assertTrue(QuietHoursPolicy.isQuiet(reenter, utc("2026-10-25T01:00:00Z"), rome)) // 02:00 CET
        assertFalse(QuietHoursPolicy.isQuiet(reenter, utc("2026-10-25T01:30:00Z"), rome)) // 02:30 CET
        assertEquals(
            utc("2026-10-25T01:00:00Z"),
            QuietHoursPolicy.nextTransitionMs(reenter, utc("2026-10-25T00:45:00Z"), rome),
        )
    }

    @Test
    fun `altri fusi Tokyo New York Auckland`() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        assertTrue(quiet(night, "2026-12-14T23:30", tokyo))
        assertEquals(ms("2026-12-15T07:00", tokyo), next(night, "2026-12-14T23:30", tokyo))

        // New York 2026-03-08 domenica: 02:00 EST → 03:00 EDT (07:00Z), confine nel buco.
        val newYork = ZoneId.of("America/New_York")
        val sundayGap = QuietHours(true, 150, 420, 1 shl 6)
        assertFalse(QuietHoursPolicy.isQuiet(sundayGap, utc("2026-03-08T06:59:59Z"), newYork))
        assertTrue(QuietHoursPolicy.isQuiet(sundayGap, utc("2026-03-08T07:00:00Z"), newYork))
        assertEquals(
            utc("2026-03-08T07:00:00Z"),
            QuietHoursPolicy.nextTransitionMs(sundayGap, utc("2026-03-08T06:00:00Z"), newYork),
        )

        // Auckland 2026-04-05 domenica: 03:00 NZDT → 02:00 NZST (2026-04-04T14:00Z), ora ripetuta.
        val auckland = ZoneId.of("Pacific/Auckland")
        assertTrue(QuietHoursPolicy.isQuiet(sundayGap, utc("2026-04-04T13:30:00Z"), auckland)) // 02:30 NZDT
        assertFalse(QuietHoursPolicy.isQuiet(sundayGap, utc("2026-04-04T14:00:00Z"), auckland)) // 02:00 NZST
        assertTrue(QuietHoursPolicy.isQuiet(sundayGap, utc("2026-04-04T14:30:00Z"), auckland)) // 02:30 NZST
        assertEquals(
            utc("2026-04-04T14:00:00Z"),
            QuietHoursPolicy.nextTransitionMs(sundayGap, utc("2026-04-04T13:45:00Z"), auckland),
        )
    }

    @Test
    fun `riga QUIET solo ai flip osservati primo controllo senza riga`() {
        // Primo controllo dell'istanza (previousQuiet null): inizializza soltanto, in
        // fascia niente START duplicato al riavvio, fuori niente END spurio.
        assertNull(QuietHoursPolicy.transitionLogDetail(null, quiet = true))
        assertNull(QuietHoursPolicy.transitionLogDetail(null, quiet = false))
        // Flip osservati dal controllo.
        assertEquals("START", QuietHoursPolicy.transitionLogDetail(false, quiet = true))
        assertEquals("END", QuietHoursPolicy.transitionLogDetail(true, quiet = false))
        // Nessun cambio: nessuna riga.
        assertNull(QuietHoursPolicy.transitionLogDetail(true, quiet = true))
        assertNull(QuietHoursPolicy.transitionLogDetail(false, quiet = false))
    }

    @Test
    fun `allarme consumato e orologio indietro riprogramma la stessa transizione`() {
        val end = ms("2026-12-15T07:00")
        // Stesso istante già programmato: niente da fare; istante diverso o nessuno: sì.
        assertFalse(QuietHoursPolicy.shouldProgramAlarm(end, end))
        assertFalse(QuietHoursPolicy.shouldProgramAlarm(null, null))
        assertTrue(QuietHoursPolicy.shouldProgramAlarm(end, ms("2026-12-15T23:00")))
        assertTrue(QuietHoursPolicy.shouldProgramAlarm(end, null))
        assertTrue(QuietHoursPolicy.shouldProgramAlarm(null, end))
        // Sequenza del bug: allarme alle 07:00 consegnato (consumato, stato azzerato a
        // sconosciuto alla ricezione), orologio tornato indietro prima delle 07:00, il
        // controllo da TIME_CHANGED ricalcola la stessa transizione e deve riprogrammarla.
        var programmed: Long? = end
        programmed = QuietHoursPolicy.ALARM_UNKNOWN_MS
        assertTrue(QuietHoursPolicy.shouldProgramAlarm(programmed, end))
        // Stato sconosciuto con fascia spenta: va comunque cancellato un eventuale allarme.
        assertTrue(QuietHoursPolicy.shouldProgramAlarm(QuietHoursPolicy.ALARM_UNKNOWN_MS, null))
    }

    @Test
    fun `etichette italiane orari e giorni`() {
        assertEquals("23:00", QuietHoursPolicy.formatMinute(1380))
        assertEquals("07:00", QuietHoursPolicy.formatMinute(420))
        assertEquals("00:05", QuietHoursPolicy.formatMinute(5))
        assertEquals("09:30", QuietHoursPolicy.formatMinute(570))

        assertEquals("tutti i giorni", QuietHoursPolicy.daysLabel(127))
        assertEquals("nessun giorno", QuietHoursPolicy.daysLabel(0))
        assertEquals("lun–ven", QuietHoursPolicy.daysLabel(0b0011111))
        assertEquals("sab e dom", QuietHoursPolicy.daysLabel(0b1100000))
        assertEquals("lun, mer e ven", QuietHoursPolicy.daysLabel(0b0010101))
        assertEquals("lun–mer e ven", QuietHoursPolicy.daysLabel(0b0010111))
        assertEquals("lun e dom", QuietHoursPolicy.daysLabel(0b1000001))
        assertEquals("ven", QuietHoursPolicy.daysLabel(1 shl 4))

        assertEquals("23:00–07:00 · tutti i giorni", QuietHoursPolicy.summary(night))
        assertEquals(
            "22:30–06:15 · lun–ven",
            QuietHoursPolicy.summary(QuietHours(true, 1350, 375, 0b0011111)),
        )
    }

    @Test
    fun `ore di silenzio per dispositivo - ignorate solo dove scelto`() {
        assertTrue(QuietHoursPolicy.appliesTo(quiet = true, ignoreQuietHours = false))
        assertFalse(QuietHoursPolicy.appliesTo(quiet = true, ignoreQuietHours = true))
        assertFalse(QuietHoursPolicy.appliesTo(quiet = false, ignoreQuietHours = false))
        assertFalse(QuietHoursPolicy.appliesTo(quiet = false, ignoreQuietHours = true))
    }
}
