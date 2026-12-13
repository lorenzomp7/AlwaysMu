package com.alwaysmu.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Riavvia il controllo dopo un riavvio del telefono o un aggiornamento dell'app, col motivo
 * ([StartReason]): dopo il boot 12 s senza avvii, dopo un aggiornamento un intervallo (Piano N° 37).
 * Dopo un aggiornamento ripubblica anche le scorciatoie del launcher (Piano N° 64).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reason = StartReason.forBroadcast(intent.action) ?: return
        val prefs = Prefs(context)
        // La pausa a tempo è in elapsedRealtime, che riparte da zero al boot: non vale più.
        if (reason == StartReason.BOOT) prefs.clearTimedSnooze()
        // Prima il servizio: un errore del risveglio companion non deve impedirne l'avvio.
        if (prefs.enabled) MusicWatchdogService.start(context, reason = reason)
        if (prefs.companionWakeEnabled) {
            // startObservingDevicePresence può lanciare anche DeviceNotAssociatedException
            // (associazione tolta da Android): qualunque errore è solo registrato.
            try {
                CompanionWakeManager.setObserving(context, true)
            } catch (e: Exception) {
                Log.w(TAG, "COMPANION_OBSERVE_RESTORE_FAILED ${e.javaClass.simpleName}")
            }
        }
        // Dopo un aggiornamento le scorciatoie si ripubblicano subito (Piano N° 64): quelle
        // ritirate e fissate sulla Home si disattivano anche se l'app non viene aperta.
        if (reason == StartReason.UPDATE) {
            try {
                ShortcutPublisher.publish(context)
            } catch (e: Exception) {
                Log.w(TAG, "SHORTCUTS_REPUBLISH_FAILED ${e.javaClass.simpleName}")
            }
        }
    }

    private companion object {
        const val TAG = "AlwaysMuBoot"
    }
}
