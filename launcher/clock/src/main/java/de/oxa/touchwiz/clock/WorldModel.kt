package de.oxa.touchwiz.clock

import java.time.Instant

enum class WorldSort { NAME, OFFSET }
enum class DstMode { AUTO, OFF, PLUS_ONE }
data class WorldClockUiSpec(
    val headerHeightDp: Int,
    val headerTitle: String,
    val headerShowsAddIcon: Boolean,
    val rowHeightDp: Int,
    val cityNameDip: Int,
    val digitalTimeDip: Int,
    val dateDifferenceDip: Int,
    val analogClockDp: Int,
    val backgroundColor: Int,
    val usesSkyBackgrounds: Boolean,
    val maxCities: Int
)
data class WorldCity(val name: String, val zone: String, val lat: Double, val lon: Double, val country: String)
data class SavedWorldCity(val city: WorldCity, val dst: DstMode = DstMode.AUTO)
data class WorldTime(val local: java.time.OffsetDateTime, val dayDifference: Long, val isDay: Boolean, val hasDst: Boolean)
data class MapPoint(val x: Double, val y: Double)
data class MapViewport(val left: Double, val top: Double, val width: Double, val height: Double,
    val zoom: Double, val panX: Double, val panY: Double)
enum class WorldViewMode { LIST, MAP }
data class WorldViewState(
    val mode: WorldViewMode = WorldViewMode.LIST,
    val sort: WorldSort = WorldSort.NAME,
    val zoom: Double = 1.0,
    val panX: Double = 0.0,
    val panY: Double = 0.0
)
object WorldProjection {
    fun viewport(width: Double, height: Double, zoom: Double, panX: Double, panY: Double): MapViewport {
        require(width.isFinite() && height.isFinite() && zoom.isFinite() && panX.isFinite() && panY.isFinite())
        require(width > 0.0 && height > 0.0)
        val scale = zoom.coerceIn(1.0, 8.0)
        val mapWidth = minOf(width, height * 2.0) * scale
        val mapHeight = mapWidth / 2.0
        val limitX = maxOf(0.0, (mapWidth - width) / 2.0)
        val limitY = maxOf(0.0, (mapHeight - height) / 2.0)
        val x = panX.coerceIn(-limitX, limitX)
        val y = panY.coerceIn(-limitY, limitY)
        return MapViewport((width - mapWidth) / 2.0 + x, (height - mapHeight) / 2.0 + y,
            mapWidth, mapHeight, scale, x, y)
    }
    /** Normalized coordinates for the generated, cropped 2:1 S3 equirectangular map. */
    fun flat(lat: Double, lon: Double): MapPoint {
        require(lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0)
        return MapPoint((lon + 180.0) / 360.0, (90.0 - lat) / 180.0)
    }
}

object WorldCodec {
    const val MAX_BYTES = 65_536
    private const val MAGIC = 0x53335743
    private const val VERSION = 1

    fun encode(items: List<SavedWorldCity>): ByteArray {
        require(items == WorldModel.clean(items)) { "Ungültige oder doppelte Städteliste." }
        val buffer = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(buffer).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeInt(items.size)
            items.forEach { item ->
                out.writeUTF(item.city.name)
                out.writeUTF(item.city.zone)
                out.writeDouble(item.city.lat)
                out.writeDouble(item.city.lon)
                out.writeUTF(item.city.country)
                out.writeUTF(item.dst.name)
            }
        }
        val body = buffer.toByteArray()
        val result = body + java.security.MessageDigest.getInstance("SHA-256").digest(body)
        require(result.size <= MAX_BYTES) { "Städteliste ist zu groß." }
        return result
    }

    fun decode(bytes: ByteArray): List<SavedWorldCity> {
        require(bytes.size in 44..MAX_BYTES) { "Städteliste ist beschädigt oder zu groß." }
        val body = bytes.copyOfRange(0, bytes.size - 32)
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(body)
        require(java.security.MessageDigest.isEqual(digest, bytes.copyOfRange(body.size, bytes.size))) {
            "Prüfsumme der Städteliste stimmt nicht."
        }
        return java.io.DataInputStream(java.io.ByteArrayInputStream(body)).use { input ->
            require(input.readInt() == MAGIC && input.readInt() == VERSION) { "Unbekanntes Weltuhr-Dateiformat." }
            val count = input.readInt()
            require(count in 0..WorldModel.MAX_CITIES) { "Ungültige Anzahl gespeicherter Städte." }
            val items = List(count) {
                val city = WorldCity(input.readUTF(), input.readUTF(), input.readDouble(), input.readDouble(), input.readUTF())
                SavedWorldCity(city, DstMode.valueOf(input.readUTF()))
            }
            require(input.available() == 0 && WorldModel.clean(items) == items) { "Ungültige gespeicherte Städte." }
            items
        }
    }
}

object WorldModel {
    const val MAX_CITIES = 20

    fun sduosUiSpec(): WorldClockUiSpec = WorldClockUiSpec(
        headerHeightDp = 56,
        headerTitle = "Stadt hinzufügen",
        headerShowsAddIcon = true,
        rowHeightDp = 92,
        cityNameDip = 17,
        digitalTimeDip = 36,
        dateDifferenceDip = 17,
        analogClockDp = 62,
        backgroundColor = 0xFF000000.toInt(),
        usesSkyBackgrounds = false,
        maxCities = MAX_CITIES
    )

    fun sduosDstOptions(): List<Pair<DstMode, String>> = listOf(
        DstMode.AUTO to "Auto",
        DstMode.OFF to "Aus",
        DstMode.PLUS_ONE to "1 Stunde"
    )

    fun toggleView(mode: WorldViewMode): WorldViewMode = when (mode) {
        WorldViewMode.LIST -> WorldViewMode.MAP
        WorldViewMode.MAP -> WorldViewMode.LIST
    }

    fun viewButtonText(mode: WorldViewMode, mapAvailable: Boolean): String = when (mode) {
        WorldViewMode.LIST -> if (mapAvailable) "Karte" else "Karte nicht verfügbar"
        WorldViewMode.MAP -> "Liste"
    }

    fun sortOptions(): List<Pair<WorldSort, String>> = listOf(
        WorldSort.NAME to "Nach Namen",
        WorldSort.OFFSET to "Nach UTC-Versatz"
    )

    fun sortButtonText(sort: WorldSort): String = when (sort) {
        WorldSort.NAME -> "Sortierung: Namen"
        WorldSort.OFFSET -> "Sortierung: UTC"
    }

    fun mapUnavailableMessage(): String = "Offline-Karte nicht verfügbar. Bitte die Liste verwenden."

    fun localizedCountry(country: String): String {
        val code = country.substringBefore(',').trim().uppercase(java.util.Locale.ROOT)
        if (code.length != 2) return country.ifBlank { "Unbekannt" }
        return runCatching { java.util.Locale.Builder().setRegion(code).build().getDisplayCountry(java.util.Locale.GERMAN) }
            .getOrDefault(code).ifBlank { code }
    }

    /** Generated asset key for the original ClockPackage flag_<name>.png bitmap. */
    fun countryFlagKey(country: String): String {
        val code = country.substringBefore(',').trim().uppercase(java.util.Locale.ROOT)
        if (code.length != 2) return "cp_flag_null"
        val aliases = mapOf(
            "CI" to "cote_d_ivoire",
            "CD" to "democratic_republic_of_the_congo",
            "KP" to "north_korea",
            "KR" to "republic_of_korea",
            "SG" to "republic_of_singapore",
            "ZA" to "republic_of_south_africa",
            "TW" to "taiwan",
            "US" to "united_states_of_america",
            "GB" to "united_kingdom",
            "GQ" to "equaorial_guinea",
            "MK" to "macedonia"
        )
        val name = aliases[code] ?: runCatching {
            java.util.Locale.Builder().setRegion(code).build().getDisplayCountry(java.util.Locale.ENGLISH)
                .lowercase(java.util.Locale.ROOT)
                .replace("&", "and")
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
        }.getOrNull()
        return if (name.isNullOrBlank()) "cp_flag_null" else "cp_flag_$name"
    }

    fun gmtLabel(seconds: Int): String {
        val sign = if (seconds < 0) "-" else "+"
        val value = kotlin.math.abs(seconds)
        val hours = value / 3600
        val minutes = value % 3600 / 60
        return if (minutes == 0) "GMT$sign$hours" else "GMT$sign$hours:${minutes.toString().padStart(2, '0')}"
    }

    fun originalDatePattern(): String = "E d MMM, yyyy"

    fun pickerIndex(): String = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"

    fun normalizeViewport(state: WorldViewState, width: Double, height: Double): WorldViewState {
        val viewport = WorldProjection.viewport(width, height, state.zoom, state.panX, state.panY)
        return state.copy(zoom = viewport.zoom, panX = viewport.panX, panY = viewport.panY)
    }

    private val ianaZones = java.time.ZoneId.getAvailableZoneIds()
    fun valid(city: WorldCity): Boolean = city.name.isNotBlank() && city.name.length <= 200 &&
        city.country.length <= 200 && city.zone.length <= 100 &&
        city.lat.isFinite() && city.lat in -90.0..90.0 &&
        city.lon.isFinite() && city.lon in -180.0..180.0 &&
        city.zone in ianaZones

    fun clean(items: List<SavedWorldCity>): List<SavedWorldCity> =
        items.filter { valid(it.city) }.distinctBy { it.city.zone }.take(MAX_CITIES)
    fun add(items: List<SavedWorldCity>, city: WorldCity): List<SavedWorldCity> {
        require(valid(city)) { "Ungültige Stadt oder Zeitzone." }
        require(items.none { it.city.zone == city.zone }) { "Diese Stadt ist bereits vorhanden." }
        require(items.size < MAX_CITIES) { "Es können höchstens 20 Städte gespeichert werden." }
        return items + SavedWorldCity(city)
    }

    fun sort(items: List<SavedWorldCity>, sort: WorldSort, instant: Instant): List<SavedWorldCity> {
        val collator = java.text.Collator.getInstance(java.util.Locale.GERMAN)
        val names = Comparator<SavedWorldCity> { a, b ->
            val value = collator.compare(a.city.name, b.city.name)
            if (value != 0) value else a.city.zone.compareTo(b.city.zone)
        }
        return items.sortedWith(if (sort == WorldSort.NAME) names else
            compareBy<SavedWorldCity> { offsetSeconds(it.city.zone, it.dst, instant) }.then(names))
    }
    fun move(items: List<SavedWorldCity>, from: Int, to: Int): List<SavedWorldCity> {
        if (from !in items.indices || to !in items.indices || from == to) return items
        return items.toMutableList().apply { add(to, removeAt(from)) }
    }
    fun search(cities: List<WorldCity>, query: String): List<WorldCity> {
        val words = folded(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
        val collator = java.text.Collator.getInstance(java.util.Locale.GERMAN)
        return cities.filter { city ->
            val countries = city.country.split(',').map { code ->
                runCatching { java.util.Locale.Builder().setRegion(code).build().getDisplayCountry(java.util.Locale.GERMAN) }
                    .getOrDefault(code)
            }.joinToString(" ")
            val text = folded("${city.name} ${city.country} $countries ${city.zone}")
            words.all { text.contains(it) }
        }.sortedWith { a, b -> collator.compare(a.name, b.name).takeIf { it != 0 }
            ?: a.zone.compareTo(b.zone) }
    }

    private fun folded(text: String): String = java.text.Normalizer.normalize(
        text.lowercase(java.util.Locale.GERMAN).replace('_', ' ').replace("ß", "ss"),
        java.text.Normalizer.Form.NFD
    ).replace(Regex("\\p{M}+"), "").trim()

    fun time(item: SavedWorldCity, instant: Instant, referenceZone: java.time.ZoneId): WorldTime {
        val seconds = offsetSeconds(item.city.zone, item.dst, instant)
        val local = instant.atOffset(java.time.ZoneOffset.ofTotalSeconds(seconds))
        val dayDifference = java.time.temporal.ChronoUnit.DAYS.between(
            instant.atZone(referenceZone).toLocalDate(), local.toLocalDate())
        val standard = java.time.ZoneId.of(item.city.zone).rules.getStandardOffset(instant).totalSeconds
        // Styling is a clock-time convention, not an astronomical sunrise calculation.
        return WorldTime(local, dayDifference, local.hour in 6..17, seconds != standard)
    }

    fun offsetLabel(seconds: Int): String {
        val value = kotlin.math.abs(seconds)
        return String.format(java.util.Locale.GERMAN, "UTC%s%02d:%02d%s",
            if (seconds < 0) "−" else "+", value / 3600, value % 3600 / 60,
            if (value % 60 == 0) "" else String.format(java.util.Locale.GERMAN, ":%02d", value % 60))
    }

    fun offsetSeconds(zone: String, mode: DstMode, instant: Instant): Int {
        val rules = java.time.ZoneId.of(zone).rules
        return when (mode) {
            DstMode.AUTO -> rules.getOffset(instant).totalSeconds
            DstMode.OFF -> rules.getStandardOffset(instant).totalSeconds
            DstMode.PLUS_ONE -> rules.getStandardOffset(instant).totalSeconds + 3600
        }
    }
}
