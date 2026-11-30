package de.oxa.touchwiz.ui

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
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
import de.oxa.touchwiz.apps.AppEntry
import de.oxa.touchwiz.apps.IconLoader
import de.oxa.touchwiz.core.GridSpec
import de.oxa.touchwiz.core.Profile
import de.oxa.touchwiz.core.TwCore
import de.oxa.touchwiz.theme.TwFonts
import java.util.Locale

/** Eintrag der Widget-Liste: eingebautes TouchWiz-Widget oder System-Widget. */
data class WidgetEntry(
    val label: String,
    val spanX: Int,
    val spanY: Int,
    /** "tw_weather", "tw_search" oder null für System-Widgets */
    val builtin: String?,
    val provider: AppWidgetProviderInfo?,
)

/**
 * Anwendungsmenü (TouchWiz „Apps | Widgets“): Registerkarten oben, paginiertes Raster
 * 4x5 für Apps bzw. 2x3 für Widgets, Seitenanzeige. Langdruck zieht auf den Startbildschirm.
 */
class AppDrawer(
    context: Context,
    private val profile: Profile,
    private val icons: IconLoader,
    private val listener: Listener,
) : FrameLayout(context) {

    interface Listener {
        fun onLaunch(entry: AppEntry)
        fun onLongPress(entry: AppEntry, view: View)
        fun onWidgetLongPress(entry: WidgetEntry, view: View)
    }

    private val appsPager = PagedView(context)
    private val widgetsPager = PagedView(context)
    private val indicator = PageIndicator(context, profile.indicatorSize, profile.indicatorGap)
    private val tabApps = tab(R.string.tab_apps)
    private val tabWidgets = tab(R.string.tab_widgets)
    private val downloadButton = ImageView(context)
    private var allApps: List<AppEntry> = emptyList()
    private var downloadedOnly = false
    private var showingWidgets = false
    private var widgetEntries: List<WidgetEntry> = emptyList()

    /** Keep the wallpaper visible while hiding the actual home icons/widgets/dock. */
    var onOpenChanged: ((Boolean) -> Unit)? = null

    val isOpen: Boolean get() = visibility == VISIBLE

    init {
        visibility = GONE
        alpha = 0f
        // Original TouchWiz: Wallpaper remains visible with only 15% darkening.
        // The activity hides HomeScreen separately; it must not ghost through this layer.
        setBackgroundColor(0x26000000)

        val tabs = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(tabApps, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(tabDivider(), LinearLayout.LayoutParams(context.px(profile.scale), context.px(24f * profile.scale)))
            addView(tabWidgets, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(tabDivider(), LinearLayout.LayoutParams(context.px(profile.scale), context.px(24f * profile.scale)))
            downloadButton.apply {
                contentDescription = context.getString(R.string.downloaded_apps)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                val pad = context.px(12f * profile.scale)
                setPadding(pad, 0, pad, 0)
                setImageDrawable(StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), context.getDrawable(R.drawable.sd_download_pressed))
                    addState(intArrayOf(android.R.attr.state_selected), context.getDrawable(R.drawable.sd_download_pressed))
                    addState(intArrayOf(), context.getDrawable(R.drawable.sd_download))
                })
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    downloadedOnly = !downloadedOnly
                    isSelected = downloadedOnly
                    render(allApps)
                }
            }
            addView(downloadButton, LinearLayout.LayoutParams(context.px(54f * profile.scale), ViewGroup.LayoutParams.MATCH_PARENT))
        }
        addView(tabs, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.px(profile.menuTitleH)))
        val divider = View(context).apply { setBackgroundColor(0x70FFFFFF) }
        addView(
            divider,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.px(1f)).apply {
                topMargin = context.px(profile.menuTitleH)
            },
        )
        for (p in listOf(appsPager, widgetsPager)) {
            addView(
                p,
                LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    topMargin = context.px(profile.menuTitleH)
                },
            )
        }
        addView(
            indicator,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.px(profile.indicatorSize)).apply {
                topMargin = context.px(profile.menuIndicatorTop)
            },
        )
        appsPager.onPageChanged = { p -> if (!showingWidgets) indicator.update(appsPager.pageCount, p, -1) }
        widgetsPager.onPageChanged = { p -> if (showingWidgets) indicator.update(widgetsPager.pageCount, p, -1) }
        tabApps.setOnClickListener { showTab(false) }
        tabWidgets.setOnClickListener { showTab(true) }
        showTab(false)
    }

    private fun tabDivider() = View(context).apply { setBackgroundColor(0x707AB8DA) }

    private fun tab(text: Int) = TextView(context).apply {
        this.text = context.getString(text)
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor("#FFF3F9FD"))
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, profile.menuTabText)
        typeface = TwFonts.regular(context)
        isClickable = true
    }

    private fun showTab(widgets: Boolean) {
        showingWidgets = widgets
        tabApps.setBackgroundResource(if (widgets) R.drawable.tw_tab_unselected_bar_holo else R.drawable.tw_tab_selected_bar_holo)
        tabWidgets.setBackgroundResource(if (widgets) R.drawable.tw_tab_selected_bar_holo else R.drawable.tw_tab_unselected_bar_holo)
        tabApps.alpha = if (widgets) 0.6f else 1f
        tabWidgets.alpha = if (widgets) 1f else 0.6f
        appsPager.visibility = if (widgets) GONE else VISIBLE
        widgetsPager.visibility = if (widgets) VISIBLE else GONE
        downloadButton.visibility = if (widgets) INVISIBLE else VISIBLE
        if (widgets && widgetsPager.pageCount == 0) renderWidgets()
        val p = if (widgets) widgetsPager else appsPager
        indicator.update(p.pageCount, p.page, -1)
    }

    fun render(apps: List<AppEntry>) {
        allApps = apps
        val visible = if (downloadedOnly) apps.filter {
            it.info.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0
        } else apps
        val perPage = (profile.menu.cols * profile.menu.rows).coerceAtLeast(1)
        val chunks = visible.chunked(perPage).ifEmpty { listOf(emptyList()) }
        val pages = chunks.map { chunk ->
            CellLayout(context, profile.menu).also { cell ->
                chunk.forEachIndexed { i, e ->
                    val x = i % profile.menu.cols
                    val y = i / profile.menu.cols
                    val v = AppIconView(
                        context, profile, icons,
                        iconDp = profile.iconSize, shadow = false, singleLine = false,
                    ).also { icon ->
                        icon.bind(e)
                        icon.setOnClickListener { listener.onLaunch(e) }
                        icon.setOnLongClickListener {
                            listener.onLongPress(e, icon)
                            true
                        }
                    }
                    cell.place(v, x, y)
                }
            }
        }
        val keep = appsPager.page.coerceIn(0, pages.size - 1)
        appsPager.setPages(pages, keep)
        // Widget-Liste beim nächsten Öffnen der Registerkarte neu aufbauen (Pakete können sich ändern).
        widgetsPager.setPages(emptyList(), 0)
        if (showingWidgets) renderWidgets()
        val p = if (showingWidgets) widgetsPager else appsPager
        indicator.update(p.pageCount, p.page, -1)
    }

    /** Eingebaute S3-Widgets + alle System-Widgets, Zellenbedarf aus der Mindestgröße. */
    private fun loadWidgets(): List<WidgetEntry> {
        val list = ArrayList<WidgetEntry>()
        list.add(WidgetEntry(context.getString(R.string.widget_weather_clock), 4, 2, "tw_weather", null))
        list.add(WidgetEntry(context.getString(R.string.widget_search), 4, 1, "tw_search", null))
        val awm = AppWidgetManager.getInstance(context)
        val d = resources.displayMetrics.density
        val g = profile.home
        val providers = runCatching { awm.installedProviders }.getOrDefault(emptyList())
        val sys = providers.map { info ->
            var sx = TwCore.widgetCells(info.minWidth / d, g.cellW, g.gapX, g.cols)
            var sy = TwCore.widgetCells(info.minHeight / d, g.cellH, g.gapY, g.rows)
            if (Build.VERSION.SDK_INT >= 31) {
                if (info.targetCellWidth > 0) sx = info.targetCellWidth.coerceIn(1, g.cols)
                if (info.targetCellHeight > 0) sy = info.targetCellHeight.coerceIn(1, g.rows)
            }
            WidgetEntry(info.loadLabel(context.packageManager) ?: "", sx, sy, null, info)
        }.sortedBy { it.label.lowercase(Locale.getDefault()) }
        list.addAll(sys)
        return list
    }

    private fun renderWidgets() {
        widgetEntries = loadWidgets()
        val m = profile.menu
        val totalW = m.cols * m.cellW + (m.cols - 1) * m.gapX
        val totalH = m.rows * m.cellH + (m.rows - 1) * m.gapY
        val gap = 8f * profile.scale
        val spec = GridSpec(
            cols = 2, rows = 3,
            cellW = (totalW - gap) / 2f, cellH = (totalH - 2 * gap) / 3f,
            gapX = gap, gapY = gap, left = m.left, top = m.top,
        )
        val pages = widgetEntries.chunked(6).map { chunk ->
            CellLayout(context, spec).also { cell ->
                chunk.forEachIndexed { i, e -> cell.place(widgetTile(e), i % 2, i / 2) }
            }
        }
        widgetsPager.setPages(pages, widgetsPager.page.coerceIn(0, (pages.size - 1).coerceAtLeast(0)))
    }

    private fun widgetPreview(e: WidgetEntry): Drawable? = when (e.builtin) {
        "tw_weather" -> context.getDrawable(R.drawable.aw_sky_default)
        "tw_search" -> context.getDrawable(R.drawable.gs_hint_google)
        else -> e.provider?.let { info ->
            runCatching { info.loadPreviewImage(context, 0) }.getOrNull()
                ?: runCatching { info.loadIcon(context, 0) }.getOrNull()
        }
    }

    private fun widgetTile(e: WidgetEntry): View {
        val tile = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isLongClickable = true
            contentDescription = e.label
        }
        val preview = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageDrawable(widgetPreview(e))
        }
        tile.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        tile.addView(
            TextView(context).apply {
                text = context.getString(R.string.widget_label_span, e.label, e.spanX, e.spanY)
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, profile.labelSize)
                typeface = TwFonts.regular(context)
                gravity = Gravity.CENTER
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        tile.setOnLongClickListener {
            listener.onWidgetLongPress(e, preview)
            true
        }
        return tile
    }

    fun open(widgets: Boolean = false) {
        visibility = VISIBLE
        onOpenChanged?.invoke(true)
        showTab(widgets)
        val p = if (widgets) widgetsPager else appsPager
        p.snapTo(p.page, animate = false)
        animate().cancel()
        scaleX = 1.06f
        scaleY = 1.06f
        alpha = 0f
        animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(230).start()
    }

    fun close() {
        if (!isOpen) return
        animate().cancel()
        animate().alpha(0f).setDuration(180).withEndAction {
            visibility = GONE
            onOpenChanged?.invoke(false)
            scaleX = 1f
            scaleY = 1f
        }.start()
    }
}
