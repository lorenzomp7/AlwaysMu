package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * «Pagina da aprire» solo per Brave e per un browser fuori catalogo
 * (Piano N° 33): decisione pura e riconoscimento dei browser dai
 * candidati della sonda VIEW.
 */
class BrowserPagePolicyTest {

    private val own = "com.alwaysmu.app"

    @Test
    fun `Brave sempre, anche se la sonda non la vede`() {
        assertTrue(BrowserPagePolicy.pageAllowed("com.brave.browser", true, false))
    }

    @Test
    fun `app musicale del catalogo mai, anche se apre indirizzi https`() {
        assertFalse(BrowserPagePolicy.pageAllowed("com.spotify.music", true, true))
    }

    @Test
    fun `altra app solo se browser`() {
        assertTrue(BrowserPagePolicy.pageAllowed("org.mozilla.firefox", false, true))
        assertFalse(BrowserPagePolicy.pageAllowed("org.videolan.vlc", false, false))
        assertFalse(BrowserPagePolicy.pageAllowed("", false, true))
    }

    @Test
    fun `browsers solo esportati senza permesso e senza AlwaysMu`() {
        val candidates = listOf(
            ReceiverCandidate("org.mozilla.firefox", "a.Main", true, null),
            ReceiverCandidate("org.mozilla.firefox", "a.Altra", true, null),
            ReceiverCandidate("com.chiuso.browser", "a.Main", false, null),
            ReceiverCandidate("com.permesso.browser", "a.Main", true, "com.permesso.PERM"),
            ReceiverCandidate(own, "a.Main", true, null),
            ReceiverCandidate("", "a.Main", true, null),
            ReceiverCandidate("com.android.chrome", "a.Main", true, null),
        )
        assertEquals(
            setOf("org.mozilla.firefox", "com.android.chrome"),
            BrowserPagePolicy.browsers(candidates, own),
        )
    }

    @Test
    fun `decisione completa dallo stesso elenco di candidati`() {
        val candidates = listOf(
            ReceiverCandidate("com.spotify.music", "a.Main", true, null),
            ReceiverCandidate("org.mozilla.firefox", "a.Main", true, null),
            ReceiverCandidate("com.chiuso.browser", "a.Main", false, null),
        )
        // Brave sì anche se non è tra i candidati.
        assertTrue(BrowserPagePolicy.pageAllowedFor("com.brave.browser", candidates, own))
        // Spotify no anche se è tra i candidati (catalogo).
        assertFalse(BrowserPagePolicy.pageAllowedFor("com.spotify.music", candidates, own))
        // Firefox sì solo se è tra i candidati.
        assertTrue(BrowserPagePolicy.pageAllowedFor("org.mozilla.firefox", candidates, own))
        assertFalse(BrowserPagePolicy.pageAllowedFor("org.mozilla.firefox", emptyList(), own))
        // VLC no; browser non esportato no; chiave vuota no.
        assertFalse(BrowserPagePolicy.pageAllowedFor("org.videolan.vlc", candidates, own))
        assertFalse(BrowserPagePolicy.pageAllowedFor("com.chiuso.browser", candidates, own))
        assertFalse(BrowserPagePolicy.pageAllowedFor("", candidates, own))
    }

    @Test
    fun `campo visibile solo con chiave e app ammessa`() {
        assertTrue(BrowserPagePolicy.fieldVisible("com.brave.browser", true))
        assertFalse(BrowserPagePolicy.fieldVisible("com.brave.browser", false))
        assertFalse(BrowserPagePolicy.fieldVisible(null, true))
    }

    @Test
    fun `pagina salvata usata solo se esiste e l'app e ammessa`() {
        var asked = 0
        assertEquals("https://a.it/", BrowserPagePolicy.savedPageIfAllowed("https://a.it/") { asked++; true })
        assertEquals(null, BrowserPagePolicy.savedPageIfAllowed("https://a.it/") { asked++; false })
        assertEquals(2, asked)
        // Senza pagina salvata la decisione non si calcola nemmeno.
        assertEquals(null, BrowserPagePolicy.savedPageIfAllowed(null) { asked++; true })
        assertEquals(2, asked)
    }

    @Test
    fun `sonda https`() {
        assertEquals("https://www.example.com/", BrowserPagePolicy.PROBE_URL)
        assertTrue(BrowserPagePolicy.PROBE_URL.startsWith("https://"))
    }
}
