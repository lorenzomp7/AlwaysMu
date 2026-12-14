package com.alwaysmu.app

import android.view.View
import com.google.android.material.snackbar.Snackbar

/**
 * Avvisi brevi (Piano N° 60): snackbar Material sulla radice della schermata. Nella
 * principale ancorate sopra la barra fissa in basso ([anchorId], Piano N° 55), così non la
 * coprono mai; in «Dispositivi», che non ha barra, senza ancora ([anchorId] null); la schermata «Registro» ha la sua barra Copia/Condividi e la usa come ancora.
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

    /** Caso della snackbar con azione visibile, per [SnackbarPolicy.replaces]; null = nessuna. */
    private var activeCase: SnackbarCase? = null

    /** Azione rinviata della snackbar visibile, da compiere una volta sola se non annullata. */
    private val pending = PendingCommit()

    /** Numero dell'ultima snackbar con azione, per riconoscerne «Annulla» e chiusura. */
    private var lastToken = 0L

    /**
     * Avviso (per esempio un errore) nato durante il flush di un'azione rinviata: si mostra
     * subito dopo la snackbar nuova che il flush ha preceduto, quando si chiude da sola, per
     * scorrimento o per la sua azione. Se un altro avviso la sostituisce, passa a quello.
     */
    private var waitingNotice: CharSequence? = null

    /** Compie l'azione rinviata; un avviso nato nel frattempo aspetta la snackbar nuova. */
    private fun flushPending() {
        pending.flush()
        pending.takeQueuedNotice()?.let { waitingNotice = it }
    }

    /** La snackbar nuova porta con sé l'avviso in attesa e lo mostra quando si chiude. */
    private fun carryWaitingNotice(snackbar: Snackbar) {
        if (waitingNotice == null) return
        snackbar.addCallback(object : Snackbar.Callback() {
            override fun onDismissed(transientBottomBar: Snackbar?, event: Int) {
                // Sostituita (MANUAL, CONSECUTIVE): l'avviso resta per la prossima.
                if (event == DISMISS_EVENT_MANUAL || event == DISMISS_EVENT_CONSECUTIVE) return
                val notice = waitingNotice ?: return
                waitingNotice = null
                showInfo(notice)
            }
        })
    }

    /**
     * Snackbar con l'azione del [plan]; [onAction] solo al tocco dell'utente. Un avviso che
     * arriva dal servizio ([fromService]) non sostituisce una snackbar con azione ancora
     * visibile di un altro caso (l'utente potrebbe star per toccare «Annulla», vedi
     * [SnackbarPolicy.replaces]): false = non mostrato.
     */
    fun showAction(
        plan: SnackbarPlan,
        message: CharSequence,
        fromService: Boolean = false,
        onDismissWithoutAction: (() -> Unit)? = null,
        onAction: () -> Unit,
    ): Boolean {
        if (active?.isShownOrQueued == true &&
            !SnackbarPolicy.replaces(activeCase, plan.case, fromService, activeHasAction)
        ) return false
        flushPending()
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
                    // Errore nato compiendo l'azione alla chiusura: si mostra ora.
                    pending.takeQueuedNotice()?.let { showInfo(it) }
                }
            })
        }
        carryWaitingNotice(snackbar)
        active = snackbar
        activeHasAction = true
        activeCase = plan.case
        snackbar.show()
        return true
    }

    /** Avviso informativo senza azione, al posto di un Toast. */
    fun showInfo(message: CharSequence) {
        // Chiesto mentre l'azione rinviata si compie: in coda, non chiuso dall'avviso nuovo.
        if (pending.deferNotice(message)) return
        flushPending()
        active?.dismiss()
        val snackbar = Snackbar.make(root, message, SnackbarPolicy.INFO_DURATION_MS)
            .apply { anchorId?.let { setAnchorView(it) } }
        carryWaitingNotice(snackbar)
        active = snackbar
        activeHasAction = false
        activeCase = null
        snackbar.show()
    }

    /**
     * Fuori dalla schermata nessun avviso resta appeso; l'azione rinviata si compie ora.
     * Restituisce l'avviso ancora in attesa (per esempio l'errore di un flush fatto con la
     * schermata davanti, la cui snackbar nuova si chiude qui con DISMISS_EVENT_MANUAL): non
     * resta in [waitingNotice] per ore, lo tiene chi chiama e lo mostra alla riapertura.
     */
    fun onPause(): CharSequence? {
        flushPending()
        val left = waitingNotice
        waitingNotice = null
        active?.dismiss()
        active = null
        activeHasAction = false
        activeCase = null
        return left
    }
}
