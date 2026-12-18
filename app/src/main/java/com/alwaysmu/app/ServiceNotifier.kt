package com.alwaysmu.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cosa il servizio mette a disposizione di [ServiceNotifier] (Piano N° 69, passo 6.5): controllo
 * acceso, stato persistito, nota del volume fisso e invio della notifica di stato. Nei test è
 * un finto.
 */
interface ServiceNotifierHost {
    /** `prefs.enabled`. */
    val serviceEnabled: Boolean

    /** `prefs.lastStatus`. */
    var lastStatus: String

    /** `::music.isInitialized && music.isVolumeFixed()`. */
    fun isVolumeFixed(): Boolean

    /** `getString(R.string.status_volume_fixed)`. */
    fun volumeFixedText(): String

    /** `getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(line))`. */
    fun notifyStatus(line: String)
}

/**
 * Scrittura dello stato, tolta da `MusicWatchdogService` (Piano N° 69, passo 6.5, variante a):
 * contatore delle scritture e [setStatus] spostati senza cambiare i corpi, senza dipendenze
 * Android. Costruzione della notifica, azioni, canali e primo piano restano nel servizio.
 */
class ServiceNotifier(private val host: ServiceNotifierHost) {

    /** Scritture dello stato ([setStatus]), solo in memoria. */
    var statusSeq = 0L
        private set

    /** Stato senza testo libero: live, persistito e notifica coincidono. */
    fun setStatus(text: String) = setStatus(StatusText(text))

    /**
     * Unico punto che scrive lo stato, separando le due versioni ([StatusText], fix QA
     * Piano N° 41 e N° 27): il live col testo libero sanificato va solo in memoria
     * ([LiveStatus], mostrato nell'app a controllo attivo), mentre in `prefs.lastStatus`
     * e nella notifica va solo il generico senza testo libero. Il live si pubblica prima
     * della scrittura in preferenze, così il listener di `KEY_STATUS` in MainActivity lo
     * trova già e annuncia quello; uno stato generico azzera il live precedente.
     */
    fun setStatus(status: StatusText) {
        // Ogni scrittura dello stato si conta (Piano N° 24: lo stato imparato non copre uno più recente).
        statusSeq++
        // Volume fisso (Piano N° 11): mostrato nello stato, una volta sola, in entrambe.
        val fixedNote = if (host.isVolumeFixed()) {
            host.volumeFixedText()
        } else {
            null
        }
        fun withFixedNote(text: String): String =
            if (fixedNote != null && !text.contains(fixedNote)) "$text · $fixedNote" else text
        val time = SimpleDateFormat("HH:mm:ss", Locale.ITALY).format(Date())
        val persistedLine = "[$time] ${withFixedNote(status.persisted)}"
        val liveLine = if (status.live == status.persisted) {
            null
        } else {
            "[$time] ${withFixedNote(status.live)}"
        }
        LiveStatus.publish(liveLine.takeIf { host.serviceEnabled })
        host.lastStatus = persistedLine
        if (host.serviceEnabled) {
            host.notifyStatus(persistedLine)
        }
    }
}
