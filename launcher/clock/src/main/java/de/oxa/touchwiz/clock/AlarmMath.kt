package de.oxa.touchwiz.clock

import java.time.*

/** Alarm defaults: an alarm must remain audible when the phone ringer is silent or vibrating. */
object AlarmDefaults {
    const val SOUND_IN_SILENT = true
    const val VIBRATE_IN_SILENT = true
}

object AlarmMath {
    fun assignId(existing: List<AlarmSpec>, spec: AlarmSpec, nextId: Long): AlarmSpec {
        require(spec.id >= 0) { "Ungültige Weckerkennung" }
        require(existing.any { it.id == spec.id } || existing.size < 10) { "Höchstens 10 Wecker" }
        require(nextId > 0) { "Ungültiger Weckerzähler" }
        val id=if (spec.id == 0L) {
            val allocated=maxOf(nextId,Math.addExact(existing.maxOfOrNull { it.id } ?: 0,1))
            require(allocated < Long.MAX_VALUE) { "Weckerkennungen sind erschöpft" }
            allocated
        } else spec.id
        return spec.checked().copy(id=id)
    }
    fun revise(existing: List<AlarmSpec>, spec: AlarmSpec, nextId: Long): AlarmSpec {
        val assigned=assignId(existing,spec,nextId)
        val previous=existing.firstOrNull { it.id == assigned.id }
        val revision=if (previous == null) maxOf(1,assigned.revision)
            else Math.addExact(previous.revision,1).coerceAtLeast(assigned.revision)
        return assigned.copy(revision=revision).checked()
    }
    fun acceptsDelivery(event: RingEvent, current: AlarmSpec?): Boolean =
        event.kind == "alarm" && event.phase in setOf("main","smart","snooze") && current != null &&
            current.id == event.alarmId && current.enabled && current.revision == event.revision
    fun afterDelivery(event: RingEvent, scheduled: List<RingEvent>): List<RingEvent> =
        scheduled.filterNot { it.eventKey == event.eventKey || (event.phase == "main" && it.key == event.key) }
    fun consumesOccurrence(event: RingEvent): Boolean = event.kind == "alarm" && event.phase == "main"
    fun canConsume(event: RingEvent, current: AlarmSpec?): Boolean =
        consumesOccurrence(event) && acceptsDelivery(event,current)
    fun canStopConsume(event: RingEvent, current: AlarmSpec?, explicitDismiss: Boolean = false): Boolean =
        event.kind == "alarm" && (event.phase in setOf("main","snooze") || (explicitDismiss && event.phase == "smart")) && acceptsDelivery(event,current)
    fun plan(specs: List<AlarmSpec>, existing: List<RingEvent>, active: List<RingEvent>, now: Long, zone: ZoneId, suppressed: Set<String> = emptySet()): List<RingEvent> {
        val current=specs.associateBy { it.id }
        val retained = existing.filter { it.kind == "test" ||
            (it.phase in setOf("main","snooze") && acceptsDelivery(it,current[it.alarmId]) &&
                it.zone == zone.id && it.dueMs >= now-600_000) }
        val result = retained.toMutableList()
        val activeCurrent=active.filter { acceptsDelivery(it,current[it.alarmId]) && it.zone == zone.id }
        for (spec in specs.filter { it.enabled }) {
            val oneTimeInFlight=spec.days == 0 && (
                activeCurrent.any { it.phase in setOf("main","snooze") && it.alarmId == spec.id && it.key == "alarm:${spec.id}:${it.occurrenceMs}" } ||
                    retained.any { it.kind == "alarm" && it.phase == "snooze" && it.alarmId == spec.id && it.key == "alarm:${spec.id}:${it.occurrenceMs}" })
            if (oneTimeInFlight) continue
            val late = retained.firstOrNull { acceptsDelivery(it,spec) && it.phase == "main" &&
                it.kind == "alarm" && it.zone == zone.id && it.dueMs <= now && now - it.dueMs <= 600_000 }
            var due = late?.occurrenceMs ?: next(spec, now, zone) ?: continue
            while ("alarm:${spec.id}:$due" in suppressed) due = next(spec,due,zone) ?: break
            val key = "alarm:${spec.id}:$due"
            if (key in suppressed) continue
            val main = RingEvent(key, spec.id, due, due, "main", spec = spec, zone = zone.id, revision=spec.revision)
            result.add(main)
            val pre = due - spec.smartMinutes * 60_000L
            if (spec.smartMinutes > 0 && pre > now && activeCurrent.none { it.key == key })
                result.add(main.copy(dueMs = pre, phase = "smart"))
        }
        return result.distinctBy { it.eventKey }
    }

    fun consumed(spec: AlarmSpec, occurrenceMillis: Long, zone: ZoneId): AlarmSpec {
        if (spec.days == 0) return spec.copy(enabled = false)
        if (spec.weekly) return spec
        val bit = 1 shl (Instant.ofEpochMilli(occurrenceMillis).atZone(zone).dayOfWeek.value - 1)
        val rest = spec.days and bit.inv()
        return spec.copy(days = rest, enabled = rest != 0)
    }

    fun next(spec: AlarmSpec, afterMillis: Long, zone: ZoneId): Long? {
        if (!spec.enabled) return null
        val date = Instant.ofEpochMilli(afterMillis).atZone(zone).toLocalDate()
        for (offset in 0L..8L) {
            val day = date.plusDays(offset)
            if (spec.days != 0 && spec.days and (1 shl (day.dayOfWeek.value - 1)) == 0) continue
            val local = day.atTime(spec.hour, spec.minute)
            // Gap shifts forward by the gap. Overlap uses its earlier offset exactly once.
            val candidate = local.atZone(zone).toInstant().toEpochMilli()
            if (candidate > afterMillis) return candidate
        }
        return null
    }
}

object TimerMath {
    fun start(duration: Long, elapsed: Long, wall: Long, boot: Int): TimerState {
        require(duration > 0 && duration <= Long.MAX_VALUE - maxOf(elapsed,wall)) { "Ungültige Timerdauer" }
        return TimerState(duration,duration,true,elapsed+duration,wall+duration,boot)
    }
    fun remaining(s: TimerState, elapsed: Long, wall: Long, boot: Int): Long =
        if (!s.running) s.remainingMs else ((if (s.bootCount == boot) s.deadlineElapsedMs-elapsed else s.deadlineWallMs-wall).coerceAtLeast(0))
    fun recover(s: TimerState, elapsed: Long, wall: Long, boot: Int): TimerState {
        val left=remaining(s,elapsed,wall,boot)
        return s.copy(remainingMs=left,bootCount=boot,
            deadlineElapsedMs=if (s.running && s.bootCount != boot) elapsed+left else s.deadlineElapsedMs)
    }
    fun pause(s: TimerState, elapsed: Long, wall: Long, boot: Int): TimerState =
        recover(s,elapsed,wall,boot).copy(running=false,deadlineElapsedMs=0,deadlineWallMs=0)
    fun resume(s: TimerState, elapsed: Long, wall: Long, boot: Int): TimerState =
        if (s.running || s.remainingMs <= 0) recover(s,elapsed,wall,boot) else
            start(s.remainingMs,elapsed,wall,boot).copy(durationMs=s.durationMs)
}

object StopwatchMath {
    fun recover(s: StopwatchState, boot: Int): StopwatchState = if (s.bootCount == boot) s else
        s.copy(running = false, accumulatedMs = s.checkpointMs, anchorElapsedMs = 0, bootCount = boot)
    fun elapsed(s: StopwatchState, now: Long, boot: Int): Long {
        val current = recover(s,boot)
        return current.accumulatedMs + if (current.running) (now-current.anchorElapsedMs).coerceAtLeast(0) else 0
    }
    fun start(s: StopwatchState, now: Long, boot: Int): StopwatchState {
        val current = recover(s,boot)
        return if (current.running) current else current.copy(running=true,anchorElapsedMs=now,bootCount=boot)
    }
    fun checkpoint(s: StopwatchState, now: Long, boot: Int): StopwatchState = recover(s,boot).copy(checkpointMs=elapsed(s,now,boot))
    fun pause(s: StopwatchState, now: Long, boot: Int): StopwatchState {
        val total=elapsed(s,now,boot)
        return recover(s,boot).copy(running=false,accumulatedMs=total,checkpointMs=total,anchorElapsedMs=0)
    }
    fun lap(s: StopwatchState, now: Long, boot: Int): StopwatchState? {
        val current=checkpoint(s,now,boot)
        return if (!current.running || current.laps.size >= 999) null else current.copy(laps=current.laps+current.checkpointMs)
    }
}

object RingMath {
    fun foregroundFallbackNeeded(failure: Throwable?): Boolean = failure != null
    fun select(queue: List<RingEvent>, currentKey: String?): RingEvent? {
        fun priority(e: RingEvent) = (if (e.phase == "smart") 2 else 0) + if (e.silenced || e.spec.kind == "vibrate") 1 else 0
        val first=queue.minWithOrNull(compareBy<RingEvent> { priority(it) }.thenBy { it.startedMs }.thenBy { it.key }) ?: return null
        val current=queue.firstOrNull { it.key == currentKey }
        return if (current != null && priority(current) <= priority(first)) current else first
    }
    data class Transition(val rings: List<RingEvent>, val events: List<RingEvent>, val dismissed: Boolean = false,
        val suppressedKey: String? = null)
    fun stop(queue: List<RingEvent>, scheduled: List<RingEvent>, target: RingEvent, snooze: Boolean, now: Long,
        explicitDismiss: Boolean = false): Transition {
        if (queue.none { it.eventKey == target.eventKey }) return Transition(queue,scheduled)
        // Original smart snooze exits only the prealarm; it never postpones/upgrades its main.
        if (snooze && target.phase == "smart") return Transition(
            queue.filterNot { it.eventKey == target.eventKey },scheduled.filterNot { it.eventKey == target.eventKey })
        val pending=scheduled.filterNot { it.key == target.key }.toMutableList()
        val next=if (snooze) snoozed(target,now) else null
        next?.let { pending.add(it.copy(silenced=false)) }
        return Transition(dismiss(queue,target.key),pending,dismissed=next == null,
            suppressedKey=target.key.takeIf { explicitDismiss && !snooze && target.kind == "alarm" && target.phase == "smart" })
    }
    fun afterBoot(queue: List<RingEvent>, previousBoot: Int, currentBoot: Int): List<RingEvent> =
        if (previousBoot == currentBoot) queue else emptyList()
    fun gain(e: RingEvent, now: Long, silent: Boolean, soundInSilent: Boolean): Float {
        if (e.silenced || e.spec.kind == "vibrate" || (silent && !soundInSilent)) return 0f
        val target=e.spec.volume/7f
        if (e.phase != "smart") return target
        val duration=(e.spec.smartMinutes*60_000L).coerceAtLeast(1)
        val progress=((now-(e.occurrenceMs-duration)).toFloat()/duration).coerceIn(0f,1f)
        return target*(0.05f+0.30f*progress)
    }
    fun vibrates(e: RingEvent, silent: Boolean, vibrateInSilent: Boolean): Boolean =
        !e.silenced && e.phase != "smart" &&
            ((e.spec.kind in setOf("vibrate","both") && (!silent || vibrateInSilent)) ||
                (silent && vibrateInSilent && e.spec.kind == "sound"))
    fun dismiss(queue: List<RingEvent>, key: String): List<RingEvent> = queue.filterNot { it.key == key }
    fun expired(e: RingEvent, now: Long): Boolean = e.startedMs > 0 && now >= (if (e.phase == "smart") maxOf(e.occurrenceMs,e.startedMs) else e.startedMs)+600_000
    fun volumeCommand(action: String, canSnooze: Boolean): String = if (action == "snooze" && !canSnooze) "dismiss" else action
    fun notificationContent(event: RingEvent, count: Int): String = listOfNotNull(
        event.spec.name.takeIf { it.isNotBlank() },
        if (count > 1) "$count aktive Wecker" else "Zum Beenden oder Schlummern öffnen"
    ).joinToString(" · ")
    fun merge(queue: List<RingEvent>, incoming: RingEvent): List<RingEvent> =
        (queue.filterNot { it.key == incoming.key } + incoming).sortedWith(compareBy<RingEvent> { it.startedMs }.thenBy { it.key })

    fun canSnooze(event: RingEvent, now: Long): Boolean = if (event.phase == "smart")
        event.kind == "alarm" && event.spec.snoozeEnabled && event.spec.snoozeRepeats > 0 && !expired(event,now)
        else snoozed(event,now) != null
    fun snoozed(event: RingEvent, now: Long): RingEvent? {
        if (event.phase == "smart" || expired(event,now) || !event.spec.snoozeEnabled || event.snoozeCount >= event.spec.snoozeRepeats || event.kind != "alarm") return null
        return event.copy(dueMs = now + event.spec.snoozeMinutes * 60_000L, phase = "snooze",
            snoozeCount = event.snoozeCount + 1, startedMs = 0)
    }
}
