package com.alwaysmu.app

import android.os.SystemClock

/**
 * Riferimento della pausa per la diagnostica del brano (Piano N° 22), solo in memoria: letto
 * alla connessione e a inizio tentativo, prima che la musica riparta; consumato dall'osservazione.
 * Solo completa con accesso alle notifiche; la scelta del brano è in [TrackCheck.chooseBaseline].
 */
class TrackReferenceStore {
    var eligible = false
        private set
    var baseline: TrackBaseline? = null
        private set
    var startedAtMs = 0L
        private set

    /** Pacchetto per cui il riferimento è stato letto. */
    var pkg: String? = null
        private set

    /** Generazione diagnostica del riferimento (distinta da quella dei tentativi). */
    var generation = 0
        private set

    /** L'app scelta era ferma al momento della lettura (né sessione in riproduzione né musica locale). */
    var pausedAtCapture = false
        private set

    fun capture(music: MusicController, pkg: String?, diagGeneration: Int) {
        generation = diagGeneration
        this.pkg = pkg
        if (BuildConfig.HAS_MEDIA_LISTENER) music.trackDiagGeneration = diagGeneration
        eligible = pkg != null && BuildConfig.HAS_MEDIA_LISTENER && music.hasNotificationAccess()
        startedAtMs = SystemClock.elapsedRealtime()
        baseline = pkg?.takeIf { eligible }?.let { music.trackBaseline(it, music.trackSnapshot(it), diagGeneration) }
        pausedAtCapture = pkg != null && eligible && !music.isLocalMusicActive() && !music.isSessionPlaying(pkg)
    }

    fun clear() {
        eligible = false
        baseline = null
        startedAtMs = 0L
        pkg = null
        pausedAtCapture = false
    }
}
