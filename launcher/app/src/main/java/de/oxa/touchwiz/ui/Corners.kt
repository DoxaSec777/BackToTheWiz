package de.oxa.touchwiz.ui

import android.os.Build
import android.view.RoundedCorner
import android.view.View
import android.view.WindowInsets
import kotlin.math.sqrt

/**
 * Abgerundete Displayecken (WindowInsets.getRoundedCorner, API 31+): Wie weit muss ein waagrechtes
 * Band [top, bottom) (Fensterkoordinaten) links/rechts eingerückt werden, damit nichts in die
 * Rundung ragt? Für Inhalte direkt am oberen bzw. unteren Displayrand (Statusleiste, Dock).
 */
object Corners {

    /** [links, rechts] in px; 0, wenn das Band die Rundungen nicht berührt. */
    fun bandInsets(insets: WindowInsets?, top: Float, bottom: Float, windowWidth: Int): IntArray {
        val out = intArrayOf(0, 0)
        if (insets == null || Build.VERSION.SDK_INT < 31) return out
        val positions = intArrayOf(
            RoundedCorner.POSITION_TOP_LEFT,
            RoundedCorner.POSITION_TOP_RIGHT,
            RoundedCorner.POSITION_BOTTOM_LEFT,
            RoundedCorner.POSITION_BOTTOM_RIGHT,
        )
        for (pos in positions) {
            val c = insets.getRoundedCorner(pos) ?: continue
            val r = c.radius.toFloat()
            if (r <= 0f) continue
            val isTop = pos == RoundedCorner.POSITION_TOP_LEFT || pos == RoundedCorner.POSITION_TOP_RIGHT
            // Abstand des eckennächsten Bandpunkts zur Kreismitte (senkrecht)
            val dy = if (isTop) c.center.y - top else bottom - c.center.y
            if (dy <= 0f) continue
            val dx = if (dy >= r) 0f else sqrt(r * r - dy * dy)
            val isLeft = pos == RoundedCorner.POSITION_TOP_LEFT || pos == RoundedCorner.POSITION_BOTTOM_LEFT
            val need = if (isLeft) c.center.x - dx else windowWidth - (c.center.x + dx)
            val i = if (isLeft) 0 else 1
            out[i] = maxOf(out[i], kotlin.math.ceil(need).toInt().coerceAtLeast(0))
        }
        return out
    }

    /** Wie [bandInsets] für einen Bereich innerhalb von [v] (y relativ zu v). */
    fun bandInsets(v: View, top: Float, bottom: Float): IntArray {
        val loc = IntArray(2)
        v.getLocationInWindow(loc)
        val w = v.rootView?.width?.takeIf { it > 0 } ?: v.resources.displayMetrics.widthPixels
        val ins = bandInsets(v.rootWindowInsets, loc[1] + top, loc[1] + bottom, w)
        // in Koordinaten von v umrechnen (v kann horizontal versetzt sein)
        ins[0] = (ins[0] - loc[0]).coerceAtLeast(0)
        ins[1] = (ins[1] - (w - loc[0] - v.width)).coerceAtLeast(0)
        return ins
    }
}
