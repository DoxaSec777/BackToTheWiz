package de.oxa.touchwiz.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import de.oxa.touchwiz.R
import de.oxa.touchwiz.core.Profile
import de.oxa.touchwiz.theme.TwFonts

/**
 * Seitenübersicht (QuickViewWorkspace, Zusammenziehen mit zwei Fingern): alle Seiten als
 * Miniaturen im 3er-Raster. Haus-Symbol = Startseite festlegen, Antippen = Seite öffnen,
 * „+“ = Seite hinzufügen, Langdruck + Ziehen = Reihenfolge ändern bzw. auf „Entfernen“ löschen.
 */
class PageOverview(
    context: Context,
    private val profile: Profile,
    private val listener: Listener,
) : FrameLayout(context) {

    interface Listener {
        fun onOverviewSelect(page: Int)
        fun onOverviewSetHome(page: Int)
        fun onOverviewAdd()
        fun onOverviewMove(from: Int, to: Int)
        fun onOverviewRemove(page: Int)
        fun onOverviewClosed()
    }

    val isOpen: Boolean get() = visibility == VISIBLE

    private val s = profile.scale
    private val tiles = ArrayList<View>()
    private var count = 0
    private var aspect = 1.6f
    private val trash = LinearLayout(context)
    private var dragIndex = -1
    private var dragOffX = 0f
    private var dragOffY = 0f
    private var overTrash = false

    init {
        visibility = GONE
        setBackgroundColor(0xE6000000.toInt())
        isClickable = true
        trash.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.toolbar_bg)
            visibility = INVISIBLE
            addView(ImageView(context).apply { setImageResource(R.drawable.hotseat_icon_delete) }, LinearLayout.LayoutParams(context.px(32f * s), context.px(32f * s)))
            addView(
                TextView(context).apply {
                    text = context.getString(R.string.menu_remove)
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, profile.labelSize)
                    typeface = TwFonts.regular(context)
                    setPadding(context.px(8f), 0, 0, 0)
                },
            )
        }
        addView(trash, LayoutParams(LayoutParams.MATCH_PARENT, context.px(profile.editBarH)))
    }

    /** [thumbs] = Miniaturen der Seiten, [pageAspect] = Höhe/Breite einer Seite. */
    fun open(thumbs: List<Bitmap?>, home: Int, current: Int, maxPages: Int, pageAspect: Float) {
        aspect = pageAspect
        count = thumbs.size
        tiles.forEach { removeView(it) }
        tiles.clear()
        thumbs.forEachIndexed { i, bmp -> tiles.add(pageTile(i, bmp, i == home, i == current)) }
        if (count < maxPages) tiles.add(addTile())
        tiles.forEach { addView(it) }
        if (!isOpen) {
            visibility = VISIBLE
            alpha = 0f
            animate().alpha(1f).setDuration(180).start()
        }
        requestLayout()
    }

    fun close() {
        if (!isOpen) return
        animate().alpha(0f).setDuration(150).withEndAction {
            visibility = GONE
            tiles.forEach { removeView(it) }
            tiles.clear()
            listener.onOverviewClosed()
        }.start()
    }

    private fun pageTile(i: Int, bmp: Bitmap?, isHome: Boolean, isCurrent: Boolean): View {
        val tile = FrameLayout(context).apply {
            background = tileBackground(isCurrent)
            isClickable = true
            isLongClickable = true
            alpha = if (isCurrent) 1f else 0.9f
            setOnClickListener { listener.onOverviewSelect(i) }
            setOnLongClickListener {
                startTileDrag(i)
                true
            }
        }
        val pad = context.px(6f * s)
        tile.addView(
            ImageView(context).apply {
                bmp?.let { setImageBitmap(it) }
                scaleType = ImageView.ScaleType.FIT_CENTER
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply { setMargins(pad, pad, pad, pad) },
        )
        tile.addView(
            ImageView(context).apply {
                setImageResource(if (isHome) R.drawable.icon_home_normal else R.drawable.icon_home_dim)
                alpha = if (isHome) 1f else 0.45f
                contentDescription = context.getString(R.string.menu_set_home)
                isClickable = true
                setOnClickListener { listener.onOverviewSetHome(i) }
                setPadding(context.px(6f * s), context.px(6f * s), context.px(6f * s), context.px(6f * s))
            },
            LayoutParams(context.px(36f * s), context.px(36f * s), Gravity.TOP or Gravity.CENTER_HORIZONTAL),
        )
        return tile
    }

    /** Rahmen wie die S3-Schnellansicht: dunkle Kachel, heller Rand, aktuelle Seite blau. */
    private fun tileBackground(current: Boolean) = android.graphics.drawable.LayerDrawable(
        arrayOf(
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = context.pxF(4f * s)
                setColor(0x40FFFFFF)
                setStroke(context.px(if (current) 3f else 1.5f), if (current) 0xFF3EA8FF.toInt() else 0x99FFFFFF.toInt())
            },
            context.getDrawable(R.drawable.homescreen_quick_view_bg)!!,
        ),
    )

    private fun addTile(): View = FrameLayout(context).apply {
        background = tileBackground(false)
        isClickable = true
        contentDescription = context.getString(R.string.menu_add_page)
        setOnClickListener { listener.onOverviewAdd() }
        addView(
            ImageView(context).apply { setImageResource(R.drawable.homescreen_quick_view_add) },
            LayoutParams(context.px(38f * s), context.px(38f * s), Gravity.CENTER),
        )
    }

    // ---- Raster ----------------------------------------------------------------

    private fun tileSize(w: Int = width): Pair<Int, Int> {
        val gap = context.px(12f * s)
        val tw = (w - 4 * gap) / 3
        return tw to (tw * aspect).toInt()
    }

    private fun slotPos(i: Int): Pair<Float, Float> {
        val gap = context.px(12f * s)
        val (tw, th) = tileSize()
        val rows = (tiles.size + 2) / 3
        val totalH = rows * th + (rows - 1) * gap
        val top0 = maxOf(context.px(profile.editBarH) + gap, (height - totalH) / 2)
        return (gap + (i % 3) * (tw + gap)).toFloat() to (top0 + (i / 3) * (th + gap)).toFloat()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        // Beim ersten Öffnen ist width noch 0: Größe aus der Messvorgabe nehmen.
        val (tw, th) = tileSize(MeasureSpec.getSize(widthMeasureSpec))
        if (tw <= 0) return
        for (t in tiles) t.measure(MeasureSpec.makeMeasureSpec(tw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(th, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val (tw, th) = tileSize()
        tiles.forEachIndexed { i, t ->
            val (x, y) = slotPos(i)
            t.layout(x.toInt(), y.toInt(), x.toInt() + tw, y.toInt() + th)
        }
    }

    // ---- Ziehen ------------------------------------------------------------------

    private var lastX = 0f
    private var lastY = 0f

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastX = ev.x
        lastY = ev.y
        return super.dispatchTouchEvent(ev)
    }

    private fun startTileDrag(i: Int) {
        if (count <= 1) return
        dragIndex = i
        val t = tiles[i]
        dragOffX = lastX - t.left
        dragOffY = lastY - t.top
        t.bringToFront()
        t.animate().scaleX(1.08f).scaleY(1.08f).alpha(0.85f).setDuration(120).start()
        trash.visibility = VISIBLE
        overTrash = false
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = dragIndex >= 0

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (dragIndex < 0) {
            if (ev.actionMasked == MotionEvent.ACTION_UP) close()
            return true
        }
        val t = tiles[dragIndex]
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                t.translationX = ev.x - dragOffX - t.left
                t.translationY = ev.y - dragOffY - t.top
                val over = ev.y < trash.bottom
                if (over != overTrash) {
                    overTrash = over
                    trash.setBackgroundResource(if (over) R.drawable.glow_delete_top else R.drawable.toolbar_bg)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val from = dragIndex
                dragIndex = -1
                trash.visibility = INVISIBLE
                trash.setBackgroundResource(R.drawable.toolbar_bg)
                t.animate().scaleX(1f).scaleY(1f).alpha(1f).translationX(0f).translationY(0f).setDuration(150).start()
                if (ev.actionMasked == MotionEvent.ACTION_CANCEL) return true
                if (overTrash) {
                    listener.onOverviewRemove(from)
                } else {
                    val to = nearestSlot(ev.x, ev.y)
                    if (to != from) listener.onOverviewMove(from, to)
                }
            }
        }
        return true
    }

    private fun nearestSlot(x: Float, y: Float): Int {
        val (tw, th) = tileSize()
        var best = 0
        var bestD = Float.MAX_VALUE
        for (i in 0 until count) {
            val (sx, sy) = slotPos(i)
            val dx = sx + tw / 2f - x
            val dy = sy + th / 2f - y
            val d = dx * dx + dy * dy
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return best
    }
}
