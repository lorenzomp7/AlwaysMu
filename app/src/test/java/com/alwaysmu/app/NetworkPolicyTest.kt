package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkPolicyTest {

    @Test
    fun `classify senza rete attiva e offline con precedenza su tutto`() {
        // Anche con capacità non leggibili, captive portal o una rete che sembrerebbe valida:
        // senza rete attiva la connessione è certamente assente.
        assertEquals(NetworkState.OFFLINE, NetworkPolicy.classify(false, null, null, null))
        assertEquals(NetworkState.OFFLINE, NetworkPolicy.classify(false, true, true, false))
        assertEquals(NetworkState.OFFLINE, NetworkPolicy.classify(false, false, false, true))
        assertEquals(NetworkState.OFFLINE, NetworkPolicy.classify(false, true, false, false))
    }

    @Test
    fun `classify con una capacita non leggibile e unknown fail-open`() {
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, null, true, false))
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, true, null, false))
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, true, true, null))
        // Il null vince anche su «senza INTERNET»: non si blocca su un dato non letto.
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, false, null, false))
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, null, null, null))
    }

    @Test
    fun `classify con captive portal e unknown con precedenza`() {
        // Nemmeno validata diventa ONLINE, nemmeno senza INTERNET diventa OFFLINE.
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, true, true, true))
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, false, false, true))
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, false, true, true))
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, true, false, true))
    }

    @Test
    fun `classify senza capacita internet e offline`() {
        assertEquals(NetworkState.OFFLINE, NetworkPolicy.classify(true, false, false, false))
        assertEquals(NetworkState.OFFLINE, NetworkPolicy.classify(true, false, true, false))
    }

    @Test
    fun `classify con internet validata e online`() {
        assertEquals(NetworkState.ONLINE, NetworkPolicy.classify(true, true, true, false))
    }

    @Test
    fun `classify con internet non validata e unknown fail-open`() {
        assertEquals(NetworkState.UNKNOWN, NetworkPolicy.classify(true, true, false, false))
    }

    @Test
    fun `classify matrice completa con rete attiva e capacita note`() {
        // (INTERNET, VALIDATED, CAPTIVE_PORTAL, atteso): tutte le 8 combinazioni.
        val casi = listOf(
            listOf(false, false, false),
            listOf(false, false, true),
            listOf(false, true, false),
            listOf(false, true, true),
            listOf(true, false, false),
            listOf(true, false, true),
            listOf(true, true, false),
            listOf(true, true, true),
        )
        val attesi = listOf(
            NetworkState.OFFLINE,
            NetworkState.UNKNOWN,
            NetworkState.OFFLINE,
            NetworkState.UNKNOWN,
            NetworkState.UNKNOWN,
            NetworkState.UNKNOWN,
            NetworkState.ONLINE,
            NetworkState.UNKNOWN,
        )
        for ((capacita, atteso) in casi.zip(attesi)) {
            assertEquals(
                "INTERNET=${capacita[0]} VALIDATED=${capacita[1]} CAPTIVE=${capacita[2]}",
                atteso,
                NetworkPolicy.classify(true, capacita[0], capacita[1], capacita[2]),
            )
        }
    }

    @Test
    fun `blocksStart vero solo con app che aspetta rete offline e attesa gia messa`() {
        for (waits in listOf(false, true)) for (state in NetworkState.entries) for (wait in listOf(false, true)) {
            assertEquals(
                "$waits $state $wait",
                waits && state == NetworkState.OFFLINE && wait,
                NetworkPolicy.blocksStart(waits, state, wait),
            )
        }
    }

    @Test
    fun `senza rete il primo tentativo parte`() {
        assertFalse(NetworkPolicy.blocksStart(true, NetworkState.OFFLINE, false))
    }

    @Test
    fun `shouldRecheck vero solo da offline a online`() {
        val precedenti = listOf<NetworkState?>(null) + NetworkState.entries
        for (previous in precedenti) {
            for (current in NetworkState.entries) {
                assertEquals(
                    "$previous -> $current",
                    previous == NetworkState.OFFLINE && current == NetworkState.ONLINE,
                    NetworkPolicy.shouldRecheck(previous, current),
                )
            }
        }
    }

    @Test
    fun `si aspetta la rete per tutte le app tranne quelle con contenuti scaricati`() {
        assertTrue(NetworkPolicy.waitsForNetwork(hasOfflineContent = false))
        assertFalse(NetworkPolicy.waitsForNetwork(hasOfflineContent = true))
        // Con contenuti scaricati l'avvio non si rimanda nemmeno offline, con l'attesa già messa.
        assertFalse(NetworkPolicy.blocksStart(NetworkPolicy.waitsForNetwork(true), NetworkState.OFFLINE, true))
        assertTrue(NetworkPolicy.blocksStart(NetworkPolicy.waitsForNetwork(false), NetworkState.OFFLINE, true))
        assertFalse(NetworkPolicy.blocksStart(NetworkPolicy.waitsForNetwork(false), NetworkState.UNKNOWN, true))
    }

    @Test
    fun `fallimento senza Internet porta all attesa lunga e il ritorno della rete la toglie`() {
        assertTrue(NetworkPolicy.isOfflineFailure(true, true, NetworkState.OFFLINE))
        assertFalse(NetworkPolicy.isOfflineFailure(false, true, NetworkState.OFFLINE))
        assertFalse(NetworkPolicy.isOfflineFailure(true, false, NetworkState.OFFLINE))
        assertFalse(NetworkPolicy.isOfflineFailure(true, true, NetworkState.UNKNOWN))
        assertFalse(NetworkPolicy.isOfflineFailure(true, true, null))
        val long = RelaunchBackoff.onOfflineFailure(RelaunchBackoff.State(), 1_000L)
        // Attesa a parte: il contatore dei fallimenti non cambia (niente notifica né stato «dopo 5»).
        assertEquals(0, long.consecutiveFailures)
        assertFalse(RelaunchBackoff.canLaunch(long, 1_000L + 29 * 60_000L))
        assertTrue(RelaunchBackoff.canLaunch(long, 1_000L + 30 * 60_000L))
        assertFalse(long.noticeSent)
        assertTrue(NetworkPolicy.clearsOfflineWait(true, NetworkState.ONLINE))
        assertFalse(NetworkPolicy.clearsOfflineWait(false, NetworkState.ONLINE))
        assertFalse(NetworkPolicy.clearsOfflineWait(true, NetworkState.UNKNOWN))
        assertFalse(NetworkPolicy.clearsOfflineWait(true, null))
    }

    /** Stati visti in fila con la sola transizione pura, come fa il servizio. */
    private class Net(var seen: Boolean = false, var previous: NetworkState? = null, var waitActive: Boolean = false) {
        var rechecks = 0
        var clears = 0
        fun see(state: NetworkState): NetworkTransition {
            val t = NetworkPolicy.onNetworkState(seen, previous, state, waitActive)
            seen = t.seen
            previous = state
            if (t.clear) {
                waitActive = false
                clears++
            }
            if (t.recheck) rechecks++
            return t
        }
    }

    @Test
    fun `sequenza vera OFFLINE, UNKNOWN, ONLINE - l attesa per la rete si toglie e si ricontrolla`() {
        val net = Net(waitActive = true)
        for (s in listOf(NetworkState.OFFLINE, NetworkState.UNKNOWN, NetworkState.ONLINE)) net.see(s)
        assertEquals(1, net.clears)
        assertEquals(1, net.rechecks)
        assertFalse(net.seen)
        // Con il vecchio criterio (solo OFFLINE → ONLINE diretto) non si toglieva.
        assertFalse(NetworkPolicy.shouldRecheck(NetworkState.UNKNOWN, NetworkState.ONLINE))
    }

    @Test
    fun `stato iniziale OFFLINE letto all avvio - al ritorno della rete si ricontrolla`() {
        val net = Net()
        // Lettura iniziale: nessuno stato prima, rete assente.
        val first = net.see(NetworkState.OFFLINE)
        assertTrue(first.seen)
        assertFalse(first.recheck)
        // Primo callback uguale: nessun ricontrollo, l'assenza resta ricordata.
        assertFalse(net.see(NetworkState.OFFLINE).recheck)
        assertFalse(net.see(NetworkState.UNKNOWN).recheck)
        assertTrue(net.see(NetworkState.ONLINE).recheck)
        assertEquals(1, net.rechecks)
    }

    @Test
    fun `OFFLINE letto dal controllo e poi ONLINE dal callback - si ricontrolla`() {
        val net = Net(previous = NetworkState.ONLINE)
        net.see(NetworkState.OFFLINE) // lettura del controllo
        net.see(NetworkState.OFFLINE) // callback con lo stesso stato
        assertTrue(net.see(NetworkState.ONLINE).recheck)
    }

    @Test
    fun `ONLINE ripetuto o senza assenza - nessun ricontrollo, attesa tolta una volta sola`() {
        val net = Net(previous = NetworkState.ONLINE)
        assertFalse(net.see(NetworkState.ONLINE).recheck)
        assertFalse(net.see(NetworkState.UNKNOWN).recheck)
        assertFalse(net.see(NetworkState.ONLINE).recheck)
        val withWait = Net(previous = NetworkState.UNKNOWN, waitActive = true)
        val t = withWait.see(NetworkState.ONLINE)
        assertTrue(t.clear)
        assertTrue(t.recheck)
        assertFalse(withWait.see(NetworkState.ONLINE).clear)
        assertEquals(1, withWait.rechecks)
    }

    @Test
    fun `UNKNOWN non cancella l assenza vista e non toglie l attesa`() {
        val t = NetworkPolicy.onNetworkState(seen = true, previous = NetworkState.OFFLINE, state = NetworkState.UNKNOWN, waitActive = true)
        assertEquals(NetworkTransition(seen = true, clear = false, recheck = false), t)
    }
}
