package com.alwaysmu.app

/**
 * Azione rinviata di una snackbar (Piano N° 60, [SnackbarPolicy.commitsOnDismiss]): si compie
 * una volta sola quando la snackbar si chiude senza «Annulla», o prima se serve ([flush]:
 * avviso successivo, uscita dalla schermata). Ogni snackbar ha il suo [token]: «Annulla» o la
 * chiusura di una snackbar vecchia, ancora in uscita, non tocca l'azione di quella nuova.
 * Pura e testata.
 */
class PendingCommit {

    private var token: Long? = null
    private var action: (() -> Unit)? = null

    /** true se c'è un'azione armata, non ancora compiuta né annullata. */
    val isArmed: Boolean get() = action != null

    /** Arma [action] per la snackbar [token]; un'azione ancora armata si compie prima. */
    fun arm(token: Long, action: () -> Unit) {
        flush()
        this.token = token
        this.action = action
    }

    /** Compie l'azione armata, se c'è, e la dimentica prima di eseguirla: mai due volte. */
    fun flush(): Boolean {
        val pending = action ?: return false
        action = null
        token = null
        pending()
        return true
    }

    /** «Annulla» della snackbar [token]: toglie l'azione solo se è ancora la sua; true se tolta. */
    fun cancel(token: Long): Boolean {
        if (action == null || this.token != token) return false
        action = null
        this.token = null
        return true
    }

    /**
     * Chiusura della snackbar [token]: per «Annulla» ([byAction]) l'azione si toglie, altrimenti
     * si compie; in entrambi i casi solo se è ancora quella di questa snackbar.
     */
    fun onDismissed(token: Long, byAction: Boolean) {
        if (this.token != token) return
        if (byAction) cancel(token) else flush()
    }
}
