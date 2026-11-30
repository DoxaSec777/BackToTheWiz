package de.oxa.touchwiz.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** Small rounded S-Duos page dots; the active page grows, without a separate house glyph. */
class PageIndicator(
    context: Context,
    private val dotDp: Float,
    private val gapDp: Float,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var count = 0
    private var current = 0

    @Suppress("UNUSED_PARAMETER")
    fun update(count: Int, current: Int, homeIndex: Int) {
        this.count = count.coerceAtLeast(0)
        this.current = current.coerceIn(0, (this.count - 1).coerceAtLeast(0))
        contentDescription = if (this.count > 0) "${this.current + 1} / ${this.count}" else ""
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (count == 0) return
        val d = context.pxF(dotDp)
        val gap = context.pxF(gapDp)
        val total = count * d + (count - 1) * gap
        val start = (width - total) / 2f
        for (i in 0 until count) {
            val active = i == current
            val w = d * if (active) .8f else .55f
            val h = d * if (active) .6f else .55f
            val cx = start + i * (d + gap) + d / 2f
            val cy = height / 2f
            val radius = d * .18f
            paint.style = Paint.Style.FILL
            paint.color = if (active) 0xDDEAF7FD.toInt() else 0x70D7EDFA
            canvas.drawRoundRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f, radius, radius, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = (d * .045f).coerceAtLeast(1f)
            paint.color = if (active) 0x883F6C88.toInt() else 0x406689A2
            canvas.drawRoundRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f, radius, radius, paint)
        }
    }
}
