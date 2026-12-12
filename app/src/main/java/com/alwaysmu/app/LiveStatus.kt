package com.alwaysmu.app

/**
 * Testo di stato in due versioni (fix QA Piano N° 41 e N° 27): [live] si mostra solo
 * nell'app, in memoria, e può contenere il testo libero sanificato di un'altra app
 * (messaggio d'errore della sessione, titolo Spotify); [persisted] è la versione
 * generica senza testo libero, l'unica che va in `prefs.lastStatus` e nella notifica
 * (visibile anche a schermo bloccato e salvata su disco). Senza testo libero le due
 * versioni coincidono.
 */
data class StatusText(val live: String, val persisted: String = live)

/**
 * Stato live solo in memoria: mai in preferenze, notifica, registro o log Android.
 * Lo pubblica il servizio da `setStatus` (prima di scrivere il generico in
 * `prefs.lastStatus`, così il listener di `KEY_STATUS` lo trova già), lo legge
 * `MainActivity` solo a controllo attivo; a servizio fermo o distrutto si azzera e
 * resta il generico persistito. L'azzeramento avvisa gli ascoltatori come gli altri
 * cambi, ma non è un nuovo stato da annunciare: `MainActivity` lo tratta come solo
 * refresh silenzioso (vedi [StatusAnnounce.shouldAnnounceLiveChange]). Processo
 * morto = stato live perso, come deve essere.
 * Senza dipendenze Android, testata sulla JVM.
 */
object LiveStatus {
    private val lock = Any()
    private var currentText: String? = null
    private val listeners = mutableSetOf<() -> Unit>()

    /** Stato live corrente, null se nessuno (o se coincide col generico persistito). */
    fun current(): String? = synchronized(lock) { currentText }

    /** Pubblica [text] (null lo azzera); avvisa gli ascoltatori solo se cambia davvero. */
    fun publish(text: String?) {
        val toNotify = synchronized(lock) {
            if (currentText == text) return
            currentText = text
            listeners.toList()
        }
        toNotify.forEach { it() }
    }

    fun clear() = publish(null)

    fun addListener(listener: () -> Unit) {
        synchronized(lock) { listeners += listener }
    }

    fun removeListener(listener: () -> Unit) {
        synchronized(lock) { listeners -= listener }
    }

    /**
     * Testo da mostrare nell'app: il live solo a controllo attivo ([enabled]), altrimenti
     * il generico [persisted] salvato (a controllo fermo il live è stantio o azzerato).
     */
    fun display(enabled: Boolean, persisted: String): String =
        if (enabled) current()?.takeIf { it.isNotBlank() } ?: persisted else persisted
}
