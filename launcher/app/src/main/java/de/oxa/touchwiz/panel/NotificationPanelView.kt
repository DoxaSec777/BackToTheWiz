package de.oxa.touchwiz.panel

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.telephony.TelephonyManager
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.format.DateFormat
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import de.oxa.touchwiz.R
import de.oxa.touchwiz.theme.TwFonts
import de.oxa.touchwiz.theme.TwPrefs
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Nachbau von SystemUI `status_bar_expanded.xml` (Galaxy S3, Android 4.3) als gewöhnliche View.
 * Maße siehe docs/s3-notification-panel.md. Fensterverwaltung und Ziehen übernimmt [PanelController].
 */
class NotificationPanelView(context: Context, private val host: Host) : FrameLayout(context) {

    interface Host {
        fun collapse()
        fun launch(intent: Intent)
        fun sendIntent(pi: PendingIntent)
        fun globalAction(action: Int)
        fun hint(text: String)
        fun handleTouch(e: MotionEvent): Boolean
    }

    private val toggles = QuickToggles(context)
    private val prefs = TwPrefs(context)
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density + 0.5f).toInt()

    private val column = LinearLayout(context)
    private val topSpace = View(context)
    private val clock = TextView(context)
    private val date = TextView(context)
    private val leftBtn = ImageView(context)
    private val rightBtn = ImageView(context)
    private val rowScroller = HorizontalScrollView(context)
    private val rowStrip = LinearLayout(context)
    private val grid = LinearLayout(context)
    private val scroll = ScrollView(context)
    private val cart = LinearLayout(context)
    private val filler = View(context)
    private val carrier = TextView(context)

    private val brightnessGroup = LinearLayout(context)
    private val sun = ImageView(context)
    private val seek = SeekBar(context)
    private val check = ImageView(context)
    private val autoLabel = TextView(context)
    private val brightnessDivider = View(context)

    private lateinit var noneTitle: View
    private lateinit var ongoingTitle: View
    private lateinit var latestTitle: View
    private lateinit var clearBtn: TextView
    private val ongoingList = LinearLayout(context)
    private val latestList = LinearLayout(context)
    private var menu: View? = null

    private var gridMode = false
    private var shown = false
    private val toggleViews = ArrayList<ToggleButtonView>()
    private var builtForWidth = 0

    private val regular: Typeface = TwFonts.regular(context)
    private val light: Typeface = TwFonts.light(context)

    var topInset: Int = 0
        set(v) {
            field = v
            topSpace.layoutParams = topSpace.layoutParams.apply { height = v }
        }

    private val notifListener: () -> Unit = { if (shown) bindNotifications() }
    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = bindClock()
    }

    init {
        setBackgroundColor(BLACK)
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
        column.orientation = LinearLayout.VERTICAL
        addView(column, LayoutParams(MATCH, MATCH))
        column.addView(topSpace, LinearLayout.LayoutParams(MATCH, 0))
        column.addView(buildHeader(), LinearLayout.LayoutParams(MATCH, dp(39f)))

        val qs = FrameLayout(context)
        rowScroller.isHorizontalScrollBarEnabled = false
        rowScroller.overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        rowStrip.orientation = LinearLayout.HORIZONTAL
        rowScroller.addView(rowStrip, ViewGroup.LayoutParams(WRAP, WRAP))
        qs.addView(rowScroller, LayoutParams(MATCH, WRAP))
        grid.orientation = LinearLayout.VERTICAL
        grid.visibility = GONE
        qs.addView(grid, LayoutParams(MATCH, WRAP))
        column.addView(qs, LinearLayout.LayoutParams(MATCH, WRAP))

        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        scroll.isFillViewport = true
        cart.orientation = LinearLayout.VERTICAL
        scroll.addView(cart, ViewGroup.LayoutParams(MATCH, WRAP))
        column.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        filler.visibility = GONE
        column.addView(filler, LinearLayout.LayoutParams(MATCH, 0, 1f))
        column.addView(buildBottom(), LinearLayout.LayoutParams(MATCH, WRAP))

        cart.addView(buildBrightness(), LinearLayout.LayoutParams(MATCH, dp(55f)))
        brightnessDivider.setBackgroundColor(BLACK)
        cart.addView(brightnessDivider, LinearLayout.LayoutParams(MATCH, dp(1f)))
        noneTitle = categoryBar("Keine Benachrichtigungen", null)
        ongoingTitle = categoryBar("Aktuell", null)
        clearBtn = TextView(context)
        latestTitle = categoryBar("Benachrichtigungen", clearBtn)
        ongoingList.orientation = LinearLayout.VERTICAL
        latestList.orientation = LinearLayout.VERTICAL
        cart.addView(noneTitle)
        cart.addView(ongoingTitle)
        cart.addView(ongoingList, LinearLayout.LayoutParams(MATCH, WRAP))
        cart.addView(latestTitle)
        cart.addView(latestList, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    // ------------------------------------------------------------------ Lebenszyklus

    fun onShown() {
        if (shown) return
        shown = true
        setGridMode(false)
        scroll.scrollTo(0, 0)
        rowScroller.scrollTo(0, 0)
        toggles.register { if (shown) { bindToggles(); bindBrightness() } }
        PanelNotifications.addListener(notifListener)
        context.registerReceiver(timeReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, Context.RECEIVER_EXPORTED)
        rebuildToggles(true)
        brightnessGroup.visibility = if (prefs.panelBrightness) VISIBLE else GONE
        brightnessDivider.visibility = brightnessGroup.visibility
        bindClock()
        bindBrightness()
        bindNotifications()
        bindCarrier()
        requestFocus()
    }

    fun onHidden() {
        if (!shown) return
        shown = false
        dismissMenu()
        toggles.unregister()
        PanelNotifications.removeListener(notifListener)
        runCatching { context.unregisterReceiver(timeReceiver) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                when {
                    menu != null -> dismissMenu()
                    gridMode -> setGridMode(false)
                    else -> host.collapse()
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != builtForWidth) post { rebuildToggles(true) }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && menu != null) {
            val m = menu!!
            val inside = ev.x >= m.left && ev.x <= m.right && ev.y >= m.top && ev.y <= m.bottom
            if (!inside) { dismissMenu(); return true }
        }
        return super.onInterceptTouchEvent(ev)
    }

    // ------------------------------------------------------------------ Kopf

    private fun buildHeader(): View {
        val header = LinearLayout(context)
        header.orientation = LinearLayout.HORIZONTAL
        header.setBackgroundColor(BLACK)
        header.gravity = Gravity.CENTER_VERTICAL

        val datetime = LinearLayout(context)
        datetime.orientation = LinearLayout.HORIZONTAL
        datetime.gravity = Gravity.CENTER_VERTICAL
        clock.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 32f)
        clock.setTextColor(WHITE)
        clock.typeface = light
        clock.isSingleLine = true
        clock.includeFontPadding = true
        datetime.addView(clock, LinearLayout.LayoutParams(WRAP, WRAP).apply {
            leftMargin = dp(4f)
            topMargin = -dp(3f)
        })
        date.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        date.setTextColor(0xffcbcbcb.toInt())
        date.typeface = regular
        date.isSingleLine = true
        // Nach isSingleLine setzen: setSingleLine ersetzt die TransformationMethod (sonst keine Großbuchstaben).
        date.isAllCaps = true
        date.ellipsize = TextUtils.TruncateAt.END
        date.gravity = Gravity.BOTTOM or Gravity.START
        datetime.addView(date, LinearLayout.LayoutParams(MATCH, MATCH).apply {
            leftMargin = dp(8f)
            rightMargin = dp(4f)
            bottomMargin = dp(4f)
        })
        datetime.setOnClickListener { openClock() }
        header.addView(datetime, LinearLayout.LayoutParams(0, MATCH, 1f))

        header.addView(divider(), LinearLayout.LayoutParams(dp(1f), dp(25f)))
        leftBtn.scaleType = ImageView.ScaleType.CENTER
        leftBtn.background = pressedBg()
        leftBtn.setOnClickListener {
            if (gridMode) host.launch(Intent(context, PanelEditActivity::class.java))
            else host.launch(Intent(Settings.ACTION_SETTINGS))
        }
        header.addView(leftBtn, LinearLayout.LayoutParams(dp(55f), MATCH))
        header.addView(divider(), LinearLayout.LayoutParams(dp(1f), dp(25f)))
        rightBtn.scaleType = ImageView.ScaleType.CENTER
        rightBtn.background = pressedBg()
        rightBtn.setOnClickListener { setGridMode(!gridMode) }
        header.addView(rightBtn, LinearLayout.LayoutParams(dp(55f), MATCH))
        return header
    }

    private fun divider() = ImageView(context).apply {
        setImageResource(R.drawable.qp_header_divider)
        scaleType = ImageView.ScaleType.FIT_XY
    }

    private fun pressedBg(): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0x3302556a))
        addState(intArrayOf(), ColorDrawable(0))
    }

    private fun bindClock() {
        val now = Date()
        val h24 = DateFormat.is24HourFormat(context)
        val t = DateFormat.format(if (h24) "H:mm" else "h:mm", now).toString()
        clock.text = if (h24) t else {
            val ampm = DateFormat.format(" a", now).toString()
            SpannableString(t + ampm).apply {
                setSpan(RelativeSizeSpan(0.5f), t.length, t.length + ampm.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        val pattern = if (Locale.getDefault().language == "de") "E, d. MMMM" else "E, MMMM d"
        date.text = DateFormat.format(pattern, now)
    }

    private fun openClock() {
        val i = context.packageManager.getLaunchIntentForPackage("de.oxa.touchwiz.clock")
            ?: Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)
        host.launch(i)
    }

    private fun setGridMode(on: Boolean) {
        gridMode = on
        leftBtn.setImageResource(if (on) R.drawable.qp_btn_edit else R.drawable.qp_btn_quicksettings)
        leftBtn.contentDescription = if (on) "Benachrichtigungsfeld bearbeiten" else "Einstellungen"
        rightBtn.setImageResource(if (on) R.drawable.qp_btn_open else R.drawable.qp_btn_settings)
        rightBtn.contentDescription = if (on) "Benachrichtigungen" else "Schnelleinstellungen"
        rowScroller.visibility = if (on) GONE else VISIBLE
        grid.visibility = if (on) VISIBLE else GONE
        scroll.visibility = if (on) GONE else VISIBLE
        filler.visibility = if (on) VISIBLE else GONE
        if (shown) rebuildToggles(false)
    }

    // ------------------------------------------------------------------ Schnelleinstellungen

    private fun rebuildToggles(force: Boolean) {
        val w = width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        if (!force && builtForWidth == w && toggleViews.isNotEmpty()) { bindToggles(); return }
        builtForWidth = w
        toggleViews.clear()
        rowStrip.removeAllViews()
        grid.removeAllViews()
        val gap = dp(1f)
        val cols = PanelModel.COLUMNS
        val base = (w - gap * (cols - 1)) / cols
        val extra = w - (base * cols + gap * (cols - 1))
        val bh = dp(92f)
        val order = PanelModel.layout(prefs.quickOrder, prefs.quickActive).active
        order.forEachIndexed { i, id ->
            val b = ToggleButtonView(id)
            toggleViews += b
            rowStrip.addView(b, LinearLayout.LayoutParams(base + if (i % cols < extra) 1 else 0, bh).apply {
                if (i > 0) leftMargin = gap
            })
        }
        order.chunked(cols).forEachIndexed { r, ids ->
            val row = LinearLayout(context)
            row.orientation = LinearLayout.HORIZONTAL
            ids.forEachIndexed { c, id ->
                val b = ToggleButtonView(id)
                toggleViews += b
                row.addView(b, LinearLayout.LayoutParams(base + if (c < extra) 1 else 0, bh).apply {
                    if (c > 0) leftMargin = gap
                })
            }
            grid.addView(row, LinearLayout.LayoutParams(MATCH, bh).apply { if (r > 0) topMargin = gap })
        }
        bindToggles()
    }

    private fun bindToggles() = toggleViews.forEach { it.bind() }

    private fun onToggle(id: ToggleId) {
        when (val r = toggles.click(id)) {
            ToggleResult.Done -> bindToggles()
            is ToggleResult.Open -> host.launch(r.intent)
            is ToggleResult.Global -> host.globalAction(r.action)
            is ToggleResult.Hint -> host.hint(r.text)
        }
    }

    private fun drawableId(name: String): Int =
        resources.getIdentifier(name, "drawable", context.packageName)

    private inner class ToggleButtonView(val id: ToggleId) : LinearLayout(context) {
        private val img = ImageView(context)
        private val txt = TextView(context)
        private val led = ImageView(context)

        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), context.getDrawable(R.drawable.qp_button_bg_pressed))
                addState(intArrayOf(), context.getDrawable(R.drawable.qp_button_bg_normal))
            }
            img.scaleType = ImageView.ScaleType.FIT_CENTER
            addView(img, LayoutParams(MATCH, dp(46f)).apply { topMargin = dp(2f) })
            txt.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            txt.setTextColor(0xff9eb2c3.toInt())
            txt.typeface = regular
            txt.gravity = Gravity.CENTER
            txt.includeFontPadding = false
            txt.setLineSpacing(-3f * density, 1f)
            txt.maxLines = 2
            addView(txt, LayoutParams(MATCH, dp(31f)).apply { topMargin = dp(2f) })
            led.scaleType = ImageView.ScaleType.FIT_XY
            led.setPadding(dp(2f), dp(2f), dp(2f), dp(3f))
            addView(led, LayoutParams(MATCH, dp(11f)))
            setOnClickListener { onToggle(id) }
            setOnLongClickListener {
                host.launch(toggles.settingsFor(id))
                true
            }
        }

        fun bind() {
            val st = toggles.state(id)
            drawableId(toggles.icon(id)).takeIf { it != 0 }?.let { img.setImageResource(it) }
            txt.text = toggles.label(id)
            led.setImageResource(
                when (st) {
                    ToggleState.ON -> R.drawable.qp_led_on
                    ToggleState.OFF -> R.drawable.qp_led_off
                    ToggleState.DIM -> R.drawable.qp_led_dim
                },
            )
            contentDescription = txt.text.toString().replace('\n', ' ') + ", " + when (st) {
                ToggleState.ON -> "an"
                ToggleState.OFF -> "aus"
                ToggleState.DIM -> "nicht verfügbar"
            }
        }
    }

    // ------------------------------------------------------------------ Helligkeit

    private fun buildBrightness(): View {
        val row = brightnessGroup
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setBackgroundColor(BLACK)
        sun.scaleType = ImageView.ScaleType.FIT_CENTER
        row.addView(sun, LinearLayout.LayoutParams(dp(29f), dp(25f)).apply {
            leftMargin = dp(15f)
            rightMargin = dp(5f)
        })
        val bg = context.getDrawable(R.drawable.qp_progress_bg)!!
        val fg = ClipDrawable(context.getDrawable(R.drawable.qp_progress_primary)!!, Gravity.START, ClipDrawable.HORIZONTAL)
        seek.progressDrawable = LayerDrawable(arrayOf(bg, fg)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
        seek.thumb = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), context.getDrawable(R.drawable.qp_thumb_pressed))
            addState(intArrayOf(), context.getDrawable(R.drawable.qp_thumb))
        }
        seek.splitTrack = false
        seek.max = 1000
        seek.minHeight = dp(6f)
        seek.maxHeight = dp(6f)
        seek.setPadding(dp(20f), 0, dp(30f), 0)
        seek.thumbOffset = dp(21f) - dp(20f)
        seek.background = null
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) toggles.setBrightnessFraction(p / 1000f)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {
                if (!toggles.brightnessWritable) askWriteSettings()
            }
            override fun onStopTrackingTouch(sb: SeekBar) = Unit
        })
        row.addView(seek, LinearLayout.LayoutParams(0, WRAP, 1f))
        val auto = LinearLayout(context)
        auto.orientation = LinearLayout.HORIZONTAL
        check.scaleType = ImageView.ScaleType.FIT_CENTER
        auto.addView(check, LinearLayout.LayoutParams(dp(30f), MATCH))
        autoLabel.text = "Auto"
        autoLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
        autoLabel.setTextColor(0xffd7d7d7.toInt())
        autoLabel.typeface = regular
        autoLabel.gravity = Gravity.CENTER
        auto.addView(autoLabel, LinearLayout.LayoutParams(dp(45f), MATCH))
        auto.setOnClickListener {
            if (!toggles.brightnessWritable) askWriteSettings()
            else { toggles.setAutoBrightness(!toggles.autoBrightness()); bindBrightness() }
        }
        auto.setOnTouchListener { _, e ->
            check.isPressed = e.actionMasked == MotionEvent.ACTION_DOWN
            if (e.actionMasked != MotionEvent.ACTION_DOWN) check.isPressed = false
            false
        }
        row.addView(auto, LinearLayout.LayoutParams(WRAP, MATCH))
        return row
    }

    private fun askWriteSettings() {
        host.hint("Für Helligkeit und Drehen bitte „Systemeinstellungen ändern“ für TouchWiz erlauben.")
        host.launch(toggles.writeSettingsGrant())
    }

    private fun bindBrightness() {
        val auto = toggles.autoBrightness()
        sun.setImageResource(if (auto) R.drawable.qp_brightness_auto_on else R.drawable.qp_brightness_auto_off)
        check.setImageDrawable(StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed),
                context.getDrawable(if (auto) R.drawable.qp_check_on_pressed else R.drawable.qp_check_off_pressed))
            addState(intArrayOf(), context.getDrawable(if (auto) R.drawable.qp_check_on else R.drawable.qp_check_off))
        })
        if (!seek.isPressed) seek.progress = (toggles.brightnessFraction() * 1000).toInt()
        seek.isEnabled = !auto
        seek.alpha = if (auto) 0.5f else 1f
    }

    // ------------------------------------------------------------------ Liste

    private fun categoryBar(title: String, clear: TextView?): View {
        val bar = LinearLayout(context)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.setBackgroundColor(0xff303b43.toInt())
        bar.layoutParams = LinearLayout.LayoutParams(MATCH, dp(28f))
        val t = TextView(context)
        t.text = title
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
        t.setTextColor(0xffadc1d6.toInt())
        t.typeface = regular
        t.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        t.setPadding(dp(11f), 0, 0, 0)
        t.isSingleLine = true
        bar.addView(t, LinearLayout.LayoutParams(0, MATCH, 1f))
        if (clear != null) {
            clear.text = "Löschen"
            clear.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
            clear.setTextColor(WHITE)
            clear.typeface = regular
            clear.gravity = Gravity.CENTER
            clear.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), context.getDrawable(R.drawable.qp_clear_pressed))
                addState(intArrayOf(), context.getDrawable(R.drawable.qp_clear_normal))
            }
            // Nach dem Hintergrund setzen, sonst verschiebt der 9-Patch-Innenabstand den Text nach unten.
            clear.setPadding(0, 0, 0, 0)
            clear.includeFontPadding = false
            clear.setOnClickListener { clearAll() }
            bar.addView(clear, LinearLayout.LayoutParams(dp(123f), MATCH).apply { rightMargin = dp(4f) })
        }
        return bar
    }

    private fun clearAll() {
        val rows = (0 until latestList.childCount).map { latestList.getChildAt(it) }
            .filter { v -> (v.tag as? PanelItem)?.clearable == true }
        if (rows.isEmpty()) { PanelNotifications.cancelAll(); return }
        rows.forEachIndexed { i, v ->
            v.animate().translationX(width.toFloat()).alpha(0f).setStartDelay(i * 40L).setDuration(180L).start()
        }
        // Wie PhoneStatusBar (4.3): nach der Löschen-Animation alles Entfernbare löschen und Feld schließen.
        postDelayed({
            PanelNotifications.cancelAll()
            host.collapse()
        }, rows.size * 40L + 200L)
    }

    private fun bindNotifications() {
        val items = PanelNotifications.items
        val byKey = items.associateBy { it.key }
        val sections = PanelModel.sections(items.map { it.entry() })
        noneTitle.visibility = if (sections.empty) VISIBLE else GONE
        ongoingTitle.visibility = if (sections.ongoing.isNotEmpty()) VISIBLE else GONE
        latestTitle.visibility = if (sections.latest.isNotEmpty()) VISIBLE else GONE
        clearBtn.visibility = if (sections.clearable) VISIBLE else INVISIBLE
        fill(ongoingList, sections.ongoing.mapNotNull { byKey[it.key] }, expandFirst = false)
        fill(latestList, sections.latest.mapNotNull { byKey[it.key] }, expandFirst = true)
    }

    private fun fill(list: LinearLayout, items: List<PanelItem>, expandFirst: Boolean) {
        list.removeAllViews()
        items.forEachIndexed { i, item ->
            list.addView(runCatching { NotificationRow(item, expandFirst && i == 0) }.getOrElse { View(context) },
                LinearLayout.LayoutParams(MATCH, WRAP))
            list.addView(View(context).apply { background = RowDivider() }, LinearLayout.LayoutParams(MATCH, dp(1f)))
        }
    }

    private fun bindCarrier() {
        val tm = context.getSystemService(TelephonyManager::class.java)
        val sim = runCatching { tm.simState }.getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)
        val name = runCatching { tm.networkOperatorName }.getOrNull().orEmpty()
            .ifBlank { runCatching { tm.simOperatorName }.getOrNull().orEmpty() }
        carrier.text = when {
            sim == TelephonyManager.SIM_STATE_ABSENT -> "Keine SIM-Karte"
            name.isBlank() -> "Kein Netz"
            else -> name
        }
    }

    private fun buildBottom(): View {
        val bottom = LinearLayout(context)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.addView(View(context).apply { setBackgroundColor(0xff405260.toInt()) },
            LinearLayout.LayoutParams(MATCH, maxOf(1, (0.4f * density + 0.5f).toInt())))
        carrier.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        carrier.setTextColor(0xff999999.toInt())
        carrier.typeface = regular
        carrier.gravity = Gravity.CENTER
        carrier.isSingleLine = true
        carrier.ellipsize = TextUtils.TruncateAt.END
        carrier.background = tile(R.drawable.qp_carrier_tile)
        bottom.addView(carrier, LinearLayout.LayoutParams(MATCH, dp(24f)))
        val handle = View(context)
        handle.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), context.getDrawable(R.drawable.qp_close_on))
            addState(intArrayOf(), context.getDrawable(R.drawable.qp_close_off))
        }
        bottom.addView(handle, LinearLayout.LayoutParams(MATCH, dp(10f)))
        bottom.setOnTouchListener { _, e ->
            handle.isPressed = e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE
            host.handleTouch(e)
        }
        return bottom
    }

    private fun tile(id: Int): Drawable {
        val bmp = BitmapFactory.decodeResource(resources, id)
        return if (bmp == null) ColorDrawable(0xff060606.toInt())
        else BitmapDrawable(resources, bmp).apply { setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    }

    // ------------------------------------------------------------------ Benachrichtigungszeile

    private fun appLabel(pkg: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))).toString()
    }.getOrDefault(pkg)

    private fun text(v: Float, color: Int) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, v)
        setTextColor(color)
        typeface = regular
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
    }

    /** Zeile nach notification_template_base.xml (TouchWiz) inkl. Wischen zum Entfernen. */
    private inner class NotificationRow(val item: PanelItem, expanded: Boolean) : FrameLayout(context) {
        private val content = FrameLayout(context)
        private var downX = 0f
        private var downY = 0f
        private var swiping = false
        private var vt: VelocityTracker? = null
        private val slop = ViewConfiguration.get(context).scaledTouchSlop

        init {
            tag = item
            val n = item.sbn.notification
            val ex = n.extras
            content.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0xff02556a.toInt()))
                addState(intArrayOf(), ColorDrawable(BLACK))
            }
            content.minimumHeight = dp(64f)
            addView(content, LayoutParams(MATCH, WRAP))

            val icon = ImageView(context)
            icon.scaleType = ImageView.ScaleType.CENTER_INSIDE
            val large = n.getLargeIcon()?.let { runCatching { it.loadDrawable(context) }.getOrNull() }
            icon.setImageDrawable(large ?: n.smallIcon?.let { runCatching { it.loadDrawable(context) }.getOrNull() })
            content.addView(icon, LayoutParams(dp(40f), dp(40f)).apply {
                leftMargin = dp(7f)
                topMargin = dp(12f)
            })

            val col = LinearLayout(context)
            col.orientation = LinearLayout.VERTICAL
            col.setPadding(0, dp(2f), dp(8f), dp(2f))
            col.minimumHeight = dp(64f)
            col.gravity = Gravity.CENTER_VERTICAL
            content.addView(col, LayoutParams(MATCH, WRAP).apply { leftMargin = dp(55f) })

            val line1 = LinearLayout(context)
            line1.orientation = LinearLayout.HORIZONTAL
            line1.setPadding(0, dp(4f), 0, 0)
            val title = text(20f, 0xffe6e6e6.toInt())
            title.text = ex.getCharSequence(Notification.EXTRA_TITLE_BIG)?.takeIf { expanded }
                ?: ex.getCharSequence(Notification.EXTRA_TITLE) ?: appLabel(item.sbn.packageName)
            line1.addView(title, LinearLayout.LayoutParams(0, WRAP, 1f))
            line1.addView(timeView(n), LinearLayout.LayoutParams(WRAP, WRAP).apply {
                leftMargin = dp(4f)
                gravity = Gravity.CENTER_VERTICAL
            })
            col.addView(line1, LinearLayout.LayoutParams(MATCH, WRAP))

            val max = ex.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
            val indeterminate = ex.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
            if (max > 0 || indeterminate) {
                val pb = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
                pb.isIndeterminate = indeterminate
                if (!indeterminate) {
                    pb.progressDrawable = LayerDrawable(arrayOf(
                        context.getDrawable(R.drawable.qp_progress_bg)!!,
                        ClipDrawable(context.getDrawable(R.drawable.qp_progress_primary)!!, Gravity.START, ClipDrawable.HORIZONTAL),
                    )).apply {
                        setId(0, android.R.id.background)
                        setId(1, android.R.id.progress)
                    }
                    pb.max = max
                    pb.progress = ex.getInt(Notification.EXTRA_PROGRESS, 0)
                }
                col.addView(pb, LinearLayout.LayoutParams(MATCH, dp(6f)).apply { topMargin = dp(2f); bottomMargin = dp(2f) })
            }

            val line3 = LinearLayout(context)
            line3.orientation = LinearLayout.HORIZONTAL
            line3.gravity = Gravity.CENTER_VERTICAL
            val body = text(15f, 0xff9b9b9b.toInt())
            val main = contentText(ex)
            val big = if (expanded) bigText(ex) else null
            body.text = main
            line3.addView(body, LinearLayout.LayoutParams(0, WRAP, 1f))
            val info = (ex.getCharSequence(Notification.EXTRA_INFO_TEXT) ?: ex.getCharSequence(Notification.EXTRA_SUB_TEXT)
                ?: n.number.takeIf { it > 0 }?.toString())
            if (!info.isNullOrBlank()) {
                val iv = text(12f, 0xff999999.toInt())
                iv.text = info
                iv.setPadding(dp(8f), 0, 0, 0)
                line3.addView(iv, LinearLayout.LayoutParams(WRAP, WRAP))
            }
            if (!main.isNullOrBlank() || !info.isNullOrBlank()) col.addView(line3, LinearLayout.LayoutParams(MATCH, WRAP))
            if (!big.isNullOrBlank() && big.toString() != main?.toString()) {
                body.visibility = if (main.isNullOrBlank()) GONE else VISIBLE
                val bt = text(15f, 0xff9b9b9b.toInt())
                bt.isSingleLine = false
                bt.maxLines = 8
                bt.text = big
                body.visibility = GONE
                col.addView(bt, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(4f) })
            }

            val media = ex.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") == true
            val actions = n.actions.orEmpty().filter { it.remoteInputs.isNullOrEmpty() && it.actionIntent != null }
            if ((expanded || media) && actions.isNotEmpty()) addActions(col, actions.take(3))

            content.setOnClickListener { open() }
            content.setOnLongClickListener {
                showAppInfo(this, item.sbn.packageName)
                true
            }
            content.contentDescription = "${title.text}, ${main ?: ""}"
        }

        private fun contentText(ex: android.os.Bundle): CharSequence? {
            val msgs = ex.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)
            val last = msgs?.lastOrNull() as? android.os.Bundle
            return last?.getCharSequence("text") ?: ex.getCharSequence(Notification.EXTRA_TEXT)
        }

        private fun bigText(ex: android.os.Bundle): CharSequence? =
            ex.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n")

        private fun timeView(n: Notification): View {
            if (n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) {
                return Chronometer(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
                    setTextColor(0xff9b9b9b.toInt())
                    typeface = regular
                    base = n.`when` - System.currentTimeMillis() + SystemClock.elapsedRealtime()
                    isCountDown = n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
                    start()
                }
            }
            val whenMs = n.`when`.takeIf { it > 0 } ?: item.sbn.postTime
            val t = text(15f, 0xff9b9b9b.toInt())
            val now = Calendar.getInstance()
            val c = Calendar.getInstance().apply { timeInMillis = whenMs }
            val today = now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR)
            t.text = if (today) DateFormat.getTimeFormat(context).format(Date(whenMs))
            else DateFormat.getDateFormat(context).format(Date(whenMs))
            return t
        }

        private fun addActions(col: LinearLayout, actions: List<Notification.Action>) {
            col.addView(View(context).apply { setBackgroundColor(0xff3f464f.toInt()) },
                LinearLayout.LayoutParams(MATCH, dp(1f)).apply { topMargin = dp(6f) })
            val row = LinearLayout(context)
            row.orientation = LinearLayout.HORIZONTAL
            actions.forEachIndexed { i, a ->
                if (i > 0) row.addView(View(context).apply { setBackgroundColor(0xff3f464f.toInt()) },
                    LinearLayout.LayoutParams(dp(1f), dp(28f)).apply { gravity = Gravity.CENTER_VERTICAL })
                val b = text(14f, 0xffd7d7d7.toInt())
                b.text = a.title
                b.gravity = Gravity.CENTER_VERTICAL or Gravity.START
                b.setPadding(dp(8f), 0, dp(8f), 0)
                b.compoundDrawablePadding = dp(6f)
                a.getIcon()?.let { ic ->
                    runCatching { ic.loadDrawable(context) }.getOrNull()?.let { d ->
                        d.setBounds(0, 0, dp(24f), dp(24f))
                        b.setCompoundDrawables(d, null, null, null)
                    }
                }
                b.background = pressedRowBg()
                b.setOnClickListener {
                    host.sendIntent(a.actionIntent)
                }
                row.addView(b, LinearLayout.LayoutParams(0, dp(44f), 1f))
            }
            col.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        }

        private fun open() {
            val n = item.sbn.notification
            val pi = n.contentIntent ?: n.fullScreenIntent
            if (pi != null) host.sendIntent(pi) else host.collapse()
            if ((n.flags and Notification.FLAG_AUTO_CANCEL) != 0) PanelNotifications.cancel(item.key)
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            track(e)
            return swiping
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            track(e)
            return swiping || super.onTouchEvent(e)
        }

        private fun track(e: MotionEvent) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    swiping = false
                    vt?.recycle()
                    vt = VelocityTracker.obtain()
                    vt?.addMovement(e)
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!swiping && item.clearable && abs(dx) > slop && abs(dx) > abs(dy) * 1.5f) {
                        swiping = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        content.isPressed = false
                        content.cancelLongPress()
                    }
                    if (swiping) {
                        content.translationX = dx
                        content.alpha = (1f - abs(dx) / width.coerceAtLeast(1)).coerceIn(0.2f, 1f)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (swiping) {
                        vt?.addMovement(e)
                        vt?.computeCurrentVelocity(1000)
                        val vx = vt?.xVelocity ?: 0f
                        val dx = content.translationX
                        val fling = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 6f
                        if (e.actionMasked == MotionEvent.ACTION_UP && PanelModel.dismissBySwipe(dx, width.toFloat(), vx, fling)) {
                            val target = if (dx >= 0) width.toFloat() else -width.toFloat()
                            content.animate().translationX(target).alpha(0f).setDuration(150L)
                                .setListener(object : AnimatorListenerAdapter() {
                                    override fun onAnimationEnd(animation: Animator) {
                                        PanelNotifications.cancel(item.key)
                                    }
                                }).start()
                        } else {
                            content.animate().translationX(0f).alpha(1f).setDuration(150L).start()
                        }
                        swiping = false
                    }
                    vt?.recycle()
                    vt = null
                }
            }
        }
    }

    private fun pressedRowBg(): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0xff02556a.toInt()))
        addState(intArrayOf(), ColorDrawable(0))
    }

    // ------------------------------------------------------------------ App-Info-Menü (langer Druck)

    private fun showAppInfo(anchor: View, pkg: String) {
        dismissMenu()
        val m = TextView(context)
        m.text = "App-Info"
        m.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
        m.setTextColor(WHITE)
        m.typeface = regular
        m.gravity = Gravity.CENTER_VERTICAL
        m.setPadding(dp(16f), 0, dp(32f), 0)
        m.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), ColorDrawable(0xff02556a.toInt()))
            addState(intArrayOf(), ColorDrawable(0xff1f2a32.toInt()))
        }
        m.elevation = dp(8f).toFloat()
        m.setOnClickListener {
            dismissMenu()
            host.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
        }
        val loc = IntArray(2)
        val me = IntArray(2)
        anchor.getLocationInWindow(loc)
        getLocationInWindow(me)
        val lp = LayoutParams(WRAP, dp(48f))
        lp.leftMargin = dp(55f)
        lp.topMargin = (loc[1] - me[1] + anchor.height / 2).coerceAtMost(height - dp(96f))
        addView(m, lp)
        menu = m
    }

    private fun dismissMenu() {
        menu?.let { removeView(it) }
        menu = null
    }

    /** 1-dp-Trenner zwischen Zeilen: obere Hälfte #3f464f, untere fast schwarz (wie Original). */
    private class RowDivider : Drawable() {
        private val p = Paint()
        override fun draw(canvas: Canvas) {
            val b = bounds
            val half = maxOf(1, b.height() / 2)
            p.color = 0xff3f464f.toInt()
            canvas.drawRect(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), (b.top + half).toFloat(), p)
            p.color = 0xff010101.toInt()
            canvas.drawRect(b.left.toFloat(), (b.top + half).toFloat(), b.right.toFloat(), b.bottom.toFloat(), p)
        }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val BLACK = 0xff000000.toInt()
        private const val WHITE = 0xffffffff.toInt()
    }
}
