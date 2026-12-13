package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random

/**
 * QA indipendente del Piano N° 10, passo 1 (profili per dispositivo). Attacca codec AMDEV1, nomi,
 * indirizzi, chiavi, uscita attiva, rubrica, risoluzione, gate e le interazioni con le altre
 * politiche pure. I test «regressione - …» rispecchiano tre guasti trovati nel servizio e corretti
 * con funzioni pure ([DeviceProfiles.enforcesVolume], [DeviceProfiles.cancelsAttempt],
 * [DeviceProfiles.connectEndsSnooze]); il test «RISCHIO» documenta un caso da verificare sul telefono.
 */
class QaProfiliTest {

    private val t0 = 50_000_000L
    private val A2DP = OutputPolicy.TYPE_BLUETOOTH_A2DP
    private val BLE = OutputPolicy.TYPE_BLE_HEADSET
    private val BLE_SPK = OutputPolicy.TYPE_BLE_SPEAKER
    private val HA = OutputPolicy.TYPE_HEARING_AID
    private val SCO = OutputPolicy.TYPE_BLUETOOTH_SCO
    private val SPK = OutputPolicy.TYPE_BUILTIN_SPEAKER
    private val EAR = OutputPolicy.TYPE_BUILTIN_EARPIECE
    private val WIRED = OutputPolicy.TYPE_WIRED_HEADPHONES
    private val USB = OutputPolicy.TYPE_USB_HEADSET
    private val ext = OutputSetting.EXTERNAL_ONLY
    private val any = OutputSetting.ALSO_SPEAKER
    private val ytm = "com.google.android.apps.youtube.music"
    private val spotify = "com.spotify.music"
    private val tidal = "com.aspiro.tidal"
    private val SDKS = listOf(26, 28, 30, 33, 35)

    private fun g(setting: OutputSetting = ext, app: String = tidal, vol: Int = 50, enf: Boolean = false, grace: Int = 5) =
        GlobalSettings(app, vol, enf, grace, speakerEnabled = setting == OutputSetting.ALSO_SPEAKER, openAppFirst = false)

    private fun eff(raw: String?, key: DeviceKey?, gs: GlobalSettings, installed: (String) -> Boolean = { true }) =
        DeviceProfiles.resolve(DeviceProfiles.find(DeviceProfileCodec.parse(raw), key), key, gs, installed)

    private fun bt(name: String, addr: String) = DeviceKey(DeviceKind.BLUETOOTH, name, addr)
    private fun w(name: String) = DeviceKey(DeviceKind.WIRED, name, "")

    // ------------------------------------------------------------------
    // Generatori per il fuzz (seme fisso: risultati ripetibili)
    // ------------------------------------------------------------------

    private val NASTY = listOf(
        "|", "||", "\n", "\r", "\r\n", "\t", "\u0000", "\u0007", "\u001F", "\u007F", "\u0085", " ",
        " ", " ", "‮", "﻿", "\uFFFE", "\uFFFF", "😀", "👨‍👩‍👧", "é", "  ", " ",
        0xD800.toChar().toString(), 0xDC00.toChar().toString(), "Ω", "日本", "AMDEV1", "-", "B", "0", "1",
        "XX:XX", "AB:CD", "ab:cd", "+5", "-5", "005", "100", "101", "30", "31", "٣", "1e2", " 5", "5 ",
    )

    private fun rndStr(r: Random, maxParts: Int = 8): String {
        val sb = StringBuilder()
        repeat(r.nextInt(maxParts + 1)) {
            when (r.nextInt(4)) {
                0 -> sb.append(NASTY[r.nextInt(NASTY.size)])
                1 -> sb.append(('a' + r.nextInt(26)))
                2 -> sb.append(r.nextInt(0x10000).toChar())
                else -> repeat(r.nextInt(60)) { sb.append('x') }
            }
        }
        return sb.toString()
    }

    private val PKGS = listOf(spotify, ytm, tidal, "com.x", "a.b.c", "x", "1com.x", "com..x", "-", "", "com.x ", "a".repeat(98) + ".b", "a".repeat(99) + ".b")

    private fun rndField(r: Random, valid: List<String>): String =
        if (r.nextInt(3) == 0) rndStr(r, 3) else valid[r.nextInt(valid.size)]

    private fun rndLine(r: Random): String {
        val kinds = listOf("B", "W", "C", "S", "Z", "b", "", "BW")
        val addrs = listOf("", "AB:CD", "12:34", "ab:cd", "ZZ:ZZ", "AB:CD:EF", "XX:XX", "00:00")
        val f = mutableListOf(
            rndField(r, kinds), rndField(r, addrs), rndField(r, listOf("0", "1", "2", "")),
            rndField(r, PKGS), rndField(r, listOf("-", "0", "50", "100", "101", "-1", "+5", "005", "0005")),
            rndField(r, listOf("-", "0", "1", "x", "")), rndField(r, listOf("-", "0", "15", "30", "31", "99")),
            rndStr(r),
        )
        val n = when (r.nextInt(10)) { 0 -> r.nextInt(8); 1 -> 8 + r.nextInt(4); else -> 8 }
        while (f.size > n) f.removeAt(f.size - 1)
        while (f.size < n) f.add(rndStr(r, 2))
        return f.joinToString("|")
    }

    private fun rndKey(r: Random): DeviceKey = when (r.nextInt(6)) {
        0 -> DeviceKey.SPEAKER
        1 -> DeviceKey.CAR
        2 -> DeviceKey(DeviceKind.entries[r.nextInt(4)], rndStr(r, 4), listOf("", "AB:CD", "ab:cd", "Q")[r.nextInt(4)])
        3 -> w(listOf("", "USB-C DAC", "Pixel 7")[r.nextInt(3)])
        else -> bt(listOf("JBL Flip 5", "WH-1000XM4", "Autoradio VW", "")[r.nextInt(4)], listOf("", "AB:CD", "12:34", "EF:01")[r.nextInt(4)])
    }

    private fun rndProfile(r: Random): DeviceProfile = DeviceProfile(
        rndKey(r), r.nextBoolean(),
        if (r.nextBoolean()) null else PKGS[r.nextInt(PKGS.size)],
        if (r.nextBoolean()) null else r.nextInt(300) - 100,
        if (r.nextBoolean()) null else r.nextBoolean(),
        if (r.nextBoolean()) null else r.nextInt(100) - 20,
    )

    /** Profilo valido come lo produce parse. */
    private fun assertValid(p: DeviceProfile, ctx: String) {
        val k = p.key
        assertEquals("$ctx nome ripulito", DeviceProfiles.sanitizeName(k.name), k.name)
        assertTrue("$ctx nome ≤ 40", k.name.length <= DeviceProfiles.MAX_NAME)
        if (k.kind == DeviceKind.BLUETOOTH) assertTrue("$ctx addr", k.addr.isEmpty() || Regex("^[0-9A-F]{2}:[0-9A-F]{2}$").matches(k.addr))
        else assertEquals("$ctx addr solo B", "", k.addr)
        if (k.kind == DeviceKind.CAR || k.kind == DeviceKind.SPEAKER) assertEquals("$ctx nome C/S", "", k.name)
        p.appKey?.let { assertTrue("$ctx app", MethodStatsCodec.isValidPackage(it)) }
        p.volumePercent?.let { assertTrue("$ctx vol", it in 0..100) }
        p.graceSec?.let { assertTrue("$ctx grace", it in 0..ConnectGrace.MAX_GRACE_S) }
    }

    /** Come write + parse, scritto a parte: takeLast(20), campi normalizzati, doppioni: l'ultimo al suo posto. */
    private fun normalize(book: List<DeviceProfile>): List<DeviceProfile> {
        val m = LinkedHashMap<DeviceKey, DeviceProfile>()
        for (p in book.takeLast(DeviceProfiles.MAX_DEVICES)) {
            val k = p.key
            val cs = k.kind == DeviceKind.CAR || k.kind == DeviceKind.SPEAKER
            val key = DeviceKey(
                k.kind, if (cs) "" else DeviceProfiles.sanitizeName(k.name),
                if (k.kind == DeviceKind.BLUETOOTH && Regex("^[0-9A-F]{2}:[0-9A-F]{2}$").matches(k.addr)) k.addr else "",
            )
            val q = DeviceProfile(
                key, p.enabled, p.appKey?.takeIf(MethodStatsCodec::isValidPackage), p.volumePercent?.coerceIn(0, 100),
                p.enforceVolume, p.graceSec?.let(ConnectGrace::clampSeconds),
            )
            m.remove(key); m[key] = q
        }
        return m.values.toList().takeLast(DeviceProfiles.MAX_DEVICES)
    }

    // ------------------------------------------------------------------
    // Codec AMDEV1
    // ------------------------------------------------------------------

    @Test
    fun `codec - fuzz righe casuali e malevole, parse mai eccezioni e solo profili validi`() {
        val r = Random(10_2026)
        repeat(4_000) { i ->
            val lines = MutableList(r.nextInt(30)) { rndLine(r) }
            if (r.nextInt(5) == 0 && lines.isNotEmpty()) lines.add(lines[r.nextInt(lines.size)]) // doppione
            val raw = (listOf(if (r.nextInt(20) == 0) rndStr(r, 2) else DeviceProfileCodec.HEADER) + lines).joinToString("\n")
            val book = try { DeviceProfileCodec.parse(raw) } catch (e: Exception) { fail("parse #$i: $e"); emptyList() }
            assertTrue("al massimo 20", book.size <= DeviceProfiles.MAX_DEVICES)
            assertEquals("chiavi uniche #$i", book.size, book.map { it.key }.toSet().size)
            book.forEach { assertValid(it, "#$i") }
            // Riscrittura stabile.
            assertEquals("parse(write(parse)) #$i", book, DeviceProfileCodec.parse(DeviceProfileCodec.write(book)))
        }
    }

    @Test
    fun `codec - proprietà parse(write(x)) == normalize(x) e write sempre valida e sotto 4000`() {
        val r = Random(7)
        repeat(3_000) { i ->
            val book = List(r.nextInt(30)) { rndProfile(r) }
            val out = DeviceProfileCodec.write(book)
            assertTrue("intestazione #$i", out.startsWith(DeviceProfileCodec.HEADER))
            assertTrue("sotto 4000 #$i (${out.length})", out.length <= DeviceProfileCodec.MAX_RAW_CHARS)
            // Ogni riga scritta è valida da sola.
            out.split('\n').drop(1).forEach { line ->
                assertEquals("riga valida #$i: $line", 1, DeviceProfileCodec.parse(DeviceProfileCodec.HEADER + "\n" + line).size)
            }
            assertEquals("andata e ritorno #$i", normalize(book), DeviceProfileCodec.parse(out))
        }
    }

    @Test
    fun `codec - caso peggiore di lunghezza (20 righe, pacchetti di 100, nomi di 40 emoji) resta leggibile`() {
        val pkg = "a".repeat(98) + ".b"
        assertTrue(MethodStatsCodec.isValidPackage(pkg))
        val book = List(20) { i -> DeviceProfile(bt("😀".repeat(30) + i, "AB:%02d".format(i)), false, pkg, 100, true, 30) }
        val out = DeviceProfileCodec.write(book)
        assertTrue("lunghezza ${out.length}", out.length <= DeviceProfileCodec.MAX_RAW_CHARS)
        assertEquals(20, DeviceProfileCodec.parse(out).size)
    }

    @Test
    fun `codec - MAX_RAW_CHARS caratteri esatti si leggono, uno in più no`() {
        val line = "B|AB:CD|1|com.spotify.music|80|1|5|Autoradio VW"
        val base = DeviceProfileCodec.HEADER + "\n" + line
        val max = DeviceProfileCodec.MAX_RAW_CHARS
        val exact = base + "\n".repeat(max - base.length)
        assertEquals(max, exact.length)
        assertEquals(1, DeviceProfileCodec.parse(exact).size)
        assertEquals(emptyList<DeviceProfile>(), DeviceProfileCodec.parse(exact + "\n"))
    }

    @Test
    fun `codec - numeri con segni, spazi, zeri e cifre non ASCII scartano la riga`() {
        for (v in listOf("+5", "-5", " 5", "5 ", "0005", "1e2", "٣", "5.0", "")) {
            assertEquals("vol $v", 0, DeviceProfileCodec.parse("AMDEV1\nB|AB:CD|1|-|$v|-|-|x").size)
            assertEquals("grace $v", 0, DeviceProfileCodec.parse("AMDEV1\nB|AB:CD|1|-|-|-|$v|x").size)
        }
        assertEquals(5, DeviceProfileCodec.parse("AMDEV1\nB|AB:CD|1|-|005|-|-|x").single().volumePercent)
        assertEquals(0, DeviceProfileCodec.parse("AMDEV1\nB|AB:CD|1|-|-|-|00|x").single().graceSec)
    }

    @Test
    fun `codec - campi in meno scartati, in più finiscono nel nome`() {
        assertEquals(0, DeviceProfileCodec.parse("AMDEV1\nB|AB:CD|1|-|-|-|-").size)
        val p = DeviceProfileCodec.parse("AMDEV1\nB|AB:CD|1|-|-|-|-|A|B|C").single()
        assertEquals("A|B|C", p.key.name)
        // C e S con campi in più: il nome non è vuoto → scartata.
        assertEquals(0, DeviceProfileCodec.parse("AMDEV1\nC||1|-|-|-|-||").size)
        assertEquals(0, DeviceProfileCodec.parse("AMDEV1\nS||1|-|-|-|-| ").size)
    }

    @Test
    fun `codec - CRLF, intestazione con spazi o minuscola, BOM rendono vuoto`() {
        assertEquals(0, DeviceProfileCodec.parse("AMDEV1\r\nB|AB:CD|1|-|-|-|-|x").size)
        assertEquals(0, DeviceProfileCodec.parse(" AMDEV1\nB|AB:CD|1|-|-|-|-|x").size)
        assertEquals(0, DeviceProfileCodec.parse("amdev1\nB|AB:CD|1|-|-|-|-|x").size)
        assertEquals(0, DeviceProfileCodec.parse("﻿AMDEV1\nB|AB:CD|1|-|-|-|-|x").size)
        // CR solo a fine riga dati: nome ripulito, riga tenuta.
        assertEquals("x", DeviceProfileCodec.parse("AMDEV1\nB|AB:CD|1|-|-|-|-|x\r").single().key.name)
    }

    @Test
    fun `codec - 25 righe con doppioni, tenute le ultime 20 e l'ultima vince al suo posto`() {
        val lines = (0 until 25).map { "B|AB:${"%02d".format(it)}|1|-|$it|-|-|D$it" }.toMutableList()
        lines.add("B|AB:03|0|-|99|-|-|D3") // doppione di una riga che cadrebbe fuori dalle 20
        val book = DeviceProfileCodec.parse("AMDEV1\n" + lines.joinToString("\n"))
        assertEquals(20, book.size)
        assertEquals(bt("D3", "AB:03"), book.last().key)
        assertFalse(book.last().enabled)
        assertEquals(bt("D6", "AB:06"), book.first().key) // D0-D2, D4, D5 fuori
    }

    @Test
    fun `codec - nomi che diventano uguali dopo la pulizia sono un solo dispositivo`() {
        val book = DeviceProfileCodec.parse("AMDEV1\nW||1|-|10|-|-|DAC  USB\nW||1|-|20|-|-| DAC USB\t")
        assertEquals(1, book.size)
        assertEquals(20, book.single().volumePercent)
    }

    @Test
    fun `codec - controlli, surrogati isolati, FFFE e FFFF mai scritti`() {
        val dirty = "A\u0000B\n|C\uFFFE\uFFFF" + 0xD800.toChar() + "D" + 0xDC00.toChar() + "\t😀"
        val out = DeviceProfileCodec.write(listOf(DeviceProfile(bt(dirty, "AB:CD"))))
        assertEquals(2, out.split('\n').size)
        assertFalse(out.any { (it.isISOControl() && it != '\n') || it == '\uFFFE' || it == '\uFFFF' })
        var i = 0
        while (i < out.length) {
            val c = out[i]
            if (c.isHighSurrogate()) { assertTrue(i + 1 < out.length && out[i + 1].isLowSurrogate()); i += 2; continue }
            assertFalse("surrogato basso isolato", c.isLowSurrogate())
            i++
        }
        assertEquals("A B |C D 😀", DeviceProfileCodec.parse(out).single().key.name)
    }

    // ------------------------------------------------------------------
    // sanitizeName / addrSuffix
    // ------------------------------------------------------------------

    @Test
    fun `sanitizeName - fuzz idempotente, al massimo 40, niente controlli né surrogati isolati`() {
        val r = Random(42)
        repeat(20_000) {
            val raw = rndStr(r, 12)
            val s = DeviceProfiles.sanitizeName(raw)
            assertEquals(s, DeviceProfiles.sanitizeName(s))
            assertTrue(s.length <= 40)
            assertEquals(s, s.trim())
            assertFalse(s.contains("  "))
            assertFalse(s.any { it.isISOControl() || it == '\uFFFE' || it == '\uFFFF' })
            assertFalse(s.isNotEmpty() && s.last().isHighSurrogate())
            for (j in s.indices) {
                if (s[j].isHighSurrogate()) assertTrue(j + 1 < s.length && s[j + 1].isLowSurrogate())
                if (s[j].isLowSurrogate()) assertTrue(j > 0 && s[j - 1].isHighSurrogate())
            }
        }
    }

    @Test
    fun `sanitizeName - emoji, combinanti e taglio`() {
        assertEquals("JBL 😀", DeviceProfiles.sanitizeName("  JBL\t\t😀  "))
        assertEquals("é", DeviceProfiles.sanitizeName("é"))
        // 39 caratteri + emoji (2 unità): l'emoji intera non entra, nessun surrogato alto in fondo.
        assertEquals("a".repeat(39), DeviceProfiles.sanitizeName("a".repeat(39) + "😀"))
        assertEquals("a".repeat(38) + "😀", DeviceProfiles.sanitizeName("a".repeat(38) + "😀b"))
        // Taglio su uno spazio: niente spazio in fondo.
        assertEquals("a".repeat(39), DeviceProfiles.sanitizeName("a".repeat(39) + " b"))
        assertEquals("", DeviceProfiles.sanitizeName("\u0000\t\n "))
        assertEquals("", DeviceProfiles.sanitizeName(null))
        // Spazio unicode non ASCII ai bordi tolto, all'interno tenuto.
        assertEquals("a b", DeviceProfiles.sanitizeName(" a b "))
    }

    @Test
    fun `addrSuffix - casi limite`() {
        val cases = mapOf(
            "XX:XX:XX:XX:AB:CD" to "AB:CD", "xx:xx:xx:xx:ab:cd" to "AB:CD", "00:11:22:33:ab:cd" to "AB:CD",
            "00:00:00:00:00:00" to "", "11:22:33:44:00:00" to "", "XX:XX:XX:XX:XX:XX" to "", "XX:XX:XX:XX:XX:CD" to "",
            "" to "", "card=1;device=0" to "", "AB:CD" to "", "11:22:33:44:55:66:77" to "", " 11:22:33:44:55:66" to "",
            "11:22:33:44:55:66\n" to "", "11-22-33-44-55-66" to "", "１１:22:33:44:55:66" to "", "GG:22:33:44:55:66" to "",
        )
        for ((raw, exp) in cases) assertEquals(raw, exp, DeviceProfiles.addrSuffix(raw))
        assertEquals("", DeviceProfiles.addrSuffix(null))
    }

    // ------------------------------------------------------------------
    // keyOf / activeKey
    // ------------------------------------------------------------------

    private fun addrFor(sdk: Int, full: String, anon: Boolean) =
        if (sdk < 28) "" else if (anon) "XX:XX:XX:XX:" + full.takeLast(5) else full

    @Test
    fun `keyOf - matrice sdk 26-35`() {
        for (sdk in SDKS) for (anon in listOf(false, true)) {
            val a = OutputDevice(10, A2DP, "WH-1000XM4", addrFor(sdk, "00:11:22:33:12:34", anon))
            val le = OutputDevice(11, BLE, "WH-1000XM4", addrFor(sdk, "00:11:22:33:12:34", anon))
            val exp = bt("WH-1000XM4", if (sdk < 28) "" else "12:34")
            assertEquals("A2DP $sdk", exp, DeviceProfiles.keyOf(a, sdk, "Pixel 7"))
            // LE: Bluetooth da Android 12, prima tipo sconosciuto (nessuna chiave).
            assertEquals("LE $sdk", if (sdk >= 31) exp else null, DeviceProfiles.keyOf(le, sdk, "Pixel 7"))
            assertEquals(if (sdk >= 31) DeviceKind.BLUETOOTH else null,
                DeviceProfiles.keyOf(OutputDevice(12, BLE_SPK, "Cassa", ""), sdk, "")?.kind)
            assertEquals(DeviceKind.BLUETOOTH, DeviceProfiles.keyOf(OutputDevice(13, HA, "Phonak", ""), sdk, "")?.kind)
            for (t in listOf(SCO, SPK, EAR, OutputPolicy.TYPE_BUILTIN_SPEAKER_SAFE, 0, 999)) {
                assertNull("tipo $t", DeviceProfiles.keyOf(OutputDevice(14, t, "x", "11:22:33:44:55:66"), sdk, ""))
            }
            // Cablate: nome del telefono → vuoto (anche con maiuscole e spazi), nome proprio tenuto, addr mai.
            assertEquals(w(""), DeviceProfiles.keyOf(OutputDevice(15, WIRED, " PIXEL  7 ", "card=0;device=0"), sdk, "Pixel 7"))
            assertEquals(w(""), DeviceProfiles.keyOf(OutputDevice(15, WIRED, "", ""), sdk, "Pixel 7"))
            assertEquals(w("USB-C DAC"), DeviceProfiles.keyOf(OutputDevice(16, USB, "USB-C DAC", "11:22:33:44:55:66"), sdk, "Pixel 7"))
            // Altoparlante senza nome: una cablata senza nome resta vuota, una con nome lo tiene.
            assertEquals(w("H"), DeviceProfiles.keyOf(OutputDevice(15, WIRED, "H", ""), sdk, ""))
        }
    }

    @Test
    fun `RISCHIO - A2DP e LE dello stesso apparecchio con indirizzi diversi sono due dispositivi`() {
        // LE Audio usa spesso un indirizzo d'identità diverso da quello BR/EDR: chiavi diverse, profilo non condiviso.
        val a = DeviceProfiles.keyOf(OutputDevice(10, A2DP, "Buds", "XX:XX:XX:XX:12:34"), 34, "")
        val le = DeviceProfiles.keyOf(OutputDevice(11, BLE, "Buds", "XX:XX:XX:XX:56:78"), 34, "")
        assertFalse(a == le)
        assertNull(DeviceProfiles.find(listOf(DeviceProfile(a!!, appKey = ytm)), le))
    }

    private val speakerDev = OutputDevice(1, SPK, "Pixel 7", "")
    private val earDev = OutputDevice(2, EAR, "Pixel 7", "")

    private fun pool(sdk: Int) = listOf(
        OutputDevice(10, A2DP, "Autoradio VW", addrFor(sdk, "00:11:22:33:AB:CD", sdk >= 34)),
        OutputDevice(11, A2DP, "WH-1000XM4", addrFor(sdk, "00:11:22:33:12:34", sdk >= 34)),
        OutputDevice(12, BLE, "WH-1000XM4", addrFor(sdk, "00:11:22:33:12:34", sdk >= 34)),
        OutputDevice(20, WIRED, "Pixel 7", "card=0;device=0"),
        OutputDevice(21, USB, "USB-C DAC", "card=1;device=0"),
    )

    @Test
    fun `activeKey - proprietà su tutte le combinazioni di presenti, instradati e ultima collegata`() {
        for (sdk in SDKS) {
            val p = pool(sdk)
            for (mask in 0 until (1 shl p.size)) {
                val present = listOf(speakerDev, earDev) + p.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
                val routedSets = listOf(emptyList<RoutedOutput>(), listOf(RoutedOutput(SPK, ""))) +
                    p.map { listOf(RoutedOutput(it.type, if (it.address.length == 17) "00:11:22:33:" + it.address.takeLast(5) else "")) } +
                    listOf(listOf(RoutedOutput(A2DP, "")))
                val lasts = listOf<DeviceKey?>(null, bt("WH-1000XM4", if (sdk < 28) "" else "12:34"),
                    bt("Autoradio VW", if (sdk < 28) "" else "AB:CD"), w("USB-C DAC"), bt("Altro", "99:99"))
                for (kind in OutputKind.entries) for (routed in routedSets) for (last in lasts) {
                    val k = DeviceProfiles.activeKey(kind, routed, present, sdk, last)
                    val ctx = "sdk $sdk mask $mask $kind $routed $last"
                    when (kind) {
                        OutputKind.CAR -> assertEquals(ctx, DeviceKey.CAR, k)
                        OutputKind.SPEAKER, OutputKind.OTHER -> assertEquals(ctx, DeviceKey.SPEAKER, k)
                        else -> {
                            val cands = present.filter { OutputPolicy.classify(it.type, sdk) == kind }
                                .mapNotNull { DeviceProfiles.keyOf(it, sdk, "Pixel 7") }
                            if (cands.isEmpty()) { assertNull(ctx, k); continue }
                            assertNotNull(ctx, k)
                            assertTrue(ctx, k in cands)
                            assertEquals(ctx, if (kind == OutputKind.BLUETOOTH) DeviceKind.BLUETOOTH else DeviceKind.WIRED, k!!.kind)
                            val routedC = present.filter { d -> OutputPolicy.classify(d.type, sdk) == kind &&
                                routed.any { it.type == d.type && DeviceProfiles.addrSuffix(it.address) == DeviceProfiles.addrSuffix(d.address) } }
                                .mapNotNull { DeviceProfiles.keyOf(it, sdk, "Pixel 7") }
                            if (routedC.isNotEmpty()) assertTrue("instradata $ctx", k in routedC)
                            if (last != null && last in routedC.ifEmpty { cands }) assertEquals("ultima $ctx", last, k)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `activeKey - scenari realistici`() {
        val car = OutputDevice(10, A2DP, "Autoradio VW", "XX:XX:XX:XX:AB:CD")
        val ph = OutputDevice(11, A2DP, "WH-1000XM4", "XX:XX:XX:XX:12:34")
        val phLe = OutputDevice(12, BLE, "WH-1000XM4", "XX:XX:XX:XX:12:34")
        val wired = OutputDevice(20, WIRED, "Pixel 7", "")
        val carK = bt("Autoradio VW", "AB:CD"); val phK = bt("WH-1000XM4", "12:34")
        // A2DP + LE stesso apparecchio instradato in LE (sdk 35): chiave unica delle cuffie.
        assertEquals(phK, DeviceProfiles.activeKey(OutputKind.BLUETOOTH, listOf(RoutedOutput(BLE, "00:11:22:33:12:34")), listOf(speakerDev, ph, phLe, car), 35, carK))
        // Due BT su sdk 30 (nessun instradamento): l'ultima collegata, poi la prima.
        assertEquals(carK, DeviceProfiles.activeKey(OutputKind.BLUETOOTH, emptyList(), listOf(ph, car), 30, carK))
        assertEquals(phK, DeviceProfiles.activeKey(OutputKind.BLUETOOTH, emptyList(), listOf(ph, car), 30, null))
        // BT + cablato: il tipo decide.
        assertEquals(w(""), DeviceProfiles.activeKey(OutputKind.WIRED, emptyList(), listOf(speakerDev, wired, car), 30, carK))
        assertEquals(carK, DeviceProfiles.activeKey(OutputKind.BLUETOOTH, emptyList(), listOf(speakerDev, wired, car), 30, w("")))
        // Auto in modalità auto con BT: tipo BLUETOOTH (priorità) → chiave dell'autoradio, non CAR.
        assertEquals(OutputKind.BLUETOOTH, OutputPolicy.currentKind(listOf(A2DP, SPK), 33, carMode = true))
        // Senza BT: CAR.
        assertEquals(OutputKind.CAR, OutputPolicy.currentKind(listOf(SPK), 33, carMode = true))
        assertEquals(DeviceKey.CAR, DeviceProfiles.activeKey(OutputKind.CAR, emptyList(), listOf(speakerDev, car), 33, carK))
    }

    // ------------------------------------------------------------------
    // find / touch / put / remove
    // ------------------------------------------------------------------

    @Test
    fun `find - esatta, rinominato, ambiguo, addr vuoto, tipo diverso`() {
        val a = DeviceProfile(bt("JBL", "AB:CD"), appKey = spotify)
        val b = DeviceProfile(bt("JBL", ""), appKey = ytm)
        val c = DeviceProfile(w("JBL"), appKey = tidal)
        val book = listOf(a, b, c)
        assertEquals(a, DeviceProfiles.find(book, bt("JBL", "AB:CD")))
        assertEquals(a, DeviceProfiles.find(book, bt("JBL Flip", "AB:CD")))
        assertEquals(b, DeviceProfiles.find(book, bt("JBL", "")))
        assertNull(DeviceProfiles.find(book, bt("Altro", "")))
        assertNull(DeviceProfiles.find(book, null))
        assertEquals(c, DeviceProfiles.find(book, w("JBL")))
        assertNull(DeviceProfiles.find(book + DeviceProfile(bt("Altro", "AB:CD")), bt("Terzo", "AB:CD")))
        // Stessi 2 byte ma tipo diverso: mai.
        assertNull(DeviceProfiles.find(listOf(DeviceProfile(w("x"))), bt("x2", "AB:CD")))
    }

    @Test
    fun `touch - ordine, scrittura solo se serve, rinominato conserva le scelte`() {
        var book = emptyList<DeviceProfile>()
        var writes = 0
        fun see(k: DeviceKey) { val (b, ch) = DeviceProfiles.touch(book, k); if (ch) writes++; book = b }
        see(bt("A", "11:11")); see(bt("B", "22:22")); see(bt("B", "22:22")); see(bt("B", "22:22"))
        assertEquals(2, writes)
        see(bt("A", "11:11"))
        assertEquals(listOf(bt("B", "22:22"), bt("A", "11:11")), book.map { it.key })
        assertEquals(3, writes)
        book = DeviceProfiles.put(book, DeviceProfile(bt("B", "22:22"), false, spotify, 80, true, 5))
        see(bt("B nuovo", "22:22"))
        assertEquals(DeviceProfile(bt("B nuovo", "22:22"), false, spotify, 80, true, 5), book.last())
        assertEquals(2, book.size)
        // Altoparlante: mai.
        val (same, ch) = DeviceProfiles.touch(book, DeviceKey.SPEAKER)
        assertFalse(ch); assertTrue(same === book)
        // Già ultimo: identica (stessa istanza).
        val (b2, ch2) = DeviceProfiles.touch(book, bt("B nuovo", "22:22"))
        assertFalse(ch2); assertTrue(b2 === book)
        // CAR si ricorda.
        see(DeviceKey.CAR); assertEquals(DeviceKey.CAR, book.last().key)
    }

    @Test
    fun `touch e put - sfoltimento a 20 con altoparlante e profili personalizzati`() {
        // Altoparlante personalizzato per primo, poi 19 personalizzati: il 21° toglie il più vecchio non S.
        var book = listOf(DeviceProfile(DeviceKey.SPEAKER, appKey = ytm)) +
            (1..19).map { DeviceProfile(bt("D$it", "AA:%02d".format(it)), volumePercent = it) }
        assertEquals(20, book.size)
        val (b, ch) = DeviceProfiles.touch(book, bt("Nuovo", "FF:FF"))
        assertTrue(ch)
        assertEquals(20, b.size)
        assertEquals(DeviceKey.SPEAKER, b.first().key)
        assertFalse(b.any { it.key == bt("D1", "AA:01") })
        assertEquals(bt("Nuovo", "FF:FF"), b.last().key)
        // Con un profilo senza scelte in mezzo: tolto quello.
        book = book.toMutableList().also { it[10] = DeviceProfile(bt("Vuoto", "BB:BB")) }
        val (b3, _) = DeviceProfiles.touch(book, bt("Nuovo", "FF:FF"))
        assertFalse(b3.any { it.key == bt("Vuoto", "BB:BB") })
        assertTrue(b3.any { it.key == bt("D1", "AA:01") })
        // put di un 21° personalizzato: stesso sfoltimento, mai lui.
        val b4 = DeviceProfiles.put(book, DeviceProfile(bt("P", "CC:CC"), appKey = spotify))
        assertEquals(20, b4.size); assertEquals(bt("P", "CC:CC"), b4.last().key)
        // Il file scritto e riletto conserva l'altoparlante.
        assertEquals(DeviceKey.SPEAKER, DeviceProfileCodec.parse(DeviceProfileCodec.write(b)).first().key)
    }

    @Test
    fun `put e remove - sul posto, altoparlante senza scelte tolto anche se disattivato`() {
        val a = DeviceProfile(bt("A", "11:11")); val b = DeviceProfile(w("B"))
        val book = listOf(a, b)
        val r1 = DeviceProfiles.put(book, a.copy(volumePercent = 10))
        assertEquals(listOf(a.copy(volumePercent = 10), b), r1)
        // Rinominato da put: sostituito sul posto col nome nuovo.
        val r2 = DeviceProfiles.put(book, DeviceProfile(bt("A2", "11:11"), appKey = ytm))
        assertEquals(bt("A2", "11:11"), r2.first().key)
        assertEquals(2, r2.size)
        val withS = DeviceProfiles.put(book, DeviceProfile(DeviceKey.SPEAKER, appKey = ytm, volumePercent = 20))
        assertEquals(3, withS.size)
        assertEquals(book, DeviceProfiles.put(withS, DeviceProfile(DeviceKey.SPEAKER, enabled = false)))
        // Profilo non S senza scelte resta (con enabled vero: isDefault).
        assertEquals(3, DeviceProfiles.put(book, DeviceProfile(DeviceKey.CAR)).size)
        assertEquals(listOf(b), DeviceProfiles.remove(book, a.key))
        assertEquals(book, DeviceProfiles.remove(book, bt("A2", "11:11")))
    }

    // ------------------------------------------------------------------
    // resolve
    // ------------------------------------------------------------------

    @Test
    fun `resolve - ogni campo nullo e non nullo, ogni tipo di chiave, app installata o no`() {
        val keys = listOf(null, DeviceKey.SPEAKER, DeviceKey.CAR, bt("A", "11:11"), w(""))
        for (key in keys) for (bits in 0 until 32) for (inst in listOf(true, false)) for (sp in listOf(true, false)) {
            val p = if (key == null) null else DeviceProfile(
                key, enabled = bits and 1 == 0,
                appKey = if (bits and 2 != 0) ytm else null, volumePercent = if (bits and 4 != 0) 150 else null,
                enforceVolume = if (bits and 8 != 0) true else null, graceSec = if (bits and 16 != 0) 45 else null,
            )
            val gs = GlobalSettings(tidal, 40, false, 7, sp, false)
            val e = DeviceProfiles.resolve(p, key, gs) { inst || it == tidal }
            val ctx = "$key $bits $inst $sp"
            val speaker = key?.kind == DeviceKind.SPEAKER
            assertEquals(ctx, if (speaker) sp else p?.enabled ?: true, e.enabled)
            assertEquals(ctx, if (p?.appKey != null && inst) ytm else tidal, e.appKey)
            assertEquals(ctx, if (p?.volumePercent != null) 100 else 40, e.volumePercent)
            // «Mantieni» del profilo solo con il suo volume (correzione QA M2 del passo 2).
            assertEquals(ctx, if (p?.volumePercent != null) p.enforceVolume ?: false else false, e.enforceVolume)
            assertEquals(ctx, if (p?.graceSec != null && !speaker) 30 else 7, e.graceSeconds)
        }
        // Limiti bassi.
        val e = DeviceProfiles.resolve(DeviceProfile(bt("A", ""), volumePercent = -5, graceSec = -3), bt("A", ""), g(grace = 99))
        assertEquals(0, e.volumePercent); assertEquals(0, e.graceSeconds)
        assertEquals(30, DeviceProfiles.resolve(null, null, g(grace = 99)).graceSeconds)
    }

    // ------------------------------------------------------------------
    // gate e interazioni
    // ------------------------------------------------------------------

    @Test
    fun `gate - tutte le combinazioni e interazioni con WakePolicy, BrowserResume, PauseDetector`() {
        for (base in OutputDecision.entries) for (en in listOf(true, false)) {
            val d = DeviceProfiles.gate(base, en)
            val exp = if (base == OutputDecision.ALLOW && !en) OutputDecision.DEVICE_OFF else base
            assertEquals("$base $en", exp, d)
            if (d == OutputDecision.DEVICE_OFF) {
                assertFalse(WakePolicy.shouldHold(true, false, false, d))
                assertTrue(WakePolicy.shouldHold(true, true, false, d))
                assertEquals(ConnectDecision.CLOSE, BrowserResume.onConnected(false, true, true, d == OutputDecision.ALLOW, PlaybackPhase.STOPPED))
                assertFalse(BrowserResume.dropConfirmed(PlaybackPhase.STOPPED, true, false, false, d == OutputDecision.ALLOW, false, true))
            }
        }
        // Rilevatore: con dispositivo disattivato l'uscita conta come non ammessa → mai pausa dell'utente.
        val pd = PauseDetector()
        val allowed = OutputPolicy.isAllowedOutput(OutputKind.BLUETOOTH, ext) && false
        assertFalse(pd.onPoll(true, allowed, false, t0))
        assertFalse(pd.onPoll(false, allowed, false, t0 + 60_000))
        assertFalse(pd.hasPlayed)
        // Attesa del dispositivo che si collega anche se disattivato (la finestra si apre comunque).
        val raw = DeviceProfileCodec.write(listOf(DeviceProfile(bt("Car", "AB:CD"), enabled = false, appKey = spotify, graceSec = 0)))
        val e = eff(raw, bt("Car", "AB:CD"), g())
        assertFalse(e.enabled)
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(e.graceSeconds, listOf(e.appKey)))
    }

    @Test
    fun `altoparlante - mai DEVICE_OFF, per ogni impostazione e noisy`() {
        for (setting in OutputSetting.entries) for (noisy in listOf(0L, t0 - 1_000, t0 - 400_000)) {
            val e = DeviceProfiles.resolve(DeviceProfile(DeviceKey.SPEAKER, enabled = false), DeviceKey.SPEAKER, g(setting))
            val d = DeviceProfiles.gate(OutputPolicy.decide(OutputKind.SPEAKER, setting, noisy, t0), e.enabled)
            assertFalse("$setting $noisy", d == OutputDecision.DEVICE_OFF)
        }
    }

    @Test
    fun `senza profili - decisioni, pausa e impostazioni identiche a prima su tutte le combinazioni`() {
        for (sdk in SDKS) {
            val p = pool(sdk)
            for (mask in 0 until (1 shl p.size)) {
                val present = listOf(speakerDev) + p.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
                for (carMode in listOf(false, true)) for (setting in OutputSetting.entries) for (raw in listOf(null, "", "AMDEV1", "spazzatura")) {
                    val kind = OutputPolicy.currentKind(present.map { it.type }, sdk, carMode)
                    val key = DeviceProfiles.activeKey(kind, emptyList(), present, sdk, null)
                    for (enf in listOf(true, false)) for (grace in listOf(-1, 0, 12, 31)) {
                        val gs = g(setting, spotify, 65, enf, grace)
                        val e = eff(raw, key, gs)
                        assertEquals(EffectiveSettings(e.enabled, spotify, 65, enf, ConnectGrace.clampSeconds(grace), false), e)
                        assertEquals(OutputPolicy.isAllowedOutput(kind, setting), OutputPolicy.isAllowedOutput(kind, setting) && e.enabled)
                        for (noisy in listOf(0L, t0 - 500, t0 - 3_000, t0 - 299_000, t0 - 301_000, t0 + 5)) {
                            val before = OutputPolicy.decide(kind, setting, noisy, t0)
                            assertEquals("$sdk $mask $carMode $setting $noisy", before, DeviceProfiles.gate(before, e.enabled))
                            assertEquals(WakePolicy.shouldHold(true, false, false, before),
                                WakePolicy.shouldHold(true, false, false, DeviceProfiles.gate(before, e.enabled)))
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Una giornata (modello del servizio: lastConnected, activeKey, effective, startDecision)
    // ------------------------------------------------------------------

    private class Svc(var raw: String?, val gs: GlobalSettings, val sdk: Int) {
        var present = mutableListOf(OutputDevice(1, OutputPolicy.TYPE_BUILTIN_SPEAKER, "Pixel 7", ""))
        var routed = listOf<RoutedOutput>()
        var carMode = false
        var lastConnected: DeviceKey? = null
        var active: DeviceKey? = null
        var attemptEff: EffectiveSettings? = null
        var attempt = false
        var writes = 0
        var cancels = 0
        var kind = OutputKind.SPEAKER
        fun eff(k: DeviceKey? = active) =
            DeviceProfiles.resolve(DeviceProfiles.find(DeviceProfileCodec.parse(raw), k), k, gs)
        fun decision(now: Long, noisy: Long = 0L) =
            DeviceProfiles.gate(OutputPolicy.decide(kind, if (gs.speakerEnabled) OutputSetting.ALSO_SPEAKER else OutputSetting.EXTERNAL_ONLY, noisy, now), eff().enabled)
        fun remember(k: DeviceKey) {
            val (b, ch) = DeviceProfiles.touch(DeviceProfileCodec.parse(raw), k)
            if (ch) { raw = DeviceProfileCodec.write(b); writes++ }
        }
        fun refresh(now: Long) {
            kind = OutputPolicy.currentKind(present.map { it.type }, sdk, carMode)
            active = DeviceProfiles.activeKey(kind, routed, present, sdk, lastConnected)
            if (attempt && decision(now) != OutputDecision.ALLOW) { attempt = false; cancels++ }
            if (DeviceProfiles.cancelsAttempt(attempt, attemptEff, eff())) { attempt = false; cancels++ }
        }
        fun connect(d: OutputDevice, now: Long) {
            present.add(d)
            val k = DeviceProfiles.keyOf(d, sdk, DeviceProfiles.builtinName(present))
            k?.let { lastConnected = it }
            refresh(now)
            k?.let(::remember)
            attempt = false
        }
        fun disconnect(d: OutputDevice, now: Long) {
            present.removeAll { it.id == d.id }
            val k = DeviceProfiles.keyOf(d, sdk, DeviceProfiles.builtinName(present))
            if (k == lastConnected) lastConnected = null
            refresh(now)
        }
        fun start() { if (decision(0) == OutputDecision.ALLOW) { attempt = true; attemptEff = eff() } }
    }

    @Test
    fun `giornata - auto Spotify 80, cuffie YT Music 30, cassa disattivata, Android Auto`() {
        val carK = bt("Autoradio VW", "AB:CD"); val phK = bt("WH-1000XM4", "12:34"); val boxK = bt("JBL Flip 5", "EF:01")
        val raw = DeviceProfileCodec.write(listOf(
            DeviceProfile(carK, appKey = spotify, volumePercent = 80, enforceVolume = true, graceSec = 0),
            DeviceProfile(phK, appKey = ytm, volumePercent = 30),
            DeviceProfile(boxK, enabled = false),
        ))
        for (sdk in listOf(30, 35)) {
            val s = Svc(raw, g(ext, tidal, 50, false, 5), sdk)
            val car = OutputDevice(10, A2DP, "Autoradio VW", "XX:XX:XX:XX:AB:CD")
            val ph = OutputDevice(11, A2DP, "WH-1000XM4", "XX:XX:XX:XX:12:34")
            val box = OutputDevice(12, A2DP, "JBL Flip 5", "XX:XX:XX:XX:EF:01")
            // Mattina: cuffie.
            if (sdk >= 33) s.routed = listOf(RoutedOutput(A2DP, "00:11:22:33:12:34"))
            s.connect(ph, t0)
            assertEquals(phK, s.active); assertEquals(ytm, s.eff().appKey); assertEquals(30, s.eff().volumePercent)
            s.start(); assertTrue(s.attempt)
            // Scollegamento a metà tentativo: annullato, altoparlante in attesa.
            s.routed = emptyList(); s.disconnect(ph, t0 + 1_000)
            assertFalse(s.attempt); assertEquals(DeviceKey.SPEAKER, s.active)
            assertEquals(OutputDecision.WAIT_FOR_OUTPUT, s.decision(t0 + 2_000))
            // In auto: Spotify 80, attesa 0 → 10 s (Spotify riprende da sola).
            if (sdk >= 33) s.routed = listOf(RoutedOutput(A2DP, "00:11:22:33:AB:CD"))
            s.connect(car, t0 + 10_000)
            assertEquals(carK, s.active)
            assertEquals(EffectiveSettings(true, spotify, 80, true, 0, false), s.eff())
            assertEquals(10_000L, ConnectGrace.effectiveGraceMs(s.eff(carK).graceSeconds, listOf(spotify)))
            // Ingresso in Android Auto con BT: resta l'autoradio.
            s.carMode = true; s.refresh(t0 + 11_000); assertEquals(carK, s.active)
            // Fuori dall'auto, cassa disattivata: DEVICE_OFF, wake lock rilasciato.
            s.carMode = false; s.routed = emptyList(); s.disconnect(car, t0 + 20_000)
            if (sdk >= 33) s.routed = listOf(RoutedOutput(A2DP, "00:11:22:33:EF:01"))
            s.connect(box, t0 + 30_000)
            assertEquals(boxK, s.active)
            assertEquals(OutputDecision.DEVICE_OFF, s.decision(t0 + 40_000))
            assertFalse(WakePolicy.shouldHold(true, false, false, s.decision(t0 + 40_000)))
            s.start(); assertFalse(s.attempt)
            // Android Auto senza Bluetooth: riga C; profilo C assente → globali.
            s.routed = emptyList(); s.disconnect(box, t0 + 50_000)
            s.carMode = true; s.refresh(t0 + 60_000)
            assertEquals(DeviceKey.CAR, s.active)
            s.remember(DeviceKey.CAR)
            assertEquals(tidal, s.eff().appKey)
            assertEquals(OutputDecision.ALLOW, s.decision(t0 + 60_000))
            // Scritture: solo alla connessione di dispositivi nuovi o non ultimi, mai nei controlli.
            val w0 = s.writes
            repeat(100) { s.refresh(t0 + 70_000 + it * 30_000L); s.eff() }
            assertEquals(w0, s.writes)
            s.remember(DeviceKey.CAR); assertEquals(w0, s.writes)
        }
    }

    // ------------------------------------------------------------------
    // Regressioni dei guasti trovati nel servizio (MusicWatchdogService.kt)
    // ------------------------------------------------------------------

    /**
     * runCheck: «Mantieni il volume» non si applica con il dispositivo disattivato (DEVICE_OFF);
     * l'altoparlante con «solo esterne» (WAIT_FOR_OUTPUT) continua a mantenerlo come prima.
     */
    @Test
    fun `regressione - volume non imposto a ogni controllo sul dispositivo disattivato (runCheck)`() {
        val carK = bt("Autoradio VW", "AB:CD")
        val raw = DeviceProfileCodec.write(listOf(DeviceProfile(carK, enabled = false)))
        val e = eff(raw, carK, g(enf = true, vol = 50))
        val d = DeviceProfiles.gate(OutputPolicy.decide(OutputKind.BLUETOOTH, ext, 0L, t0), e.enabled)
        assertEquals(OutputDecision.DEVICE_OFF, d)
        assertFalse("con DEVICE_OFF il volume non va imposto", DeviceProfiles.enforcesVolume(d, e))
        // Stesso dispositivo attivo: il volume si mantiene.
        val on = eff(DeviceProfileCodec.write(listOf(DeviceProfile(carK))), carK, g(enf = true, vol = 50))
        assertTrue(DeviceProfiles.enforcesVolume(DeviceProfiles.gate(OutputPolicy.decide(OutputKind.BLUETOOTH, ext, 0L, t0), on.enabled), on))
        // Altoparlante con «solo esterne»: come prima del Piano N° 10, il volume si mantiene.
        val spk = eff(null, DeviceKey.SPEAKER, g(ext, enf = true))
        assertFalse(spk.enabled)
        val dSpk = DeviceProfiles.gate(OutputPolicy.decide(OutputKind.SPEAKER, ext, 0L, t0), spk.enabled)
        assertEquals(OutputDecision.WAIT_FOR_OUTPUT, dSpk)
        assertTrue(DeviceProfiles.enforcesVolume(dSpk, spk))
    }

    /**
     * refreshOutput: senza profili (o con le stesse scelte) un cambio della sola chiave attiva non
     * annulla il tentativo; con app o volume diversi sì.
     */
    @Test
    fun `regressione - senza profili il cambio di chiave non annulla il tentativo (refreshOutput)`() {
        val car = OutputDevice(10, A2DP, "Autoradio VW", "XX:XX:XX:XX:AB:CD")
        val ph = OutputDevice(11, A2DP, "WH-1000XM4", "XX:XX:XX:XX:12:34")
        val present = listOf(speakerDev, ph, car)
        val atStart = DeviceProfiles.activeKey(OutputKind.BLUETOOTH, listOf(RoutedOutput(A2DP, "00:11:22:33:AB:CD")), present, 34, null)
        // Instradamento vuoto per un attimo, ultima collegata sconosciuta (dopo onCreate): chiave diversa.
        val later = DeviceProfiles.activeKey(OutputKind.BLUETOOTH, emptyList(), present, 34, null)
        assertFalse(atStart == later)
        val gs = g()
        assertFalse("senza profili nessun annullamento", DeviceProfiles.cancelsAttempt(true, eff(null, atStart, gs), eff(null, later, gs)))
        // Con app diverse sui due dispositivi: annulla.
        val raw = DeviceProfileCodec.write(listOf(DeviceProfile(atStart!!, appKey = spotify), DeviceProfile(later!!, appKey = ytm)))
        assertTrue(DeviceProfiles.cancelsAttempt(true, eff(raw, atStart, gs), eff(raw, later, gs)))
    }

    /**
     * onOutputConnected / ingresso in modalità auto: un dispositivo disattivato non toglie la pausa
     * «fino alla connessione» né quella automatica, ma la finestra si apre comunque (P3).
     */
    @Test
    fun `regressione - pausa fino alla connessione non tolta da un dispositivo disattivato (onOutputConnected)`() {
        val boxK = bt("JBL Flip 5", "EF:01")
        val raw = DeviceProfileCodec.write(listOf(DeviceProfile(boxK, enabled = false)))
        val enabled = eff(raw, boxK, g(any)).enabled
        assertFalse(enabled)
        val added = ConnectGrace.classifyAdded(false, true, false)
        assertTrue(ConnectGrace.endsSnooze(added))
        assertFalse("un dispositivo disattivato non consuma la pausa", DeviceProfiles.connectEndsSnooze(ConnectGrace.endsSnooze(added), enabled))
        assertTrue(ConnectGrace.opensGrace(added))
        // Lo stesso dispositivo attivo la toglie come prima.
        assertTrue(DeviceProfiles.connectEndsSnooze(ConnectGrace.endsSnooze(added), eff(null, boxK, g(any)).enabled))
        // Android Auto senza BT con la riga «Modalità auto» disattivata: la pausa resta.
        val rawCar = DeviceProfileCodec.write(listOf(DeviceProfile(DeviceKey.CAR, enabled = false)))
        assertFalse(DeviceProfiles.connectEndsSnooze(true, eff(rawCar, DeviceKey.CAR, g()).enabled))
    }
}
