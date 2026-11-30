package de.oxa.touchwiz.ui

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import de.oxa.touchwiz.theme.TwFonts

/**
 * S Duos menus from the user's device photographs, not a themed AlertDialog/menu.
 * Call from the activity's main thread. Actions run only after the old window is removed.
 * Optional sd_* drawables come from the private firmware asset pipeline.
 */
class S3HomeMenus(private val activity: Activity, private val scale: Float) {
    private val session = HomeMenuSession()
    private var watching = false
    private var watchedAnchor: View? = null

    val isShowing: Boolean get() = session.isShowing

    private val attachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) { dismiss() }
    }

    private val layout = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) dismiss()
    }

    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStopped(owner: Activity) { if (owner === activity) dismiss() }
        override fun onActivityDestroyed(owner: Activity) { if (owner === activity) dismiss() }
        override fun onActivityCreated(owner: Activity, state: Bundle?) = Unit
        override fun onActivityStarted(owner: Activity) = Unit
        override fun onActivityResumed(owner: Activity) = Unit
        override fun onActivityPaused(owner: Activity) = Unit
        override fun onActivitySaveInstanceState(owner: Activity, state: Bundle) = Unit
    }

    fun showHome(canAddPage: Boolean, onAction: (HomeMenuAction) -> Unit) {
        dismiss()
        if (!canShow()) return
        val frame = visibleFrame() ?: return
        val margin = px(16f)
        val width = minOf(frame.width() - 2 * margin, rawPx(480f))
        val maxHeight = frame.height() - 2 * margin
        if (width <= 0 || maxHeight <= 0) return

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        val handle = session.present {
            dialog.setOnDismissListener(null)
            try { dialog.dismiss() } finally { stopWatching() }
        }
        dialog.setOnDismissListener {
            if (session.dismissed(handle)) stopWatching()
        }

        val panel = verticalPanel().apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xEB09283A.toInt(), 0xEF071D2B.toInt()),
            ).apply { setStroke(hairline(), 0xA45E8294.toInt()) }
            setPadding(hairline(), hairline(), hairline(), hairline())
        }
        panel.addView(label(HomeMenuModel.title, 20f).apply {
            setPadding(px(16f), 0, px(16f), 0)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFF0BB5F0.toInt(), 0xFF0088C2.toInt()),
            ).apply { setStroke(hairline(), 0xA746D1FA.toInt()) }
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, rowParams())

        val entries = HomeMenuModel.homeEntries(canAddPage)
        panel.addView(row(entries.first(), handle, onAction, home = true, last = false), rowParams())
        panel.addView(label(HomeMenuModel.sectionCaption, 14f).apply {
            setPadding(px(16f), 0, px(16f), 0)
            setTextColor(0xFFE1ECF3.toInt())
            setBackgroundColor(0xC26791AA.toInt())
            if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(20f)))
        entries.drop(1).forEachIndexed { index, entry ->
            if (index > 0) panel.addView(divider(), dividerParams())
            panel.addView(row(entry, handle, onAction, home = true, last = index == entries.size - 2), rowParams())
        }

        val content = scroll(panel)
        content.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST),
        )
        dialog.setContentView(content)
        val window = dialog.window ?: run { dismiss(); return }
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.attributes = window.attributes.apply {
            dimAmount = 0.18f
            windowAnimations = 0
            gravity = Gravity.CENTER
        }
        startWatching()
        try {
            dialog.show()
            window.setLayout(width, content.measuredHeight.coerceAtMost(maxHeight))
        } catch (_: WindowManager.BadTokenException) {
            dismiss()
        } finally {
            if (!dialog.isShowing) dismiss()
        }
    }

    fun showOptions(anchor: View, bottomInsetPx: Int, onAction: (HomeMenuAction) -> Unit) {
        dismiss()
        if (!canShow() || !anchor.isAttachedToWindow || anchor.windowToken == null) return
        val frame = visibleFrame() ?: return
        val panel = verticalPanel()
        val content = scroll(panel).apply {
            background = drawable("sd_menu_panel") ?: GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xFC111B22.toInt(), 0xFC030C12.toInt()),
            ).apply { setStroke(hairline(), 0xAD71818A.toInt()) }
            setPadding(hairline(), hairline(), hairline(), hairline())
        }
        val popup = PopupWindow(content, px(308f), LinearLayout.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            isTouchable = true
            isClippingEnabled = true
            if (Build.VERSION.SDK_INT >= 29) setIsClippedToScreen(true)
            overlapAnchor = false
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            animationStyle = 0
            enterTransition = null
            exitTransition = null
            elevation = 0f
        }
        val handle = session.present {
            popup.setOnDismissListener(null)
            try { popup.dismiss() } finally { stopWatching() }
        }
        popup.setOnDismissListener {
            if (session.dismissed(handle)) stopWatching()
        }
        HomeMenuModel.optionsEntries.forEachIndexed { index, entry ->
            if (index > 0) panel.addView(divider(), dividerParams())
            panel.addView(row(entry, handle, onAction, home = false, last = false), rowParams())
        }
        val visible = HomeMenuRect(frame.left, frame.top, frame.right, frame.bottom)
        val initial = HomeMenuGeometry.popup(visible, windowBottom(), px(308f), Int.MAX_VALUE, bottomInsetPx, px(8f))
            ?: run { dismiss(); return }
        content.measure(
            View.MeasureSpec.makeMeasureSpec(initial.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val placement = HomeMenuGeometry.popup(visible, windowBottom(), initial.width, content.measuredHeight, bottomInsetPx, px(8f))
            ?: run { dismiss(); return }
        popup.width = placement.width
        popup.height = placement.height
        val location = IntArray(2)
        anchor.getLocationOnScreen(location)
        startWatching(anchor)
        try {
            // The dropdown API converts anchor-relative offsets to the correct window origin,
            // including a non-zero task/status-bar origin. No display-size assumption is needed.
            popup.showAsDropDown(anchor, placement.x - location[0], placement.y - location[1] - anchor.height, Gravity.LEFT)
        } catch (_: WindowManager.BadTokenException) {
            dismiss()
        } finally {
            if (!popup.isShowing) dismiss()
        }
    }

    /** Also releases all lifecycle/attachment listeners. Safe to call repeatedly or from onStop. */
    fun dismiss(): Boolean {
        return try { session.dismiss() } finally { stopWatching() }
    }

    private fun row(
        entry: HomeMenuEntry,
        handle: HomeMenuSession.Window,
        onAction: (HomeMenuAction) -> Unit,
        home: Boolean,
        last: Boolean,
    ): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isEnabled = entry.enabled
        isFocusable = entry.enabled
        isClickable = entry.enabled
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = entry.label
        val base = if (home) drawable(if (last) "sd_dialog_bottom" else "sd_dialog_middle") else null
        val pressed = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0xAA31759A.toInt()))
            addState(intArrayOf(android.R.attr.state_focused), ColorDrawable(0x7731759A))
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
        background = if (base != null) LayerDrawable(arrayOf(base, pressed)) else pressed
        setPadding(px(if (home) 16f else 12f), 0, px(12f), 0)
        if (!home) {
            addView(ImageView(activity).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageDrawable(drawable(iconKey(entry.action)))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(px(28f), px(28f)))
        }
        addView(label(entry.label, 20f).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if (!entry.enabled) setTextColor(0x708FAAB8)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
            if (!home) leftMargin = px(12f)
        })
        setOnClickListener {
            if (entry.enabled) session.select(handle, entry.action, onAction)
        }
    }

    private fun iconKey(action: HomeMenuAction): String = when (action) {
        HomeMenuAction.EDIT_PAGES -> "sd_menu_edit"
        HomeMenuAction.CREATE_FOLDER -> "sd_menu_folder"
        HomeMenuAction.SEARCH -> "sd_menu_search"
        HomeMenuAction.SETTINGS -> "sd_menu_settings"
        else -> ""
    }

    private fun label(value: String, sizeDp: Float) = TextView(activity).apply {
        text = value
        typeface = TwFonts.regular(activity)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp * scale)
        setTextColor(0xFFE4F1FA.toInt())
        gravity = Gravity.CENTER_VERTICAL
        setSingleLine(true)
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun verticalPanel() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun scroll(panel: View) = ScrollView(activity).apply {
        isFillViewport = false
        isVerticalScrollBarEnabled = false
        addView(panel, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }
    private fun rowParams() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(48f))
    private fun dividerParams() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, hairline())
    private fun divider() = View(activity).apply { background = drawable("sd_menu_divider") ?: ColorDrawable(0x555B7888) }
    private fun px(value: Float) = (value * scale * activity.resources.displayMetrics.density + 0.5f).toInt().coerceAtLeast(1)
    private fun rawPx(value: Float) = (value * activity.resources.displayMetrics.density + 0.5f).toInt().coerceAtLeast(1)
    private fun hairline() = px(0.5f)

    private fun drawable(key: String): Drawable? {
        if (key.isEmpty()) return null
        val id = activity.resources.getIdentifier(key, "drawable", activity.packageName)
        return if (id == 0) null else activity.resources.getDrawable(id, activity.theme).mutate()
    }

    private fun canShow() = !activity.isFinishing && !activity.isDestroyed && activity.window.decorView.isAttachedToWindow

    private fun visibleFrame(): Rect? {
        val decor = activity.window.decorView
        val location = IntArray(2)
        decor.getLocationOnScreen(location)
        val frame = Rect()
        decor.getWindowVisibleDisplayFrame(frame)
        val window = Rect(location[0], location[1], location[0] + decor.width, location[1] + decor.height)
        return if (frame.intersect(window) && !frame.isEmpty) frame else null
    }

    @Suppress("DEPRECATION")
    private fun windowBottom(): Int {
        if (Build.VERSION.SDK_INT >= 30) return activity.windowManager.currentWindowMetrics.bounds.bottom
        val decor = activity.window.decorView
        val location = IntArray(2)
        decor.getLocationOnScreen(location)
        val drawsBehindNavigation = decor.systemUiVisibility and View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION != 0
        val excludedNavigation = if (drawsBehindNavigation) 0 else decor.rootWindowInsets?.stableInsetBottom ?: 0
        return location[1] + decor.height + excludedNavigation
    }

    private fun startWatching(anchor: View? = null) {
        if (watching) return
        watching = true
        activity.application.registerActivityLifecycleCallbacks(lifecycle)
        activity.window.decorView.addOnAttachStateChangeListener(attachment)
        activity.window.decorView.addOnLayoutChangeListener(layout)
        watchedAnchor = anchor?.takeUnless { it === activity.window.decorView }
        watchedAnchor?.addOnAttachStateChangeListener(attachment)
    }

    private fun stopWatching() {
        if (!watching) return
        watching = false
        activity.application.unregisterActivityLifecycleCallbacks(lifecycle)
        activity.window.decorView.removeOnAttachStateChangeListener(attachment)
        activity.window.decorView.removeOnLayoutChangeListener(layout)
        watchedAnchor?.removeOnAttachStateChangeListener(attachment)
        watchedAnchor = null
    }
}
