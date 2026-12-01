package com.alwaysmu.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Riavvia il controllo dopo un riavvio del telefono o un aggiornamento dell'app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val prefs = Prefs(context)
                // La pausa a tempo è in elapsedRealtime, che riparte da zero al boot: non vale più.
                if (intent.action == Intent.ACTION_BOOT_COMPLETED) prefs.clearTimedSnooze()
                if (prefs.enabled) MusicWatchdogService.start(context)
            }
        }
    }
}
