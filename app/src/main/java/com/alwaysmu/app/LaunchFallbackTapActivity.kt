package com.alwaysmu.app

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.time.ZoneId

/**
 * Tocco sull'avviso «Tocca per far ripartire <app>» (Piano N° 39): attività non esportata (la
 * raggiunge solo il PendingIntent immutabile della notifica di AlwaysMu), trasparente, senza
 * storia e chiusa subito. Un'attività e non un servizio perché da Android 12 l'azione di una
 * notifica non può aprire un'app passando da un servizio (trampolino). Rilegge le guardie al
 * momento del tocco (servizio attivo, fuori chiamata, nessuna pausa, nessuna fascia di
 * silenzio): se passano apre l'app scelta con l'invio BAL di [MusicController.launchApp]; poi
 * avvisa sempre il servizio (episodio e esito dell'invio), che preme Play senza consumare il
 * backoff delle aperture. In chiamata niente apertura e niente Play.
 */
class LaunchFallbackTapActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            // Solo alla prima creazione: un ricreamento non ripete l'apertura.
            if (savedInstanceState == null) handle(intent)
        } finally {
            finish()
        }
    }

    private fun handle(intent: Intent?) {
        val episodeId = intent?.getLongExtra(EXTRA_EPISODE, -1L) ?: -1L
        val pkg = AskOnConnectPolicy.openPackage(intent?.getStringExtra(EXTRA_PACKAGE))
        var dispatch: LaunchDispatch? = null
        try {
            val prefs = Prefs(this)
            val now = SystemClock.elapsedRealtime()
            val until = prefs.snoozeUntil
            val staleTimed = until != 0L && (
                SnoozePolicy.isStale(until, now) ||
                    SnoozePolicy.fromOtherBoot(
                        prefs.snoozeBoot,
                        Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1),
                    )
                )
            // Fascia riletta fresca; «Ignora le ore di silenzio» del dispositivo attivo
            // è quello visto dal servizio alla presentazione.
            val quiet = LaunchFallbackPolicy.tapQuiet(
                QuietHoursPolicy.isQuiet(
                    prefs.quietSchedule, System.currentTimeMillis(), ZoneId.systemDefault(),
                ),
                intent?.getBooleanExtra(EXTRA_IGNORE_QUIET, false) ?: false,
            )
            val controller = MusicController(this)
            val opens = LaunchFallbackPolicy.tapOpensApp(
                serviceEnabled = prefs.enabled,
                inCall = controller.isInCall(),
                snoozed = SnoozePolicy.isActive(
                    if (staleTimed) 0L else until, prefs.snoozeUntilReconnect, now,
                ),
                quiet = quiet,
                pkg = pkg,
            )
            if (opens && pkg != null) dispatch = controller.launchApp(pkg)
        } catch (e: Exception) {
            Log.w(TAG, "Apertura dall'avviso di ripartenza non riuscita", e)
        }
        try {
            val service = Intent(this, MusicWatchdogService::class.java)
                .setAction(MusicWatchdogService.ACTION_LAUNCH_FALLBACK_TAP)
                .putExtra(MusicWatchdogService.EXTRA_LAUNCH_FALLBACK_EPISODE, episodeId)
                .putExtra(MusicWatchdogService.EXTRA_REASON, StartReason.RESTART.code)
            dispatch?.let { service.putExtra(EXTRA_DISPATCH, it.name) }
            startService(service)
        } catch (e: Exception) {
            Log.w(TAG, "Tocco sull'avviso non consegnato al servizio", e)
        }
    }

    companion object {
        /** Pacchetto da aprire (quello dell'episodio), mai un dispositivo. */
        const val EXTRA_PACKAGE = "com.alwaysmu.app.extra.LAUNCH_FALLBACK_PACKAGE"

        /** Id dell'episodio dell'avviso toccato. */
        const val EXTRA_EPISODE = "com.alwaysmu.app.extra.LAUNCH_FALLBACK_TAP_EPISODE_ID"

        /** Esito dell'invio ([LaunchDispatch.name]); assente = app non aperta dall'attività. */
        const val EXTRA_DISPATCH = "com.alwaysmu.app.extra.LAUNCH_FALLBACK_DISPATCH"

        /** «Ignora le ore di silenzio» del dispositivo attivo alla presentazione. */
        const val EXTRA_IGNORE_QUIET = "com.alwaysmu.app.extra.LAUNCH_FALLBACK_IGNORE_QUIET"

        private const val TAG = "AlwaysMu"

        /** PendingIntent immutabile verso questa attività, per il corpo della notifica. */
        fun pendingIntent(
            context: Context, requestCode: Int, episodeId: Long, pkg: String, ignoreQuiet: Boolean,
        ): PendingIntent =
            PendingIntent.getActivity(
                context, requestCode,
                Intent(context, LaunchFallbackTapActivity::class.java)
                    .putExtra(EXTRA_EPISODE, episodeId)
                    .putExtra(EXTRA_PACKAGE, pkg)
                    .putExtra(EXTRA_IGNORE_QUIET, ignoreQuiet),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}
