package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Finestra di tolleranza dopo la connessione di cuffie o auto (Piano N° 3 e 47)
 * e filtro dei doppioni di connessione (N° 4).
 */
class ConnectGraceTest {

    private val altro = "org.altro"
    private val spotify = "com.spotify.music"
    private val ytMusic = "com.google.android.apps.youtube.music"
    private val amazon = "com.amazon.mp3"
    private val poweramp = "com.maxmpz.audioplayer"

    // ---------- remainingMs ----------

    @Test
    fun `nessuna connessione nessuna attesa`() {
        assertEquals(0L, ConnectGrace.remainingMs(0L, 5_000L, 10_000L))
    }

    @Test
    fun `appena collegato resta tutta la finestra`() {
        assertEquals(10_000L, ConnectGrace.remainingMs(1_000L, 1_000L, 10_000L))
    }

    @Test
    fun `a meta finestra resta meta`() {
        assertEquals(5_000L, ConnectGrace.remainingMs(1_000L, 6_000L, 10_000L))
    }

    @Test
    fun `a fine finestra e dopo non resta nulla`() {
        assertEquals(0L, ConnectGrace.remainingMs(1_000L, 11_000L, 10_000L))
        assertEquals(0L, ConnectGrace.remainingMs(1_000L, 11_001L, 10_000L))
    }

    @Test
    fun `finestra zero nessuna attesa`() {
        assertEquals(0L, ConnectGrace.remainingMs(1_000L, 1_000L, 0L))
    }

    @Test
    fun `connessione nel futuro (riavvio) nessuna attesa`() {
        assertEquals(0L, ConnectGrace.remainingMs(5_000L, 1_000L, 10_000L))
    }

    // ---------- shouldAct ----------

    @Test
    fun `in finestra con musica ferma non si agisce`() {
        assertFalse(ConnectGrace.shouldAct(1_000L, 6_000L, 10_000L, musicPlaying = false))
    }

    @Test
    fun `finestra scaduta con musica ferma si agisce`() {
        assertTrue(ConnectGrace.shouldAct(1_000L, 11_000L, 10_000L, musicPlaying = false))
    }

    @Test
    fun `finestra scaduta con musica gia partita non si agisce`() {
        assertFalse(ConnectGrace.shouldAct(1_000L, 11_000L, 10_000L, musicPlaying = true))
    }

    @Test
    fun `senza connessione con musica ferma si agisce`() {
        assertTrue(ConnectGrace.shouldAct(0L, 5_000L, 10_000L, musicPlaying = false))
    }

    // ---------- effectiveGraceMs ----------

    @Test
    fun `attesa scelta dall'utente per un'app qualsiasi`() {
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(10, altro))
        assertEquals(0L, ConnectGrace.effectiveGraceMs(0, altro))
        assertEquals(30_000L, ConnectGrace.effectiveGraceMs(40, altro))
        assertEquals(0L, ConnectGrace.effectiveGraceMs(-5, altro))
    }

    @Test
    fun `app che riprendono da sole almeno 10 s`() {
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(0, spotify))
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(5, ytMusic))
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(0, amazon))
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(0, poweramp))
    }

    @Test
    fun `app che riprendono da sole rispettano un'attesa piu lunga fino a 30 s`() {
        assertEquals(20_000L, ConnectGrace.effectiveGraceMs(20, spotify))
        assertEquals(30_000L, ConnectGrace.effectiveGraceMs(40, spotify))
    }

    @Test
    fun `attesa calcolata da tutti i pacchetti dell'app scelta`() {
        assertEquals(10_000L, ConnectGrace.effectiveGraceMs(0, listOf("org.variante", spotify)))
        assertEquals(0L, ConnectGrace.effectiveGraceMs(0, listOf(altro, "deezer.android.app")))
        assertEquals(0L, ConnectGrace.effectiveGraceMs(0, emptyList()))
    }

    // ---------- isSelfResuming ----------

    @Test
    fun `app che riprendono da sole riconosciute`() {
        assertTrue(ConnectGrace.isSelfResuming(spotify))
        assertTrue(ConnectGrace.isSelfResuming(ytMusic))
        assertTrue(ConnectGrace.isSelfResuming(amazon))
        assertTrue(ConnectGrace.isSelfResuming(poweramp))
        assertFalse(ConnectGrace.isSelfResuming("deezer.android.app"))
    }

    @Test
    fun `app del catalogo che riprendono da sole riconosciute dai loro pacchetti`() {
        for (pkg in listOf(spotify, ytMusic, amazon)) {
            assertTrue(ConnectGrace.isSelfResuming(MusicApp.findKnown(pkg)!!.packages))
        }
        assertFalse(ConnectGrace.isSelfResuming(MusicApp.findKnown("deezer.android.app")!!.packages))
    }

    // ---------- clampSeconds ----------

    @Test
    fun `secondi limitati tra 0 e 30`() {
        assertEquals(0, ConnectGrace.clampSeconds(-1))
        assertEquals(0, ConnectGrace.clampSeconds(0))
        assertEquals(10, ConnectGrace.clampSeconds(10))
        assertEquals(30, ConnectGrace.clampSeconds(31))
        assertEquals(10, ConnectGrace.DEFAULT_GRACE_S)
        assertEquals(30, ConnectGrace.MAX_GRACE_S)
    }

    // ---------- coversPause ----------

    @Test
    fun `pausa vista durante la finestra non e dell'utente anche se confermata dopo`() {
        // Collegato a 1 s, finestra 10 s: fermata a 9 s, conferma a 12 s.
        assertTrue(ConnectGrace.coversPause(1_000L, 10_000L, 9_000L, 12_000L))
    }

    @Test
    fun `conferma durante la finestra`() {
        assertTrue(ConnectGrace.coversPause(1_000L, 10_000L, 2_000L, 5_000L))
    }

    @Test
    fun `pausa vista dopo la finestra puo essere dell'utente`() {
        assertFalse(ConnectGrace.coversPause(1_000L, 10_000L, 11_000L, 14_000L))
        assertFalse(ConnectGrace.coversPause(0L, 10_000L, 2_000L, 5_000L))
        assertFalse(ConnectGrace.coversPause(1_000L, 0L, 1_000L, 4_000L))
    }

    @Test
    fun `fermata nell'ultimo secondo rilevata a fine finestra e nella finestra col margine`() {
        // Collegato a 1 s, finestra 10 s (fine a 11 s): fermata a 10,5 s, rilevata a 11 s, conferma a 14 s.
        assertTrue(ConnectGrace.coversPause(1_000L, 10_000L, 11_000L, 14_000L, probeDelayMs = 1_000L))
    }

    @Test
    fun `fermata rilevata a fine finestra piu margine puo essere dell'utente`() {
        assertFalse(ConnectGrace.coversPause(1_000L, 10_000L, 12_000L, 15_000L, probeDelayMs = 1_000L))
    }

    @Test
    fun `senza finestra il margine non conta`() {
        assertFalse(ConnectGrace.coversPause(1_000L, 0L, 1_500L, 4_500L, probeDelayMs = 1_000L))
        assertFalse(ConnectGrace.coversPause(0L, 10_000L, 500L, 3_500L, probeDelayMs = 1_000L))
    }

    // ---------- reopensOnCarMode ----------

    @Test
    fun `modalita auto con la finestra ancora aperta non la riapre`() {
        // Bluetooth collegato a 1 s (finestra 10 s), Android Auto entra a 4 s.
        assertFalse(ConnectGrace.reopensOnCarMode(1_000L, 4_000L, 10_000L))
    }

    @Test
    fun `modalita auto senza finestra aperta la apre`() {
        assertTrue(ConnectGrace.reopensOnCarMode(0L, 4_000L, 10_000L))
        assertTrue(ConnectGrace.reopensOnCarMode(1_000L, 11_000L, 10_000L))
        assertTrue(ConnectGrace.reopensOnCarMode(1_000L, 2_000L, 0L))
    }

    // ---------- ConnectDedupe ----------

    @Test
    fun `stesso dispositivo entro 3 s scartato`() {
        val d = ConnectDedupe()
        assertTrue(d.accept("A", 1_000L))
        assertFalse(d.accept("A", 2_000L))
        assertFalse(d.accept("A", 3_999L))
        assertTrue(d.accept("A", 4_000L))
    }

    @Test
    fun `dispositivi diversi accettati entrambi`() {
        val d = ConnectDedupe()
        assertTrue(d.accept("A", 1_000L))
        assertTrue(d.accept("B", 1_500L))
    }

    @Test
    fun `finestra zero accetta tutto`() {
        val d = ConnectDedupe(0L)
        assertTrue(d.accept("A", 1_000L))
        assertTrue(d.accept("A", 1_000L))
    }

    @Test
    fun `doppione scartato non sposta l'inizio della finestra`() {
        val d = ConnectDedupe()
        assertTrue(d.accept("A", 1_000L))
        assertFalse(d.accept("A", 3_000L))
        // 4 s dalla connessione accettata (non 1 s dal doppione): nuova connessione.
        assertTrue(d.accept("A", 4_000L))
    }

    @Test
    fun `dispositivo rimosso e ricollegato non e un doppione`() {
        val d = ConnectDedupe()
        assertTrue(d.accept("A", 1_000L))
        d.forget("A")
        assertTrue(d.accept("A", 2_000L))
    }

    @Test
    fun `dimenticare un dispositivo non tocca gli altri`() {
        val d = ConnectDedupe()
        assertTrue(d.accept("A", 1_000L))
        assertTrue(d.accept("B", 1_000L))
        d.forget("B")
        d.forget("sconosciuto")
        assertFalse(d.accept("A", 2_000L))
        assertTrue(d.accept("B", 2_000L))
    }

    @Test
    fun `orologio tornato indietro (riavvio) accettato`() {
        val d = ConnectDedupe()
        assertTrue(d.accept("A", 10_000L))
        assertTrue(d.accept("A", 500L))
    }

    // ---------- connessione aggiunta: lampo, doppione, rientro in modalità auto (E, K) ----------

    @Test
    fun `classificazione dell'uscita aggiunta in tutte le combinazioni`() {
        for (accepted in listOf(true, false)) for (blip in listOf(true, false)) {
            assertEquals(AddedOutput.IN_CAR_MODE, ConnectGrace.classifyAdded(true, accepted, blip))
        }
        assertEquals(AddedOutput.DUPLICATE, ConnectGrace.classifyAdded(false, accepted = false, blip = true))
        assertEquals(AddedOutput.DUPLICATE, ConnectGrace.classifyAdded(false, accepted = false, blip = false))
        assertEquals(AddedOutput.RECONNECT_BLIP, ConnectGrace.classifyAdded(false, accepted = true, blip = true))
        assertEquals(AddedOutput.CONNECT, ConnectGrace.classifyAdded(false, accepted = true, blip = false))
    }

    @Test
    fun `solo una connessione vera toglie la pausa, il lampo apre solo la finestra`() {
        assertTrue(ConnectGrace.endsSnooze(AddedOutput.CONNECT))
        assertFalse(ConnectGrace.endsSnooze(AddedOutput.RECONNECT_BLIP))
        assertFalse(ConnectGrace.endsSnooze(AddedOutput.DUPLICATE))
        assertFalse(ConnectGrace.endsSnooze(AddedOutput.IN_CAR_MODE))
        assertTrue(ConnectGrace.opensGrace(AddedOutput.CONNECT))
        assertTrue(ConnectGrace.opensGrace(AddedOutput.RECONNECT_BLIP))
        assertFalse(ConnectGrace.opensGrace(AddedOutput.DUPLICATE))
        assertFalse(ConnectGrace.opensGrace(AddedOutput.IN_CAR_MODE))
    }

    @Test
    fun `ricollegamento entro 5 s dalla rimozione e un lampo`() {
        assertFalse(ConnectGrace.withinBlip(0L, 10_000L))
        assertTrue(ConnectGrace.withinBlip(10_000L, 14_999L))
        assertFalse(ConnectGrace.withinBlip(10_000L, 15_000L))
        assertFalse(ConnectGrace.withinBlip(10_000L, 9_000L))
        assertEquals(5_000L, ConnectGrace.RECONNECT_BLIP_MS)
    }

    @Test
    fun `uscita esterna presente entro 5 min dal boot conta come connessione`() {
        assertTrue(ConnectGrace.startupConnect(true, 40_000L))
        assertTrue(ConnectGrace.startupConnect(true, ConnectGrace.STARTUP_CONNECT_MS))
        assertFalse(ConnectGrace.startupConnect(true, ConnectGrace.STARTUP_CONNECT_MS + 1))
        assertFalse(ConnectGrace.startupConnect(false, 40_000L))
        assertFalse(ConnectGrace.startupConnect(true, -1L))
        assertEquals(5 * 60_000L, ConnectGrace.STARTUP_CONNECT_MS)
    }

    @Test
    fun `dispositivo rimosso con onRemoved e ricollegato e accettato e lampo entro 5 s`() {
        val d = ConnectDedupe()
        assertTrue(d.accept("A", 1_000L))
        d.onRemoved("A", 2_000L)
        assertTrue(d.isBlip("A", 4_000L))
        assertTrue(d.accept("A", 4_000L))
        assertFalse(d.isBlip("A", 7_000L))
        assertFalse(d.isBlip("B", 4_000L))
    }

    @Test
    fun `rimozione dopo l'ingresso in modalita auto si vede, prima no`() {
        val d = ConnectDedupe()
        d.onRemoved("A", 5_000L)
        assertTrue(d.removedSince("A", 5_000L))
        assertTrue(d.removedSince("A", 4_000L))
        // Rimozione prima dell'ingresso in modalità auto: non conta.
        assertFalse(d.removedSince("A", 6_000L))
        assertFalse(d.removedSince("B", 1_000L))
        // Nessun ingresso (0): mai.
        assertFalse(d.removedSince("A", 0L))
    }

    // ---------- tolleranza per la rimozione all'ingresso in modalità auto (correzione 6) ----------

    @Test
    fun `ricomparsa in modalita auto conta le rimozioni fino a 5 s prima dell'ingresso`() {
        assertEquals(95_000L, ConnectGrace.carReappearSince(100_000L))
        // Ingresso sconosciuto: nessuna rimozione conta.
        assertEquals(0L, ConnectGrace.carReappearSince(0L))
        // Ingresso nei primi 5 s di uptime: il confine resta positivo (0 vorrebbe dire «mai»).
        assertEquals(1L, ConnectGrace.carReappearSince(3_000L))
        val d = ConnectDedupe()
        d.onRemoved("A", 100_000L)
        assertTrue(d.removedSince("A", ConnectGrace.carReappearSince(100_001L)))
        assertTrue(d.removedSince("A", ConnectGrace.carReappearSince(105_000L)))
        assertFalse(d.removedSince("A", ConnectGrace.carReappearSince(105_001L)))
    }

    // ---------- attesa tra due aperture (correzione 7) ----------

    @Test
    fun `solo una connessione vera azzera l'attesa tra due aperture`() {
        assertTrue(ConnectGrace.resetsLaunchWait(AddedOutput.CONNECT))
        assertFalse(ConnectGrace.resetsLaunchWait(AddedOutput.RECONNECT_BLIP))
        assertFalse(ConnectGrace.resetsLaunchWait(AddedOutput.DUPLICATE))
        assertFalse(ConnectGrace.resetsLaunchWait(AddedOutput.IN_CAR_MODE))
    }
}
