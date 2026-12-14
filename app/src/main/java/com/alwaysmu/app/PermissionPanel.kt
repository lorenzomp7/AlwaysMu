package com.alwaysmu.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat

/**
 * Lista «Cosa serve» (Piano N° 56) riusata dalla pagina principale e dal passo permessi della
 * prima configurazione (Piano N° 57): righe da `item_permission.xml`, contatore, «Concedi» e
 * richiesta delle notifiche. Spostata da `MainActivity` senza cambiare comportamento; la logica
 * decisionale resta in [PermissionRows]. Va costruita in `onCreate`, prima di `onStart`
 * (vincolo di `registerForActivityResult`), mai in `onResume`.
 */
class PermissionPanel(
    private val activity: AppCompatActivity,
    private val prefs: Prefs,
    private val music: MusicController,
) {
    /** Viste di una riga (item_permission.xml). */
    private class RowViews(
        val icon: ImageView,
        val group: View,
        val grant: Button,
        val restricted: View,
        val restrictedButton: View,
    )

    private var views: Map<PermKind, RowViews> = emptyMap()
    private var progress: TextView? = null

    /** Live region del contatore attivata dopo il primo aggiornamento: niente annuncio a ogni apertura. */
    private var liveRegionOn = false

    /** Ora (elapsedRealtime) della richiesta delle notifiche partita da «Concedi»; 0 = da «Avvia» o nessuna. */
    private var notifRequestFromGrantAt = 0L

    private val requestNotifications =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val launchedAt = notifRequestFromGrantAt
            notifRequestFromGrantAt = 0L
            val rationale = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            // Rifiutate per sempre: Android chiude la richiesta senza mostrarla → impostazioni delle notifiche.
            val next = PermissionRows.afterNotificationResult(
                granted, rationale, SystemClock.elapsedRealtime() - launchedAt, fromGrant = launchedAt > 0L
            )
            if (next == NotifGrant.OPEN_SETTINGS) openNotificationSettings()
            refresh()
        }

    private fun titleRes(kind: PermKind): Int = when (kind) {
        PermKind.NOTIFICATIONS -> R.string.perm_notifications_title
        PermKind.OVERLAY -> R.string.perm_overlay_title
        PermKind.BATTERY -> R.string.perm_battery_title
        PermKind.NOTIF_ACCESS -> R.string.perm_notif_access_title
    }

    private fun whyRes(kind: PermKind): Int = when (kind) {
        PermKind.NOTIFICATIONS -> R.string.perm_notifications_why
        PermKind.OVERLAY -> R.string.perm_overlay_why
        PermKind.BATTERY -> R.string.perm_battery_why
        PermKind.NOTIF_ACCESS -> R.string.perm_notif_access_why
    }

    private fun stateRes(state: PermState): Int = when (state) {
        PermState.DONE -> R.string.perm_state_done
        PermState.TODO -> R.string.perm_state_todo
        PermState.OPTIONAL -> R.string.perm_state_optional
    }

    private fun iconRes(state: PermState): Int = when (state) {
        PermState.DONE -> R.drawable.ic_perm_done
        PermState.TODO -> R.drawable.ic_perm_todo
        PermState.OPTIONAL -> R.drawable.ic_perm_optional
    }

    /** Righe create una volta sola, in ordine fisso; stato e visibilità li aggiorna [refresh]. */
    fun bind(container: LinearLayout, progressView: TextView) {
        progress = progressView
        val created = LinkedHashMap<PermKind, RowViews>()
        for (kind in PermissionRows.kinds(BuildConfig.HAS_MEDIA_LISTENER)) {
            val row = activity.layoutInflater.inflate(R.layout.item_permission, container, false)
            row.findViewById<TextView>(R.id.permTitle).setText(titleRes(kind))
            row.findViewById<TextView>(R.id.permReason).setText(whyRes(kind))
            val v = RowViews(
                icon = row.findViewById(R.id.permIcon),
                group = row.findViewById(R.id.permRow),
                grant = row.findViewById(R.id.permGrant),
                restricted = row.findViewById(R.id.permRestricted),
                restrictedButton = row.findViewById(R.id.permRestrictedButton),
            )
            v.grant.setOnClickListener { onGrant(kind) }
            v.restrictedButton.contentDescription =
                activity.getString(R.string.perm_restricted_open_cd, activity.getString(titleRes(kind)))
            v.restrictedButton.setOnClickListener {
                openSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))
            }
            container.addView(row)
            created[kind] = v
        }
        views = created
    }

    private fun currentStates(): PermStates = PermStates(
        sdkInt = Build.VERSION.SDK_INT,
        hasMediaListener = BuildConfig.HAS_MEDIA_LISTENER,
        notificationsEnabled = NotificationManagerCompat.from(activity).areNotificationsEnabled(),
        overlayGranted = music.canLaunchFromBackground(),
        batteryUnrestricted = activity.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(activity.packageName),
        notifAccessGranted = music.hasNotificationAccess(),
        asked = PermissionRows.parseAsked(prefs.permAskedRaw),
    )

    /** Contatore «x di y fatti»: stesso testo nella pagina principale e nella prima configurazione. */
    private fun progressText(summary: PermissionSummary): String = activity.getString(
        when {
            summary.allDone -> R.string.perm_progress_all
            summary.requiredDone -> R.string.perm_progress_required
            else -> R.string.perm_progress
        },
        summary.done, summary.total,
    )

    fun refresh() {
        val read = currentStates()
        val asked = PermissionRows.prune(read.asked, read)
        if (asked != read.asked) prefs.permAskedRaw = PermissionRows.writeAsked(asked)
        val summary = PermissionRows.build(read.copy(asked = asked))
        for (row in summary.rows) {
            val v = views[row.kind] ?: continue
            val title = activity.getString(titleRes(row.kind))
            val stateLabel = activity.getString(stateRes(row.state))
            v.icon.setImageResource(iconRes(row.state))
            // Icona descritta con lo stato (Piano N° 62) dentro la riga permRow, letta come un elemento
            // solo: titolo, stato e perché nella descrizione della riga, così lo stato si sente una
            // volta. Qui niente stateDescription (TalkBack lo leggerebbe due volte): lo usa solo il
            // pulsante principale Avvia/Ferma (refreshControls, Piano N° 62).
            v.icon.contentDescription = stateLabel
            v.group.contentDescription =
                activity.getString(R.string.perm_row_cd, title, stateLabel, activity.getString(whyRes(row.kind)))
            v.grant.visibility = if (row.showGrant) View.VISIBLE else View.GONE
            v.grant.contentDescription = activity.getString(R.string.perm_grant_cd, title)
            val hint = if (row.restrictedHint) View.VISIBLE else View.GONE
            v.restricted.visibility = hint
            v.restrictedButton.visibility = hint
        }
        val counter = progress ?: return
        val text = progressText(summary)
        // Solo se cambia: la regione live lo annuncia a TalkBack (attivata dopo il primo testo).
        if (counter.text.toString() != text) counter.text = text
        if (!liveRegionOn) {
            ViewCompat.setAccessibilityLiveRegion(counter, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
            liveRegionOn = true
        }
    }

    /** «Concedi»: la riga è segnata come chiesta prima di aprire la richiesta o le impostazioni. */
    private fun onGrant(kind: PermKind) {
        val asked = PermissionRows.parseAsked(prefs.permAskedRaw)
        prefs.permAskedRaw = PermissionRows.writeAsked(asked + kind)
        when (kind) {
            PermKind.NOTIFICATIONS -> {
                val runtimeGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                val rationale = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
                val how = PermissionRows.notificationGrant(
                    Build.VERSION.SDK_INT, runtimeGranted, PermKind.NOTIFICATIONS in asked, rationale
                )
                if (how == NotifGrant.RUNTIME_REQUEST) {
                    notifRequestFromGrantAt = SystemClock.elapsedRealtime()
                    requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings()
                }
            }
            PermKind.OVERLAY ->
                openSettings(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}"))
            PermKind.BATTERY -> requestIgnoreBatteryOptimizations()
            PermKind.NOTIF_ACCESS -> openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
    }

    /** Da «Avvia»: richiesta del sistema se manca il permesso (la riga risulta chiesta). */
    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            val asked = PermissionRows.parseAsked(prefs.permAskedRaw)
            if (PermKind.NOTIFICATIONS !in asked) {
                prefs.permAskedRaw = PermissionRows.writeAsked(asked + PermKind.NOTIFICATIONS)
            }
            notifRequestFromGrantAt = 0L
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /**
     * Avvio del controllo dall'interfaccia, condiviso tra il pulsante Avvia/Ferma della barra in
     * basso e «Avvia AlwaysMu» della prima configurazione (Piano N° 57): richiesta delle notifiche
     * se manca, pause temporanee tolte (si riparte senza pause) e avvio del servizio.
     */
    fun startControlFromUi() {
        askNotificationPermission()
        prefs.clearSnooze()
        MusicWatchdogService.start(activity)
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        val pm = activity.getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(activity.packageName)) {
            openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        } else {
            openSettings(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${activity.packageName}"),
            )
        }
    }

    private fun openSettings(action: String, data: Uri? = null) =
        openIntent(Intent(action).apply { if (data != null) this.data = data })

    private fun openNotificationSettings() = openIntent(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
    )

    /** Se la schermata non esiste sul telefono, le Impostazioni generali. */
    private fun openIntent(intent: Intent) {
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            activity.startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }
}
