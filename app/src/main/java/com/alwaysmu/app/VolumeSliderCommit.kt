package com.alwaysmu.app

/**
 * Un salvataggio del volume scelto con lo slider «Volume musica» (Piani N° 60 e 62):
 * [before] è il volume salvato prima del primo passo del gesto (per «Annulla»), [chosen]
 * quello da salvare.
 */
data class VolumeCommit(val before: Int, val chosen: Int)

/**
 * Quando salvare il volume dello slider (Piano N° 62, guasto trovato nella revisione della PR #21).
 * Col tocco Android chiama onStartTrackingTouch, onProgressChanged e onStopTrackingTouch: si
 * salva a fine trascinamento, come prima. Con TalkBack («aumenta»/«diminuisci»), tastiera o
 * D-pad arriva solo onProgressChanged(fromUser = true): i passi ravvicinati sono un gesto
 * solo, salvato [STEP_COMMIT_DELAY_MS] dopo l'ultimo (l'attività riprogramma l'attesa quando
 * [onProgressChanged] dà true) o subito uscendo dalla schermata ([flush]). Un gesto = un
 * salvataggio, un riavvio del controllo e una snackbar «Volume al N% · Annulla», con «prima»
 * = il volume salvato prima del suo primo passo. Pura e testata; il volume salvato lo passa
 * chi chiama.
 */
class VolumeSliderCommit {

    /** Trascinamento in corso (tra onStartTrackingTouch e onStopTrackingTouch). */
    private var touching = false

    /** Volume salvato prima del primo passo del gesto in corso; null = nessun gesto. */
    private var gestureBefore: Int? = null

    /** true tra onStartTrackingTouch e onStopTrackingTouch: l'attività chiude un trascinamento rimasto aperto in onPause (Piano N° 62). */
    val touchInProgress: Boolean get() = touching

    /** Ultimo valore scelto da tastiera o TalkBack, ancora da salvare; null = niente in sospeso. */
    private var pendingChosen: Int? = null

    /**
     * Inizio del trascinamento. Un gesto da tastiera ancora in sospeso entra in questo: si
     * salva una volta sola a fine trascinamento, con il «prima» del suo primo passo.
     */
    fun onStartTouch(saved: Int) {
        touching = true
        if (gestureBefore == null) gestureBefore = saved
        pendingChosen = null
    }

    /** Fine del trascinamento: si salva subito [chosen]. */
    fun onStopTouch(chosen: Int, saved: Int): VolumeCommit {
        val commit = VolumeCommit(before = gestureBefore ?: saved, chosen = chosen)
        reset()
        return commit
    }

    /**
     * Cambio del valore dello slider. true = passo da tastiera, D-pad o TalkBack ([fromUser]
     * senza trascinamento in corso): l'attività riprogramma il salvataggio fra
     * [STEP_COMMIT_DELAY_MS]. false = niente da fare: passo del trascinamento (si salva alla
     * fine) o valore messo dal codice («Annulla», apertura della schermata).
     */
    fun onProgressChanged(progress: Int, fromUser: Boolean, saved: Int): Boolean {
        if (!fromUser || touching) return false
        if (gestureBefore == null) gestureBefore = saved
        pendingChosen = progress
        return true
    }

    /** Salvataggio del gesto da tastiera o TalkBack (attesa finita, onPause); null se non c'è niente in sospeso. */
    fun flush(): VolumeCommit? {
        val chosen = pendingChosen ?: return null
        val commit = VolumeCommit(before = gestureBefore ?: chosen, chosen = chosen)
        reset()
        return commit
    }

    /**
     * Gesto da tastiera o TalkBack scartato senza salvarlo: «Applica ora» salva da sé il valore
     * dello slider (Piano N° 29) e «Annulla» rimette il valore di prima. Un trascinamento in
     * corso non si tocca.
     */
    fun discardPending() {
        if (touching) return
        reset()
    }

    private fun reset() {
        touching = false
        gestureBefore = null
        pendingChosen = null
    }

    companion object {
        /**
         * Attesa dopo l'ultimo passo da tastiera o TalkBack prima del salvataggio (Piano N° 62).
         * TalkBack legge la nuova percentuale dopo ogni passo (circa un secondo), quindi il
         * passo seguente di solito arriva entro 2 s.
         */
        const val STEP_COMMIT_DELAY_MS = 2_000L
    }
}
