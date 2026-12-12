package com.alwaysmu.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/**
 * Trampolino delle scorciatoie dinamiche del launcher (Piano N° 64):
 * attività non esportata, traslucida, fuori dai recenti e senza storia, che
 * si chiude subito. Valida azione e token segreto ([ShortcutPolicy.decide])
 * prima di ogni effetto: un token mancante, corrotto o di un'altra azione
 * non fa niente — nessuna azione, nessun toast, nessun log — e il token non
 * si registra né si mostra mai. Gli extra si rimuovono appena letti, così
 * non restano nell'intent dell'attività.
 *
 * Gli effetti sono quelli dei comandi esistenti, senza scorciatoie intorno
 * alle guardie del servizio (chiamata, ore di silenzio, «chiedi alla
 * connessione»): «Avvia» come il pulsante dell'app e il tocco sul riquadro
 * (pause temporanee tolte, motivo utente), «Controlla ora» come il pulsante
 * in «Servizio», «Pausa 15 min» come l'azione della notifica ma solo a
 * servizio attivo (da fermo è un no-op con toast, non lo accende per
 * metterlo in pausa), «Ferma» come il pulsante dell'app.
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
            val token = intent?.getStringExtra(EXTRA_TOKEN)
            // Extra rimossi subito: il token non resta nell'intent né in giro.
            intent?.removeExtra(EXTRA_ACTION)
            intent?.removeExtra(EXTRA_TOKEN)

            val prefs = Prefs(this)
            when (val decision = ShortcutPolicy.decide(
                actionId, token, prefs.shortcutTokens(), prefs.enabled,
            )) {
                ShortcutDecision.Reject -> Unit // In silenzio: nessun effetto, toast o log.
                is ShortcutDecision.NoOp -> {
                    toast(R.string.shortcut_stopped)
                    ShortcutPublisher.reportUsed(this, decision.action)
                }
                is ShortcutDecision.Execute -> {
                    dispatch(prefs, decision.effect)
                    ShortcutPublisher.reportUsed(this, decision.action)
                }
            }
        } catch (_: Exception) {
            // In silenzio: nessun effetto ulteriore, toast o log. La chiusura
            // è garantita dal finally in onCreate/onNewIntent.
        }
    }

    private fun dispatch(prefs: Prefs, effect: ShortcutEffect) {
        when (effect) {
            ShortcutEffect.START_SERVICE -> {
                // Come «Avvia» in MainActivity e sul riquadro: si riparte
                // senza pause temporanee, col motivo utente.
                prefs.clearSnooze()
                try {
                    MusicWatchdogService.start(this, reason = StartReason.USER)
                } catch (_: IllegalStateException) {
                    // Avvio in primo piano negato dal background: si apre
                    // l'app senza extra (niente token), da cui avviare a mano.
                    openApp()
                }
            }
            ShortcutEffect.CHECK_NOW -> try {
                MusicWatchdogService.start(this, MusicWatchdogService.ACTION_CHECK_NOW)
            } catch (_: IllegalStateException) {
                openApp()
            }
            ShortcutEffect.SNOOZE_15 -> try {
                MusicWatchdogService.start(this, MusicWatchdogService.ACTION_SNOOZE_15)
            } catch (_: IllegalStateException) {
                // Niente apertura dell'app per una pausa: solo l'avviso.
                toast(R.string.shortcut_pause_failed)
            }
            ShortcutEffect.STOP_SERVICE -> MusicWatchdogService.stop(this)
        }
    }

    /** Apre [MainActivity] senza extra: il token non deve mai viaggiare oltre. */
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

        /** Token segreto dell'azione: mai registrato, mostrato o inoltrato. */
        const val EXTRA_TOKEN = "com.alwaysmu.app.extra.SHORTCUT_TOKEN"
    }
}
