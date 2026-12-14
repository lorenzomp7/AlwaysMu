package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Voce 26, correzione: senza rete un solo tentativo (al massimo un'apertura); se fallisce senza
 * Internet si aspetta il ritorno della rete, senza nuovi tentativi né aperture, finché è OFFLINE.
 */
class NetworkSenzaReteTest {

    private val t0 = 1_000_000L
    private val min = 60_000L

    /** Cancello di runCheck e fine tentativo riprodotti solo con funzioni pure. */
    private class Airplane(
        val waits: Boolean = true,
        val offlinePlays: Boolean = false,
        var backoff: RelaunchBackoff.State = RelaunchBackoff.State(),
    ) {
        var seen = false
        var previous: NetworkState? = null
        var playing = false
        var attempts = 0
        var openings = 0
        var noNetworkStatus = false

        fun see(net: NetworkState): NetworkTransition {
            val t = NetworkPolicy.onNetworkState(seen, previous, net, RelaunchBackoff.offlineWaitSet(backoff))
            previous = net
            seen = t.seen
            if (t.clear) backoff = RelaunchBackoff.onNetworkOnline(backoff)
            return t
        }

        fun check(now: Long, net: NetworkState) {
            if (playing) return
            see(net)
            val wait = RelaunchBackoff.offlineWaitSet(backoff)
            if (NetworkPolicy.keepsOfflineWait(waits, net, wait)) backoff = RelaunchBackoff.renewedOfflineWait(backoff, now)
            if (NetworkPolicy.blocksStart(waits, net, wait)) {
                noNetworkStatus = true
                return
            }
            attempts++
            var launches = 0
            if (RelaunchBackoff.canLaunch(backoff, now)) {
                backoff = RelaunchBackoff.onLaunch(backoff, now)
                openings++
                launches++
            }
            playing = net == NetworkState.ONLINE || offlinePlays
            val result = if (playing) AttemptResult.PLAYING else AttemptResult.NO_MUSIC
            if (NetworkPolicy.isOfflineFailure(result == AttemptResult.NO_MUSIC, waits, if (!playing) net else null)) {
                backoff = RelaunchBackoff.onOfflineFailure(backoff, now)
                noNetworkStatus = true
            } else {
                backoff = RelaunchBackoff.onAttemptFinished(backoff, result, launches).state
                noNetworkStatus = false
            }
        }

        /** Callback di rete: stessa transizione e, se serve, ricontrollo subito. */
        fun callback(now: Long, net: NetworkState) {
            val t = see(net)
            if (t.recheck) check(now, net)
        }
    }

    private fun run(a: Airplane, t0: Long, untilMs: Long, netAt: (Long) -> NetworkState) {
        var last: NetworkState? = null
        var t = t0
        while (t <= untilMs) {
            val net = netAt(t)
            if (last != null && net != last) a.callback(t, net)
            last = net
            a.check(t, net)
            t += 30_000L
        }
    }

    @Test
    fun `aereo per 29 minuti un tentativo una apertura e stato nessuna rete`() {
        val a = Airplane()
        run(a, t0, t0 + 29 * min) { NetworkState.OFFLINE }
        assertEquals(1, a.attempts)
        assertEquals(1, a.openings)
        assertTrue(a.noNetworkStatus)
        assertEquals(0, a.backoff.consecutiveFailures)
        assertEquals(t0 + RelaunchBackoff.OFFLINE_WAIT_MS, a.backoff.offlineUntilMs)
    }

    @Test
    fun `aereo con ritorno della rete dopo 12 minuti ricontrolla e la musica riparte`() {
        val a = Airplane()
        run(a, t0, t0 + 14 * min) { if (it >= t0 + 12 * min) NetworkState.ONLINE else NetworkState.OFFLINE }
        assertTrue(a.playing)
        assertEquals(State0, a.backoff)
        assertEquals(2, a.attempts)
        assertEquals(2, a.openings)
    }

    @Test
    fun `rete che torna dopo 2 minuti ricontrolla senza riaprire l app`() {
        val a = Airplane()
        run(a, t0, t0 + 4 * min) { if (it >= t0 + 2 * min) NetworkState.ONLINE else NetworkState.OFFLINE }
        assertTrue(a.playing)
        assertEquals(2, a.attempts)
        assertEquals(1, a.openings)
    }

    @Test
    fun `UNKNOWN di passaggio con attesa non blocca ma non riapre e non cambia l attesa`() {
        val a = Airplane()
        run(a, t0, t0 + 2 * min) { NetworkState.OFFLINE }
        val wait = a.backoff.offlineUntilMs
        run(a, t0 + 2 * min + 30_000L, t0 + 3 * min) { NetworkState.UNKNOWN }
        assertEquals(1, a.openings)
        assertTrue(a.attempts >= 2)
        assertEquals(wait, a.backoff.offlineUntilMs)
        assertEquals(0, a.backoff.consecutiveFailures)
    }

    @Test
    fun `app con contenuti scaricati e attesa residua non viene mai bloccata`() {
        val fresh = Airplane(waits = false)
        run(fresh, t0, t0 + 29 * min) { NetworkState.OFFLINE }
        assertFalse(fresh.noNetworkStatus)
        assertEquals(0L, fresh.backoff.offlineUntilMs)
        assertTrue(fresh.openings > 1)
        // Casella accesa durante l'attesa: nessun blocco, solo PLAY (nessuna apertura).
        val during = Airplane(waits = false, backoff = RelaunchBackoff.State(offlineUntilMs = t0 + 30 * min))
        run(during, t0, t0 + 10 * min) { NetworkState.OFFLINE }
        assertFalse(during.noNetworkStatus)
        assertEquals(21, during.attempts)
        assertEquals(0, during.openings)
    }

    @Test
    fun `musica scaricata senza casella il primo tentativo suona e azzera tutto`() {
        val a = Airplane(offlinePlays = true)
        run(a, t0, t0 + 5 * min) { NetworkState.OFFLINE }
        assertEquals(1, a.attempts)
        assertTrue(a.playing)
        assertEquals(State0, a.backoff)
    }

    @Test
    fun `riavvio del servizio con attesa salvata blocca offline e al ritorno della rete riparte`() {
        val a = Airplane(backoff = RelaunchBackoff.State(lastAttemptAtMs = t0, offlineUntilMs = t0 + 30 * min))
        a.check(t0 + min, NetworkState.OFFLINE)
        assertEquals(0, a.attempts)
        assertTrue(a.noNetworkStatus)
        a.callback(t0 + 2 * min, NetworkState.ONLINE)
        assertTrue(a.playing)
        assertEquals(0L, a.backoff.offlineUntilMs)
    }

    @Test
    fun `aereo oltre i 30 minuti l attesa si rinnova senza tentativi ne aperture poi la rete riparte`() {
        val a = Airplane()
        var unknownBlipOpenings = -1
        var t = t0
        var last: NetworkState? = null
        while (t <= t0 + 61 * min) {
            val net = when {
                t >= t0 + 61 * min -> NetworkState.ONLINE
                t == t0 + 45 * min -> NetworkState.UNKNOWN
                else -> NetworkState.OFFLINE
            }
            if (last != null && net != last) a.callback(t, net)
            last = net
            a.check(t, net)
            if (t == t0 + 45 * min) unknownBlipOpenings = a.openings
            if (t < t0 + 61 * min) {
                assertTrue("nessuna rete a ${(t - t0) / min} min", a.noNetworkStatus || net == NetworkState.UNKNOWN)
                assertEquals("tentativi a ${(t - t0) / min} min", if (t >= t0 + 45 * min) 2 else 1, a.attempts)
                assertEquals("aperture a ${(t - t0) / min} min", 1, a.openings)
            }
            t += 30_000L
        }
        assertEquals(1, unknownBlipOpenings)
        assertEquals(0L, a.backoff.offlineUntilMs)
        assertTrue(a.playing)
    }

    @Test
    fun `aereo oltre i 30 minuti la scadenza viene rinnovata e non resta scaduta`() {
        val a = Airplane()
        run(a, t0, t0 + 31 * min) { NetworkState.OFFLINE }
        assertEquals(t0 + 60 * min, a.backoff.offlineUntilMs)
        assertEquals(1, a.attempts)
        assertEquals(1, a.openings)
    }

    @Test
    fun `una nuova connessione durante l attesa permette un tentativo con apertura`() {
        val a = Airplane()
        run(a, t0, t0 + 2 * min) { NetworkState.OFFLINE }
        a.backoff = RelaunchBackoff.onConnection()
        a.check(t0 + 3 * min, NetworkState.OFFLINE)
        assertEquals(2, a.attempts)
        assertEquals(2, a.openings)
        assertTrue(a.noNetworkStatus)
    }

    @Test
    fun `offlineWaitSet vero con qualunque scadenza positiva anche gia passata`() {
        assertFalse(RelaunchBackoff.offlineWaitSet(RelaunchBackoff.State()))
        assertTrue(RelaunchBackoff.offlineWaitSet(RelaunchBackoff.State(offlineUntilMs = 1L)))
        assertTrue(RelaunchBackoff.offlineWaitSet(RelaunchBackoff.State(offlineUntilMs = t0)))
    }

    @Test
    fun `renewedOfflineWait rinnova solo se scaduta o con orologio tornato indietro`() {
        val live = RelaunchBackoff.State(consecutiveFailures = 2, lastAttemptAtMs = t0, offlineUntilMs = t0 + 10 * min)
        assertEquals(live, RelaunchBackoff.renewedOfflineWait(live, t0 + min))
        val expired = live.copy(offlineUntilMs = t0 + 30 * min)
        val renewed = RelaunchBackoff.renewedOfflineWait(expired, t0 + 30 * min)
        assertEquals(t0 + 60 * min, renewed.offlineUntilMs)
        assertEquals(expired.copy(offlineUntilMs = t0 + 60 * min), renewed)
        // Orologio tornato indietro: scadenza più lontana di 30 min da adesso, resta bloccata.
        val back = RelaunchBackoff.renewedOfflineWait(expired, t0 - 40 * min)
        assertEquals(t0 - 10 * min, back.offlineUntilMs)
        assertTrue(RelaunchBackoff.offlineRemainingMs(back, t0 - 40 * min) > 0L)
        assertFalse(RelaunchBackoff.canLaunch(back, t0 - 40 * min))
    }

    private companion object {
        val State0 = RelaunchBackoff.State()
    }
}
