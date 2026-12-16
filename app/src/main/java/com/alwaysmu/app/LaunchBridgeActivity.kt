package com.alwaysmu.app

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager

/**
 * Attività-ponte per aprire l'app musicale con il telefono bloccato (Piano N° 38,
 * [LaunchBridgePolicy]): non esportata, senza interfaccia, tema trasparente. Accende lo schermo,
 * chiede lo sblocco con `requestDismissKeyguard` (PIN, sequenza o impronta: il blocco non si
 * salta) e poi apre l'app il cui pacchetto arriva nel data URI. Mai musica in chiamata.
 */
class LaunchBridgeActivity : Activity() {

    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkg = intent?.data?.let { LaunchBridgePolicy.packageFrom(it.scheme, it.schemeSpecificPart) }
        if (pkg == null || savedInstanceState != null) {
            finish()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard == null || !keyguard.isKeyguardLocked) {
            finishWith(pkg, DismissResult.NOT_LOCKED)
            return
        }
        try {
            keyguard.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() = finishWith(pkg, DismissResult.SUCCEEDED)
                    override fun onDismissCancelled() = finishWith(pkg, DismissResult.CANCELLED)
                    override fun onDismissError() = finishWith(pkg, DismissResult.ERROR)
                },
            )
        } catch (e: Exception) {
            Log.w(TAG, "Richiesta di sblocco non riuscita", e)
            finishWith(pkg, DismissResult.ERROR)
        }
    }

    private fun finishWith(pkg: String, result: DismissResult) {
        if (done) return
        done = true
        try {
            val controller = MusicController(this)
            val action = LaunchBridgePolicy.afterDismiss(result, Prefs(this).enabled, controller.isInCall())
            if (action == BridgeAction.OPEN_APP) controller.launchIntentFor(pkg)?.let(::startActivity)
        } catch (e: Exception) {
            Log.w(TAG, "Apertura dell'app dopo il ponte non riuscita", e)
        } finally {
            finish()
        }
    }

    private companion object {
        const val TAG = "AlwaysMu"
    }
}
