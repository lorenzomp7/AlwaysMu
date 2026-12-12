package com.alwaysmu.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveStatusTest {

    @After
    fun tearDown() {
        LiveStatus.clear()
    }

    @Test
    fun `senza testo libero live e persistito coincidono`() {
        val generic = StatusText("Musica in riproduzione (Spotify)")
        assertEquals(generic.live, generic.persisted)
        val withFreeText = StatusText(
            live = "Spotify: Titolo del brano",
            persisted = "Musica in riproduzione (Spotify)",
        )
        assertEquals("Musica in riproduzione (Spotify)", withFreeText.persisted)
    }

    @Test
    fun `display mostra il live solo a controllo attivo`() {
        val persisted = "[10:00:00] Musica in riproduzione (Spotify)"
        assertEquals(persisted, LiveStatus.display(enabled = true, persisted = persisted))
        LiveStatus.publish("[10:00:00] Spotify: Titolo del brano")
        assertEquals(
            "[10:00:00] Spotify: Titolo del brano",
            LiveStatus.display(enabled = true, persisted = persisted),
        )
        // A controllo fermo il live non si mostra: resta il generico persistito.
        assertEquals(persisted, LiveStatus.display(enabled = false, persisted = persisted))
        LiveStatus.clear()
        assertNull(LiveStatus.current())
        assertEquals(persisted, LiveStatus.display(enabled = true, persisted = persisted))
    }

    @Test
    fun `ascoltatori avvisati solo ai cambi veri`() {
        var calls = 0
        val listener: () -> Unit = { calls++ }
        LiveStatus.addListener(listener)
        try {
            LiveStatus.publish("Spotify: Uno")
            LiveStatus.publish("Spotify: Uno")
            LiveStatus.publish("Spotify: Due")
            LiveStatus.clear()
            LiveStatus.clear()
            assertEquals(3, calls)
        } finally {
            LiveStatus.removeListener(listener)
        }
        LiveStatus.publish("Spotify: Tre")
        assertEquals(3, calls)
    }
}
