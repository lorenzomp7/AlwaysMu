package com.alwaysmu.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.time.ZoneId

/**
 * Schermata «Registro» (Piano N° 7), non esportata: righe del registro «Ultimi comandi» ([EventLogFormat])
 * con Copia e Condividi (nessun permesso). Vuota con l'azzeramento in attesa (Piano N° 60,
 * [EXTRA_RESET_PENDING]): MainActivity lo compie uscendo, prima che questa schermata legga. Una vista per
 * riga per TalkBack, date come intestazioni.
 */
class EventLogActivity : AppCompatActivity() {

    private lateinit var notices: UiNotices

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_event_log)
        // Titolo della finestra (recenti, TalkBack): il manifest non ha label, eredita AlwaysMu.
        setTitle(R.string.log_title)
        notices = UiNotices(findViewById(R.id.eventLogRoot), R.id.eventLogBar)
        ViewCompat.setAccessibilityHeading(findViewById(R.id.eventLogTitle), true)

        val events = EventLogScreen.events(Prefs(this).eventLogRaw, intent.getBooleanExtra(EXTRA_RESET_PENDING, false))
        val lines = EventLogFormat.lines(events, ZoneId.systemDefault())
        val header = EventLogFormat.header(BuildConfig.VERSION_NAME, BuildConfig.FLAVOR, Build.VERSION.SDK_INT, events.size)
        val share = EventLogScreen.shareText(header, lines)
        applyInsets(barVisible = share != null)

        val rows = findViewById<LinearLayout>(R.id.eventLogRows)
        val density = resources.displayMetrics.density
        for (line in lines) {
            val day = EventLogScreen.isDayLine(line)
            val view = TextView(this).apply {
                text = line
                typeface = if (day) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.MONOSPACE
                textSize = 12f
                setTextIsSelectable(true)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (day) topMargin = (8 * density).toInt()
                }
            }
            if (day) ViewCompat.setAccessibilityHeading(view, true)
            rows.addView(view)
        }

        findViewById<View>(R.id.eventLogEmpty).visibility = if (share == null) View.VISIBLE else View.GONE
        findViewById<View>(R.id.eventLogBar).visibility = if (share != null) View.VISIBLE else View.GONE
        if (share != null) {
            findViewById<Button>(R.id.eventLogCopy).setOnClickListener {
                getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText(getString(R.string.log_title), share))
                // Da Android 13 la conferma della copia la mostra già il sistema.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    notices.showInfo(getString(R.string.log_copied))
                }
            }
            findViewById<Button>(R.id.eventLogShare).setOnClickListener {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, share)
                startActivity(Intent.createChooser(send, getString(R.string.log_share)))
            }
        }
        val scroll = findViewById<ScrollView>(R.id.eventLogScroll)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    override fun onPause() {
        notices.onPause()
        super.onPause()
    }

    /** Android 15 disegna l'app sotto barra di stato e di navigazione: come DevicesActivity. */
    private fun applyInsets(barVisible: Boolean) {
        val root = findViewById<View>(R.id.eventLogRoot)
        val bar = findViewById<View>(R.id.eventLogBar)
        val extra = (8 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, 0)
            if (barVisible) {
                bar.setPadding(bar.paddingLeft, bar.paddingTop, bar.paddingRight, extra + bars.bottom)
                findViewById<View>(R.id.eventLogScroll).setPadding(0, 0, 0, 0)
            } else {
                findViewById<View>(R.id.eventLogScroll).setPadding(0, 0, 0, maxOf(bars.bottom, ime.bottom))
            }
            insets
        }
    }

    companion object {
        const val EXTRA_RESET_PENDING = "com.alwaysmu.app.extra.LOG_RESET_PENDING"
    }
}
