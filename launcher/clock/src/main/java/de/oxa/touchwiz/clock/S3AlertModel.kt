package de.oxa.touchwiz.clock

import kotlin.math.hypot
import kotlin.math.min

/** Geometry of ClockPackage's AlarmAlert/AnalogClock/AlarmSlidingTab, independent of Android views. */
object S3AlertModel {
    /** Hour, minute and second rotation in degrees, as AnalogClock.onDraw. */
    fun angles(hour: Int, minute: Int, second: Int): FloatArray {
        val minutes = minute + second / 60f
        return floatArrayOf((hour % 12 + minutes / 60f) / 12f * 360f, minutes / 60f * 360f, second / 60f * 360f)
    }

    /** AnalogClock shrinks an oversized dial with min(width ratio, height ratio), never enlarges it. */
    fun dialScale(viewW: Float, viewH: Float, dialW: Float, dialH: Float): Float =
        if (viewW < dialW || viewH < dialH) min(viewW / dialW, viewH / dialH) else 1f

    /** GT-S7562 AlarmAlert.setClockDial 480x800 portrait: offset -28 source pixels for a 294px dial. */
    fun handOffsetY(dialWidth:Float):Float = -dialWidth*28f/294f

    /** Handle centres: one central dismiss handle, or about 50 dp from each edge on the 320 dp S Duos canvas. */
    fun handles(width: Float, snooze: Boolean): List<Float> =
        if (!snooze) listOf(width / 2f) else (width * 50f / 320f).let { listOf(it, width - it) }

    fun triggered(dx: Float, dy: Float, radius: Float): Boolean = hypot(dx, dy) > radius

    /** The original S Duos portrait composition is 320x533 dp. */
    fun scale(widthDp: Float, heightDp: Float): Float = min(widthDp / 320f, heightDp / 533f)
}
