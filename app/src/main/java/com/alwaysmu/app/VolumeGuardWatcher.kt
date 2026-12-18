package com.alwaysmu.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.os.HandlerCompat

/**
 * Collegamenti Android della sorveglianza del volume (Piano N° 11), solo nella finestra di 4 s:
 * - ContentObserver su Settings.System con discendenti, filtrato sui volumi musica (Android
 *   salva il volume per dispositivo: «volume_music_bt_a2dp», «volume_music_speaker»…, quindi la
 *   sola chiave esatta «volume_music» non scatterebbe mai);
 * - ricevitore del broadcast del volume (un evento esatto per ogni cambio: prima e dopo);
 * - rilettura ogni mezzo secondo come riserva, con l'ultima lettura a fine finestra.
 * Tutto si toglie in [stop]. La classificazione è in [VolumeGuardPolicy], in VolumeGuardRunner.
 */
class VolumeGuardWatcher(
    private val context: Context,
    private val handler: Handler,
) : VolumeObserver {
    private val token = Any()
    private var observer: ContentObserver? = null
    private var receiver: BroadcastReceiver? = null
    private var endsAtMs = 0L
    private var onReading: ((Boolean) -> Unit)? = null
    private var active = false

    /**
     * Avvia la sorveglianza fino a [endsAtMs] (elapsedRealtime). [onExact] riceve (prima, dopo)
     * degli eventi esatti del broadcast; [onReading] una rilettura da fare (observer o riserva),
     * con true per l'ultima, a fine finestra. false se l'observer non si è potuto registrare
     * (restano broadcast e riletture).
     */
    override fun start(endsAtMs: Long, onExact: (Int, Int) -> Unit, onReading: (Boolean) -> Unit): Boolean {
        stop()
        this.endsAtMs = endsAtMs
        this.onReading = onReading
        active = true
        var observing = true
        val obs = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                // Senza URI (piattaforme che non lo danno) si rilegge comunque.
                if (uri == null || VolumeGuardPolicy.isMusicVolumeSetting(uri.lastPathSegment)) {
                    onReading(false)
                }
            }
        }
        observer = obs
        try {
            context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, obs)
        } catch (_: Exception) {
            observer = null
            observing = false
        }
        val rec = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != ACTION_VOLUME_CHANGED) return
                val exact = VolumeGuardPolicy.exactFromExtras(
                    intent.getIntExtra(EXTRA_STREAM_TYPE, -1),
                    intent.getIntExtra(EXTRA_PREV_VALUE, -1),
                    intent.getIntExtra(EXTRA_VALUE, -1),
                ) ?: return
                onExact(exact.first, exact.second)
            }
        }
        try {
            ContextCompat.registerReceiver(
                context, rec, IntentFilter(ACTION_VOLUME_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiver = rec
        } catch (_: Exception) {
            receiver = null
        }
        schedulePoll()
        return observing
    }

    private fun schedulePoll() {
        HandlerCompat.postDelayed(handler, { poll() }, token, POLL_MS)
    }

    private fun poll() {
        if (!active) return
        if (SystemClock.elapsedRealtime() >= endsAtMs) {
            onReading?.invoke(true)
            return
        }
        onReading?.invoke(false)
        if (active) schedulePoll()
    }

    /** Toglie observer, ricevitore e riletture. */
    override fun stop() {
        active = false
        observer?.let {
            try {
                context.contentResolver.unregisterContentObserver(it)
            } catch (_: Exception) {
            }
        }
        observer = null
        receiver?.let {
            try {
                context.unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        receiver = null
        onReading = null
        handler.removeCallbacksAndMessages(token)
    }

    private companion object {
        /** Rilettura nella finestra: riserva se observer e broadcast non scattano. */
        const val POLL_MS = 500L
        const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        const val EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        const val EXTRA_PREV_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
    }
}
