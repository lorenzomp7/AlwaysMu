package com.alwaysmu.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.Log

/**
 * Terzo pulsante «Apri app» della domanda alla connessione (Piano N° 25): attività non
 * esportata (la raggiunge solo il PendingIntent immutabile della notifica di AlwaysMu),
 * trasparente, senza storia e chiusa subito. Prima chiude l'episodio come «Non ora»
 * (ACTION_ASK_OPEN al servizio, che cancella la notifica), poi apre l'app scelta: è l'utente
 * ad avviare la musica. Un'attività e non un servizio perché da Android 12 l'azione di una
 * notifica non può aprire un'app passando da un servizio (trampolino).
 */
class AskOpenActivity : Activity() {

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
        val episodeId = intent?.getLongExtra(MusicWatchdogService.EXTRA_ASK_EPISODE, -1L) ?: -1L
        val pkg = AskOnConnectPolicy.openPackage(intent?.getStringExtra(EXTRA_PACKAGE))
        try {
            startService(
                Intent(this, MusicWatchdogService::class.java)
                    .setAction(MusicWatchdogService.ACTION_ASK_OPEN)
                    .putExtra(MusicWatchdogService.EXTRA_ASK_EPISODE, episodeId),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Risposta «Apri app» non consegnata al servizio", e)
        }
        if (pkg == null) return
        try {
            packageManager.getLaunchIntentForPackage(pkg)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ?.let(::startActivity)
        } catch (e: Exception) {
            Log.w(TAG, "Apertura dell'app non riuscita", e)
        }
    }

    companion object {
        /** Pacchetto da aprire (quello della domanda), mai un dispositivo. */
        const val EXTRA_PACKAGE = "com.alwaysmu.app.extra.ASK_OPEN_PACKAGE"
        private const val TAG = "AlwaysMu"
    }
}
