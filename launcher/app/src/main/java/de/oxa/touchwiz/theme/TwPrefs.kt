package de.oxa.touchwiz.theme

import android.content.Context
import android.graphics.Typeface
import de.oxa.touchwiz.R

/** Launcher-Einstellungen (SharedPreferences „touchwiz“). */
class TwPrefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("touchwiz", Context.MODE_PRIVATE)

    /** Schlüssel aus [TwAssets.wallpapers] oder [WALLPAPER_CUSTOM]. */
    var wallpaper: String
        get() = sp.getString("wallpaper", DEFAULT_WALLPAPER) ?: DEFAULT_WALLPAPER
        set(v) = sp.edit().putString("wallpaper", v).apply()

    /** S3-Statusleiste im Launcher (System-Leiste wird dort ausgeblendet). */
    var s3StatusBar: Boolean
        get() = sp.getBoolean("s3_status_bar", true)
        set(v) = sp.edit().putBoolean("s3_status_bar", v).apply()

    var s3Icons: Boolean
        get() = sp.getBoolean("s3_icons", true)
        set(v) = sp.edit().putBoolean("s3_icons", v).apply()

    var weatherCity: String
        get() = sp.getString("weather_city", "") ?: ""
        set(v) = sp.edit().putString("weather_city", v).apply()

    var weatherLat: Double
        get() = java.lang.Double.longBitsToDouble(sp.getLong("weather_lat", 0L))
        set(v) = sp.edit().putLong("weather_lat", java.lang.Double.doubleToRawLongBits(v)).apply()

    var weatherLon: Double
        get() = java.lang.Double.longBitsToDouble(sp.getLong("weather_lon", 0L))
        set(v) = sp.edit().putLong("weather_lon", java.lang.Double.doubleToRawLongBits(v)).apply()

    /** Letzte ausgewertete Wetterdaten (JSON aus dem Rust-Kern) und Abrufzeit. */
    var weatherJson: String
        get() = sp.getString("weather_json", "") ?: ""
        set(v) = sp.edit().putString("weather_json", v).apply()

    var weatherTime: Long
        get() = sp.getLong("weather_time", 0L)
        set(v) = sp.edit().putLong("weather_time", v).apply()

    /** Einmalige Ergänzung älterer Layouts (Meilenstein 3: Google-Suchleiste). */
    var migratedM3: Boolean
        get() = sp.getBoolean("migrated_m3", false)
        set(v) = sp.edit().putBoolean("migrated_m3", v).apply()

    /** Eigenes S3-Benachrichtigungsfeld statt der System-Leiste (braucht Bedienungshilfe + Benachrichtigungszugriff). */
    var s3Panel: Boolean
        get() = sp.getBoolean("s3_panel", false)
        set(v) = sp.edit().putBoolean("s3_panel", v).apply()

    /** Reihenfolge der Schnelleinstellungen (Namen aus [de.oxa.touchwiz.panel.ToggleId], „;“-getrennt). */
    var quickOrder: String
        get() = sp.getString("qp_order", "") ?: ""
        set(v) = sp.edit().putString("qp_order", v).apply()

    /** Anzahl aktiver Schnelleinstellungen (`notification_panel_active_number_of_apps`, Werk 10). */
    var quickActive: Int
        get() = sp.getInt("qp_active", 10)
        set(v) = sp.edit().putInt("qp_active", v).apply()

    /** Helligkeitsregler im Feld (`notification_panel_brightness_adjustment`, Werk an). */
    var panelBrightness: Boolean
        get() = sp.getBoolean("qp_brightness", true)
        set(v) = sp.edit().putBoolean("qp_brightness", v).apply()

    /** Freisprechmodus: neue Benachrichtigungen vorlesen (S3 „Driving mode“). */
    var drivingMode: Boolean
        get() = sp.getBoolean("qp_driving", false)
        set(v) = sp.edit().putBoolean("qp_driving", v).apply()

    val hasCity: Boolean get() = weatherCity.isNotEmpty()

    companion object {
        const val DEFAULT_WALLPAPER = "s3_default"
        const val WALLPAPER_CUSTOM = "custom"
        const val WALLPAPER_WINDY = "windy_weather"
    }
}

/** Roboto aus der S3-Firmware (Apache-2.0); fällt auf die Systemschrift zurück. */
object TwFonts {
    private var regular: Typeface? = null
    private var light: Typeface? = null
    private var bold: Typeface? = null

    fun regular(ctx: Context): Typeface = regular ?: load(ctx, R.font.tw_roboto_regular).also { regular = it }
    fun light(ctx: Context): Typeface = light ?: load(ctx, R.font.tw_roboto_light).also { light = it }
    fun bold(ctx: Context): Typeface = bold ?: load(ctx, R.font.tw_roboto_bold).also { bold = it }

    private fun load(ctx: Context, id: Int): Typeface =
        runCatching { ctx.resources.getFont(id) }.getOrDefault(Typeface.DEFAULT)
}
