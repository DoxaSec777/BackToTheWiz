package de.oxa.touchwiz.ui

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import de.oxa.touchwiz.R
import de.oxa.touchwiz.apps.AppEntry
import de.oxa.touchwiz.apps.AppRepo
import de.oxa.touchwiz.apps.IconLoader
import de.oxa.touchwiz.core.GridSpec
import de.oxa.touchwiz.core.Item
import de.oxa.touchwiz.core.Profile
import de.oxa.touchwiz.theme.TwFonts
import kotlin.math.ceil

/**
 * Geöffneter Ordner (layout/user_folder.xml): dunkle Tafel „folder_bg“, Name oben
 * (antippen = umbenennen), Raster 4 Spalten à 74x94 dp, „+“ zum Hinzufügen von Apps.
 */
class FolderPanel(
    context: Context,
    private val profile: Profile,
    private val icons: IconLoader,
    private val repo: AppRepo,
    private val listener: Listener,
) : FrameLayout(context) {

    interface Listener {
        fun onLaunch(entry: AppEntry)
        fun onFolderItemLongPress(item: Item, view: View)
        fun onFolderRename(folder: Item)
        fun onFolderAddApps(folder: Item)
        fun onFolderClosed()
    }

    var folder: Item? = null
        private set
    val isOpen: Boolean get() = visibility == VISIBLE

    private val panel = LinearLayout(context)
    private val title = TextView(context)
    private val scroll = ScrollView(context)
    private val s = profile.scale
    private val grid = GridSpec(
        cols = 4, rows = 1,
        cellW = 74f * s, cellH = 94f * s, gapX = 0f, gapY = 0f, left = 0f, top = 0f,
    )

    init {
        visibility = GONE
        setBackgroundColor(0x99000000.toInt())
        isClickable = true
        panel.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.folder_bg)
            isClickable = true
        }
        title.apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f * s)
            typeface = TwFonts.regular(context)
            gravity = Gravity.CENTER
            setPadding(context.px(10f * s), context.px(10f * s), context.px(10f * s), context.px(10f * s))
            isClickable = true
            setOnClickListener { folder?.let { listener.onFolderRename(it) } }
        }
        panel.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        scroll.isVerticalScrollBarEnabled = false
        panel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(panel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Antippen außerhalb der Tafel schließt den Ordner.
        if (event.actionMasked == MotionEvent.ACTION_UP) close()
        return true
    }

    fun open(f: Item, content: List<Item>) {
        folder = f
        title.text = f.title.ifEmpty { context.getString(R.string.folder_default_name) }
        val total = content.size + 1 // + Schaltfläche
        val rows = ceil(total / grid.cols.toDouble()).toInt().coerceAtLeast(1)
        val cell = CellLayout(context, grid.copy(rows = rows)).apply {
            isLongClickable = false
            isClickable = false
        }
        content.forEachIndexed { i, item ->
            val e = repo.find(item.component) ?: return@forEachIndexed
            val v = AppIconView(context, profile, icons, profile.iconSize, shadow = false, singleLine = false)
            v.bind(e)
            v.setOnClickListener {
                close()
                listener.onLaunch(e)
            }
            v.setOnLongClickListener {
                listener.onFolderItemLongPress(item, v)
                true
            }
            cell.place(v, i % grid.cols, i / grid.cols)
        }
        val add = FrameLayout(context).apply {
            isClickable = true
            contentDescription = context.getString(R.string.folder_add_apps)
            setOnClickListener { listener.onFolderAddApps(f) }
            addView(
                ImageView(context).apply { setImageResource(R.drawable.folder_btn_plus) },
                LayoutParams(context.px(profile.iconSize), context.px(profile.iconSize), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply {
                    topMargin = context.px(9f * s)
                },
            )
        }
        val n = content.size
        cell.place(add, n % grid.cols, n / grid.cols)
        val w = context.px(grid.cols * grid.cellW)
        val maxRows = 4
        val h = context.px(minOf(rows, maxRows) * grid.cellH + 8f * s)
        scroll.removeAllViews()
        scroll.addView(cell, LayoutParams(w, context.px(rows * grid.cellH)))
        scroll.layoutParams = LinearLayout.LayoutParams(w, h)
        if (!isOpen) {
            visibility = VISIBLE
            alpha = 0f
            panel.scaleX = 0.8f
            panel.scaleY = 0.8f
            animate().alpha(1f).setDuration(160).start()
            panel.animate().scaleX(1f).scaleY(1f).setDuration(180).start()
        }
    }

    fun close(animate: Boolean = true) {
        if (!isOpen) return
        val done = {
            visibility = GONE
            folder = null
            listener.onFolderClosed()
        }
        if (!animate) {
            done()
            return
        }
        animate().alpha(0f).setDuration(140).withEndAction { done() }.start()
    }
}
