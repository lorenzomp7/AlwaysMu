package com.alwaysmu.app

/**
 * Sorveglianza del volume nella finestra di 4 s (Piano N° 11), come la vede [VolumeGuardRunner]
 * (Piano N° 69, passo 4): la implementa [VolumeGuardWatcher] con i collegamenti Android; nei
 * test è un finto.
 */
interface VolumeObserver {
    /**
     * Avvia la sorveglianza fino a [endsAtMs] (elapsedRealtime): [onExact] riceve (prima, dopo)
     * degli eventi esatti, [onReading] una rilettura da fare (true per l'ultima). false se
     * l'observer non si è potuto registrare.
     */
    fun start(endsAtMs: Long, onExact: (Int, Int) -> Unit, onReading: (Boolean) -> Unit): Boolean

    /** Toglie observer, ricevitore e riletture. */
    fun stop()
}
