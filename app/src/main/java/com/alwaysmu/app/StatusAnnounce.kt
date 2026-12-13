package com.alwaysmu.app

/**
 * Testo di stato per lo schermo e per TalkBack (Piano N° 62): via il simbolo ●/○ iniziale e
 * gli orari [HH:mm:ss] ovunque, così un controllo che riscrive lo stesso stato con un orario
 * nuovo non cambia il testo e la regione live «polite» di statusText non lo riannuncia.
 * Senza dipendenze Android, testata sulla JVM. L'annuncio lo fa la regione live; qui restano
 * le regole pure ([cleaned], [heading], [shouldAnnounce], [shouldAnnounceLiveChange]) e
 * l'attesa [ENABLED_ANNOUNCE_DELAY_MS] per i cambi col dettaglio ancora vecchio.
 */
object StatusAnnounce {

    /**
     * Attesa prima di riscrivere lo stato a video dopo un cambio col dettaglio ancora vecchio
     * (cambio di `enabled`, live azzerato): se nel frattempo arriva lo stato nuovo si mostra
     * solo quello, e la regione live di statusText lo annuncia una volta sola (Piano N° 62).
     */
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
