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

    @Test
    fun `telefono bloccato con apertura rimandata vince su tutto`() {
        assertEquals(NoMusicHint.LOCKED, NoMusicStatus.hint(true, false, false, lockedOff = true))
        assertEquals(NoMusicHint.LOCKED, NoMusicStatus.hint(false, true, false, lockedOff = true))
        assertEquals(NoMusicHint.LOCKED, NoMusicStatus.hint(true, true, false, lockedOff = true))
    }

    @Test
    fun `senza telefono bloccato il consiglio non cambia`() {
        assertEquals(NoMusicHint.OVERLAY, NoMusicStatus.hint(false, true, false, lockedOff = false))
        assertEquals(NoMusicHint.ACCESS, NoMusicStatus.hint(true, true, false, lockedOff = false))
        assertEquals(NoMusicHint.NONE, NoMusicStatus.hint(true, false, false, lockedOff = false))
    }
}
