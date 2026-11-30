package de.oxa.touchwiz.clock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs

/** Classic Galaxy S III / S Duos TouchWiz controls rebuilt from the user's firmware bitmaps. */
object S3 {
    private var light: Typeface? = null
    fun d(context: Context, vararg keys: String): Drawable? = keys.asSequence().mapNotNull { ClockTheme.drawable(context, it) }.firstOrNull()
    fun dp(context: Context, value: Float): Int = (value * context.resources.displayMetrics.density + .5f).toInt()
    fun light(context: Context): Typeface = light ?: runCatching { Typeface.createFromAsset(context.assets, "Roboto-Light.ttf") }
        .getOrDefault(ClockTheme.font(context)).also { light = it }

    fun states(context: Context, normal: String?, pressed: String?, checked: String? = null): StateListDrawable = StateListDrawable().apply {
        pressed?.let { d(context, it) }?.let { addState(intArrayOf(android.R.attr.state_pressed), it) }
        checked?.let { d(context, it) }?.let { addState(intArrayOf(android.R.attr.state_checked), it); addState(intArrayOf(android.R.attr.state_selected), it) }
        normal?.let { d(context, it) }?.let { addState(intArrayOf(), it) }
    }

    /** TextStyle_1/2 from layout/alarm_detail.xml: 20 sp white title, 15 sp blue-grey value. */
    fun title(context: Context, text: String, size: Float = 20f, color: Int = Color.WHITE) = TextView(context).apply {
        this.text = text; textSize = size; setTextColor(color); typeface = ClockTheme.font(context); includeFontPadding = false
        setShadowLayer(.5f, 1f, 1f, 0xC0000000.toInt()); setSingleLine(true)
    }

    fun separator(context: Context) = View(context).apply {
        background = d(context, "cp_fw_tw_list_divider_holo_dark") ?: android.graphics.drawable.ColorDrawable(0xFF464646.toInt())
        layoutParams = LinearLayout.LayoutParams(-1, dp(context, 1f))
    }

    /** android:listSeparatorTextViewStyle in TouchWiz: blue-grey "Weitere Einstellungen" band. */
    fun section(context: Context, text: String) = TextView(context).apply {
        this.text = text; textSize = 18f; setTextColor(Color.WHITE); typeface = Typeface.create(ClockTheme.font(context),Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(context, 16f), 0, dp(context, 16f), 0)
        background = d(context, "cp_fw_tw_list_section_divider_holo_dark", "cp_sub_header_bg")
        layoutParams = LinearLayout.LayoutParams(-1, dp(context, 32f))
    }

    fun listRow(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(context, 64f); setPadding(dp(context, 16f), dp(context, 6f), dp(context, 10f), dp(context, 6f))
        background = states(context, null, "cp_fw_tw_list_pressed_holo_dark"); isClickable = true; isFocusable = true
    }

    /** Title/value row with the round "more" button, as alarm_type_box and alarm_tone_box. */
    fun valueRow(context: Context, label: String, value: String, more: Boolean = true): Pair<LinearLayout, TextView> {
        val row = listRow(context)
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(title(context, label,22f,0xFFC8C8C8.toInt()))
        val valueView = title(context, value, 14f, 0xFF6B6B6B.toInt()).apply { setPadding(0, dp(context, 4f), 0, 0) }
        texts.addView(valueView)
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        if (more) row.addView(ImageView(context).apply { setImageDrawable(d(context, "cp_btn_circle_normal", "cp_list_icon_more_option")); scaleType = ImageView.ScaleType.CENTER_INSIDE },
            LinearLayout.LayoutParams(dp(context, 30f), dp(context, 30f)))
        return row to valueView
    }
}

/** Original Samsung thumb/track nine-patches; I/O are separate, intrinsically sized glyphs. */
class TwSwitch(context: Context) : android.widget.Switch(context) {
    private var assigning=false
    @set:JvmName("setClockChecked")
    var checked: Boolean
        get()=isChecked
        set(value) { assigning=true;try { isChecked=value } finally { assigning=false } }
    var onChange: ((Boolean) -> Unit)? = null
    private fun thumb(background:String,glyph:String):Drawable? {
        val base=S3.d(context,background) ?: return null
        val symbol=S3.d(context,glyph) ?: return base
        return android.graphics.drawable.LayerDrawable(arrayOf(base,symbol)).apply {
            setLayerGravity(1,Gravity.CENTER)
            setLayerSize(1,symbol.intrinsicWidth,symbol.intrinsicHeight)
        }
    }
    init {
        showText=false;splitTrack=false;switchMinWidth=S3.dp(context,96f);switchPadding=0
        setPadding(0,0,0,0);minimumHeight=S3.dp(context,32f);background=null
        trackDrawable=StateListDrawable().apply {
            S3.d(context,"cp_fw_tw_switch_bg_disabled_holo_dark")?.let { addState(intArrayOf(-android.R.attr.state_enabled),it) }
            S3.d(context,"cp_fw_tw_switch_bg_focused_holo_dark")?.let { addState(intArrayOf(android.R.attr.state_focused),it) }
            S3.d(context,"cp_fw_tw_switch_bg_holo_dark")?.let { addState(intArrayOf(),it) }
        }
        thumbDrawable=StateListDrawable().apply {
            thumb("cp_fw_tw_switch_thumb_disabled_holo_dark","cp_fw_tw_switch_disabled_holo_dark")?.let { addState(intArrayOf(-android.R.attr.state_enabled),it) }
            thumb("cp_fw_tw_switch_thumb_pressed_holo_dark","cp_fw_tw_switch_activation_holo_dark")?.let { addState(intArrayOf(android.R.attr.state_pressed,android.R.attr.state_checked),it) }
            thumb("cp_fw_tw_switch_thumb_pressed_holo_dark","cp_fw_tw_switch_disabled_holo_dark")?.let { addState(intArrayOf(android.R.attr.state_pressed),it) }
            thumb("cp_fw_tw_switch_thumb_activated_holo_dark","cp_fw_tw_switch_activation_holo_dark")?.let { addState(intArrayOf(android.R.attr.state_checked),it) }
            thumb("cp_fw_tw_switch_thumb_holo_dark","cp_fw_tw_switch_disabled_holo_dark")?.let { addState(intArrayOf(),it) }
        }
        setOnCheckedChangeListener { _,value -> if(!assigning) onChange?.invoke(value) }
        normalizeDensity(thumbDrawable);normalizeDensity(trackDrawable)
    }
    private fun normalizeDensity(drawable:Drawable?) {
        when(drawable) {
            is android.graphics.drawable.NinePatchDrawable -> drawable.setTargetDensity(resources.displayMetrics)
            is android.graphics.drawable.LayerDrawable -> for(i in 0 until drawable.numberOfLayers) normalizeDensity(drawable.getDrawable(i))
            else -> drawable?.current?.takeIf { it!==drawable }?.let { normalizeDensity(it) }
        }
    }
    override fun drawableStateChanged() {
        super.drawableStateChanged()
        // Native selector/layer construction can reset child nine-patches to their source density.
        normalizeDensity(thumbDrawable);normalizeDensity(trackDrawable)
    }
    override fun onMeasure(widthSpec:Int,heightSpec:Int) {
        normalizeDensity(thumbDrawable);normalizeDensity(trackDrawable)
        super.onMeasure(widthSpec,heightSpec)
    }
}

/** TouchWiz check box (tw_btn_check_on/off_holo_dark). */
class TwCheck(context: Context) : ImageView(context) {
    var checked = false
        set(value) { field = value; refresh() }
    var onChange: ((Boolean) -> Unit)? = null
    init {
        scaleType = ScaleType.CENTER_INSIDE; isClickable = true; isFocusable = true
        setOnClickListener { if (isEnabled) { checked = !checked; onChange?.invoke(checked) } }
        refresh()
    }
    private fun refresh() {
        val mark=if(checked)"on" else "off"
        val state=if(!isEnabled) "_disabled"+(if(isFocused)"_focused" else "") else if(isPressed)"_pressed" else if(isFocused)"_focused" else ""
        setImageDrawable(S3.d(context,"cp_fw_tw_btn_check_${mark}${state}_holo_dark","cp_fw_tw_btn_check_${mark}_holo_dark"))
        alpha=1f
    }
    override fun setEnabled(enabled: Boolean) { super.setEnabled(enabled); refresh() }
    override fun drawableStateChanged() { super.drawableStateChanged(); refresh() }
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info); info.className = "android.widget.CheckBox"; info.isCheckable = true; info.isChecked = checked
    }
}

/** S3 alarm NumberPicker: grey triangles, large light digits, repeat on long press and swipe. */
class S3NumberPicker(context: Context, private val min: Int, private val max: Int, private val label: String) : LinearLayout(context) {
    var value = min
        set(v) { field = v; number.text = String.format(Locale.ROOT, "%02d", v); number.contentDescription = "$label $v" }
    var onChange: ((Int) -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())
    private val number = TextView(context).apply {
        gravity = Gravity.CENTER; textSize = 56f; setTextColor(Color.WHITE); typeface = S3.light(context); includeFontPadding = false
        setShadowLayer(.5f, 1f, 1f, 0xC0000000.toInt())
    }
    private var repeatStep = 0
    private val repeater = object : Runnable { override fun run() { step(repeatStep); handler.postDelayed(this, 90) } }
    init {
        orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        addView(arrow(true), LayoutParams(S3.dp(context, 100f), S3.dp(context, 44f)))
        addView(number, LayoutParams(-1, S3.dp(context, 72f)))
        addView(arrow(false), LayoutParams(S3.dp(context, 100f), S3.dp(context, 44f)))
        value = min
        var lastY = 0f
        number.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lastY = e.y; true }
                MotionEvent.ACTION_MOVE -> { val dy = e.y - lastY; val unit = S3.dp(context, 24f); if (abs(dy) > unit) { step(if (dy < 0) 1 else -1); lastY = e.y }; true }
                else -> true
            }
        }
    }
    private fun arrow(up: Boolean) = ImageView(context).apply {
        val base = if (up) "cp_alarm_arrow_up" else "cp_alarm_arrow_down"
        setImageDrawable(S3.states(context, base, base + "_pressed")); scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = (if (up) "$label erhöhen" else "$label verringern"); isClickable = true
        setOnClickListener { step(if (up) 1 else -1) }
        setOnLongClickListener { repeatStep = if (up) 1 else -1; handler.post(repeater); true }
        setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) handler.removeCallbacks(repeater); false }
    }
    private fun step(delta: Int) {
        val span = max - min + 1
        value = ((value - min + delta) % span + span) % span + min
        onChange?.invoke(value)
    }
    override fun onDetachedFromWindow() { handler.removeCallbacks(repeater); super.onDetachedFromWindow() }
}

/** S Duos tab strip: four tabs fill the viewport; the fifth remains horizontally scrollable. */
class S3Tabs(context: Context, labels: Array<String>, icons: Array<String>, private val onSelect: (Int) -> Unit) : HorizontalScrollView(context) {
    private val strip = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
    private val tabs = ArrayList<LinearLayout>()
    private val tabLabels = ArrayList<TextView>()
    private val tabIcons = ArrayList<ImageView>()
    private val tabCount = labels.size
    private var selectedIndex = 0
    private var selectionScrollPending = true
    init {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        clipToPadding = false
        background = S3.d(context, "cp_fw_tw_action_bar_tab_bg_dark", "cp_fw_tw_action_bar_tab_bg_holo_dark", "cp_tw_action_bar_tab_bg_dark")
        addView(strip, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        for (i in labels.indices) {
            val tab = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isClickable = true; isFocusable = true
                contentDescription = "Tab ${labels[i]}"
                // tw_tab_indicator_holo: unselected tabs are transparent; the selected state is the 9-patch underline.
                background = S3.states(context, null, "cp_fw_tw_tab_unselected_pressed_holo")
                setOnClickListener { onSelect(i) }
            }
            val icon = ImageView(context).apply { tag = icons[i]; scaleType = ImageView.ScaleType.CENTER_INSIDE }
            val title = TextView(context).apply {
                text = labels[i]; textSize = 15f; gravity = Gravity.CENTER; setSingleLine(true)
                typeface = ClockTheme.font(context); ellipsize = android.text.TextUtils.TruncateAt.END
            }
            tab.addView(icon, LinearLayout.LayoutParams(-1, S3.dp(context, 32f)))
            tab.addView(title, LinearLayout.LayoutParams(-1, -2))
            tabs.add(tab); tabIcons.add(icon); tabLabels.add(title)
            strip.addView(tab, LinearLayout.LayoutParams(0, -1))
            if (i < labels.lastIndex) strip.addView(View(context).apply {
                background = S3.d(context, "cp_fw_tw_tab_divider_holo_dark", "cp_fw_tw_tab_divider_holo")
            }, LinearLayout.LayoutParams(S3.dp(context, 1f), -1).apply {
                topMargin = S3.dp(context, 12f); bottomMargin = S3.dp(context, 12f)
            })
        }
    }
    private fun resizeTabs(w: Int) {
        if (w <= 0 || tabCount == 0) return
        val divider = S3.dp(context, 1f)
        val visible = minOf(tabCount, 4)
        val tabWidth = ((w - divider * (visible - 1)) / visible).coerceAtLeast(1)
        tabs.forEach { it.layoutParams = (it.layoutParams as LinearLayout.LayoutParams).apply { width = tabWidth; weight = 0f } }
        strip.layoutParams = (strip.layoutParams as LayoutParams).apply {
            width = tabWidth * tabCount + divider * (tabCount - 1)
        }
        strip.requestLayout()
        selectionScrollPending = true
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resizeTabs(w)
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post { resizeTabs(width) }
    }
    override fun onLayout(changed:Boolean,left:Int,top:Int,right:Int,bottom:Int) {
        super.onLayout(changed,left,top,right,bottom)
        val tab=tabs.getOrNull(selectedIndex) ?: return
        if(!selectionScrollPending || width<=0 || tab.width<=0) return
        // A cold select() precedes measurement: scroll only after real child bounds exist.
        val viewport=width-paddingLeft-paddingRight
        val target=when {
            tab.left<scrollX -> tab.left
            tab.right>scrollX+viewport -> tab.right-viewport
            else -> scrollX
        }
        scrollTo(target.coerceAtLeast(0),0)
        selectionScrollPending=false
    }
    fun select(index: Int) {
        selectedIndex=index
        selectionScrollPending=true
        tabs.forEachIndexed { i, tab ->
            val selected = i == index
            tab.isSelected = selected
            tab.foreground = if (selected) S3.d(context, "cp_fw_tw_tab_selected_bar_holo") else null
            val iconKey = tabIcons[i].tag.toString()
            tabIcons[i].setImageDrawable(S3.d(context, iconKey + if (selected) "_press" else "", iconKey))
            // tab_widget_txt_color: selected #EBEBEB, otherwise #EBF7FF with 0.3 alpha in the source selector.
            tabLabels[i].setTextColor(if (selected) 0xFFEBEBEB.toInt() else 0xB3EBF7FF.toInt())
            if (selected) tabLabels[i].setShadowLayer(1f, 1f, 1f, Color.BLACK)
            else tabLabels[i].setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
        requestLayout()
    }
}

/** S Duos weekday letters (Monday first, layout-sw320dp-hdpi alarm_list_item.xml): light grey, active days light blue. */
fun s3DayLetters(context: Context, mask: Int): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    val letters = arrayOf("M", "D", "M", "D", "F", "S", "S")
    for (i in letters.indices) addView(TextView(context).apply {
        text = letters[i]; textSize = 17f; typeface = ClockTheme.font(context); includeFontPadding = false
        setTextColor(if (mask and (1 shl i) != 0) 0xFF70BBE2.toInt() else 0xFFD7D7D7.toInt())
        setShadowLayer(.5f, 0f, -1f, 0xB3000000.toInt())
    }, LinearLayout.LayoutParams(-2, S3.dp(context, 19f)).apply { rightMargin = S3.dp(context, 5.67f) })
}

/**
 * alarm_list_header.xml / wc_home_main.xml sub header: tw_sub_header_bg_dark, 22sp #D7D7D7 title,
 * vertical divider and create icon; the option button is shown because modern phones lack a menu key.
 */
fun s3SubHeader(context: Context, title: String, heightDp: Float, iconNormal: String, iconPressed: String?,
                onCreate: () -> Unit, onMenu: (View) -> Unit): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
    background = S3.d(context, "cp_tw_sub_header_bg_dark")
    val create = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true; contentDescription = title
        background = S3.states(context, null, "cp_btn_check_press_bg")
        setPadding(S3.dp(context, 20f), 0, 0, 0)
        setOnClickListener { onCreate() }
        setOnLongClickListener { onMenu(this); true }
    }
    create.addView(TextView(context).apply {
        text = title; textSize = 22f; setTextColor(0xFFD7D7D7.toInt()); typeface = ClockTheme.font(context)
        includeFontPadding = false; setSingleLine(true); setShadowLayer(.2f, 0f, -1f, Color.BLACK)
    }, LinearLayout.LayoutParams(0, -2, 1f))
    create.addView(View(context).apply { background = S3.d(context, "cp_tw_divider_vertical_dark") },
        LinearLayout.LayoutParams(S3.dp(context, 1f), S3.dp(context, 28f)).apply { leftMargin = S3.dp(context, 10f) })
    create.addView(ImageView(context).apply {
        setImageDrawable(if (iconPressed == null) S3.d(context, iconNormal) else S3.states(context, iconNormal, iconPressed))
        scaleType = ImageView.ScaleType.CENTER; isDuplicateParentStateEnabled = true
        setPadding(S3.dp(context, 12f), 0, S3.dp(context, 4f), 0)
    }, LinearLayout.LayoutParams(-2, -1))
    addView(create, LinearLayout.LayoutParams(0, -1, 1f))
    addView(View(context).apply { background = S3.d(context, "cp_tw_divider_vertical_dark") },
        LinearLayout.LayoutParams(S3.dp(context, 1f), S3.dp(context, 28f)).apply { leftMargin = S3.dp(context, 7f) })
    addView(ImageView(context).apply {
        setImageDrawable(S3.d(context, "cp_list_icon_more_option")); scaleType = ImageView.ScaleType.CENTER
        background = S3.states(context, null, "cp_btn_check_press_bg"); isClickable = true; isFocusable = true
        contentDescription = "Weitere Optionen"; tag = "clock_more_options"
        setOnClickListener { onMenu(it) }
    }, LinearLayout.LayoutParams(S3.dp(context, 53f), -1))
    layoutParams = LinearLayout.LayoutParams(-1, S3.dp(context, heightDp))
}

/** A plain frame which draws one firmware bitmap across the whole screen. */
class S3Background(context: Context, key: String) : FrameLayout(context) {
    init { background = S3.d(context, key, "cp_clockpackage_bg") }
}
