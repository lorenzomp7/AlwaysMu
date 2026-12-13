package com.alwaysmu.app

/**
 * Testo di stato da annunciare a TalkBack (Piano N° 62): via il simbolo ●/○ iniziale e
 * gli orari [HH:mm:ss] ovunque, così un controllo che riscrive lo stesso stato con un
 * orario nuovo non viene annunciato di nuovo. Senza dipendenze Android, testata sulla JVM.
 *
 * L'annuncio pieno parte da un nuovo stato (`KEY_STATUS`) o dal listener live con un
 * live nuovo presente (sotto): al cambio di `enabled`
 * il dettaglio sotto «Attivo/Fermo» è ancora quello vecchio, annunciarlo darebbe prima
 * uno stato stantio e poi quello nuovo. Per le transizioni senza uno stato nuovo
 * («Ferma» da app o tile non ne scrive) resta [heading], annunciato dopo una breve
 * attesa se nel frattempo non arriva uno stato che lo sostituisca.
 *
 * Stessa regola per lo stato live in memoria (Piano N° 41 e N° 27): il listener
 * annuncia solo se il live nuovo c'è ([shouldAnnounceLiveChange]); quando il live
 * si azzera (stato generico, «Ferma», onCreate/onDestroy del servizio) il generico
 * fresco non è ancora in `KEY_STATUS` o non arriverà affatto, quindi solo refresh
 * silenzioso, senza cancellare l'«Attivo/Fermo» in attesa: annuncerà `KEY_STATUS`
 * col generico fresco, o l'heading ritardato se nessuno stato nuovo arriva.
 */
object StatusAnnounce {

    /** Attesa prima di annunciare il solo [heading] di una transizione `enabled` senza stato nuovo. */
    const val ENABLED_ANNOUNCE_DELAY_MS = 700L

    /** Finestra in cui un cambio di `enabled` si attribuisce al tocco di Avvia/Ferma. */
    const val TOGGLE_ENABLED_WINDOW_MS = 5_000L

    /**
     * true se a un cambio di `enabled` va programmato l'«Attivo/Fermo» ritardato. No se il
     * cambio segue il tocco di Avvia/Ferma in questa schermata ([toggleAtMs], elapsedRealtime
     * del tocco) entro [TOGGLE_ENABLED_WINDOW_MS]: TalkBack legge già lo stato nuovo del
     * pulsante (stateDescription) e la snackbar di Ferma, sarebbe un doppio annuncio. Senza
     * tocco ([toggleAtMs] null), con un tocco più vecchio (avvio negato, cambio arrivato da
     * notifica o tile) o con un istante nel futuro (orologio incoerente) si annuncia.
     */
    fun announceAfterEnabledChange(toggleAtMs: Long?, nowMs: Long): Boolean {
        if (toggleAtMs == null) return true
        val elapsed = nowMs - toggleAtMs
        return elapsed !in 0L..TOGGLE_ENABLED_WINDOW_MS
    }

    private val TIMESTAMP = Regex("""\[\d{2}:\d{2}:\d{2}]""")
    private val LEADING_MARK = Regex("""^[●○]\s*""")
    private val SPACES = Regex("""[ \t]{2,}""")
    private val SPACE_BEFORE_NEWLINE = Regex("""[ \t]+\n""")
    private val SPACE_AFTER_NEWLINE = Regex("""\n[ \t]+""")

    /** [text] senza simbolo iniziale e senza orari [HH:mm:ss], spazi ripuliti. */
    fun cleaned(text: String): String = text
        .trimStart()
        .replaceFirst(LEADING_MARK, "")
        .replace(TIMESTAMP, "")
        .replace(SPACES, " ")
        .replace(SPACE_BEFORE_NEWLINE, "\n")
        .replace(SPACE_AFTER_NEWLINE, "\n")
        .trim()

    /** Separatore tra «Attivo/Fermo» e dettaglio in status_running/status_stopped (Piano N° 61). */
    const val SEPARATOR = " · "

    /**
     * Solo «Attivo»/«Fermo», senza il dettaglio che può essere stantio: lo stato è su una
     * riga («Attivo · Spotify in riproduzione», Piano N° 61) e si taglia al primo
     * [SEPARATOR], che nelle stringhe segue sempre il titolo. Senza separatore resta
     * tutto il testo pulito.
     */
    fun heading(text: String): String = cleaned(text).substringBefore(SEPARATOR)

    /**
     * true se un nuovo stato va annunciato: testo pulito diverso dall'ultimo mostrato,
     * oppure conferma di una transizione `enabled` in attesa (anche se il dettaglio
     * pulito coincide con quello già a video, la transizione va detta una volta sola).
     */
    fun shouldAnnounce(cleaned: String, lastShown: String?, transitionPending: Boolean): Boolean =
        transitionPending || cleaned != lastShown

    /**
     * true se un cambio dello stato live va annunciato (e può cancellare
     * l'«Attivo/Fermo» in attesa): solo con un live nuovo presente. A live azzerato
     * ([live] null) il dettaglio a video è il generico precedente, stantio:
     * annunciarlo darebbe «Fermo: … Musica in riproduzione» e un doppio annuncio
     * quando subito dopo arriva il generico fresco da `KEY_STATUS`.
     */
    fun shouldAnnounceLiveChange(live: String?): Boolean = live != null
}
