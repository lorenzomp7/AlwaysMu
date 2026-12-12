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
 * Play dalla notifica multimediale (Piano N° 12, solo versione completa con opt-in per
 * app), logica pura e fail-closed: si preme solo se, tra le notifiche multimediali
 * dell'app scelta, c'è esattamente un pulsante Play riconosciuto senza ambiguità e
 * nessun pulsante Pause riconosciuto (se c'è Pause la musica sta già suonando o il
 * pulsante è un interruttore: non si tocca nulla).
 *
 * Il titolo deve corrispondere esattamente (dopo normalizzazione) a una parola Play
 * nota: «Play next», «Replay», «Google Play», «Play playlist» e «Play/Pause» non
 * valgono. L'icona aiuta solo se il titolo è vuoto o conferma un titolo Play: un
 * titolo non vuoto che non è Play non diventa mai un candidato per l'icona.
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

    /**
     * Indici (notifica, pulsante) dell'unico Play sicuro per [pkg], o null se non c'è
     * o è ambiguo. Contano solo le notifiche multimediali di [pkg] esatto; un Pause
     * riconosciuto in una qualsiasi di loro (anche senza PendingIntent o di un altro
     * creatore) blocca tutto. Un candidato deve avere PendingIntent creato da [pkg]
     * stessa e nessun RemoteInput.
     */
    fun pickActionIndex(notifications: List<NotificationCandidate>, pkg: String): Pair<Int, Int>? {
        var found: Pair<Int, Int>? = null
        for ((notificationIndex, notification) in notifications.withIndex()) {
            if (notification.pkg != pkg || !notification.isMedia) continue
            for ((actionIndex, action) in notification.actions.withIndex()) {
                if (isPause(action)) return null
                if (!action.hasIntent || !action.creatorMatches || action.hasRemoteInput) continue
                if (!isPlay(action)) continue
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
     * vuoto con icona Play. Titolo Play con icona non Play (parola vietata) respinto;
     * titolo non vuoto e non Play mai candidato, qualunque sia l'icona.
     */
    private fun isPlay(action: NotificationActionCandidate): Boolean {
        val icon = iconKind(action.iconName)
        return when (titleKind(action.title)) {
            TitleKind.PLAY -> icon != IconKind.NON_PLAY
            TitleKind.EMPTY -> icon == IconKind.PLAY
            TitleKind.PAUSE, TitleKind.OTHER -> false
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
