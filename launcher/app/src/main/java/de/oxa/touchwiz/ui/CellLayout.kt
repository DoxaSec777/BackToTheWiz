package de.oxa.touchwiz.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import de.oxa.touchwiz.core.GridSpec

/**
 * Eine Seite mit Zellraster. Kinder werden über Zellkoordinaten platziert
 * (Position und Spanne in Zellen), Abmessungen kommen aus dem Profil.
 */
class CellLayout(context: Context, private val grid: GridSpec) : ViewGroup(context) {

    private class Slot(val x: Int, val y: Int, val sx: Int, val sy: Int)

    private val slots = LinkedHashMap<View, Slot>()

    init {
        // Konsumiert Berührungen auf leerer Fläche, damit Langdruck dort funktioniert.
        isClickable = true
        isLongClickable = true
    }

    fun place(v: View, x: Int, y: Int, sx: Int = 1, sy: Int = 1) {
        slots[v] = Slot(x, y, sx, sy)
        if (v.parent !== this) addView(v)
        requestLayout()
    }

    fun clearCells() {
        slots.clear()
        removeAllViews()
    }

    private fun cellPxW(): Float = context.pxF(grid.cellW)
    private fun cellPxH(): Float = context.pxF(grid.cellH)
    private fun gapPxX(): Float = context.pxF(grid.gapX)
    private fun gapPxY(): Float = context.pxF(grid.gapY)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // In ScrollView o. ä. (UNSPECIFIED) die Rastergröße selbst bestimmen.
        val gridW = (context.pxF(grid.left) + grid.cols * cellPxW() + (grid.cols - 1) * gapPxX()).toInt()
        val gridH = (context.pxF(grid.top) + grid.rows * cellPxH() + (grid.rows - 1) * gapPxY()).toInt()
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) gridW else MeasureSpec.getSize(widthMeasureSpec)
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) gridH else MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        for ((v, s) in slots) {
            val w = (s.sx * cellPxW() + (s.sx - 1) * gapPxX()).toInt()
            val h = (s.sy * cellPxH() + (s.sy - 1) * gapPxY()).toInt()
            v.measure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val originX = context.pxF(grid.left)
        val originY = context.pxF(grid.top)
        for ((v, s) in slots) {
            val left = originX + s.x * (cellPxW() + gapPxX())
            val top = originY + s.y * (cellPxH() + gapPxY())
            val w = s.sx * cellPxW() + (s.sx - 1) * gapPxX()
            val h = s.sy * cellPxH() + (s.sy - 1) * gapPxY()
            v.layout(left.toInt(), top.toInt(), (left + w).toInt(), (top + h).toInt())
        }
    }
}
