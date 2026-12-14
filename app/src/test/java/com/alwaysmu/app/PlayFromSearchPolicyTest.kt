package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Play-from-search con ricerca vuota (Piano N° 13): azione, query vuota e scelta dell'attività. */
class PlayFromSearchPolicyTest {

    private val spotify = "com.spotify.music"

    @Test
    fun `azione play-from-search e query vuota`() {
        assertEquals("android.media.action.MEDIA_PLAY_FROM_SEARCH", PlayFromSearchPolicy.ACTION)
        assertEquals("", PlayFromSearchPolicy.QUERY)
    }

    @Test
    fun `attivita esportata dell'app scelta`() {
        val a = ReceiverCandidate(spotify, "com.spotify.music.MainActivity", exported = true, permission = null)
        assertEquals(a, PlayFromSearchPolicy.pickTarget(listOf(a), spotify))
    }

    @Test
    fun `nessuna attivita nessuna scelta`() {
        assertNull(PlayFromSearchPolicy.pickTarget(emptyList(), spotify))
    }

    @Test
    fun `attivita non esportata o con permesso saltata`() {
        val hidden = ReceiverCandidate(spotify, "A", exported = false, permission = null)
        val guarded = ReceiverCandidate(spotify, "B", exported = true, permission = "org.esempio.PERMESSO")
        val open = ReceiverCandidate(spotify, "C", exported = true, permission = null)
        assertNull(PlayFromSearchPolicy.pickTarget(listOf(hidden, guarded), spotify))
        assertEquals(open, PlayFromSearchPolicy.pickTarget(listOf(hidden, guarded, open), spotify))
    }

    @Test
    fun `attivita di un altro pacchetto ignorata`() {
        val other = ReceiverCandidate("org.altro", "A", exported = true, permission = null)
        assertNull(PlayFromSearchPolicy.pickTarget(listOf(other), spotify))
    }

    @Test
    fun `prima esportata senza permesso in ordine`() {
        val first = ReceiverCandidate(spotify, "A", exported = true, permission = "")
        val second = ReceiverCandidate(spotify, "B", exported = true, permission = null)
        assertEquals(first, PlayFromSearchPolicy.pickTarget(listOf(first, second), spotify))
    }
}
