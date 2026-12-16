package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Schermata «Dispositivi» (Piano N° 10, passo 2): righe, scelte dell'app, attesa, profilo modificato, riassunto. */
class DeviceRowsTest {

    private val ytm = "com.google.android.apps.youtube.music"
    private val spotify = "com.spotify.music"
    private val tidal = "com.aspiro.tidal"
    private val other = "com.example.radio"

    private fun b(name: String, addr: String) = DeviceKey(DeviceKind.BLUETOOTH, name, addr)
    private fun w(name: String) = DeviceKey(DeviceKind.WIRED, name, "")
    private fun p(key: DeviceKey) = DeviceProfile(key)

    // ---------- build ----------

    @Test
    fun `build - altoparlante sempre primo, poi dal più recente`() {
        val cuffie = b("WH-1000XM4", "12:34")
        val auto = b("Autoradio VW", "AB:CD")
        val book = listOf(p(w("USB-C")), p(DeviceKey.CAR), p(cuffie), p(auto))
        val rows = DeviceRows.build(book, null, speakerEnabled = false)
        assertEquals(
            listOf(DeviceKey.SPEAKER, auto, cuffie, DeviceKey.CAR, w("USB-C")),
            rows.map { it.key },
        )
    }

    @Test
    fun `build - riga dell'altoparlante anche con il file vuoto, senza profilo`() {
        val rows = DeviceRows.build(emptyList(), null, speakerEnabled = true)
        assertEquals(1, rows.size)
        assertEquals(DeviceKey.SPEAKER, rows[0].key)
        assertEquals(DeviceLabel.SPEAKER, rows[0].label)
        assertNull(rows[0].profile)
    }

    @Test
    fun `build - profilo dell'altoparlante salvato in mezzo usato nella prima riga, mai doppio`() {
        val sp = DeviceProfile(DeviceKey.SPEAKER, appKey = ytm, volumePercent = 20)
        val book = listOf(p(b("A", "11:11")), sp, p(b("B", "22:22")))
        val rows = DeviceRows.build(book, null, speakerEnabled = true)
        assertEquals(3, rows.size)
        assertEquals(DeviceKey.SPEAKER, rows[0].key)
        assertEquals(sp, rows[0].profile)
        assertEquals(1, rows.count { it.key.kind == DeviceKind.SPEAKER })
    }

    @Test
    fun `build - enabled dell'altoparlante = «Avvia la musica su», degli altri il profilo`() {
        val off = DeviceProfile(b("Cassa", "33:33"), enabled = false)
        // Il campo en della riga S è ignorato: conta l'impostazione.
        val sp = DeviceProfile(DeviceKey.SPEAKER, enabled = false, appKey = ytm)
        val on = DeviceRows.build(listOf(off, sp), null, speakerEnabled = true)
        assertTrue(on[0].enabled)
        assertFalse(on.first { it.key == off.key }.enabled)
        val offRows = DeviceRows.build(listOf(off), null, speakerEnabled = false)
        assertFalse(offRows[0].enabled)
    }

    @Test
    fun `build - collegato solo il dispositivo attivo`() {
        val cuffie = b("WH-1000XM4", "12:34")
        val auto = b("Autoradio VW", "AB:CD")
        val rows = DeviceRows.build(listOf(p(cuffie), p(auto)), cuffie, speakerEnabled = false)
        assertEquals(listOf(false, false, true), rows.map { it.connected })
        val spk = DeviceRows.build(listOf(p(cuffie)), DeviceKey.SPEAKER, speakerEnabled = false)
        assertEquals(listOf(true, false), spk.map { it.connected })
        val none = DeviceRows.build(listOf(p(cuffie)), null, speakerEnabled = false)
        assertTrue(none.none { it.connected })
    }

    @Test
    fun `build - collegato anche se rinominato (stesso indirizzo)`() {
        val old = b("Vecchio nome", "AB:CD")
        val rows = DeviceRows.build(listOf(p(old)), b("Nuovo nome", "AB:CD"), speakerEnabled = false)
        assertTrue(rows.first { it.key == old }.connected)
    }

    @Test
    fun `build - etichette per nomi vuoti e modalità auto`() {
        val book = listOf(p(b("", "11:22")), p(w("")), p(DeviceKey.CAR), p(b("JBL", "33:44")))
        val rows = DeviceRows.build(book, null, speakerEnabled = false).associateBy { it.key }
        assertEquals(DeviceLabel.UNNAMED_BT, rows.getValue(b("", "11:22")).label)
        assertEquals(DeviceLabel.UNNAMED_WIRED, rows.getValue(w("")).label)
        assertEquals(DeviceLabel.CAR, rows.getValue(DeviceKey.CAR).label)
        assertEquals(DeviceLabel.NAME, rows.getValue(b("JBL", "33:44")).label)
        assertEquals("JBL", rows.getValue(b("JBL", "33:44")).name)
        assertEquals(DeviceLabel.SPEAKER, rows.getValue(DeviceKey.SPEAKER).label)
    }

    @Test
    fun `build - due casse con lo stesso nome mostrano il suffisso, le altre no`() {
        val c1 = b("JBL Flip 5", "11:11")
        val c2 = b("JBL Flip 5", "22:22")
        val solo = b("WH-1000XM4", "33:33")
        val rows = DeviceRows.build(listOf(p(c1), p(c2), p(solo)), null, speakerEnabled = false).associateBy { it.key }
        assertTrue(rows.getValue(c1).showAddr)
        assertTrue(rows.getValue(c2).showAddr)
        assertFalse(rows.getValue(solo).showAddr)
        assertFalse(rows.getValue(DeviceKey.SPEAKER).showAddr)
    }

    @Test
    fun `build - suffisso anche per due Bluetooth senza nome, mai senza indirizzo`() {
        val n1 = b("", "11:11")
        val n2 = b("", "22:22")
        val w1 = w("USB")
        val w2 = w("usb-dup")
        val rows = DeviceRows.build(listOf(p(n1), p(n2), p(w1), p(w2)), null, speakerEnabled = false)
            .associateBy { it.key }
        assertTrue(rows.getValue(n1).showAddr)
        assertTrue(rows.getValue(n2).showAddr)
        // Senza indirizzo (cablate) niente suffisso, anche con nomi uguali.
        val same = DeviceRows.build(listOf(p(w("")), p(b("", ""))), null, speakerEnabled = false)
        assertTrue(same.none { it.showAddr })
    }

    @Test
    fun `build - stesso nome e tipo diverso mostrano il tipo, non l'indirizzo`() {
        val bt = b("JBL", "AB:CD")
        val wired = w("JBL")
        val rows = DeviceRows.build(listOf(p(bt), p(wired), p(b("Altro", "11:11"))), null, speakerEnabled = false)
            .associateBy { it.key }
        assertTrue(rows.getValue(bt).showKind)
        assertTrue(rows.getValue(wired).showKind)
        assertFalse(rows.getValue(bt).showAddr)
        assertFalse(rows.getValue(b("Altro", "11:11")).showKind)
        assertFalse(rows.getValue(DeviceKey.SPEAKER).showKind)
        // Due Bluetooth «JBL» e un cablato «JBL»: i Bluetooth hanno tipo e indirizzo.
        val bt2 = b("JBL", "12:34")
        val three = DeviceRows.build(listOf(p(bt), p(bt2), p(wired)), null, speakerEnabled = false).associateBy { it.key }
        assertTrue(three.getValue(bt).showKind && three.getValue(bt).showAddr)
        assertTrue(three.getValue(bt2).showKind && three.getValue(bt2).showAddr)
        assertTrue(three.getValue(wired).showKind)
        assertFalse(three.getValue(wired).showAddr)
    }

    // ---------- appChoices ----------

    @Test
    fun `appChoices - generale (null), predefinita in testa, poi le note installate, senza doppioni`() {
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, spotify, ytm), DeviceRows.appChoices(listOf(spotify, ytm), ytm, null))
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, spotify, ytm), DeviceRows.appChoices(listOf(spotify, ytm), ytm, spotify))
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, spotify, ytm), DeviceRows.appChoices(listOf(spotify, ytm, spotify), spotify, ytm))
    }

    @Test
    fun `appChoices - generale fuori elenco («Altra app») e app del profilo fuori elenco`() {
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, spotify, other), DeviceRows.appChoices(listOf(spotify), other, null))
        // App del profilo non più installata: resta scelta, in fondo.
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, spotify, other, tidal), DeviceRows.appChoices(listOf(spotify), other, tidal))
        assertEquals(listOf(null, DefaultMusicAppPolicy.KEY, tidal), DeviceRows.appChoices(emptyList(), tidal, tidal))
    }

    // ---------- parseGrace ----------

    @Test
    fun `parseGrace - vuoto, numero, oltre il massimo, non numero`() {
        assertEquals(Pair(null, false), DeviceRows.parseGrace(""))
        assertEquals(Pair(null, false), DeviceRows.parseGrace("   "))
        assertEquals(Pair(12, false), DeviceRows.parseGrace("12"))
        assertEquals(Pair(0, false), DeviceRows.parseGrace("0"))
        assertEquals(Pair(30, false), DeviceRows.parseGrace("30"))
        assertEquals(Pair(30, true), DeviceRows.parseGrace("45"))
        assertEquals(Pair(7, false), DeviceRows.parseGrace(" 7 "))
        assertEquals(Pair(null, false), DeviceRows.parseGrace("a"))
        // Solo cifre ma oltre Int: limitato a 30 (correzione QA M4).
        assertEquals(Pair(30, true), DeviceRows.parseGrace("99999999999999"))
    }

    @Test
    fun `parseGrace - segni e caratteri non cifre come testo non valido, limitato solo sopra 30`() {
        for (t in listOf("-5", "-0", "+5", "-", "+", "1 2", "12a", "1.5", "1e1")) {
            assertEquals(t, Pair(null, false), DeviceRows.parseGrace(t))
        }
        assertEquals(Pair(0, false), DeviceRows.parseGrace("00"))
        assertEquals(Pair(30, true), DeviceRows.parseGrace("31"))
        assertEquals(Pair(30, true), DeviceRows.parseGrace("2147483648"))
    }

    // ---------- graceFloorSec ----------

    @Test
    fun `graceFloorSec - minimo di 10 s solo con le app che riprendono da sole`() {
        assertEquals(10, DeviceRows.graceFloorSec(0, listOf(spotify)))
        assertEquals(10, DeviceRows.graceFloorSec(4, listOf(ytm)))
        assertNull(DeviceRows.graceFloorSec(10, listOf(spotify)))
        assertNull(DeviceRows.graceFloorSec(25, listOf(spotify)))
        assertNull(DeviceRows.graceFloorSec(0, listOf(tidal)))
        assertNull(DeviceRows.graceFloorSec(0, emptyList()))
    }

    // ---------- edited ----------

    @Test
    fun `edited - volume proprio con mantieni, app e attesa`() {
        val base = DeviceProfile(b("Auto", "AB:CD"), enabled = false)
        val e = DeviceRows.edited(base, spotify, volumeOwn = true, volume = 80, enforce = true, grace = 5, openAppFirst = true)
        assertEquals(DeviceProfile(b("Auto", "AB:CD"), false, spotify, 80, true, 5, true), e)
    }

    @Test
    fun `edited - senza volume proprio azzera il volume, la scelta mantieni resta`() {
        val base = DeviceProfile(
            b("Auto", "AB:CD"), appKey = spotify, volumePercent = 80, enforceVolume = true, graceSec = 5,
            openAppFirst = true,
        )
        val e = DeviceRows.edited(base, null, volumeOwn = false, volume = 40, enforce = true, grace = null, openAppFirst = null)
        assertNull(e.appKey)
        assertNull(e.volumePercent)
        assertEquals(true, e.enforceVolume)
        assertNull(e.graceSec)
        assertNull(e.openAppFirst)
        // Scelta non toccata (null): il profilo torna predefinito.
        val untouched = DeviceRows.edited(base, null, volumeOwn = false, volume = 40, enforce = null, grace = null, openAppFirst = null)
        assertNull(untouched.enforceVolume)
        assertTrue(untouched.isDefault)
    }

    @Test
    fun `edited - volume oltre i limiti e altoparlante senza attesa`() {
        val e = DeviceRows.edited(p(w("USB")), null, volumeOwn = true, volume = 150, enforce = false, grace = 50, openAppFirst = false)
        assertEquals(100, e.volumePercent)
        assertEquals(false, e.enforceVolume)
        assertEquals(30, e.graceSec)
        assertEquals(false, e.openAppFirst)
        val s = DeviceRows.edited(
            DeviceProfile(DeviceKey.SPEAKER), ytm, volumeOwn = true, volume = 20, enforce = false, grace = 10,
            openAppFirst = true,
        )
        assertNull(s.graceSec)
        assertEquals(ytm, s.appKey)
        // L'altoparlante non ha attesa propria, ma «apri l'app prima» sì.
        assertEquals(true, s.openAppFirst)
    }

    @Test
    fun `edited e put - altoparlante senza scelte toglie la riga`() {
        val book = listOf(DeviceProfile(DeviceKey.SPEAKER, appKey = ytm, volumePercent = 20))
        val e = DeviceRows.edited(book[0], null, volumeOwn = false, volume = 20, enforce = null, grace = null, openAppFirst = null)
        assertEquals(emptyList<DeviceProfile>(), DeviceProfiles.put(book, e))
        // Con la sola scelta «apri l'app prima» la riga dell'altoparlante resta.
        val only = DeviceRows.edited(book[0], null, volumeOwn = false, volume = 20, enforce = null, grace = null, openAppFirst = false)
        assertEquals(listOf(DeviceProfile(DeviceKey.SPEAKER, openAppFirst = false)), DeviceProfiles.put(book, only))
    }

    // ---------- summary ----------

    @Test
    fun `summary - disattivato prima di tutto, poi le scelte, altrimenti come le generali`() {
        val auto = b("Auto", "AB:CD")
        val rows = DeviceRows.build(
            listOf(
                DeviceProfile(auto, enabled = false, appKey = spotify, volumePercent = 80),
                DeviceProfile(w("USB"), appKey = tidal, volumePercent = 30, enforceVolume = true, graceSec = 0),
                p(b("JBL", "11:11")),
            ),
            null, speakerEnabled = true,
        ).associateBy { it.key }
        val off = DeviceRows.summary(rows.getValue(auto))
        assertTrue(off.off)
        assertFalse(off.isGlobal)
        val own = DeviceRows.summary(rows.getValue(w("USB")))
        assertEquals(
            RowSummary(off = false, appKey = tidal, volumePercent = 30, keepVolume = true, graceSec = 0, openAppFirst = null, enforceVolume = true),
            own,
        )
        assertTrue(DeviceRows.summary(rows.getValue(b("JBL", "11:11"))).isGlobal)
        assertTrue(DeviceRows.summary(rows.getValue(DeviceKey.SPEAKER)).isGlobal)
    }

    @Test
    fun `summary - profilo con la sola scelta mantieni non e globale`() {
        val only = DeviceProfile(b("Auto", "AB:CD"), enforceVolume = true)
        val s = DeviceRows.summary(DeviceRows.build(listOf(only), null, speakerEnabled = true)[1])
        assertFalse(s.isGlobal)
        assertEquals(true, s.enforceVolume)
        assertNull(s.volumePercent)
        val start = DeviceProfile(b("Auto", "AB:CD"), enforceVolume = false)
        val t = DeviceRows.summary(DeviceRows.build(listOf(start), null, speakerEnabled = true)[1])
        assertFalse(t.isGlobal)
        assertEquals(false, t.enforceVolume)
    }

    @Test
    fun `summary - altoparlante spento e senza attesa propria`() {
        val sp = DeviceProfile(DeviceKey.SPEAKER, appKey = ytm, volumePercent = 20, graceSec = 9, openAppFirst = true)
        val on = DeviceRows.summary(DeviceRows.build(listOf(sp), null, speakerEnabled = true)[0])
        assertEquals(
            RowSummary(off = false, appKey = ytm, volumePercent = 20, keepVolume = false, graceSec = null, openAppFirst = true),
            on,
        )
        assertFalse(on.isGlobal)
        val off = DeviceRows.summary(DeviceRows.build(listOf(sp), null, speakerEnabled = false)[0])
        assertTrue(off.off)
    }

    @Test
    fun `summary - la sola scelta open non è come le generali, null sì`() {
        for (choice in listOf(true, false)) {
            val row = DeviceRows.build(listOf(DeviceProfile(w("USB"), openAppFirst = choice)), null, speakerEnabled = true)[1]
            val s = DeviceRows.summary(row)
            assertEquals("$choice", choice, s.openAppFirst)
            assertFalse("$choice", s.isGlobal)
            val spRow = DeviceRows.build(
                listOf(DeviceProfile(DeviceKey.SPEAKER, openAppFirst = choice)), null, speakerEnabled = true,
            )[0]
            assertEquals("$choice", choice, DeviceRows.summary(spRow).openAppFirst)
            assertFalse("$choice", DeviceRows.summary(spRow).isGlobal)
        }
        val global = DeviceRows.build(listOf(p(w("USB"))), null, speakerEnabled = true)[1]
        assertNull(DeviceRows.summary(global).openAppFirst)
        assertTrue(DeviceRows.summary(global).isGlobal)
    }
    @Test
    fun `edited ask - acceso per le esterne, forzato spento per altoparlante`() {
        val e = DeviceRows.edited(
            p(w("USB")), null, volumeOwn = false, volume = 20, enforce = null, grace = null,
            openAppFirst = null, askOnConnect = true,
        )
        assertTrue(e.askOnConnect)
        assertFalse(e.isDefault)
        val off = DeviceRows.edited(
            e, null, volumeOwn = false, volume = 20, enforce = null, grace = null,
            openAppFirst = null, askOnConnect = false,
        )
        assertFalse(off.askOnConnect)
        assertTrue(off.isDefault)
        val sp = DeviceRows.edited(
            DeviceProfile(DeviceKey.SPEAKER), null, volumeOwn = false, volume = 20, enforce = null,
            grace = 10, openAppFirst = null, askOnConnect = true,
        )
        assertFalse(sp.askOnConnect)
        assertTrue(sp.hasNoChoices)
    }

    @Test
    fun `askChoiceIndex - 0 Automatico, 1 Chiedi, altoparlante sempre Automatico`() {
        assertEquals(0, DeviceRows.askChoiceIndex(ask = false, speaker = false))
        assertEquals(1, DeviceRows.askChoiceIndex(ask = true, speaker = false))
        assertEquals(0, DeviceRows.askChoiceIndex(ask = true, speaker = true))
        assertEquals(0, DeviceRows.askChoiceIndex(ask = false, speaker = true))
    }

    @Test
    fun `scelta Automatico o Chiedi - Chiedi scrive AMDEV3, Automatico AMDEV1 identico, altoparlante sempre Automatico`() {
        val car = b("Autoradio", "AB:CD")
        fun save(key: DeviceKey, chosenAsk: Boolean) = DeviceProfileCodec.write(
            listOf(
                DeviceRows.edited(
                    p(key), "com.spotify.music", volumeOwn = false, volume = 20, enforce = null, grace = null,
                    openAppFirst = null, askOnConnect = chosenAsk,
                ),
            ),
        )
        // Chiedi su un'uscita esterna: AMDEV3 con ask = 1.
        assertEquals("AMDEV3\nB|AB:CD|1|com.spotify.music|-|-|-|-|1|Autoradio", save(car, true))
        // Automatico: nessun campo ask, AMDEV1 come prima del Piano N° 25.
        assertEquals("AMDEV1\nB|AB:CD|1|com.spotify.music|-|-|-|Autoradio", save(car, false))
        // Altoparlante: anche scegliendo Chiedi resta Automatico.
        assertEquals("AMDEV1\nS||1|com.spotify.music|-|-|-|", save(DeviceKey.SPEAKER, true))
    }

    @Test
    fun `summary ask - solo esterne accese, non come le generali, altoparlante mai`() {
        val row = DeviceRows.build(
            listOf(DeviceProfile(w("USB"), askOnConnect = true)), null, speakerEnabled = true,
        )[1]
        val s = DeviceRows.summary(row)
        assertTrue(s.askOnConnect)
        assertFalse(s.isGlobal)
        val plain = DeviceRows.build(listOf(p(w("USB"))), null, speakerEnabled = true)[1]
        assertFalse(DeviceRows.summary(plain).askOnConnect)
        assertTrue(DeviceRows.summary(plain).isGlobal)
        val spRow = DeviceRows.build(
            listOf(DeviceProfile(DeviceKey.SPEAKER, askOnConnect = true)), null, speakerEnabled = true,
        )[0]
        assertFalse(DeviceRows.summary(spRow).askOnConnect)
        assertTrue(DeviceRows.summary(spRow).isGlobal)
    }

    // ---------- tetto al volume (Piano N° 29) ----------

    @Test
    fun `edited tetto - indipendente dal volume proprio, altoparlante consentito, limiti`() {
        // Senza volume proprio il tetto resta; col volume proprio sono scelte separate.
        val e = DeviceRows.edited(
            p(w("USB")), null, volumeOwn = false, volume = 20, enforce = null, grace = null,
            openAppFirst = null, maxVolumePercent = 40,
        )
        assertNull(e.volumePercent)
        assertEquals(40, e.maxVolumePercent)
        assertFalse(e.isDefault)
        val both = DeviceRows.edited(
            p(w("USB")), null, volumeOwn = true, volume = 80, enforce = true, grace = null,
            openAppFirst = null, maxVolumePercent = 50,
        )
        assertEquals(80, both.volumePercent)
        assertEquals(50, both.maxVolumePercent)
        // Tetto tolto (null): torna nessun tetto.
        val cleared = DeviceRows.edited(
            both, null, volumeOwn = true, volume = 80, enforce = true, grace = null,
            openAppFirst = null, maxVolumePercent = null,
        )
        assertNull(cleared.maxVolumePercent)
        // Fuori scala limitato; altoparlante: tetto sì (attesa no, «chiedi» no).
        val sp = DeviceRows.edited(
            DeviceProfile(DeviceKey.SPEAKER), null, volumeOwn = false, volume = 20, enforce = null,
            grace = 10, openAppFirst = null, askOnConnect = true, maxVolumePercent = 150,
        )
        assertEquals(100, sp.maxVolumePercent)
        assertNull(sp.graceSec)
        assertFalse(sp.askOnConnect)
        assertFalse(sp.hasNoChoices)
        assertEquals(
            0,
            DeviceRows.edited(
                p(w("USB")), null, volumeOwn = false, volume = 20, enforce = null, grace = null,
                openAppFirst = null, maxVolumePercent = -5,
            ).maxVolumePercent,
        )
    }

    @Test
    fun `edited e put - altoparlante col solo tetto resta, senza scelte esce`() {
        val only = DeviceRows.edited(
            DeviceProfile(DeviceKey.SPEAKER), null, volumeOwn = false, volume = 20, enforce = null,
            grace = null, openAppFirst = null, maxVolumePercent = 30,
        )
        assertEquals(listOf(only), DeviceProfiles.put(emptyList(), only))
        val cleared = DeviceRows.edited(
            only, null, volumeOwn = false, volume = 20, enforce = null, grace = null,
            openAppFirst = null, maxVolumePercent = null,
        )
        assertEquals(emptyList<DeviceProfile>(), DeviceProfiles.put(listOf(only), cleared))
    }

    @Test
    fun `summary tetto - mostrato anche per altoparlante, non come le generali, limiti`() {
        val row = DeviceRows.build(
            listOf(DeviceProfile(w("USB"), maxVolumePercent = 40)), null, speakerEnabled = true,
        )[1]
        val s = DeviceRows.summary(row)
        assertEquals(40, s.maxVolumePercent)
        assertFalse(s.isGlobal)
        val plain = DeviceRows.build(listOf(p(w("USB"))), null, speakerEnabled = true)[1]
        assertNull(DeviceRows.summary(plain).maxVolumePercent)
        assertTrue(DeviceRows.summary(plain).isGlobal)
        val spRow = DeviceRows.build(
            listOf(DeviceProfile(DeviceKey.SPEAKER, maxVolumePercent = 30)), null, speakerEnabled = true,
        )[0]
        assertEquals(30, DeviceRows.summary(spRow).maxVolumePercent)
        assertFalse(DeviceRows.summary(spRow).isGlobal)
        val overRow = DeviceRows.build(
            listOf(DeviceProfile(w("USB"), maxVolumePercent = 150)), null, speakerEnabled = true,
        )[1]
        assertEquals(100, DeviceRows.summary(overRow).maxVolumePercent)
    }

    @Test
    fun `salva volume a mano - edited summary e resolve, altoparlante forzato spento`() {
        val car = b("Autoradio", "AB:CD")
        val e = DeviceRows.edited(
            p(car), null, volumeOwn = false, volume = 60, enforce = null, grace = null,
            openAppFirst = null, saveManualVolume = true,
        )
        assertTrue(e.saveManualVolume)
        // Indipendente dal volume proprio: resta una scelta, la riga non è «generali».
        assertFalse(e.isDefault)
        val row = DeviceRows.build(listOf(e), null, speakerEnabled = true)[1]
        assertTrue(DeviceRows.summary(row).saveManualVolume)
        assertFalse(DeviceRows.summary(row).isGlobal)
        val global = GlobalSettings(spotify, 50, enforceVolume = false, graceSeconds = 5,
            speakerEnabled = true, openAppFirst = false)
        assertTrue(DeviceProfiles.resolve(e, car, global).saveManualVolume)
        assertFalse(DeviceProfiles.resolve(null, car, global).saveManualVolume)
        // Altoparlante: edited forza spento e resolve non lo accende mai.
        val sp = DeviceRows.edited(
            DeviceProfile(DeviceKey.SPEAKER), null, volumeOwn = false, volume = 20,
            enforce = false, grace = null, openAppFirst = null, saveManualVolume = true,
        )
        assertFalse(sp.saveManualVolume)
        val spForced = DeviceProfile(DeviceKey.SPEAKER, saveManualVolume = true)
        assertFalse(DeviceProfiles.resolve(spForced, DeviceKey.SPEAKER, global).saveManualVolume)
        val spRow = DeviceRows.build(listOf(spForced), null, speakerEnabled = true)[0]
        assertFalse(DeviceRows.summary(spRow).saveManualVolume)
    }

    @Test
    fun `volume alla disconnessione - edited summary e resolve, altoparlante forzato lascia`() {
        val car = b("Autoradio", "AB:CD")
        val e = DeviceRows.edited(
            p(car), null, volumeOwn = false, volume = 60, enforce = null, grace = null,
            openAppFirst = null, disconnectVolumeMode = DisconnectVolumeMode.RESTORE,
        )
        assertEquals(DisconnectVolumeMode.RESTORE, e.disconnectVolumeMode)
        // Indipendente dal volume proprio: resta una scelta, la riga non è «generali».
        assertFalse(e.isDefault)
        val row = DeviceRows.build(listOf(e), null, speakerEnabled = true)[1]
        assertEquals(DisconnectVolumeMode.RESTORE, DeviceRows.summary(row).disconnectVolumeMode)
        assertFalse(DeviceRows.summary(row).isGlobal)
        val global = GlobalSettings(spotify, 50, enforceVolume = false, graceSeconds = 5,
            speakerEnabled = true, openAppFirst = false)
        assertEquals(
            DisconnectVolumeMode.RESTORE,
            DeviceProfiles.resolve(e, car, global).disconnectVolumeMode,
        )
        assertEquals(
            DisconnectVolumeMode.LEAVE,
            DeviceProfiles.resolve(null, car, global).disconnectVolumeMode,
        )
        // Altoparlante: edited forza lascia e resolve non lo accende mai.
        val sp = DeviceRows.edited(
            DeviceProfile(DeviceKey.SPEAKER), null, volumeOwn = false, volume = 20,
            enforce = false, grace = null, openAppFirst = null,
            disconnectVolumeMode = DisconnectVolumeMode.LEARN,
        )
        assertEquals(DisconnectVolumeMode.LEAVE, sp.disconnectVolumeMode)
        val spForced = DeviceProfile(
            DeviceKey.SPEAKER, disconnectVolumeMode = DisconnectVolumeMode.LEARN,
        )
        assertEquals(
            DisconnectVolumeMode.LEAVE,
            DeviceProfiles.resolve(spForced, DeviceKey.SPEAKER, global).disconnectVolumeMode,
        )
        val spRow = DeviceRows.build(listOf(spForced), null, speakerEnabled = true)[0]
        assertEquals(DisconnectVolumeMode.LEAVE, DeviceRows.summary(spRow).disconnectVolumeMode)
    }

    @Test
    fun `ri-sincronizza volume - edited summary e resolve, uscite esterne e mai altoparlante`() {
        val cuffie = b("Cuffie", "AB:CD")
        val e = DeviceRows.edited(
            p(cuffie), null, volumeOwn = false, volume = 60, enforce = null, grace = null,
            openAppFirst = null, volumeNudge = true,
        )
        assertTrue(e.volumeNudge)
        // Indipendente dal volume proprio: resta una scelta, la riga non è «generali».
        assertFalse(e.isDefault)
        val row = DeviceRows.build(listOf(e), null, speakerEnabled = true)[1]
        assertTrue(DeviceRows.summary(row).volumeNudge)
        assertFalse(DeviceRows.summary(row).isGlobal)
        val global = GlobalSettings(spotify, 50, enforceVolume = false, graceSeconds = 5,
            speakerEnabled = true, openAppFirst = false)
        assertTrue(DeviceProfiles.resolve(e, cuffie, global).volumeNudge)
        assertFalse(DeviceProfiles.resolve(null, cuffie, global).volumeNudge)
        // Cablato e auto: il ritocco si accende in edited, resolve e summary;
        // l'altoparlante resta spento anche con profilo forzato.
        for (key in listOf(w("USB"), DeviceKey.CAR, DeviceKey.SPEAKER)) {
            val esterna = key.kind != DeviceKind.SPEAKER
            val edited = DeviceRows.edited(
                DeviceProfile(key), null, volumeOwn = false, volume = 20,
                enforce = false, grace = null, openAppFirst = null, volumeNudge = true,
            )
            assertEquals("$key", esterna, edited.volumeNudge)
            val forced = DeviceProfile(key, volumeNudge = true)
            assertEquals("$key", esterna, DeviceProfiles.resolve(forced, key, global).volumeNudge)
            val forcedRow = DeviceRows.build(listOf(forced), null, speakerEnabled = true)
                .first { it.key == key }
            assertEquals("$key", esterna, DeviceRows.summary(forcedRow).volumeNudge)
        }
        // Profilo con ritocco acceso e chiave attiva cablata: vale per il cablato; senza chiave no.
        assertTrue(DeviceProfiles.resolve(e, w("USB"), global).volumeNudge)
        assertFalse(DeviceProfiles.resolve(e, DeviceKey.SPEAKER, global).volumeNudge)
        assertFalse(DeviceProfiles.resolve(e, null, global).volumeNudge)
    }

    @Test
    fun `edited - rampa e Home a 3 stati, altri campi AMDEV8 conservati`() {
        val base = DeviceProfile(
            DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34"), gradualVolume = true,
            ignoreQuietHours = true, emptyAction = EmptyAction.PLAY_SOMETHING,
        )
        val same = DeviceRows.edited(base, null, false, 0, null, null, null)
        assertEquals(true, same.gradualVolume)
        assertNull(same.homeReturn)
        assertTrue(same.ignoreQuietHours)
        assertEquals(EmptyAction.PLAY_SOMETHING, same.emptyAction)
        val changed = DeviceRows.edited(base, null, false, 0, null, null, null, gradualVolume = null, homeReturn = false)
        assertNull(changed.gradualVolume)
        assertEquals(false, changed.homeReturn)
    }

    @Test
    fun `keptChoice - vale la scelta dell utente solo se cambiata, altrimenti il file`() {
        // Non toccata: vince il valore riletto (es. openAppFirst imparato dal servizio).
        assertEquals(true, DeviceRows.keptChoice<Boolean?>(null, null, true))
        // Cambiata: vince l'utente, anche tornando a «come le generali».
        assertEquals(false, DeviceRows.keptChoice<Boolean?>(null, false, true))
        assertNull(DeviceRows.keptChoice<Boolean?>(true, null, true))
        assertEquals(true, DeviceRows.keptChoice<Boolean?>(false, true, false))
    }

    @Test
    fun `summary - rampa, Home, ore di silenzio e azione sono scelte proprie`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
        fun row(p: DeviceProfile) = DeviceRow(key, p, DeviceLabel.NAME, "Cuffie", showAddr = false, connected = false, enabled = true)
        assertTrue(DeviceRows.summary(row(DeviceProfile(key))).isGlobal)
        val s = DeviceRows.summary(row(DeviceProfile(key, gradualVolume = false, homeReturn = true,
            ignoreQuietHours = true, emptyAction = EmptyAction.PLAY_SOMETHING)))
        assertFalse(s.isGlobal)
        assertEquals(false, s.gradualVolume)
        assertEquals(true, s.homeReturn)
        assertTrue(s.ignoreQuietHours)
        assertEquals(EmptyAction.PLAY_SOMETHING, s.emptyAction)
        assertNull(DeviceRows.summary(row(DeviceProfile(key, emptyAction = EmptyAction.PLAYLIST))).emptyAction)
        // «0» letto da un file vecchio e «-» (nessuna scelta) si vedono uguali: Niente, come le generali.
        val zero = DeviceRows.summary(row(DeviceProfile(key, emptyAction = EmptyAction.NOTHING)))
        assertNull(zero.emptyAction)
        assertTrue(zero.isGlobal)
        assertFalse(DeviceRows.summary(row(DeviceProfile(key, gradualVolume = true))).isGlobal)
    }

    @Test
    fun `emptyToSave - scelta dell utente se cambiata, URI solo valido e solo con la playlist`() {
        val ok = "spotify:playlist:x"
        // Non toccata: vince il file.
        assertEquals(EmptyAction.PLAY_SOMETHING to null,
            DeviceRows.emptyToSave(null, null, null, null, EmptyAction.PLAY_SOMETHING, null))
        // Cambiata in playlist con URI valido.
        assertEquals(EmptyAction.PLAYLIST to ok, DeviceRows.emptyToSave(null, null, EmptyAction.PLAYLIST, ok, null, null))
        // Cambiato solo l'URI.
        assertEquals(EmptyAction.PLAYLIST to "spotify:y",
            DeviceRows.emptyToSave(EmptyAction.PLAYLIST, ok, EmptyAction.PLAYLIST, "spotify:y", EmptyAction.PLAYLIST, ok))
        // Playlist con URI non valido: non si salva, torna Niente.
        assertEquals(null to null, DeviceRows.emptyToSave(null, null, EmptyAction.PLAYLIST, "tel:1", null, null))
        // Altre azioni: niente URI; «Niente» si salva come nessuna scelta.
        assertEquals(null to null, DeviceRows.emptyToSave(EmptyAction.PLAYLIST, ok, EmptyAction.NOTHING, ok, null, null))
        assertEquals(EmptyAction.PLAY_SOMETHING to null,
            DeviceRows.emptyToSave(EmptyAction.PLAYLIST, ok, EmptyAction.PLAY_SOMETHING, ok, null, null))
        // Anche un valore letto dal file (AMDEV con 0) diventa nessuna scelta.
        assertEquals(null to null, DeviceRows.emptyToSave(EmptyAction.NOTHING, null, EmptyAction.NOTHING, null, EmptyAction.NOTHING, null))
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
        val e = DeviceRows.edited(DeviceProfile(key), null, false, 0, null, null, null,
            emptyAction = EmptyAction.NOTHING, playlistUri = ok)
        assertEquals(EmptyAction.NOTHING, e.emptyAction)
        assertNull(e.playlistUri)
    }

    @Test
    fun `niente da riprendere - esattamente tre scelte, null mostrato come Niente`() {
        assertEquals(listOf(EmptyAction.NOTHING, EmptyAction.PLAY_SOMETHING, EmptyAction.PLAYLIST), DeviceRows.EMPTY_CHOICES)
        assertEquals(EmptyAction.NOTHING, DeviceRows.emptyShown(null))
        assertEquals(EmptyAction.NOTHING, DeviceRows.emptyShown(EmptyAction.NOTHING))
        assertEquals(EmptyAction.PLAY_SOMETHING, DeviceRows.emptyShown(EmptyAction.PLAY_SOMETHING))
        assertEquals(EmptyAction.PLAYLIST, DeviceRows.emptyShown(EmptyAction.PLAYLIST))
    }

    @Test
    fun `nota dell'attesa imparata solo con il campo vuoto`() {
        assertTrue(DeviceRows.showsLearnedNote(""))
        assertTrue(DeviceRows.showsLearnedNote("  "))
        assertFalse(DeviceRows.showsLearnedNote("5"))
        assertFalse(DeviceRows.showsLearnedNote(" 0 "))
    }
}
