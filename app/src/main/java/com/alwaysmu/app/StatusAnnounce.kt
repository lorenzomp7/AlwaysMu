package com.alwaysmu.app

/**
 * Testo di stato da annunciare a TalkBack (Piano N° 62): via il simbolo ●/○ iniziale e
 * gli orari [HH:mm:ss] ovunque, così un controllo che riscrive lo stesso stato con un
 * orario nuovo non viene annunciato di nuovo. Senza dipendenze Android, testata sulla JVM.
 *
 * L'annuncio pieno parte solo da un nuovo stato (`KEY_STATUS`): al cambio di `enabled`
 * il dettaglio sotto «Attivo/Fermo» è ancora quello vecchio, annunciarlo darebbe prima
 * uno stato stantio e poi quello nuovo. Per le transizioni senza uno stato nuovo
 * («Ferma» da app o tile non ne scrive) resta [heading], annunciato dopo una breve
 * attesa se nel frattempo non arriva uno stato che lo sostituisca.
 */
object StatusAnnounce {

    /** Attesa prima di annunciare il solo [heading] di una transizione `enabled` senza stato nuovo. */
    const val ENABLED_ANNOUNCE_DELAY_MS = 700L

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

    /** Solo la prima riga pulita («Attivo»/«Fermo»), senza il dettaglio che può essere stantio. */
    fun heading(text: String): String = cleaned(text).substringBefore('\n')

    /**
     * true se un nuovo stato va annunciato: testo pulito diverso dall'ultimo mostrato,
     * oppure conferma di una transizione `enabled` in attesa (anche se il dettaglio
     * pulito coincide con quello già a video, la transizione va detta una volta sola).
     */
    fun shouldAnnounce(cleaned: String, lastShown: String?, transitionPending: Boolean): Boolean =
        transitionPending || cleaned != lastShown
}
