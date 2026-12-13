package com.alwaysmu.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Trampolino delle scorciatoie dinamiche del launcher (Piano N° 64):
 * attività non esportata (la avviano solo AlwaysMu e il launcher per le
 * scorciatoie di AlwaysMu), traslucida, fuori dai recenti e senza storia,
 * che si chiude subito. Decide l'azione ([ShortcutPolicy.decide]) prima di
 * ogni effetto: un'azione sconosciuta (anche le ritirate «avvia» e
 * «pausa_15») non fa niente — nessuna azione, nessun toast, nessun log.
 * Gli extra si rimuovono appena letti (anche il vecchio token, se una
 * scorciatoia non ancora aggiornata lo porta ancora).
 *
 * Gli effetti sono quelli dei comandi esistenti, senza scorciatoie intorno
 * alle guardie del servizio (chiamata, ore di silenzio, «chiedi alla
 * connessione»): «Controlla ora» come il pulsante dell'app, «Pausa 1 ora»
 * come l'azione «1 h» della notifica ma solo a servizio attivo (da fermo è
 * un no-op con il toast «AlwaysMu è fermo», non lo accende per metterlo in
 * pausa), «Ferma» come il pulsante dell'app.
 */
class ShortcutActivity : Activity() {

    /** true dopo il primo dispatch: un secondo intent in arrivo mentre ci si chiude non ripete l'effetto. */
    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            // Solo alla prima creazione: un ricreamento con stato salvato (per
            // esempio dopo la morte del processo) non deve rieseguire il comando.
            if (savedInstanceState == null) handle(intent)
        } finally {
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        try {
            setIntent(intent)
            handle(intent)
        } finally {
            finish()
        }
    }

    private fun handle(intent: Intent?) {
        try {
            if (handled) return
            handled = true
            val actionId = intent?.getStringExtra(EXTRA_ACTION)
            // Extra rimossi subito, compreso il token delle scorciatoie della
            // versione precedente non ancora aggiornate: non si legge mai.
            intent?.removeExtra(EXTRA_ACTION)
            intent?.removeExtra(LEGACY_EXTRA_TOKEN)

            val prefs = Prefs(this)
            when (val decision = ShortcutPolicy.decide(actionId, prefs.enabled)) {
                ShortcutDecision.Reject -> Unit // In silenzio: nessun effetto, toast o log.
                is ShortcutDecision.NoOp -> {
                    toast(R.string.shortcut_stopped)
                    ShortcutPublisher.reportUsed(this, decision.action)
                }
                is ShortcutDecision.Execute -> {
                    dispatch(decision.effect)
                    ShortcutPublisher.reportUsed(this, decision.action)
                }
            }
        } catch (_: Exception) {
            // In silenzio: nessun effetto ulteriore, toast o log. La chiusura
            // è garantita dal finally in onCreate/onNewIntent.
        }
    }

    private fun dispatch(effect: ShortcutEffect) {
        when (effect) {
            ShortcutEffect.CHECK_NOW -> try {
                MusicWatchdogService.start(this, MusicWatchdogService.ACTION_CHECK_NOW)
            } catch (_: IllegalStateException) {
                openApp()
            }
            ShortcutEffect.SNOOZE_60 -> try {
                MusicWatchdogService.start(this, MusicWatchdogService.ACTION_SNOOZE_60)
            } catch (_: IllegalStateException) {
                // Niente apertura dell'app per una pausa: solo l'avviso.
                toast(R.string.shortcut_pause_failed)
            }
            ShortcutEffect.STOP_SERVICE -> MusicWatchdogService.stop(this)
        }
    }

    /** Apre [MainActivity] senza extra: avvio in primo piano negato dal background. */
    private fun openApp() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Exception) {
            // Se neppure l'app si apre non resta niente da fare in silenzio.
        }
    }

    private fun toast(textRes: Int) {
        Toast.makeText(applicationContext, textRes, Toast.LENGTH_SHORT).show()
    }

    companion object {
        /** [ShortcutAction.id] della scorciatoia toccata. */
        const val EXTRA_ACTION = "com.alwaysmu.app.extra.SHORTCUT_ACTION"

        /**
         * Extra del token delle scorciatoie della versione precedente: non si
         * legge, si toglie soltanto dall'intent.
         */
        const val LEGACY_EXTRA_TOKEN = "com.alwaysmu.app.extra.SHORTCUT_TOKEN"
    }
}
