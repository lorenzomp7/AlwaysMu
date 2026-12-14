package com.alwaysmu.app

import android.app.PendingIntent
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * Riquadro delle impostazioni rapide (Piano N° 32): tocco = Avvia/Ferma come in
 * [MainActivity] (da spento toglie le pause temporanee e avvia col motivo utente, da
 * acceso ferma, anche in pausa o nelle ore di silenzio), pressione lunga = apre
 * [MainActivity] (intent filter QS_TILE_PREFERENCES nel manifest). Tile non attivo:
 * Android lo collega solo mentre il pannello è visibile, quindi l'ascolto delle
 * preferenze vive tra [onStartListening] e [onStopListening] e non tiene sveglio niente.
 * Il tocco funziona anche a telefono bloccato, senza chiedere lo sblocco: accende o
 * spegne solo il servizio, non mostra dati. La logica pura sta in [TilePolicy].
 */
class AlwaysMuTileService : TileService() {

    private val handler = Handler(Looper.getMainLooper())

    /**
     * Ascoltatore tenuto in un campo (riferimento forte): SharedPreferences tiene gli
     * ascoltatori con riferimenti deboli, una lambda passata al volo verrebbe raccolta.
     * Le chiavi che contano le decide [TilePolicy.isRelevantKey]; l'aggiornamento va
     * sul thread principale, dove vive il tile.
     */
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (TilePolicy.isRelevantKey(key)) handler.post { refresh() }
    }

    /** Preferenze su cui [prefListener] è registrato adesso, null se non si sta ascoltando. */
    private var listeningPrefs: SharedPreferences? = null

    override fun onStartListening() {
        super.onStartListening()
        if (listeningPrefs == null) {
            listeningPrefs = Prefs(this).sp.also {
                it.registerOnSharedPreferenceChangeListener(prefListener)
            }
        }
        refresh()
    }

    override fun onStopListening() {
        listeningPrefs?.unregisterOnSharedPreferenceChangeListener(prefListener)
        listeningPrefs = null
        handler.removeCallbacksAndMessages(null)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        // Niente unlockAndRun: il tocco vale anche a telefono bloccato.
        val prefs = Prefs(this)
        when (TilePolicy.clickAction(currentView(prefs))) {
            TileClickAction.START -> {
                // Come «Avvia» in MainActivity: si riparte senza pause temporanee.
                prefs.clearSnooze()
                try {
                    MusicWatchdogService.start(this, reason = StartReason.USER)
                } catch (_: IllegalStateException) {
                    // Avvio in primo piano negato dal background: si apre l'app, da cui
                    // l'utente avvia a mano (il tocco sul tile è già andato).
                    openApp()
                }
                // Niente stato ottimistico: il tile si aggiorna quando il servizio
                // scrive «enabled» e l'ascoltatore lo vede, o alla prossima apertura
                // del pannello. Se l'avvio fallisce il tile resta spento, com'è vero.
            }
            TileClickAction.STOP -> {
                MusicWatchdogService.stop(this)
                refresh()
            }
        }
    }

    /** Apre [MainActivity] chiudendo il pannello: PendingIntent da Android 14, Intent prima. */
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this, REQ_OPEN_APP, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    /** Vista attuale da preferenze e orologi freschi, mai in cache. */
    private fun currentView(prefs: Prefs): TileView {
        val nowWall = System.currentTimeMillis()
        val quiet = QuietHoursPolicy.state(prefs.quietSchedule, nowWall, ZoneId.systemDefault())
        return TilePolicy.view(
            enabled = prefs.enabled,
            snoozeUntilElapsed = prefs.snoozeUntil,
            snoozeReconnect = prefs.snoozeUntilReconnect,
            snoozeBoot = prefs.snoozeBoot,
            currentBoot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1),
            nowElapsed = SystemClock.elapsedRealtime(),
            nowWall = nowWall,
            quiet = quiet.quiet,
            quietNextMs = quiet.nextTransitionMs,
        )
    }

    /** Riscrive il tile dallo stato salvato adesso; senza tile collegato non fa niente. */
    private fun refresh() {
        val tile = qsTile ?: return
        val view = currentView(Prefs(this))
        val until = view.untilWallMs?.let {
            SimpleDateFormat("HH:mm", Locale.ITALY).format(Date(it))
        }
        val subtitle = when (view.face) {
            TileFace.SPENTO -> getString(R.string.tile_subtitle_off)
            TileFace.ATTIVO -> getString(R.string.tile_subtitle_on)
            TileFace.PAUSA_A_TEMPO -> getString(R.string.tile_subtitle_snooze_until, until.orEmpty())
            TileFace.PAUSA_CONNESSIONE -> getString(R.string.tile_subtitle_snooze_reconnect)
            TileFace.SILENZIO ->
                if (until != null) getString(R.string.tile_subtitle_quiet_until, until)
                else getString(R.string.tile_subtitle_quiet)
        }
        tile.label = getString(R.string.app_name)
        tile.state = if (view.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.contentDescription = when (view.face) {
            TileFace.SPENTO -> getString(R.string.tile_content_off)
            TileFace.ATTIVO -> getString(R.string.tile_content_on)
            TileFace.PAUSA_A_TEMPO -> getString(R.string.tile_content_snooze_until, until.orEmpty())
            TileFace.PAUSA_CONNESSIONE -> getString(R.string.tile_content_snooze_reconnect)
            TileFace.SILENZIO ->
                if (until != null) getString(R.string.tile_content_quiet_until, until)
                else getString(R.string.tile_content_quiet)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = subtitle
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) tile.stateDescription = subtitle
        tile.updateTile()
    }

    private companion object {
        const val REQ_OPEN_APP = 1
    }
}
