package com.alwaysmu.app

/**
 * Riga SES del registro «Ultimi comandi» (Piano N° 7): cambio di stato della sessione dell'app seguita
 * (versione completa con accesso alle notifiche). Una riga per stato nuovo dello stesso pacchetto, anche
 * la prima osservazione; mai per STATE_ERROR, che ha la sua riga ERR per episodio (Piano N° 41) ma
 * diventa l'ultimo stato visto. Solo pacchetto e numero dello stato, mai titoli o messaggi. Pura e testata.
 */
class SessionStateLog {
    private var lastPkg: String? = null
    private var lastState: Int? = null

    /** Valore della riga SES da scrivere, o null (stesso stato, pacchetto vuoto, stato non valido, ERROR). */
    fun change(pkg: String?, state: Int): Long? {
        if (pkg.isNullOrBlank() || state < 0) return null
        if (pkg == lastPkg && state == lastState) return null
        lastPkg = pkg
        lastState = state
        return if (state == PlaybackPhases.STATE_ERROR) null else state.toLong()
    }
}
