package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Formati AMDEV1/AMDEV2/AMDEV3/AMDEV4/AMDEV5/AMDEV6/AMDEV7 dei profili per dispositivo (Piano N° 10, 11, 24, 25, 29, 30 e 43), nel file alwaysmu_devices. */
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
    private fun w2() = DeviceKey(DeviceKind.WIRED, "USB-C", "")

    @Test
    fun `null vuoto intestazione sbagliata o troppo lungo - nessun profilo`() {
        assertTrue(DeviceProfileCodec.parse(null).isEmpty())
        assertTrue(DeviceProfileCodec.parse("").isEmpty())
        assertTrue(DeviceProfileCodec.parse("AMDEV8\nB|12:34|1|-|-|-|-|-|1|50|1|1|1|X").isEmpty())
        assertTrue(DeviceProfileCodec.parse("AMDEV4").isEmpty())
        assertTrue(DeviceProfileCodec.parse("AMDEV2").isEmpty())
        assertTrue(DeviceProfileCodec.parse("AMDEV3").isEmpty())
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
        // AMDEV1: «apri l'app prima» non c'è, vale come le generali (null) per tutti;
        // «chiedi alla connessione» non c'è, è spento per tutti.
        assertTrue(book.all { it.openAppFirst == null })
        assertTrue(book.all { !it.askOnConnect })
        // AMDEV1: nessun tetto al volume (Piano N° 29).
        assertTrue(book.all { it.maxVolumePercent == null })
    }

    @Test
    fun `AMDEV2 - open 1 0 e trattino per B C S W, nome con barra verticale, andata e ritorno identica`() {
        val raw = listOf(
            "AMDEV2",
            "B|AB:CD|1|-|-|-|-|1|Cassa | soggiorno|2",
            "C||1|-|-|-|15|0|",
            "S||1|$ytm|20|0|-|1|",
            "W||1|-|-|-|-|-|USB-C",
        ).joinToString("\n")
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(listOf(true, false, true, null), book.map { it.openAppFirst })
        // AMDEV2: «chiedi alla connessione» non c'è, è spento per tutti.
        assertTrue(book.all { !it.askOnConnect })
        assertEquals("Cassa | soggiorno|2", book[0].key.name)
        assertEquals(DeviceProfile(DeviceKey.CAR, graceSec = 15, openAppFirst = false), book[1])
        assertEquals(
            DeviceProfile(DeviceKey.SPEAKER, appKey = ytm, volumePercent = 20, enforceVolume = false, openAppFirst = true),
            book[2],
        )
        assertEquals(raw, DeviceProfileCodec.write(book))
    }

    @Test
    fun `write mista - una scelta impostata scrive AMDEV2, gli altri trattino`() {
        val book = listOf(
            DeviceProfile(b("Cuffie", "12:34")),
            DeviceProfile(DeviceKey.SPEAKER, volumePercent = 20),
            DeviceProfile(b("Autoradio", "AB:CD"), openAppFirst = false),
        )
        assertEquals(
            "AMDEV2\nB|12:34|1|-|-|-|-|-|Cuffie\nS||1|-|20|-|-|-|\nB|AB:CD|1|-|-|-|-|0|Autoradio",
            DeviceProfileCodec.write(book),
        )
    }

    @Test
    fun `write senza scelte open - AMDEV1 byte identico, anche rimuovendo l'unica scelta`() {
        val book = listOf(DeviceProfile(b("Autoradio", "AB:CD"), openAppFirst = true), DeviceProfile(w2()))
        assertTrue(DeviceProfileCodec.write(book).startsWith("AMDEV2\n"))
        val cleared = book.map { it.copy(openAppFirst = null) }
        assertEquals("AMDEV1\nB|AB:CD|1|-|-|-|-|Autoradio\nW||1|-|-|-|-|USB-C", DeviceProfileCodec.write(cleared))
        assertEquals("AMDEV1", DeviceProfileCodec.write(emptyList()))
    }

    @Test
    fun `AMDEV2 - open non valido o meno di 9 campi, riga scartata da sola`() {
        for (bad in listOf(
            "B|12:34|1|-|-|-|-|x|Cattiva",
            "B|12:34|1|-|-|-|-|2|Cattiva",
            "B|12:34|1|-|-|-|-|Cattiva", // 8 campi: manca open
            "B|12:34|1|-|-|-|-|", // 8 campi, nome vuoto
        )) {
            val book = DeviceProfileCodec.parse("AMDEV2\n$bad\nB|AB:CD|1|-|-|-|-|1|Buona")
            assertEquals(bad, listOf(b("Buona", "AB:CD")), book.map { it.key })
            assertEquals(bad, true, book.single().openAppFirst)
        }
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
    @Test
    fun `AMDEV3 - ask 1 e 0 per B C S W, nome con barra verticale, andata e ritorno identica`() {
        val raw = listOf(
            "AMDEV3",
            "B|AB:CD|1|-|-|-|-|1|1|Cassa | soggiorno|2",
            "C||1|-|-|-|15|0|1|",
            "S||1|$ytm|20|0|-|1|0|",
            "W||1|-|-|-|-|-|0|USB-C",
        ).joinToString("\n")
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(listOf(true, true, false, false), book.map { it.askOnConnect })
        assertEquals(listOf(true, false, true, null), book.map { it.openAppFirst })
        assertEquals("Cassa | soggiorno|2", book[0].key.name)
        assertEquals(DeviceProfile(DeviceKey.CAR, graceSec = 15, openAppFirst = false, askOnConnect = true), book[1])
        assertEquals(raw, DeviceProfileCodec.write(book))
    }

    @Test
    fun `write mista - un ask acceso scrive AMDEV3, gli altri ask 0 e open trattino`() {
        val book = listOf(
            DeviceProfile(b("Cuffie", "12:34")),
            DeviceProfile(DeviceKey.SPEAKER, volumePercent = 20),
            DeviceProfile(b("Autoradio", "AB:CD"), askOnConnect = true),
        )
        assertEquals(
            "AMDEV3\nB|12:34|1|-|-|-|-|-|0|Cuffie\nS||1|-|20|-|-|-|0|\nB|AB:CD|1|-|-|-|-|-|1|Autoradio",
            DeviceProfileCodec.write(book),
        )
        assertEquals(book, DeviceProfileCodec.parse(DeviceProfileCodec.write(book)))
    }

    @Test
    fun `write discesa - senza ask AMDEV2 se open, altrimenti AMDEV1 byte identico`() {
        val ask = listOf(
            DeviceProfile(b("Autoradio", "AB:CD"), openAppFirst = true, askOnConnect = true),
            DeviceProfile(w2()),
        )
        assertTrue(DeviceProfileCodec.write(ask).startsWith("AMDEV3\n"))
        // Tolto l'unico ask resta la scelta open: AMDEV2 come prima del Piano N° 25.
        val noAsk = ask.map { it.copy(askOnConnect = false) }
        assertEquals(
            "AMDEV2\nB|AB:CD|1|-|-|-|-|1|Autoradio\nW||1|-|-|-|-|-|USB-C",
            DeviceProfileCodec.write(noAsk),
        )
        // Tolte entrambe: AMDEV1 byte-identico a prima.
        val plain = noAsk.map { it.copy(openAppFirst = null) }
        assertEquals(
            "AMDEV1\nB|AB:CD|1|-|-|-|-|Autoradio\nW||1|-|-|-|-|USB-C",
            DeviceProfileCodec.write(plain),
        )
    }

    @Test
    fun `write altoparlante - ask forzato 0 anche se acceso nel profilo`() {
        val book = listOf(
            DeviceProfile(DeviceKey.SPEAKER, askOnConnect = true),
            DeviceProfile(b("Autoradio", "AB:CD"), askOnConnect = true),
        )
        assertEquals(
            "AMDEV3\nS||1|-|-|-|-|-|0|\nB|AB:CD|1|-|-|-|-|-|1|Autoradio",
            DeviceProfileCodec.write(book),
        )
        assertFalse(DeviceProfileCodec.parse(DeviceProfileCodec.write(book))[0].askOnConnect)
    }

    @Test
    fun `write solo altoparlante ask - AMDEV1 senza open, AMDEV2 con open`() {
        // Il solo altoparlante con ask acceso non fa salire il formato: ask per lui non vale.
        val speakerOnly = listOf(
            DeviceProfile(DeviceKey.SPEAKER, volumePercent = 20, askOnConnect = true),
            DeviceProfile(b("Cuffie", "12:34")),
        )
        assertEquals(
            "AMDEV1\nS||1|-|20|-|-|\nB|12:34|1|-|-|-|-|Cuffie",
            DeviceProfileCodec.write(speakerOnly),
        )
        val withOpen = speakerOnly.map {
            if (it.key.kind == DeviceKind.SPEAKER) it.copy(openAppFirst = true) else it
        }
        assertEquals(
            "AMDEV2\nS||1|-|20|-|-|1|\nB|12:34|1|-|-|-|-|-|Cuffie",
            DeviceProfileCodec.write(withOpen),
        )
        // In lettura l'ask dell'altoparlante risulta spento in entrambi i formati.
        assertFalse(DeviceProfileCodec.parse(DeviceProfileCodec.write(speakerOnly))[0].askOnConnect)
        assertFalse(DeviceProfileCodec.parse(DeviceProfileCodec.write(withOpen))[0].askOnConnect)
    }

    @Test
    fun `parse AMDEV3 altoparlante ask 1 normalizzato spento, riga valida`() {
        val book = DeviceProfileCodec.parse(
            "AMDEV3\nS||1|-|20|-|-|1|1|\nB|AB:CD|1|-|-|-|-|-|1|Autoradio",
        )
        assertEquals(2, book.size)
        assertFalse(book[0].askOnConnect)
        assertEquals(true, book[0].openAppFirst)
        assertTrue(book[1].askOnConnect)
        // Riscrivendo, l'altoparlante torna ask 0 e il formato resta AMDEV3 per l'autoradio.
        assertEquals(
            "AMDEV3\nS||1|-|20|-|-|1|0|\nB|AB:CD|1|-|-|-|-|-|1|Autoradio",
            DeviceProfileCodec.write(book),
        )
    }

    @Test
    fun `AMDEV3 - ask non valido o meno di 10 campi, riga scartata da sola`() {
        for (bad in listOf(
            "B|12:34|1|-|-|-|-|-|-|Cattiva", // ask trattino: solo 0/1
            "B|12:34|1|-|-|-|-|-|2|Cattiva",
            "B|12:34|1|-|-|-|-|-|x|Cattiva",
            "B|12:34|1|-|-|-|-|1|Cattiva", // 9 campi AMDEV2: manca ask
            "B|12:34|1|-|-|-|-|-|1", // 9 campi, nome vuoto
            "C||1|-|-|-|-|-|1|Auto", // nome sulla modalità auto
        )) {
            val book = DeviceProfileCodec.parse("AMDEV3\n$bad\nB|AB:CD|1|-|-|-|-|-|1|Buona")
            assertEquals(bad, listOf(b("Buona", "AB:CD")), book.map { it.key })
            assertTrue(bad, book.single().askOnConnect)
        }
    }

    @Test
    fun `AMDEV3 oltre 20 righe si tengono le ultime 20`() {
        val raw = "AMDEV3\n" + (1..25).joinToString("\n") { "B|00:%02d|1|-|-|-|-|-|1|D$it".format(it) }
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(DeviceProfiles.MAX_DEVICES, book.size)
        assertEquals("D6", book.first().key.name)
        assertEquals("D25", book.last().key.name)
        assertTrue(book.all { it.askOnConnect })
    }

    // ---------- AMDEV4: tetto al volume (Piano N° 29) ----------

    @Test
    fun `AMDEV4 - max trattino 0 e valori per B C S W, nome con barra verticale, andata e ritorno identica`() {
        val raw = listOf(
            "AMDEV4",
            "B|AB:CD|1|-|80|1|-|1|1|50|Cassa | soggiorno|2",
            "C||1|-|-|-|15|0|1|0|",
            "S||1|$ytm|20|0|-|1|0|30|",
            "W||1|-|-|-|-|-|0|-|USB-C",
        ).joinToString("\n")
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(listOf(50, 0, 30, null), book.map { it.maxVolumePercent })
        assertEquals(listOf(true, true, false, false), book.map { it.askOnConnect })
        assertEquals(listOf(true, false, true, null), book.map { it.openAppFirst })
        assertEquals("Cassa | soggiorno|2", book[0].key.name)
        assertEquals(raw, DeviceProfileCodec.write(book))
    }

    @Test
    fun `parse AMDEV1 AMDEV2 AMDEV3 - tetto null per tutti`() {
        for (raw in listOf(
            "AMDEV1\nB|AB:CD|1|-|-|-|-|Autoradio",
            "AMDEV2\nB|AB:CD|1|-|-|-|-|1|Autoradio",
            "AMDEV3\nB|AB:CD|1|-|-|-|-|1|1|Autoradio",
        )) {
            assertEquals(raw, null, DeviceProfileCodec.parse(raw).single().maxVolumePercent)
        }
    }

    @Test
    fun `write mista - un tetto scrive AMDEV4, gli altri max trattino e ask 0`() {
        val book = listOf(
            DeviceProfile(b("Cuffie", "12:34")),
            DeviceProfile(DeviceKey.SPEAKER, volumePercent = 20),
            DeviceProfile(b("Autoradio", "AB:CD"), maxVolumePercent = 50),
        )
        assertEquals(
            "AMDEV4\nB|12:34|1|-|-|-|-|-|0|-|Cuffie\nS||1|-|20|-|-|-|0|-|\nB|AB:CD|1|-|-|-|-|-|0|50|Autoradio",
            DeviceProfileCodec.write(book),
        )
        assertEquals(book, DeviceProfileCodec.parse(DeviceProfileCodec.write(book)))
    }

    @Test
    fun `write solo altoparlante con tetto - AMDEV4, il tetto per lui vale`() {
        val book = listOf(
            DeviceProfile(DeviceKey.SPEAKER, maxVolumePercent = 30),
            DeviceProfile(b("Cuffie", "12:34")),
        )
        assertEquals(
            "AMDEV4\nS||1|-|-|-|-|-|0|30|\nB|12:34|1|-|-|-|-|-|0|-|Cuffie",
            DeviceProfileCodec.write(book),
        )
        assertEquals(book, DeviceProfileCodec.parse(DeviceProfileCodec.write(book)))
    }

    @Test
    fun `write discesa - senza tetto AMDEV3 se ask, AMDEV2 se open, AMDEV1 byte identici`() {
        val capped = listOf(
            DeviceProfile(b("Autoradio", "AB:CD"), openAppFirst = true, askOnConnect = true, maxVolumePercent = 50),
            DeviceProfile(w2()),
        )
        assertTrue(DeviceProfileCodec.write(capped).startsWith("AMDEV4\n"))
        // Tolto l'unico tetto resta ask: AMDEV3 come prima del Piano N° 29.
        val noCap = capped.map { it.copy(maxVolumePercent = null) }
        assertEquals(
            "AMDEV3\nB|AB:CD|1|-|-|-|-|1|1|Autoradio\nW||1|-|-|-|-|-|0|USB-C",
            DeviceProfileCodec.write(noCap),
        )
        // Tolto anche ask resta open: AMDEV2. Tolto anche open: AMDEV1 byte-identico.
        val noAsk = noCap.map { it.copy(askOnConnect = false) }
        assertEquals(
            "AMDEV2\nB|AB:CD|1|-|-|-|-|1|Autoradio\nW||1|-|-|-|-|-|USB-C",
            DeviceProfileCodec.write(noAsk),
        )
        val plain = noAsk.map { it.copy(openAppFirst = null) }
        assertEquals(
            "AMDEV1\nB|AB:CD|1|-|-|-|-|Autoradio\nW||1|-|-|-|-|USB-C",
            DeviceProfileCodec.write(plain),
        )
    }

    @Test
    fun `write tetto fuori scala limitato a 0-100`() {
        val book = listOf(
            DeviceProfile(b("Autoradio", "AB:CD"), maxVolumePercent = 150),
            DeviceProfile(w2(), maxVolumePercent = -5),
        )
        assertEquals(
            "AMDEV4\nB|AB:CD|1|-|-|-|-|-|0|100|Autoradio\nW||1|-|-|-|-|-|0|0|USB-C",
            DeviceProfileCodec.write(book),
        )
    }

    @Test
    fun `AMDEV4 - max non valido o meno di 11 campi, riga scartata da sola`() {
        for (bad in listOf(
            "B|12:34|1|-|-|-|-|-|0|101|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-1|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|x|Cattiva",
            "B|12:34|1|-|-|-|-|-|0||Cattiva",
            "B|12:34|1|-|-|-|-|-|1|Cattiva", // 10 campi AMDEV3: manca max
            "B|12:34|1|-|-|-|-|-|0|50", // 10 campi, nome vuoto
            "C||1|-|-|-|-|-|0|50|Auto", // nome sulla modalità auto
        )) {
            val book = DeviceProfileCodec.parse("AMDEV4\n$bad\nB|AB:CD|1|-|-|-|-|-|0|40|Buona")
            assertEquals(bad, listOf(b("Buona", "AB:CD")), book.map { it.key })
            assertEquals(bad, 40, book.single().maxVolumePercent)
        }
    }

    @Test
    fun `AMDEV4 oltre 20 righe si tengono le ultime 20, tetto del solo scartato non fa salire`() {
        val raw = "AMDEV4\n" + (1..25).joinToString("\n") { "B|00:%02d|1|-|-|-|-|-|0|50|D$it".format(it) }
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(DeviceProfiles.MAX_DEVICES, book.size)
        assertEquals("D6", book.first().key.name)
        assertTrue(book.all { it.maxVolumePercent == 50 })
        // In scrittura conta solo il profilo scritto: tetto oltre le ultime 20 righe, formato giù.
        val many = listOf(DeviceProfile(b("Vecchia", "00:01"), maxVolumePercent = 50)) +
            (2..21).map { DeviceProfile(b("D$it", "00:%02d".format(it))) }
        assertTrue(DeviceProfileCodec.write(many).startsWith("AMDEV1\n"))
    }

    @Test
    fun `AMDEV5 - save 1 e 0, nome con barra verticale, andata e ritorno identica`() {
        val raw = listOf(
            "AMDEV5",
            "B|AB:CD|1|-|60|0|-|-|0|-|1|Autoradio|VW",
            "W||1|-|-|-|-|-|0|50|0|USB-C",
            "S||1|-|20|0|-|-|0|-|1|",
        ).joinToString("\n")
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(3, book.size)
        assertTrue(book[0].saveManualVolume)
        assertEquals(60, book[0].volumePercent)
        assertFalse(book[1].saveManualVolume)
        assertEquals(50, book[1].maxVolumePercent)
        // Altoparlante: save 1 letto si normalizza a spento, riga valida.
        assertFalse(book[2].saveManualVolume)
        // In scrittura l'altoparlante scrive save 0; il resto identico.
        assertEquals(raw.replace("S||1|-|20|0|-|-|0|-|1|", "S||1|-|20|0|-|-|0|-|0|"),
            DeviceProfileCodec.write(book))
    }

    @Test
    fun `AMDEV5 solo se save acceso su un profilo scritto non altoparlante`() {
        val car = DeviceProfile(b("Autoradio", "AB:CD"), volumePercent = 60, saveManualVolume = true)
        val wired = DeviceProfile(w2(), maxVolumePercent = 50)
        assertEquals(
            "AMDEV5\nB|AB:CD|1|-|60|-|-|-|0|-|1|Autoradio\nW||1|-|-|-|-|-|0|50|0|USB-C",
            DeviceProfileCodec.write(listOf(car, wired)),
        )
        // Spento save resta il tetto: AMDEV4. Senza tetto né save: AMDEV1.
        assertTrue(DeviceProfileCodec.write(listOf(car.copy(saveManualVolume = false), wired))
            .startsWith("AMDEV4\n"))
        assertTrue(DeviceProfileCodec.write(listOf(car.copy(saveManualVolume = false)))
            .startsWith("AMDEV1\n"))
        // Il solo altoparlante con save acceso non fa salire il formato.
        val speaker = DeviceProfile(DeviceKey.SPEAKER, volumePercent = 20, saveManualVolume = true)
        assertTrue(DeviceProfileCodec.write(listOf(speaker)).startsWith("AMDEV1\n"))
        // Formati precedenti: save spento.
        assertFalse(DeviceProfileCodec.parse(example).any { it.saveManualVolume })
    }

    @Test
    fun `AMDEV5 - save non valido o meno di 12 campi, riga scartata da sola`() {
        for (bad in listOf(
            "B|12:34|1|-|-|-|-|-|0|-|-|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-|2|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-|x|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-|Cattiva", // 11 campi AMDEV4: manca save
        )) {
            val book = DeviceProfileCodec.parse("AMDEV5\n$bad\nB|AB:CD|1|-|60|-|-|-|0|-|1|Buona")
            assertEquals(bad, listOf(b("Buona", "AB:CD")), book.map { it.key })
            assertTrue(bad, book.single().saveManualVolume)
        }
    }

    @Test
    fun `AMDEV6 - disc 0 1 2, nome con barra verticale, andata e ritorno identica`() {
        val raw = listOf(
            "AMDEV6",
            "B|AB:CD|1|-|60|0|-|-|0|-|1|1|Autoradio|VW",
            "W||1|-|-|-|-|-|0|50|0|2|USB-C",
            "C||1|-|-|-|15|-|0|-|0|0|",
            "S||1|-|20|0|-|-|0|-|1|2|",
        ).joinToString("\n")
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(4, book.size)
        assertEquals(DisconnectVolumeMode.RESTORE, book[0].disconnectVolumeMode)
        assertTrue(book[0].saveManualVolume)
        assertEquals(DisconnectVolumeMode.LEARN, book[1].disconnectVolumeMode)
        assertEquals(DisconnectVolumeMode.LEAVE, book[2].disconnectVolumeMode)
        // Altoparlante: disc 2 letto si normalizza a lascia, riga valida.
        assertEquals(DisconnectVolumeMode.LEAVE, book[3].disconnectVolumeMode)
        assertFalse(book[3].saveManualVolume)
        // In scrittura l'altoparlante scrive disc 0 e save 0; il resto identico.
        assertEquals(
            raw.replace("S||1|-|20|0|-|-|0|-|1|2|", "S||1|-|20|0|-|-|0|-|0|0|"),
            DeviceProfileCodec.write(book),
        )
    }

    @Test
    fun `AMDEV6 solo se disc diverso da lascia su un profilo scritto non altoparlante`() {
        val restore = DeviceProfile(
            b("Autoradio", "AB:CD"), volumePercent = 60,
            disconnectVolumeMode = DisconnectVolumeMode.RESTORE,
        )
        val wired = DeviceProfile(w2(), maxVolumePercent = 50, saveManualVolume = true)
        assertEquals(
            "AMDEV6\nB|AB:CD|1|-|60|-|-|-|0|-|0|1|Autoradio\nW||1|-|-|-|-|-|0|50|1|0|USB-C",
            DeviceProfileCodec.write(listOf(restore, wired)),
        )
        // Lascia ovunque: formati precedenti byte identici (downgrade).
        val leave = restore.copy(disconnectVolumeMode = DisconnectVolumeMode.LEAVE)
        assertEquals(
            "AMDEV5\nB|AB:CD|1|-|60|-|-|-|0|-|0|Autoradio\nW||1|-|-|-|-|-|0|50|1|USB-C",
            DeviceProfileCodec.write(listOf(leave, wired)),
        )
        assertEquals(
            "AMDEV1\nB|AB:CD|1|-|60|-|-|Autoradio",
            DeviceProfileCodec.write(listOf(leave)),
        )
        // Il solo altoparlante con disc acceso non fa salire il formato.
        val speaker = DeviceProfile(
            DeviceKey.SPEAKER, volumePercent = 20,
            disconnectVolumeMode = DisconnectVolumeMode.LEARN,
        )
        assertTrue(DeviceProfileCodec.write(listOf(speaker)).startsWith("AMDEV1\n"))
        // Formati precedenti: lascia per tutti.
        assertTrue(
            DeviceProfileCodec.parse(example).all {
                it.disconnectVolumeMode == DisconnectVolumeMode.LEAVE
            },
        )
    }

    @Test
    fun `AMDEV6 - disc fuori intervallo o meno di 13 campi, riga scartata da sola`() {
        for (bad in listOf(
            "B|12:34|1|-|-|-|-|-|0|-|0|-|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-|0|3|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-|0|-1|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-|0|x|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-|0|Cattiva", // 12 campi AMDEV5: manca disc
        )) {
            val book = DeviceProfileCodec.parse(
                "AMDEV6\n$bad\nB|AB:CD|1|-|60|-|-|-|0|-|1|2|Buona",
            )
            assertEquals(bad, listOf(b("Buona", "AB:CD")), book.map { it.key })
            assertEquals(bad, DisconnectVolumeMode.LEARN, book.single().disconnectVolumeMode)
        }
    }

    @Test
    fun `AMDEV7 - nudge 1 e 0, nome con barra verticale, andata e ritorno identica`() {
        val raw = listOf(
            "AMDEV7",
            "B|AB:CD|1|-|60|0|-|-|0|-|1|1|1|Cuffie|VW",
            "B|12:34|1|-|-|-|-|-|0|-|0|0|0|Altre cuffie",
            "W||1|-|-|-|-|-|0|50|0|2|1|USB-C",
            "C||1|-|-|-|15|-|0|-|0|0|1|",
            "S||1|-|20|0|-|-|0|-|1|2|1|",
        ).joinToString("\n")
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(5, book.size)
        assertTrue(book[0].volumeNudge)
        assertEquals(60, book[0].volumePercent)
        assertFalse(book[1].volumeNudge)
        // Cablato e auto con nudge 1: letti accesi; l'altoparlante si normalizza a spento, riga valida.
        assertTrue(book[2].volumeNudge)
        assertTrue(book[3].volumeNudge)
        assertFalse(book[4].volumeNudge)
        // In scrittura le uscite esterne riscrivono nudge 1; solo l'altoparlante scrive 0
        // (e save 0 e disc 0); il resto identico.
        assertEquals(
            raw.replace("S||1|-|20|0|-|-|0|-|1|2|1|", "S||1|-|20|0|-|-|0|-|0|0|0|"),
            DeviceProfileCodec.write(book),
        )
    }

    @Test
    fun `AMDEV7 e AMDEV6 con valore vecchio - auto e cablato senza ritocco si leggono spenti`() {
        // Profili scritti prima di questa versione: l'auto aveva sempre nudge 0 (o nessun campo).
        val v7 = DeviceProfileCodec.parse("AMDEV7\nC||1|-|-|-|15|-|0|-|0|0|0|\nW||1|-|-|-|-|-|0|50|0|2|0|USB-C")
        assertEquals(2, v7.size)
        assertTrue(v7.all { !it.volumeNudge })
        val v6 = DeviceProfileCodec.parse("AMDEV6\nC||1|-|-|-|15|-|0|-|0|0|\nW||1|-|-|-|-|-|0|50|0|2|USB-C")
        assertEquals(2, v6.size)
        assertTrue(v6.all { !it.volumeNudge })
        // Una riga del formato vecchio riscritta resta leggibile e spenta.
        assertTrue(DeviceProfileCodec.parse(DeviceProfileCodec.write(v7)).all { !it.volumeNudge })
    }

    @Test
    fun `AMDEV7 solo se nudge acceso su un'uscita esterna, spento byte identico`() {
        val cuffie = DeviceProfile(b("Cuffie", "AB:CD"), volumePercent = 60, volumeNudge = true)
        val wired = DeviceProfile(w2(), maxVolumePercent = 50, saveManualVolume = true)
        assertEquals(
            "AMDEV7\nB|AB:CD|1|-|60|-|-|-|0|-|0|0|1|Cuffie\nW||1|-|-|-|-|-|0|50|1|0|0|USB-C",
            DeviceProfileCodec.write(listOf(cuffie, wired)),
        )
        // Spento: formati precedenti byte identici (downgrade).
        val spento = cuffie.copy(volumeNudge = false)
        assertEquals(
            "AMDEV5\nB|AB:CD|1|-|60|-|-|-|0|-|0|Cuffie\nW||1|-|-|-|-|-|0|50|1|USB-C",
            DeviceProfileCodec.write(listOf(spento, wired)),
        )
        assertEquals(
            "AMDEV1\nB|AB:CD|1|-|60|-|-|Cuffie",
            DeviceProfileCodec.write(listOf(spento)),
        )
        // Cablato e auto con nudge acceso portano il formato ad AMDEV7; l'altoparlante resta AMDEV1.
        for (key in listOf(w2(), DeviceKey.CAR)) {
            val p = DeviceProfile(key, volumePercent = 20, volumeNudge = true)
            assertTrue("$key", DeviceProfileCodec.write(listOf(p)).startsWith("AMDEV7\n"))
            assertTrue("$key", DeviceProfileCodec.parse(DeviceProfileCodec.write(listOf(p))).single().volumeNudge)
        }
        val sp = DeviceProfile(DeviceKey.SPEAKER, volumePercent = 20, volumeNudge = true)
        assertTrue(DeviceProfileCodec.write(listOf(sp)).startsWith("AMDEV1\n"))
        // Formati precedenti: nudge spento per tutti.
        assertTrue(DeviceProfileCodec.parse(example).all { !it.volumeNudge })
    }

    @Test
    fun `AMDEV7 - nudge fuori da 0 e 1 o meno di 14 campi, riga scartata da sola`() {
        for (bad in listOf(
            "B|12:34|1|-|-|-|-|-|0|-|0|0|-|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-|0|0|2|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-|0|0|x|Cattiva",
            "B|12:34|1|-|-|-|-|-|0|-|0|0|Cattiva", // 13 campi AMDEV6: manca nudge
        )) {
            val book = DeviceProfileCodec.parse(
                "AMDEV7\n$bad\nB|AB:CD|1|-|60|-|-|-|0|-|1|2|1|Buona",
            )
            assertEquals(bad, listOf(b("Buona", "AB:CD")), book.map { it.key })
            assertTrue(bad, book.single().volumeNudge)
        }
    }

    // ---------- AMDEV8 (Piano N° 13, 16, 28, 40) ----------

    @Test
    fun `AMDEV8 - andata e ritorno con barra verticale nell URI e campi nuovi`() {
        val uri = "spotify:playlist:37i9|dQw4?x=1&y=è"
        val book = listOf(
            DeviceProfile(b("WH|1000", "12:34"), gradualVolume = true, homeReturn = false, ignoreQuietHours = true,
                emptyAction = EmptyAction.PLAYLIST, playlistUri = uri),
            DeviceProfile(DeviceKey.CAR, emptyAction = EmptyAction.PLAY_SOMETHING),
            DeviceProfile(w2(), volumePercent = 40),
            DeviceProfile(DeviceKey.SPEAKER, emptyAction = EmptyAction.NOTHING, homeReturn = true),
        )
        val raw = DeviceProfileCodec.write(book)
        assertTrue(raw.startsWith("AMDEV8\n"))
        assertEquals(4, raw.split('\n').size - 1)
        assertFalse(raw.split('\n')[1].contains(uri))
        assertEquals(book, DeviceProfileCodec.parse(raw))
        assertEquals(raw, DeviceProfileCodec.write(DeviceProfileCodec.parse(raw)))
        assertEquals("C||1|-|-|-|-|-|0|-|0|0|0|-|-|0|1|-|", raw.split('\n')[2])
    }

    @Test
    fun `senza campi nuovi i formati precedenti restano identici`() {
        val book = DeviceProfileCodec.parse(example)
        assertEquals(example, DeviceProfileCodec.write(book))
        val v7 = listOf(DeviceProfile(b("X", "12:34"), volumeNudge = true), DeviceProfile(DeviceKey.CAR, graceSec = 5))
        val raw = DeviceProfileCodec.write(v7)
        assertTrue(raw.startsWith("AMDEV7\n"))
        // Un URI senza l'azione «playlist» non è una scelta: non fa salire il formato.
        assertEquals(v7, DeviceProfileCodec.parse(raw))
        assertFalse(DeviceProfileCodec.write(listOf(DeviceProfile(w2(), playlistUri = "x"))).startsWith("AMDEV8"))
    }

    @Test
    fun `AMDEV8 - righe corrotte scartate e URI non valido toglie solo l azione`() {
        val ok = "B|12:34|1|-|-|-|-|-|0|-|0|0|0|1|-|0|-|-|Cuffie"
        assertEquals(1, DeviceProfileCodec.parse("AMDEV8\n$ok").size)
        assertTrue(DeviceProfileCodec.parse("AMDEV8\nB|12:34|1|-|-|-|-|-|0|-|0|0|0|5|-|0|-|-|Cuffie").isEmpty())
        assertTrue(DeviceProfileCodec.parse("AMDEV8\nB|12:34|1|-|-|-|-|-|0|-|0|0|0|1|x|0|-|-|Cuffie").isEmpty())
        assertTrue(DeviceProfileCodec.parse("AMDEV8\nB|12:34|1|-|-|-|-|-|0|-|0|0|0|1|-|2|-|-|Cuffie").isEmpty())
        assertTrue(DeviceProfileCodec.parse("AMDEV8\nB|12:34|1|-|-|-|-|-|0|-|0|0|0|1|-|0|3|-|Cuffie").isEmpty())
        // Riga AMDEV7 con l'intestazione AMDEV8: campi mancanti, scartata.
        assertTrue(DeviceProfileCodec.parse("AMDEV8\nB|12:34|1|-|-|-|-|-|0|-|0|0|0|Cuffie").isEmpty())
        val badUri = DeviceProfileCodec.parse("AMDEV8\nB|12:34|1|-|-|-|-|-|0|-|0|0|0|1|-|0|2|%%%|Cuffie").single()
        assertEquals(null, badUri.emptyAction)
        assertEquals(null, badUri.playlistUri)
        assertEquals(true, badUri.gradualVolume)
        val noUri = DeviceProfileCodec.parse("AMDEV8\nB|12:34|1|-|-|-|-|-|0|-|0|0|0|-|-|0|2|-|Cuffie").single()
        assertEquals(null, noUri.emptyAction)
        val long = DeviceProfileCodec.encodeUri("u".repeat(1_000))
        assertEquals(null, long)
    }

    @Test
    fun `AMDEV8 - resolve per dispositivo altrimenti generali`() {
        val g = GlobalSettings(spotify, 50, false, 0, true, false, gradualVolume = true, homeReturn = false)
        val key = b("Cuffie", "12:34")
        val none = DeviceProfiles.resolve(null, key, g)
        assertTrue(none.gradualVolume)
        assertFalse(none.homeReturn)
        assertFalse(none.ignoreQuietHours)
        assertEquals(null, none.emptyAction)
        val inherit = DeviceProfiles.resolve(DeviceProfile(key), key, g)
        assertTrue(inherit.gradualVolume)
        assertFalse(inherit.homeReturn)
        val own = DeviceProfiles.resolve(
            DeviceProfile(key, gradualVolume = false, homeReturn = true, ignoreQuietHours = true,
                emptyAction = EmptyAction.PLAYLIST, playlistUri = "spotify:x"),
            key, g,
        )
        assertFalse(own.gradualVolume)
        assertTrue(own.homeReturn)
        assertTrue(own.ignoreQuietHours)
        assertEquals(EmptyAction.PLAYLIST, own.emptyAction)
        assertEquals("spotify:x", own.playlistUri)
        val noPlaylist = DeviceProfiles.resolve(
            DeviceProfile(key, emptyAction = EmptyAction.PLAY_SOMETHING, playlistUri = "spotify:x"), key, g,
        )
        assertEquals(null, noPlaylist.playlistUri)
    }

    @Test
    fun `AMDEV8 - il formato si decide sui valori scritti davvero`() {
        val key = b("Cuffie", "AB:CD")
        val long = DeviceProfile(key, appKey = spotify, emptyAction = EmptyAction.PLAYLIST, playlistUri = "x".repeat(1_000))
        assertFalse(DeviceProfileCodec.writesAmdev8(long))
        val first = DeviceProfileCodec.write(listOf(long))
        assertFalse(first.startsWith("AMDEV8"))
        assertEquals(first, DeviceProfileCodec.write(DeviceProfileCodec.parse(first)))
        assertTrue(DeviceProfileCodec.writesAmdev8(long.copy(playlistUri = "spotify:x")))
        assertTrue(DeviceProfileCodec.writesAmdev8(DeviceProfile(key, ignoreQuietHours = true)))
        assertFalse(DeviceProfileCodec.writesAmdev8(DeviceProfile(key, playlistUri = "spotify:x")))
    }
}
