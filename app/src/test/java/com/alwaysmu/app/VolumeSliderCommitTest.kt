package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeSliderCommitTest {

    @Test
    fun `tocco - un salvataggio a fine trascinamento col valore di prima`() {
        val c = VolumeSliderCommit()
        c.onStartTouch(50)
        assertFalse(c.onProgressChanged(55, fromUser = true, saved = 50))
        assertFalse(c.onProgressChanged(60, fromUser = true, saved = 50))
        assertEquals(VolumeCommit(50, 60), c.onStopTouch(60, 50))
        assertNull(c.flush())
    }

    @Test
    fun `tocco senza cambio - prima e scelto uguali`() {
        val c = VolumeSliderCommit()
        c.onStartTouch(50)
        assertEquals(VolumeCommit(50, 50), c.onStopTouch(50, 50))
    }

    @Test
    fun `tastiera - passi accorpati in un gesto`() {
        val c = VolumeSliderCommit()
        assertTrue(c.onProgressChanged(51, fromUser = true, saved = 50))
        assertTrue(c.onProgressChanged(52, fromUser = true, saved = 50))
        assertEquals(VolumeCommit(50, 52), c.flush())
        assertNull(c.flush())
    }

    @Test
    fun `il prima resta quello del primo passo`() {
        val c = VolumeSliderCommit()
        c.onProgressChanged(51, fromUser = true, saved = 50)
        c.onProgressChanged(52, fromUser = true, saved = 51)
        assertEquals(VolumeCommit(50, 52), c.flush())
    }

    @Test
    fun `valore messo dal codice ignorato`() {
        val c = VolumeSliderCommit()
        assertFalse(c.onProgressChanged(40, fromUser = false, saved = 50))
        assertNull(c.flush())
    }

    @Test
    fun `passi del trascinamento non programmano il salvataggio`() {
        val c = VolumeSliderCommit()
        c.onStartTouch(50)
        assertFalse(c.onProgressChanged(55, fromUser = true, saved = 50))
        assertNull(c.flush())
        assertEquals(VolumeCommit(50, 55), c.onStopTouch(55, 50))
    }

    @Test
    fun `trascinamento dopo passi da tastiera - un solo salvataggio`() {
        val c = VolumeSliderCommit()
        c.onProgressChanged(52, fromUser = true, saved = 50)
        c.onStartTouch(50)
        assertNull(c.flush())
        assertEquals(VolumeCommit(50, 70), c.onStopTouch(70, 50))
    }

    @Test
    fun `trascinamento dopo passi da tastiera - prima del primo passo anche con salvato diverso`() {
        val c = VolumeSliderCommit()
        c.onProgressChanged(52, fromUser = true, saved = 50)
        c.onStartTouch(52)
        assertEquals(VolumeCommit(50, 70), c.onStopTouch(70, 52))
    }

    @Test
    fun `dopo il salvataggio il gesto seguente riparte`() {
        val c = VolumeSliderCommit()
        c.onProgressChanged(52, fromUser = true, saved = 50)
        assertEquals(VolumeCommit(50, 52), c.flush())
        c.onProgressChanged(53, fromUser = true, saved = 52)
        assertEquals(VolumeCommit(52, 53), c.flush())
    }

    @Test
    fun `discardPending scarta il gesto da tastiera`() {
        val c = VolumeSliderCommit()
        c.onProgressChanged(55, fromUser = true, saved = 50)
        c.discardPending()
        assertNull(c.flush())
        c.onProgressChanged(60, fromUser = true, saved = 55)
        assertEquals(VolumeCommit(55, 60), c.flush())
    }

    @Test
    fun `discardPending non tocca il trascinamento`() {
        val c = VolumeSliderCommit()
        c.onStartTouch(50)
        c.discardPending()
        assertFalse(c.onProgressChanged(58, fromUser = true, saved = 50))
        assertEquals(VolumeCommit(50, 60), c.onStopTouch(60, 55))
    }

    @Test
    fun `fine trascinamento senza inizio usa il salvato`() {
        val c = VolumeSliderCommit()
        assertEquals(VolumeCommit(50, 60), c.onStopTouch(60, 50))
    }

    @Test
    fun `attesa breve`() {
        assertTrue(VolumeSliderCommit.STEP_COMMIT_DELAY_MS in 500L..3000L)
    }

    @Test
    fun `tastiera dopo un trascinamento - si salva di nuovo`() {
        val c = VolumeSliderCommit()
        c.onStartTouch(50)
        c.onStopTouch(60, 50)
        assertTrue(c.onProgressChanged(65, fromUser = true, saved = 60))
        assertEquals(VolumeCommit(60, 65), c.flush())
    }

    @Test
    fun `trascinamento non chiuso - si chiude uscendo e la tastiera salva di nuovo`() {
        val c = VolumeSliderCommit()
        c.onStartTouch(50)
        assertTrue(c.touchInProgress)
        assertEquals(VolumeCommit(50, 70), c.onStopTouch(70, 50))
        assertFalse(c.touchInProgress)
        assertTrue(c.onProgressChanged(72, fromUser = true, saved = 70))
    }
}
