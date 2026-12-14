package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeTextPolicyTest {

    @Test
    fun `vuoto o solo nascosti diventa null`() {
        assertNull(FreeTextPolicy.sanitize(null, 120))
        assertNull(FreeTextPolicy.sanitize("", 120))
        assertNull(FreeTextPolicy.sanitize("  \n\t ", 120))
        assertNull(FreeTextPolicy.sanitize("\u200B\u202E\uFEFF", 120))
        assertNull(FreeTextPolicy.sanitize("abc", 0))
    }

    @Test
    fun `controlli bidi e a capo via spazi compattati`() {
        assertEquals(
            "Account scollegato: accedi di nuovo",
            FreeTextPolicy.sanitize("  Account\nscollegato:\u202E\t accedi  di nuovo\u0007 ", 120),
        )
        assertEquals("a b", FreeTextPolicy.sanitize("a\u00A0b", 120))
    }

    @Test
    fun `troncamento al tetto con ellissi senza spezzare surrogati`() {
        val long = "x".repeat(200)
        val out = FreeTextPolicy.sanitize(long, FreeTextPolicy.MAX_ERROR_MESSAGE_CHARS)!!
        assertEquals(FreeTextPolicy.MAX_ERROR_MESSAGE_CHARS, out.codePointCount(0, out.length))
        assertTrue(out.endsWith("…"))
        // Emoji (coppia surrogata) a cavallo del tetto: mai metà carattere.
        val emoji = FreeTextPolicy.sanitize("🎵".repeat(50), 10)!!
        assertEquals(10, emoji.codePointCount(0, emoji.length))
        assertTrue(emoji.endsWith("…"))
        assertEquals("corto", FreeTextPolicy.sanitize("corto", 10))
    }

    @Test
    fun `caratteri tag e selettori di variazione via`() {
        // Testo invisibile coi tag (U+E0061 = tag a, U+E007F = cancel tag): via tutto.
        assertEquals("ab", FreeTextPolicy.sanitize("a\uDB40\uDC61\uDB40\uDC62b\uDB40\uDC7F", 120))
        assertNull(FreeTextPolicy.sanitize("\uDB40\uDC61\uDB40\uDC62", 120))
        // Bandiera di suddivisione (bandiera nera + tag): resta solo la bandiera nera.
        assertEquals(
            "🏴",
            FreeTextPolicy.sanitize("🏴\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F", 120),
        )
        // Selettori di variazione (VS16 e supplemento), word joiner, trattino morbido.
        assertEquals("❤", FreeTextPolicy.sanitize("❤️", 120))
        assertEquals("ab", FreeTextPolicy.sanitize("a\u2060\u00ADb", 120))
        assertEquals("a", FreeTextPolicy.sanitize("a\uDB40\uDD00", 120))
    }

    @Test
    fun `ingresso enorme scandito solo fino al tetto`() {
        // Testo lunghissimo: si ferma appena supera il tetto di uscita.
        val out = FreeTextPolicy.sanitize("x".repeat(1_000_000), 120)!!
        assertEquals(120, out.codePointCount(0, out.length))
        assertTrue(out.endsWith("…"))
        // Prefisso di soli nascosti oltre il tetto di scansione: il testo dopo non si guarda.
        val hiddenPrefix = "\u200B".repeat(FreeTextPolicy.MAX_INPUT_CODE_POINTS + 1) + "testo"
        assertNull(FreeTextPolicy.sanitize(hiddenPrefix, 120))
        // Testo corto seguito da nascosti oltre il tetto: incompleto, con ellissi.
        val trailing = "ciao" + "\u200B".repeat(FreeTextPolicy.MAX_INPUT_CODE_POINTS)
        assertEquals("ciao…", FreeTextPolicy.sanitize(trailing, 120))
        // Entro il tetto di scansione tutto come prima, senza ellissi spurie.
        val within = "ciao" + "\u200B".repeat(100)
        assertEquals("ciao", FreeTextPolicy.sanitize(within, 120))
    }
}
