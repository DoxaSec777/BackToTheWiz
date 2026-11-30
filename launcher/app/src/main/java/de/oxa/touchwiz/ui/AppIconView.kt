package de.oxa.touchwiz.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import de.oxa.touchwiz.apps.AppEntry
import de.oxa.touchwiz.apps.IconLoader
import de.oxa.touchwiz.core.Profile
import de.oxa.touchwiz.theme.TwFonts

/**
 * Ein Symbol mit Beschriftung im S3-Stil: Symbol (mit Schatten), darunter
 * weißer Text (Roboto) mit dunklem Schatten, oben zentriert.
 */
class AppIconView(
    context: Context,
    private val profile: Profile,
    private val icons: IconLoader,
    private val iconDp: Float,
    private val shadow: Boolean,
    private val singleLine: Boolean,
) : LinearLayout(context) {

    val image = ImageView(context)
    val label = TextView(context)

    var entry: AppEntry? = null
        private set

    init {
        orientation = VERTICAL
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        setPadding(0, context.px(profile.iconPadTop), 0, 0)
        isClickable = true
        isFocusable = true
        background = pressedBackground(context)

        val outer = icons.outerPx(iconDp, shadow)
        image.scaleType = ImageView.ScaleType.FIT_CENTER
        addView(image, LayoutParams(outer, outer))

        label.apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, profile.labelSize)
            typeface = TwFonts.regular(context)
            setShadowLayer(
                context.pxF(profile.labelShadowRadius),
                0f,
                context.pxF(profile.labelShadowDy),
                0xDD000000.toInt(),
            )
            ellipsize = TextUtils.TruncateAt.END
            maxLines = if (singleLine) 1 else 2
            includeFontPadding = false
        }
        addView(
            label,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.px(profile.drawablePad)
            },
        )
    }

    private fun pressedBackground(ctx: Context): StateListDrawable {
        val pressed = GradientDrawable().apply {
            cornerRadius = ctx.pxF(6f)
            setColor(0x553EA8FF)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
        }
    }

    fun bind(e: AppEntry?) {
        entry = e
        image.setImageDrawable(null)
        image.setPadding(0, 0, 0, 0)
        image.tag = e?.component
        contentDescription = e?.label
        if (e == null) {
            label.text = ""
            return
        }
        label.text = e.label
        icons.load(e, iconDp, shadow) { component, drawable ->
            if (image.tag == component) image.setImageDrawable(drawable)
        }
    }

    /** Für Schaltflächen ohne App (Menü-Taste der Dockleiste) und Ordner. */
    fun bindRaw(d: Drawable, text: String, padForShadow: Boolean = false) {
        entry = null
        image.tag = null
        val pad = if (padForShadow && shadow) icons.shadowPad() else 0
        image.setPadding(pad, pad, pad, pad)
        image.setImageDrawable(d)
        label.text = text
        contentDescription = text
    }
}
