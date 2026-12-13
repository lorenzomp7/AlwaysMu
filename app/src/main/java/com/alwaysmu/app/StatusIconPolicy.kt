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
     * con al più un segnaposto %1$s, che vale qualsiasi testo). La nota in coda dopo « · »
     * (volume fisso) non conta.
     */
    fun isPlayingStatus(status: String, playingFormats: List<String>): Boolean {
        val text = status.substringBefore(NOTE_SEPARATOR).trim()
        return playingFormats.any { matchesFormat(text, it) }
    }

    /** [text] scritto con [format]: uguale, o stesso inizio e stessa fine attorno a %1$s. */
    fun matchesFormat(text: String, format: String): Boolean {
        val placeholder = "%1\$s"
        val at = format.indexOf(placeholder)
        if (at < 0) return text == format
        val before = format.substring(0, at)
        val after = format.substring(at + placeholder.length)
        return text.length > before.length + after.length &&
            text.startsWith(before) && text.endsWith(after)
    }
}
