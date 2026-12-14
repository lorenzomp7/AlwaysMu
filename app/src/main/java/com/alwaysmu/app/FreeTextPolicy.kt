package com.alwaysmu.app

/**
 * Testo libero che arriva da un'altra app (messaggio d'errore della sessione scelta, titolo
 * dal broadcast Spotify) e finisce solo nello stato live in memoria ([LiveStatus]):
 * sanificato e troncato prima di mostrarlo, mai nel generico persistito
 * (`prefs.lastStatus`), mai nella notifica, mai in log Android. Nel registro «Ultimi comandi»
 * (copiabile e condivisibile) solo codici chiusi, con l'unica eccezione del titolo Spotify
 * (Piano N° 27, scelta di Lorenzo): riga NAME di al massimo 40 caratteri, come il nome del
 * dispositivo ([SpotifyBroadcastPolicy.logTitle]). Pura e testata.
 */
object FreeTextPolicy {
    /** Tetto per il messaggio d'errore della sessione (Piano N° 41). */
    const val MAX_ERROR_MESSAGE_CHARS = 120

    /** Tetto per il titolo dal broadcast Spotify (Piano N° 27). */
    const val MAX_TRACK_TITLE_CHARS = 80

    /**
     * Tetto di scansione dell'ingresso, in punti di codice: un broadcast o una sessione
     * ostile non deve far scorrere (e allocare) un testo enorme per uno stato di al
     * massimo [MAX_ERROR_MESSAGE_CHARS] caratteri. Oltre il tetto il resto si ignora e
     * il risultato, se c'è, porta «…» perché è incompleto.
     */
    const val MAX_INPUT_CODE_POINTS = 4096

    /**
     * [raw] ripulito per lo stato su una riga: via caratteri di controllo, zero-width,
     * controlli bidi, caratteri tag e selettori di variazione (testo invisibile che non
     * deve nascondere o ribaltare il resto dello stato), spazi compattati, al massimo
     * [maxChars] caratteri (punti di codice, mai una coppia surrogata spezzata) con «…»
     * finale se troncato. Si scandiscono al massimo [MAX_INPUT_CODE_POINTS] punti di
     * codice e ci si ferma appena il tetto è superato. null se non resta nulla.
     */
    fun sanitize(raw: CharSequence?, maxChars: Int): String? {
        if (raw == null || maxChars <= 0) return null
        val cleaned = StringBuilder()
        var visible = 0
        var pendingSpace = false
        var truncated = false
        var scanned = 0
        var i = 0
        while (i < raw.length && scanned < MAX_INPUT_CODE_POINTS) {
            val cp = Character.codePointAt(raw, i)
            i += Character.charCount(cp)
            scanned++
            when {
                Character.isWhitespace(cp) || cp == 0x00A0 -> pendingSpace = cleaned.isNotEmpty()
                isHidden(cp) -> Unit
                else -> {
                    if (pendingSpace) {
                        cleaned.append(' ')
                        visible++
                    }
                    pendingSpace = false
                    cleaned.appendCodePoint(cp)
                    visible++
                    if (visible > maxChars) {
                        truncated = true
                        break
                    }
                }
            }
        }
        if (cleaned.isEmpty()) return null
        // Ingresso più lungo del tetto di scansione: quel che segue non si è guardato,
        // quindi il testo è incompleto anche se sta sotto [maxChars].
        if (!truncated && i < raw.length) truncated = true
        val text = cleaned.toString()
        if (!truncated) return text
        val keep = (maxChars - 1).coerceAtLeast(0)
        val end = if (visible <= keep) text.length else text.offsetByCodePoints(0, keep)
        return text.substring(0, end).trimEnd() + "…"
    }

    /**
     * Controlli C0/C1, DEL, zero-width, marchi e override bidi, BOM, trattino morbido,
     * marchio arabo, separatore vocalico mongolo, word joiner e operatori invisibili,
     * formati deprecati, annotazioni interlineari, selettori di variazione e caratteri
     * tag (U+E0000–U+E007F: testo invisibile, anche nelle bandiere di suddivisione).
     */
    private fun isHidden(cp: Int): Boolean =
        cp < 0x20 || cp in 0x7F..0x9F || cp == 0x00AD || cp == 0x061C || cp == 0x180E ||
            cp in 0x200B..0x200F || cp in 0x202A..0x202E || cp in 0x2060..0x2064 ||
            cp in 0x2066..0x2069 || cp in 0x206A..0x206F || cp in 0xFE00..0xFE0F ||
            cp == 0xFEFF || cp in 0xFFF9..0xFFFB || cp in 0xE0000..0xE007F ||
            cp in 0xE0100..0xE01EF
}
