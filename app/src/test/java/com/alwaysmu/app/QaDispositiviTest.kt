package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

/**
 * QA indipendente del Piano N° 10, passo 2 (schermata «Dispositivi»): attacchi a [DeviceRows]
 * (build su rubriche casuali e limite, appChoices, parseGrace, edited con andata e ritorno dal file,
 * summary). I guasti trovati (testi uguali, segni e numeri enormi nell'attesa, «mantieni» senza volume
 * proprio) sono corretti: i test relativi sono ora regressioni con le attese giuste.
 */
class QaDispositiviTest {

    private val ytm = "com.google.android.apps.youtube.music"
    private val spotify = "com.spotify.music"
    private val tidal = "com.aspiro.tidal"
    private val radio = "com.example.radio"

    private fun b(name: String, addr: String) = DeviceKey(DeviceKind.BLUETOOTH, name, addr)
    private fun w(name: String) = DeviceKey(DeviceKind.WIRED, name, "")
    private fun p(key: DeviceKey) = DeviceProfile(key)

    /** Testo mostrato nella riga, come DevicesActivity.labelText (con testi di riserva fittizi). */
    private fun shownText(r: DeviceRow): String {
        val base = when (r.label) {
            DeviceLabel.NAME -> r.name
            DeviceLabel.UNNAMED_BT -> "<bt senza nome>"
            DeviceLabel.UNNAMED_WIRED -> "<a filo>"
            DeviceLabel.CAR -> "<auto>"
            DeviceLabel.SPEAKER -> "<altoparlante>"
        }
        val kind = "<tipo ${r.key.kind.code}>"
        return when {
            r.showKind && r.showAddr -> "$base ($kind, …${r.key.addr})"
            r.showKind -> "$base ($kind)"
            r.showAddr -> "$base (…${r.key.addr})"
            else -> base
        }
    }

    // ================= build: rubriche casuali =================

    private val names = listOf("", "JBL Flip 5", "JBL Flip 5", "WH-1000XM4", "Autoradio VW", "Pixel Buds", "a|b", "Caffè ☕", "USB-C")
    private val addrs = listOf("", "AB:CD", "12:34", "AB:CD", "00:01")

    private fun randomKey(r: Random): DeviceKey = when (r.nextInt(10)) {
        0 -> DeviceKey.SPEAKER
        1 -> DeviceKey.CAR
        2, 3 -> w(names[r.nextInt(names.size)])
        else -> b(names[r.nextInt(names.size)], addrs[r.nextInt(addrs.size)])
    }

    private fun randomProfile(r: Random): DeviceProfile = DeviceProfile(
        key = randomKey(r),
        enabled = r.nextBoolean(),
        appKey = listOf(null, DefaultMusicAppPolicy.KEY, ytm, spotify)[r.nextInt(4)],
        volumePercent = listOf(null, 0, 55, 100)[r.nextInt(4)],
        enforceVolume = listOf(null, true, false)[r.nextInt(3)],
        graceSec = listOf(null, 0, 12, 30)[r.nextInt(4)],
    )

    /** Rubrica come la legge la schermata: sempre passata per il formato del file. */
    private fun randomBook(r: Random): List<DeviceProfile> =
        DeviceProfileCodec.parse(DeviceProfileCodec.write(List(r.nextInt(0, 30)) { randomProfile(r) }))

    private fun checkInvariants(book: List<DeviceProfile>, active: DeviceKey?, speakerOn: Boolean, ctx: String) {
        val rows = DeviceRows.build(book, active, speakerOn)
        val others = book.filter { it.key.kind != DeviceKind.SPEAKER }
        assertTrue("$ctx: almeno la riga dell'altoparlante", rows.isNotEmpty())
        assertEquals("$ctx: altoparlante primo", DeviceKey.SPEAKER, rows[0].key)
        assertEquals("$ctx: etichetta altoparlante", DeviceLabel.SPEAKER, rows[0].label)
        assertEquals("$ctx: un solo altoparlante", 1, rows.count { it.key.kind == DeviceKind.SPEAKER })
        assertEquals("$ctx: nessun doppione", rows.size, rows.map { it.key }.toSet().size)
        assertEquals("$ctx: una riga per dispositivo", 1 + others.size, rows.size)
        assertTrue("$ctx: al massimo un collegato", rows.count { it.connected } <= 1)
        assertEquals("$ctx: dal più recente", others.reversed().map { it.key }, rows.drop(1).map { it.key })
        assertEquals("$ctx: enabled altoparlante", speakerOn, rows[0].enabled)
        assertEquals("$ctx: profilo altoparlante", DeviceProfiles.find(book, DeviceKey.SPEAKER), rows[0].profile)
        for (row in rows.drop(1)) {
            assertNotNull("$ctx: profilo presente", row.profile)
            assertEquals("$ctx: enabled dal profilo", row.profile!!.enabled, row.enabled)
            if (row.showAddr) {
                assertTrue("$ctx: suffisso solo con indirizzo", row.key.addr.isNotEmpty())
                assertTrue(
                    "$ctx: suffisso solo con un omonimo",
                    rows.any { it !== row && it.label == row.label && it.name == row.name },
                )
            }
            if (row.label == DeviceLabel.NAME) assertTrue("$ctx: NAME con nome", row.name.isNotEmpty())
        }
        // Collegato: la riga che find() assegna alla chiave attiva (l'altoparlante per la sua chiave).
        val expectedConnected = when {
            active == null -> null
            active.kind == DeviceKind.SPEAKER -> if (active == DeviceKey.SPEAKER) DeviceKey.SPEAKER else null
            else -> DeviceProfiles.find(book, active)?.key
        }
        assertEquals("$ctx: riga collegata", expectedConnected, rows.firstOrNull { it.connected }?.key)
    }

    @Test
    fun `build - invarianti su 3000 rubriche casuali passate dal file`() {
        val r = Random(20261207)
        repeat(3000) { i ->
            val book = randomBook(r)
            val active = when (r.nextInt(4)) {
                0 -> null
                1 -> book.randomOrNull(r)?.key
                2 -> DeviceKey.SPEAKER
                else -> randomKey(r)
            }
            checkInvariants(book, active, r.nextBoolean(), "giro $i")
        }
    }

    @Test
    fun `build - due righe con lo stesso testo visibile non devono esistere (rubriche casuali)`() {
        val r = Random(7)
        var witness: List<String>? = null
        repeat(3000) {
            val rows = DeviceRows.build(randomBook(r), null, true)
            val texts = rows.map(::shownText)
            if (texts.size != texts.toSet().size && witness == null) witness = texts
        }
        assertNull("righe indistinguibili, es. ${witness}", witness)
    }

    @Test
    fun `build - Bluetooth senza indirizzo e cuffie a filo con lo stesso nome si distinguono per il tipo`() {
        // Android 8 (indirizzo non disponibile) o file vecchio: B "JBL" senza indirizzo + USB "JBL".
        val rows = DeviceRows.build(listOf(p(b("JBL", "")), p(w("JBL"))), null, true)
        assertEquals("le due righe mostrano testi diversi", 3, rows.map(::shownText).toSet().size)
        assertTrue(rows.drop(1).all { it.showKind && !it.showAddr })
        assertTrue(shownText(rows[1]) != shownText(rows[2]))
    }

    // ================= build: casi limite =================

    @Test
    fun `build - rubrica vuota - solo altoparlante, senza profilo, collegato solo se attivo`() {
        for (on in listOf(true, false)) {
            val rows = DeviceRows.build(emptyList(), DeviceKey.SPEAKER, on)
            assertEquals(1, rows.size)
            assertTrue(rows[0].connected)
            assertNull(rows[0].profile)
            assertEquals(on, rows[0].enabled)
            assertFalse(rows[0].showAddr)
            assertEquals("", rows[0].name)
        }
        assertFalse(DeviceRows.build(emptyList(), null, true)[0].connected)
        assertFalse(DeviceRows.build(emptyList(), DeviceKey.CAR, true)[0].connected)
    }

    @Test
    fun `build - 20 dispositivi piu altoparlante in ogni posizione`() {
        val devices = (1..20).map { p(b("Cassa $it", "%02X:%02X".format(it, it))) }
        val sp = DeviceProfile(DeviceKey.SPEAKER, enabled = false, appKey = tidal)
        for (pos in 0..20) {
            val book = devices.toMutableList().apply { add(pos, sp) }
            val rows = DeviceRows.build(book, devices[7].key, speakerEnabled = true)
            assertEquals(21, rows.size)
            assertEquals(DeviceKey.SPEAKER, rows[0].key)
            assertEquals(sp, rows[0].profile)
            assertTrue("en del file ignorato per S", rows[0].enabled)
            assertEquals(devices.reversed().map { it.key }, rows.drop(1).map { it.key })
            assertEquals(listOf(devices[7].key), rows.filter { it.connected }.map { it.key })
        }
    }

    @Test
    fun `build - 20 dispositivi dal file - il formato ne tiene al massimo 20 piu nessun altoparlante perso`() {
        val book = (1..25).map { p(b("Cassa $it", "%02X:%02X".format(it, it))) }
        val parsed = DeviceProfileCodec.parse(DeviceProfileCodec.write(book))
        assertEquals(20, parsed.size)
        val rows = DeviceRows.build(parsed, null, false)
        assertEquals(21, rows.size)
        assertEquals("Cassa 25", rows[1].name)
        assertEquals("Cassa 6", rows[20].name)
    }

    @Test
    fun `build - rinominato - la riga salvata risulta collegata col vecchio nome`() {
        val old = p(b("Vecchio nome", "AB:CD"))
        val rows = DeviceRows.build(listOf(p(w("USB")), old), b("Nuovo nome", "AB:CD"), true)
        val connected = rows.filter { it.connected }
        assertEquals(1, connected.size)
        assertEquals(old.key, connected[0].key)
        assertEquals("Vecchio nome", connected[0].name)
    }

    @Test
    fun `build - rinominato ambiguo (due con gli stessi 2 byte) - nessuno collegato`() {
        val rows = DeviceRows.build(listOf(p(b("A", "AB:CD")), p(b("B", "AB:CD"))), b("C", "AB:CD"), true)
        assertEquals(0, rows.count { it.connected })
        // Nomi diversi: nessun suffisso.
        assertFalse(rows.any { it.showAddr })
    }

    @Test
    fun `build - nomi uguali con e senza indirizzo`() {
        val withA = p(b("JBL Flip 5", "AB:CD"))
        val withB = p(b("JBL Flip 5", "12:34"))
        val noAddr = p(b("JBL Flip 5", ""))
        val rows = DeviceRows.build(listOf(withA, noAddr, withB), null, true)
        val byKey = rows.associateBy { it.key }
        assertTrue(byKey.getValue(withA.key).showAddr)
        assertTrue(byKey.getValue(withB.key).showAddr)
        assertFalse("senza indirizzo non c'è suffisso", byKey.getValue(noAddr.key).showAddr)
        assertEquals(4, rows.map(::shownText).toSet().size)
        // Solo uno con indirizzo e uno senza: suffisso solo su quello con indirizzo, testi diversi.
        val two = DeviceRows.build(listOf(withA, noAddr), null, true)
        assertEquals(listOf(DeviceKey.SPEAKER, noAddr.key, withA.key), two.map { it.key })
        assertEquals(listOf(false, false, true), two.map { it.showAddr })
        assertEquals(3, two.map(::shownText).toSet().size)
    }

    @Test
    fun `build - chiave attiva con indirizzo nuovo e omonimo senza indirizzo - collegato quello vecchio`() {
        val legacy = p(b("JBL", ""))
        val rows = DeviceRows.build(listOf(legacy, p(b("JBL", "AB:CD"))), b("JBL", "99:99"), true)
        // find: nessuno con 99:99 → il JBL salvato sotto Android 9 (regola di passo 1).
        assertEquals(listOf(legacy.key), rows.filter { it.connected }.map { it.key })
    }

    @Test
    fun `build - Bluetooth senza nome, cablato senza nome, riga C`() {
        val bt = p(b("", "AB:CD"))
        val bt2 = p(b("", "12:34"))
        val btNoAddr = p(b("", ""))
        val wired = p(w(""))
        val car = p(DeviceKey.CAR)
        val rows = DeviceRows.build(listOf(bt, bt2, btNoAddr, wired, car), DeviceKey.CAR, true)
        val byKey = rows.associateBy { it.key }
        assertEquals(DeviceLabel.UNNAMED_BT, byKey.getValue(bt.key).label)
        assertEquals(DeviceLabel.UNNAMED_BT, byKey.getValue(btNoAddr.key).label)
        assertEquals(DeviceLabel.UNNAMED_WIRED, byKey.getValue(wired.key).label)
        assertEquals(DeviceLabel.CAR, byKey.getValue(car.key).label)
        assertTrue("due BT senza nome con indirizzo: suffisso", byKey.getValue(bt.key).showAddr)
        assertTrue(byKey.getValue(bt2.key).showAddr)
        assertFalse(byKey.getValue(car.key).showAddr)
        assertTrue(byKey.getValue(car.key).connected)
        assertEquals(1, rows.count { it.connected })
        assertEquals(rows.size, rows.map(::shownText).toSet().size)
    }

    @Test
    fun `build - profilo attivo non nel file e activeKey null - nessuno collegato`() {
        val book = listOf(p(b("A", "11:11")), p(w("USB")))
        assertEquals(0, DeviceRows.build(book, b("Z", "99:99"), true).count { it.connected })
        assertEquals(0, DeviceRows.build(book, w("Altro"), true).count { it.connected })
        assertEquals(0, DeviceRows.build(book, DeviceKey.CAR, true).count { it.connected })
        assertEquals(0, DeviceRows.build(book, null, true).count { it.connected })
        assertEquals(0, DeviceRows.build(book, DeviceKey(DeviceKind.SPEAKER, "strano", ""), true).count { it.connected })
    }

    @Test
    fun `build - altoparlante attivo e profilo S nel file - collegato solo S`() {
        val book = listOf(p(b("A", "11:11")), DeviceProfile(DeviceKey.SPEAKER, appKey = ytm))
        val rows = DeviceRows.build(book, DeviceKey.SPEAKER, false)
        assertEquals(listOf(DeviceKey.SPEAKER), rows.filter { it.connected }.map { it.key })
        assertFalse(rows[0].enabled)
    }

    // ================= appChoices =================

    @Test
    fun `appChoices - null sempre primo e una sola volta, nessun doppione`() {
        val r = Random(42)
        val pool = listOf(ytm, spotify, tidal, radio)
        repeat(2000) {
            val installed = List(r.nextInt(0, 7)) { pool[r.nextInt(pool.size)] }
            val global = pool[r.nextInt(pool.size)]
            val profile = listOf(null, ytm, radio, "com.uninstalled.app")[r.nextInt(4)]
            val c = DeviceRows.appChoices(installed, global, profile)
            assertNull(c.first())
            assertEquals(1, c.count { it == null })
            assertEquals(c.size, c.toSet().size)
            assertTrue(global in c)
            if (profile != null) assertTrue(profile in c)
            assertTrue(c.containsAll(installed))
            // Ordine: predefinita dopo la generale, poi le installate
            // nell'ordine dato, prima di globale e profilo fuori elenco.
            assertEquals(DefaultMusicAppPolicy.KEY, c[1])
            assertEquals(installed.distinct(), c.drop(2).take(installed.distinct().size))
        }
    }

    @Test
    fun `appChoices - liste vuote e casi singoli`() {
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, spotify), DeviceRows.appChoices(emptyList(), spotify, null))
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, spotify), DeviceRows.appChoices(emptyList(), spotify, spotify))
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, spotify, radio), DeviceRows.appChoices(emptyList(), spotify, radio))
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, ytm, spotify), DeviceRows.appChoices(listOf(ytm, spotify, ytm), ytm, spotify))
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, ytm, radio, tidal), DeviceRows.appChoices(listOf(ytm), radio, tidal))
    }

    // ================= parseGrace =================

    @Test
    fun `parseGrace - vuoto, spazi, 0, 30, 31, 99`() {
        assertEquals(null to false, DeviceRows.parseGrace(""))
        assertEquals(null to false, DeviceRows.parseGrace("   "))
        assertEquals(null to false, DeviceRows.parseGrace("\t\n"))
        assertEquals(0 to false, DeviceRows.parseGrace("0"))
        assertEquals(0 to false, DeviceRows.parseGrace("00"))
        assertEquals(30 to false, DeviceRows.parseGrace("30"))
        assertEquals(30 to true, DeviceRows.parseGrace("31"))
        assertEquals(30 to true, DeviceRows.parseGrace("99"))
        assertEquals(12 to false, DeviceRows.parseGrace(" 12 "))
        assertEquals(7 to false, DeviceRows.parseGrace(" 7 "))
        assertEquals(null to false, DeviceRows.parseGrace("1 2"))
        assertEquals(null to false, DeviceRows.parseGrace("12a"))
        assertEquals(null to false, DeviceRows.parseGrace("1.5"))
        assertEquals(null to false, DeviceRows.parseGrace("a"))
    }

    @Test
    fun `parseGrace - segni - testo non valido, mai «limitato»`() {
        // Con inputType=number non si digitano segni; se arrivassero valgono come testo non valido
        // (come le impostazioni generali), mai «L'attesa massima è 30 s» (correzione QA M5).
        assertEquals(null to false, DeviceRows.parseGrace("-5"))
        assertEquals(null to false, DeviceRows.parseGrace("-0"))
        assertEquals(null to false, DeviceRows.parseGrace("+5"))
        assertEquals(null to false, DeviceRows.parseGrace("-"))
        assertEquals(null to false, DeviceRows.parseGrace("+"))
    }

    @Test
    fun `parseGrace - cifre non ASCII accettate come numeri`() {
        // Kotlin toIntOrNull usa Character.digit: cifre arabo-indiane e a larghezza piena valgono.
        assertEquals(12 to false, DeviceRows.parseGrace("١٢"))
        assertEquals(30 to true, DeviceRows.parseGrace("٤٥"))
        assertEquals(12 to false, DeviceRows.parseGrace("１２"))
    }

    @Test
    fun `parseGrace - numero enorme va limitato a 30, non tornare alle impostazioni generali`() {
        // Contratto: solo cifre → al massimo 30 s, anche oltre Int (correzione QA M4).
        assertEquals(30 to true, DeviceRows.parseGrace("2147483647"))
        assertEquals(30 to true, DeviceRows.parseGrace("99999999999"))
    }

    // ================= edited + andata e ritorno dal file =================

    private fun roundTrip(book: List<DeviceProfile>, edited: DeviceProfile): DeviceProfile? =
        DeviceProfiles.find(DeviceProfileCodec.parse(DeviceProfileCodec.write(DeviceProfiles.put(book, edited))), edited.key)

    @Test
    fun `edited - ogni combinazione, poi put + write + parse uguale`() {
        val keys = listOf(b("JBL Flip 5", "AB:CD"), b("", ""), w("USB-C"), w(""), DeviceKey.CAR, b("a|b ☕", "12:34"))
        val starts = listOf<(DeviceKey) -> DeviceProfile>(
            { DeviceProfile(it) },
            { DeviceProfile(it, enabled = false, appKey = tidal, volumePercent = 10, enforceVolume = true, graceSec = 5) },
        )
        var n = 0
        for (k in keys) for (s in starts) for (app in listOf(null, ytm, radio)) for (own in listOf(true, false))
            for (vol in listOf(-50, 0, 1, 99, 100, 101, Int.MAX_VALUE, Int.MIN_VALUE)) for (enf in listOf(true, false))
                for (grace in listOf(null, -1, 0, 15, 30, 31, Int.MAX_VALUE)) {
                    val base = s(k)
                    val e = DeviceRows.edited(base, app, own, vol, enf, grace, null)
                    val ctx = "k=$k own=$own vol=$vol enf=$enf grace=$grace"
                    assertEquals(ctx, base.key, e.key)
                    assertEquals(ctx, base.enabled, e.enabled)
                    assertEquals(ctx, app, e.appKey)
                    if (own) {
                        assertEquals(ctx, vol.coerceIn(0, 100), e.volumePercent)
                        assertEquals(ctx, enf, e.enforceVolume)
                    } else {
                        assertNull(ctx, e.volumePercent)
                        // «Solo all'avvio / sempre» è del profilo anche senza volume proprio (Piano N° 11).
                        assertEquals(ctx, enf, e.enforceVolume)
                    }
                    assertEquals(ctx, grace?.coerceIn(0, 30), e.graceSec)
                    val book = listOf(p(w("altro")), base, p(b("ultimo", "99:99")))
                    assertEquals(ctx, e, roundTrip(book, e))
                    // Sul posto: l'ordine della rubrica non cambia.
                    val after = DeviceProfileCodec.parse(DeviceProfileCodec.write(DeviceProfiles.put(book, e)))
                    assertEquals(ctx, book.map { it.key }, after.map { it.key })
                    n++
                }
        assertTrue(n > 1000)
    }

    @Test
    fun `edited - altoparlante - niente attesa, senza scelte la riga S esce dal file`() {
        val sp = DeviceProfile(DeviceKey.SPEAKER, enabled = false, appKey = ytm, volumePercent = 40, enforceVolume = true)
        val book = listOf(p(b("A", "11:11")), sp)
        val e = DeviceRows.edited(sp, spotify, true, 70, false, 25, null)
        assertNull("altoparlante senza attesa propria", e.graceSec)
        assertEquals(spotify, e.appKey)
        assertEquals(e, roundTrip(book, e))
        val cleared = DeviceRows.edited(sp, null, false, 70, null, 25, null)
        assertTrue(cleared.appKey == null && cleared.volumePercent == null && cleared.enforceVolume == null && cleared.graceSec == null)
        val parsed = DeviceProfileCodec.parse(DeviceProfileCodec.write(DeviceProfiles.put(book, cleared)))
        assertNull(DeviceProfiles.find(parsed, DeviceKey.SPEAKER))
        assertEquals(1, parsed.size)
        // Senza profilo la riga S esiste comunque e dice «come le generali».
        val row = DeviceRows.build(parsed, null, true)[0]
        assertTrue(DeviceRows.summary(row).isGlobal)
    }

    @Test
    fun `edited - enforce senza volume proprio resta la scelta del profilo`() {
        val e = DeviceRows.edited(DeviceProfile(w("USB"), volumePercent = 30, enforceVolume = true), null, false, 30, true, null, null)
        assertNull(e.volumePercent)
        assertEquals(true, e.enforceVolume)
        assertFalse(e.isDefault)
    }

    @Test
    fun `edited - dispositivo nuovo (dimenticato mentre il dialogo era aperto) torna in fondo, rubrica piena sfoltita`() {
        val full = (1..20).map { p(b("Cassa $it", "%02X:%02X".format(it, it))) }
        val ghost = DeviceProfile(b("Fantasma", "FE:FE"))
        val e = DeviceRows.edited(ghost, ytm, true, 50, true, 10, null)
        val after = DeviceProfileCodec.parse(DeviceProfileCodec.write(DeviceProfiles.put(full, e)))
        assertEquals(20, after.size)
        assertEquals(e, after.last())
        assertNull("via il più vecchio senza scelte", DeviceProfiles.find(after, full[0].key))
    }

    // ================= summary =================

    @Test
    fun `summary - ogni combinazione di campi e di tipo`() {
        val keys = listOf(DeviceKey.SPEAKER, DeviceKey.CAR, b("X", "AB:CD"), w("Y"))
        var n = 0
        for (k in keys) for (en in listOf(true, false)) for (app in listOf(null, ytm))
            for (vol in listOf(null, 0, 100)) for (enf in listOf(null, true, false)) for (grace in listOf(null, 0, 30))
                for (speakerOn in listOf(true, false)) {
                    val prof = DeviceProfile(k, en, app, vol, enf, grace)
                    val row = DeviceRows.build(listOf(prof), null, speakerOn).first { it.key == k }
                    val s = DeviceRows.summary(row)
                    val speaker = k.kind == DeviceKind.SPEAKER
                    val ctx = "$prof speakerOn=$speakerOn"
                    val off = if (speaker) !speakerOn else !en
                    assertEquals(ctx, off, s.off)
                    assertEquals(ctx, app, s.appKey)
                    assertEquals(ctx, vol, s.volumePercent)
                    assertEquals(ctx, enf == true, s.keepVolume)
                    assertEquals(ctx, enf, s.enforceVolume)
                    assertEquals(ctx, if (speaker) null else grace, s.graceSec)
                    if (off) assertFalse("$ctx: spento prima di tutto", s.isGlobal)
                    else assertEquals(ctx, app == null && vol == null && enf == null && (speaker || grace == null), s.isGlobal)
                    n++
                }
        assertTrue(n > 500)
    }

    @Test
    fun `summary - altoparlante senza profilo - acceso globale, spento off`() {
        val on = DeviceRows.summary(DeviceRows.build(emptyList(), null, true)[0])
        assertTrue(on.isGlobal)
        assertFalse(on.off)
        val off = DeviceRows.summary(DeviceRows.build(emptyList(), null, false)[0])
        assertTrue(off.off)
        assertFalse(off.isGlobal)
    }

    @Test
    fun `summary - mantieni senza volume proprio - la riga dice generali e il servizio usa il mantieni generale`() {
        // Riga valida per il formato (enf=1 con vol=-): il codec l'accetta, resolve la usa.
        val raw = "AMDEV1\nW||1|-|-|1|-|USB"
        val book = DeviceProfileCodec.parse(raw)
        assertEquals(1, book.size)
        val row = DeviceRows.build(book, null, true)[1]
        val s = DeviceRows.summary(row)
        val g = GlobalSettings(spotify, 50, enforceVolume = false, graceSeconds = 5, speakerEnabled = true, openAppFirst = false)
        val eff = DeviceProfiles.resolve(row.profile, row.key, g)
        val differsFromGlobal = eff.enforceVolume != g.enforceVolume
        assertFalse(
            "la riga mostra «Come le impostazioni generali» ma mantieni=${eff.enforceVolume} ≠ generale=${g.enforceVolume}",
            s.isGlobal && differsFromGlobal,
        )
    }

    @Test
    fun `summary - riassunto coerente con resolve su rubriche casuali (dispositivo acceso, app installate)`() {
        val r = Random(99)
        val g = GlobalSettings(spotify, 50, enforceVolume = false, graceSeconds = 5, speakerEnabled = true, openAppFirst = false)
        var bad: String? = null
        repeat(3000) {
            for (row in DeviceRows.build(randomBook(r), null, true)) {
                val s = DeviceRows.summary(row)
                if (s.off || !s.isGlobal) continue
                val eff = DeviceProfiles.resolve(row.profile, row.key, g)
                val global = DeviceProfiles.resolve(null, row.key, g)
                if (eff != global && bad == null) bad = "${row.profile} → $eff invece di $global"
            }
        }
        assertNull("riga «come le generali» con impostazioni diverse: $bad", bad)
    }

    // ================= interruttore (stessa sequenza di DevicesActivity.setDeviceEnabled) =================

    @Test
    fun `interruttore - spento e riacceso cambia solo enabled e conserva posto e scelte`() {
        val target = DeviceProfile(b("Cassa", "33:33"), appKey = ytm, volumePercent = 20, enforceVolume = true, graceSec = 9)
        val book = listOf(p(w("USB")), target, p(b("Ultima", "44:44")))
        fun toggle(raw: String, key: DeviceKey, on: Boolean): String {
            val bk = DeviceProfileCodec.parse(raw)
            val base = DeviceProfiles.find(bk, key) ?: DeviceProfile(key)
            return DeviceProfileCodec.write(DeviceProfiles.put(bk, base.copy(enabled = on)))
        }
        val raw0 = DeviceProfileCodec.write(book)
        val off = DeviceProfileCodec.parse(toggle(raw0, target.key, false))
        assertEquals(target.copy(enabled = false), off[1])
        assertEquals(book.map { it.key }, off.map { it.key })
        val rows = DeviceRows.build(off, null, true)
        assertFalse(rows.first { it.key == target.key }.enabled)
        assertTrue(DeviceRows.summary(rows.first { it.key == target.key }).off)
        val on = DeviceProfileCodec.parse(toggle(DeviceProfileCodec.write(off), target.key, true))
        assertEquals(book, on)
    }

    @Test
    fun `interruttore - chiave rinominata nel frattempo dal servizio - aggiorna il profilo rinominato senza doppioni`() {
        val stale = b("Vecchio", "AB:CD")
        val renamed = DeviceProfile(b("Nuovo", "AB:CD"), appKey = ytm)
        val book = listOf(renamed)
        val base = DeviceProfiles.find(book, stale) ?: DeviceProfile(stale)
        val after = DeviceProfileCodec.parse(DeviceProfileCodec.write(DeviceProfiles.put(book, base.copy(enabled = false))))
        assertEquals(listOf(renamed.copy(enabled = false)), after)
    }

    @Test
    fun `dimentica - chiave rinominata nel frattempo - toglie il profilo rinominato`() {
        val stale = b("Vecchio", "AB:CD")
        val book = listOf(p(w("USB")), DeviceProfile(b("Nuovo", "AB:CD"), appKey = ytm))
        val stored = DeviceProfiles.find(book, stale)?.key ?: stale
        val after = DeviceProfiles.remove(book, stored)
        assertEquals(listOf(w("USB")), after.map { it.key })
    }

    @Test
    fun `nomi illegali per XML e lunghi - riga mostrata uguale a quella riletta`() {
        val ugly = "Cassa\u0000\u0007￾  " + "x".repeat(60) + "\uD83C"
        val parsed = DeviceProfileCodec.parse(DeviceProfileCodec.write(listOf(p(b(ugly, "AB:CD")))))
        assertEquals(1, parsed.size)
        val row = DeviceRows.build(parsed, null, true)[1]
        assertTrue(row.name.length <= DeviceProfiles.MAX_NAME)
        assertFalse(row.name.any { it.isISOControl() || it == '￾' || it == '￿' })
        assertFalse(row.name.last().isHighSurrogate())
        if (row.name.isEmpty()) fail("nome non vuoto atteso")
    }

    // ================= tetto al volume (Piano N° 29) =================

    @Test
    fun `tetto - edited put write parse uguale per esterne e altoparlante, tolto il tetto formato giù`() {
        var book = listOf(p(w("USB")), DeviceProfile(DeviceKey.SPEAKER, volumePercent = 20))
        val usb = DeviceRows.edited(
            book[0], null, volumeOwn = true, volume = 80, enforce = false, grace = null,
            openAppFirst = null, maxVolumePercent = 50,
        )
        book = DeviceProfiles.put(book, usb)
        val sp = DeviceRows.edited(
            book[1], null, volumeOwn = true, volume = 20, enforce = false, grace = null,
            openAppFirst = null, maxVolumePercent = 30,
        )
        book = DeviceProfiles.put(book, sp)
        val raw = DeviceProfileCodec.write(book)
        assertTrue(raw.startsWith("AMDEV4\n"))
        assertEquals(book, DeviceProfileCodec.parse(raw))
        // Tolti entrambi i tetti dal dialogo: si torna al formato senza tetto, scelte intatte.
        val noCap = book.map {
            DeviceRows.edited(
                it, it.appKey, volumeOwn = it.volumePercent != null, volume = it.volumePercent ?: 0,
                enforce = it.enforceVolume, grace = it.graceSec, openAppFirst = it.openAppFirst,
                askOnConnect = it.askOnConnect, maxVolumePercent = null,
            )
        }
        assertTrue(DeviceProfileCodec.write(noCap).startsWith("AMDEV1\n"))
        assertEquals(noCap, DeviceProfileCodec.parse(DeviceProfileCodec.write(noCap)))
    }

    @Test
    fun `tetto - summary e resolve coerenti, volume effettivo mai sopra il tetto`() {
        val g = GlobalSettings(ytm, 70, false, 10, speakerEnabled = true, openAppFirst = false)
        for (cap in listOf(null, 0, 30, 70, 100)) for (own in listOf(null, 20, 90)) {
            val profile = DeviceProfile(w("USB"), volumePercent = own, maxVolumePercent = cap)
            val row = DeviceRows.build(listOf(profile), null, speakerEnabled = true)[1]
            val summary = DeviceRows.summary(row)
            assertEquals("cap=$cap own=$own", cap, summary.maxVolumePercent)
            assertEquals("cap=$cap own=$own", cap == null && own == null, summary.isGlobal)
            val eff = DeviceProfiles.resolve(profile, w("USB"), g)
            assertEquals("cap=$cap own=$own", cap, eff.maxVolumePercent)
            assertEquals("cap=$cap own=$own", minOf(own ?: 70, cap ?: 100), eff.volumePercent)
            if (cap != null) assertTrue("cap=$cap own=$own", eff.volumePercent <= cap)
        }
    }

    @Test
    fun `tetto - sequenza di controlli simulata, alza a mano riabbassato, sotto rispettato, chiamata e spento no`() {
        // Simula runCheck: enforce spento, tetto 50% su indice massimo 15 (indice 8),
        // volume scelto 80 già limitato a 50 da resolve.
        val g = GlobalSettings(ytm, 80, false, 10, speakerEnabled = true, openAppFirst = false)
        val eff = DeviceProfiles.resolve(DeviceProfile(w("USB"), maxVolumePercent = 50), w("USB"), g)
        assertEquals(50, eff.volumePercent)
        val capIndex = VolumeMath.indexFor(eff.maxVolumePercent!!, 15)
        var current = VolumeMath.indexFor(eff.volumePercent, 15)
        var state = VolumeOverridePolicy.onApplied(
            VolumeOverridePolicy.plan(VolumeOverrideState(), w("USB"), 1L, current, 0).state
        )
        fun check(decision: OutputDecision, inCall: Boolean) {
            if (DeviceProfiles.capsVolume(decision, eff, inCall) && current > capIndex) {
                current = capIndex // applyVolume(tetto) riuscito
                state = VolumeOverridePolicy.onCapped(state, capIndex)
            }
        }
        // Alzato a mano sopra il tetto: al controllo si riabbassa, anche in pausa (ALLOW resta).
        current = 14
        check(OutputDecision.ALLOW, inCall = false)
        assertEquals(capIndex, current)
        // In chiamata o squillo, dispositivo spento, attesa uscita, noisy: il tetto non tocca nulla.
        for ((decision, inCall) in listOf(
            OutputDecision.ALLOW to true,
            OutputDecision.DEVICE_OFF to false,
            OutputDecision.WAIT_FOR_OUTPUT to false,
            OutputDecision.HOLD_AFTER_NOISY to false,
        )) {
            current = 14
            check(decision, inCall)
            assertEquals("$decision inCall=$inCall", 14, current)
        }
        // Abbassato a mano sotto il tetto: resta, il tetto non alza mai.
        current = 3
        check(OutputDecision.ALLOW, inCall = false)
        assertEquals(3, current)
        assertFalse(VolumeOverridePolicy.plan(state, w("USB"), 1L, capIndex, current).shouldApply)
    }
}
