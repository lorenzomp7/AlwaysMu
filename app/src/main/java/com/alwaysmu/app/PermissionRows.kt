package com.alwaysmu.app

/** Righe della sezione «Per funzionare bene» (Piano N° 56), in ordine fisso. */
enum class PermKind { NOTIFICATIONS, OVERLAY, BATTERY, NOTIF_ACCESS }

/** Stato di una riga: fatto, da fare o facoltativo (non concesso ma non necessario). */
enum class PermState { DONE, TODO, OPTIONAL }

/** Come concedere le notifiche: richiesta del sistema o impostazioni delle notifiche dell'app. */
enum class NotifGrant { RUNTIME_REQUEST, OPEN_SETTINGS }

/** Stato dei permessi letto da Android; [asked] = righe per cui l'utente ha già toccato «Concedi». */
data class PermStates(
    val sdkInt: Int,
    val hasMediaListener: Boolean,
    val notificationsEnabled: Boolean,
    val overlayGranted: Boolean,
    val batteryUnrestricted: Boolean,
    val notifAccessGranted: Boolean,
    val asked: Set<PermKind> = emptySet(),
)

/** Una riga: [restrictedHint] mostra il suggerimento sulle impostazioni con limitazioni. */
data class PermissionRow(val kind: PermKind, val state: PermState, val restrictedHint: Boolean) {
    /** «Concedi» solo sulle righe non fatte. */
    val showGrant: Boolean get() = state != PermState.DONE
}

/** Tutte le righe con il contatore: il facoltativo conta nel totale. */
data class PermissionSummary(val rows: List<PermissionRow>) {
    val done: Int get() = rows.count { it.state == PermState.DONE }
    val total: Int get() = rows.size
    val allDone: Boolean get() = done == total
    /** Manca al più il facoltativo. */
    val requiredDone: Boolean get() = rows.none { it.state == PermState.TODO }
}

/**
 * Logica pura della sezione «Per funzionare bene»: righe, stato, contatore, suggerimento sulle
 * impostazioni con limitazioni (solo dopo una richiesta non andata a buon fine) e chiave `perm_asked`.
 */
object PermissionRows {
    /** Da Android 13 «Mostra sopra altre app» e l'accesso alle notifiche possono essere «con limitazioni». */
    const val RESTRICTED_SETTINGS_SDK = 33

    /** Da Android 13 le notifiche si chiedono con la richiesta del sistema. */
    const val RUNTIME_NOTIF_SDK = 33

    /**
     * Una richiesta delle notifiche che torna negata prima di così non è stata mostrata: Android la chiude
     * subito quando il permesso è rifiutato per sempre (es. dopo l'aggiornamento dalla 1.0.12).
     */
    const val SILENT_DENIAL_MS = 500L

    /** Sotto Android 9 «Mostra sopra altre app» può risultare dall'operazione dell'app prima che da canDrawOverlays. */
    const val OVERLAY_APPOP_BELOW_SDK = 28

    fun kinds(hasMediaListener: Boolean): List<PermKind> =
        if (hasMediaListener) listOf(PermKind.NOTIFICATIONS, PermKind.OVERLAY, PermKind.BATTERY, PermKind.NOTIF_ACCESS)
        else listOf(PermKind.NOTIFICATIONS, PermKind.OVERLAY, PermKind.BATTERY)

    fun granted(kind: PermKind, s: PermStates): Boolean = when (kind) {
        PermKind.NOTIFICATIONS -> s.notificationsEnabled
        PermKind.OVERLAY -> s.overlayGranted
        PermKind.BATTERY -> s.batteryUnrestricted
        PermKind.NOTIF_ACCESS -> s.notifAccessGranted
    }

    fun optional(kind: PermKind): Boolean = kind == PermKind.NOTIF_ACCESS

    fun restrictable(kind: PermKind): Boolean = kind == PermKind.OVERLAY || kind == PermKind.NOTIF_ACCESS

    fun build(s: PermStates): PermissionSummary = PermissionSummary(
        kinds(s.hasMediaListener).map { kind ->
            val ok = granted(kind, s)
            val state = when {
                ok -> PermState.DONE
                optional(kind) -> PermState.OPTIONAL
                else -> PermState.TODO
            }
            val hint = s.sdkInt >= RESTRICTED_SETTINGS_SDK && restrictable(kind) && kind in s.asked && !ok
            PermissionRow(kind, state, hint)
        }
    )

    /**
     * Richiesta del sistema se Android la mostra ancora (mai chiesta, o rifiutata una volta sola:
     * [rationale]); altrimenti, e sotto Android 13, le impostazioni delle notifiche dell'app.
     */
    fun notificationGrant(sdkInt: Int, runtimeGranted: Boolean, askedBefore: Boolean, rationale: Boolean): NotifGrant =
        if (sdkInt >= RUNTIME_NOTIF_SDK && !runtimeGranted && (!askedBefore || rationale)) NotifGrant.RUNTIME_REQUEST
        else NotifGrant.OPEN_SETTINGS

    /**
     * Dopo la richiesta delle notifiche: se partita da «Concedi» ([fromGrant]) e tornata negata, senza
     * rationale, in meno di [SILENT_DENIAL_MS] ([elapsedMs] dal lancio), Android non l'ha mostrata:
     * si aprono le impostazioni. Altrimenti null (solo aggiornamento delle righe).
     */
    fun afterNotificationResult(granted: Boolean, rationale: Boolean, elapsedMs: Long, fromGrant: Boolean): NotifGrant? =
        if (fromGrant && !granted && !rationale && elapsedMs in 0 until SILENT_DENIAL_MS) NotifGrant.OPEN_SETTINGS
        else null

    /**
     * «Mostra sopra altre app» concesso: canDrawOverlays, oppure sotto Android 9 l'operazione dell'app
     * consentita (su 8.0/8.1 canDrawOverlays può restare falso subito dopo la concessione).
     */
    fun overlayGranted(sdkInt: Int, canDrawOverlays: Boolean, appOpAllowed: Boolean): Boolean =
        canDrawOverlays || (sdkInt < OVERLAY_APPOP_BELOW_SDK && appOpAllowed)

    /** Toglie dai chiesti i permessi ormai concessi. */
    fun prune(asked: Set<PermKind>, s: PermStates): Set<PermKind> = asked.filterTo(mutableSetOf()) { !granted(it, s) }

    /** "OVERLAY,NOTIF_ACCESS" → insieme; nomi sconosciuti, vuoti e spazi ignorati. */
    fun parseAsked(raw: String?): Set<PermKind> {
        if (raw.isNullOrBlank()) return emptySet()
        val names = raw.split(',').map { it.trim() }.toSet()
        return PermKind.values().filterTo(mutableSetOf()) { it.name in names }
    }

    /** Nell'ordine dell'enum, separati da virgole; vuoto → "". */
    fun writeAsked(asked: Set<PermKind>): String =
        PermKind.values().filter { it in asked }.joinToString(",") { it.name }
}
