package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppStatsTextTest {

    private val format = { n: Int -> "Ripresa diversa: $n volte" }

    @Test
    fun `riga delle riprese diverse solo se ce ne sono`() {
        assertNull(AppStatsText.warningsLine(0, format))
        assertEquals("Ripresa diversa: 3 volte", AppStatsText.warningsLine(3, format))
    }

    @Test
    fun `riprese diverse anche con ricorda il metodo spento`() {
        val off = "Ricorda il metodo è spento"
        assertEquals(
            "$off\nRipresa diversa: 2 volte",
            AppStatsText.compose(off, AppStatsText.warningsLine(2, format)),
        )
        assertEquals(off, AppStatsText.compose(off, AppStatsText.warningsLine(0, format)))
    }

    @Test
    fun `senza simboli da leggere`() {
        val line = AppStatsText.warningsLine(1, format)!!
        for (symbol in listOf("⚠", "●", "○", "✓")) assertEquals(false, line.contains(symbol))
    }
}
