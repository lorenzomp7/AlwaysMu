package com.alwaysmu.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackUsagePolicyTest {

    @Test
    fun `media e game impediscono un nuovo avvio`() {
        assertTrue(
            PlaybackUsagePolicy.blocksMusicStart(
                listOf(PlaybackUsagePolicy.USAGE_MEDIA),
                standardFlavor = true,
            ),
        )
        assertTrue(
            PlaybackUsagePolicy.blocksMusicStart(
                listOf(PlaybackUsagePolicy.USAGE_GAME),
                standardFlavor = true,
            ),
        )
        assertFalse(
            PlaybackUsagePolicy.blocksMusicStart(
                listOf(PlaybackUsagePolicy.USAGE_GAME),
                standardFlavor = false,
            ),
        )
    }

    @Test
    fun `chiamate allarmi e snapshot vuoto non bloccano un avvio`() {
        assertFalse(
            PlaybackUsagePolicy.blocksMusicStart(
                listOf(PlaybackUsagePolicy.USAGE_VOICE_COMMUNICATION, PlaybackUsagePolicy.USAGE_ALARM),
                standardFlavor = true,
            ),
        )
        assertFalse(PlaybackUsagePolicy.blocksMusicStart(emptyList(), standardFlavor = true))
    }

    @Test
    fun `audio non attribuito non e una pausa o un successo`() {
        assertTrue(PlaybackUsagePolicy.isUnattributedPlayback(true, PlaybackPhase.STOPPED))
        assertFalse(PlaybackUsagePolicy.isUnattributedPlayback(true, PlaybackPhase.STARTING))
        assertFalse(PlaybackUsagePolicy.isUnattributedPlayback(true, PlaybackPhase.PLAYING))
        assertFalse(PlaybackUsagePolicy.isUnattributedPlayback(false, PlaybackPhase.STOPPED))
    }
}
