package com.alwaysmu.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackUsagePolicyTest {

    @Test
    fun `media e game riconosciuti solo nella standard`() {
        assertTrue(PlaybackUsagePolicy.hasMediaOrGameUsage(listOf(PlaybackUsagePolicy.USAGE_MEDIA), standardFlavor = true))
        assertTrue(PlaybackUsagePolicy.hasMediaOrGameUsage(listOf(PlaybackUsagePolicy.USAGE_GAME), standardFlavor = true))
        assertFalse(PlaybackUsagePolicy.hasMediaOrGameUsage(listOf(PlaybackUsagePolicy.USAGE_GAME), standardFlavor = false))
    }

    @Test
    fun `chiamate allarmi e snapshot vuoto non sono media`() {
        assertFalse(
            PlaybackUsagePolicy.hasMediaOrGameUsage(
                listOf(PlaybackUsagePolicy.USAGE_VOICE_COMMUNICATION, PlaybackUsagePolicy.USAGE_ALARM),
                standardFlavor = true,
            ),
        )
        assertFalse(PlaybackUsagePolicy.hasMediaOrGameUsage(emptyList(), standardFlavor = true))
    }

    @Test
    fun `un player in pausa o fermo non conta come audio`() {
        // getActivePlaybackConfigurations riporta anche i player in pausa: senza flusso musica attivo
        // l'usage non dice nulla e non deve bloccare avvio, tentativo o riconoscimento della pausa.
        assertFalse(PlaybackUsagePolicy.isMediaOrGameAudio(mediaOrGameUsage = true, musicActive = false))
        assertFalse(PlaybackUsagePolicy.isMediaOrGameAudio(mediaOrGameUsage = false, musicActive = true))
        assertTrue(PlaybackUsagePolicy.isMediaOrGameAudio(mediaOrGameUsage = true, musicActive = true))
    }
}
