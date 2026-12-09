package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationSessionRegistryTest {

    @Test
    fun `notifica aggiornata sostituisce il token precedente`() {
        val registry = NotificationSessionRegistry<String>()
        registry.upsert("media", "token-1")
        registry.upsert("media", "token-2")

        assertEquals(listOf("token-2"), registry.tokens())
    }

    @Test
    fun `rimuovere una notifica non elimina la sessione di un'altra`() {
        val registry = NotificationSessionRegistry<String>()
        registry.upsert("media-a", "token-a")
        registry.upsert("media-b", "token-b")

        registry.remove("media-a")

        assertEquals(listOf("token-b"), registry.tokens())
    }

    @Test
    fun `token ripetuti tra notifiche vengono restituiti una sola volta`() {
        val registry = NotificationSessionRegistry<String>()
        registry.upsert("media-a", "shared-token")
        registry.upsert("media-b", "shared-token")

        assertEquals(listOf("shared-token"), registry.tokens())
    }

    @Test
    fun `snapshot attivo sostituisce le notifiche precedenti`() {
        val registry = NotificationSessionRegistry<String>()
        registry.upsert("stale", "old-token")

        registry.replace(
            listOf(
                NotificationSessionRegistry.Entry("current", "current-token"),
            ),
        )

        assertEquals(listOf("current-token"), registry.tokens())
    }

    @Test
    fun `disconnessione del listener cancella tutte le sessioni`() {
        val registry = NotificationSessionRegistry<String>()
        registry.upsert("media-a", "token-a")
        registry.upsert("media-b", "token-b")

        registry.clear()

        assertEquals(emptyList<String>(), registry.tokens())
    }

    @Test
    fun `notifica ripubblicata senza token elimina il token precedente`() {
        val registry = NotificationSessionRegistry<String>()
        registry.upsert("media", "token")

        registry.upsert("media", null)

        assertEquals(emptyList<String>(), registry.tokens())
    }
}
