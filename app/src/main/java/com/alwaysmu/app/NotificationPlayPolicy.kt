package com.alwaysmu.app

import java.text.Normalizer
import java.util.Locale

/**
 * Un pulsante di una notifica, ridotto ai soli dati che servono a decidere se è un Play
 * sicuro (Piano N° 12): titolo del pulsante, nome della risorsa icona, presenza del
 * PendingIntent, se il PendingIntent è stato creato dalla stessa app e se il pulsante
 * chiede un testo (RemoteInput). Mai titolo o testo della notifica stessa.
 */
data class NotificationActionCandidate(
    val title: String?,
    val iconName: String?,
    val hasIntent: Boolean,
    val creatorMatches: Boolean,
    val hasRemoteInput: Boolean,
)

/** Una notifica ridotta a pacchetto, «è multimediale» e pulsanti ([NotificationActionCandidate]). */
data class NotificationCandidate(
    val pkg: String,
    val isMedia: Boolean,
    val actions: List<NotificationActionCandidate>,
)

/**
 * Play dalla notifica (Piano N° 12, solo versione completa), logica pura e fail-closed: si
 * preme solo se, tra le notifiche dell'app scelta con MediaStyle o con pulsanti, c'è
 * esattamente un pulsante Play riconosciuto senza ambiguità e nessun pulsante Pause
 * riconosciuto (se c'è Pause la musica sta già suonando o il pulsante è un interruttore:
 * non si tocca nulla).
 *
 * «Titolo o icona»: il titolo è Play se corrisponde esattamente (dopo normalizzazione) a una
 * parola Play nota; un titolo non riconosciuto (altra lingua) vale Play solo con l'icona Play
 * e nessuna parola vietata ([FORBIDDEN_TITLE_TOKENS]). «Play next», «Replay», «Google Play»,
 * «Play playlist» e «Play/Pause» non valgono mai. Titolo vuoto: basta l'icona Play.
 */
object NotificationPlayPolicy {

    private const val MAX_TITLE_CHARS = 64
    private const val MAX_ICON_CHARS = 128

    /** Titoli Play esatti, già normalizzati (minuscolo, senza accenti). */
    private val PLAY_TITLES = setOf(
        "play", "resume", "riproduci", "riprendi", "avvia riproduzione",
        "reproducir", "reanudar", "lecture", "reprendre",
        "wiedergabe", "abspielen", "fortsetzen",
        "reproduzir", "retomar", "afspelen", "hervatten", "▶",
    )

    /** Titoli Pause esatti, già normalizzati: uno solo blocca tutto. */
    private val PAUSE_TITLES = setOf(
        "pause", "pausa", "pausar", "mettre en pause", "pauzeren", "⏸",
    )

    /**
     * Parole nel nome dell'icona che la rendono «non Play»: se una compare, l'icona
     * non conferma un titolo Play e non basta da sola con titolo vuoto.
     */
    private val FORBIDDEN_ICON_TOKENS = setOf(
        "pause", "next", "prev", "previous", "skip", "stop", "replay",
        "shuffle", "repeat", "like", "dislike", "add", "close", "cancel",
        "download", "share", "favorite", "heart",
    )

    /** Parole vietate in un titolo non riconosciuto: quelle delle icone più parole di altre azioni. */
    private val FORBIDDEN_TITLE_TOKENS = FORBIDDEN_ICON_TOKENS + setOf(
        "all", "tutto", "tutti", "playlist", "google", "successivo", "precedente", "casuale", "ripeti",
        "casualmente", "radio", "mix", "inizio", "episodio", "ascolta",
    )

    /**
     * Indici (notifica, pulsante) dell'unico Play sicuro per [pkg], o null se non c'è
     * o è ambiguo. Due livelli sulle notifiche di [pkg] esatto: se ce n'è almeno una
     * multimediale valgono solo le multimediali; le notifiche con soli pulsanti valgono solo
     * se di multimediali non ce ne sono (e lì un titolo non riconosciuto non basta: solo
     * titolo Play esatto o titolo vuoto con icona Play). Un Pause riconosciuto in una
     * qualsiasi notifica con pulsanti dell'app, anche senza PendingIntent o di un altro
     * creatore, blocca tutto. Un candidato deve avere PendingIntent creato da [pkg]
     * stessa e nessun RemoteInput.
     */
    fun pickActionIndex(notifications: List<NotificationCandidate>, pkg: String): Pair<Int, Int>? {
        val mine = notifications.withIndex().filter { it.value.pkg == pkg }
        if (mine.any { entry -> entry.value.actions.any(::isPause) }) return null
        val mediaLevel = mine.any { it.value.isMedia }
        var found: Pair<Int, Int>? = null
        for ((notificationIndex, notification) in mine) {
            if (notification.isMedia != mediaLevel) continue
            for ((actionIndex, action) in notification.actions.withIndex()) {
                if (!action.hasIntent || !action.creatorMatches || action.hasRemoteInput) continue
                if (!isPlay(action, allowOtherTitle = mediaLevel)) continue
                if (found != null) return null
                found = notificationIndex to actionIndex
            }
        }
        return found
    }

    /** Pause riconosciuta: titolo Pause esatto o icona con la parola «pause». */
    private fun isPause(action: NotificationActionCandidate): Boolean =
        titleKind(action.title) == TitleKind.PAUSE || "pause" in iconTokens(action.iconName)

    /**
     * Play riconosciuto: titolo Play esatto con icona Play o ignota, oppure titolo
     * vuoto con icona Play, oppure titolo non riconosciuto con icona Play e senza parole
     * vietate. Titolo Play con icona non Play (parola vietata) respinto.
     */
    private fun isPlay(action: NotificationActionCandidate, allowOtherTitle: Boolean): Boolean {
        val icon = iconKind(action.iconName)
        return when (titleKind(action.title)) {
            TitleKind.PLAY -> icon != IconKind.NON_PLAY
            TitleKind.EMPTY -> icon == IconKind.PLAY
            TitleKind.OTHER -> allowOtherTitle && icon == IconKind.PLAY &&
                titleTokens(action.title)?.none { it in FORBIDDEN_TITLE_TOKENS } == true
            TitleKind.PAUSE -> false
        }
    }

    private enum class TitleKind { EMPTY, PLAY, PAUSE, OTHER }

    private fun titleKind(title: String?): TitleKind {
        val normalized = normalizeTitle(title) ?: return TitleKind.OTHER
        return when {
            normalized.isEmpty() -> TitleKind.EMPTY
            normalized in PLAY_TITLES -> TitleKind.PLAY
            normalized in PAUSE_TITLES -> TitleKind.PAUSE
            else -> TitleKind.OTHER
        }
    }

    private enum class IconKind { PLAY, NON_PLAY, UNKNOWN }

    private fun iconKind(iconName: String?): IconKind {
        val tokens = iconTokens(iconName)
        return when {
            tokens.any { it in FORBIDDEN_ICON_TOKENS } -> IconKind.NON_PLAY
            "play" in tokens -> IconKind.PLAY
            else -> IconKind.UNKNOWN
        }
    }

    /** Parole del titolo (lettere Unicode e cifre), minuscole e senza accenti; null oltre il tetto. */
    private fun titleTokens(title: String?): Set<String>? {
        val normalized = normalizeTitle(title) ?: return null
        return normalized.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()
    }

    /** Parole del nome icona separate da caratteri non alfanumerici; oltre il tetto, ignota. */
    private fun iconTokens(iconName: String?): Set<String> {
        if (iconName == null || iconName.length > MAX_ICON_CHARS) return emptySet()
        return iconName.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .toSet()
    }

    /**
     * Titolo normalizzato per il confronto esatto: spazi compattati e tagliati,
     * minuscolo [Locale.ROOT], accenti tolti (NFD senza segni Mn, così anche il
     * selettore di variazione dopo ▶/⏸ sparisce). Oltre [MAX_TITLE_CHARS] caratteri
     * è «altro» (null): non è Play né Pause e non è un titolo vuoto.
     */
    private fun normalizeTitle(title: String?): String? {
        if (title == null) return ""
        if (title.length > MAX_TITLE_CHARS) return null
        val collapsed = title.replace(Regex("[\\s\\u00A0]+"), " ").trim().lowercase(Locale.ROOT)
        if (collapsed.isEmpty()) return ""
        val decomposed = Normalizer.normalize(collapsed, Normalizer.Form.NFD)
        return decomposed.filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
    }
}
