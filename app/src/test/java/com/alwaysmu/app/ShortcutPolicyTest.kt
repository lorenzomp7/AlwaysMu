package com.alwaysmu.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutPolicyTest {

    // Token di prova nel formato vero (32 esadecimali minuscoli), distinti per azione.
    private val tokens: Map<ShortcutAction, String?> = mapOf(
        ShortcutAction.AVVIA to "0123456789abcdef0123456789abcdef",
        ShortcutAction.CONTROLLA_ORA to "fedcba9876543210fedcba9876543210",
        ShortcutAction.PAUSA_15 to "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        ShortcutAction.FERMA to "00000000000000000000000000000001",
    )

    private fun decide(
        actionId: String?,
        token: String?,
        stored: Map<ShortcutAction, String?> = tokens,
        enabled: Boolean = true,
    ): ShortcutDecision = ShortcutPolicy.decide(actionId, token, stored, enabled)

    @Test
    fun `id stabili e rank in ordine di pubblicazione`() {
        assertEquals(
            listOf("avvia" to 0, "controlla_ora" to 1, "pausa_15" to 2, "ferma" to 3),
            ShortcutAction.entries.map { it.id to it.rank },
        )
        assertEquals(4, ShortcutAction.entries.map { it.id }.toSet().size)
        assertEquals(4, ShortcutAction.entries.map { it.rank }.toSet().size)
    }

    @Test
    fun `parse riconosce solo gli id esatti`() {
        for (action in ShortcutAction.entries) {
            assertEquals(action, ShortcutPolicy.parse(action.id))
        }
        for (bad in listOf(null, "", "AVVIA", "Avvia", "avvia ", " avvia", "pausa", "controlla", "stop")) {
            assertNull("id=$bad", ShortcutPolicy.parse(bad))
        }
    }

    @Test
    fun `codec esadecimale minuscolo andata e ritorno`() {
        assertEquals(16, ShortcutPolicy.TOKEN_BYTES)
        assertEquals(32, ShortcutPolicy.TOKEN_HEX_LENGTH)
        assertEquals("00ff10ab", ShortcutPolicy.encodeHex(byteArrayOf(0, -1, 16, -85)))
        val bytes = ByteArray(16) { (it * 17).toByte() }
        val encoded = ShortcutPolicy.encodeHex(bytes)
        assertEquals(32, encoded.length)
        assertTrue(ShortcutPolicy.isTokenFormat(encoded))
        assertArrayEquals(bytes, ShortcutPolicy.decodeHex(encoded))
        assertArrayEquals(
            byteArrayOf(0x01, 0x23, 0x45, 0x67, 0x89.toByte(), 0xab.toByte(), 0xcd.toByte(), 0xef.toByte(),
                0x01, 0x23, 0x45, 0x67, 0x89.toByte(), 0xab.toByte(), 0xcd.toByte(), 0xef.toByte()),
            ShortcutPolicy.decodeHex(tokens[ShortcutAction.AVVIA]),
        )
    }

    @Test
    fun `formato rigido 32 esadecimali minuscoli`() {
        assertTrue(ShortcutPolicy.isTokenFormat("0123456789abcdef0123456789abcdef"))
        assertTrue(ShortcutPolicy.isTokenFormat("ffffffffffffffffffffffffffffffff"))
        for (bad in listOf(
            null, "",
            "0123456789abcdef0123456789abcde", // 31
            "0123456789abcdef0123456789abcdef0", // 33
            "0123456789ABCDEF0123456789ABCDEF", // maiuscole
            "0123456789abcdef0123456789abcdeg", // fuori esadecimale
            "0123456789abcdef 123456789abcdef", // spazio
            " 123456789abcdef0123456789abcdef",
            "0123456789abcdef0123456789abcde\n",
        )) {
            assertFalse("token=$bad", ShortcutPolicy.isTokenFormat(bad))
            assertNull("token=$bad", ShortcutPolicy.decodeHex(bad))
        }
    }

    @Test
    fun `validazione solo col token esatto`() {
        val stored = tokens[ShortcutAction.AVVIA]
        assertTrue(ShortcutPolicy.isValid(stored, stored))
        assertFalse(ShortcutPolicy.isValid("0123456789abcdef0123456789abcde0", stored))
        assertFalse(ShortcutPolicy.isValid(stored, "0123456789abcdef0123456789abcde0"))
        assertFalse(ShortcutPolicy.isValid(null, stored))
        assertFalse(ShortcutPolicy.isValid(stored, null))
        assertFalse(ShortcutPolicy.isValid(null, null))
        // Formato invalido da una parte o dall'altra: mai valido, anche se uguali.
        assertFalse(ShortcutPolicy.isValid("ABCDEF0123456789ABCDEF0123456789", "ABCDEF0123456789ABCDEF0123456789"))
        assertFalse(ShortcutPolicy.isValid("abc", "abc"))
        assertFalse(ShortcutPolicy.isValid("", ""))
    }

    @Test
    fun `il token vale solo per la sua azione`() {
        for (action in ShortcutAction.entries) {
            for (other in ShortcutAction.entries) {
                val decision = decide(action.id, tokens[other])
                if (other == action) {
                    assertTrue("$action col suo token", decision is ShortcutDecision.Execute)
                } else {
                    assertEquals(
                        "token di $other usato per $action",
                        ShortcutDecision.Reject, decision,
                    )
                }
            }
        }
    }

    @Test
    fun `tabella decide a servizio attivo`() {
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.AVVIA, ShortcutEffect.START_SERVICE),
            decide("avvia", tokens[ShortcutAction.AVVIA], enabled = true),
        )
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.CONTROLLA_ORA, ShortcutEffect.CHECK_NOW),
            decide("controlla_ora", tokens[ShortcutAction.CONTROLLA_ORA], enabled = true),
        )
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.PAUSA_15, ShortcutEffect.SNOOZE_15),
            decide("pausa_15", tokens[ShortcutAction.PAUSA_15], enabled = true),
        )
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.FERMA, ShortcutEffect.STOP_SERVICE),
            decide("ferma", tokens[ShortcutAction.FERMA], enabled = true),
        )
    }

    @Test
    fun `tabella decide a servizio fermo pausa no-op le altre valgono`() {
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.AVVIA, ShortcutEffect.START_SERVICE),
            decide("avvia", tokens[ShortcutAction.AVVIA], enabled = false),
        )
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.CONTROLLA_ORA, ShortcutEffect.CHECK_NOW),
            decide("controlla_ora", tokens[ShortcutAction.CONTROLLA_ORA], enabled = false),
        )
        // La pausa da fermo non accende il servizio per metterlo in pausa.
        assertEquals(
            ShortcutDecision.NoOp(ShortcutAction.PAUSA_15),
            decide("pausa_15", tokens[ShortcutAction.PAUSA_15], enabled = false),
        )
        assertEquals(
            ShortcutDecision.Execute(ShortcutAction.FERMA, ShortcutEffect.STOP_SERVICE),
            decide("ferma", tokens[ShortcutAction.FERMA], enabled = false),
        )
    }

    @Test
    fun `decide rifiuta azione sconosciuta e token mancante o corrotto`() {
        for (enabled in listOf(true, false)) {
            assertEquals(ShortcutDecision.Reject, decide(null, tokens[ShortcutAction.AVVIA], enabled = enabled))
            assertEquals(ShortcutDecision.Reject, decide("sconosciuta", tokens[ShortcutAction.AVVIA], enabled = enabled))
            assertEquals(ShortcutDecision.Reject, decide("avvia", null, enabled = enabled))
            assertEquals(ShortcutDecision.Reject, decide("avvia", "", enabled = enabled))
            assertEquals(
                ShortcutDecision.Reject,
                decide("avvia", "0123456789ABCDEF0123456789ABCDEF", enabled = enabled),
            )
            // Token salvato mancante o corrotto: rifiuto anche col token «giusto».
            assertEquals(
                ShortcutDecision.Reject,
                decide("avvia", tokens[ShortcutAction.AVVIA], stored = emptyMap(), enabled = enabled),
            )
            assertEquals(
                ShortcutDecision.Reject,
                decide(
                    "avvia", tokens[ShortcutAction.AVVIA],
                    stored = tokens + (ShortcutAction.AVVIA to "corrotto"),
                    enabled = enabled,
                ),
            )
            assertEquals(
                ShortcutDecision.Reject,
                decide(
                    "pausa_15", tokens[ShortcutAction.PAUSA_15],
                    stored = tokens + (ShortcutAction.PAUSA_15 to null),
                    enabled = enabled,
                ),
            )
        }
    }

    @Test
    fun `mapping effetti completo`() {
        assertEquals(ShortcutEffect.START_SERVICE, ShortcutPolicy.effectOf(ShortcutAction.AVVIA))
        assertEquals(ShortcutEffect.CHECK_NOW, ShortcutPolicy.effectOf(ShortcutAction.CONTROLLA_ORA))
        assertEquals(ShortcutEffect.SNOOZE_15, ShortcutPolicy.effectOf(ShortcutAction.PAUSA_15))
        assertEquals(ShortcutEffect.STOP_SERVICE, ShortcutPolicy.effectOf(ShortcutAction.FERMA))
    }

    @Test
    fun `needsGeneration solo se manca o e corrotto o duplicato`() {
        assertFalse(ShortcutPolicy.needsGeneration(tokens))
        assertTrue(ShortcutPolicy.needsGeneration(emptyMap()))
        for (action in ShortcutAction.entries) {
            assertTrue("$action mancante", ShortcutPolicy.needsGeneration(tokens - action))
            assertTrue(
                "$action nullo",
                ShortcutPolicy.needsGeneration(tokens + (action to null)),
            )
            assertTrue(
                "$action corrotto",
                ShortcutPolicy.needsGeneration(tokens + (action to "non-un-token")),
            )
            assertTrue(
                "$action maiuscolo",
                ShortcutPolicy.needsGeneration(
                    tokens + (action to "0123456789ABCDEF0123456789ABCDEF"),
                ),
            )
        }
        // Stesso token per due azioni: il legame token-azione salterebbe.
        assertTrue(
            ShortcutPolicy.needsGeneration(
                tokens + (ShortcutAction.FERMA to tokens[ShortcutAction.AVVIA]),
            ),
        )
    }

    @Test
    fun `troncamento al massimo del launcher in ordine di rank`() {
        val all = ShortcutAction.entries.toList()
        assertEquals(all, ShortcutPolicy.truncate(all, 4))
        assertEquals(all, ShortcutPolicy.truncate(all, 10))
        assertEquals(
            listOf(ShortcutAction.AVVIA, ShortcutAction.CONTROLLA_ORA, ShortcutAction.PAUSA_15),
            ShortcutPolicy.truncate(all, 3),
        )
        assertEquals(listOf(ShortcutAction.AVVIA), ShortcutPolicy.truncate(all, 1))
        assertEquals(emptyList<ShortcutAction>(), ShortcutPolicy.truncate(all, 0))
        assertEquals(emptyList<ShortcutAction>(), ShortcutPolicy.truncate(all, -2))
        // L'ordine di ingresso non conta: vince il rank.
        assertEquals(
            listOf(ShortcutAction.AVVIA, ShortcutAction.CONTROLLA_ORA),
            ShortcutPolicy.truncate(all.reversed(), 2),
        )
        assertEquals(emptyList<ShortcutAction>(), ShortcutPolicy.truncate(emptyList(), 4))
    }
}
