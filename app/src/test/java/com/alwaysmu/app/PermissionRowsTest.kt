package com.alwaysmu.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sezione «Per funzionare bene» (Piano N° 56): righe, stato, contatore e suggerimento sulle impostazioni con limitazioni. */
class PermissionRowsTest {

    private fun states(
        sdk: Int = 34,
        listener: Boolean = false,
        notif: Boolean = false,
        overlay: Boolean = false,
        battery: Boolean = false,
        access: Boolean = false,
        asked: Set<PermKind> = emptySet(),
    ) = PermStates(
        sdkInt = sdk, hasMediaListener = listener, notificationsEnabled = notif, overlayGranted = overlay,
        batteryUnrestricted = battery, notifAccessGranted = access, asked = asked,
    )

    private fun PermissionSummary.row(kind: PermKind): PermissionRow = rows.first { it.kind == kind }

    @Test
    fun `standard - tre righe in ordine fisso`() {
        val s = PermissionRows.build(states(listener = false))
        assertEquals(listOf(PermKind.NOTIFICATIONS, PermKind.OVERLAY, PermKind.BATTERY), s.rows.map { it.kind })
        assertEquals(listOf(PermKind.NOTIFICATIONS, PermKind.OVERLAY, PermKind.BATTERY), PermissionRows.kinds(false))
    }

    @Test
    fun `completa - quattro righe con l'accesso alle notifiche per ultimo`() {
        val s = PermissionRows.build(states(listener = true))
        assertEquals(
            listOf(PermKind.NOTIFICATIONS, PermKind.OVERLAY, PermKind.BATTERY, PermKind.NOTIF_ACCESS),
            s.rows.map { it.kind },
        )
        assertEquals(4, s.total)
    }

    @Test
    fun `tutto concesso - tutto fatto e nessun suggerimento`() {
        val all = PermKind.values().toSet()
        val s = PermissionRows.build(
            states(listener = true, notif = true, overlay = true, battery = true, access = true, asked = all)
        )
        assertTrue(s.allDone)
        assertTrue(s.requiredDone)
        assertEquals(4, s.done)
        assertEquals(4, s.total)
        for (r in s.rows) {
            assertEquals(r.kind.name, PermState.DONE, r.state)
            assertFalse(r.kind.name, r.restrictedHint)
            assertFalse(r.kind.name, r.showGrant)
        }
    }

    @Test
    fun `nulla concesso nella standard - 0 di 3 tutte da fare`() {
        val s = PermissionRows.build(states(listener = false))
        assertEquals(0, s.done)
        assertEquals(3, s.total)
        assertFalse(s.requiredDone)
        assertFalse(s.allDone)
        for (r in s.rows) {
            assertEquals(r.kind.name, PermState.TODO, r.state)
            assertTrue(r.kind.name, r.showGrant)
        }
    }

    @Test
    fun `accesso alle notifiche facoltativo ma sempre nel totale`() {
        val denied = PermissionRows.build(states(listener = true, access = false))
        assertEquals(PermState.OPTIONAL, denied.row(PermKind.NOTIF_ACCESS).state)
        assertTrue(denied.row(PermKind.NOTIF_ACCESS).showGrant)
        assertEquals(4, denied.total)
        val granted = PermissionRows.build(states(listener = true, access = true))
        assertEquals(PermState.DONE, granted.row(PermKind.NOTIF_ACCESS).state)
        assertEquals(4, granted.total)
        assertEquals(1, granted.done)
        assertTrue(PermissionRows.optional(PermKind.NOTIF_ACCESS))
        assertFalse(PermissionRows.optional(PermKind.OVERLAY))
    }

    @Test
    fun `completa con overlay mancante - manca il necessario, poi solo il facoltativo`() {
        val s = PermissionRows.build(states(listener = true, notif = true, overlay = false, battery = true, access = false))
        assertEquals(2, s.done)
        assertEquals(4, s.total)
        assertFalse(s.requiredDone)
        assertFalse(s.allDone)
        val s2 = PermissionRows.build(states(listener = true, notif = true, overlay = true, battery = true, access = false))
        assertEquals(3, s2.done)
        assertTrue(s2.requiredDone)
        assertFalse(s2.allDone)
    }

    @Test
    fun `suggerimento sulle impostazioni con limitazioni solo dopo una richiesta rifiutata`() {
        fun hint(kind: PermKind, sdk: Int, asked: Boolean, granted: Boolean): Boolean {
            val s = states(
                sdk = sdk, listener = true,
                overlay = kind == PermKind.OVERLAY && granted,
                access = kind == PermKind.NOTIF_ACCESS && granted,
                notif = kind == PermKind.NOTIFICATIONS && granted,
                battery = kind == PermKind.BATTERY && granted,
                asked = if (asked) setOf(kind) else emptySet(),
            )
            return PermissionRows.build(s).row(kind).restrictedHint
        }
        assertTrue(hint(PermKind.OVERLAY, 33, asked = true, granted = false))
        assertFalse(hint(PermKind.OVERLAY, 33, asked = false, granted = false))
        assertFalse(hint(PermKind.OVERLAY, 32, asked = true, granted = false))
        assertFalse(hint(PermKind.OVERLAY, 34, asked = true, granted = true))
        assertTrue(hint(PermKind.NOTIF_ACCESS, 34, asked = true, granted = false))
        assertFalse(hint(PermKind.BATTERY, 34, asked = true, granted = false))
        assertFalse(hint(PermKind.NOTIFICATIONS, 34, asked = true, granted = false))
        assertEquals(33, PermissionRows.RESTRICTED_SETTINGS_SDK)
        assertTrue(PermissionRows.restrictable(PermKind.OVERLAY))
        assertTrue(PermissionRows.restrictable(PermKind.NOTIF_ACCESS))
        assertFalse(PermissionRows.restrictable(PermKind.BATTERY))
        assertFalse(PermissionRows.restrictable(PermKind.NOTIFICATIONS))
    }

    @Test
    fun `notifiche - richiesta del sistema o impostazioni dell'app`() {
        assertEquals(NotifGrant.RUNTIME_REQUEST, PermissionRows.notificationGrant(33, false, false, false))
        assertEquals(NotifGrant.RUNTIME_REQUEST, PermissionRows.notificationGrant(33, false, true, true))
        assertEquals(NotifGrant.OPEN_SETTINGS, PermissionRows.notificationGrant(33, false, true, false))
        for (asked in listOf(false, true)) for (rationale in listOf(false, true)) {
            assertEquals(NotifGrant.OPEN_SETTINGS, PermissionRows.notificationGrant(33, true, asked, rationale))
            assertEquals(NotifGrant.OPEN_SETTINGS, PermissionRows.notificationGrant(30, false, asked, rationale))
            assertEquals(NotifGrant.OPEN_SETTINGS, PermissionRows.notificationGrant(32, false, asked, rationale))
        }
        assertEquals(NotifGrant.RUNTIME_REQUEST, PermissionRows.notificationGrant(35, false, false, false))
        assertEquals(33, PermissionRows.RUNTIME_NOTIF_SDK)
    }

    @Test
    fun `permessi chiesti - lettura e scrittura della chiave`() {
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked(null))
        assertEquals(emptySet<PermKind>(), PermissionRows.parseAsked(""))
        assertEquals(
            setOf(PermKind.OVERLAY, PermKind.NOTIF_ACCESS),
            PermissionRows.parseAsked(" OVERLAY,XYZ,,NOTIF_ACCESS "),
        )
        assertEquals(setOf(PermKind.BATTERY), PermissionRows.parseAsked(" BATTERY , overlay"))
        val all = PermKind.values().toSet()
        assertEquals(all, PermissionRows.parseAsked(PermissionRows.writeAsked(all)))
        // Ordine dell'enum, qualunque sia l'ordine dell'insieme.
        assertEquals(
            "NOTIFICATIONS,OVERLAY,NOTIF_ACCESS",
            PermissionRows.writeAsked(linkedSetOf(PermKind.NOTIF_ACCESS, PermKind.OVERLAY, PermKind.NOTIFICATIONS)),
        )
        assertEquals("", PermissionRows.writeAsked(emptySet()))
    }

    @Test
    fun `alla concessione il permesso esce dall'elenco dei chiesti`() {
        val asked = setOf(PermKind.OVERLAY, PermKind.NOTIF_ACCESS, PermKind.BATTERY)
        val s = states(listener = true, overlay = true, access = false, battery = true)
        assertEquals(setOf(PermKind.NOTIF_ACCESS), PermissionRows.prune(asked, s))
        assertEquals(emptySet<PermKind>(), PermissionRows.prune(emptySet(), s))
        // Nessun concesso: resta tutto.
        assertEquals(asked, PermissionRows.prune(asked, states(listener = true)))
    }
    @Test
    fun `notifiche rifiutate per sempre - chiusura immediata della richiesta da Concedi apre le impostazioni`() {
        assertEquals(500L, PermissionRows.SILENT_DENIAL_MS)
        val settings = NotifGrant.OPEN_SETTINGS
        assertEquals(settings, PermissionRows.afterNotificationResult(false, false, 0L, true))
        assertEquals(settings, PermissionRows.afterNotificationResult(false, false, 499L, true))
        // Al confine e oltre: l'utente ha visto la finestra e ha scelto.
        assertEquals(null, PermissionRows.afterNotificationResult(false, false, 500L, true))
        assertEquals(null, PermissionRows.afterNotificationResult(false, false, 5_000L, true))
        // Concesso, o Android mostrerebbe ancora la richiesta: niente impostazioni.
        assertEquals(null, PermissionRows.afterNotificationResult(true, false, 10L, true))
        assertEquals(null, PermissionRows.afterNotificationResult(false, true, 10L, true))
        // Da «Avvia» solo l'aggiornamento delle righe.
        assertEquals(null, PermissionRows.afterNotificationResult(false, false, 10L, false))
        // Orologio incoerente: nessuna decisione.
        assertEquals(null, PermissionRows.afterNotificationResult(false, false, -1L, true))
    }

    @Test
    fun `mostra sopra altre app - su Android 8 conta anche l'operazione dell'app`() {
        assertTrue(PermissionRows.overlayGranted(26, canDrawOverlays = true, appOpAllowed = false))
        assertTrue(PermissionRows.overlayGranted(26, canDrawOverlays = false, appOpAllowed = true))
        assertTrue(PermissionRows.overlayGranted(27, canDrawOverlays = false, appOpAllowed = true))
        assertFalse(PermissionRows.overlayGranted(27, canDrawOverlays = false, appOpAllowed = false))
        // Da Android 9 vale solo canDrawOverlays.
        assertFalse(PermissionRows.overlayGranted(28, canDrawOverlays = false, appOpAllowed = true))
        assertTrue(PermissionRows.overlayGranted(28, canDrawOverlays = true, appOpAllowed = false))
        assertFalse(PermissionRows.overlayGranted(35, canDrawOverlays = false, appOpAllowed = true))
        assertEquals(28, PermissionRows.OVERLAY_APPOP_BELOW_SDK)
    }
}
