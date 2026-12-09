package com.alwaysmu.app

/**
 * Un evento della sessione scelta (versione completa) anticipa il controllo periodico solo fuori
 * da tentativi e stop, e solo per ERROR o per il cambio della sessione o dell'app seguita. STOPPED,
 * NONE, PAUSED (anche una pausa scartata dal rilevatore) e PLAYING seguono l'intervallo scelto:
 * altrimenti la musica ripartirebbe all'istante.
 */
object SessionCheckPolicy {
    fun shouldCheckImmediately(
        serviceEnabled: Boolean,
        destroyed: Boolean,
        attemptInProgress: Boolean,
        state: Int,
        sessionChanged: Boolean,
    ): Boolean = serviceEnabled && !destroyed && !attemptInProgress &&
        (state == PauseDetector.STATE_ERROR || sessionChanged)
}
