package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Formato AMDEV1 dei profili per dispositivo (Piano N° 10), nel file alwaysmu_devices. */
class DeviceProfileCodecTest {

    private val ytm = "com.google.android.apps.youtube.music"
    private val spotify = "com.spotify.music"

    private val example = listOf(
        "AMDEV1",
        "W||1|-|-|-|-|USB-C to 3.5mm Headphone Jack Adapter",
        "C||1|-|-|-|15|",
        "S||1|$ytm|20|0|-|",
        "B|12:34|1|$ytm|30|0|-|WH-1000XM4",
        "B|AB:CD|0|$spotify|80|1|5|Autoradio VW",
    ).joinToString("\n")

    private fun b(name: String, addr: String = "") = DeviceKey(DeviceKind.BLUETOOTH, name, addr)

    @Test
    fun `null vuoto intestazione sbagliata o troppo lungo - nessun profilo`() {
        assertTrue(DeviceProfileCodec.parse(null).isEmpty())
        assertTrue(DeviceProfileCodec.parse("").isEmpty())
        assertTrue(DeviceProfileCodec.parse("AMDEV2\nB|12:34|1|-|-|-|-|X").isEmpty())
        assertTrue(DeviceProfileCodec.parse("B|12:34|1|-|-|-|-|X").isEmpty())
        val long = "AMDEV1\n" + "B||1|-|-|-|-|" + "x".repeat(DeviceProfileCodec.MAX_RAW_CHARS)
        assertTrue(long.length > 4_000)
        assertTrue(DeviceProfileCodec.parse(long).isEmpty())
    }

    @Test
    fun `esempio del piano - andata e ritorno identica`() {
        val book = DeviceProfileCodec.parse(example)
        assertEquals(5, book.size)
        assertEquals(DeviceKey(DeviceKind.WIRED, "USB-C to 3.5mm Headphone Jack Adapter", ""), book[0].key)
        assertEquals(DeviceProfile(DeviceKey.CAR, graceSec = 15), book[1])
        assertEquals(DeviceProfile(DeviceKey.SPEAKER, appKey = ytm, volumePercent = 20, enforceVolume = false), book[2])
        assertEquals(DeviceProfile(b("WH-1000XM4", "12:34"), true, ytm, 30, false, null), book[3])
        assertEquals(DeviceProfile(b("Autoradio VW", "AB:CD"), false, spotify, 80, true, 5), book[4])
        assertEquals(example, DeviceProfileCodec.write(book))
    }

    @Test
    fun `righe non valide scartate da sole`() {
        val bad = listOf(
            "Z||1|-|-|-|-|X", // kind sconosciuto
            "B|ZZ:ZZ|1|-|-|-|-|X", // addr non esadecimale
            "W|12:34|1|-|-|-|-|X", // addr su cablato
            "B|12:34|2|-|-|-|-|X", // en non 0/1
            "B|12:34|1|non valida|-|-|-|X", // app non valida
            "B|12:34|1|-|101|-|-|X", // volume oltre 100
            "B|12:34|1|-|-|-|31|X", // attesa oltre 30
            "B|12:34|1|-|-|x|-|X", // enforce non - 0 1
            "B|12:34|1|-|-|-|-", // meno di 8 campi
            "C||1|-|-|-|-|Auto", // nome sulla modalità auto
            "S||1|-|-|-|-|Telefono", // nome sull'altoparlante
            "BB|12:34|1|-|-|-|-|X", // kind di due caratteri
            "B|12:34|1|-|+5|-|-|X", // volume con segno
        )
        for (line in bad) {
            val raw = "AMDEV1\n$line\nB|AB:CD|1|-|-|-|-|Buona"
            val book = DeviceProfileCodec.parse(raw)
            assertEquals(line, listOf(b("Buona", "AB:CD")), book.map { it.key })
        }
    }

    @Test
    fun `nome con barra verticale intatto`() {
        val raw = "AMDEV1\nB|AB:CD|1|-|-|-|-|Cassa | soggiorno|2"
        val book = DeviceProfileCodec.parse(raw)
        assertEquals("Cassa | soggiorno|2", book.single().key.name)
        assertEquals(raw, DeviceProfileCodec.write(book))
    }

    @Test
    fun `write senza caratteri di controllo e una riga per dispositivo`() {
        val p = DeviceProfile(b("A\nB\tC\u0000D\uFFFFE", "AB:CD"))
        val raw = DeviceProfileCodec.write(listOf(p))
        val lines = raw.split('\n')
        assertEquals(2, lines.size)
        assertFalse(raw.drop(7).any { it.isISOControl() || it == '\uFFFF' || it == '\uFFFE' })
        assertEquals("A B C D E", DeviceProfileCodec.parse(raw).single().key.name)
    }

    @Test
    fun `write normalizza addr e nome dove non servono`() {
        val raw = DeviceProfileCodec.write(
            listOf(
                DeviceProfile(DeviceKey(DeviceKind.WIRED, "Cuffie", "AB:CD")),
                DeviceProfile(DeviceKey(DeviceKind.CAR, "Auto", "AB:CD")),
                DeviceProfile(DeviceKey(DeviceKind.SPEAKER, "Telefono", ""), volumePercent = 150),
            )
        )
        assertEquals("AMDEV1\nW||1|-|-|-|-|Cuffie\nC||1|-|-|-|-|\nS||1|-|100|-|-|", raw)
    }

    @Test
    fun `oltre 20 righe si tengono le ultime 20`() {
        val raw = "AMDEV1\n" + (1..25).joinToString("\n") { "B|00:%02d|1|-|-|-|-|D$it".format(it) }
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(20, book.size)
        assertEquals("D6", book.first().key.name)
        assertEquals("D25", book.last().key.name)
    }

    @Test
    fun `chiave doppia - un profilo, l'ultimo, nella posizione dell'ultimo`() {
        val raw = listOf(
            "AMDEV1",
            "B|AB:CD|1|-|10|-|-|Cassa",
            "W||1|-|-|-|-|Cuffie",
            "B|AB:CD|0|-|90|-|-|Cassa",
        ).joinToString("\n")
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(2, book.size)
        assertEquals(DeviceKind.WIRED, book[0].key.kind)
        assertEquals(DeviceProfile(b("Cassa", "AB:CD"), enabled = false, volumePercent = 90), book[1])
    }

    @Test
    fun `righe vuote ignorate`() {
        val book = DeviceProfileCodec.parse("AMDEV1\n\nB|AB:CD|1|-|-|-|-|X\n\n")
        assertEquals(1, book.size)
    }
}
