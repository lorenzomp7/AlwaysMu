package com.alwaysmu.app

/** Tasti multimediali (copie di `KeyEvent.KEYCODE_MEDIA_*`, nessun import android.*). */
object MediaKeys {
    const val PLAY = 126
    const val PLAY_PAUSE = 85
    const val PAUSE = 127
    /** Distanza tra DOWN e UP (come Bluetooth Volume Manager): una pressione breve, non lunga. */
    const val UP_DELAY_MS = 50L

    /** PLAY → 126 (mai 85), PLAY_PAUSE → 85, LAUNCH, RESUME, SEARCH (ricerca vuota) e URL (pagina scelta) → nessun tasto. */
    fun keyFor(cmd: StartCommand): Int? = when (cmd) {
        StartCommand.PLAY -> PLAY
        StartCommand.PLAY_PAUSE -> PLAY_PAUSE
        StartCommand.LAUNCH, StartCommand.RESUME, StartCommand.SEARCH, StartCommand.URL -> null
    }
}

/** Ricevitore MEDIA_BUTTON dichiarato da un'app, senza API Android. */
data class ReceiverCandidate(val pkg: String, val className: String, val exported: Boolean, val permission: String?)

/** Scelta del ricevitore a cui inviare il tasto all'app (Piano N° 35, logica pura). */
object ReceiverPicker {
    /**
     * Primo ricevitore dell'app [pkg] esportato e senza permesso richiesto; null se nessuno
     * (Tidal: ricevitore non esportato; Apple Music: nessun ricevitore).
     */
    fun pick(receivers: List<ReceiverCandidate>, pkg: String): ReceiverCandidate? =
        receivers.firstOrNull { it.pkg == pkg && it.exported && it.permission.isNullOrEmpty() }
}
