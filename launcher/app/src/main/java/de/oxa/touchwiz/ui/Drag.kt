package de.oxa.touchwiz.ui

import android.content.Context
import android.graphics.Bitmap
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.ImageView

/** Wohin ein gezogenes Element fallen würde. */
sealed class DropTarget {
    data class Cell(val page: Int, val x: Int, val y: Int) : DropTarget()
    data class Dock(val slot: Int) : DropTarget()

    /** Auf ein Element fallen lassen: App -> neuer Ordner, Ordner -> hinzufügen. */
    data class Merge(val targetId: Long) : DropTarget()
    data class Action(val action: EditAction) : DropTarget()
    data object None : DropTarget()
}

enum class DragSource { HOME, DRAWER, FOLDER, WIDGETS }

/**
 * Was gezogen wird. [itemId] = -1 für neue Elemente (aus Menü oder Widget-Liste).
 * [kind] = "app", "folder" oder "widget"; [component] = App-Komponente,
 * eingebauter Widget-Typ ("tw_weather", "tw_search") oder Widget-Anbieter.
 */
data class DragInfo(
    val source: DragSource,
    val itemId: Long,
    val kind: String,
    val component: String,
    val spanX: Int,
    val spanY: Int,
    val provider: android.appwidget.AppWidgetProviderInfo? = null,
) {
    val isApp: Boolean get() = kind == "app"
    val isWidget: Boolean get() = kind == "widget"
    val isNew: Boolean get() = itemId < 0
}

/**
 * Wurzel-Layout: merkt sich die letzte Fingerposition und leitet während eines
 * Ziehvorgangs alle Berührungen an den [DragController] (TouchWiz DragLayer).
 */
class DragLayer(context: Context) : FrameLayout(context) {

    var controller: DragController? = null
    var lastX = 0f
        private set
    var lastY = 0f
        private set
    private var cancelSent = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastX = ev.x
        lastY = ev.y
        val c = controller
        if (c != null && c.isDragging) {
            if (!cancelSent) {
                // Kindern (Symbol, Seitenansicht) den laufenden Gestus wegnehmen.
                val cancel = MotionEvent.obtain(ev)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
                cancelSent = true
            }
            c.onTouch(ev)
            return true
        }
        cancelSent = false
        return super.dispatchTouchEvent(ev)
    }
}

/**
 * Darstellung des gezogenen Symbols. Ziel-Logik und Ablegen erledigt der [Listener].
 * Koordinaten sind DragLayer-Koordinaten; (cx, cy) ist die Mitte des gezogenen Bildes.
 */
class DragController(private val layer: DragLayer, private val listener: Listener) {

    interface Listener {
        fun onDragMove(x: Float, y: Float, cx: Float, cy: Float)
        fun onDragDrop(x: Float, y: Float, cx: Float, cy: Float, cancelled: Boolean)
    }

    var isDragging = false
        private set

    private var view: ImageView? = null
    private var offX = 0f
    private var offY = 0f
    private var halfW = 0f
    private var halfH = 0f

    fun start(bitmap: Bitmap, left: Float, top: Float) {
        if (isDragging) return
        offX = (layer.lastX - left).coerceIn(0f, bitmap.width.toFloat())
        offY = (layer.lastY - top).coerceIn(0f, bitmap.height.toFloat())
        halfW = bitmap.width / 2f
        halfH = bitmap.height / 2f
        val iv = ImageView(layer.context).apply {
            setImageBitmap(bitmap)
            alpha = 0.85f
            pivotX = offX
            pivotY = offY
            translationX = left
            translationY = top
            elevation = 24f
        }
        layer.addView(iv, FrameLayout.LayoutParams(bitmap.width, bitmap.height))
        iv.animate().scaleX(1.1f).scaleY(1.1f).setDuration(120).start()
        view = iv
        isDragging = true
        move(layer.lastX, layer.lastY)
    }

    fun onTouch(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> move(ev.x, ev.y)
            MotionEvent.ACTION_UP -> finish(ev.x, ev.y, cancelled = false)
            MotionEvent.ACTION_CANCEL -> finish(ev.x, ev.y, cancelled = true)
        }
    }

    private fun move(x: Float, y: Float) {
        val v = view ?: return
        v.translationX = x - offX
        v.translationY = y - offY
        listener.onDragMove(x, y, x - offX + halfW, y - offY + halfH)
    }

    private fun finish(x: Float, y: Float, cancelled: Boolean) {
        if (!isDragging) return
        isDragging = false
        view?.let { layer.removeView(it) }
        view = null
        listener.onDragDrop(x, y, x - offX + halfW, y - offY + halfH, cancelled)
    }
}
