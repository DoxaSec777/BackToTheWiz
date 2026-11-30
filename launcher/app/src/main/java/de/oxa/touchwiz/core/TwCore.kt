package de.oxa.touchwiz.core

/**
 * JNI-Brücke zum Rust-Kern (libtwcore.so, Crate "twcore").
 * Die Funktionsnamen müssen exakt zu den Rust-Exporten passen.
 */
object TwCore {
    init {
        System.loadLibrary("twcore")
    }

    @JvmStatic external fun version(): String

    @JvmStatic external fun computeProfile(
        widthDp: Float,
        heightDp: Float,
        insetTopDp: Float,
        insetBottomDp: Float,
        homeRows: Int,
        menuRows: Int,
    ): String

    @JvmStatic external fun modelOpen(path: String, cols: Int, rows: Int): Long
    @JvmStatic external fun modelIsFresh(handle: Long): Boolean
    @JvmStatic external fun modelInitDefaults(handle: Long, json: String): String
    @JvmStatic external fun modelApply(handle: Long, opJson: String): String
    @JvmStatic external fun modelSnapshot(handle: Long): String
    @JvmStatic external fun modelClose(handle: Long)

    @JvmStatic external fun iconMapLoad(json: String): Boolean

    /** S3-Symbolschlüssel für eine App ("" = keiner). [roles] kommagetrennt. */
    @JvmStatic external fun iconResolve(pkg: String, cls: String, roles: String, label: String): String

    /** Gibt ein Bild mit Schatten zurück: Größe (w + 2*pad) x (h + 2*pad), ARGB. */
    @JvmStatic external fun iconShadow(
        pixels: IntArray,
        w: Int,
        h: Int,
        pad: Int,
        radius: Float,
        dy: Float,
        alpha: Int,
    ): IntArray?

    /** Ortssuche (Open-Meteo Geocoding) auswerten: {"ok", "places":[{name, admin, country, lat, lon}]} */
    @JvmStatic external fun weatherPlaces(json: String): String

    /** Wetter (Open-Meteo Forecast) auswerten: {"ok", "weather":{temp, max, min, code, is_day, icon, sky, land, text}} */
    @JvmStatic external fun weatherForecast(json: String): String

    /** Originale WeatherWall-Perspektive und wetterabhängige Texturwahl; einmal pro Größe/Wetterzustand. */
    @JvmStatic external fun windyScene(width: Float, height: Float, code: Int, day: Boolean): String

    /** Zellenbedarf einer Mindestgröße (dp). */
    @JvmStatic external fun widgetCells(sizeDp: Float, cellDp: Float, gapDp: Float, max: Int): Int
}
