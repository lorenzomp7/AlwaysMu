package com.alwaysmu.app

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi

class CompanionWakeService : CompanionDeviceService() {

    override fun onDeviceAppeared(address: String) {
        wakeIfEnabled()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        wakeIfEnabled()
    }

    private fun wakeIfEnabled() {
        val prefs = Prefs(this)
        if (!CompanionWakePolicy.shouldWake(prefs.enabled, prefs.companionWakeEnabled)) return
        try {
            MusicWatchdogService.start(
                this,
                action = MusicWatchdogService.ACTION_CHECK_NOW,
                reason = StartReason.RESTART,
            )
        } catch (_: SecurityException) {
            Log.w(TAG, "COMPANION_START_DENIED")
        } catch (_: IllegalStateException) {
            Log.w(TAG, "COMPANION_START_BLOCKED")
        }
    }

    private companion object {
        const val TAG = "AlwaysMuCompanion"
    }
}
