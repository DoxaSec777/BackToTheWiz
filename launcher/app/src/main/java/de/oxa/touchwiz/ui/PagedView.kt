package de.oxa.touchwiz.ui

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Horizontal blätterbare Seiten (ohne Schleife), wie der TouchWiz-Startbildschirm.
 * Wischen zieht die Seite mit, Loslassen rastet auf die nächste Seite ein.
 */
class PagedView(context: Context) : ViewGroup(context) {

    var onPageChanged: ((Int) -> Unit)? = null

    /** Bildlaufanteil 0..1 über alle Seiten (für den mitlaufenden Hintergrund). */
    var onScrollFraction: ((Float) -> Unit)? = null

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        val max = maxScroll()
        onScrollFraction?.invoke(if (max > 0) (l.toFloat() / max).coerceIn(0f, 1f) else 0.5f)
    }

    var page: Int = 0
        private set

    private val scroller = OverScroller(context)
    private val config = ViewConfiguration.get(context)
    private val slop = config.scaledPagingTouchSlop
    private val minFling = config.scaledMinimumFlingVelocity
    private val maxFling = config.scaledMaximumFlingVelocity

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var dragging = false
    private var tracker: VelocityTracker? = null
    private var pendingPage = -1

    val pageCount: Int get() = childCount

    fun setPages(views: List<View>, initialPage: Int) {
        removeAllViews()
        views.forEach { addView(it) }
        page = initialPage.coerceIn(0, (views.size - 1).coerceAtLeast(0))
        pendingPage = page
        requestLayout()
        invalidate()
    }

    fun snapTo(target: Int, animate: Boolean = true) {
        if (pageCount == 0) return
        val t = target.coerceIn(0, pageCount - 1)
        val changed = t != page
        page = t
        if (width == 0) {
            pendingPage = t
            return
        }
        val dest = t * width
        // Eine ausstehende Layout-Position (setPages) darf das Ziel nicht überschreiben.
        pendingPage = -1
        if (animate) {
            scroller.startScroll(scrollX, 0, dest - scrollX, 0, 300)
            postInvalidateOnAnimation()
        } else {
            scroller.abortAnimation()
            scrollTo(dest, 0)
        }
        if (changed) onPageChanged?.invoke(page)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        for (i in 0 until childCount) {
            getChildAt(i).measure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = width
        for (i in 0 until childCount) {
            getChildAt(i).layout(i * w, 0, i * w + w, height)
        }
        if (pendingPage >= 0 && w > 0) {
            scrollTo(pendingPage * w, 0)
            pendingPage = -1
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, 0)
            postInvalidateOnAnimation()
        }
    }

    private fun maxScroll(): Int = ((pageCount - 1).coerceAtLeast(0)) * width

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                lastX = ev.x
                dragging = false
                if (!scroller.isFinished) {
                    // Laufenden Einrast-Vorgang abbrechen und direkt übernehmen.
                    scroller.abortAnimation()
                    dragging = true
                    startTracking(ev)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (abs(dx) > slop && abs(dx) > abs(dy)) {
                    dragging = true
                    lastX = ev.x
                    startTracking(ev)
                    return true
                }
            }
        }
        return false
    }

    private fun startTracking(ev: MotionEvent) {
        if (tracker == null) tracker = VelocityTracker.obtain()
        tracker?.addMovement(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!dragging) return false
        tracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = lastX - ev.x
                lastX = ev.x
                val target = (scrollX + dx).coerceIn(0f, maxScroll().toFloat())
                scrollTo(target.roundToInt(), 0)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val t = tracker
                t?.computeCurrentVelocity(1000, maxFling.toFloat())
                val vx = t?.xVelocity ?: 0f
                val base = if (width > 0) scrollX.toFloat() / width else page.toFloat()
                val target = when {
                    abs(vx) > minFling && vx < 0 -> kotlin.math.floor(base).toInt() + 1
                    abs(vx) > minFling && vx > 0 -> kotlin.math.ceil(base).toInt() - 1
                    else -> base.roundToInt()
                }
                snapTo(target)
                t?.recycle()
                tracker = null
                dragging = false
            }
        }
        return true
    }
}
