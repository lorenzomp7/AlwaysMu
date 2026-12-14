package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnackbarPolicyTest {

    private fun bt(name: String, addr: String = "AB:CD") =
        DeviceKey(DeviceKind.BLUETOOTH, name, addr)

    // ---------- decide: matrice caso × cambiato ----------

    @Test
    fun `tre casi dell'Excel e le azioni distruttive con Annulla`() {
        assertEquals(
            listOf(
                SnackbarCase.VOLUME_CHANGE,
                SnackbarCase.SERVICE_STOP,
                SnackbarCase.APP_NOT_RESPONDING,
                SnackbarCase.DEVICE_FORGET,
                SnackbarCase.QUIET_WINDOW_DELETE,
                SnackbarCase.BROWSER_URL_DELETE,
                SnackbarCase.DIAG_RESET,
                SnackbarCase.COMPANION_REMOVE,
            ),
            SnackbarCase.entries,
        )
        assertEquals(
            listOf(SnackbarActionKind.UNDO, SnackbarActionKind.RETRY),
            SnackbarActionKind.entries,
        )
    }

    @Test
    fun `azioni che non si possono rifare si compiono alla chiusura senza Annulla`() {
        val deferred = SnackbarCase.entries.filter { SnackbarPolicy.commitsOnDismiss(it) }
        assertEquals(listOf(SnackbarCase.DIAG_RESET, SnackbarCase.COMPANION_REMOVE), deferred)
    }

    @Test
    fun `annulla della pagina cancellata solo se non ne e stata salvata un'altra`() {
        assertTrue(SnackbarPolicy.canUndoBrowserUrlDelete(null))
        assertFalse(SnackbarPolicy.canUndoBrowserUrlDelete("https://open.spotify.com/playlist/x"))
    }

    @Test
    fun `invariato nessuna snackbar per nessun caso`() {
        for (case in SnackbarCase.entries) {
            assertNull("$case", SnackbarPolicy.decide(case, changed = false))
        }
    }

    @Test
    fun `volume rilasciato sullo stesso valore nessuna snackbar`() {
        assertNull(SnackbarPolicy.decide(SnackbarCase.VOLUME_CHANGE, changed = false))
    }

    @Test
    fun `cambiato annulla ovunque tranne riprova per l'app che non risponde`() {
        val attese = mapOf(
            SnackbarCase.VOLUME_CHANGE to SnackbarActionKind.UNDO,
            SnackbarCase.SERVICE_STOP to SnackbarActionKind.UNDO,
            SnackbarCase.APP_NOT_RESPONDING to SnackbarActionKind.RETRY,
            SnackbarCase.DEVICE_FORGET to SnackbarActionKind.UNDO,
            SnackbarCase.QUIET_WINDOW_DELETE to SnackbarActionKind.UNDO,
            SnackbarCase.BROWSER_URL_DELETE to SnackbarActionKind.UNDO,
            SnackbarCase.DIAG_RESET to SnackbarActionKind.UNDO,
            SnackbarCase.COMPANION_REMOVE to SnackbarActionKind.UNDO,
        )
        assertEquals(SnackbarCase.entries.toSet(), attese.keys)
        for ((case, action) in attese) {
            assertEquals("$case", SnackbarPlan(case, action, 12_000), SnackbarPolicy.decide(case, true))
        }
    }

    @Test
    fun `avvisi informativi quattro secondi, piu brevi di quelli con azione`() {
        assertEquals(4_000, SnackbarPolicy.INFO_DURATION_MS)
        assertTrue(SnackbarPolicy.INFO_DURATION_MS < SnackbarPlan(SnackbarCase.VOLUME_CHANGE, SnackbarActionKind.UNDO).durationMs)
    }

    @Test
    fun `non risponde solo al primo fallimento di una serie`() {
        var series = FailureSeries(failureSeq = 0L, successSeq = 0L)
        val shows = mutableListOf<Boolean>()
        for (f in 1L..3L) {
            val n = SnackbarPolicy.onAttemptSeqs(series, failureSeq = f, successSeq = 0L)
            shows += n.show
            series = n.series
        }
        assertEquals(listOf(true, false, false), shows)
        // Stessi contatori: niente di nuovo.
        assertFalse(SnackbarPolicy.onAttemptSeqs(series, 3L, 0L).show)
    }

    @Test
    fun `successo chiude la serie, il fallimento dopo si mostra`() {
        var series = SnackbarPolicy.onAttemptSeqs(FailureSeries(0L, 0L), 1L, 0L).series
        series = SnackbarPolicy.onAttemptSeqs(series, 1L, 1L).series
        assertFalse(series.shown)
        assertTrue(SnackbarPolicy.onAttemptSeqs(series, 2L, 1L).show)
        // Successo e fallimento nuovi insieme: serie nuova, si mostra.
        val shown = SnackbarPolicy.onAttemptSeqs(FailureSeries(1L, 0L, shown = true), 2L, 1L)
        assertTrue(shown.show)
    }

    @Test
    fun `riprova chiude la serie e un avviso non comparso resta da mostrare`() {
        val shown = SnackbarPolicy.onAttemptSeqs(FailureSeries(0L, 0L), 1L, 0L).series
        assertTrue(shown.shown)
        assertTrue(SnackbarPolicy.onAttemptSeqs(SnackbarPolicy.onRetry(shown), 2L, 0L).show)
        assertTrue(SnackbarPolicy.onAttemptSeqs(SnackbarPolicy.notDisplayed(shown), 2L, 0L).show)
    }

    @Test
    fun `fallimento visto in secondo piano non consuma la serie`() {
        // Primo fallimento arrivato dopo onPause: contatori aggiornati, avviso non mostrato.
        val background = SnackbarPolicy.onAttemptSeqs(FailureSeries(0L, 0L), 1L, 0L)
        assertTrue(background.show)
        val series = SnackbarPolicy.notDisplayed(background.series)
        assertEquals(1L, series.failureSeq)
        // Stessi contatori al ritorno: niente avviso vecchio; il fallimento dopo si mostra.
        assertFalse(SnackbarPolicy.onAttemptSeqs(series, 1L, 0L).show)
        assertTrue(SnackbarPolicy.onAttemptSeqs(series, 2L, 0L).show)
    }

    @Test
    fun `solo successi non mostrano nulla`() {
        val n = SnackbarPolicy.onAttemptSeqs(FailureSeries(0L, 0L), 0L, 5L)
        assertFalse(n.show)
        assertEquals(FailureSeries(0L, 5L, shown = false), n.series)
    }

    @Test
    fun `fallimento nuovo solo se successivo all'ultimo visto`() {
        assertTrue(AttemptNotice.isNew(seq = 3L, lastSeen = 2L))
        assertFalse(AttemptNotice.isNew(seq = 2L, lastSeen = 2L))
        assertFalse(AttemptNotice.isNew(seq = 0L, lastSeen = 0L))
    }

    @Test
    fun `durata predefinita dodici secondi`() {
        assertEquals(12_000, SnackbarPlan(SnackbarCase.VOLUME_CHANGE, SnackbarActionKind.UNDO).durationMs)
        for (case in SnackbarCase.entries) {
            assertEquals("$case", 12_000, SnackbarPolicy.decide(case, true)?.durationMs)
        }
    }

    // ---------- restoreDevice: assente ----------

    @Test
    fun `assente si rimette lo snapshot esatto in fondo`() {
        val altro = DeviceProfile(bt("Altro", "11:22"), volumePercent = 30)
        val snapshot = DeviceProfile(
            bt("Cuffie"), enabled = false, appKey = "com.spotify.music",
            volumePercent = 55, enforceVolume = true, graceSec = 5,
            openAppFirst = true, askOnConnect = true, maxVolumePercent = 70,
        )
        assertEquals(
            listOf(altro, snapshot),
            SnackbarPolicy.restoreDevice(listOf(altro), snapshot),
        )
        assertEquals(listOf(snapshot), SnackbarPolicy.restoreDevice(emptyList(), snapshot))
    }

    @Test
    fun `assente con rubrica piena rifiuto senza sfrattare nessuno`() {
        val piena = (1..DeviceProfiles.MAX_DEVICES).map {
            DeviceProfile(bt("Disp$it", "%02X:%02X".format(it, it)), volumePercent = it)
        }
        assertEquals(DeviceProfiles.MAX_DEVICES, piena.size)
        assertNull(SnackbarPolicy.restoreDevice(piena, DeviceProfile(bt("Cuffie"), volumePercent = 55)))
        // Con un posto libero invece si rimette, fino al massimo.
        val quasi = piena.dropLast(1)
        val rimessa = SnackbarPolicy.restoreDevice(quasi, DeviceProfile(bt("Cuffie"), volumePercent = 55))
        assertEquals(DeviceProfiles.MAX_DEVICES, rimessa?.size)
        assertEquals(bt("Cuffie"), rimessa?.last()?.key)
    }

    @Test
    fun `altoparlante assente si rimettono solo le scelte`() {
        val snapshot = DeviceProfile(
            DeviceKey.SPEAKER, volumePercent = 40, openAppFirst = false, maxVolumePercent = 60,
        )
        assertEquals(listOf(snapshot), SnackbarPolicy.restoreDevice(emptyList(), snapshot))
    }

    // ---------- restoreDevice: ricreato di default ----------

    @Test
    fun `ricreato di default sostituito conservando la chiave corrente`() {
        // Rivisto alla connessione dopo un rinomino: stessa addr, nome nuovo.
        val ricreato = DeviceProfile(bt("Cuffie nuove"))
        val altro = DeviceProfile(bt("Altro", "11:22"))
        val snapshot = DeviceProfile(bt("Cuffie"), enabled = false, volumePercent = 55, graceSec = 5)
        assertEquals(
            listOf(snapshot.copy(key = bt("Cuffie nuove")), altro),
            SnackbarPolicy.restoreDevice(listOf(ricreato, altro), snapshot),
        )
    }

    @Test
    fun `ricreato senza indirizzo trovato per nome e sostituito`() {
        // Profilo vecchio senza addr, ricreato con addr: find lo ritrova per nome.
        val ricreato = DeviceProfile(bt("Cuffie", ""))
        val snapshot = DeviceProfile(bt("Cuffie"), volumePercent = 55)
        assertEquals(
            listOf(snapshot.copy(key = bt("Cuffie", ""))),
            SnackbarPolicy.restoreDevice(listOf(ricreato), snapshot),
        )
    }

    @Test
    fun `snapshot di default su ricreato di default resta la chiave corrente`() {
        val ricreato = DeviceProfile(bt("Cuffie nuove"))
        val snapshot = DeviceProfile(bt("Cuffie"))
        assertEquals(
            listOf(ricreato),
            SnackbarPolicy.restoreDevice(listOf(ricreato), snapshot),
        )
    }

    // ---------- restoreDevice: già uguale / modificato ----------

    @Test
    fun `gia uguale nelle scelte rubrica invariata anche con nome nuovo`() {
        val corrente = DeviceProfile(bt("Cuffie nuove"), enabled = false, volumePercent = 55)
        val snapshot = DeviceProfile(bt("Cuffie"), enabled = false, volumePercent = 55)
        val book = listOf(corrente)
        assertEquals(book, SnackbarPolicy.restoreDevice(book, snapshot))
    }

    @Test
    fun `modificato nel frattempo conflitto per ogni scelta diversa`() {
        val snapshot = DeviceProfile(bt("Cuffie"), volumePercent = 55)
        val modifiche = listOf(
            DeviceProfile(bt("Cuffie"), enabled = false),
            DeviceProfile(bt("Cuffie"), appKey = "com.spotify.music"),
            DeviceProfile(bt("Cuffie"), volumePercent = 60),
            DeviceProfile(bt("Cuffie"), volumePercent = 55, enforceVolume = true),
            DeviceProfile(bt("Cuffie"), graceSec = 5),
            DeviceProfile(bt("Cuffie"), openAppFirst = true),
            DeviceProfile(bt("Cuffie"), askOnConnect = true),
            DeviceProfile(bt("Cuffie"), maxVolumePercent = 70),
            DeviceProfile(bt("Cuffie"), saveManualVolume = true),
            DeviceProfile(
                bt("Cuffie"), volumePercent = 55,
                disconnectVolumeMode = DisconnectVolumeMode.RESTORE,
            ),
            // Anche rinominato e modificato: conflitto, non sostituzione.
            DeviceProfile(bt("Cuffie nuove"), volumePercent = 60),
        )
        for (corrente in modifiche) {
            assertNull("$corrente", SnackbarPolicy.restoreDevice(listOf(corrente), snapshot))
        }
    }

    @Test
    fun `altoparlante modificato conflitto uguale invariato`() {
        val snapshot = DeviceProfile(DeviceKey.SPEAKER, volumePercent = 40)
        // enabled dell'altoparlante non conta: è «Avvia la musica su».
        val uguale = DeviceProfile(DeviceKey.SPEAKER, enabled = false, volumePercent = 40)
        assertEquals(listOf(uguale), SnackbarPolicy.restoreDevice(listOf(uguale), snapshot))
        val modificato = DeviceProfile(DeviceKey.SPEAKER, volumePercent = 50)
        assertNull(SnackbarPolicy.restoreDevice(listOf(modificato), snapshot))
        // Per l'altoparlante il volume alla disconnessione non conta.
        val discDiverso = DeviceProfile(
            DeviceKey.SPEAKER, volumePercent = 40,
            disconnectVolumeMode = DisconnectVolumeMode.LEARN,
        )
        assertEquals(listOf(discDiverso), SnackbarPolicy.restoreDevice(listOf(discDiverso), snapshot))
    }

    @Test
    fun `altro dispositivo con lo stesso nome non e un conflitto`() {
        // Stesso nome, addr diversa: è un altro apparecchio, lo snapshot si rimette.
        val altro = DeviceProfile(bt("Cuffie", "11:22"), volumePercent = 30)
        val snapshot = DeviceProfile(bt("Cuffie"), volumePercent = 55)
        assertEquals(
            listOf(altro, snapshot),
            SnackbarPolicy.restoreDevice(listOf(altro), snapshot),
        )
    }

    @Test
    fun `annulla dimentica ripristina anche ri-sincronizza volume`() {
        // Snapshot con il solo nudge acceso (Piano N° 43): è una scelta
        // propria, il ricreato di default si sostituisce e l'annullamento
        // lo rimette; un profilo corrente col solo nudge non è «ricreato
        // di default» e non si sovrascrive.
        val snapshot = DeviceProfile(bt("Cuffie"), volumeNudge = true)
        assertFalse(snapshot.isDefault)
        assertEquals(
            listOf(snapshot),
            SnackbarPolicy.restoreDevice(listOf(DeviceProfile(bt("Cuffie"))), snapshot),
        )
        assertEquals(
            listOf(snapshot),
            SnackbarPolicy.restoreDevice(emptyList(), snapshot),
        )
        assertNull(
            SnackbarPolicy.restoreDevice(
                listOf(DeviceProfile(bt("Cuffie"), volumeNudge = true)),
                DeviceProfile(bt("Cuffie"), volumePercent = 55),
            ),
        )
        // Già uguale anche nel nudge: rubrica invariata.
        assertEquals(
            listOf(snapshot),
            SnackbarPolicy.restoreDevice(listOf(snapshot), snapshot),
        )
    }

    @Test
    fun `restoreDevice - le scelte AMDEV8 contano come scelte proprie`() {
        val key = DeviceKey(DeviceKind.BLUETOOTH, "Cuffie", "AB:CD")
        val recreated = DeviceProfiles.touch(emptyList(), key).first
        for (snap in listOf(
            DeviceProfile(key, gradualVolume = true),
            DeviceProfile(key, homeReturn = false),
            DeviceProfile(key, ignoreQuietHours = true),
            DeviceProfile(key, emptyAction = EmptyAction.NOTHING),
            DeviceProfile(key, emptyAction = EmptyAction.PLAYLIST, playlistUri = "spotify:x"),
        )) {
            assertEquals(snap.toString(), snap, SnackbarPolicy.restoreDevice(recreated, snap)?.let { DeviceProfiles.find(it, key) })
        }
    }

    // ---------- replaces: snackbar da servizio o ritardata (Piani N° 60 e 62) ----------

    @Test
    fun `replaces - volume su volume dal servizio si aggiorna`() {
        assertTrue(
            SnackbarPolicy.replaces(
                SnackbarCase.VOLUME_CHANGE, SnackbarCase.VOLUME_CHANGE,
                fromService = true, activeHasAction = true,
            ),
        )
    }

    @Test
    fun `replaces - volume dal servizio non sostituisce Controllo fermato`() {
        assertFalse(
            SnackbarPolicy.replaces(
                SnackbarCase.SERVICE_STOP, SnackbarCase.VOLUME_CHANGE,
                fromService = true, activeHasAction = true,
            ),
        )
    }

    @Test
    fun `replaces - senza servizio sostituisce sempre`() {
        for (active in SnackbarCase.entries) for (new in SnackbarCase.entries) {
            assertTrue(SnackbarPolicy.replaces(active, new, fromService = false, activeHasAction = true))
        }
    }

    @Test
    fun `replaces - dal servizio senza snackbar con azione visibile sostituisce`() {
        assertTrue(
            SnackbarPolicy.replaces(null, SnackbarCase.VOLUME_CHANGE, fromService = true, activeHasAction = false),
        )
        assertTrue(
            SnackbarPolicy.replaces(
                SnackbarCase.SERVICE_STOP, SnackbarCase.APP_NOT_RESPONDING,
                fromService = true, activeHasAction = false,
            ),
        )
    }

    @Test
    fun `replaces - non risponde dal servizio resta come prima, mai sopra un'azione visibile`() {
        for (active in SnackbarCase.entries) {
            assertFalse(
                SnackbarPolicy.replaces(
                    active, SnackbarCase.APP_NOT_RESPONDING,
                    fromService = true, activeHasAction = true,
                ),
            )
        }
    }
}
