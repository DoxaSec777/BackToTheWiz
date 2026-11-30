package de.oxa.touchwiz.widgets

import android.os.Handler
import android.os.Looper
import de.oxa.touchwiz.core.TwCore
import de.oxa.touchwiz.theme.TwPrefs
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

/** Ausgewertete Wetterdaten (aus dem Rust-Kern). */
data class WeatherNow(
    val temp: Int,
    val max: Int?,
    val min: Int?,
    val icon: String,
    val sky: String,
    val land: String,
    val overlay: String,
    val text: String,
    val code: Int = 0,
    val isDay: Boolean = true,
) {
    companion object {
        /** Gespeicherte Daten älterer Versionen (Symbole `aw_wx_*`) gelten als veraltet. */
        fun parse(json: String): WeatherNow? = runCatching {
            require(!json.contains("\"aw_wx_")) { "altes Format" }
            val o = JSONObject(json)
            WeatherNow(
                temp = o.getInt("temp"),
                max = if (o.isNull("max")) null else o.optInt("max"),
                min = if (o.isNull("min")) null else o.optInt("min"),
                icon = o.getString("icon"),
                sky = o.getString("sky"),
                land = o.getString("land"),
                overlay = o.optString("overlay"),
                text = o.optString("text"),
                code = o.optInt("code", 0),
                isDay = o.optBoolean("is_day", !o.optString("sky").contains("night")),
            )
        }.getOrNull()
    }
}

data class Place(val name: String, val admin: String, val country: String, val lat: Double, val lon: Double) {
    val display: String get() = listOf(name, admin, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
}

/**
 * Wetterabruf über Open-Meteo (frei, ohne Konto). Netzwerk im Hintergrund,
 * Auswertung im Rust-Kern, Ergebnis im Cache der [TwPrefs]. Nur die vom Nutzer
 * gewählte Stadt wird übertragen, kein Standort.
 */
class WeatherService(private val prefs: TwPrefs) {

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val listeners = LinkedHashSet<() -> Unit>()

    @Volatile
    var loading = false
        private set

    var lastError: String? = null
        private set

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)
    private fun notifyAll() = main.post { listeners.toList().forEach { it() } }

    val current: WeatherNow? get() = prefs.weatherJson.takeIf { it.isNotEmpty() }?.let { WeatherNow.parse(it) }
    val updatedAt: Long get() = prefs.weatherTime

    /** Aktualisiert, wenn eine Stadt gesetzt ist und die Daten älter als [maxAgeMs] sind. */
    fun refreshIfStale(maxAgeMs: Long = 60 * 60 * 1000L) {
        if (!prefs.hasCity || loading) return
        // Daten aus älteren Versionen (ohne Niederschlagsebene) sofort erneuern
        if (System.currentTimeMillis() - prefs.weatherTime < maxAgeMs && current != null) return
        refresh()
    }

    fun refresh() {
        if (!prefs.hasCity || loading) return
        loading = true
        notifyAll()
        val lat = prefs.weatherLat
        val lon = prefs.weatherLon
        io.execute {
            val url = String.format(
                Locale.ROOT,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                    "&current=temperature_2m,weather_code,is_day&daily=temperature_2m_max,temperature_2m_min" +
                    "&timezone=auto&forecast_days=1",
                lat, lon,
            )
            val res = runCatching { JSONObject(TwCore.weatherForecast(get(url))) }
            main.post {
                loading = false
                val o = res.getOrNull()
                if (o != null && o.optBoolean("ok")) {
                    prefs.weatherJson = o.getJSONObject("weather").toString()
                    prefs.weatherTime = System.currentTimeMillis()
                    lastError = null
                } else {
                    lastError = res.exceptionOrNull()?.message ?: o?.optString("error") ?: "Fehler"
                }
                listeners.toList().forEach { it() }
            }
        }
    }

    /** Ortssuche; [cb] auf dem Haupt-Thread mit Treffern oder Fehlertext. */
    fun search(name: String, cb: (List<Place>, String?) -> Unit) {
        io.execute {
            val q = URLEncoder.encode(name.trim(), "UTF-8")
            val url = "https://geocoding-api.open-meteo.com/v1/search?name=$q&count=8&language=de&format=json"
            val res = runCatching {
                val o = JSONObject(TwCore.weatherPlaces(get(url)))
                if (!o.optBoolean("ok")) error(o.optString("error"))
                val arr = o.getJSONArray("places")
                (0 until arr.length()).map { i ->
                    val p = arr.getJSONObject(i)
                    Place(p.getString("name"), p.optString("admin"), p.optString("country"), p.getDouble("lat"), p.getDouble("lon"))
                }
            }
            main.post { cb(res.getOrDefault(emptyList()), res.exceptionOrNull()?.message) }
        }
    }

    fun setPlace(p: Place) {
        prefs.weatherCity = p.name
        prefs.weatherLat = p.lat
        prefs.weatherLon = p.lon
        prefs.weatherJson = ""
        prefs.weatherTime = 0L
        refresh()
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.setRequestProperty("User-Agent", "TouchWiz-Start/0.2 (Android)")
        try {
            val code = c.responseCode
            if (code !in 200..299) error("HTTP $code")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    fun shutdown() {
        listeners.clear()
        io.shutdownNow()
    }
}
