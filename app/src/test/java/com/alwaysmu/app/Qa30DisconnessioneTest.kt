package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QA voce 30 (volume alla disconnessione): i 22 casi del piano §2 come catene pure
 * (osservazione, congelamento, stato di connessione, pending, decisione), senza Android.
 * Le parti che vivono nel servizio (instradamento, noisy, finestra 11, rampa 28) si vedono qui
 * solo come stato già costruito: la prova sul telefono resta a mano.
 */
class Qa30DisconnessioneTest {

    private val phones = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val car = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")
    private val speaker = DeviceKey.SPEAKER
    private val max = 25

    private fun idx(percent: Int) = VolumeMath.indexFor(percent, max)

    /** Connessione vera di [device] col ripiego osservato a [pre], imposto [applied], finale [finalIdx]. */
    private fun chain(
        mode: DisconnectVolumeMode = DisconnectVolumeMode.RESTORE,
        device: DeviceKey = phones,
        fallback: DeviceKey = speaker,
        pre: Int? = idx(20),
        applied: Int? = idx(70),
        finalIdx: Int? = applied,
        observedAgeMs: Long = 1_000L,
    ): VolumeDisconnectPending {
        val now = 100_000L
        val observed = pre?.let { ObservedVolume(fallback, it, now - observedAgeMs) }
        var state = VolumeConnectionState(
            key = device, connectionId = 3L,
            snapshot = VolumeDisconnectPolicy.freeze(observed, device, 3L, now),
        )
        if (applied != null) {
            state = state.copy(
                appliedIndex = applied, lastObservedIndex = applied,
                appliedAtMs = now + 1_000L, lastObservedAtMs = now + 1_000L,
            )
        }
        if (finalIdx != null && finalIdx != applied) {
            state = state.copy(lastObservedIndex = finalIdx, lastObservedAtMs = now + 50_000L)
        }
        return VolumeDisconnectPolicy.pending(
            device, 3L, mode, state, nowMs = now + 60_000L, disconnectedAtMs = now + 60_000L,
        )
    }

    private fun decide(
        p: VolumeDisconnectPending,
        modeNow: DisconnectVolumeMode = p.mode,
        serviceActive: Boolean = true,
        volumeFixed: Boolean = false,
        inCall: Boolean = false,
        currentKey: DeviceKey? = speaker,
        currentIndex: Int = idx(20),
        cap: Int? = null,
        maxIndex: Int = max,
    ) = VolumeDisconnectPolicy.decide(
        p, modeNow, serviceActive, volumeFixed, inCall, currentKey, currentIndex, cap, maxIndex,
    )

    private fun skip(r: VolumeDisconnectSkip) = VolumeDisconnectDecision.Skip(r)

    // 1
    @Test
    fun `caso 1 - test Excel Pixel, Android rimette l'altoparlante al 20, nessuna scrittura`() {
        val d = decide(chain(), currentIndex = idx(20))
        assertEquals(VolumeDisconnectDecision.Kept(idx(20)), d)
    }

    // 2
    @Test
    fun `caso 2 - ripiego che eredita il 70 torna al 20, anche alzando e col tetto`() {
        val p = chain(pre = idx(80), applied = idx(40))
        assertEquals(VolumeDisconnectDecision.Restore(idx(80)), decide(p, currentIndex = idx(40)))
        assertEquals(VolumeDisconnectDecision.Restore(idx(50)), decide(p, currentIndex = idx(40), cap = idx(50)))
        assertEquals(VolumeDisconnectDecision.Restore(idx(20)), decide(chain(), currentIndex = idx(70)))
    }

    // 3
    @Test
    fun `caso 3 - cuffie cambiate a mano da 70 a 50 e ripiego che eredita il 50`() {
        val p = chain(finalIdx = idx(50))
        assertEquals(VolumeDisconnectDecision.Restore(idx(20)), decide(p, currentIndex = idx(50)))
    }

    // 4
    @Test
    fun `caso 4 - tocco sul ripiego nei 3 secondi si conserva`() {
        val p = chain()
        assertEquals(VolumeDisconnectDecision.Kept(idx(30)), decide(p, currentIndex = idx(30)))
        assertEquals(VolumeDisconnectDecision.Kept(idx(10)), decide(p, currentIndex = idx(10)))
    }

    // 5
    @Test
    fun `caso 5 - ripiego gia al precedente non si scrive nemmeno se uguale al finale`() {
        // Anche con finale delle cuffie identico al precedente: Kept, mai Restore a vuoto.
        val p = chain(pre = idx(20), applied = idx(20), finalIdx = idx(20))
        assertEquals(VolumeDisconnectDecision.Kept(idx(20)), decide(p, currentIndex = idx(20)))
    }

    // 6
    @Test
    fun `caso 6 - precedente vecchio di ore resta valido`() {
        // L'eta' e' misurata fino al congelamento: osservazione di 6 ore fa.
        val old = VolumeDisconnectPolicy.freeze(ObservedVolume(speaker, 5, 1L), phones, 3L, 6 * 3_600_000L)
        assertEquals(5, old?.preIndex)
    }

    // 7
    @Test
    fun `caso 7 - nessun volume applicato nella connessione, ripristino stantio`() {
        val p = chain(applied = null, finalIdx = idx(70))
        // Senza imposizione nemmeno un finale osservato basta: STALE (ma LEARN vale, caso 12).
        assertNull(p.appliedIndex)
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(p, currentIndex = idx(70)))
    }

    // 8
    @Test
    fun `caso 8 - uscita attuale diversa dal ripiego`() {
        assertEquals(skip(VolumeDisconnectSkip.OUTPUT), decide(chain(), currentKey = car))
        assertEquals(skip(VolumeDisconnectSkip.OUTPUT), decide(chain(), currentKey = null))
    }

    // 9
    @Test
    fun `caso 9 - auto come dispositivo, ripiego esterno e ripiego altoparlante`() {
        val carKey = DeviceKey.CAR
        val p = chain(device = carKey, pre = idx(30), applied = idx(80))
        assertEquals(VolumeDisconnectDecision.Kept(idx(30)), decide(p, currentIndex = idx(30)))
        assertEquals(VolumeDisconnectDecision.Restore(idx(30)), decide(p, currentIndex = idx(80)))
        // Ripiego esterno (altre cuffie rimaste collegate).
        val q = chain(device = car, fallback = phones, pre = idx(30), applied = idx(80))
        assertEquals(VolumeDisconnectDecision.Restore(idx(30)), decide(q, currentKey = phones, currentIndex = idx(80)))
        // Il dispositivo non si puo' ripristinare su se stesso.
        assertNull(VolumeDisconnectPolicy.freeze(ObservedVolume(car, 5, 1L), car, 1L, 10L))
    }

    // 10
    @Test
    fun `caso 10 - learn diverso dall'imposto anche in chiamata, idempotente`() {
        val p = chain(mode = DisconnectVolumeMode.LEARN, finalIdx = idx(50))
        val first = decide(p, inCall = true)
        assertEquals(VolumeDisconnectDecision.Learn(VolumeMath.percentFor(idx(50), max)), first)
        // Stesso input, stessa decisione (la scrittura e' idempotente a monte).
        assertEquals(first, decide(p, inCall = true))
        // Altro ripiego o uscita attuale non contano.
        assertEquals(first, decide(p, currentKey = car, currentIndex = 0))
    }

    // 11
    @Test
    fun `caso 11 - learn uguale all'imposto, tetto o passo e' SAME`() {
        val p = chain(mode = DisconnectVolumeMode.LEARN, applied = idx(30), finalIdx = idx(30))
        assertEquals(skip(VolumeDisconnectSkip.SAME), decide(p, cap = idx(30)))
        assertEquals(skip(VolumeDisconnectSkip.SAME), decide(p))
    }

    // 12
    @Test
    fun `caso 12 - learn senza applicazione di AlwaysMu`() {
        val p = chain(mode = DisconnectVolumeMode.LEARN, applied = null, finalIdx = idx(50))
        assertNull(p.appliedIndex)
        assertEquals(VolumeDisconnectDecision.Learn(VolumeMath.percentFor(idx(50), max)), decide(p))
    }

    // 13
    @Test
    fun `caso 13 - osservazione nella tolleranza allo scollegamento reale`() {
        // Cuffie cambiate a 5 s, staccate a 10 s, tolleranza 20 s: l'evento reale la sblocca.
        assertTrue(VolumeDisconnectPolicy.observesInGrace(10_000L, true, true))
        assertEquals(false, VolumeDisconnectPolicy.observesInGrace(10_000L, false, true))
        val p = chain(mode = DisconnectVolumeMode.LEARN, finalIdx = idx(40))
        assertEquals(VolumeDisconnectDecision.Learn(VolumeMath.percentFor(idx(40), max)), decide(p))
    }

    // 14
    @Test
    fun `caso 14 - lampo, stesso dispositivo senza snapshot, ripiego uguale al dispositivo`() {
        // Un ricollegamento senza ripiego osservato (stato di lampo) non ripristina mai.
        val noSnap = chain(pre = null)
        assertNull(noSnap.fallbackKey)
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(noSnap))
        // Se l'ultima osservazione era del dispositivo stesso, niente snapshot.
        assertNull(VolumeDisconnectPolicy.freeze(ObservedVolume(phones, 5, 1L), phones, 3L, 10L))
        // Stesso apparecchio rinominato (stessi ultimi byte): ancora lo stesso.
        val renamed = phones.copy(name = "Cuffie nuove")
        assertNull(VolumeDisconnectPolicy.freeze(ObservedVolume(phones, 5, 1L), renamed, 3L, 10L))
    }

    // 15
    @Test
    fun `caso 15 - scollegamento durante la salita, imposto = ultimo passo`() {
        val step = idx(70) - 2
        val p = chain(applied = step, finalIdx = step)
        assertEquals(VolumeDisconnectDecision.Kept(idx(20)), decide(p, currentIndex = idx(20)))
        assertEquals(VolumeDisconnectDecision.Restore(idx(20)), decide(p, currentIndex = step))
        val learn = chain(mode = DisconnectVolumeMode.LEARN, applied = step, finalIdx = step)
        assertEquals(skip(VolumeDisconnectSkip.SAME), decide(learn))
    }

    // 16
    @Test
    fun `caso 16 - tocco nella finestra 11, learn lo impara e restore resta com'e`() {
        val touched = idx(40)
        val learn = chain(mode = DisconnectVolumeMode.LEARN, finalIdx = touched)
        assertEquals(VolumeDisconnectDecision.Learn(VolumeMath.percentFor(touched, max)), decide(learn))
        val restore = chain(finalIdx = touched)
        assertEquals(VolumeDisconnectDecision.Kept(idx(20)), decide(restore, currentIndex = idx(20)))
        assertEquals(VolumeDisconnectDecision.Restore(idx(20)), decide(restore, currentIndex = touched))
    }

    // 18
    @Test
    fun `caso 18 - chiamata al fuoco, restore SKIP_CALL e learn salva`() {
        assertEquals(skip(VolumeDisconnectSkip.CALL), decide(chain(), inCall = true))
        val learn = chain(mode = DisconnectVolumeMode.LEARN, finalIdx = idx(50))
        assertTrue(decide(learn, inCall = true) is VolumeDisconnectDecision.Learn)
    }

    // 19
    @Test
    fun `caso 19 - volume fisso e' STALE per restore e learn`() {
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(chain(), volumeFixed = true))
        val learn = chain(mode = DisconnectVolumeMode.LEARN, finalIdx = idx(50))
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(learn, volumeFixed = true))
    }

    // 20
    @Test
    fun `caso 20 - modo cambiato tra scollegamento e fuoco`() {
        val p = chain()
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(p, modeNow = DisconnectVolumeMode.LEARN))
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(p, modeNow = DisconnectVolumeMode.LEAVE))
    }

    // 21
    @Test
    fun `caso 21 - servizio riavviato o fermo`() {
        // Riavvio: stato in memoria perso, nessun ripiego ne' osservazione.
        val fresh = VolumeDisconnectPolicy.pending(
            phones, 9L, DisconnectVolumeMode.RESTORE, null, nowMs = 1_000L, disconnectedAtMs = 900L,
        )
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(fresh))
        val freshLearn = fresh.copy(mode = DisconnectVolumeMode.LEARN)
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(freshLearn))
        // Servizio fermo.
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(chain(), serviceActive = false))
    }

    // 22
    @Test
    fun `caso 22 - lascia non fa nulla`() {
        val p = chain(mode = DisconnectVolumeMode.LEAVE)
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(p))
    }

    // Altoparlante: mai ripristino su se stesso, mai snapshot per l'altoparlante come dispositivo.
    @Test
    fun `altoparlante come dispositivo non ha snapshot`() {
        assertNull(VolumeDisconnectPolicy.freeze(ObservedVolume(phones, 5, 1L), speaker, 3L, 10L))
    }

    // Proprieta': su tutta la griglia Restore non scrive mai quando non deve.
    @Test
    fun `proprieta' - restore solo se il ripiego ha ereditato, mai oltre precedente e tetto`() {
        for (pre in 0..max step 3) for (applied in 0..max step 4) for (fin in 0..max step 5) {
            for (cur in 0..max) for (cap in listOf<Int?>(null, 0, 7, 15, max)) {
                val p = chain(pre = pre, applied = applied, finalIdx = fin)
                val d = decide(p, currentIndex = cur, cap = cap)
                val target = minOf(pre, cap ?: pre)
                when (d) {
                    is VolumeDisconnectDecision.Restore -> {
                        assertEquals(target, d.targetIndex)
                        assertEquals(fin, cur)
                        assertTrue(cur != target)
                    }
                    is VolumeDisconnectDecision.Kept -> assertEquals(cur, d.index)
                    else -> throw AssertionError("decisione inattesa $d per pre=$pre applied=$applied fin=$fin cur=$cur cap=$cap")
                }
                // Se l'indice corrente e' gia' il bersaglio non si scrive mai.
                if (cur == target) assertTrue(d is VolumeDisconnectDecision.Kept)
            }
        }
    }

    @Test
    fun `proprieta' - learn sulla griglia, mai la percentuale dell'imposto`() {
        for (applied in 0..max) for (fin in 0..max) {
            val d = decide(chain(mode = DisconnectVolumeMode.LEARN, applied = applied, finalIdx = fin))
            if (applied == fin) {
                assertEquals(skip(VolumeDisconnectSkip.SAME), d)
            } else {
                assertEquals(VolumeDisconnectDecision.Learn(VolumeMath.percentFor(fin, max)), d)
            }
        }
    }

    // LEARN salva "il volume finale": andata e ritorno percentuale/indice sui massimi tipici.
    @Test
    fun `learn - la percentuale salvata riporta allo stesso indice`() {
        for (m in listOf(7, 10, 15, 16, 20, 25, 30, 40, 100)) {
            for (i in 0..m) {
                val p = VolumeMath.percentFor(i, m)
                assertEquals("max=$m indice=$i percento=$p", i, VolumeMath.indexFor(p, m))
            }
        }
    }

    // Compatibilita' dei profili: LEARN riscrive solo il volume, il resto resta intatto.
    @Test
    fun `learn - il profilo salvato conserva disc e il resto, formato AMDEV6 stabile`() {
        val profile = DeviceProfile(
            key = phones, volumePercent = 70, maxVolumePercent = 90, saveManualVolume = true,
            disconnectVolumeMode = DisconnectVolumeMode.LEARN,
        )
        val book = listOf(profile)
        val learned = DeviceProfiles.put(book, profile.copy(volumePercent = 52))
        val raw = DeviceProfileCodec.write(learned)
        assertTrue(raw, raw.startsWith("AMDEV6"))
        val back = DeviceProfileCodec.parse(raw).single()
        assertEquals(52, back.volumePercent)
        assertEquals(90, back.maxVolumePercent)
        assertEquals(true, back.saveManualVolume)
        assertEquals(DisconnectVolumeMode.LEARN, back.disconnectVolumeMode)
        assertEquals(phones, back.key)
    }

    @Test
    fun `profili vecchi senza disc restano su lascia e il registro mostra le righe nuove e vecchie`() {
        val old = DeviceProfileCodec.parse("AMDEV1\nB|12:34|1|-|60|-|-|Cuffie").single()
        assertEquals(DisconnectVolumeMode.LEAVE, old.disconnectVolumeMode)
        assertNotNull(old.key)
        for (code in listOf("RESTORE", "KEPT", "LEARN", "SKIP_SAME", "SKIP_CALL", "SKIP_OUTPUT", "SKIP_STALE", "SKIP_USER", "SKIP_RAISE", "FAILED")) {
            val text = EventLogFormat.text(
                LogEvent(atMs = 1L, type = LogType.VOLUME, detail = code, value = 3L),
            )
            assertTrue("riga $code vuota", text.isNotBlank())
        }
    }

    // Osservazione fresca del ripiego all'arrivo di una nuova uscita.
    @Test
    fun `observeOnArrival - solo se ancora instradato sul ripiego e non bloccato`() {
        fun o(fb: DeviceKey? = speaker, routed: DeviceKey? = speaker, n: DeviceKey? = phones,
              blocked: Boolean = false, grace: Boolean = false) =
            VolumeDisconnectPolicy.observeOnArrival(fb, routed, n, blocked, grace)
        assertTrue(o())
        // Instradamento gia' sul nuovo dispositivo: il volume letto non e' del ripiego.
        assertEquals(false, o(routed = phones))
        assertEquals(false, o(routed = null))
        assertEquals(false, o(blocked = true))
        assertEquals(false, o(grace = true))
        assertEquals(false, o(n = null))
        assertEquals(false, o(fb = null))
        // Il nuovo dispositivo e' lo stesso del ripiego (anche rinominato).
        assertEquals(false, o(fb = phones, routed = phones, n = phones.copy(name = "Altro")))
        // Ripiego esterno ancora instradato.
        assertTrue(o(fb = car, routed = car, n = phones))
    }

    @Test
    fun `catena - osservazione fresca all'arrivo evita il precedente stantio`() {
        // Utente cambia l'altoparlante al 40 % subito prima dell'arrivo delle cuffie: P = 40.
        val fresh = ObservedVolume(speaker, idx(40), 99_000L)
        val snap = VolumeDisconnectPolicy.freeze(fresh, phones, 3L, 100_000L)
        assertEquals(idx(40), snap?.preIndex)
    }
}
