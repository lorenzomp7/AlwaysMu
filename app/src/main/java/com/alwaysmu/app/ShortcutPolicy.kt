package com.alwaysmu.app

import java.security.MessageDigest

/**
 * Azioni delle scorciatoie dinamiche del launcher (Piano N° 64), in ordine di
 * [rank]: gli [id] sono stabili (li usa Android per riconoscere le scorciatoie
 * già pubblicate o salvate sulla schermata Home) e non vanno mai rinominati.
 */
enum class ShortcutAction(val id: String, val rank: Int) {
    AVVIA("avvia", 0),
    CONTROLLA_ORA("controlla_ora", 1),
    PAUSA_15("pausa_15", 2),
    FERMA("ferma", 3),
}

/** Effetto di una scorciatoia valida: cosa deve fare [ShortcutActivity]. */
enum class ShortcutEffect { START_SERVICE, CHECK_NOW, SNOOZE_15, STOP_SERVICE }

/** Esito della validazione di una scorciatoia (Piano N° 64). */
sealed interface ShortcutDecision {

    /** Token valido per l'azione: esegui [effect]. */
    data class Execute(val action: ShortcutAction, val effect: ShortcutEffect) : ShortcutDecision

    /** Azione sconosciuta o token mancante, corrotto o di un'altra azione: nessun effetto. */
    data object Reject : ShortcutDecision

    /**
     * Token valido ma niente da fare: «Pausa 15 min» con il servizio fermo.
     * Non deve accendere il servizio solo per metterlo in pausa.
     */
    data class NoOp(val action: ShortcutAction) : ShortcutDecision
}

/**
 * Scorciatoie dinamiche del launcher (Piano N° 64), logica pura testata sulla
 * JVM: le chiamate Android (ShortcutManager, intent, servizio) stanno in
 * [ShortcutPublisher] e [ShortcutActivity].
 *
 * Ogni azione ha un token segreto proprio (16 byte casuali, 32 caratteri
 * esadecimali minuscoli) generato dall'app e mai mostrato: viaggia solo
 * nell'intent della scorciatoia pubblicata e nel file di preferenze dedicato
 * escluso dal backup. La validazione è legata all'azione: il token di
 * «Avvia» non vale per «Ferma», e un token invalido non produce nessun
 * effetto, nessun toast e nessun log.
 */
object ShortcutPolicy {

    /** Byte casuali di ogni token; in esadecimale sono [TOKEN_HEX_LENGTH] caratteri. */
    const val TOKEN_BYTES = 16
    const val TOKEN_HEX_LENGTH = TOKEN_BYTES * 2

    /** Azione dall'[ShortcutAction.id] ricevuto, null se sconosciuta o mancante. */
    fun parse(id: String?): ShortcutAction? =
        ShortcutAction.entries.firstOrNull { it.id == id }

    /** Effetto di ogni azione, una volta validata. */
    fun effectOf(action: ShortcutAction): ShortcutEffect = when (action) {
        ShortcutAction.AVVIA -> ShortcutEffect.START_SERVICE
        ShortcutAction.CONTROLLA_ORA -> ShortcutEffect.CHECK_NOW
        ShortcutAction.PAUSA_15 -> ShortcutEffect.SNOOZE_15
        ShortcutAction.FERMA -> ShortcutEffect.STOP_SERVICE
    }

    /** true se [token] ha il formato rigido dei token: 32 caratteri esadecimali minuscoli. */
    fun isTokenFormat(token: String?): Boolean =
        token != null && token.length == TOKEN_HEX_LENGTH && token.all { it in '0'..'9' || it in 'a'..'f' }

    /** [bytes] in esadecimale minuscolo, due caratteri per byte. */
    fun encodeHex(bytes: ByteArray): String {
        val digits = "0123456789abcdef"
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(digits[v ushr 4]).append(digits[v and 0x0F])
        }
        return out.toString()
    }

    /**
     * Byte di un token esadecimale, null se il formato non è quello rigido
     * ([isTokenFormat]): maiuscole, lunghezza diversa o caratteri estranei
     * sono corrotti, non varianti accettabili.
     */
    fun decodeHex(token: String?): ByteArray? {
        if (!isTokenFormat(token)) return null
        val text = token!!
        return ByteArray(TOKEN_BYTES) { i ->
            ((hexValue(text[i * 2]) shl 4) or hexValue(text[i * 2 + 1])).toByte()
        }
    }

    private fun hexValue(c: Char): Int = if (c in '0'..'9') c - '0' else c - 'a' + 10

    /**
     * true se il token ricevuto è quello salvato per la stessa azione. Il
     * confronto è a tempo costante sui byte decodificati
     * ([MessageDigest.isEqual]); formato invalido da una parte o dall'altra
     * (token salvato corrotto compreso) vale false, senza eccezioni e senza
     * mai esporre i token.
     */
    fun isValid(provided: String?, stored: String?): Boolean {
        val providedBytes = decodeHex(provided) ?: return false
        val storedBytes = decodeHex(stored) ?: return false
        return MessageDigest.isEqual(providedBytes, storedBytes)
    }

    /**
     * Decisione completa prima di ogni effetto: si risolve l'azione, si
     * valida il token contro quello salvato *per quell'azione*
     * ([storedTokens]) e solo dopo si guarda lo stato. «Pausa 15 min» con il
     * servizio fermo ([enabled] false) è un [ShortcutDecision.NoOp]: la
     * pausa non deve accendere il servizio. Le altre azioni valgono anche da
     * fermo («Avvia» e «Controlla ora» lo accendono, «Ferma» lo lascia fermo),
     * e le guardie esistenti (chiamata, ore di silenzio, «chiedi alla
     * connessione») restano quelle del servizio: nessuna scorciatoia le salta.
     */
    fun decide(
        actionId: String?,
        providedToken: String?,
        storedTokens: Map<ShortcutAction, String?>,
        enabled: Boolean,
    ): ShortcutDecision {
        val action = parse(actionId) ?: return ShortcutDecision.Reject
        if (!isValid(providedToken, storedTokens[action])) return ShortcutDecision.Reject
        if (action == ShortcutAction.PAUSA_15 && !enabled) return ShortcutDecision.NoOp(action)
        return ShortcutDecision.Execute(action, effectOf(action))
    }

    /**
     * true se i token salvati vanno (ri)generati: ne manca uno, uno è
     * corrotto (formato invalido) o due azioni condividono lo stesso token
     * (il legame token-azione salterebbe). Con tutti e quattro presenti,
     * validi e distinti non si ruota niente: le scorciatoie già salvate
     * sulla schermata Home continuano a funzionare.
     */
    fun needsGeneration(storedTokens: Map<ShortcutAction, String?>): Boolean {
        val tokens = ShortcutAction.entries.map { storedTokens[it] }
        if (tokens.any { !isTokenFormat(it) }) return true
        return tokens.toSet().size != tokens.size
    }

    /**
     * Prime [maxCount] azioni in ordine di rank: alcuni launcher accettano
     * meno scorciatoie delle quattro pubblicate ([ShortcutPublisher] passa il
     * massimo di Android), e un massimo nullo o negativo non pubblica niente.
     */
    fun truncate(actions: List<ShortcutAction>, maxCount: Int): List<ShortcutAction> =
        actions.sortedBy { it.rank }.take(maxCount.coerceAtLeast(0))
}
