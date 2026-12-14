package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Piano N° 61: stato «Nessuna musica dopo il play» con l'azione da fare, senza parentesi. */
class NoMusicStatusTest {

    @Test
    fun `senza Mostra sopra altre app il consiglio e quello`() {
        assertEquals(NoMusicHint.OVERLAY, NoMusicStatus.hint(false, true, false))
        assertEquals(NoMusicHint.OVERLAY, NoMusicStatus.hint(false, false, true))
    }

    @Test
    fun `completa senza accesso alle notifiche`() {
        assertEquals(NoMusicHint.ACCESS, NoMusicStatus.hint(true, true, false))
    }

    @Test
    fun `nessun consiglio se tutto e concesso o nella standard`() {
        assertEquals(NoMusicHint.NONE, NoMusicStatus.hint(true, true, true))
        assertEquals(NoMusicHint.NONE, NoMusicStatus.hint(true, false, false))
    }

    @Test
    fun `due frasi senza parentesi e parti vuote omesse`() {
        assertEquals("A. B", NoMusicStatus.join("A", "B"))
        assertEquals("A", NoMusicStatus.join("A", ""))
        assertEquals("B", NoMusicStatus.join("", "B"))
    }
}
