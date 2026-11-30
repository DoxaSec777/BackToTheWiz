package de.oxa.touchwiz.clock

private var checks = 0
private fun checkThat(value: Boolean, label: String) {
    checks++
    check(value) { label }
}

fun main() {
    checkThat(!DeskTiming.saverDue(60_999, 1_000, 1, true), "saver waits for full idle minute")
    checkThat(DeskTiming.saverDue(61_000, 1_000, 1, true), "saver starts exactly at idle deadline")
    checkThat(!DeskTiming.saverDue(61_000, 1_000, 0, true), "disabled saver never starts")
    checkThat(!DeskTiming.saverDue(61_000, 1_000, 1, false), "hidden or paused desk never starts saver")
    checkThat(!DeskTiming.saverDue(500, 1_000, 1, true), "monotonic regression does not start saver")
    val custom = DeskOptions(analog = true, night = "night", wallpaper = "album", images = listOf("content://photos/1", "content://photos/2"), color = 2, hideStatus = true, calendar = true, weather = true, shortcutsVisible = false, tintShortcuts = true, keepOn = false, brightness = 35, saverMinutes = 5, shortcuts = listOf("org.example/.Main", "org.phone/org.phone.Dial"))
    checkThat(DeskPrefsCodec.decode(DeskPrefsCodec.encode(custom)) == custom, "all preferences survive round trip including ordered URIs and components")
    checkThat(DeskPrefsCodec.decode(emptyMap()) == DeskOptions(), "fresh install has conservative defaults")
    fun rejects(raw: Map<String, String>, label: String) {
        checkThat(runCatching { DeskPrefsCodec.decode(raw) }.isFailure, label)
    }
    for ((key, bad) in listOf("night" to "invalid", "wallpaper" to "other", "brightness" to "900", "brightness" to "0", "brightness" to "nan", "color" to "-1", "saverMinutes" to "-3", "calendar" to "yes", "imageCount" to "21", "shortcutCount" to "5")) {
        rejects(mapOf(key to bad), "present invalid $key=$bad is corruption, not a default")
    }
    rejects(mapOf("imageCount" to "2", "image0" to "content://photos/1"), "missing declared image is corruption")
    rejects(mapOf("imageCount" to "1", "image0" to "file:///etc/passwd"), "invalid image is not discarded")
    rejects(mapOf("image0" to "content://photos/1"), "orphaned image index is corruption, retains raw reference")
    rejects(mapOf("imageCount" to "1", "image0" to "content://photos/1", "image1" to "content://photos/2"), "extra image index is not silently orphaned")
    rejects(mapOf("imageCount" to "2", "image0" to "content://photos/1", "image1" to "content://photos/1"), "duplicate images are rejected, not rewritten")
    rejects(mapOf("wallpaper" to "album"), "explicit album without references is corruption")
    rejects(mapOf("shortcutCount" to "1", "shortcut0" to "bad value"), "invalid shortcut is corruption")
    rejects(mapOf("pendingPick" to "bad"), "invalid pending picker mode is safely rejected")
    checkThat(DeskPrefsCodec.decode(mapOf("wallpaper" to "home")).wallpaper == "home", "home selection preserved even before platform access")
    val many = custom.copy(images = (0..50).map { "content://photos/$it" })
    checkThat(runCatching { DeskPrefsCodec.encode(many) }.isFailure, "encoding never silently drops image references")
    checkThat(DeskTiming.digital(0, 7, true) == "00:07", "24-hour midnight has leading zeros")
    checkThat(DeskTiming.digital(0, 7, false) == "12:07", "12-hour midnight is twelve")
    checkThat(DeskTiming.digital(13, 7, false) == " 1:07", "12-hour display has blank leading digit")
    checkThat(!DeskTiming.night("auto", 6) && !DeskTiming.night("auto", 17), "automatic day from 06 through 17")
    checkThat(DeskTiming.night("auto", 18) && DeskTiming.night("auto", 5), "automatic night from 18 through 05")
    checkThat(!DeskTiming.night("day", 23) && DeskTiming.night("night", 12), "explicit day and night override clock")
    checkThat(DeskTiming.tickDelay(1_000) == 1_000L && DeskTiming.tickDelay(1_999) == 1L, "ticks align to wall seconds without busy loop")
    checkThat(DeskTiming.tickDelay(-1) == 1L, "negative wall time still yields valid tick")
    checkThat(DeskTiming.albumIndex(120_000, 2) == 0 && DeskTiming.albumIndex(60_000, 2) == 1, "album rotates once a minute and wraps")
    checkThat(DeskTiming.albumIndex(60_000, 0) == 0 && DeskTiming.albumIndex(-1, 2) == 0, "empty and early album safe")
    checkThat(DeskTiming.saverOffset(0) != DeskTiming.saverOffset(60_000), "saver shifts every minute")
    for (i in 0L..100L) {
        val (x, y) = DeskTiming.saverOffset(i * 60_000)
        checkThat(x in -12..12 && y in -12..12, "burn-in shift stays inside margin")
    }
    val berlin = java.time.ZoneId.of("Europe/Berlin")
    val spring = java.time.LocalDate.of(2026, 3, 29)
    val autumn = java.time.LocalDate.of(2026, 10, 25)
    checkThat(DeskCalendar.window(spring, berlin).let { it.second - it.first } == 23L * 3_600_000L, "spring calendar day is 23 hours")
    checkThat(DeskCalendar.window(autumn, berlin).let { it.second - it.first } == 25L * 3_600_000L, "autumn calendar day is 25 hours")
    val cells = DeskCalendar.monthCells(java.time.LocalDate.of(2026, 11, 5))
    checkThat(cells.size == 42 && cells[6] == 1 && cells[35] == 30, "calendar grid starts Monday and includes all November dates")
    checkThat(DeskCalendar.monthCells(java.time.LocalDate.of(2024, 2, 1)).filterNotNull().last() == 29, "leap-year February retained")
    val bounds = DeskCalendar.window(spring, berlin)
    checkThat(DeskCalendar.includes(bounds.first - 1000, bounds.first + 1000, false, spring, berlin), "overlapping timed event retained")
    checkThat(!DeskCalendar.includes(bounds.first - 1000, bounds.first, false, spring, berlin), "event ending at midnight not repeated")
    val utc = java.time.ZoneOffset.UTC
    val allStart = spring.atStartOfDay(utc).toInstant().toEpochMilli()
    val allEnd = spring.plusDays(1).atStartOfDay(utc).toInstant().toEpochMilli()
    checkThat(DeskCalendar.includes(allStart, allEnd, true, spring, berlin), "all-day uses UTC date semantics")
    checkThat(!DeskCalendar.includes(allStart, allEnd, true, spring.minusDays(1), java.time.ZoneId.of("America/Los_Angeles")), "all-day UTC event not shifted into previous local day")
    checkThat(!DeskPrefsCodec.decode(mapOf("calendar" to "true")).calendarEvents, "month-only calendar never opts into event reads, even with an existing grant")
    checkThat(DeskPrefsCodec.decode(DeskPrefsCodec.encode(custom.copy(calendarEvents = true))).calendarEvents, "explicit event consent persists independently of month visibility")
    checkThat(DeskCalendar.dayToShow(spring, spring.plusDays(1), false) == spring.plusDays(1), "unbrowsed calendar follows local midnight")
    checkThat(DeskCalendar.dayToShow(spring, spring.plusDays(1), true) == spring, "explicitly selected date is not reset at midnight")
    println("DeskModelChecks: $checks checks passed")
}
