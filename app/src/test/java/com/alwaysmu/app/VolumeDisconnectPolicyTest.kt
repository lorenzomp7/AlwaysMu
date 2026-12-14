package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Volume alla disconnessione (Piano N° 30): snapshot, pending e matrice di decisione. */
class VolumeDisconnectPolicyTest {

    private val car = DeviceKey(DeviceKind.BLUETOOTH, "Autoradio", "AB:CD")
    private val phones = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "12:34")
    private val speaker = DeviceKey.SPEAKER

    private fun pending(
        mode: DisconnectVolumeMode = DisconnectVolumeMode.RESTORE,
        fallback: DeviceKey? = speaker,
        pre: Int? = 4,
        applied: Int? = 10,
        lastObserved: Int? = 10,
        appliedAt: Long? = 1_000L,
        observedAt: Long? = 2_000L,
    ) = VolumeDisconnectPending(
        key = car,
        connectionId = 7L,
        mode = mode,
        fallbackKey = fallback,
        preIndex = pre,
        appliedIndex = applied,
        lastObservedIndex = lastObserved,
        deadlineMs = 13_000L,
        disconnectedAtMs = 10_000L,
        appliedAtMs = appliedAt,
        lastObservedAtMs = observedAt,
    )

    private fun decide(
        p: VolumeDisconnectPending = pending(),
        modeNow: DisconnectVolumeMode = p.mode,
        serviceActive: Boolean = true,
        volumeFixed: Boolean = false,
        inCall: Boolean = false,
        currentKey: DeviceKey? = speaker,
        currentIndex: Int = 10,
        fallbackCapIndex: Int? = null,
        maxIndex: Int = 25,
    ) = VolumeDisconnectPolicy.decide(
        p, modeNow, serviceActive, volumeFixed, inCall,
        currentKey, currentIndex, fallbackCapIndex, maxIndex,
    )

    private fun skip(reason: VolumeDisconnectSkip) = VolumeDisconnectDecision.Skip(reason)

    // ---------- freeze: validità ed età dello snapshot ----------

    @Test
    fun `freeze - osservazione fresca di altra uscita congelata`() {
        val observed = ObservedVolume(speaker, 4, 1_000L)
        assertEquals(
            VolumeDisconnectSnapshot(car, 7L, speaker, 4, 1_000L, 2_000L),
            VolumeDisconnectPolicy.freeze(observed, car, 7L, 2_000L),
        )
        // Ripiego esterno: vale allo stesso modo.
        assertEquals(
            phones,
            VolumeDisconnectPolicy.freeze(ObservedVolume(phones, 6, 1_000L), car, 7L, 2_000L)?.fallbackKey,
        )
    }

    @Test
    fun `freeze - senza limite d'eta, il futuro resta invalido`() {
        val observed = ObservedVolume(speaker, 4, 1_000L)
        val sixHours = 1_000L + 6 * 3_600_000L
        assertEquals(4, VolumeDisconnectPolicy.freeze(observed, car, 7L, sixHours)?.preIndex)
        assertNull(VolumeDisconnectPolicy.freeze(ObservedVolume(speaker, 4, 3_000L), car, 7L, 2_000L))
    }

    @Test
    fun `freeze - assente stessa uscita futuro e altoparlante invalidi`() {
        assertNull(VolumeDisconnectPolicy.freeze(null, car, 7L, 2_000L))
        // Stessa uscita, anche rinominata (stessi ultimi 2 byte).
        val renamed = DeviceKey(DeviceKind.BLUETOOTH, "Auto nuova", "AB:CD")
        assertNull(VolumeDisconnectPolicy.freeze(ObservedVolume(renamed, 4, 1_000L), car, 7L, 2_000L))
        assertNull(VolumeDisconnectPolicy.freeze(ObservedVolume(speaker, 4, 3_000L), car, 7L, 2_000L))
        assertNull(VolumeDisconnectPolicy.freeze(ObservedVolume(speaker, -1, 1_000L), car, 7L, 2_000L))
        assertNull(VolumeDisconnectPolicy.freeze(ObservedVolume(phones, 4, 1_000L), speaker, 7L, 2_000L))
        assertNull(VolumeDisconnectPolicy.freeze(ObservedVolume(speaker, 4, 1_000L), null, 7L, 2_000L))
    }

    // ---------- pending: cattura dallo stato ----------

    @Test
    fun `pending - snapshot e indici solo da stato e connessione corrispondenti`() {
        val snapshot = VolumeDisconnectSnapshot(car, 7L, speaker, 4, 1_000L, 2_000L)
        val state = VolumeConnectionState(car, 7L, snapshot, 10, 9, 3_000L, 4_000L)
        val p = VolumeDisconnectPolicy.pending(
            car, 7L, DisconnectVolumeMode.RESTORE, state, nowMs = 10_000L, disconnectedAtMs = 9_500L,
        )
        assertEquals(speaker, p.fallbackKey)
        assertEquals(4, p.preIndex)
        assertEquals(10, p.appliedIndex)
        assertEquals(9, p.lastObservedIndex)
        assertEquals(13_000L, p.deadlineMs)
        assertEquals(9_500L, p.disconnectedAtMs)
        // Stato di altra connessione o altro dispositivo: nessun dato riusato.
        for (other in listOf(state.copy(connectionId = 8L), state.copy(key = phones), null)) {
            val q = VolumeDisconnectPolicy.pending(
                car, 7L, DisconnectVolumeMode.LEARN, other, nowMs = 10_000L, disconnectedAtMs = 9_500L,
            )
            assertNull(q.fallbackKey)
            assertNull(q.preIndex)
            assertNull(q.appliedIndex)
            assertNull(q.lastObservedIndex)
        }
    }

    // ---------- RESTORE ----------

    private fun kept(i: Int) = VolumeDisconnectDecision.Kept(i)

    @Test
    fun `restore - il ripiego che eredita torna al precedente, anche alzando`() {
        // Il ripiego ha ereditato il volume finale del dispositivo: si riporta al precedente.
        assertEquals(VolumeDisconnectDecision.Restore(4), decide())
        // Tetto del ripiego più basso: vince il tetto; più alto: vince il precedente.
        assertEquals(VolumeDisconnectDecision.Restore(3), decide(fallbackCapIndex = 3))
        assertEquals(VolumeDisconnectDecision.Restore(4), decide(fallbackCapIndex = 8))
        assertEquals(VolumeDisconnectDecision.Restore(0), decide(pending(pre = 0)))
        // Si alza: precedente 20, imposto 10, ripiego eredita 10.
        assertEquals(VolumeDisconnectDecision.Restore(20), decide(pending(pre = 20)))
        assertEquals(VolumeDisconnectDecision.Restore(15), decide(pending(pre = 20), fallbackCapIndex = 15))
    }

    @Test
    fun `restore - test Excel, altoparlante al 20 e cuffie al 70`() {
        val max = 25
        val pre = VolumeMath.indexFor(20, max)
        val phonesIndex = VolumeMath.indexFor(70, max)
        val p = pending(pre = pre, applied = phonesIndex, lastObserved = phonesIndex)
        // Android ha già rimesso l'altoparlante al 20 %: non si scrive, non è «cambiato da te».
        assertEquals(kept(pre), decide(p, currentIndex = pre))
    }

    @Test
    fun `restore - precedente stantio con ripiego gia a posto resta com'e`() {
        assertEquals(kept(5), decide(pending(pre = 8, applied = 18, lastObserved = 18), currentIndex = 5))
    }

    @Test
    fun `restore - cuffie cambiate a mano poi ereditate`() {
        val p = pending(pre = 4, applied = 10, lastObserved = 9)
        assertEquals(VolumeDisconnectDecision.Restore(4), decide(p, currentIndex = 9))
    }

    @Test
    fun `restore - tocco sul ripiego nei 3 secondi si conserva`() {
        assertEquals(kept(9), decide(pending(lastObserved = 10), currentIndex = 9))
        assertEquals(kept(11), decide(pending(lastObserved = 10), currentIndex = 11))
    }

    @Test
    fun `restore - gia al precedente o al tetto non si scrive`() {
        assertEquals(kept(10), decide(pending(pre = 10), currentIndex = 10))
        assertEquals(kept(3), decide(currentIndex = 3, fallbackCapIndex = 3, p = pending(pre = 4, applied = 10, lastObserved = 3)))
    }

    @Test
    fun `restore - nessun volume applicato da AlwaysMu e stantio`() {
        assertEquals(
            skip(VolumeDisconnectSkip.STALE),
            decide(pending(applied = null, lastObserved = 18), currentIndex = 18),
        )
    }

    @Test
    fun `restore - uscita diversa chiamata e snapshot assente`() {
        assertEquals(skip(VolumeDisconnectSkip.OUTPUT), decide(currentKey = phones))
        assertEquals(skip(VolumeDisconnectSkip.OUTPUT), decide(currentKey = null))
        assertEquals(skip(VolumeDisconnectSkip.CALL), decide(inCall = true))
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(pending(fallback = null, pre = null)))
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(pending(pre = null)))
    }

    @Test
    fun `observesInGrace - nella tolleranza solo con lo scollegamento reale`() {
        assertEquals(true, VolumeDisconnectPolicy.observesInGrace(1_000L, true, true))
        assertEquals(false, VolumeDisconnectPolicy.observesInGrace(1_000L, true, false))
        assertEquals(false, VolumeDisconnectPolicy.observesInGrace(1_000L, false, true))
        assertEquals(true, VolumeDisconnectPolicy.observesInGrace(0L, false, false))
    }

    @Test
    fun `osservazione all'arrivo - solo se l'instradamento e ancora sul ripiego`() {
        fun obs(
            fallback: DeviceKey? = speaker,
            routed: DeviceKey? = speaker,
            new: DeviceKey? = phones,
            blocked: Boolean = false,
            inGrace: Boolean = false,
        ) = VolumeDisconnectPolicy.observeOnArrival(fallback, routed, new, blocked, inGrace)
        assertEquals(true, obs())
        // Instradamento già passato al nuovo dispositivo, o ignoto: niente.
        assertEquals(false, obs(routed = phones))
        assertEquals(false, obs(routed = null))
        // Stesse esclusioni dell'osservazione stabile.
        assertEquals(false, obs(blocked = true))
        assertEquals(false, obs(inGrace = true))
        // Nessun ripiego, nessun nuovo dispositivo o lo stesso: niente.
        assertEquals(false, obs(fallback = null))
        assertEquals(false, obs(new = null))
        assertEquals(false, obs(fallback = phones, routed = phones))
        // Ripiego esterno (cuffie, poi l'auto): vale allo stesso modo.
        assertEquals(true, obs(fallback = phones, routed = phones, new = car))
    }

    // ---------- LEARN ----------

    @Test
    fun `learn - percentuale del volume finale diverso dall'imposto`() {
        val learn = pending(mode = DisconnectVolumeMode.LEARN, lastObserved = 15)
        assertEquals(VolumeDisconnectDecision.Learn(60), decide(learn))
        // Arrotondamento di VolumeMath.percentFor.
        val rounded = pending(mode = DisconnectVolumeMode.LEARN, lastObserved = 13)
        assertEquals(VolumeDisconnectDecision.Learn(52), decide(rounded))
        // Sotto l'imposto si impara allo stesso modo.
        val lower = pending(mode = DisconnectVolumeMode.LEARN, lastObserved = 5)
        assertEquals(VolumeDisconnectDecision.Learn(20), decide(lower))
        // L'uscita attuale e il corrente non contano per imparare.
        assertEquals(
            VolumeDisconnectDecision.Learn(60),
            decide(learn, currentKey = phones, currentIndex = 3),
        )
    }

    @Test
    fun `learn - senza volume imposto si impara l'ultimo osservato`() {
        val learn = pending(mode = DisconnectVolumeMode.LEARN, applied = null, lastObserved = 15)
        assertEquals(VolumeDisconnectDecision.Learn(60), decide(learn))
    }

    @Test
    fun `learn - mai il tetto in se, sopra il tetto il valore finale grezzo`() {
        // Ultimo osservato uguale all'imposto (target o tetto): niente da imparare.
        val capped = pending(mode = DisconnectVolumeMode.LEARN, applied = 8, lastObserved = 8)
        assertEquals(skip(VolumeDisconnectSkip.SAME), decide(capped, fallbackCapIndex = 8))
        // Finale sopra l'imposto/tetto: si impara la percentuale grezza, non il tetto.
        val above = pending(mode = DisconnectVolumeMode.LEARN, applied = 8, lastObserved = 20)
        assertEquals(VolumeDisconnectDecision.Learn(80), decide(above, fallbackCapIndex = 8))
    }

    @Test
    fun `learn - massimo non valido e chiamata non blocca il salvataggio`() {
        val learn = pending(mode = DisconnectVolumeMode.LEARN, lastObserved = 15)
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(learn, maxIndex = 0))
        assertEquals(VolumeDisconnectDecision.Learn(60), decide(learn, inCall = true))
    }

    // ---------- guardie comuni ----------

    @Test
    fun `guardie comuni - servizio fermo volume fisso modo cambiato dati assenti`() {
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(serviceActive = false))
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(volumeFixed = true))
        assertEquals(
            skip(VolumeDisconnectSkip.STALE),
            decide(modeNow = DisconnectVolumeMode.LEAVE),
        )
        assertEquals(
            skip(VolumeDisconnectSkip.STALE),
            decide(modeNow = DisconnectVolumeMode.LEARN),
        )
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(pending(applied = null)))
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(pending(lastObserved = null)))
        assertEquals(
            skip(VolumeDisconnectSkip.STALE),
            decide(pending(mode = DisconnectVolumeMode.LEARN, lastObserved = null)),
        )
        val leave = pending(mode = DisconnectVolumeMode.LEAVE)
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(leave))
    }

    @Test
    fun `osservazione precedente all'imposizione e diversa e stantia`() {
        // Finale non noto: l'osservazione precede l'ultima imposizione.
        val stale = pending(lastObserved = 15, appliedAt = 5_000L, observedAt = 4_000L)
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(stale))
        val learnStale = pending(
            mode = DisconnectVolumeMode.LEARN, lastObserved = 15,
            appliedAt = 5_000L, observedAt = 4_000L,
        )
        assertEquals(skip(VolumeDisconnectSkip.STALE), decide(learnStale))
        // Osservazione allo stesso istante o dopo: vale.
        val same = pending(lastObserved = 15, appliedAt = 5_000L, observedAt = 5_000L)
        assertEquals(kept(10), decide(same))
        // Uguale all'imposto anche se osservata prima: parità nota.
        val equal = pending(lastObserved = 10, appliedAt = 5_000L, observedAt = 4_000L)
        assertEquals(VolumeDisconnectDecision.Restore(4), decide(equal))
    }
}
