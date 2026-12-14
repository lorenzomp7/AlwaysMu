package com.alwaysmu.app

/**
 * Icona del riquadro di stato (Piano N° 55 e 67): fermo, attivo o spunta di musica in
 * riproduzione.
 */
enum class StatusIcon { STOPPED, ACTIVE, PLAYING }

/**
 * Icona sempre presente nel riquadro di stato in alto (Piano N° 55: «icona, «Attivo ·
 * Spotify in riproduzione», ultimo controllo e prossimo controllo») e spunta animata quando
 * lo stato passa a «in riproduzione» (Piano N° 67: «Tutto spento se Android ha le
 * animazioni disattivate»). Pura e testata.
 */
object StatusIconPolicy {

    /** Separatore della nota aggiunta in coda allo stato (volume fisso), come in Piano N° 61. */
    private const val NOTE_SEPARATOR = " · "

    /** Animazioni di sistema accese: la scala delle animazioni è maggiore di zero. */
    fun animationsOn(animatorDurationScale: Float): Boolean = animatorDurationScale > 0f

    /**
     * Icona: fermo a controllo spento; spunta se la musica è in riproduzione e le animazioni
     * di sistema sono accese; altrimenti attivo (con le animazioni spente nessuna spunta,
     * nemmeno ferma).
     */
    fun icon(enabled: Boolean, playing: Boolean, animationsOn: Boolean): StatusIcon = when {
        !enabled -> StatusIcon.STOPPED
        playing && animationsOn -> StatusIcon.PLAYING
        else -> StatusIcon.ACTIVE
    }

    /**
     * true se la spunta va animata adesso: lo stato è appena passato a «in riproduzione»
     * ([previousPlaying] false, non null = primo stato visto dopo l'apertura) con le
     * animazioni di sistema accese.
     */
    fun animateCheck(previousPlaying: Boolean?, playing: Boolean, animationsOn: Boolean): Boolean =
        previousPlaying == false && playing && animationsOn

    /**
     * true se lo stato generico persistito ([status], già senza orario) dice che la musica è
     * in riproduzione: coincide con uno dei testi di [playingFormats] (formati di strings.xml
     * con uno o più segnaposto %N$s, ognuno vale un testo non vuoto qualsiasi). La nota in coda dopo « · »
     * (volume fisso) non conta.
     */
    fun isPlayingStatus(status: String, playingFormats: List<String>): Boolean {
        val text = status.substringBefore(NOTE_SEPARATOR).trim()
        return playingFormats.any { matchesFormat(text, it) }
    }

    private val PLACEHOLDER = Regex("%\\d+\\$[sd]")

    /**
     * [text] scritto con [format]: uguale, o con gli stessi pezzi fissi nello stesso ordine
     * attorno a ogni segnaposto `%N$s`, che vale un testo non vuoto qualsiasi. Un `%%` nel
     * formato non è gestito (oggi nessun formato «in riproduzione» lo contiene).
     */
    fun matchesFormat(text: String, format: String): Boolean {
        val pieces = format.split(PLACEHOLDER)
        if (pieces.size == 1) return text == format
        val first = pieces.first()
        val last = pieces.last()
        if (!text.startsWith(first) || !text.endsWith(last)) return false
        // Ogni segnaposto copre almeno un carattere: si cerca il pezzo fisso seguente dopo di esso.
        var pos = first.length
        for (piece in pieces.subList(1, pieces.size - 1)) {
            val at = text.indexOf(piece, pos + 1)
            if (at < 0) return false
            pos = at + piece.length
        }
        return text.length - last.length >= pos + 1
    }
}
