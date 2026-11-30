package de.oxa.touchwiz.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import de.oxa.touchwiz.R
import de.oxa.touchwiz.apps.AppEntry
import de.oxa.touchwiz.apps.IconLoader

/**
 * TouchWiz-Ordnersymbol (FolderIconView.drawPlate): beigefarbene Mappe „ic_folder“,
 * davor bis zu vier Mini-Symbole der enthaltenen Apps.
 */
class FolderIconDrawable(
    context: Context,
    icons: IconLoader,
    apps: List<AppEntry>,
    private val iconDp: Float,
) : Drawable() {

    private val plate: Drawable? = context.getDrawable(R.drawable.ic_folder)
    private val minis = arrayOfNulls<Drawable>(minOf(apps.size, 4))

    init {
        apps.take(4).forEachIndexed { i, e ->
            icons.load(e, iconDp * 0.42f, false) { _, d ->
                minis[i] = d
                invalidateSelf()
            }
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        plate?.bounds = b
        plate?.draw(canvas)
        val n = minis.size
        if (n == 0) return
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val mini = w * 0.36f
        // Mini-Symbole vor der Mappe (unteres Drittel), 1–2 Reihen wie beim S3-Ordner.
        val cols = if (n == 1) 1 else 2
        val rows = if (n <= 2) 1 else 2
        val gap = w * 0.04f
        val totalW = cols * mini + (cols - 1) * gap
        val totalH = rows * mini + (rows - 1) * gap
        val left0 = b.left + (w - totalW) / 2f
        val top0 = b.top + h * 0.30f + (h * 0.62f - totalH) / 2f
        for (i in 0 until n) {
            val d = minis[i] ?: continue
            val c = i % cols
            val r = i / cols
            val l = left0 + c * (mini + gap)
            val t = top0 + r * (mini + gap)
            d.setBounds(l.toInt(), t.toInt(), (l + mini).toInt(), (t + mini).toInt())
            d.draw(canvas)
        }
    }

    override fun setAlpha(alpha: Int) {
        plate?.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        plate?.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = plate?.intrinsicWidth ?: -1
    override fun getIntrinsicHeight(): Int = plate?.intrinsicHeight ?: -1
}
