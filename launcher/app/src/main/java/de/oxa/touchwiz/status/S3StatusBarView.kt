package de.oxa.touchwiz.status

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import de.oxa.touchwiz.theme.TwFonts
import de.oxa.touchwiz.ui.Corners
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * S3-Statusleiste (SystemUI layout/status_bar.xml + signal_cluster_view.xml).
 *
 * Ästhetischer Mittelweg für moderne Displays: eine durchgehende, dezent blaugraue Fläche
 * statt schwarzem Kamerabalken plus separatem S3-Streifen. Kleine Symbole mittig, mit echten
 * Abständen zu Displayrundungen und Aussparungen. Opaque, damit in anderen Apps keine
 * System-Symbole hindurchscheinen. Maße in echten dp wie beim S3:
 * Symbole 18 dp hoch, Uhr 18 dp (status_bar_clock_text_size), Symbolbereich 74 % Deckkraft.
 * Links Benachrichtigungssymbole, rechts Wecker, Bluetooth, Lautlos/Vibration, WLAN mit
 * Aktivitätspfeilen, Netztyp mit Pfeilen, Signal bzw. Flugmodus, TouchWiz-Akku und Uhr.
 */
class S3StatusBarView(context: Context) : View(context) {

    /** Wischen nach unten (nur im Launcher; das Overlay lässt Berührungen durch). */
    var onPullDown: (() -> Unit)? = null

    /** Bereich der Kameraaussparung (Ansichtskoordinaten). */
    var cutout: Rect? = null
        set(v) {
            field = v
            invalidate()
        }

    private var st = StatusHub.state
    private val listener: (StatusSnapshot) -> Unit = { s ->
        st = s
        invalidate()
    }
    private val tick = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = invalidate()
    }

    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = TwFonts.regular(context)
        textSize = dp(18f)
    }
    private val bg = Paint()
    private val cache = HashMap<String, Drawable?>()
    private val white = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
    private val notifDrawables = HashMap<String, Drawable?>()

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun d(name: String): Drawable? = cache.getOrPut(name) {
        val id = resources.getIdentifier(name, "drawable", context.packageName)
        if (id == 0) null else context.getDrawable(id)?.mutate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        StatusHub.addListener(context, listener)
        context.registerReceiver(
            tick,
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            },
        )
    }

    override fun onDetachedFromWindow() {
        StatusHub.removeListener(listener)
        runCatching { context.unregisterReceiver(tick) }
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        bg.shader = LinearGradient(0f, 0f, 0f, h.coerceAtLeast(1).toFloat(),
            0xFF233440.toInt(), 0xFF17212B.toInt(), Shader.TileMode.CLAMP)
    }

    /** TouchWiz-Akku: Stufen aus tw_stat_sys_battery*.xml (maxLevel 4/10/20/34/49/64/79/94/100). */
    private fun battName(): String {
        val l = st.battLevel
        val step = when {
            l <= 4 -> 4
            l <= 10 -> 10
            l <= 20 -> 20
            l <= 34 -> 34
            l <= 49 -> 49
            l <= 64 -> 64
            l <= 79 -> 79
            l <= 94 -> 94
            else -> 100
        }
        return when {
            st.notCharging -> "sb_batt_nc_$step"
            st.charging -> "sb_batt_charge_$step"
            else -> "sb_batt_$step"
        }
    }

    private fun activityIcon(a: Int): Drawable? = d(
        when (a) {
            1 -> "sb_act_in"
            2 -> "sb_act_out"
            3 -> "sb_act_inout"
            else -> "sb_act_none"
        },
    )

    /** Symbole des rechten Bereichs von rechts nach links (ohne Uhr). */
    private fun systemIcons(): List<Drawable> {
        val out = ArrayList<Drawable>()
        d(battName())?.let { out.add(it) }
        if (st.airplane) {
            d("sb_airplane")?.let { out.add(it) }
        } else {
            val sig = when {
                !st.simReady -> "sb_no_sim"
                st.signal < 0 -> "sb_signal_null"
                else -> "sb_signal_${st.signal}"
            }
            d(sig)?.let { out.add(it) }
            val type = st.dataType
            if (st.simReady && st.mobileData && type != null) {
                // Netztyp oben, Aktivitätspfeile darunter (gleiches 40x36-Feld)
                d("sb_data_$type")?.let { out.add(StackDrawable(it, activityIcon(st.activity))) }
            }
        }
        if (st.wifi) {
            // wifi_combo: Fächer oben, darunter immer die Pfeile (grau, gelb = empfangen, grün = senden)
            d("sb_wifi_${st.wifiLevel.coerceIn(0, 4)}")?.let { out.add(StackDrawable(it, activityIcon(st.wifiActivity))) }
        }
        when (st.ringer) {
            AudioManager.RINGER_MODE_VIBRATE -> d("sb_vibrate")?.let { out.add(it) }
            AudioManager.RINGER_MODE_SILENT -> d("sb_silent")?.let { out.add(it) }
        }
        if (st.bluetooth) d("sb_bluetooth")?.let { out.add(it) }
        if (st.alarm) d("sb_alarm")?.let { out.add(it) }
        return out
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        // Eine einzige ruhige Fläche; die Symbolzeile bleibt klein und sitzt vertikal mittig.
        val stripH = dp(25f).coerceAtMost(h)
        val stripTop = (h - stripH) / 2f
        canvas.drawRect(0f, 0f, w, h, bg)

        val iconH = dp(18f)
        val top = stripTop + (stripH - iconH) / 2f
        val alpha = (0.74f * 255).toInt()
        // Abgerundete Displayecken: Inhalt nicht in die Rundung setzen
        val cut = cutout?.takeIf { it.bottom > stripTop }
        val corner = Corners.bandInsets(this, stripTop, stripTop + stripH)
        val padL = maxOf(dp(6f), corner[0] + dp(4f), if (cut != null && cut.left <= 0) cut.right + dp(4f) else 0f)
        val padR = maxOf(dp(6f), corner[1] + dp(4f), if (cut != null && cut.right >= w) w - cut.left + dp(4f) else 0f)

        // Rechts: Uhr (paddingLeft 3 dp)
        var x = w - padR
        val time = SimpleDateFormat(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date())
        clockPaint.textSize = dp(18f)
        clockPaint.alpha = alpha
        val tw = clockPaint.measureText(time)
        val fm = clockPaint.fontMetrics
        canvas.drawText(time, x - tw, stripTop + stripH / 2f - (fm.ascent + fm.descent) / 2f, clockPaint)
        x -= tw + dp(3f)

        // Akku, Signal, Netztyp, WLAN, Statussymbole (von rechts nach links)
        val middleCut = cut?.takeIf { it.left > 0 && it.right < w }
        val limit = if (middleCut != null && middleCut.right > w / 2f) middleCut.right + dp(2f) else padL
        for (dr in systemIcons()) {
            val iw = dr.intrinsicWidth.toFloat() / dr.intrinsicHeight.coerceAtLeast(1) * iconH
            if (x - iw < limit) break
            dr.alpha = alpha
            dr.setBounds((x - iw).toInt(), top.toInt(), x.toInt(), (top + iconH).toInt())
            dr.draw(canvas)
            x -= iw
        }

        // Links: Benachrichtigungssymbole (24-dp-Felder, Symbol 18 dp, weiß)
        val leftEnd = minOf(x - dp(8f), middleCut?.left?.toFloat()?.minus(dp(4f)) ?: x)
        var lx = padL
        val slot = dp(24f)
        val notes = st.notifications
        for ((i, n) in notes.withIndex()) {
            val remaining = notes.size - i
            if (lx + slot > leftEnd || (remaining > 1 && lx + 2 * slot > leftEnd)) {
                d("sb_more")?.let { m ->
                    if (lx + slot <= leftEnd) {
                        m.alpha = alpha
                        m.setBounds((lx + (slot - iconH) / 2).toInt(), top.toInt(), (lx + (slot + iconH) / 2).toInt(), (top + iconH).toInt())
                        m.draw(canvas)
                    }
                }
                break
            }
            val dr = notifDrawables.getOrPut(n.key + n.icon.hashCode()) {
                runCatching { n.icon.loadDrawable(context)?.mutate() }.getOrNull()
            } ?: continue
            dr.colorFilter = white
            dr.alpha = alpha
            val inset = (slot - iconH) / 2f
            dr.setBounds((lx + inset).toInt(), top.toInt(), (lx + inset + iconH).toInt(), (top + iconH).toInt())
            dr.draw(canvas)
            lx += slot
        }
        if (notifDrawables.size > 64) notifDrawables.clear()
    }

    // ---- Herunterziehen öffnet die Benachrichtigungen (Launcher) --------------------

    private var downY = 0f
    private var fired = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val cb = onPullDown ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.y
                fired = false
            }
            MotionEvent.ACTION_MOVE -> if (!fired && e.y - downY > slop && abs(e.y - downY) > 0) {
                fired = true
                cb()
            }
            MotionEvent.ACTION_UP -> if (!fired) cb()
        }
        return true
    }
}

/** Zwei gleich große Ebenen übereinander (Netztyp/WLAN-Fächer + Aktivitätspfeile). */
private class StackDrawable(private val a: Drawable, private val b: Drawable?) : Drawable() {
    override fun draw(canvas: Canvas) {
        a.bounds = bounds
        a.draw(canvas)
        b?.let {
            it.bounds = bounds
            it.draw(canvas)
        }
    }

    override fun setAlpha(alpha: Int) {
        a.alpha = alpha
        b?.alpha = alpha
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        a.colorFilter = colorFilter
        b?.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth(): Int = a.intrinsicWidth
    override fun getIntrinsicHeight(): Int = a.intrinsicHeight
}
