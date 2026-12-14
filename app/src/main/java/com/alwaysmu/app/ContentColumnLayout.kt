package com.alwaysmu.app

import android.content.Context
import android.util.AttributeSet
import android.view.View.MeasureSpec
import android.widget.LinearLayout

/**
 * Larghezza della colonna del contenuto (Piano N° 66): al massimo [maxPx], mai oltre lo
 * spazio disponibile. Pura e testata.
 */
object ContentColumnWidth {
    /**
     * Larghezza da imporre in pixel, o null se non serve limitare: misura non vincolata,
     * nessun massimo ([maxPx] <= 0) o spazio già non oltre il massimo (schermo diviso).
     */
    fun capped(availablePx: Int, maxPx: Int, bounded: Boolean): Int? = when {
        !bounded -> null
        maxPx <= 0 -> null
        availablePx <= maxPx -> null
        else -> maxPx
    }
}

/**
 * LinearLayout della colonna del contenuto: in orizzontale larga al massimo
 * `content_max_width` (600dp, 0dp = nessun limite) e centrata dallo stile `ContentColumn`.
 * Il massimo si rilegge a ogni misura: la rotazione non ricrea sempre l'attività.
 */
class ContentColumnLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val max = resources.getDimensionPixelSize(R.dimen.content_max_width)
        val capped = ContentColumnWidth.capped(
            availablePx = MeasureSpec.getSize(widthMeasureSpec),
            maxPx = max,
            bounded = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED,
        )
        super.onMeasure(
            if (capped != null) MeasureSpec.makeMeasureSpec(capped, MeasureSpec.EXACTLY) else widthMeasureSpec,
            heightMeasureSpec,
        )
    }
}
