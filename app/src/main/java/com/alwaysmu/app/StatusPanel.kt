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
 * controllo … fa · prossimo tra …» (Piano N° 55), spunta animata quando lo stato passa a
 * «in riproduzione» (Piano N° 67). Testo di stato, annunci TalkBack e pulsante
 * Avvia/Ferma restano in MainActivity. [isForeground]: schermata tra onResume e onPause.
 */
class StatusPanel(
    private val activity: Activity,
    private val prefs: Prefs,
    private val isForeground: () -> Boolean,
) {
    private val checkTimesText: TextView = activity.findViewById(R.id.checkTimesText)
    private val statusIcon: ImageView = activity.findViewById(R.id.statusIcon)

    /**
     * Icona di stato sempre presente (Piano N° 55), mai GONE né INVISIBLE: «Attivo · …» non
     * si sposta e il focus di TalkBack non salta. Icona descritta dentro la riga `statusRow`,
     * letta da TalkBack insieme al testo una volta sola.
     */
    private var shownIcon: StatusIcon? = null

    /**
     * Musica in riproduzione all'ultimo stato visto (Piano N° 67), null dopo l'apertura: il
     * primo stato visto non anima la spunta, solo il passaggio da «non in riproduzione».
     */
    private var lastPlaying: Boolean? = null

    /** Testi di strings.xml che dicono «in riproduzione» (formati, segnaposto compresi). */
    private val playingFormats: List<String> = listOf(
        R.string.status_playing, R.string.status_playing_app,
        R.string.status_playing_snoozed_until, R.string.status_playing_snoozed_reconnect,
        R.string.status_started, R.string.status_started_learned,
    ).map { activity.getString(it) }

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

    fun onResume() {
        CheckSchedule.addListener(checkScheduleListener)
        updateCheckTimesTicker()
    }

    fun onPause() {
        CheckSchedule.removeListener(checkScheduleListener)
        checkTimesText.removeCallbacks(checkTimesTicker)
        // Al ritorno il primo stato visto non anima la spunta (Piano N° 67).
        lastPlaying = null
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
     * Icona del riquadro (Piano N° 55 e 67): fermo, attivo o spunta in riproduzione. Quando lo
     * stato passa a «in riproduzione» con le animazioni di sistema accese, la spunta
     * (AnimatedVectorDrawable avd_check) si disegna; con le animazioni spente nessuna spunta,
     * nemmeno ferma. Riscritta solo se cambia, così un'animazione in corso non si interrompe.
     */
    fun refreshIcon() {
        val playing = prefs.enabled &&
            StatusIconPolicy.isPlayingStatus(StatusAnnounce.cleaned(prefs.lastStatus), playingFormats)
        val animationsOn = animationsOn()
        val animate = isForeground() && StatusIconPolicy.animateCheck(lastPlaying, playing, animationsOn)
        // A controllo fermo si riparte da «sconosciuto»: all'avvio lo stato salvato è ancora
        // quello vecchio e non deve far animare la spunta.
        lastPlaying = if (prefs.enabled) playing else null
        val icon = StatusIconPolicy.icon(prefs.enabled, playing, animationsOn)
        if (!animate && icon == shownIcon) return
        shownIcon = icon
        // Icona descritta (Piano N° 62): non si legge a parte, sta nella riga statusRow che TalkBack legge come un elemento solo.
        statusIcon.contentDescription = activity.getString(
            when (icon) {
                StatusIcon.PLAYING -> R.string.status_icon_playing_cd
                StatusIcon.ACTIVE -> R.string.status_icon_active_cd
                StatusIcon.STOPPED -> R.string.status_icon_stopped_cd
            },
        )
        when (icon) {
            StatusIcon.PLAYING -> {
                // Fermo, avd_check mostra la spunta intera; si anima solo al passaggio.
                val check = ContextCompat.getDrawable(activity, R.drawable.avd_check) ?: return
                statusIcon.setImageDrawable(check)
                if (animate) (check as? Animatable)?.start()
            }
            StatusIcon.ACTIVE -> statusIcon.setImageResource(R.drawable.ic_status_active)
            StatusIcon.STOPPED -> statusIcon.setImageResource(R.drawable.ic_status_stopped)
        }
    }

    /** Animazioni di sistema accese (la vibrazione di Avvia/Ferma le segue, Piano N° 67). */
    fun animationsOn(): Boolean = StatusIconPolicy.animationsOn(animatorDurationScale())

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
    }
}
