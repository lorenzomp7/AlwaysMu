package com.alwaysmu.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Riavvia il controllo dopo un riavvio del telefono o un aggiornamento dell'app, col motivo
 * ([StartReason]): dopo il boot 12 s senza avvii, dopo un aggiornamento un intervallo (Piano N° 37).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reason = StartReason.forBroadcast(intent.action) ?: return
        val prefs = Prefs(context)
        // La pausa a tempo è in elapsedRealtime, che riparte da zero al boot: non vale più.
        if (reason == StartReason.BOOT) prefs.clearTimedSnooze()
        if (prefs.companionWakeEnabled) {
            try {
                CompanionWakeManager.setObserving(context, true)
            } catch (_: SecurityException) {
                Log.w(TAG, "COMPANION_OBSERVE_RESTORE_DENIED")
            } catch (_: IllegalArgumentException) {
                Log.w(TAG, "COMPANION_OBSERVE_RESTORE_INVALID")
            } catch (_: IllegalStateException) {
                Log.w(TAG, "COMPANION_OBSERVE_RESTORE_BLOCKED")
            }
        }
        if (prefs.enabled) MusicWatchdogService.start(context, reason = reason)
    }

    private companion object {
        const val TAG = "AlwaysMuBoot"
    }
}
