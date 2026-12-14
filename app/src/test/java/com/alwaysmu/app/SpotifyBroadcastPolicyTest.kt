package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyBroadcastPolicyTest {

    private val t0 = 1_000_000L

    @Test
    fun `estrae entrambi gli stati solo dal broadcast di riproduzione Spotify`() {
        assertEquals(
            true,
            SpotifyBroadcastPolicy.playingState(
                action = SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED,
                hasPlayingExtra = true,
                playing = true,
            ),
        )
        assertEquals(
            false,
            SpotifyBroadcastPolicy.playingState(
                action = SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED,
                hasPlayingExtra = true,
                playing = false,
            ),
        )
    }

    @Test
    fun `ignora azioni diverse o broadcast senza stato`() {
        assertEquals(
            null,
            SpotifyBroadcastPolicy.playingState(
                action = "com.spotify.music.metadatachanged",
                hasPlayingExtra = true,
                playing = true,
            ),
        )
        assertEquals(
            null,
            SpotifyBroadcastPolicy.playingState(
                action = SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED,
                hasPlayingExtra = false,
                playing = true,
            ),
        )
    }

    @Test
    fun `suona solo entro 60 s dall'ultimo playing true e con audio locale`() {
        val last = SpotifyBroadcast(playing = true, atMs = t0)
        assertTrue(SpotifyBroadcastPolicy.isPlaying(last, t0, audioActive = true, spotifyInstalled = true))
        assertTrue(SpotifyBroadcastPolicy.isPlaying(last, t0 + SpotifyBroadcastPolicy.MAX_AGE_MS, true, true))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, t0 + SpotifyBroadcastPolicy.MAX_AGE_MS + 1, true, true))
        // Senza audio locale (Spotify chiuso senza playing=false, broadcast finto, Connect) non suona.
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, t0 + 1_000L, audioActive = false, spotifyInstalled = true))
        // Spotify non installato: un broadcast di un'altra app non conta.
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, t0 + 1_000L, audioActive = true, spotifyInstalled = false))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(SpotifyBroadcast(false, t0), t0, true, true))
        assertFalse(SpotifyBroadcastPolicy.isPlaying(null, t0, true, true))
        // Orologio indietro: il broadcast «dal futuro» non vale.
        assertFalse(SpotifyBroadcastPolicy.isPlaying(last, t0 - 1, true, true))
    }

    @Test
    fun `lo stato scade senza audio locale o dopo 60 s`() {
        val last = SpotifyBroadcast(playing = true, atMs = t0)
        assertEquals(last, SpotifyBroadcastPolicy.retain(last, t0 + 5_000L, audioActive = true, spotifyInstalled = true))
        assertNull(SpotifyBroadcastPolicy.retain(last, t0 + 5_000L, audioActive = false, spotifyInstalled = true))
        assertNull(SpotifyBroadcastPolicy.retain(last, t0 + 61_000L, audioActive = true, spotifyInstalled = true))
        assertNull(SpotifyBroadcastPolicy.retain(last, t0 + 5_000L, audioActive = true, spotifyInstalled = false))
    }

    @Test
    fun `titolo solo da metadatachanged sanificato e troncato`() {
        val meta = SpotifyBroadcastPolicy.ACTION_METADATA_CHANGED
        assertEquals("Brano bello", SpotifyBroadcastPolicy.trackTitle(meta, true, " Brano\nbello "))
        assertNull(SpotifyBroadcastPolicy.trackTitle(meta, true, "  "))
        assertNull(SpotifyBroadcastPolicy.trackTitle(meta, false, "Brano"))
        assertNull(SpotifyBroadcastPolicy.trackTitle(
            SpotifyBroadcastPolicy.ACTION_PLAYBACK_STATE_CHANGED, true, "Brano",
        ))
        assertNull(SpotifyBroadcastPolicy.trackTitle(null, true, "Brano"))
        val long = SpotifyBroadcastPolicy.trackTitle(meta, true, "z".repeat(300))!!
        assertEquals(FreeTextPolicy.MAX_TRACK_TITLE_CHARS, long.codePointCount(0, long.length))
        assertTrue(long.endsWith("…"))
    }

    @Test
    fun `titolo nello stato solo finche spotify suona davvero`() {
        val playing = SpotifyBroadcast(playing = true, atMs = t0)
        assertEquals("Brano", SpotifyBroadcastPolicy.statusTitle(playing, "Brano", t0 + 1_000L, true, true))
        // Pausa, scaduto, senza audio locale, Spotify assente, titolo assente: niente titolo.
        assertNull(SpotifyBroadcastPolicy.statusTitle(SpotifyBroadcast(false, t0), "Brano", t0, true, true))
        assertNull(SpotifyBroadcastPolicy.statusTitle(playing, "Brano", t0 + 61_000L, true, true))
        assertNull(SpotifyBroadcastPolicy.statusTitle(playing, "Brano", t0, audioActive = false, spotifyInstalled = true))
        assertNull(SpotifyBroadcastPolicy.statusTitle(playing, "Brano", t0, true, spotifyInstalled = false))
        assertNull(SpotifyBroadcastPolicy.statusTitle(playing, null, t0, true, true))
        assertNull(SpotifyBroadcastPolicy.statusTitle(null, "Brano", t0, true, true))
    }

    @Test
    fun `registro codice chiuso ai cambi e al massimo una riga ogni 30 s`() {
        assertEquals("PLAY", SpotifyBroadcastPolicy.logDetail(true))
        assertEquals("PAUSE", SpotifyBroadcastPolicy.logDetail(false))
        assertTrue(SpotifyBroadcastPolicy.shouldLog(true, null, null, "PLAY", t0))
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, "PLAY", t0, "PLAY", t0 + 60_000L))
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, "PLAY", t0, "PAUSE", t0 + 1_000L))
        assertTrue(SpotifyBroadcastPolicy.shouldLog(
            true, "PLAY", t0, "PAUSE", t0 + SpotifyBroadcastPolicy.MIN_LOG_INTERVAL_MS,
        ))
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, "PLAY", t0, "PAUSE", t0 - 1))
        // A controllo fermo nessuna riga, neanche al primo broadcast o a un cambio.
        assertFalse(SpotifyBroadcastPolicy.shouldLog(false, null, null, "PLAY", t0))
        assertFalse(SpotifyBroadcastPolicy.shouldLog(
            false, "PLAY", t0, "PAUSE", t0 + SpotifyBroadcastPolicy.MIN_LOG_INTERVAL_MS,
        ))
        // Dedup seminato dallo sticky (dettaglio senza istante): stesso stato niente
        // riga, primo cambio vero registra subito.
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, "PLAY", null, "PLAY", t0))
        assertTrue(SpotifyBroadcastPolicy.shouldLog(true, "PLAY", null, "PAUSE", t0))
        // La riga SPOT si salva e si rilegge senza titolo; testo formattato col solo stato.
        val event = LogEvent(1_700_000_000_000L, LogType.SPOTIFY, "com.spotify.music", "PLAY")
        assertEquals(listOf(event), EventLog.parse(EventLog.write(listOf(event))))
        assertEquals("Spotify (broadcast): in riproduzione", EventLogFormat.text(event))
        assertEquals("Spotify (broadcast): in pausa", EventLogFormat.text(event.copy(detail = "PAUSE")))
    }

    @Test
    fun `titleRefresh - subito solo se lo stato mostra la riproduzione e il titolo e cambiato`() {
        // Piano N° 27 (b): nuovo titolo con stato «in riproduzione» mostrato, non da sticky.
        val now = t0
        assertTrue(SpotifyBroadcastPolicy.titleRefresh(false, true, null, "Brano", null, now))
        assertTrue(SpotifyBroadcastPolicy.titleRefresh(false, true, "Vecchio", "Nuovo", null, now))
        // Ogni condizione da sola basta a negarlo.
        assertFalse("sticky", SpotifyBroadcastPolicy.titleRefresh(true, true, "Vecchio", "Nuovo", null, now))
        assertFalse("stato non in riproduzione", SpotifyBroadcastPolicy.titleRefresh(false, false, "Vecchio", "Nuovo", null, now))
        assertFalse("titolo uguale", SpotifyBroadcastPolicy.titleRefresh(false, true, "Brano", "Brano", null, now))
        assertFalse("nuovo titolo assente", SpotifyBroadcastPolicy.titleRefresh(false, true, "Vecchio", null, null, now))
        assertFalse("assente e assente", SpotifyBroadcastPolicy.titleRefresh(false, true, null, null, null, now))
    }

    @Test
    fun `titleRefresh - raffica entro l'intervallo un solo refresh, dopo di nuovo`() {
        val gap = SpotifyBroadcastPolicy.MIN_TITLE_REFRESH_MS
        assertTrue(gap in 2_000L..5_000L)
        // Prima volta: refresh. Poi ogni titolo diverso entro l'intervallo no.
        assertTrue(SpotifyBroadcastPolicy.titleRefresh(false, true, "A", "B", null, t0))
        assertFalse(SpotifyBroadcastPolicy.titleRefresh(false, true, "B", "C", t0, t0 + 1))
        assertFalse(SpotifyBroadcastPolicy.titleRefresh(false, true, "B", "C", t0, t0 + gap - 1))
        // Allo scadere dell'intervallo di nuovo.
        assertTrue(SpotifyBroadcastPolicy.titleRefresh(false, true, "B", "C", t0, t0 + gap))
    }

    @Test
    fun `titleRefresh - titolo scaduto poi metadata poi stato di riproduzione`() {
        // Spotify non suona più da oltre MAX_AGE_MS: il titolo non si mostra. Il metadata nuovo da
        // solo non basta (segnale scaduto), il playbackstatechanged playing=true che segue sì.
        val old = SpotifyBroadcast(true, t0)
        val late = t0 + SpotifyBroadcastPolicy.MAX_AGE_MS + 1
        val shown = SpotifyBroadcastPolicy.statusTitle(old, "Vecchio", late, true, true)
        assertNull(shown)
        val afterMeta = SpotifyBroadcastPolicy.statusTitle(old, "Nuovo", late, true, true)
        assertFalse(SpotifyBroadcastPolicy.titleRefresh(false, true, shown, afterMeta, null, late))
        val fresh = SpotifyBroadcast(true, late + 10)
        val afterState = SpotifyBroadcastPolicy.statusTitle(fresh, "Nuovo", late + 10, true, true)
        assertEquals("Nuovo", afterState)
        assertTrue(SpotifyBroadcastPolicy.titleRefresh(false, true, shown, afterState, null, late + 10))
    }

    @Test
    fun `logOnTitleChange - riga solo per un titolo nuovo mostrato, mai da sticky`() {
        assertTrue(SpotifyBroadcastPolicy.logOnTitleChange(false, "A", "B"))
        assertTrue(SpotifyBroadcastPolicy.logOnTitleChange(false, null, "B"))
        assertFalse(SpotifyBroadcastPolicy.logOnTitleChange(true, "A", "B"))
        assertFalse(SpotifyBroadcastPolicy.logOnTitleChange(false, "A", "A"))
        assertFalse(SpotifyBroadcastPolicy.logOnTitleChange(false, "A", null))
    }

    @Test
    fun `logTitle con emoji - resta entro 40 unita con i puntini e la chiave coincide col registro`() {
        val emoji = "\uD83C\uDFB5".repeat(60)
        val t = SpotifyBroadcastPolicy.logTitle(emoji)
        assertTrue(t.length <= 40)
        assertTrue(t.endsWith("…"))
        // Quello che il registro salva dopo la ripulitura è identico: nessuna perdita dei puntini.
        assertEquals(t, DeviceProfiles.sanitizeName(t))
        assertEquals(t, LogEvent(1L, LogType.SPOTIFY, "com.spotify.music", "PLAY", name = t).sanitized().name)
    }

    @Test
    fun `dedup seminato dallo sticky con titolo - lo stesso brano non scrive una riga`() {
        val seeded = SpotifyBroadcastPolicy.logKey(true, "Brano")
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, seeded, null, SpotifyBroadcastPolicy.logKey(true, "Brano"), t0))
        assertTrue(SpotifyBroadcastPolicy.shouldLog(true, seeded, null, SpotifyBroadcastPolicy.logKey(true, "Altro"), t0))
    }

    @Test
    fun `logTitle - al massimo 40 caratteri, ripulito, vuoto se manca`() {
        // Piano N° 27 (a), decisione di Lorenzo: il titolo sta nel registro come il nome del dispositivo.
        assertEquals("", SpotifyBroadcastPolicy.logTitle(null))
        assertEquals("", SpotifyBroadcastPolicy.logTitle("   "))
        assertEquals("Bohemian Rhapsody", SpotifyBroadcastPolicy.logTitle("Bohemian Rhapsody"))
        val long = SpotifyBroadcastPolicy.logTitle("x".repeat(90))
        assertEquals(40, long.length)
        assertTrue(long.endsWith("…"))
        // Bidi, zero-width e a capo spariscono o diventano spazi.
        assertEquals("Ab c", SpotifyBroadcastPolicy.logTitle("A\u202Eb\u200B\nc"))
        assertEquals(SpotifyBroadcastPolicy.MAX_LOG_TITLE_CHARS, 40)
    }

    @Test
    fun `logKey - cambia con lo stato e con il titolo`() {
        assertEquals("PLAY|Brano", SpotifyBroadcastPolicy.logKey(true, "Brano"))
        assertEquals("PAUSE|Brano", SpotifyBroadcastPolicy.logKey(false, "Brano"))
        assertEquals("PLAY|", SpotifyBroadcastPolicy.logKey(true, null))
        // Due titoli lunghi uguali nei primi 40 caratteri hanno la stessa chiave.
        val a = "y".repeat(60) + "A"
        val b = "y".repeat(60) + "B"
        assertEquals(SpotifyBroadcastPolicy.logKey(true, a), SpotifyBroadcastPolicy.logKey(true, b))
    }

    @Test
    fun `shouldLog con titolo - nuovo brano scrive una riga, al massimo una ogni 30 s, a controllo fermo nessuna`() {
        val k1 = SpotifyBroadcastPolicy.logKey(true, "Uno")
        val k2 = SpotifyBroadcastPolicy.logKey(true, "Due")
        val gap = SpotifyBroadcastPolicy.MIN_LOG_INTERVAL_MS
        // Stesso codice, nuovo titolo: riga (dopo l'intervallo).
        assertTrue(SpotifyBroadcastPolicy.shouldLog(true, k1, t0, k2, t0 + gap))
        // Entro 30 s nessuna riga, anche se il brano è cambiato.
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, k1, t0, k2, t0 + gap - 1))
        // Stesso brano e stesso stato: nessuna riga.
        assertFalse(SpotifyBroadcastPolicy.shouldLog(true, k1, t0, k1, t0 + 10 * gap))
        // Primo broadcast: riga subito.
        assertTrue(SpotifyBroadcastPolicy.shouldLog(true, null, null, k2, t0))
        // A controllo fermo mai.
        assertFalse(SpotifyBroadcastPolicy.shouldLog(false, k1, t0, k2, t0 + gap))
        // Dedup seminato dallo sticky (senza istante): cambio di titolo registra subito.
        assertTrue(SpotifyBroadcastPolicy.shouldLog(true, SpotifyBroadcastPolicy.logKey(true, null), null, k1, t0))
    }
}
