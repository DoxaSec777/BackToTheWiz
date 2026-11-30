package de.oxa.touchwiz.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import de.oxa.touchwiz.R
import de.oxa.touchwiz.apps.AppEntry
import de.oxa.touchwiz.apps.AppRepo
import de.oxa.touchwiz.apps.IconLoader
import de.oxa.touchwiz.core.Item
import de.oxa.touchwiz.core.LauncherModel
import de.oxa.touchwiz.core.Profile
import de.oxa.touchwiz.theme.TwFonts
import de.oxa.touchwiz.widgets.WidgetFrame
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Startbildschirm: Seiten mit Symbolen, Ordnern und Widgets, Seitenanzeige und Dockleiste
 * mit fünf Plätzen (vier frei belegbar, ganz rechts die Menü-Taste wie beim S Duos).
 * Koordinaten sind Inhaltskoordinaten (ohne Statusleiste/Navigationsleiste).
 */
class HomeScreen(
    context: Context,
    private val profile: Profile,
    private val icons: IconLoader,
    private val repo: AppRepo,
    private val listener: Listener,
) : FrameLayout(context) {

    interface Listener {
        fun onLaunch(entry: AppEntry)
        fun onItemLongPress(item: Item, view: View)
        fun onFolderOpen(folder: Item)
        fun onEmptyLongPress(page: Int)
        fun onDrawerRequested()
        fun onOptionsRequested() {}
        fun onPinchIn()

        /** Liefert die (zwischengespeicherte) Widget-Ansicht, bereits aus dem alten Elternteil gelöst. */
        fun widgetView(item: Item): WidgetFrame
    }

    val pager = PagedView(context)
    private val indicator = PageIndicator(context, profile.indicatorSize, profile.indicatorGap)
    private val dock = LinearLayout(context)
    private var indicatorHome = -1
    private var rendered = false
    private var dockSlots = 4
    private val itemViews = HashMap<Long, View>()
    private var model: LauncherModel? = null

    init {
        clipChildren = false
        addView(
            pager,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.px(profile.height)),
        )
        addView(
            indicator,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.px(profile.indicatorSize)).apply {
                topMargin = context.px(profile.indicatorTop)
            },
        )
        dock.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Das S Duos zeigt hier das unveränderte Wallpaper, keine separate Dockleiste.
            background = null
        }
        addView(
            dock,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.px(profile.hotseatH)).apply {
                topMargin = context.px(profile.hotseatTop)
            },
        )
        pager.onPageChanged = { p ->
            indicator.update(pager.pageCount, p, indicatorHome)
        }
    }

    fun viewForItem(id: Long): View? = itemViews[id]

    /** Baut Seiten und Dock aus dem Modell neu auf (Modell ist Quelle der Wahrheit). */
    fun render(model: LauncherModel) {
        this.model = model
        indicatorHome = model.homePage
        dockSlots = model.hotseatSlots
        itemViews.clear()
        // Beim ersten Aufbau auf der Startseite beginnen, danach die aktuelle Seite behalten.
        val startPage = if (rendered) pager.page else model.homePage
        rendered = true

        val pages = (0 until model.pages).map { p ->
            val cell = CellLayout(context, profile.home).also { cell ->
                cell.setOnLongClickListener {
                    listener.onEmptyLongPress(p)
                    true
                }
                for (item in model.itemsOnPage(p)) {
                    val v: View = viewFor(model, item) ?: continue
                    itemViews[item.id] = v
                    cell.place(v, item.x, item.y, item.spanX, item.spanY)
                }
            }
            FrameLayout(context).apply {
                addView(cell, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                if (model.shouldShowEmptyHint(p)) {
                    addView(TextView(context).apply {
                        text = context.getString(R.string.home_empty_hint)
                        gravity = Gravity.CENTER
                        setTextColor(0xCCFFFFFF.toInt())
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * profile.scale)
                        typeface = TwFonts.regular(context)
                        setShadowLayer(context.pxF(profile.scale), context.pxF(profile.scale), context.pxF(profile.scale), 0xFF000000.toInt())
                        val pad = context.px(10f * profile.scale)
                        setPadding(pad, 0, pad, 0)
                        isClickable = false
                        isLongClickable = false
                    }, LayoutParams(LayoutParams.MATCH_PARENT, context.px(profile.indicatorTop)))
                }
            }
        }
        val keep = startPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        pager.setPages(pages, keep)
        indicator.update(pages.size, keep, indicatorHome)
        renderDock(model)
    }

    private fun viewFor(model: LauncherModel, item: Item): View? = when (item.kind) {
        "app" -> repo.find(item.component)?.let { appView(it, item) }
        "folder" -> folderView(model, item)
        "widget" -> listener.widgetView(item).also { f ->
            f.onLongPress = { listener.onItemLongPress(item, f) }
        }
        else -> null
    }

    private fun appView(e: AppEntry, item: Item): AppIconView {
        return AppIconView(
            context, profile, icons,
            iconDp = profile.iconSize, shadow = true, singleLine = item.isHotseat,
        ).also { v ->
            v.bind(e)
            v.setOnClickListener { listener.onLaunch(e) }
            v.setOnLongClickListener {
                listener.onItemLongPress(item, v)
                true
            }
        }
    }

    private fun folderView(model: LauncherModel, item: Item): AppIconView {
        val apps = model.folderItems(item.id).mapNotNull { repo.find(it.component) }
        return AppIconView(
            context, profile, icons,
            iconDp = profile.iconSize, shadow = true, singleLine = item.isHotseat,
        ).also { v ->
            v.bindRaw(
                FolderIconDrawable(context, icons, apps, profile.iconSize),
                item.title.ifEmpty { context.getString(R.string.folder_default_name) },
                padForShadow = true,
            )
            v.setOnClickListener { listener.onFolderOpen(item) }
            v.setOnLongClickListener {
                listener.onItemLongPress(item, v)
                true
            }
        }
    }

    private fun renderDock(model: LauncherModel) {
        dock.removeAllViews()
        val total = model.hotseatSlots + 1
        for (visual in 0 until total) {
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            if (visual == MENU_SLOT) {
                val btn = AppIconView(context, profile, icons, profile.iconSize, false, true)
                btn.bindRaw(
                    context.getDrawable(R.drawable.ic_allapps)!!,
                    context.getString(R.string.dock_drawer_label),
                )
                btn.setOnClickListener { listener.onDrawerRequested() }
                btn.setOnLongClickListener { listener.onOptionsRequested(); true }
                dock.addView(btn, lp)
                continue
            }
            val slot = if (visual < MENU_SLOT) visual else visual - 1
            val item = model.dockItemAt(slot)
            val v = when {
                item == null -> null
                item.isFolder -> folderView(model, item)
                else -> repo.find(item.component)?.let { appView(it, item) }
            }
            if (item == null || v == null) {
                dock.addView(FrameLayout(context), lp)
                continue
            }
            itemViews[item.id] = v
            dock.addView(v, lp)
        }
    }

    // ---- Zwei-Finger-Geste: Seitenübersicht ---------------------------------------

    private var pinching = false
    private var pinchScale = 1f
    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                pinchScale *= d.scaleFactor
                return true
            }
        },
    )

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            pinching = false
            pinchScale = 1f
        }
        if (ev.pointerCount > 1 && !pinching) {
            pinching = true
            // laufende Gesten (Blättern, Langdruck) abbrechen
            val cancel = MotionEvent.obtain(ev)
            cancel.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
        }
        if (pinching) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (pinchScale < 0.8f) listener.onPinchIn()
                pinching = false
                pinchScale = 1f
            }
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Miniaturen aller Seiten (für die Seitenübersicht). */
    fun pageThumbnails(scale: Float): List<Bitmap?> = (0 until pager.pageCount).map { i ->
        val v = pager.getChildAt(i)
        if (v.width <= 0 || v.height <= 0) {
            null
        } else {
            runCatching {
                val b = Bitmap.createBitmap((v.width * scale).toInt().coerceAtLeast(1), (v.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                val c = Canvas(b)
                c.scale(scale, scale)
                v.draw(c)
                b
            }.getOrNull()
        }
    }

    // ---- Ziehen & Ablegen: Trefferprüfung in Koordinaten dieses Views ------------

    private var dockPadL = 0
    private var dockPadR = 0

    /** Einrückung des Docks für abgerundete Displayecken (px). */
    fun setDockInsets(left: Int, right: Int) {
        if (left == dockPadL && right == dockPadR) return
        dockPadL = left
        dockPadR = right
        dock.setPadding(left, 0, right, 0)
    }

    private fun dockVisualWidth(): Float = (width - dockPadL - dockPadR) / (dockSlots + 1).toFloat()

    /**
     * Ziel für ein gezogenes Element. (fx, fy) = Finger, (cx, cy) = Bildmitte.
     * Über der Dockleiste entscheidet der Finger, auf den Seiten die Bildmitte (wie TouchWiz).
     * Landet eine App mittig auf einer App bzw. einem Ordner, entsteht ein Ordner bzw. sie
     * kommt hinein; sonst werden belegte Zellen freigeräumt (Verdrängen).
     */
    fun dropTargetAt(fx: Float, fy: Float, cx: Float, cy: Float, info: DragInfo): DropTarget {
        val m = model
        val dockTop = context.pxF(profile.hotseatTop)
        if (fy >= dockTop) {
            if (info.isWidget) return DropTarget.None
            val visual = ((fx - dockPadL) / dockVisualWidth()).toInt().coerceIn(0, dockSlots)
            if (visual == MENU_SLOT) return DropTarget.None
            val slot = if (visual < MENU_SLOT) visual else visual - 1
            val occupant = m?.dockItemAt(slot)
            if (info.isApp && occupant != null && occupant.isFolder && occupant.id != info.itemId) {
                return DropTarget.Merge(occupant.id)
            }
            return DropTarget.Dock(slot)
        }
        val g = profile.home
        val pitchX = context.pxF(g.cellW + g.gapX)
        val pitchY = context.pxF(g.cellH + g.gapY)
        // Mittig auf ein Element? (nur Apps, Ordner werden nicht verschachtelt)
        if (info.isApp && m != null) {
            val ux = floor((cx - context.pxF(g.left)) / pitchX).toInt()
            val uy = floor((cy - context.pxF(g.top)) / pitchY).toInt()
            if (ux in 0 until g.cols && uy in 0 until g.rows) {
                val occ = m.itemAtCell(pager.page, ux, uy)
                if (occ != null && occ.id != info.itemId && (occ.isApp || occ.isFolder)) {
                    val ccx = context.pxF(g.left) + ux * pitchX + context.pxF(g.cellW) / 2f
                    val ccy = context.pxF(g.top) + uy * pitchY + context.pxF(g.cellH) / 2f
                    if (abs(cx - ccx) < context.pxF(g.cellW) * 0.22f && abs(cy - ccy) < context.pxF(g.cellH) * 0.22f) {
                        return DropTarget.Merge(occ.id)
                    }
                }
            }
        }
        val spanX = info.spanX
        val spanY = info.spanY
        val w = spanX * context.pxF(g.cellW) + (spanX - 1) * context.pxF(g.gapX)
        val h = spanY * context.pxF(g.cellH) + (spanY - 1) * context.pxF(g.gapY)
        val left = cx - w / 2f - context.pxF(g.left)
        val top = cy - h / 2f - context.pxF(g.top)
        val gx = (left / pitchX).roundToInt().coerceIn(0, (g.cols - spanX).coerceAtLeast(0))
        val gy = (top / pitchY).roundToInt().coerceIn(0, (g.rows - spanY).coerceAtLeast(0))
        return DropTarget.Cell(pager.page, gx, gy)
    }

    /** Rechteck des Ziels in Koordinaten dieses Views (für die Ablage-Markierung). */
    fun targetRect(t: DropTarget, spanX: Int, spanY: Int): RectF? = when (t) {
        is DropTarget.Cell -> {
            val g = profile.home
            val l = context.pxF(g.left) + t.x * context.pxF(g.cellW + g.gapX)
            val tp = context.pxF(g.top) + t.y * context.pxF(g.cellH + g.gapY)
            val w = spanX * context.pxF(g.cellW) + (spanX - 1) * context.pxF(g.gapX)
            val h = spanY * context.pxF(g.cellH) + (spanY - 1) * context.pxF(g.gapY)
            RectF(l, tp, l + w, tp + h)
        }
        is DropTarget.Dock -> {
            val visual = if (t.slot < MENU_SLOT) t.slot else t.slot + 1
            val l = dockPadL + visual * dockVisualWidth()
            val tp = context.pxF(profile.hotseatTop)
            RectF(l, tp, l + dockVisualWidth(), tp + context.pxF(profile.hotseatH))
        }
        is DropTarget.Merge -> itemViews[t.targetId]?.let { rectInThis(it) }
        else -> null
    }

    private fun rectInThis(v: View): RectF {
        val a = IntArray(2)
        val b = IntArray(2)
        v.getLocationInWindow(a)
        getLocationInWindow(b)
        val l = (a[0] - b[0]).toFloat()
        val t = (a[1] - b[1]).toFloat()
        return RectF(l, t, l + v.width, t + v.height)
    }

    /** Blätterrichtung, wenn (x, y) im Seitenbereich nahe dem linken/rechten Rand liegt: -1 / +1, sonst 0. */
    fun edgeDirection(x: Float, y: Float): Int {
        if (y >= context.pxF(profile.indicatorTop)) return 0
        val edge = context.pxF(20f * profile.scale)
        return when {
            x < edge -> -1
            x > width - edge -> 1
            else -> 0
        }
    }

    companion object {
        /** Sichtbarer Platz der Menü-Taste in der Dockleiste (ganz rechts von 5). */
        const val MENU_SLOT = 4
    }
}
