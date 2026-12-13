package com.alwaysmu.app

import android.app.Activity
import android.graphics.drawable.Animatable
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * Parti del riquadro di stato in alto: icona di stato sempre presente e riga «Ultimo
 * controllo … fa · prossimo tra …» (Piano N° 55), spunta di successo (Piano N° 67). Testo di stato, annunci TalkBack e pulsante
 * Avvia/Ferma restano in MainActivity. [isForeground]: schermata tra onResume e onPause.
 */
class StatusPanel(
    private val activity: Activity,
    private val prefs: Prefs,
    private val isForeground: () -> Boolean,
) {
    private val checkTimesText: TextView = activity.findViewById(R.id.checkTimesText)
    private val statusIcon: ImageView = activity.findViewById(R.id.statusIcon)

    /** Ultimo [AttemptNotice.successSeq] visto ([resetSuccessBaseline] a ogni onResume). */
    private var lastSeenSuccessSeq = 0L
    /**
     * Icona di stato sempre presente (Piano N° 55), mai GONE né INVISIBLE: «Attivo · …» non
     * si sposta e il focus di TalkBack non salta. Fuori dall'albero accessibile
     * (importantForAccessibility="no"): lo stato è già nel testo accanto.
     */
    private var shownIcon: StatusIcon? = null

    /** Spunta di successo a video (Piano N° 67): l'icona di stato non la sostituisce. */
    private var checkShowing = false
    private val hideSuccessCheck = Runnable {
        checkShowing = false
        shownIcon = null
        refreshIcon()
    }

    /**
     * Ascoltatore di [CheckSchedule] (chiamato sul thread del servizio): sempre in coda al
     * thread principale, mai eseguito dentro la chiamata del servizio, così un errore
     * dell'interfaccia non risale fino al servizio.
     */
    private val checkScheduleListener: () -> Unit = {
        checkTimesText.post { refreshCheckTimes() }
    }
    private val checkTimesTicker = object : Runnable {
        override fun run() {
            refreshCheckTimes()
            checkTimesText.postDelayed(this, CHECK_TIMES_TICK_MS)
        }
    }

    /** Base dei successi: quelli avvenuti in secondo piano non si rigiocano. */
    fun resetSuccessBaseline() {
        lastSeenSuccessSeq = AttemptNotice.successSeq
    }

    fun onResume() {
        CheckSchedule.addListener(checkScheduleListener)
        updateCheckTimesTicker()
    }

    fun onPause() {
        CheckSchedule.removeListener(checkScheduleListener)
        checkTimesText.removeCallbacks(checkTimesTicker)
        // Niente spunta rimasta a metà quando si torna (Piano N° 67): di nuovo l'icona di stato.
        statusIcon.removeCallbacks(hideSuccessCheck)
        checkShowing = false
        shownIcon = null
        refreshIcon()
    }

    /**
     * Riga «Ultimo controllo … fa · prossimo tra …» sotto lo stato (Piano N° 55), da
     * [CheckSchedule] con [CheckTimesPolicy]; nascosta a controllo fermo o senza orari,
     * e senza «prossimo» se il servizio è a riposo in attesa di un evento.
     */
    fun refreshCheckTimes() {
        val times = CheckTimesPolicy.describe(
            SystemClock.elapsedRealtime(), CheckSchedule.lastCheckAtMs, CheckSchedule.nextCheckAtMs,
        )
        if (!prefs.enabled || CheckTimesPolicy.isEmpty(times)) {
            checkTimesText.visibility = View.GONE
            return
        }
        val last = times.lastAgoS?.let { ago ->
            if (ago <= CheckTimesPolicy.JUST_NOW_S) {
                activity.getString(R.string.check_times_last_now)
            } else {
                activity.getString(
                    R.string.check_times_last, Prefs.formatInterval(CheckTimesPolicy.rounded(ago)),
                )
            }
        }
        val next = times.nextInS?.let { inS ->
            if (inS == 0L) {
                activity.getString(R.string.check_times_next_soon)
            } else {
                activity.getString(
                    R.string.check_times_next, Prefs.formatInterval(CheckTimesPolicy.rounded(inS)),
                )
            }
        }
        val text = when {
            last != null && next != null -> activity.getString(R.string.check_times, last, next)
            last != null -> last
            else -> next.orEmpty().replaceFirstChar { it.titlecase() }
        }
        if (checkTimesText.text.toString() != text) checkTimesText.text = text
        checkTimesText.visibility = View.VISIBLE
    }

    /** Ticker di un secondo solo in primo piano e a controllo attivo (Piano N° 55). */
    fun updateCheckTimesTicker() {
        checkTimesText.removeCallbacks(checkTimesTicker)
        refreshCheckTimes()
        if (isForeground() && prefs.enabled) {
            checkTimesText.postDelayed(checkTimesTicker, CHECK_TIMES_TICK_MS)
        }
    }

    /**
     * Musica ripartita dopo un tentativo ([AttemptNotice.successSeq] nuovo, in primo
     * piano): spunta animata accanto allo stato, poi nascosta. Con le animazioni di
     * sistema spente (ANIMATOR_DURATION_SCALE 0) la spunta compare ferma. Nessun
     * annuncio TalkBack extra: lo stato nuovo è già annunciato da `KEY_STATUS`.
     */
    fun onAttemptSuccess() {
        val seq = AttemptNotice.successSeq
        if (!AttemptNotice.isNew(seq, lastSeenSuccessSeq)) return
        lastSeenSuccessSeq = seq
        if (!isForeground()) return
        val check = ContextCompat.getDrawable(activity, R.drawable.avd_check) ?: return
        statusIcon.setImageDrawable(check)
        checkShowing = true
        shownIcon = null
        if (animatorDurationScale() > 0f) (check as? Animatable)?.start()
        statusIcon.removeCallbacks(hideSuccessCheck)
        statusIcon.postDelayed(hideSuccessCheck, SUCCESS_CHECK_VISIBLE_MS)
    }

    /** Icona di stato attivo/fermo (Piano N° 55), riscritta solo se cambia. */
    fun refreshIcon() {
        if (checkShowing) return
        val icon = StatusIconPolicy.icon(prefs.enabled)
        if (icon == shownIcon) return
        shownIcon = icon
        statusIcon.setImageResource(
            when (icon) {
                StatusIcon.ACTIVE -> R.drawable.ic_status_active
                StatusIcon.STOPPED -> R.drawable.ic_status_stopped
            },
        )
    }

    /** Scala delle animazioni di sistema (0 = animazioni spente, spunta ferma). */
    private fun animatorDurationScale(): Float = try {
        Settings.Global.getFloat(
            activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        )
    } catch (_: Settings.SettingNotFoundException) {
        1f
    }

    private companion object {
        /** Aggiornamento della riga ultimo/prossimo controllo (Piano N° 55). */
        const val CHECK_TIMES_TICK_MS = 1_000L

        /** Per quanto resta la spunta di successo accanto allo stato (Piano N° 67). */
        const val SUCCESS_CHECK_VISIBLE_MS = 4_000L
    }
}
