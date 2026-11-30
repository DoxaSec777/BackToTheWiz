package de.oxa.touchwiz.clock

/** Monday is bit 0; days=0 is a single next occurrence. */
data class AlarmSpec(
    val id: Long = 0,
    val hour: Int = 7,
    val minute: Int = 0,
    val days: Int = 0,
    val weekly: Boolean = true,
    val enabled: Boolean = true,
    val name: String = "",
    val kind: String = "sound",
    val tone: String = "clock_alarm",
    /** S Duos alarm volume: framework SeekBar range 0..7, default 7. */
    val volume: Int = 7,
    val snoozeMinutes: Int = 5,
    val snoozeRepeats: Int = 3,
    val smartMinutes: Int = 0,
    /** S Duos tone catalog includes clock_smart_serenity ("Gelassenheit"). */
    val smartTone: String = "clock_smart_fairy",
    /** S Duos creates alarms with snooze disabled while retaining 5 min / 3 repeats. */
    val snoozeEnabled: Boolean = false,
    /** Monotonic alarm definition generation; old deliveries must not cross a save. */
    val revision: Long = 0
) {
    fun checked(): AlarmSpec {
        require(hour in 0..23 && minute in 0..59 && days in 0..127)
        require(kind in setOf("sound", "vibrate", "both", "briefing"))
        require(volume in 0..7 && snoozeMinutes in setOf(3,5,10,15,30))
        require(snoozeRepeats in setOf(0,1,2,3,5,10) && smartMinutes in setOf(0,3,5,10,15,30))
        require(revision >= 0)
        require(tone.matches(Regex("[a-z][a-z0-9_]*")) || tone.startsWith("content://"))
        require(smartTone.matches(Regex("[a-z][a-z0-9_]*")) || smartTone.startsWith("content://"))
        return copy(name = name.take(100))
    }

    fun directBootCore(): AlarmSpec = copy(name = "", tone = if (tone.startsWith("content://")) "clock_alarm" else tone,
        smartTone = if (smartTone.startsWith("content://")) "clock_smart_fairy" else smartTone)
}

data class TimerState(
    val durationMs: Long,
    val remainingMs: Long,
    val running: Boolean,
    val deadlineElapsedMs: Long = 0,
    val deadlineWallMs: Long = 0,
    val bootCount: Int = -1
) {
    fun checked(): TimerState {
        require(durationMs >= 0 && remainingMs in 0..durationMs && deadlineElapsedMs >= 0 && deadlineWallMs >= 0 && bootCount >= -1)
        if (running) require(durationMs > 0)
        else require(deadlineElapsedMs == 0L && deadlineWallMs == 0L)
        return this
    }
}

/** Reboot policy: pause at last persisted checkpoint; do not invent powered-off elapsed time. */
data class StopwatchState(
    val running: Boolean = false,
    val laps: List<Long> = emptyList(),
    val accumulatedMs: Long = 0,
    val anchorElapsedMs: Long = 0,
    val bootCount: Int = -1,
    val checkpointMs: Long = 0
) {
    fun checked(): StopwatchState {
        require(laps.size <= 999 && laps.all { it >= 0 } && accumulatedMs >= 0 && anchorElapsedMs >= 0 &&
            bootCount >= -1 && checkpointMs >= 0)
        if (!running) require(anchorElapsedMs == 0L)
        return this
    }
}

/** Serializable core only: names and content URI overrides are merged from CP at use time. */
data class RingEvent(
    val key: String,
    val alarmId: Long,
    val occurrenceMs: Long,
    val dueMs: Long,
    val phase: String = "main",
    val snoozeCount: Int = 0,
    val spec: AlarmSpec = AlarmSpec(),
    val kind: String = "alarm",
    val startedMs: Long = 0,
    val zone: String = "UTC",
    val silenced: Boolean = false,
    /** Captures the alarm definition used to create this PendingIntent. */
    val revision: Long = spec.revision
) {
    val eventKey: String get() = "$key:$phase:$dueMs:$snoozeCount"
    fun checked(): RingEvent {
        spec.checked()
        require(key.isNotBlank() && phase in setOf("main","smart","snooze") &&
            kind in setOf("alarm","timer","test") && snoozeCount >= 0 && startedMs >= 0 &&
            revision == spec.revision && alarmId == spec.id && occurrenceMs >= 0 && dueMs >= 0)
        java.time.ZoneId.of(zone)
        when (kind) {
            "alarm" -> {
                require(alarmId > 0 && key == "alarm:$alarmId:$occurrenceMs")
                when (phase) {
                    "main" -> require(dueMs == occurrenceMs && snoozeCount == 0)
                    "smart" -> require(dueMs <= occurrenceMs && snoozeCount == 0)
                    "snooze" -> require(snoozeCount > 0)
                }
            }
            "timer" -> {
                val parts=key.split(':')
                require(phase == "main" && snoozeCount == 0 && alarmId == Long.MIN_VALUE && dueMs == occurrenceMs)
                require(parts.size == 3 && parts[0] == "timer" &&
                    (parts[1].toIntOrNull()?.let { it >= -1 } == true) &&
                    (parts[2].toLongOrNull()?.let { it >= 0 } == true))
            }
            "test" -> {
                // Test identity uses creation wall time + monotonic nonce, not its future due time.
                val parts=key.split(':')
                require(phase == "main" && snoozeCount == 0 && dueMs == occurrenceMs)
                require(parts.size == 3 && parts[0] == "test" &&
                    (parts[1].toLongOrNull()?.let { it > 0 && alarmId == -it } == true) &&
                    (parts[2].toLongOrNull()?.let { it >= 0 } == true))
            }
        }
        return this
    }
}
