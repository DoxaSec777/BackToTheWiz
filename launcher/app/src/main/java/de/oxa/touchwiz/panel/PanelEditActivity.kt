package de.oxa.touchwiz.panel

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.graphics.Canvas
import android.graphics.Point
import android.os.Bundle
import android.util.TypedValue
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import de.oxa.touchwiz.R
import de.oxa.touchwiz.theme.TwFonts
import de.oxa.touchwiz.theme.TwPrefs

/**
 * „Benachrichtigungsfeld“-Einstellungen wie SecSettings NotificationPanelMenu (S3, 4.3):
 * Helligkeitseinstellung ein/aus und Schnelleinstellungstasten per Ziehen anordnen
 * (auf Taste = tauschen, auf Balken zwischen Tasten = einfügen, mindestens 5 aktive Tasten).
 */
class PanelEditActivity : Activity() {

    private lateinit var prefs: TwPrefs
    private lateinit var layoutState: PanelModel.Layout
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Float) = (v * density + 0.5f).toInt()

    private lateinit var activeArea: LinearLayout
    private lateinit var availableArea: LinearLayout
    private lateinit var availableTitle: View
    private lateinit var check: ImageView
    private var dragging: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = TwPrefs(this)
        layoutState = PanelModel.layout(prefs.quickOrder, prefs.quickActive)
        window.statusBarColor = 0xff000000.toInt()
        window.navigationBarColor = 0xff000000.toInt()

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xff000000.toInt())
        root.fitsSystemWindows = true
        root.addView(actionBar(), LinearLayout.LayoutParams(MATCH, dp(48f)))

        val scroll = ScrollView(this)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        scroll.addView(col, ViewGroup.LayoutParams(MATCH, WRAP))
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))

        col.addView(brightnessRow(), LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(View(this).apply { setBackgroundColor(0xff464646.toInt()) },
            LinearLayout.LayoutParams(MATCH, dp(1f)).apply { topMargin = dp(5f); bottomMargin = dp(5f) })
        col.addView(title("Schnelleinstellungstasten festlegen"), LinearLayout.LayoutParams(MATCH, WRAP).apply {
            leftMargin = dp(20f); rightMargin = dp(20f); topMargin = dp(6f)
        })
        col.addView(summary("Sie können festlegen, welche Schnelleinstellungstasten im Benachrichtigungsfeld oben " +
            "angezeigt werden sollen. Berühren und ziehen Sie die Tasten, um sie neu anzuordnen.", 16f),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { leftMargin = dp(20f); rightMargin = dp(20f); bottomMargin = dp(8f) })

        col.addView(section("Benachrichtigungsfeld", resetButton()), LinearLayout.LayoutParams(MATCH, dp(25f)))
        activeArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(activeArea, LinearLayout.LayoutParams(MATCH, WRAP))
        availableTitle = section("Verfügbare Tasten", null)
        col.addView(availableTitle, LinearLayout.LayoutParams(MATCH, dp(25f)))
        availableArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(availableArea, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(16f) })

        setContentView(root)
        rebuild()
    }

    // ------------------------------------------------------------------ Kopf und Einträge

    private fun actionBar(): View {
        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.background = getDrawable(R.drawable.qe_ab_bg)
        val up = LinearLayout(this)
        up.orientation = LinearLayout.HORIZONTAL
        up.gravity = Gravity.CENTER_VERTICAL
        up.addView(ImageView(this).apply { setImageResource(R.drawable.qe_ab_back) }, LinearLayout.LayoutParams(WRAP, WRAP))
        up.addView(ImageView(this).apply {
            setImageResource(R.drawable.qe_settings_icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(32f), dp(32f)).apply { leftMargin = dp(2f); rightMargin = dp(8f) })
        up.setOnClickListener { finish() }
        up.contentDescription = "Nach oben"
        up.setPadding(0, 0, dp(4f), 0)
        bar.addView(up, LinearLayout.LayoutParams(WRAP, MATCH))
        bar.addView(TextView(this).apply {
            text = "Benachrichtigungsfeld"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19f)
            setTextColor(0xffffffff.toInt())
            typeface = TwFonts.regular(this@PanelEditActivity)
            isSingleLine = true
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        return bar
    }

    private fun title(t: String) = TextView(this).apply {
        text = t
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22f)
        setTextColor(0xffd7d7d7.toInt())
        typeface = TwFonts.regular(this@PanelEditActivity)
    }

    private fun summary(t: String, size: Float) = TextView(this).apply {
        text = t
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
        setTextColor(0xff898989.toInt())
        typeface = TwFonts.regular(this@PanelEditActivity)
    }

    private fun brightnessRow(): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(title("Helligkeitseinstellung"), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6f) })
        texts.addView(summary("Bildschirmhelligkeit über das Benachrichtigungsfeld einstellen", 17f),
            LinearLayout.LayoutParams(MATCH, WRAP))
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(20f) })
        check = ImageView(this)
        row.addView(check, LinearLayout.LayoutParams(WRAP, WRAP).apply {
            leftMargin = dp(20f); rightMargin = dp(10f); topMargin = dp(12f)
        })
        row.isClickable = true
        row.background = getDrawable(R.drawable.qp_focus)?.let { focus ->
            android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), android.graphics.drawable.ColorDrawable(0xff02556a.toInt()))
                addState(intArrayOf(android.R.attr.state_focused), focus)
                addState(intArrayOf(), android.graphics.drawable.ColorDrawable(0))
            }
        }
        row.setOnClickListener {
            prefs.panelBrightness = !prefs.panelBrightness
            bindCheck()
        }
        bindCheck()
        return row
    }

    private fun bindCheck() {
        val on = prefs.panelBrightness
        check.setImageResource(if (on) R.drawable.qp_check_on else R.drawable.qp_check_off)
        check.contentDescription = if (on) "Helligkeitseinstellung an" else "Helligkeitseinstellung aus"
    }

    private fun section(t: String, button: View?): View {
        val f = FrameLayout(this)
        f.background = getDrawable(R.drawable.qe_section)
        f.addView(TextView(this).apply {
            text = t
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            setTextColor(0xffd2d2d2.toInt())
            typeface = TwFonts.regular(this@PanelEditActivity)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), 0, 0, 0)
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        if (button != null) f.addView(button, FrameLayout.LayoutParams(WRAP, MATCH, Gravity.END or Gravity.CENTER_VERTICAL))
        return f
    }

    private fun resetButton(): View = TextView(this).apply {
        text = "Zurücksetzen"
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
        setTextColor(0xffffffff.toInt())
        typeface = TwFonts.regular(this@PanelEditActivity)
        gravity = Gravity.CENTER
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), getDrawable(R.drawable.qp_clear_pressed))
            addState(intArrayOf(), getDrawable(R.drawable.qp_clear_normal))
        }
        setPadding(dp(15f), 0, dp(15f), 0)
        includeFontPadding = false
        setOnClickListener {
            AlertDialog.Builder(this@PanelEditActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Zurücksetzen")
                .setMessage("Bearbeitetes Menü wird zurückgesetzt. Fortfahren?")
                .setPositiveButton(android.R.string.ok) { _, _ -> save(PanelModel.defaultLayout) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    // ------------------------------------------------------------------ Raster

    private fun save(l: PanelModel.Layout) {
        layoutState = l
        prefs.quickOrder = PanelModel.formatOrder(l.order)
        prefs.quickActive = l.count
        rebuild()
    }

    private fun rebuild() {
        fill(activeArea, layoutState.active, false)
        fill(availableArea, layoutState.available, true)
        val hide = PanelModel.MIN_ACTIVE >= layoutState.order.size
        availableTitle.visibility = if (hide) View.GONE else View.VISIBLE
        availableArea.visibility = availableTitle.visibility
    }

    /** Zeilen zu je 5 Feldern (quick_setting_icons_container), leere Felder gedimmt; unten mind. eine Zeile. */
    private fun fill(area: LinearLayout, items: List<ToggleId>, available: Boolean) {
        area.removeAllViews()
        val cols = PanelModel.COLUMNS
        val lines = maxOf(if (available) 1 else 0, (items.size + cols - 1) / cols)
        for (r in 0 until lines) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.clipChildren = false
            for (c in 0 until cols) {
                val i = r * cols + c
                row.addView(cell(items.getOrNull(i), PanelModel.Slot(available, i)),
                    LinearLayout.LayoutParams(dp(72f), dp(83f)))
            }
            area.addView(row, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        area.clipChildren = false
    }

    private fun editLabel(id: ToggleId): String = when (id) {
        ToggleId.SILENT_MODE -> "Ton"
        ToggleId.EBOOK -> "Lesemodus"
        else -> id.label
    }

    private fun cell(id: ToggleId?, slot: PanelModel.Slot): View {
        val frame = FrameLayout(this)
        frame.clipChildren = false
        frame.tag = slot
        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.gravity = Gravity.CENTER_HORIZONTAL
        panel.background = getDrawable(if (id == null) R.drawable.qe_panel_bg_dim else R.drawable.qe_panel_bg)
        frame.addView(panel, FrameLayout.LayoutParams(MATCH, MATCH))
        val border = View(this)
        border.background = getDrawable(R.drawable.qe_panel_bg_line)
        border.alpha = 0f
        frame.addView(border, FrameLayout.LayoutParams(MATCH, MATCH))
        val bar = ImageView(this)
        bar.setImageResource(R.drawable.qe_panel_bar)
        bar.scaleType = ImageView.ScaleType.CENTER
        bar.alpha = 0f
        bar.translationX = -dp(17f).toFloat()
        frame.addView(bar, FrameLayout.LayoutParams(dp(34f), MATCH, Gravity.START))

        if (id != null) {
            val img = ImageView(this)
            val res = resources.getIdentifier("qe_ic_" + id.icon, "drawable", packageName)
                .takeIf { it != 0 } ?: resources.getIdentifier(PanelModel.iconName(id, ToggleState.ON), "drawable", packageName)
            if (res != 0) img.setImageResource(res)
            img.scaleType = ImageView.ScaleType.FIT_CENTER
            panel.addView(img, LinearLayout.LayoutParams(dp(46f), dp(46f)).apply { topMargin = dp(1f) })
            val t = TextView(this)
            t.text = editLabel(id)
            t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            t.setTextColor(0xffffffff.toInt())
            t.typeface = TwFonts.regular(this)
            t.gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            t.setLineSpacing(-1f * density, 1f)
            t.includeFontPadding = false
            t.maxLines = 2
            panel.addView(t, LinearLayout.LayoutParams(MATCH, dp(30f)).apply { topMargin = dp(1f) })
            frame.contentDescription = editLabel(id).replace('\n', ' ')
            frame.setOnLongClickListener { v ->
                dragging = v
                v.startDragAndDrop(ClipData.newPlainText("qp", id.name), CellShadow(v), slot, View.DRAG_FLAG_OPAQUE)
                v.alpha = 0f
                true
            }
        }
        frame.setOnDragListener { v, e -> onDrag(v, e, bar, border, slot) }
        return frame
    }

    /** Vordere bzw. hintere 17 dp eines Felds sind der Einfügebalken (notification_bar_width 34 dp). */
    private fun barTarget(v: View, x: Float, slot: PanelModel.Slot): PanelModel.Slot? {
        val zone = dp(17f)
        return when {
            x < zone -> slot
            x > v.width - zone -> slot.copy(index = slot.index + 1)
            else -> null
        }
    }

    private fun onDrag(v: View, e: DragEvent, bar: View, border: View, slot: PanelModel.Slot): Boolean {
        val from = e.localState as? PanelModel.Slot
        when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> return from != null
            DragEvent.ACTION_DRAG_LOCATION -> {
                val b = barTarget(v, e.x, slot)
                bar.alpha = if (b != null && e.x < dp(17f)) 1f else 0f
                border.alpha = if (b == null) 1f else 0f
            }
            DragEvent.ACTION_DRAG_EXITED -> { bar.alpha = 0f; border.alpha = 0f }
            DragEvent.ACTION_DROP -> {
                bar.alpha = 0f
                border.alpha = 0f
                if (from == null) return false
                val b = barTarget(v, e.x, slot)
                val size = if (slot.available) layoutState.available.size else layoutState.active.size
                val edit = if (b != null && b.index <= size) PanelModel.dropOnBar(layoutState, from, b)
                else PanelModel.dropOnPanel(layoutState, from, slot)
                if (edit.error) {
                    Toast.makeText(this, "Taste kann nicht entfernt werden. Minimale Anzahl an Tasten (" +
                        PanelModel.MIN_ACTIVE + ") erreicht.", Toast.LENGTH_SHORT).show()
                    return true
                }
                if (edit.layout != layoutState) v.post { save(edit.layout) }
                return true
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                bar.alpha = 0f
                border.alpha = 0f
                dragging?.alpha = 1f
            }
        }
        return true
    }

    /** Schatten = Taste selbst, unter dem Finger zentriert (PanelDragShadowBuilder). */
    private class CellShadow(v: View) : View.DragShadowBuilder(v) {
        override fun onProvideShadowMetrics(size: Point, touch: Point) {
            val v = view ?: return
            size.set(v.width, v.height)
            touch.set(v.width / 2, v.height / 2)
        }
        override fun onDrawShadow(canvas: Canvas) {
            view?.let { val a = it.alpha; it.alpha = 1f; it.draw(canvas); it.alpha = a }
        }
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
