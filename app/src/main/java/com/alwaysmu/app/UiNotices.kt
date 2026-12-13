package com.alwaysmu.app

import android.view.View
import com.google.android.material.snackbar.Snackbar

/**
 * Avvisi brevi (Piano N° 60): snackbar Material sulla radice della schermata. Nella
 * principale ancorate sopra la barra fissa in basso ([anchorId], Piano N° 55), così non la
 * coprono mai; in «Dispositivi», che non ha barra, senza ancora ([anchorId] null).
 * Niente CoordinatorLayout, colori Material di default, una alla volta (la nuova chiude la
 * precedente) e nessun annuncio TalkBack aggiuntivo oltre alla snackbar stessa; chiuse
 * uscendo dalla schermata ([onPause]). Sostituiscono i Toast: con azione «Annulla»/«Riprova»
 * ([showAction], durata del [SnackbarPlan]) o solo informative ([showInfo], 4 s).
 *
 * Azioni rinviate ([SnackbarPolicy.commitsOnDismiss], come l'azzeramento della diagnostica):
 * [PendingCommit] le compie una volta sola alla chiusura senza «Annulla» (tempo scaduto,
 * scorrimento, avviso successivo) e subito, in modo sincrono, uscendo dalla schermata: non
 * dipendono dall'animazione di chiusura, che a schermata distrutta potrebbe non finire. Ogni
 * snackbar ha il suo numero: «Annulla» su una snackbar vecchia ancora in uscita non tocca
 * l'azione di quella nuova.
 */
class UiNotices(private val root: View, private val anchorId: Int? = null) {

    private var active: Snackbar? = null
    private var activeHasAction = false

    /** Azione rinviata della snackbar visibile, da compiere una volta sola se non annullata. */
    private val pending = PendingCommit()

    /** Numero dell'ultima snackbar con azione, per riconoscerne «Annulla» e chiusura. */
    private var lastToken = 0L

    /**
     * Snackbar con l'azione del [plan]; [onAction] solo al tocco dell'utente. Un avviso che
     * arriva dal servizio ([fromService]) non sostituisce una snackbar con azione ancora
     * visibile (l'utente potrebbe star per toccare «Annulla»): false = non mostrato.
     */
    fun showAction(
        plan: SnackbarPlan,
        message: CharSequence,
        fromService: Boolean = false,
        onDismissWithoutAction: (() -> Unit)? = null,
        onAction: () -> Unit,
    ): Boolean {
        if (fromService && activeHasAction && active?.isShownOrQueued == true) return false
        pending.flush()
        active?.dismiss()
        val token = ++lastToken
        val deferred = onDismissWithoutAction != null
        val snackbar = Snackbar.make(root, message, plan.durationMs)
            .apply { anchorId?.let { setAnchorView(it) } }
            .setAction(
                when (plan.action) {
                    SnackbarActionKind.UNDO -> R.string.snackbar_undo
                    SnackbarActionKind.RETRY -> R.string.snackbar_retry
                },
            ) {
                // «Annulla» su un'azione rinviata: vale solo se l'azione di questa snackbar non
                // è già compiuta (avviso successivo, uscita) né è di un'altra snackbar.
                if (!deferred || pending.cancel(token)) onAction()
            }
        if (onDismissWithoutAction != null) {
            pending.arm(token, onDismissWithoutAction)
            snackbar.addCallback(object : Snackbar.Callback() {
                override fun onDismissed(transientBottomBar: Snackbar?, event: Int) {
                    pending.onDismissed(token, byAction = event == DISMISS_EVENT_ACTION)
                }
            })
        }
        active = snackbar
        activeHasAction = true
        snackbar.show()
        return true
    }

    /** Avviso informativo senza azione, al posto di un Toast. */
    fun showInfo(message: CharSequence) {
        pending.flush()
        active?.dismiss()
        val snackbar = Snackbar.make(root, message, SnackbarPolicy.INFO_DURATION_MS)
            .apply { anchorId?.let { setAnchorView(it) } }
        active = snackbar
        activeHasAction = false
        snackbar.show()
    }

    /** Fuori dalla schermata nessun avviso resta appeso; l'azione rinviata si compie ora. */
    fun onPause() {
        pending.flush()
        active?.dismiss()
        active = null
        activeHasAction = false
    }
}
