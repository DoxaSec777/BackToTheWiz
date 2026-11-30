package de.oxa.touchwiz.widgets

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.NinePatchDrawable
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import de.oxa.touchwiz.R
import de.oxa.touchwiz.core.Profile
import de.oxa.touchwiz.theme.TwFonts
import de.oxa.touchwiz.theme.TwPrefs
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * S3-Wetter-Uhr (AccuWeather „WeatherClock“, Typ B 350x209 dp) nach res/layout/widget_main.xml
 * der Firmware: Himmel + Landschaft (+ Regen/Schnee) mit Prägung oben, abgerundeter Maske und
 * Schattenrahmen; Uhrzeit zentriert aus den Ziffergrafiken, darunter das Datum (fett, #F6F7C9);
 * Wettersymbol rechts (Zone 80x55 dp, 94 dp von oben); Temperatur 35 dp mit °C-Grafiken links
 * unten, Stadt (fett) und Wetterlage rechts; AccuWeather-Logo unten links, Aktualisierungszeit
 * und Aktualisieren-Knopf unten rechts. Ohne Stadt: „Stadt hinzufügen“.
 */
class WeatherClockView(
    context: Context,
    profile: Profile,
    private val prefs: TwPrefs,
    private val weather: WeatherService,
    private val onOpenClock: () -> Unit,
    private val onPickCity: () -> Unit,
) : FrameLayout(context) {

    private val s = profile.scale
    private fun dp(v: Float): Int = (v * s * resources.displayMetrics.density + 0.5f).toInt()
    private fun dpF(v: Float): Float = v * s * resources.displayMetrics.density

    private val shadow75 = 0xBF000000.toInt()
    private val roboto: Typeface = TwFonts.regular(context)
    private val robotoBold: Typeface = TwFonts.bold(context)

    private val timeRow = LinearLayout(context)
    private val digits = LinearLayout(context)
    private val ampm = TextView(context)
    private val ampmSpacer = TextView(context)
    private val date = TextView(context)
    private val icon = ImageView(context)
    private val tempRow = LinearLayout(context)
    private val temp = TextView(context)
    private val deg = ImageView(context)
    private val unit = ImageView(context)
    private val rightCol = LinearLayout(context)
    private val city = TextView(context)
    private val state = TextView(context)
    private val logo = ImageView(context)
    private val update = TextView(context)
    private val refresh = ImageView(context)
    private val addCity = TextView(context)

    private var sky: Drawable? = null
    private var land: Drawable? = null
    private var fx: Drawable? = null
    private var emboss: Drawable? = null
    private val mask: Drawable? = context.getDrawable(R.drawable.aw_mask)?.mutate()?.also { d ->
        (d as? NinePatchDrawable)?.paint?.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val frame: Drawable? = context.getDrawable(R.drawable.aw_shadow)
    private var sceneKey = ""

    private val digitRes = intArrayOf(
        R.drawable.aw_time_0, R.drawable.aw_time_1, R.drawable.aw_time_2, R.drawable.aw_time_3, R.drawable.aw_time_4,
        R.drawable.aw_time_5, R.drawable.aw_time_6, R.drawable.aw_time_7, R.drawable.aw_time_8, R.drawable.aw_time_9,
    )

    private val tick = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = updateTime()
    }
    private val weatherListener: () -> Unit = { updateWeather() }

    private fun TextView.style(sizeDp: Float, color: Int, bold: Boolean, dy: Float, radius: Float, shadowColor: Int = shadow75, dx: Float = 0f) {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, dpF(sizeDp))
        setTextColor(color)
        typeface = if (bold) robotoBold else roboto
        setShadowLayer(dpF(radius).coerceAtLeast(0.1f), dpF(dx), dpF(dy), shadowColor)
        includeFontPadding = false
        isSingleLine = true
    }

    init {
        setWillNotDraw(false)
        contentDescription = context.getString(R.string.widget_weather_clock)

        // Uhrzeit (timezone_group: 24 dp von oben, 66 dp hoch, zentriert) + AM/PM rechts daneben
        digits.orientation = LinearLayout.HORIZONTAL
        for (tv in listOf(ampm, ampmSpacer)) tv.style(23f, 0xFFF8F8F8.toInt(), false, 2f, 3f, 0x4C000000, 3f)
        ampmSpacer.visibility = INVISIBLE
        timeRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            addView(ampmSpacer)
            addView(digits, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(66f)))
            addView(ampm)
            isClickable = true
            setOnClickListener { onOpenClock() }
        }
        addView(timeRow, LayoutParams(LayoutParams.WRAP_CONTENT, dp(66f), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = dp(24f) })

        // Datum (datezone: direkt unter der Uhr, 20 dp fett, #F6F7C9)
        date.style(20f, 0xFFF6F7C9.toInt(), true, 2f, 4f)
        date.gravity = Gravity.CENTER_HORIZONTAL
        addView(date, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP).apply { topMargin = dp(24f + 66f - 2f) })

        // Wettersymbol (weathericonzone 80x55 dp, rechts, 94 dp von oben)
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        addView(icon, LayoutParams(dp(80f), dp(55f), Gravity.END or Gravity.TOP).apply { topMargin = dp(94f) })

        // Temperatur (temper_zone: links, über dem Logo) mit °- und C-Grafik
        temp.style(35f, Color.WHITE, false, 2f, 3f)
        tempRow.apply {
            orientation = LinearLayout.HORIZONTAL
            addView(temp)
            addView(deg, LinearLayout.LayoutParams(dp(11f), dp(9.5f)).apply { topMargin = dp(5f); leftMargin = dp(1f) })
            addView(unit, LinearLayout.LayoutParams(dp(17f), dp(20.5f)).apply { topMargin = dp(10f); leftMargin = dp(-3f) })
        }
        deg.setImageResource(R.drawable.aw_deg)
        unit.setImageResource(R.drawable.aw_unit_c)
        addView(tempRow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.START or Gravity.BOTTOM).apply {
            leftMargin = dp(13f)
            bottomMargin = dp(24f)
        })

        // Stadt (fett) + Wetterlage, rechtsbündig
        city.style(14f, Color.WHITE, true, 2f, 3f)
        state.style(14f, Color.WHITE, false, 2f, 3f)
        for (tv in listOf(city, state)) {
            tv.gravity = Gravity.END
            tv.ellipsize = TextUtils.TruncateAt.END
        }
        rightCol.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            addView(city)
            addView(state, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2f) })
            isClickable = true
            setOnClickListener { onPickCity() }
        }
        addView(rightCol, LayoutParams(dp(170f), LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.BOTTOM).apply {
            rightMargin = dp(11f)
            bottomMargin = dp(29f)
        })

        // AccuWeather-Logo (logo_zone: unten links, 15 dp Abstand)
        logo.setImageResource(R.drawable.aw_logo)
        logo.scaleType = ImageView.ScaleType.FIT_START
        addView(logo, LayoutParams(dp(82f), dp(9f), Gravity.START or Gravity.BOTTOM).apply {
            leftMargin = dp(15f)
            bottomMargin = dp(15f)
        })

        // Letzte Aktualisierung (12 dp, 80 % Weiß) und Aktualisieren-Knopf unten rechts
        update.style(12f, 0xCCFFFFFF.toInt(), false, 1f, 2f)
        addView(update, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.END or Gravity.BOTTOM).apply {
            rightMargin = dp(36f)
            bottomMargin = dp(10f)
        })
        refresh.setImageResource(R.drawable.aw_refresh_btn)
        refresh.scaleType = ImageView.ScaleType.FIT_CENTER
        refresh.isClickable = true
        refresh.contentDescription = context.getString(R.string.weather_refresh)
        refresh.setOnClickListener { weather.refresh() }
        addView(refresh, LayoutParams(dp(19f), dp(21f), Gravity.END or Gravity.BOTTOM).apply {
            rightMargin = dp(11f)
            bottomMargin = dp(5f)
        })

        // „Stadt hinzufügen“ (taptoaddcity: fett 20 dp, #F5F5F5, 40 dp über dem unteren Rand)
        addCity.style(20f, 0xFFF5F5F5.toInt(), true, 2f, 4f)
        addCity.text = context.getString(R.string.weather_add_city)
        addCity.gravity = Gravity.CENTER_HORIZONTAL
        addCity.isClickable = true
        addCity.setOnClickListener { onPickCity() }
        addView(addCity, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply { bottomMargin = dp(40f) })

        // Restfläche: Antippen aktualisiert bzw. fragt nach der Stadt
        setOnClickListener { if (prefs.hasCity) weather.refresh() else onPickCity() }

        updateTime()
        updateWeather()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        context.registerReceiver(
            tick,
            IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            },
        )
        weather.addListener(weatherListener)
        updateTime()
        updateWeather()
        weather.refreshIfStale()
    }

    override fun onDetachedFromWindow() {
        runCatching { context.unregisterReceiver(tick) }
        weather.removeListener(weatherListener)
        super.onDetachedFromWindow()
    }

    private fun digit(res: Int, marginRight: Int) = ImageView(context).apply {
        setImageResource(res)
        scaleType = ImageView.ScaleType.FIT_CENTER
        adjustViewBounds = true
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(66f)).apply { rightMargin = marginRight }
    }

    fun updateTime() {
        val now = Date()
        val is24 = DateFormat.is24HourFormat(context)
        val cal = Calendar.getInstance().apply { time = now }
        var h = cal.get(Calendar.HOUR_OF_DAY)
        if (!is24) h = if (h % 12 == 0) 12 else h % 12
        val m = cal.get(Calendar.MINUTE)
        digits.removeAllViews()
        // first_hour, second_hour, clock_dot, first_minute, second_minute (1 dp Abstand nach der ersten Ziffer)
        if (is24 || h >= 10) digits.addView(digit(digitRes[h / 10], dp(1f)))
        digits.addView(digit(digitRes[h % 10], 0))
        digits.addView(digit(R.drawable.aw_time_dot, 0))
        digits.addView(digit(digitRes[m / 10], dp(1f)))
        digits.addView(digit(digitRes[m % 10], 0))
        val ap = if (is24) "" else if (cal.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM"
        ampm.text = ap
        ampmSpacer.text = ap
        val pattern = if (Locale.getDefault().language == "de") "EEE d. MMM" else "EEE. d MMM."
        date.text = SimpleDateFormat(pattern, Locale.getDefault()).format(now)
    }

    fun updateWeather() {
        val hasCity = prefs.hasCity
        val w = weather.current
        addCity.visibility = if (hasCity) GONE else VISIBLE
        for (v in listOf<View>(tempRow, rightCol, icon, update, refresh)) v.visibility = if (hasCity) VISIBLE else GONE
        if (weather.loading) {
            spinRefresh()
        } else {
            refresh.animate().cancel()
            refresh.rotation = 0f
        }
        if (!hasCity || w == null) {
            temp.text = if (hasCity) "--" else ""
            city.text = prefs.weatherCity
            state.text = if (hasCity && weather.lastError != null) context.getString(R.string.weather_conn_failed) else ""
            icon.setImageDrawable(null)
            update.text = if (weather.loading) context.getString(R.string.weather_refreshing) else ""
            if (!hasCity) {
                // Original unconfigured widget: static blue sky/clouds, no invented local weather.
                setScene("aw_sky_default", "", "")
            } else {
                val night = isNight()
                setScene(if (night) "aw_sky_sunny_night" else "aw_sky_sunny_day", if (night) "aw_land_sunny_night" else "aw_land_sunny_day", "")
            }
            return
        }
        temp.text = w.temp.toString()
        city.text = prefs.weatherCity
        state.text = w.text
        icon.setImageDrawable(drawable(w.icon))
        update.text = when {
            weather.loading -> context.getString(R.string.weather_refreshing)
            weather.lastError != null -> context.getString(R.string.weather_conn_failed)
            else -> context.getString(
                R.string.weather_updated,
                SimpleDateFormat(if (DateFormat.is24HourFormat(context)) "dd.MM. HH:mm" else "dd/MM h:mm a", Locale.getDefault())
                    .format(Date(weather.updatedAt)),
            )
        }
        setScene(w.sky, w.land, w.overlay)
    }

    private fun isNight(): Boolean = Calendar.getInstance().get(Calendar.HOUR_OF_DAY).let { it < 6 || it >= 19 }

    private fun spinRefresh() {
        refresh.animate().cancel()
        refresh.rotation = 0f
        refresh.animate().rotationBy(3600f).setDuration(10_000).setInterpolator(LinearInterpolator()).start()
    }

    private fun drawable(name: String): Drawable? {
        if (name.isEmpty()) return null
        val id = resources.getIdentifier(name, "drawable", context.packageName)
        return if (id != 0) context.getDrawable(id) else null
    }

    private fun setScene(skyName: String, landName: String, fxName: String) {
        val key = "$skyName|$landName|$fxName"
        if (key == sceneKey) return
        sceneKey = key
        sky = drawable(skyName)
        land = drawable(landName)
        fx = drawable(fxName)
        emboss = drawable(if (skyName.contains("night")) "aw_emboss_night" else "aw_emboss_day")
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w == 0 || h == 0) return
        // Szene in eine eigene Ebene zeichnen und mit der Maske (widget_masking_bg_jb) abrunden.
        val layer = canvas.saveLayer(0f, 0f, w.toFloat(), h.toFloat(), null)
        for (d in listOf(sky, land, fx)) {
            d ?: continue
            d.setBounds(0, 0, w, h) // fitXY wie im Original
            d.draw(canvas)
        }
        emboss?.let { e ->
            e.setBounds(dp(1f), dp(1f), w - dp(2f), dp(1f) + dp(14f))
            e.draw(canvas)
        }
        mask?.let {
            it.setBounds(0, 0, w, h)
            it.draw(canvas)
        }
        canvas.restoreToCount(layer)
        frame?.let {
            it.setBounds(0, 0, w, h)
            it.draw(canvas)
        }
    }
}
