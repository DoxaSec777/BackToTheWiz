package de.oxa.touchwiz.clock

internal data class DeskOptions(
    val analog: Boolean = false, val night: String = "auto", val wallpaper: String = "default",
    val images: List<String> = emptyList(), val color: Int = 0, val hideStatus: Boolean = false,
    val calendar: Boolean = false, val calendarEvents: Boolean = false, val weather: Boolean = false, val shortcutsVisible: Boolean = true,
    val tintShortcuts: Boolean = false, val keepOn: Boolean = true, val brightness: Int = -1,
    val saverMinutes: Int = 0, val shortcuts: List<String> = emptyList(),
)

internal class DeskDataException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

internal object DeskPrefsCodec {
    private val fields = setOf("analog", "night", "wallpaper", "color", "hideStatus", "calendar", "calendarEvents", "weather", "shortcutsVisible", "tintShortcuts", "keepOn", "brightness", "saverMinutes", "imageCount", "shortcutCount")
    fun managed(key: String): Boolean = key in fields || key.matches(Regex("(?:image|shortcut)[0-9]+"))
    fun decode(raw: Map<String, Any?>): DeskOptions {
        fun bad(key: String): Nothing = throw DeskDataException("Ungültige Tischuhrdaten: $key. Die gespeicherten Daten bleiben erhalten.")
        fun string(key: String): String? = if (!raw.containsKey(key)) null else raw[key] as? String ?: bad(key)
        fun flag(k: String, default: Boolean = false) = string(k)?.let { it.toBooleanStrictOrNull() ?: bad(k) } ?: default
        fun number(k: String, default: Int) = string(k)?.let { it.toIntOrNull() ?: bad(k) } ?: default
        fun choice(k: String, default: String, allowed: List<String>): String = (string(k) ?: default).also { if (it !in allowed) bad(k) }
        fun items(prefix: String, max: Int, valid: (String) -> Boolean): List<String> {
            val count = number(prefix + "Count", 0).also { if (it !in 0..max) bad(prefix + "Count") }
            val expected = (0 until count).map { prefix + it }.toSet()
            if (raw.keys.any { it.startsWith(prefix) && it !in fields && it !in expected }) bad(prefix)
            return (0 until count).map { i -> (string(prefix + i) ?: bad(prefix + i)).also { if (it.length > 4096 || !valid(it)) bad(prefix + i) } }
                .also { if (it.distinct().size != it.size) bad(prefix) }
        }
        string("pendingPick")?.let { if (it !in listOf("gallery", "album")) bad("pendingPick") }
        val images = items("image", 20) { value ->
            value.startsWith("content://") && value.none(Char::isISOControl) && runCatching {
                java.net.URI(value).let { !it.rawAuthority.isNullOrBlank() && it.scheme == "content" }
            }.getOrDefault(false)
        }
        val shortcuts = items("shortcut", 4) { it.matches(Regex("[A-Za-z_][A-Za-z0-9_.]*/[A-Za-z_.][A-Za-z0-9_.$]*")) }
        val wallpaper = choice("wallpaper", "default", listOf("default", "home", "gallery", "album"))
        if (wallpaper in listOf("gallery", "album") && images.isEmpty()) bad("images")
        return DeskOptions(
            analog = flag("analog"), night = choice("night", "auto", listOf("auto", "day", "night")), wallpaper = wallpaper,
            images = images, color = number("color", 0).also { if (it !in 0..4) bad("color") },
            hideStatus = flag("hideStatus"), calendar = flag("calendar"), calendarEvents = flag("calendarEvents"), weather = flag("weather"),
            shortcutsVisible = flag("shortcutsVisible", true), tintShortcuts = flag("tintShortcuts"), keepOn = flag("keepOn", true),
            brightness = number("brightness", -1).also { if (it != -1 && it !in 1..100) bad("brightness") },
            saverMinutes = number("saverMinutes", 0).also { if (it !in listOf(0, 1, 2, 5, 10)) bad("saverMinutes") }, shortcuts = shortcuts,
        )
    }

    fun encode(options: DeskOptions): Map<String, String> = with(options) {
        require(images.size <= 20 && shortcuts.size <= 4) { "Tischuhr-Sammlung zu groß" }
        linkedMapOf(
            "analog" to analog.toString(), "night" to night, "wallpaper" to wallpaper, "color" to color.toString(),
            "hideStatus" to hideStatus.toString(), "calendar" to calendar.toString(), "calendarEvents" to calendarEvents.toString(), "weather" to weather.toString(),
            "shortcutsVisible" to shortcutsVisible.toString(), "tintShortcuts" to tintShortcuts.toString(),
            "keepOn" to keepOn.toString(), "brightness" to brightness.toString(), "saverMinutes" to saverMinutes.toString(),
            "imageCount" to images.size.toString(), "shortcutCount" to shortcuts.size.toString(),
        ).apply {
            images.forEachIndexed { i, uri -> put("image$i", uri) }
            shortcuts.forEachIndexed { i, component -> put("shortcut$i", component) }
        }.also { decode(it) }
    }
}

/** Do not replace corrupt raw values or discard unknown/legacy SharedPreferences metadata. */
internal object DeskPreferenceTransaction {
    fun save(value: DeskOptions, read: () -> Map<String, Any?>, write: (Map<String, Any?>) -> Boolean): DeskOptions {
        val before = read().toMap()
        DeskPrefsCodec.decode(before) // Preflight before any write, including wrong-typed values.
        val encoded = DeskPrefsCodec.encode(value)
        val expected = before.filterKeys { !DeskPrefsCodec.managed(it) } + encoded
        try {
            check(write(expected)) { "Tischuhrdaten konnten nicht gespeichert werden" }
            val actual = read()
            check(actual == expected) { "Tischuhrdaten konnten nicht bestätigt werden" }
            return DeskPrefsCodec.decode(actual)
        } catch (e: Exception) {
            try {
                check(write(before) && read() == before) { "Tischuhrdaten konnten nicht zurückgesetzt werden" }
            } catch (rollback: Exception) { e.addSuppressed(rollback) }
            throw e
        }
    }
}

/** Exception boundaries shared by resume and main-looper ticker adapters. */
internal object ClockUiRecovery {
    fun resume(schedule: () -> Unit, isDataError: (Exception) -> Boolean, scheduleError: (Exception?) -> Unit, render: () -> Unit, onError: (Exception) -> Unit) {
        val failure = try { schedule(); null } catch (e: Exception) { e }
        if (failure != null && isDataError(failure)) { onError(failure); return }
        scheduleError(failure)
        tick(render, onError)
    }
    fun tick(work: () -> Unit, onError: (Exception) -> Unit) {
        try { work() } catch (e: Exception) { onError(e) }
    }
}

internal object ClockEditorTime {
    fun displayHour(hour24: Int, twentyFour: Boolean): Int {
        require(hour24 in 0..23)
        return if (twentyFour) hour24 else ((hour24 + 11) % 12) + 1
    }
    fun hour24(display: Int, twentyFour: Boolean, pm: Boolean): Int {
        require(display in (if (twentyFour) 0..23 else 1..12))
        return if (twentyFour) display else display % 12 + if (pm) 12 else 0
    }
    fun changesPeriod(previous: Int, next: Int, twentyFour: Boolean): Boolean =
        !twentyFour && ((previous == 11 && next == 12) || (previous == 12 && next == 11))
}

internal object ClockTimerLayout {
    fun keys(landscape: Boolean): List<List<String>> = if (landscape)
        listOf(listOf("1", "2", "3", "4", "5", "del"), listOf("6", "7", "8", "9", "0", "start"))
    else listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("", "0", "del"))
}

internal object DeskCalendar {
    fun dayToShow(selected: java.time.LocalDate, today: java.time.LocalDate, manual: Boolean): java.time.LocalDate = if (manual) selected else today
    fun window(date: java.time.LocalDate, zone: java.time.ZoneId): Pair<Long, Long> =
        date.atStartOfDay(zone).toInstant().toEpochMilli() to date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    fun monthCells(date: java.time.LocalDate): List<Int?> {
        val first = date.withDayOfMonth(1)
        val offset = first.dayOfWeek.value - 1
        return (0 until 42).map { (it - offset + 1).takeIf { d -> d in 1..date.lengthOfMonth() } }
    }
    fun includes(begin: Long, end: Long, allDay: Boolean, date: java.time.LocalDate, zone: java.time.ZoneId): Boolean {
        val (start, stop) = window(date, if (allDay) java.time.ZoneOffset.UTC else zone)
        return begin < stop && end > start
    }
}

internal object DeskTiming {
    fun digital(hour: Int, minute: Int, twentyFour: Boolean): String {
        val h = if (twentyFour) hour else (hour % 12).let { if (it == 0) 12 else it }
        return h.toString().padStart(2, if (twentyFour) '0' else ' ') + ":" + minute.toString().padStart(2, '0')
    }
    fun night(mode: String, hour: Int): Boolean = mode == "night" || (mode != "day" && hour !in 6..17)
    fun tickDelay(wallMillis: Long): Long = 1_000L - Math.floorMod(wallMillis, 1_000L)
    fun albumIndex(elapsed: Long, count: Int): Int = if (count <= 0) 0 else ((elapsed.coerceAtLeast(0) / 60_000L) % count).toInt()
    fun saverOffset(elapsed: Long): Pair<Int, Int> {
        val slot = (elapsed.coerceAtLeast(0) / 60_000L) % 9
        return ((slot % 3).toInt() - 1) * 12 to ((slot / 3).toInt() - 1) * 12
    }
    fun saverDue(nowElapsed: Long, lastInputElapsed: Long, idleMinutes: Int, active: Boolean): Boolean =
        active && idleMinutes > 0 && nowElapsed >= lastInputElapsed &&
            nowElapsed - lastInputElapsed >= idleMinutes.toLong() * 60_000L
}
