package com.alwaysmu.app

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Esiti dei tentativi di avvio per l'interfaccia (Piano N° 60 e 67), solo in memoria.
 * Il servizio chiama [onFailure] quando un tentativo con comandi finisce senza musica e
 * [onSuccess] quando la musica parte dopo un tentativo; l'interfaccia confronta i contatori con
 * quelli visti in onResume ([isNew]) per mostrare «%1$s non risponde · Riprova» o la conferma.
 * Gli ascoltatori sono chiamati sul thread di chi scrive: l'interfaccia deve passare al main thread.
 */
object AttemptNotice {

    /** Istantanea atomica dell'ultimo fallimento: contatore e nome dell'app insieme. */
    data class Failure(val seq: Long, val appLabel: String?)

    /** Pubblicata in un solo campo: chi legge vede sempre seq e nome dello stesso fallimento. */
    @Volatile
    var failure: Failure = Failure(0L, null)
        private set

    val failureSeq: Long get() = failure.seq

    /** Nome dell'app del fallimento più recente (mai il nome di un dispositivo). */
    val failureAppLabel: String? get() = failure.appLabel

    @Volatile
    var successSeq: Long = 0L
        private set

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun onFailure(appLabel: String) {
        synchronized(this) { failure = Failure(failure.seq + 1, appLabel) }
        notifyListeners()
    }

    fun onSuccess() {
        synchronized(this) { successSeq += 1 }
        notifyListeners()
    }

    fun addListener(l: () -> Unit) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: () -> Unit) {
        listeners.remove(l)
    }

    /**
     * Il tentativo finito va segnalato all'interfaccia solo se AlwaysMu ha inviato almeno un
     * comando ([commanded]) e l'esito è chiaro: musica partita o nessuna musica. Caricamento e
     * annullamento non si segnalano; una ripartenza da sola nemmeno.
     */
    fun reports(result: AttemptResult, commanded: Boolean): Boolean =
        commanded && (result == AttemptResult.NO_MUSIC || result == AttemptResult.PLAYING)

    /**
     * «%1$s non risponde · Riprova» solo per un fallimento vero: nessuna musica dopo almeno un
     * comando ([reports]) e non un fallimento senza rete ([offline], Piano N° 26,
     * [NetworkPolicy.isOfflineFailure]): lì lo stato dice già «Nessuna rete: riprendo quando
     * torna» e «Riprova» non servirebbe.
     */
    fun reportsFailure(result: AttemptResult, commanded: Boolean, offline: Boolean): Boolean =
        result == AttemptResult.NO_MUSIC && reports(result, commanded) && !offline

    /**
     * Nome da mostrare in «%1$s non risponde»: quello dell'app risolta davvero (per la
     * predefinita il nome dell'app predefinita); null se vuoto o se è il segnaposto
     * [DefaultMusicAppPolicy.KEY], che non va mai mostrato.
     */
    fun failureLabel(label: String): String? =
        label.trim().takeIf { it.isNotEmpty() && !DefaultMusicAppPolicy.isDefaultKey(it) }

    /** Vero se [seq] è successivo all'ultimo visto dall'interfaccia. */
    fun isNew(seq: Long, lastSeen: Long): Boolean = seq > lastSeen

    private fun notifyListeners() {
        notifyEach(listeners)
    }
}
