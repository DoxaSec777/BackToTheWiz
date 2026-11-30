package de.oxa.touchwiz.clock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Calendar
import kotlin.math.hypot

/** S Duos AnalogClock: common intrinsic-size scaling, native hands and original portrait pivot. */
class S3AnalogClock(context: Context) : View(context) {
    private val dial = S3.d(context, "cp_alarm_clock_02")
    private val hourHand = S3.d(context, "cp_alarm_hour_00")
    private val minuteHand = S3.d(context, "cp_alarm_min_00")
    private val secondHand = S3.d(context, "cp_alarm_sec_00")
    private val tick = object : Runnable { override fun run() { invalidate(); postDelayed(this, 1000 - SystemClock.uptimeMillis() % 1000) } }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }
    private fun place(d: Drawable?, w: Int, h: Int, cx: Float, cy: Float) = d?.setBounds((cx - w / 2f).toInt(), (cy - h / 2f).toInt(), (cx + w / 2f).toInt(), (cy + h / 2f).toInt())
    override fun onDraw(canvas: Canvas) {
        val face=dial ?: return
        val dw=face.intrinsicWidth.takeIf { it>0 } ?: return
        val dh=face.intrinsicHeight.takeIf { it>0 } ?: return
        val scale=S3AlertModel.dialScale(width.toFloat(),height.toFloat(),dw.toFloat(),dh.toFloat())
        val cx=dw/2f;val cy=dh/2f
        canvas.save()
        canvas.translate((width-dw*scale)/2f,(height-dh*scale)/2f)
        canvas.scale(scale,scale)
        place(face,dw,dh,cx,cy);face.draw(canvas)
        val now=Calendar.getInstance()
        val angles=S3AlertModel.angles(now.get(Calendar.HOUR_OF_DAY),now.get(Calendar.MINUTE),now.get(Calendar.SECOND))
        val pivotY=cy+S3AlertModel.handOffsetY(dw.toFloat())
        for((hand,angle) in listOf(hourHand to angles[0],minuteHand to angles[1],secondHand to angles[2])) {
            hand ?: continue
            canvas.save();canvas.rotate(angle,cx,pivotY)
            place(hand,hand.intrinsicWidth,hand.intrinsicHeight,cx,pivotY);hand.draw(canvas)
            canvas.restore()
        }
        canvas.restore()
    }
}

/** AlarmSlidingTab: red dismiss and yellow snooze circles; drag outside the large circle to act. */
class S3SlidingTab(context: Context) : View(context) {
    enum class Kind { DISMISS, SNOOZE }
    var snooze = false
        set(v) { field = v; requestLayout(); invalidate() }
    var smart = false
    var onTrigger: ((Kind) -> Unit)? = null
    /** Size of one original xhdpi pixel on this display. */
    var unit = context.resources.displayMetrics.density / 2f
        set(v) { field = v; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val started = SystemClock.uptimeMillis()
    private var active: Kind? = null
    private var originX = 0f
    private var dragX = 0f
    private var dragY = 0f
    private var fired = false
    private val animate = object : Runnable { override fun run() { invalidate(); postDelayed(this, 100) } }
    init { isClickable = true; isFocusable = true; contentDescription = "Wecker beenden" }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(animate) }
    override fun onDetachedFromWindow() { removeCallbacks(animate); super.onDetachedFromWindow() }
    private fun icon(kind: Kind) = if (kind == Kind.DISMISS) S3.d(context, if (smart) "cp_smart_alarm_ic_jog_dismiss" else "cp_ic_jog_dismiss", "cp_ic_jog_dismiss")
        else S3.d(context, if (smart) "cp_smart_alarm_ic_jog_snooze" else "cp_ic_jog_snooze", "cp_ic_jog_snooze")
    private fun color(kind: Kind) = if (kind == Kind.DISMISS) 0xFFA81A0F.toInt() else 0xFFF6AE2F.toInt()
    private fun handles(): List<Pair<Kind, Float>> {
        val xs = S3AlertModel.handles(width.toFloat(), snooze)
        return if (snooze) listOf(Kind.DISMISS to xs[0], Kind.SNOOZE to xs[1]) else listOf(Kind.DISMISS to xs[0])
    }
    private val radius get() = 41f * unit
    private val target get() = 122f * unit
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), resolveSize((target * 2 + 20 * unit).toInt(), h))
    override fun onDraw(canvas: Canvas) {
        val cy = height / 2f
        val frame = ((SystemClock.uptimeMillis() - started) / 150 % 6).toInt()
        for ((kind, x) in handles()) {
            if (active != null && active != kind) continue
            val dragging = active == kind
            val hx = if (dragging) dragX else x
            val hy = if (dragging) dragY else cy
            if (dragging) {
                val near = (hypot(dragX - originX, dragY - cy) / target).coerceIn(0f, 1f)
                paint.color = if (near > .85f) color(kind) else 0xFF8A8A8A.toInt(); paint.strokeWidth = 4f * unit; paint.alpha = 255
                canvas.drawCircle(originX, cy, target, paint)
            } else {
                // Four animated arrows per direction, firmware arrow_left/right/snooze.
                val dirs = if (!snooze) listOf(-1, 1) else listOf(if (kind == Kind.DISMISS) 1 else -1)
                for (dir in dirs) for (i in 0 until 4) {
                    val key = if (kind == Kind.SNOOZE) "cp_arrow_snooze" else if (dir < 0) "cp_arrow_left" else "cp_arrow_right"
                    val arrow = S3.d(context, key) ?: continue
                    val ax = x + dir * (radius + 19f * unit + i * 21f * unit)
                    arrow.alpha = if (i == frame || i == frame - 1) 255 else 70
                    arrow.setBounds((ax - 9f * unit).toInt(), (cy - 14f * unit).toInt(), (ax + 9f * unit).toInt(), (cy + 14f * unit).toInt())
                    arrow.draw(canvas)
                }
            }
            paint.color = color(kind); paint.strokeWidth = 4f * unit; paint.alpha = 255
            canvas.drawCircle(hx, hy, radius, paint)
            icon(kind)?.let { val half = 38f * unit; it.setBounds((hx - half).toInt(), (hy - half).toInt(), (hx + half).toInt(), (hy + half).toInt()); it.draw(canvas) }
        }
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val cy = height / 2f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = handles().firstOrNull { (_, x) -> hypot(e.x - x, e.y - cy) <= radius * 1.4f } ?: return false
                active = hit.first; originX = hit.second; dragX = e.x; dragY = e.y; fired = false
                parent?.requestDisallowInterceptTouchEvent(true); invalidate(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                val kind = active ?: return false
                dragX = e.x; dragY = e.y; invalidate()
                if (!fired && S3AlertModel.triggered(e.x - originX, e.y - cy, target)) {
                    fired = true; performHapticFeedback(HapticFeedbackConstants.CONFIRM); onTrigger?.invoke(kind)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { active = null; invalidate(); return true }
        }
        return super.onTouchEvent(e)
    }
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(R_DISMISS, "Beenden"))
        if (snooze) info.addAction(AccessibilityNodeInfo.AccessibilityAction(R_SNOOZE, "Schlummern"))
    }
    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean = when (action) {
        R_DISMISS -> { onTrigger?.invoke(Kind.DISMISS); true }
        R_SNOOZE -> if (snooze) { onTrigger?.invoke(Kind.SNOOZE); true } else false
        AccessibilityNodeInfo.ACTION_CLICK -> { onTrigger?.invoke(Kind.DISMISS); true }
        else -> super.performAccessibilityAction(action, arguments)
    }
    private companion object { const val R_DISMISS = 0x53330001; const val R_SNOOZE = 0x53330002 }
}
