package de.oxa.touchwiz.widgets

import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import de.oxa.touchwiz.R
import de.oxa.touchwiz.core.Profile
import de.oxa.touchwiz.ui.px

/**
 * S3-Google-Suchleiste (GoogleSearchWidget, 4x1): Rahmen „search_frame“, Google-Schriftzug
 * links, Mikrofon rechts – Maße aus layout/search_widget.xml (46 dp hoch).
 */
class SearchBarView(
    context: Context,
    profile: Profile,
    onSearch: () -> Unit,
    onVoice: () -> Unit,
) : FrameLayout(context) {

    init {
        val s = profile.scale
        contentDescription = context.getString(R.string.widget_search)
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundResource(R.drawable.gs_search_frame)
        }
        val google = FrameLayout(context).apply {
            isClickable = true
            setOnClickListener { onSearch() }
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.gs_hint_google)
                    scaleType = ImageView.ScaleType.FIT_START
                },
                LayoutParams(context.px(67f * s), context.px(27f * s), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                    leftMargin = context.px(11f * s)
                },
            )
        }
        bar.addView(google, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        val voice = FrameLayout(context).apply {
            isClickable = true
            contentDescription = context.getString(R.string.widget_voice_search)
            setOnClickListener { onVoice() }
            addView(
                ImageView(context).apply { setImageResource(R.drawable.gs_voice) },
                LayoutParams(context.px(15f * s), context.px(27f * s), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    rightMargin = context.px(11f * s)
                },
            )
        }
        bar.addView(voice, LinearLayout.LayoutParams(context.px(35f * s), LinearLayout.LayoutParams.MATCH_PARENT))
        addView(
            bar,
            LayoutParams(LayoutParams.MATCH_PARENT, context.px(46f * s), Gravity.CENTER_VERTICAL).apply {
                leftMargin = context.px(4f * s)
                rightMargin = context.px(4f * s)
            },
        )
    }
}
