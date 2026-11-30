package de.oxa.touchwiz.status

/** Height policy, independent of an Activity's potentially stale portrait configuration. */
object StatusBarGeometry {
    @JvmStatic fun height(systemInset: Int, cutoutTop: Int, observedHeight: Int, landscape: Boolean): Int =
        if (landscape) (if (observedHeight>0) observedHeight else systemInset).coerceAtLeast(0)
        else maxOf(systemInset,cutoutTop,observedHeight,0)
}
