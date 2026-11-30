package de.oxa.touchwiz.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import de.oxa.touchwiz.R
import de.oxa.touchwiz.core.Profile

enum class EditAction { CREATE_PAGE, CREATE_FOLDER, APP_INFO, REMOVE, UNINSTALL }

/**
 * TouchWiz-Bearbeitungsleiste (HomeEditBar): erscheint beim Ziehen oben,
 * Ziele leuchten auf (blauer bzw. bei Löschen roter Schein), Symbol wechselt auf „focus“.
 */
class EditBar(context: Context, private val profile: Profile) : LinearLayout(context) {

    private val cells = LinkedHashMap<EditAction, FrameLayout>()
    private var hover: EditAction? = null

    init {
        orientation = HORIZONTAL
        setBackgroundResource(R.drawable.toolbar_bg)
        visibility = GONE
        alpha = 0f
    }

    private fun spec(a: EditAction): Triple<Int, Int, Int> = when (a) {
        EditAction.CREATE_PAGE -> Triple(R.string.edit_create_page, R.drawable.toolbar_ic_create_page_normal, R.drawable.toolbar_ic_create_page_focus)
        EditAction.CREATE_FOLDER -> Triple(R.string.edit_create_folder, R.drawable.toolbar_ic_create_folder_normal, R.drawable.toolbar_ic_create_folder_focus)
        EditAction.APP_INFO -> Triple(R.string.menu_app_info, R.drawable.toolbar_ic_info_normal, R.drawable.toolbar_ic_info_focus)
        EditAction.REMOVE -> Triple(R.string.menu_remove, R.drawable.toolbar_ic_delete_normal, R.drawable.toolbar_ic_delete_focus)
        EditAction.UNINSTALL -> Triple(R.string.edit_uninstall, R.drawable.toolbar_ic_delete_normal, R.drawable.toolbar_ic_delete_focus)
    }

    private fun isDestructive(a: EditAction) = a == EditAction.REMOVE || a == EditAction.UNINSTALL

    fun show(actions: List<EditAction>) {
        removeAllViews()
        cells.clear()
        hover = null
        val iconPx = context.px(36f * profile.scale)
        for (a in actions) {
            val (label, normal, focus) = spec(a)
            val icon = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_selected), context.getDrawable(focus))
                addState(intArrayOf(), context.getDrawable(normal))
            }
            val glow = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_selected),
                    context.getDrawable(if (isDestructive(a)) R.drawable.glow_delete_top else R.drawable.glow_normal_top),
                )
            }
            val column = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(ImageView(context).apply { setImageDrawable(icon) }, LayoutParams(iconPx, iconPx))
                addView(
                    TextView(context).apply {
                        text = context.getString(label)
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_DIP, profile.labelSize)
                        setShadowLayer(context.pxF(1f), 0f, context.pxF(1f), Color.BLACK)
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
            val cell = FrameLayout(context).apply {
                background = glow
                addView(
                    column,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER,
                    ),
                )
            }
            cells[a] = cell
            addView(cell, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        visibility = VISIBLE
        animate().cancel()
        translationY = -context.pxF(50f * profile.scale)
        animate().alpha(1f).translationY(0f).setDuration(200).start()
    }

    fun hide() {
        if (visibility != VISIBLE) return
        setHover(null)
        animate().cancel()
        animate().alpha(0f).translationY(-context.pxF(50f * profile.scale)).setDuration(150)
            .withEndAction { visibility = GONE }.start()
    }

    /** Aktion unter (x, y) in Koordinaten dieser Leiste. */
    fun actionAt(x: Float, y: Float): EditAction? {
        if (y < 0 || y > height) return null
        for ((a, cell) in cells) {
            if (x >= cell.left && x < cell.right) return a
        }
        return null
    }

    fun setHover(a: EditAction?) {
        if (a == hover) return
        hover = a
        for ((action, cell) in cells) cell.isSelected = action == a
    }

    val isActive: Boolean get() = visibility == View.VISIBLE
}
