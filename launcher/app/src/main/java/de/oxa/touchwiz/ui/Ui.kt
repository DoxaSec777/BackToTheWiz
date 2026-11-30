package de.oxa.touchwiz.ui

import android.content.Context
import android.view.View

/** dp (Profilwert) -> Pixel dieses Geräts. */
fun Context.px(dp: Float): Int = (dp * resources.displayMetrics.density + 0.5f).toInt()

fun Context.pxF(dp: Float): Float = dp * resources.displayMetrics.density

fun View.setLayoutSize(w: Int, h: Int) {
    val lp = layoutParams ?: return
    lp.width = w
    lp.height = h
    layoutParams = lp
}
