package com.alwaysmu.app

import android.app.Notification
import android.media.session.MediaSession
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.lang.ref.WeakReference

/**
 * Solo versione completa: sessioni multimediali dalle notifiche e, per il Play dalla
 * notifica (Piano N° 12), le notifiche attive ([activeNotificationsSnapshot]) di cui si
 * guardano solo i pulsanti dell'app scelta ([NotificationPlayPolicy]). Non legge titolo o
 * testo delle notifiche: delle altre app non guarda nemmeno i pulsanti. Nessun avvio innescato da una notifica:
 * lo snapshot si legge solo dentro un tentativo già in corso.
 */
class MediaListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = WeakReference(this)
        sessionRegistry.replace(
            activeNotifications.orEmpty().mapNotNull(::sessionEntry),
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        sessionRegistry.upsert(
            sbn.key,
            mediaSessionToken(sbn.notification),
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        sessionRegistry.remove(sbn.key)
    }

    override fun onListenerDisconnected() {
        if (instance?.get() === this) instance = null
        sessionRegistry.clear()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance?.get() === this) instance = null
        super.onDestroy()
    }

    private fun sessionEntry(sbn: StatusBarNotification): NotificationSessionRegistry.Entry<MediaSession.Token>? {
        val token = mediaSessionToken(sbn.notification) ?: return null
        return NotificationSessionRegistry.Entry(sbn.key, token)
    }

    private fun mediaSessionToken(notification: Notification): MediaSession.Token? {
        val extras = notification.extras ?: return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            legacyMediaSessionToken(extras)
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyMediaSessionToken(extras: Bundle): MediaSession.Token? =
        extras.getParcelable(Notification.EXTRA_MEDIA_SESSION) as? MediaSession.Token

    companion object {
        private val sessionRegistry = NotificationSessionRegistry<MediaSession.Token>()

        /** Istanza collegata, debole: Android la ricrea e non va trattenuta. */
        private var instance: WeakReference<MediaListenerService>? = null

        internal fun activeSessionTokens(): List<MediaSession.Token> =
            if (BuildConfig.HAS_MEDIA_LISTENER) sessionRegistry.tokens() else emptyList()

        /**
         * Notifiche attive ora (Piano N° 12): solo completa, istanza collegata;
         * altrimenti o in caso di errore lista vuota, senza registrare messaggi.
         * Chi chiama filtra subito per pacchetto prima di guardare i pulsanti.
         */
        internal fun activeNotificationsSnapshot(): List<StatusBarNotification> {
            if (!BuildConfig.HAS_MEDIA_LISTENER) return emptyList()
            val listener = instance?.get() ?: return emptyList()
            return try {
                listener.activeNotifications?.toList() ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}
