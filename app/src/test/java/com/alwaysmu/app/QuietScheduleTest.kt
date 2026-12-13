package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Elenco di fasce delle ore di silenzio (Piano N° 16): policy, codec e conversione. */
class QuietScheduleTest {

    private val rome = ZoneId.of("Europe/Rome")

    /** Lunedì 5 gennaio 2026 (fuori dall'ora legale). */
    private val monday = LocalDate.of(2026, 1, 5)

    private fun at(date: LocalDate, h: Int, m: Int = 0): Long =
        ZonedDateTime.of(date.year, date.monthValue, date.dayOfMonth, h, m, 0, 0, rome)
            .toInstant().toEpochMilli()

    private fun day(dow: DayOfWeek): LocalDate = monday.plusDays((dow.value - 1).toLong())

    private fun schedule(vararg w: QuietWindow) = QuietSchedule(enabled = true, windows = w.toList())

    @Test
    fun `notturna 23-07, alle 06 59 silenzio e alle 07 00 no`() {
        assertEquals(DayOfWeek.MONDAY, monday.dayOfWeek)
        val s = schedule(QuietWindow(23 * 60, 7 * 60, QuietHoursPolicy.ALL_DAYS))
        val tue = day(DayOfWeek.TUESDAY)
        assertTrue(QuietHoursPolicy.isQuiet(s, at(tue, 6, 59), rome))
        assertFalse(QuietHoursPolicy.isQuiet(s, at(tue, 7, 0), rome))
        assertFalse(QuietHoursPolicy.isQuiet(s, at(tue, 22, 59), rome))
        assertTrue(QuietHoursPolicy.isQuiet(s, at(tue, 23, 0), rome))
        assertEquals(at(tue, 7, 0), QuietHoursPolicy.quietUntilMs(s, at(tue, 6, 59), rome))
    }

    @Test
    fun `giorni feriali e festivi con i giorni del giorno di inizio`() {
        val weekdays = QuietWindow(23 * 60, 7 * 60, 0b0011111) // lun–ven
        val weekend = QuietWindow(0, 9 * 60, 0b1100000) // sab e dom
        val s = schedule(weekdays, weekend)
        // Venerdì sera e sabato mattina: fascia iniziata di venerdì.
        assertTrue(QuietHoursPolicy.isQuiet(s, at(day(DayOfWeek.FRIDAY), 23, 30), rome))
        assertTrue(QuietHoursPolicy.isQuiet(s, at(day(DayOfWeek.SATURDAY), 6, 0), rome))
        // Sabato 08:00 vale la fascia del fine settimana, sabato sera nessuna.
        assertTrue(QuietHoursPolicy.isQuiet(s, at(day(DayOfWeek.SATURDAY), 8, 0), rome))
        assertFalse(QuietHoursPolicy.isQuiet(s, at(day(DayOfWeek.SATURDAY), 23, 30), rome))
        // Lunedì 06:00: la notte inizia di domenica (non feriale), la fascia festiva è di lunedì no.
        assertFalse(QuietHoursPolicy.isQuiet(s, at(monday.plusDays(7), 6, 0), rome))
        // Sabato 06:00: le due fasce si toccano, il silenzio finisce alle 09:00.
        assertEquals(
            at(day(DayOfWeek.SATURDAY), 9, 0),
            QuietHoursPolicy.quietUntilMs(s, at(day(DayOfWeek.SATURDAY), 6, 0), rome),
        )
    }

    @Test
    fun `fasce sovrapposte unite per la fine e per il prossimo cambio`() {
        val s = schedule(
            QuietWindow(22 * 60, 1 * 60, QuietHoursPolicy.ALL_DAYS),
            QuietWindow(0, 7 * 60, QuietHoursPolicy.ALL_DAYS),
        )
        val tue = day(DayOfWeek.TUESDAY)
        val wed = day(DayOfWeek.WEDNESDAY)
        assertEquals(at(wed, 7, 0), QuietHoursPolicy.quietUntilMs(s, at(tue, 23, 0), rome))
        assertEquals(at(wed, 7, 0), QuietHoursPolicy.nextTransitionMs(s, at(tue, 23, 0), rome))
        assertNull(QuietHoursPolicy.quietUntilMs(s, at(tue, 12, 0), rome))
        assertEquals(at(tue, 22, 0), QuietHoursPolicy.nextTransitionMs(s, at(tue, 12, 0), rome))
    }

    @Test
    fun `ora legale, la fine nel salto cade sull'istante del salto`() {
        // 29 marzo 2026: alle 02:00 le lancette vanno alle 03:00.
        val dst = LocalDate.of(2026, 3, 29)
        val s = schedule(QuietWindow(1 * 60, 2 * 60 + 30, QuietHoursPolicy.ALL_DAYS))
        assertTrue(QuietHoursPolicy.isQuiet(s, at(dst, 1, 30), rome))
        val jump = ZonedDateTime.of(2026, 3, 29, 3, 0, 0, 0, rome).toInstant().toEpochMilli()
        assertEquals(jump, QuietHoursPolicy.quietUntilMs(s, at(dst, 1, 30), rome))
        assertFalse(QuietHoursPolicy.isQuiet(s, jump, rome))
    }

    @Test
    fun `spento, vuoto o troppe fasce non sono mai silenzio`() {
        val w = QuietWindow(0, 23 * 60, QuietHoursPolicy.ALL_DAYS)
        val now = at(monday, 12, 0)
        assertFalse(QuietHoursPolicy.isQuiet(QuietSchedule(false, listOf(w)), now, rome))
        val empty = QuietSchedule(true, emptyList())
        assertFalse(QuietHoursPolicy.isQuiet(empty, now, rome))
        assertNull(QuietHoursPolicy.nextTransitionMs(empty, now, rome))
        assertTrue(QuietHoursPolicy.isValid(QuietSchedule(true, List(6) { w })))
        val seven = QuietSchedule(true, List(7) { w })
        assertFalse(QuietHoursPolicy.isValid(seven))
        assertFalse(QuietHoursPolicy.isQuiet(seven, now, rome))
        assertFalse(QuietHoursPolicy.isValid(QuietSchedule(true, listOf(QuietWindow(60, 60, 1)))))
    }

    @Test
    fun `una fascia sola si comporta come la fascia singola di prima`() {
        val legacy = QuietHours(true, 23 * 60, 7 * 60, 0b0011111)
        val s = QuietHoursPolicy.fromLegacy(legacy)
        var t = at(monday, 0, 0)
        repeat(7 * 24 * 4) {
            assertEquals(
                QuietHoursPolicy.isQuiet(legacy, t, rome), QuietHoursPolicy.isQuiet(s, t, rome),
            )
            assertEquals(
                QuietHoursPolicy.nextTransitionMs(legacy, t, rome),
                QuietHoursPolicy.nextTransitionMs(s, t, rome),
            )
            t += 15 * 60_000L
        }
    }

    @Test
    fun `conversione dalla fascia singola salvata`() {
        assertEquals(
            QuietSchedule(true, listOf(QuietWindow(22 * 60, 6 * 60, 0b1100000))),
            QuietHoursPolicy.fromLegacy(QuietHours(true, 22 * 60, 6 * 60, 0b1100000)),
        )
        // Mai configurata: fascia predefinita 23:00–07:00 tutti i giorni, spenta.
        assertEquals(
            QuietSchedule(false, listOf(QuietWindow(23 * 60, 7 * 60, QuietHoursPolicy.ALL_DAYS))),
            QuietHoursPolicy.fromLegacy(QuietHours()),
        )
    }

    @Test
    fun `codec andata e ritorno`() {
        val windows = listOf(
            QuietWindow(23 * 60, 7 * 60, QuietHoursPolicy.ALL_DAYS),
            QuietWindow(13 * 60, 15 * 60, 0b0011111),
        )
        val raw = QuietScheduleCodec.write(windows)
        assertEquals("AMQH1\n1380;420;127\n780;900;31", raw)
        assertEquals(windows, QuietScheduleCodec.read(raw))
        assertEquals(emptyList<QuietWindow>(), QuietScheduleCodec.read(QuietScheduleCodec.write(emptyList())))
    }

    @Test
    fun `codec scarta righe invalide e intestazioni sconosciute`() {
        assertNull(QuietScheduleCodec.read(null))
        assertNull(QuietScheduleCodec.read(""))
        assertNull(QuietScheduleCodec.read("AMQH9\n1380;420;127"))
        assertEquals(
            listOf(QuietWindow(1380, 420, 127)),
            QuietScheduleCodec.read("AMQH1\n1380;420;127\nx;1;2\n60;60;1\n10;20;0\n10;20;128\n1;2"),
        )
        val many = "AMQH1\n" + (1..8).joinToString("\n") { "$it;${it + 100};127" }
        assertEquals(QuietHoursPolicy.MAX_WINDOWS, QuietScheduleCodec.read(many)?.size)
        assertEquals(QuietWindow(1, 101, 127), QuietScheduleCodec.read(many)?.first())
    }

    @Test
    fun `annulla il salvataggio dell'elenco solo se il salvato e ancora quello corrente`() {
        val saved = schedule(QuietWindow(23 * 60, 7 * 60, QuietHoursPolicy.ALL_DAYS))
        assertTrue(SnackbarPolicy.canUndoQuietSchedule(saved, saved))
        assertFalse(SnackbarPolicy.canUndoQuietSchedule(saved.copy(enabled = false), saved))
        assertFalse(SnackbarPolicy.canUndoQuietSchedule(saved.copy(windows = emptyList()), saved))
    }

    @Test
    fun `chiavi vecchie coerenti con quanto scritto lasciano l'elenco com'e`() {
        val a = QuietWindow(23 * 60, 7 * 60, QuietHoursPolicy.ALL_DAYS)
        val b = QuietWindow(13 * 60, 15 * 60, 0b0011111)
        for (windows in listOf(emptyList(), listOf(a), listOf(a, b), listOf(b, a))) {
            // Quello che setQuietSchedule scrive nelle chiavi vecchie riletto dal getter.
            assertEquals(windows, QuietHoursPolicy.reconcile(QuietHoursPolicy.legacyFor(windows), windows))
        }
        assertEquals(listOf(a, b), QuietHoursPolicy.reconcile(null, listOf(a, b)))
    }

    @Test
    fun `elenco vuoto scrive la fascia mai, invalida per le versioni vecchie`() {
        val never = QuietHoursPolicy.legacyFor(emptyList())
        assertEquals(0, never.daysMask)
        assertFalse(QuietHoursPolicy.isValid(never))
        assertFalse(QuietHoursPolicy.isValid(QuietHours(true, never.startMinute, never.endMinute, never.daysMask)))
    }

    @Test
    fun `fascia cambiata da una versione vecchia diventa la prima`() {
        val a = QuietWindow(23 * 60, 7 * 60, QuietHoursPolicy.ALL_DAYS)
        val b = QuietWindow(13 * 60, 15 * 60, 0b0011111)
        val old = QuietWindow(22 * 60, 6 * 60, QuietHoursPolicy.ALL_DAYS)
        assertEquals(listOf(old, b), QuietHoursPolicy.reconcile(old, listOf(a, b)))
        // Elenco vuoto e poi una fascia salvata da una versione vecchia: torna quella.
        assertEquals(listOf(old), QuietHoursPolicy.reconcile(old, emptyList()))
        // Chiavi invalide (corrotte o la fascia «mai»): l'elenco resta.
        assertEquals(listOf(a, b), QuietHoursPolicy.reconcile(QuietWindow(60, 60, 1), listOf(a, b)))
        assertEquals(emptyList<QuietWindow>(), QuietHoursPolicy.reconcile(QuietHoursPolicy.LEGACY_NEVER, emptyList()))
    }
}
