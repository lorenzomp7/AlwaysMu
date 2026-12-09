package com.alwaysmu.app

/**
 * Usage dei player attivi (AudioManager.getActivePlaybackConfigurations, nessun permesso), solo
 * nella versione standard. Quell'elenco contiene anche i player in pausa o fermi: da soli gli usage
 * non dicono che qualcosa suona. Non bloccano mai l'avvio e non annullano un tentativo; servono ad
 * attribuire a media o giochi l'audio che suona davvero (flusso musica attivo). Unico effetto sulla
 * pausa: se un media o un gioco suona davvero mentre si conferma una pausa dell'utente, la conferma
 * si annulla (suona altro, non è una pausa da ricordare).
 */
object PlaybackUsagePolicy {
    // Copie di AudioAttributes.USAGE_* per mantenere la policy testabile sulla JVM.
    const val USAGE_MEDIA = 1
    const val USAGE_VOICE_COMMUNICATION = 2
    const val USAGE_ALARM = 4
    const val USAGE_GAME = 14

    /** true se tra i player attivi (anche in pausa) c'è un media o un gioco; mai nella completa. */
    fun hasMediaOrGameUsage(usages: Collection<Int>, standardFlavor: Boolean): Boolean =
        standardFlavor && usages.any { it == USAGE_MEDIA || it == USAGE_GAME }

    /** Audio di media o giochi che suona davvero: solo col flusso musica attivo (isMusicActive). */
    fun isMediaOrGameAudio(mediaOrGameUsage: Boolean, musicActive: Boolean): Boolean =
        mediaOrGameUsage && musicActive
}
