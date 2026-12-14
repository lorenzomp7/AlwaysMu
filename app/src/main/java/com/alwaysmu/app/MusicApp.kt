package com.alwaysmu.app

import android.content.pm.PackageManager

/**
 * Un'app che AlwaysMu può avviare. [packages] contiene i nomi di pacchetto possibili
 * (alcune app hanno varianti); viene usato il primo installato.
 */
data class MusicApp(val label: String, val packages: List<String>) {

    /**
     * Nome di pacchetto installato, o null se l'app non è sul telefono. La
     * voce «App musicale predefinita del telefono» ([isDefaultChoice]) non è un
     * pacchetto: qui vale sempre null, la risoluzione fresca a ogni
     * tentativo la fa [DefaultMusicAppPolicy] via `MusicController`.
     */
    fun installedPackage(pm: PackageManager): String? =
        if (isDefaultChoice) null
        else packages.firstOrNull { pm.getLaunchIntentForPackage(it) != null }

    /** true per la voce «App musicale predefinita del telefono» (Piano N° 42, chiave speciale). */
    val isDefaultChoice: Boolean get() = key == DefaultMusicAppPolicy.KEY

    fun isInstalled(pm: PackageManager): Boolean = installedPackage(pm) != null

    /** Il pacchetto installato, o tutti quelli dell'app se non è installata. */
    fun installedOrAllPackages(pm: PackageManager): List<String> =
        installedPackage(pm)?.let { listOf(it) } ?: packages

    /** Chiave salvata nelle impostazioni. */
    val key: String get() = packages.first()

    companion object {
        val KNOWN: List<MusicApp> = listOf(
            MusicApp("Spotify", listOf("com.spotify.music")),
            MusicApp("Amazon Music", listOf("com.amazon.mp3")),
            MusicApp("Deezer", listOf("deezer.android.app")),
            MusicApp("Tidal", listOf("com.aspiro.tidal")),
            MusicApp("Apple Music", listOf("com.apple.android.music")),
            MusicApp("YouTube Music", listOf("com.google.android.apps.youtube.music")),
            MusicApp("SoundCloud", listOf("com.soundcloud.android")),
            MusicApp("Qobuz", listOf("com.qobuz.music")),
            MusicApp("Idagio", listOf("com.idagio.app")),
            MusicApp("Mixcloud", listOf("com.mixcloud.player")),
            MusicApp("Audiomack", listOf("com.audiomack")),
            MusicApp("Bandcamp", listOf("com.bandcamp.android")),
            MusicApp("Brave Browser", listOf("com.brave.browser")),
        )

        /**
         * Voce «App musicale predefinita del telefono» (Piano N° 42): scelta dell'utente
         * salvata con la chiave speciale [DefaultMusicAppPolicy.KEY], non
         * un pacchetto. L'etichetta qui è solo il ripiego interno: le
         * schermate mostrano quella di `strings.xml`, con l'app risolta
         * quando Android la conosce.
         */
        val DEFAULT = MusicApp(
            label = "App musicale predefinita del telefono",
            packages = listOf(DefaultMusicAppPolicy.KEY),
        )

        /** Vecchie chiavi (versione 1.0.1) → pacchetto. */
        private val LEGACY = mapOf(
            "SPOTIFY" to "com.spotify.music",
            "YOUTUBE_MUSIC" to "com.google.android.apps.youtube.music",
            "APPLE_MUSIC" to "com.apple.android.music",
            "DEEZER" to "deezer.android.app",
        )

        /**
         * Chiave salvata → chiave corrente: le vecchie chiavi della 1.0.1
         * diventano il pacchetto, la chiave speciale della predefinita
         * passa invariata (compatibilità delle preferenze salvate), il
         * resto è già un pacchetto.
         */
        fun normalizeKey(key: String?): String? =
            if (DefaultMusicAppPolicy.isDefaultKey(key)) key else LEGACY[key] ?: key

        fun findKnown(pkg: String): MusicApp? = KNOWN.firstOrNull { pkg in it.packages }

        /** Nome leggibile per un pacchetto (app note) oppure null. */
        fun labelFor(pkg: String): String? = findKnown(pkg)?.label
    }
}
