package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Profili per dispositivo (Piano N° 10, passo 1): chiave, uscita attiva, rubrica, risoluzione, DEVICE_OFF. */
class DeviceProfilesTest {

    private val A2DP = OutputPolicy.TYPE_BLUETOOTH_A2DP
    private val BLE = OutputPolicy.TYPE_BLE_HEADSET
    private val SCO = OutputPolicy.TYPE_BLUETOOTH_SCO
    private val SPK = OutputPolicy.TYPE_BUILTIN_SPEAKER
    private val EAR = OutputPolicy.TYPE_BUILTIN_EARPIECE
    private val WIRED = OutputPolicy.TYPE_WIRED_HEADPHONES
    private val USB = OutputPolicy.TYPE_USB_HEADSET
    private val HEARING = OutputPolicy.TYPE_HEARING_AID
    private val ytm = "com.google.android.apps.youtube.music"
    private val spotify = "com.spotify.music"
    private val tidal = "com.aspiro.tidal"

    private fun dev(id: Int, type: Int, name: String, address: String = "") = OutputDevice(id, type, name, address)
    private fun b(name: String, addr: String) = DeviceKey(DeviceKind.BLUETOOTH, name, addr)
    private fun w(name: String) = DeviceKey(DeviceKind.WIRED, name, "")
    private val g = GlobalSettings(ytm, 50, false, 10, speakerEnabled = false, openAppFirst = false)

    // ---------- sanitizeName ----------

    @Test
    fun `sanitizeName - trim, spazi, taglio a 40, null`() {
        assertEquals("WH-1000XM4", DeviceProfiles.sanitizeName("  WH-1000XM4  "))
        assertEquals("A B", DeviceProfiles.sanitizeName("A   \t  B"))
        assertEquals("x".repeat(40), DeviceProfiles.sanitizeName("x".repeat(60)))
        assertEquals("", DeviceProfiles.sanitizeName(null))
        assertEquals("", DeviceProfiles.sanitizeName("\u0000\n"))
        assertEquals("A B", DeviceProfiles.sanitizeName("A\uFFFEB"))
    }

    @Test
    fun `sanitizeName - emoji tagliata senza surrogati isolati`() {
        val s = DeviceProfiles.sanitizeName("y".repeat(39) + "🎵")
        assertEquals("y".repeat(39), s)
        assertFalse(s.any { it.isSurrogate() })
        // Surrogati isolati tolti; una coppia valida resta.
        assertEquals("ab", DeviceProfiles.sanitizeName("a\uD83Cb"))
        assertEquals("a🎵", DeviceProfiles.sanitizeName("a🎵"))
        assertEquals("ab", DeviceProfiles.sanitizeName("a\uDFB5b"))
    }

    // ---------- addrSuffix ----------

    @Test
    fun `addrSuffix - ultimi 2 byte, anonimizzato o completo`() {
        assertEquals("AB:CD", DeviceProfiles.addrSuffix("XX:XX:XX:XX:AB:CD"))
        assertEquals("AB:CD", DeviceProfiles.addrSuffix("00:11:22:33:ab:cd"))
        assertEquals("", DeviceProfiles.addrSuffix(""))
        assertEquals("", DeviceProfiles.addrSuffix(null))
        assertEquals("", DeviceProfiles.addrSuffix("card=1;device=0"))
        assertEquals("", DeviceProfiles.addrSuffix("00:00:00:00:00:00"))
        assertEquals("", DeviceProfiles.addrSuffix("XX:XX:XX:XX:XX:XX"))
    }

    // ---------- keyOf ----------

    @Test
    fun `keyOf - A2DP anonimizzato e completo stessa chiave`() {
        val anon = DeviceProfiles.keyOf(dev(1, A2DP, "WH-1000XM4", "XX:XX:XX:XX:AB:CD"), 34, "Pixel 7")
        val full = DeviceProfiles.keyOf(dev(2, A2DP, "WH-1000XM4", "00:11:22:33:AB:CD"), 34, "Pixel 7")
        assertEquals(b("WH-1000XM4", "AB:CD"), anon)
        assertEquals(anon, full)
    }

    @Test
    fun `keyOf - BLE headset con stesso nome e indirizzo uguale all'A2DP`() {
        val a2dp = DeviceProfiles.keyOf(dev(1, A2DP, "Buds", "XX:XX:XX:XX:12:34"), 34, "")
        val le = DeviceProfiles.keyOf(dev(2, BLE, "Buds", "XX:XX:XX:XX:12:34"), 34, "")
        assertEquals(a2dp, le)
    }

    @Test
    fun `keyOf - SCO, altoparlante e auricolare senza chiave`() {
        assertNull(DeviceProfiles.keyOf(dev(1, SCO, "Auto", "XX:XX:XX:XX:12:34"), 34, ""))
        assertNull(DeviceProfiles.keyOf(dev(2, SPK, "Pixel 7"), 34, "Pixel 7"))
        assertNull(DeviceProfiles.keyOf(dev(3, EAR, "Pixel 7"), 34, "Pixel 7"))
    }

    @Test
    fun `keyOf - apparecchio acustico e Bluetooth`() {
        assertEquals(DeviceKind.BLUETOOTH, DeviceProfiles.keyOf(dev(1, HEARING, "Phonak", "XX:XX:XX:XX:12:34"), 30, "")?.kind)
    }

    @Test
    fun `keyOf - cablato col nome del telefono o vuoto senza nome, USB col proprio nome`() {
        assertEquals(w(""), DeviceProfiles.keyOf(dev(1, WIRED, "Pixel 7"), 34, "Pixel 7"))
        assertEquals(w(""), DeviceProfiles.keyOf(dev(1, WIRED, "pixel 7"), 34, "Pixel 7"))
        assertEquals(w(""), DeviceProfiles.keyOf(dev(1, WIRED, ""), 34, "Pixel 7"))
        assertEquals(w("USB-C Adapter"), DeviceProfiles.keyOf(dev(2, USB, "USB-C Adapter", "card=1;device=0"), 34, "Pixel 7"))
    }

    @Test
    fun `keyOf - sotto Android 9 indirizzo vuoto e chiave col solo nome`() {
        assertEquals(b("Cassa", ""), DeviceProfiles.keyOf(dev(1, A2DP, "Cassa", ""), 26, ""))
    }

    @Test
    fun `builtinName - nome dell'altoparlante interno o vuoto`() {
        assertEquals("Pixel 7", DeviceProfiles.builtinName(listOf(dev(1, EAR, "x"), dev(2, SPK, "Pixel 7"))))
        assertEquals("", DeviceProfiles.builtinName(listOf(dev(1, A2DP, "x"))))
    }

    // ---------- activeKey ----------

    private val car = dev(10, A2DP, "Autoradio VW", "XX:XX:XX:XX:AB:CD")
    private val phones = dev(11, A2DP, "WH-1000XM4", "XX:XX:XX:XX:12:34")
    private val speaker = dev(1, SPK, "Pixel 7")
    private val carKey = b("Autoradio VW", "AB:CD")
    private val phonesKey = b("WH-1000XM4", "12:34")

    @Test
    fun `activeKey 1 - sdk 34 vince l'instradato anche se l'ultima collegata sono le cuffie`() {
        val routed = listOf(RoutedOutput(A2DP, "00:11:22:33:AB:CD"))
        assertEquals(carKey, DeviceProfiles.activeKey(OutputKind.BLUETOOTH, routed, listOf(speaker, car, phones), 34, phonesKey))
    }

    @Test
    fun `activeKey 2 - sdk 30 nessun instradato, vince l'ultima collegata`() {
        assertEquals(phonesKey, DeviceProfiles.activeKey(OutputKind.BLUETOOTH, emptyList(), listOf(speaker, car, phones), 30, phonesKey))
    }

    @Test
    fun `activeKey 3 - ultima collegata non presente, il primo`() {
        assertEquals(carKey, DeviceProfiles.activeKey(OutputKind.BLUETOOTH, emptyList(), listOf(speaker, car, phones), 30, b("Altro", "99:99")))
        assertEquals(carKey, DeviceProfiles.activeKey(OutputKind.BLUETOOTH, emptyList(), listOf(speaker, car, phones), 30, null))
    }

    @Test
    fun `activeKey 4 - Bluetooth e cablato insieme, tipo Bluetooth, chiave Bluetooth`() {
        val wired = dev(12, WIRED, "Pixel 7")
        val kind = OutputPolicy.currentKind(listOf(SPK, WIRED, A2DP), 30)
        assertEquals(OutputKind.BLUETOOTH, kind)
        assertEquals(phonesKey, DeviceProfiles.activeKey(kind, emptyList(), listOf(speaker, wired, phones), 30, w("")))
    }

    @Test
    fun `activeKey 5 - instradato completo e presente anonimizzato coincidono`() {
        val routed = listOf(RoutedOutput(A2DP, "00:11:22:33:12:34"))
        assertEquals(phonesKey, DeviceProfiles.activeKey(OutputKind.BLUETOOTH, routed, listOf(car, phones), 34, carKey))
    }

    @Test
    fun `activeKey 6 - instradato che non coincide con nessuno, l'ultima collegata`() {
        val routed = listOf(RoutedOutput(A2DP, "00:11:22:33:77:77"))
        assertEquals(phonesKey, DeviceProfiles.activeKey(OutputKind.BLUETOOTH, routed, listOf(car, phones), 34, phonesKey))
    }

    @Test
    fun `activeKey 7 - modalita auto e altoparlante chiavi fisse anche con dispositivi`() {
        assertEquals(DeviceKey.CAR, DeviceProfiles.activeKey(OutputKind.CAR, emptyList(), listOf(car, phones), 34, phonesKey))
        assertEquals(DeviceKey.SPEAKER, DeviceProfiles.activeKey(OutputKind.SPEAKER, emptyList(), listOf(speaker, car), 34, carKey))
        assertEquals(DeviceKey.SPEAKER, DeviceProfiles.activeKey(OutputKind.OTHER, emptyList(), listOf(speaker), 34, null))
    }

    @Test
    fun `activeKey 8 - Bluetooth senza candidati, null`() {
        assertNull(DeviceProfiles.activeKey(OutputKind.BLUETOOTH, emptyList(), listOf(speaker, dev(5, SCO, "Auto", "XX:XX:XX:XX:AB:CD")), 34, null))
    }

    @Test
    fun `activeKey 9 - proprieta, la chiave e sempre del tipo richiesto`() {
        val present = listOf(speaker, car, phones, dev(12, WIRED, "Pixel 7"), dev(13, USB, "DAC"), dev(14, SCO, "x"))
        val keyKinds = mapOf(DeviceKind.BLUETOOTH to OutputKind.BLUETOOTH, DeviceKind.WIRED to OutputKind.WIRED)
        for (kind in listOf(OutputKind.BLUETOOTH, OutputKind.WIRED)) for (sdk in listOf(26, 30, 34)) {
            for (routed in listOf(emptyList(), listOf(RoutedOutput(USB, "card=1;device=0")), listOf(RoutedOutput(A2DP, "00:11:22:33:12:34")))) {
                for (last in listOf(null, carKey, phonesKey, w("DAC"))) {
                    val k = DeviceProfiles.activeKey(kind, routed, present, sdk, last)!!
                    assertEquals("$kind $sdk $routed $last", kind, keyKinds[k.kind])
                    val match = present.filter { OutputPolicy.classify(it.type, sdk) == kind }
                        .map { DeviceProfiles.keyOf(it, sdk, "Pixel 7") }
                    assertTrue("$kind $sdk $last", k in match)
                }
            }
        }
    }

    @Test
    fun `activeKey - cablato instradato per tipo`() {
        val dac = dev(13, USB, "DAC", "card=1;device=0")
        val jack = dev(12, WIRED, "Pixel 7", "")
        val routed = listOf(RoutedOutput(USB, "card=1;device=0"))
        assertEquals(w("DAC"), DeviceProfiles.activeKey(OutputKind.WIRED, routed, listOf(speaker, jack, dac), 34, w("")))
    }

    // ---------- find ----------

    @Test
    fun `find - esatta, rinominato, ambiguo, senza addr`() {
        val book = listOf(DeviceProfile(carKey, volumePercent = 80), DeviceProfile(w("DAC")))
        assertEquals(80, DeviceProfiles.find(book, carKey)?.volumePercent)
        assertEquals(80, DeviceProfiles.find(book, b("Golf", "AB:CD"))?.volumePercent)
        val two = book + DeviceProfile(b("Altra", "AB:CD"))
        assertNull(DeviceProfiles.find(two, b("Golf", "AB:CD")))
        assertEquals(carKey, DeviceProfiles.find(two, carKey)?.key)
        assertNull(DeviceProfiles.find(listOf(DeviceProfile(b("Cassa", ""))), b("Cassa 2", "")))
        assertNull(DeviceProfiles.find(book, null))
        // Il tipo conta: un cablato non trova un Bluetooth.
        assertNull(DeviceProfiles.find(book, DeviceKey(DeviceKind.WIRED, "x", "AB:CD")))
    }

    @Test
    fun `find - da Android 8_1 a 9, profilo senza indirizzo con lo stesso nome trovato`() {
        // Sotto Android 9 la chiave non ha indirizzo: dopo l'aggiornamento lo stesso apparecchio lo ha.
        val old = DeviceProfile(b("Cassa", ""), appKey = spotify)
        assertEquals(old, DeviceProfiles.find(listOf(old, DeviceProfile(w("Cassa"))), b("Cassa", "AB:CD")))
        // Con un profilo per indirizzo vince quello (anche se ha un altro nome).
        val byAddr = DeviceProfile(b("Altro", "AB:CD"))
        assertEquals(byAddr, DeviceProfiles.find(listOf(old, byAddr), b("Cassa", "AB:CD")))
        // Indirizzo ambiguo: nessuna ricerca per nome (due apparecchi diversi già noti).
        assertNull(DeviceProfiles.find(listOf(old, byAddr, DeviceProfile(b("Terzo", "AB:CD"))), b("Cassa", "AB:CD")))
        // Due profili senza indirizzo con lo stesso nome non possono esistere (chiave uguale); nome diverso: niente.
        assertNull(DeviceProfiles.find(listOf(old), b("Cassa 2", "AB:CD")))
        // Cerco senza indirizzo: solo esatta.
        assertNull(DeviceProfiles.find(listOf(DeviceProfile(b("Cassa", "AB:CD"))), b("Cassa", "")))
        // Il touch poi aggiorna la chiave con l'indirizzo, scelte conservate.
        val (after, changed) = DeviceProfiles.touch(listOf(old), b("Cassa", "AB:CD"))
        assertTrue(changed)
        assertEquals(listOf(DeviceProfile(b("Cassa", "AB:CD"), appKey = spotify)), after)
    }

    // ---------- lastConnectedAfterRemoval ----------

    @Test
    fun `lastConnectedAfterRemoval - azzerata solo se nessuna uscita rimasta ha quella chiave`() {
        val a2dp = dev(30, A2DP, "Buds", "XX:XX:XX:XX:12:34")
        val le = dev(31, BLE, "Buds", "XX:XX:XX:XX:12:34")
        val key = b("Buds", "12:34")
        // Cade solo l'A2DP, resta il LE dello stesso apparecchio: resta l'ultima collegata.
        assertEquals(key, DeviceProfiles.lastConnectedAfterRemoval(key, listOf(a2dp), listOf(speaker, le), 34))
        // Il sistema può ancora elencare il rimosso: non conta.
        assertEquals(null, DeviceProfiles.lastConnectedAfterRemoval(key, listOf(a2dp), listOf(speaker, a2dp), 34))
        // Cadono entrambi.
        assertNull(DeviceProfiles.lastConnectedAfterRemoval(key, listOf(a2dp, le), listOf(speaker), 34))
        // Rimosso un altro dispositivo: invariata.
        assertEquals(key, DeviceProfiles.lastConnectedAfterRemoval(key, listOf(car), listOf(speaker, a2dp), 34))
        assertNull(DeviceProfiles.lastConnectedAfterRemoval(null, listOf(a2dp), listOf(speaker), 34))
        // Cuffie a filo col nome del telefono: chiave senza nome anche alla rimozione.
        val jack = dev(12, WIRED, "Pixel 7")
        assertNull(DeviceProfiles.lastConnectedAfterRemoval(w(""), listOf(jack), listOf(speaker), 34))
    }

    // ---------- touch ----------

    @Test
    fun `touch - nuovo in fondo, gia ultimo invariato, spostato in fondo`() {
        val (one, c1) = DeviceProfiles.touch(emptyList(), carKey)
        assertTrue(c1)
        assertEquals(listOf(DeviceProfile(carKey)), one)
        val (two, c2) = DeviceProfiles.touch(one, phonesKey)
        assertTrue(c2)
        assertEquals(listOf(carKey, phonesKey), two.map { it.key })
        val (same, c3) = DeviceProfiles.touch(two, phonesKey)
        assertFalse(c3)
        assertEquals(two, same)
        val (moved, c4) = DeviceProfiles.touch(two, carKey)
        assertTrue(c4)
        assertEquals(listOf(phonesKey, carKey), moved.map { it.key })
    }

    @Test
    fun `touch - rinominato, nome aggiornato e scelte conservate`() {
        val book = listOf(DeviceProfile(carKey, enabled = false, appKey = spotify, volumePercent = 80))
        val (after, changed) = DeviceProfiles.touch(book, b("Golf", "AB:CD"))
        assertTrue(changed)
        assertEquals(listOf(DeviceProfile(b("Golf", "AB:CD"), enabled = false, appKey = spotify, volumePercent = 80)), after)
    }

    @Test
    fun `touch - altoparlante mai salvato solo perche visto`() {
        val (after, changed) = DeviceProfiles.touch(emptyList(), DeviceKey.SPEAKER)
        assertFalse(changed)
        assertTrue(after.isEmpty())
    }

    private fun full(n: Int, custom: Set<Int> = emptySet()) = (1..n).map {
        DeviceProfile(b("D$it", "00:%02d".format(it)), volumePercent = if (it in custom) 40 else null)
    }

    @Test
    fun `touch - il 21esimo toglie il piu vecchio senza scelte`() {
        val book = full(20, custom = setOf(1, 2))
        val (after, _) = DeviceProfiles.touch(book, b("Nuovo", "99:99"))
        assertEquals(20, after.size)
        assertEquals(listOf("D1", "D2", "D4"), after.take(3).map { it.key.name })
        assertEquals("Nuovo", after.last().key.name)
    }

    @Test
    fun `touch - tutti personalizzati, toglie il piu vecchio ma mai l'appena aggiunto`() {
        val book = full(20, custom = (1..20).toSet())
        val (after, _) = DeviceProfiles.touch(book, b("Nuovo", "99:99"))
        assertEquals(20, after.size)
        assertEquals("D2", after.first().key.name)
        assertEquals("Nuovo", after.last().key.name)
    }

    @Test
    fun `touch - la riga dell'altoparlante non si sfoltisce`() {
        val book = listOf(DeviceProfile(DeviceKey.SPEAKER, appKey = ytm)) + full(19, custom = (1..19).toSet())
        val (after, _) = DeviceProfiles.touch(book, b("Nuovo", "99:99"))
        assertEquals(20, after.size)
        assertEquals(DeviceKey.SPEAKER, after.first().key)
        assertEquals("D2", after[1].key.name)
    }

    // ---------- put / remove ----------

    @Test
    fun `put - sostituisce sul posto o aggiunge in fondo`() {
        val book = listOf(DeviceProfile(carKey), DeviceProfile(phonesKey))
        val replaced = DeviceProfiles.put(book, DeviceProfile(carKey, appKey = spotify))
        assertEquals(listOf(DeviceProfile(carKey, appKey = spotify), DeviceProfile(phonesKey)), replaced)
        val added = DeviceProfiles.put(book, DeviceProfile(w("DAC"), enabled = false))
        assertEquals(listOf(carKey, phonesKey, w("DAC")), added.map { it.key })
    }

    @Test
    fun `put - altoparlante senza scelte toglie la riga, anche spento`() {
        val book = listOf(DeviceProfile(DeviceKey.SPEAKER, appKey = ytm), DeviceProfile(carKey))
        assertEquals(listOf(DeviceProfile(carKey)), DeviceProfiles.put(book, DeviceProfile(DeviceKey.SPEAKER)))
        assertEquals(listOf(DeviceProfile(carKey)), DeviceProfiles.put(book, DeviceProfile(DeviceKey.SPEAKER, enabled = false)))
        val withVol = DeviceProfiles.put(emptyList(), DeviceProfile(DeviceKey.SPEAKER, volumePercent = 20))
        assertEquals(1, withVol.size)
    }

    @Test
    fun `put - sfoltimento oltre 20`() {
        val after = DeviceProfiles.put(full(20, custom = setOf(1)), DeviceProfile(b("Nuovo", "99:99"), volumePercent = 30))
        assertEquals(20, after.size)
        assertEquals(listOf("D1", "D3"), after.take(2).map { it.key.name })
        assertEquals("Nuovo", after.last().key.name)
    }

    @Test
    fun `remove - toglie solo la chiave esatta`() {
        val book = listOf(DeviceProfile(carKey), DeviceProfile(phonesKey))
        assertEquals(listOf(DeviceProfile(phonesKey)), DeviceProfiles.remove(book, carKey))
        assertEquals(book, DeviceProfiles.remove(book, w("x")))
    }

    // ---------- resolve ----------

    @Test
    fun `resolve 1 - senza profilo valgono le impostazioni globali e attivo`() {
        assertEquals(EffectiveSettings(true, ytm, 50, false, 10, false), DeviceProfiles.resolve(null, carKey, g))
        assertEquals(EffectiveSettings(true, ytm, 50, false, 10, false), DeviceProfiles.resolve(null, null, g))
    }

    @Test
    fun `resolve 2 - auto con Spotify 80 e mantieni, attesa globale`() {
        val p = DeviceProfile(carKey, appKey = spotify, volumePercent = 80, enforceVolume = true)
        assertEquals(EffectiveSettings(true, spotify, 80, true, 10, false), DeviceProfiles.resolve(p, carKey, g))
    }

    @Test
    fun `resolve 3 - mantieni falso del profilo vince sul globale vero`() {
        val p = DeviceProfile(carKey, volumePercent = 40, enforceVolume = false)
        assertFalse(DeviceProfiles.resolve(p, carKey, g.copy(enforceVolume = true)).enforceVolume)
    }

    @Test
    fun `resolve 3b - mantieni del profilo vale anche senza volume proprio`() {
        // Riga valida per AMDEV1 (enf senza vol): «solo all'avvio / sempre» è una scelta del profilo.
        assertTrue(DeviceProfiles.resolve(DeviceProfile(carKey, enforceVolume = true), carKey, g).enforceVolume)
        assertFalse(
            DeviceProfiles.resolve(DeviceProfile(carKey, enforceVolume = false), carKey, g.copy(enforceVolume = true)).enforceVolume
        )
        // Senza scelta propria valgono le generali.
        assertTrue(DeviceProfiles.resolve(DeviceProfile(carKey), carKey, g.copy(enforceVolume = true)).enforceVolume)
        val eff = DeviceProfiles.resolve(DeviceProfile(carKey, enforceVolume = true), carKey, g)
        assertTrue(DeviceProfiles.enforcesVolume(OutputDecision.ALLOW, eff))
        // Il volume resta quello generale.
        assertEquals(g.volumePercent, eff.volumePercent)
    }

    @Test
    fun `resolve 4 - attesa limitata a 30, null globale`() {
        assertEquals(30, DeviceProfiles.resolve(DeviceProfile(carKey, graceSec = 45), carKey, g).graceSeconds)
        assertEquals(10, DeviceProfiles.resolve(DeviceProfile(carKey), carKey, g).graceSeconds)
        assertEquals(0, DeviceProfiles.resolve(DeviceProfile(carKey, graceSec = 0), carKey, g).graceSeconds)
    }

    @Test
    fun `resolve 5 - app del profilo non installata, quella globale`() {
        val p = DeviceProfile(carKey, appKey = tidal)
        assertEquals(ytm, DeviceProfiles.resolve(p, carKey, g) { it != tidal }.appKey)
        assertEquals(tidal, DeviceProfiles.resolve(p, carKey, g) { true }.appKey)
    }

    @Test
    fun `resolve 6 - altoparlante attivo secondo Avvia la musica su, mai dal profilo`() {
        val p = DeviceProfile(DeviceKey.SPEAKER, enabled = false, appKey = ytm, volumePercent = 20)
        assertTrue(DeviceProfiles.resolve(p, DeviceKey.SPEAKER, g.copy(speakerEnabled = true)).enabled)
        assertFalse(DeviceProfiles.resolve(p, DeviceKey.SPEAKER, g.copy(speakerEnabled = false)).enabled)
        assertFalse(DeviceProfiles.resolve(null, DeviceKey.SPEAKER, g.copy(speakerEnabled = false)).enabled)
        // Profilo disattivato su un'uscita esterna.
        assertFalse(DeviceProfiles.resolve(DeviceProfile(carKey, enabled = false), carKey, g).enabled)
    }

    @Test
    fun `resolve 7 - volume fuori scala limitato`() {
        assertEquals(100, DeviceProfiles.resolve(DeviceProfile(carKey, volumePercent = 150), carKey, g).volumePercent)
        assertEquals(0, DeviceProfiles.resolve(DeviceProfile(carKey, volumePercent = -5), carKey, g).volumePercent)
    }

    @Test
    fun `resolve 8 - attesa 0 con Spotify resta 10 s`() {
        val eff = DeviceProfiles.resolve(DeviceProfile(carKey, appKey = spotify, graceSec = 0), carKey, g)
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(eff.graceSeconds, listOf(spotify)))
    }

    @Test
    fun `resolve openAppFirst - 6 combinazioni scelta per globale, assente, altoparlante`() {
        for (global in listOf(true, false)) for (choice in listOf(null, true, false)) {
            val eff = DeviceProfiles.resolve(
                DeviceProfile(carKey, openAppFirst = choice), carKey, g.copy(openAppFirst = global),
            )
            assertEquals("globale=$global scelta=$choice", choice ?: global, eff.openAppFirst)
        }
        // Profilo assente: vale la generale, in entrambi i sensi.
        assertTrue(DeviceProfiles.resolve(null, carKey, g.copy(openAppFirst = true)).openAppFirst)
        assertFalse(DeviceProfiles.resolve(null, null, g.copy(openAppFirst = false)).openAppFirst)
        // Altoparlante: la scelta propria vale come per gli altri (a differenza dell'attesa).
        for (global in listOf(true, false)) for (choice in listOf(null, true, false)) {
            val eff = DeviceProfiles.resolve(
                DeviceProfile(DeviceKey.SPEAKER, openAppFirst = choice), DeviceKey.SPEAKER,
                g.copy(openAppFirst = global, speakerEnabled = true),
            )
            assertEquals("altoparlante globale=$global scelta=$choice", choice ?: global, eff.openAppFirst)
        }
    }

    @Test
    fun `isDefault e hasNoChoices - la sola scelta open conta come scelta`() {
        assertTrue(DeviceProfile(carKey).isDefault)
        assertTrue(DeviceProfile(carKey).hasNoChoices)
        for (choice in listOf(true, false)) {
            assertFalse("$choice", DeviceProfile(carKey, openAppFirst = choice).isDefault)
            assertFalse("$choice", DeviceProfile(carKey, openAppFirst = choice).hasNoChoices)
        }
        // Spento senza scelte: non è «senza scelte proprie» per lo sfoltimento, ma non ha scelte salvabili.
        assertFalse(DeviceProfile(carKey, enabled = false).isDefault)
        assertTrue(DeviceProfile(carKey, enabled = false).hasNoChoices)
        assertFalse(DeviceProfile(DeviceKey.SPEAKER, enabled = false, openAppFirst = true).hasNoChoices)
    }

    @Test
    fun `put - altoparlante con la sola scelta open resta, senza scelte esce`() {
        val only = DeviceProfile(DeviceKey.SPEAKER, openAppFirst = true)
        assertEquals(listOf(only), DeviceProfiles.put(emptyList(), only))
        val onlyNo = DeviceProfile(DeviceKey.SPEAKER, openAppFirst = false)
        assertEquals(listOf(onlyNo), DeviceProfiles.put(listOf(only), onlyNo))
        assertEquals(emptyList<DeviceProfile>(), DeviceProfiles.put(listOf(only), DeviceProfile(DeviceKey.SPEAKER)))
    }

    @Test
    fun `prune oltre 20 - chi ha la sola scelta open non è il primo a uscire`() {
        val book = listOf(DeviceProfile(b("D1", "00:01"), openAppFirst = true)) +
            (2..20).map { DeviceProfile(b("D$it", "00:%02d".format(it))) }
        val (after, _) = DeviceProfiles.touch(book, b("Nuovo", "99:99"))
        assertEquals(20, after.size)
        assertEquals(listOf("D1", "D3", "D4"), after.take(3).map { it.key.name })
        assertEquals("Nuovo", after.last().key.name)
    }

    // ---------- enforcesVolume ----------

    @Test
    fun `enforcesVolume - mai sul dispositivo disattivato, come oggi in attesa d'uscita`() {
        val on = EffectiveSettings(true, ytm, 40, true, 10, false)
        val off = on.copy(enabled = false)
        assertTrue(DeviceProfiles.enforcesVolume(OutputDecision.ALLOW, on))
        assertFalse(DeviceProfiles.enforcesVolume(DeviceProfiles.gate(OutputDecision.ALLOW, off.enabled), off))
        // Altoparlante con «solo esterne»: enabled falso ma decisione WAIT, il volume si mantiene come prima.
        assertTrue(DeviceProfiles.enforcesVolume(DeviceProfiles.gate(OutputDecision.WAIT_FOR_OUTPUT, false), off))
        assertTrue(DeviceProfiles.enforcesVolume(OutputDecision.HOLD_AFTER_NOISY, off))
        for (d in OutputDecision.values()) assertFalse("$d", DeviceProfiles.enforcesVolume(d, on.copy(enforceVolume = false)))
    }

    // ---------- cancelsAttempt ----------

    @Test
    fun `cancelsAttempt - solo in corso e con app, volume o attivo diversi`() {
        val e = EffectiveSettings(true, spotify, 80, false, 10, false)
        assertFalse(DeviceProfiles.cancelsAttempt(true, e, e))
        // Attesa, «mantieni» e «apri l'app prima» diversi non cambiano il tentativo in corso.
        assertFalse(DeviceProfiles.cancelsAttempt(true, e, e.copy(graceSeconds = 0, enforceVolume = true)))
        assertFalse(DeviceProfiles.cancelsAttempt(true, e, e.copy(openAppFirst = true)))
        assertFalse(DeviceProfiles.cancelsAttempt(true, e.copy(openAppFirst = true), e))
        assertTrue(DeviceProfiles.cancelsAttempt(true, e, e.copy(appKey = ytm)))
        assertTrue(DeviceProfiles.cancelsAttempt(true, e, e.copy(volumePercent = 30)))
        assertTrue(DeviceProfiles.cancelsAttempt(true, e, e.copy(enabled = false)))
        assertFalse(DeviceProfiles.cancelsAttempt(false, e, e.copy(appKey = ytm)))
        assertFalse(DeviceProfiles.cancelsAttempt(true, null, e))
    }

    @Test
    fun `retryAfterChangeMs - al massimo 2 s, mai sotto`() {
        assertEquals(2_000L, DeviceProfiles.retryAfterChangeMs(30_000L))
        assertEquals(2_000L, DeviceProfiles.retryAfterChangeMs(Prefs.MIN_INTERVAL_S * 1000L))
        assertEquals(1_500L, DeviceProfiles.retryAfterChangeMs(1_500L))
    }

    // ---------- connectEndsSnooze ----------

    @Test
    fun `connectEndsSnooze - solo una connessione vera di un dispositivo attivo`() {
        for (reappear in listOf(false, true)) for (accepted in listOf(false, true)) for (blip in listOf(false, true)) {
            val added = ConnectGrace.classifyAdded(reappear, accepted, blip)
            assertEquals("$added", added == AddedOutput.CONNECT, DeviceProfiles.connectEndsSnooze(ConnectGrace.endsSnooze(added), true))
            assertFalse("$added", DeviceProfiles.connectEndsSnooze(ConnectGrace.endsSnooze(added), false))
            // La finestra si apre comunque per il dispositivo disattivato (P3).
            assertEquals(added == AddedOutput.CONNECT || added == AddedOutput.RECONNECT_BLIP, ConnectGrace.opensGrace(added))
        }
        // Ingresso in modalità auto (non un rientro entro 5 s): come una connessione vera.
        assertTrue(DeviceProfiles.connectEndsSnooze(true, true))
        assertFalse(DeviceProfiles.connectEndsSnooze(true, false))
    }

    // ---------- lossPausePackage ----------

    @Test
    fun `lossPausePackage - app del tentativo solo se era sul dispositivo perso`() {
        assertEquals(spotify, DeviceProfiles.lossPausePackage(spotify, carKey, carKey))
        assertNull(DeviceProfiles.lossPausePackage(spotify, phonesKey, carKey))
        assertNull(DeviceProfiles.lossPausePackage("", carKey, carKey))
        assertNull(DeviceProfiles.lossPausePackage(spotify, null, carKey))
        assertNull(DeviceProfiles.lossPausePackage(spotify, carKey, null))
    }

    // ---------- gate ----------

    @Test
    fun `gate - solo ALLOW con profilo disattivato diventa DEVICE_OFF`() {
        assertEquals(OutputDecision.DEVICE_OFF, DeviceProfiles.gate(OutputDecision.ALLOW, false))
        assertEquals(OutputDecision.WAIT_FOR_OUTPUT, DeviceProfiles.gate(OutputDecision.WAIT_FOR_OUTPUT, false))
        assertEquals(OutputDecision.HOLD_AFTER_NOISY, DeviceProfiles.gate(OutputDecision.HOLD_AFTER_NOISY, false))
        assertEquals(OutputDecision.ALLOW, DeviceProfiles.gate(OutputDecision.ALLOW, true))
        for (d in OutputDecision.values()) assertEquals(d, DeviceProfiles.gate(d, true))
    }

    @Test
    fun `kindOf - Bluetooth, cablato, altro null`() {
        assertEquals(DeviceKind.BLUETOOTH, DeviceProfiles.kindOf(A2DP, 26))
        assertEquals(DeviceKind.WIRED, DeviceProfiles.kindOf(WIRED, 26))
        assertNull(DeviceProfiles.kindOf(BLE, 30))
        assertEquals(DeviceKind.BLUETOOTH, DeviceProfiles.kindOf(BLE, 31))
        assertNull(DeviceProfiles.kindOf(SPK, 34))
        assertEquals(DeviceKind.CAR, DeviceKind.fromCode('C'))
        assertNull(DeviceKind.fromCode('X'))
    }
    // ---------- «chiedi alla connessione» (Piano N° 25) ----------

    @Test
    fun `resolve askOnConnect - solo profilo, mai altoparlante, assente spento`() {
        assertTrue(DeviceProfiles.resolve(DeviceProfile(carKey, askOnConnect = true), carKey, g).askOnConnect)
        assertFalse(DeviceProfiles.resolve(DeviceProfile(carKey), carKey, g).askOnConnect)
        assertFalse(DeviceProfiles.resolve(null, carKey, g).askOnConnect)
        assertFalse(DeviceProfiles.resolve(null, null, g).askOnConnect)
        // Altoparlante: mai, anche con il profilo acceso a mano.
        assertFalse(
            DeviceProfiles.resolve(
                DeviceProfile(DeviceKey.SPEAKER, askOnConnect = true), DeviceKey.SPEAKER,
                g.copy(speakerEnabled = true),
            ).askOnConnect,
        )
        // Il resto della risoluzione non cambia con ask acceso.
        val eff = DeviceProfiles.resolve(DeviceProfile(carKey, askOnConnect = true), carKey, g)
        assertEquals(EffectiveSettings(true, ytm, 50, false, 10, false, askOnConnect = true), eff)
    }

    @Test
    fun `isDefault e hasNoChoices - ask acceso conta come scelta, spento no`() {
        assertTrue(DeviceProfile(carKey).isDefault)
        assertFalse(DeviceProfile(carKey, askOnConnect = true).isDefault)
        assertFalse(DeviceProfile(carKey, askOnConnect = true).hasNoChoices)
        assertFalse(DeviceProfile(DeviceKey.SPEAKER, enabled = false, askOnConnect = true).hasNoChoices)
        // Profilo con la sola scelta ask: resta nella rubrica e non è il primo a uscire.
        val only = DeviceProfile(b("D1", "00:01"), askOnConnect = true)
        val book = listOf(only) + (2..20).map { DeviceProfile(b("D$it", "00:%02d".format(it))) }
        val (after, _) = DeviceProfiles.touch(book, b("Nuovo", "99:99"))
        assertEquals(listOf("D1", "D3", "D4"), after.take(3).map { it.key.name })
    }

    @Test
    fun `cancelsAttempt - ask diverso non annulla il tentativo in corso`() {
        val e = EffectiveSettings(true, spotify, 80, false, 10, false)
        assertFalse(DeviceProfiles.cancelsAttempt(true, e, e.copy(askOnConnect = true)))
        assertFalse(DeviceProfiles.cancelsAttempt(true, e.copy(askOnConnect = true), e))
    }

    // ---------- tetto al volume (Piano N° 29) ----------

    @Test
    fun `resolve tetto - volume applicato min scelto tetto, indipendente dal volume proprio`() {
        // Tetto senza volume proprio: limita il volume generale (50), «mantieni» generale invariato.
        val onlyCap = DeviceProfiles.resolve(DeviceProfile(carKey, maxVolumePercent = 30), carKey, g)
        assertEquals(30, onlyCap.volumePercent)
        assertEquals(30, onlyCap.maxVolumePercent)
        assertFalse(onlyCap.enforceVolume)
        // Volume proprio sopra il tetto: applicato al tetto; sotto il tetto: invariato.
        val own = DeviceProfile(carKey, volumePercent = 80, enforceVolume = true, maxVolumePercent = 50)
        val effOwn = DeviceProfiles.resolve(own, carKey, g)
        assertEquals(50, effOwn.volumePercent)
        assertTrue(effOwn.enforceVolume)
        assertEquals(40, DeviceProfiles.resolve(own.copy(volumePercent = 40), carKey, g).volumePercent)
        // Tetto sopra lo scelto: volume invariato, tetto comunque esposto per il controllo.
        val high = DeviceProfiles.resolve(DeviceProfile(carKey, maxVolumePercent = 90), carKey, g)
        assertEquals(50, high.volumePercent)
        assertEquals(90, high.maxVolumePercent)
        // Nessun tetto: come prima, anche senza profilo.
        assertNull(DeviceProfiles.resolve(DeviceProfile(carKey), carKey, g).maxVolumePercent)
        assertNull(DeviceProfiles.resolve(null, carKey, g).maxVolumePercent)
        assertEquals(50, DeviceProfiles.resolve(null, carKey, g).volumePercent)
    }

    @Test
    fun `resolve tetto - limiti 0 e 100, fuori scala limitato, altoparlante consentito`() {
        assertEquals(0, DeviceProfiles.resolve(DeviceProfile(carKey, maxVolumePercent = 0), carKey, g).volumePercent)
        assertEquals(50, DeviceProfiles.resolve(DeviceProfile(carKey, maxVolumePercent = 100), carKey, g).volumePercent)
        val over = DeviceProfiles.resolve(DeviceProfile(carKey, maxVolumePercent = 150), carKey, g)
        assertEquals(100, over.maxVolumePercent)
        assertEquals(50, over.volumePercent)
        val under = DeviceProfiles.resolve(DeviceProfile(carKey, maxVolumePercent = -5), carKey, g)
        assertEquals(0, under.maxVolumePercent)
        assertEquals(0, under.volumePercent)
        // Altoparlante: tetto consentito (a differenza di attesa e «chiedi»).
        val sp = DeviceProfiles.resolve(
            DeviceProfile(DeviceKey.SPEAKER, maxVolumePercent = 20), DeviceKey.SPEAKER,
            g.copy(speakerEnabled = true),
        )
        assertEquals(20, sp.volumePercent)
        assertEquals(20, sp.maxVolumePercent)
    }

    @Test
    fun `capsVolume - solo ALLOW con tetto e fuori chiamata`() {
        val capped = EffectiveSettings(true, ytm, 30, false, 10, false, maxVolumePercent = 30)
        assertTrue(DeviceProfiles.capsVolume(OutputDecision.ALLOW, capped, inCall = false))
        // Mai in chiamata o con squillo, mai su uscita non ammessa o dispositivo disattivato.
        assertFalse(DeviceProfiles.capsVolume(OutputDecision.ALLOW, capped, inCall = true))
        for (d in listOf(OutputDecision.DEVICE_OFF, OutputDecision.WAIT_FOR_OUTPUT, OutputDecision.HOLD_AFTER_NOISY)) {
            assertFalse("$d", DeviceProfiles.capsVolume(d, capped, inCall = false))
            assertFalse("$d chiamata", DeviceProfiles.capsVolume(d, capped, inCall = true))
        }
        // Senza tetto mai, in nessun caso; «mantieni» acceso o spento non conta.
        val plain = capped.copy(maxVolumePercent = null)
        for (d in OutputDecision.values()) assertFalse("$d", DeviceProfiles.capsVolume(d, plain, inCall = false))
        assertTrue(DeviceProfiles.capsVolume(OutputDecision.ALLOW, capped.copy(enforceVolume = true), inCall = false))
        // Dispositivo disattivato via gate: ALLOW diventa DEVICE_OFF e il tetto non agisce.
        val off = capped.copy(enabled = false)
        assertFalse(DeviceProfiles.capsVolume(DeviceProfiles.gate(OutputDecision.ALLOW, off.enabled), off, inCall = false))
    }

    @Test
    fun `isDefault e hasNoChoices - il solo tetto conta come scelta`() {
        assertFalse(DeviceProfile(carKey, maxVolumePercent = 50).isDefault)
        assertFalse(DeviceProfile(carKey, maxVolumePercent = 50).hasNoChoices)
        assertFalse(DeviceProfile(carKey, maxVolumePercent = 0).isDefault)
        assertFalse(DeviceProfile(DeviceKey.SPEAKER, enabled = false, maxVolumePercent = 30).hasNoChoices)
        // Altoparlante col solo tetto: la riga resta; senza scelte esce.
        val only = DeviceProfile(DeviceKey.SPEAKER, maxVolumePercent = 30)
        assertEquals(listOf(only), DeviceProfiles.put(emptyList(), only))
        assertEquals(emptyList<DeviceProfile>(), DeviceProfiles.put(listOf(only), DeviceProfile(DeviceKey.SPEAKER)))
        // Chi ha il solo tetto non è il primo a uscire dallo sfoltimento.
        val book = listOf(DeviceProfile(b("D1", "00:01"), maxVolumePercent = 50)) +
            (2..20).map { DeviceProfile(b("D$it", "00:%02d".format(it))) }
        val (after, _) = DeviceProfiles.touch(book, b("Nuovo", "99:99"))
        assertEquals(listOf("D1", "D3", "D4"), after.take(3).map { it.key.name })
    }

    @Test
    fun `cancelsAttempt - solo tetto diverso non annulla, volume effettivo diverso sì`() {
        val e = EffectiveSettings(true, spotify, 50, false, 10, false, maxVolumePercent = 90)
        // Tetto cambiato ma volume effettivo uguale (scelto sotto entrambi): nessun annullamento.
        assertFalse(DeviceProfiles.cancelsAttempt(true, e, e.copy(maxVolumePercent = 80)))
        assertFalse(DeviceProfiles.cancelsAttempt(true, e, e.copy(maxVolumePercent = null)))
        // Tetto abbassato sotto lo scelto: cambia il volume effettivo e annulla, come un cambio volume.
        val lowered = DeviceProfiles.resolve(
            DeviceProfile(carKey, volumePercent = 80, maxVolumePercent = 40), carKey, g,
        )
        val before = DeviceProfiles.resolve(DeviceProfile(carKey, volumePercent = 80), carKey, g)
        assertTrue(DeviceProfiles.cancelsAttempt(true, before, lowered))
    }
}
