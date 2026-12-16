package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTimingsTest {

    private val car = DeviceKey(DeviceKind.BLUETOOTH, "Auto", "AB:CD")
    private val buds = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "11:22")

    private fun record(raw: String?, key: DeviceKey?, detail: String, ms: Long) =
        DeviceTimings.record(raw, key, detail, ms)

    @Test
    fun `testo assente vecchio o senza intestazione da elenco vuoto`() {
        assertTrue(DeviceTimings.parse(null).isEmpty())
        assertTrue(DeviceTimings.parse("").isEmpty())
        assertTrue(DeviceTimings.parse("AMDEV8\nB|AB:CD|1000|2000|Auto").isEmpty())
        assertTrue(DeviceTimings.parse("AMDT0\nB|AB:CD|1000||Auto").isEmpty())
    }

    @Test
    fun `scrittura e rilettura conservano le misure`() {
        val raw = record(null, car, "SELF", 7_000L)!!
        val raw2 = record(raw, car, "CMD", 9_000L)!!
        val raw3 = record(raw2, car, "SELF", 7_200L)!!
        assertTrue(raw3.startsWith("AMDT1\n"))
        val book = DeviceTimings.parse(raw3)
        assertEquals(1, book.size)
        assertEquals(car, book[0].key)
        assertEquals(listOf(7_000L, 7_200L), book[0].self)
        assertEquals(listOf(9_000L), book[0].cmd)
        assertEquals(book, DeviceTimings.parse(DeviceTimings.write(book)))
    }

    @Test
    fun `solo le ultime 10 misure per tipo`() {
        var raw: String? = null
        for (i in 1..13) raw = record(raw, car, "SELF", i * 1_000L)
        for (i in 1..12) raw = record(raw, car, "CMD", i * 100L)
        val e = DeviceTimings.parse(raw).single()
        assertEquals((4..13).map { it * 1_000L }, e.self)
        assertEquals((3..12).map { it * 100L }, e.cmd)
    }

    @Test
    fun `al massimo 20 dispositivi, via il piu vecchio`() {
        var raw: String? = null
        for (i in 0 until 22) raw = record(raw, DeviceKey(DeviceKind.BLUETOOTH, "D$i", ""), "SELF", 5_000L)
        val book = DeviceTimings.parse(raw)
        assertEquals(20, book.size)
        assertEquals("D2", book.first().key.name)
        assertEquals("D21", book.last().key.name)
    }

    @Test
    fun `righe non valide sono scartate`() {
        val raw = listOf(
            "AMDT1",
            "B|AB:CD|1000,2000|3000|Auto",
            "X|AB:CD|1000||Rotta",
            "B|zz|1000||Rotta",
            "B|11:22|abc||Rotta",
            "B|11:22",
            "",
            "W||5000,-1,999999999||Cavo",
        ).joinToString("\n")
        val book = DeviceTimings.parse(raw)
        assertEquals(2, book.size)
        assertEquals(listOf(1_000L, 2_000L), book[0].self)
        assertEquals(listOf(5_000L), book[1].self)
    }

    @Test
    fun `registra solo SELF e CMD e ignora OTHER UNKNOWN LATE`() {
        for (detail in listOf("OTHER", "UNKNOWN", "LATE", "")) {
            assertNull(detail, record(null, car, detail, 5_000L))
        }
        assertEquals(listOf(5_000L), DeviceTimings.parse(record(null, car, "SELF", 5_000L)).single().self)
        assertEquals(listOf(5_000L), DeviceTimings.parse(record(null, car, "CMD", 5_000L)).single().cmd)
    }

    @Test
    fun `senza dispositivo o con misura fuori scala o altoparlante non registra`() {
        assertNull(record(null, null, "SELF", 5_000L))
        assertNull(record(null, car, "SELF", -1L))
        assertNull(record(null, car, "SELF", FirstNote.MAX_MS + 1))
        assertNull(record(null, DeviceKey.SPEAKER, "SELF", 5_000L))
        assertEquals(1, DeviceTimings.parse(record(null, car, "SELF", FirstNote.MAX_MS)).size)
    }

    @Test
    fun `le misure sono per dispositivo e il nome con barra verticale resta intero`() {
        val odd = DeviceKey(DeviceKind.BLUETOOTH, "A|B", "")
        var raw = record(null, car, "SELF", 7_000L)
        raw = record(raw, buds, "SELF", 3_000L)
        raw = record(raw, odd, "SELF", 4_000L)
        assertEquals(listOf(7_000L), DeviceTimings.samplesFor(raw, car))
        assertEquals(listOf(3_000L), DeviceTimings.samplesFor(raw, buds))
        assertEquals(listOf(4_000L), DeviceTimings.samplesFor(raw, odd))
        assertTrue(DeviceTimings.samplesFor(raw, DeviceKey(DeviceKind.BLUETOOTH, "Altro", "99:99")).isEmpty())
        assertTrue(DeviceTimings.samplesFor(raw, null).isEmpty())
    }

    @Test
    fun `lo stesso apparecchio rinominato trova le sue misure dall'indirizzo`() {
        val raw = record(null, car, "SELF", 7_000L)
        val renamed = DeviceKey(DeviceKind.BLUETOOTH, "Auto nuova", "AB:CD")
        assertEquals(listOf(7_000L), DeviceTimings.samplesFor(raw, renamed))
        val updated = record(raw, renamed, "SELF", 7_100L)
        assertEquals(1, DeviceTimings.parse(updated).size)
        assertEquals(listOf(7_000L, 7_100L), DeviceTimings.samplesFor(updated, car))
    }

    @Test
    fun `remove toglie le misure del dispositivo e solo quelle`() {
        var raw = record(null, car, "SELF", 7_000L)
        raw = record(raw, buds, "SELF", 3_000L)
        val after = DeviceTimings.remove(raw, car)
        assertTrue(DeviceTimings.samplesFor(after, car).isEmpty())
        assertEquals(listOf(3_000L), DeviceTimings.samplesFor(after, buds))
        assertEquals(raw, DeviceTimings.remove(raw, DeviceKey(DeviceKind.BLUETOOTH, "Altro", "99:99")))
        assertNull(DeviceTimings.remove(null, car))
        assertEquals("", DeviceTimings.remove(DeviceTimings.remove(after, buds), buds))
    }

    @Test
    fun `l'attesa imparata dopo 5 connessioni in auto si stabilizza sul ritardo reale`() {
        var raw: String? = null
        for (ms in listOf(6_900L, 7_000L, 7_200L, 6_800L, 7_500L)) raw = record(raw, car, "SELF", ms)
        assertEquals(9_000L, ConnectionTimingPolicy.learnedWindowMs(DeviceTimings.samplesFor(raw, car)))
    }

    @Test
    fun `musica gia in riproduzione alla connessione non registra nessuna misura`() {
        assertEquals(car, DeviceTimings.recordKey(car, musicPlayingAtConnect = false))
        assertNull(DeviceTimings.recordKey(car, musicPlayingAtConnect = true))
        assertNull(DeviceTimings.recordKey(null, musicPlayingAtConnect = false))
        // Senza chiave non si registra, ne SELF ne CMD.
        assertNull(record(null, DeviceTimings.recordKey(car, true), "SELF", 12_000L))
        assertNull(record(null, DeviceTimings.recordKey(car, true), "CMD", 12_000L))
    }

    @Test
    fun `attesa manuale mai per l'altoparlante`() {
        assertEquals(5, DeviceTimings.manualGraceSec(DeviceProfile(car, graceSec = 5)))
        assertNull(DeviceTimings.manualGraceSec(DeviceProfile(car)))
        assertNull(DeviceTimings.manualGraceSec(null))
        assertNull(DeviceTimings.manualGraceSec(DeviceProfile(DeviceKey.SPEAKER, graceSec = 5)))
    }

    @Test
    fun `entryFor trova le misure e null se mancano`() {
        val raw = record(record(null, car, "SELF", 7_000L), car, "CMD", 9_000L)
        val e = DeviceTimings.entryFor(raw, car)!!
        assertEquals(listOf(7_000L), e.self)
        assertEquals(listOf(9_000L), e.cmd)
        assertNull(DeviceTimings.entryFor(raw, buds))
        assertNull(DeviceTimings.entryFor(raw, null))
        assertNull(DeviceTimings.entryFor(null, car))
        assertNull(DeviceTimings.entryFor("", car))
    }

    @Test
    fun `restore rimette le misure dopo dimentica e annulla`() {
        val raw = record(record(null, car, "SELF", 7_000L), buds, "SELF", 3_000L)
        val entry = DeviceTimings.entryFor(raw, car)
        val forgotten = DeviceTimings.remove(raw, car)
        assertEquals(DeviceTimings.parse(raw).toSet(), DeviceTimings.parse(DeviceTimings.restore(forgotten, entry)).toSet())
        // Da testo vuoto, dopo aver dimenticato l'unico dispositivo.
        val single = record(null, car, "SELF", 7_000L)
        val restored = DeviceTimings.restore(DeviceTimings.remove(single, car), DeviceTimings.entryFor(single, car))
        assertEquals(listOf(7_000L), DeviceTimings.samplesFor(restored, car))
    }

    @Test
    fun `restore con valore nullo non cambia nulla`() {
        val raw = record(null, car, "SELF", 7_000L)
        assertEquals(raw, DeviceTimings.restore(raw, null))
        assertNull(DeviceTimings.restore(null, null))
    }

    @Test
    fun `restore non sovrascrive misure nuove arrivate nel frattempo`() {
        val raw = record(null, car, "SELF", 7_000L)
        val entry = DeviceTimings.entryFor(raw, car)
        val newer = record(DeviceTimings.remove(raw, car), car, "SELF", 4_000L)
        assertEquals(newer, DeviceTimings.restore(newer, entry))
        assertEquals(listOf(4_000L), DeviceTimings.samplesFor(DeviceTimings.restore(newer, entry), car))
        // Dispositivo gia presente con lo stesso nome (stessa entry): invariato.
        assertEquals(raw, DeviceTimings.restore(raw, entry))
    }
}
