package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Colonna del contenuto al massimo 600 dp, mai fuori dalla finestra (Piano N° 66). */
class ContentColumnWidthTest {

    @Test
    fun `senza massimo nessun limite`() {
        assertNull(ContentColumnWidth.capped(availablePx = 2000, maxPx = 0, bounded = true))
    }

    @Test
    fun `finestra larga, colonna al massimo`() {
        assertEquals(1575, ContentColumnWidth.capped(availablePx = 2000, maxPx = 1575, bounded = true))
    }

    @Test
    fun `schermo diviso, nessun limite`() {
        assertNull(ContentColumnWidth.capped(availablePx = 1000, maxPx = 1575, bounded = true))
    }

    @Test
    fun `disponibile uguale al massimo, nessun limite`() {
        assertNull(ContentColumnWidth.capped(availablePx = 1575, maxPx = 1575, bounded = true))
    }

    @Test
    fun `misura non vincolata, nessun limite`() {
        assertNull(ContentColumnWidth.capped(availablePx = 2000, maxPx = 1575, bounded = false))
    }
}
