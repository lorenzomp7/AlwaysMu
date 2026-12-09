package com.alwaysmu.app

import android.app.Notification
import android.media.session.MediaSession
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Esamina solo EXTRA_MEDIA_SESSION, senza leggere testo o contenuto delle notifiche. */
class MediaListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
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
        sessionRegistry.clear()
        super.onListenerDisconnected()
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

        internal fun activeSessionTokens(): List<MediaSession.Token> =
            if (BuildConfig.HAS_MEDIA_LISTENER) sessionRegistry.tokens() else emptyList()
    }
}
