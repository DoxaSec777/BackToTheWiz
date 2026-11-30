package de.oxa.touchwiz.clock

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONObject

internal object ClockTime {
    fun boot(context: Context): Int = Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT,-1)
}

class TimerController(private val context: Context) {
    fun read(): TimerState = synchronized(ClockCore.lock) {
        val old=load()
        val recovered=TimerMath.recover(old,SystemClock.elapsedRealtime(),System.currentTimeMillis(),ClockTime.boot(context))
        if (old.bootCount != recovered.bootCount) save(recovered)
        recovered
    }
    fun remaining(): Long = read().remainingMs
    fun start(durationMs: Long) {
        synchronized(ClockCore.lock) {
            load()
            save(TimerMath.start(durationMs,SystemClock.elapsedRealtime(),System.currentTimeMillis(),ClockTime.boot(context)))
        }
        clearRinging(); AlarmScheduler.scheduleAll(context)
    }
    fun pause() {
        synchronized(ClockCore.lock) { save(TimerMath.pause(load(),SystemClock.elapsedRealtime(),System.currentTimeMillis(),ClockTime.boot(context))) }
        AlarmScheduler.scheduleAll(context)
    }
    fun resume() {
        synchronized(ClockCore.lock) { save(TimerMath.resume(load(),SystemClock.elapsedRealtime(),System.currentTimeMillis(),ClockTime.boot(context))) }
        AlarmScheduler.scheduleAll(context)
    }
    fun reset() {
        synchronized(ClockCore.lock) {
            val old=load();save(TimerState(old.durationMs,old.durationMs,false,bootCount=ClockTime.boot(context)))
        }
        clearRinging();AlarmScheduler.scheduleAll(context)
    }
    internal fun scheduledEvent(): RingEvent? = synchronized(ClockCore.lock) {
        val s=read()
        if (!s.running) return@synchronized null
        // Convert monotonic remaining to a fresh AlarmClock wall trigger on clock changes.
        val due=System.currentTimeMillis()+s.remainingMs
        RingEvent("timer:${s.bootCount}:${s.deadlineElapsedMs}",TIMER_ID,due,due,
            spec=AlarmSpec(id=TIMER_ID,kind="both",tone="clock_tick",snoozeRepeats=0),kind="timer")
    }
    /** A consumed RTC wakeup may precede the monotonic deadline after a wall-clock jump.
     * Inspect only the current timer; never persist recovery or decode the ring queue here.
     */
    internal fun earlyWakeupAt(event: RingEvent): Long? = synchronized(ClockCore.lock) {
        if (event.kind != "timer") return@synchronized null
        val elapsed=SystemClock.elapsedRealtime()
        val now=System.currentTimeMillis()
        val s=TimerMath.recover(load(),elapsed,now,ClockTime.boot(context))
        if (!s.running || event.key != "timer:${s.bootCount}:${s.deadlineElapsedMs}")
            return@synchronized null
        // The deadline may have crossed since prepareClaim rejected it; retain one future wakeup.
        now+maxOf(s.remainingMs,250L)
    }
    /** Prepare only: delivery owns the sole durable write, including any boot recovery. */
    internal fun prepareClaim(event: RingEvent): String? = synchronized(ClockCore.lock) {
        val s=TimerMath.recover(load(),SystemClock.elapsedRealtime(),System.currentTimeMillis(),ClockTime.boot(context))
        if (!s.running || s.remainingMs > 0 || event.key != "timer:${s.bootCount}:${s.deadlineElapsedMs}")
            return@synchronized null
        encoded(s.copy(running=false,remainingMs=0,deadlineElapsedMs=0,deadlineWallMs=0))
    }
    private fun clearRinging() = synchronized(ClockCore.lock) {
        ClockCore.rings(context).filter { it.kind == "timer" }.forEach { ClockRingService.clearFallback(context,it.key) }
        ClockCore.rings(context,ClockCore.rings(context).filterNot { it.kind == "timer" })
        AlarmScheduler.changed(context)
    }
    private fun load(): TimerState {
        val prefs=ClockCore.prefs(context)
        if (!prefs.contains("timer")) return TimerState(0,0,false)
        return try {
            val raw=prefs.getString("timer",null) ?: throw ClockDataException("Leerer Timerdatensatz")
            val j=JSONObject(raw)
            TimerState(ClockCore.requiredLong(j,"duration"),ClockCore.requiredLong(j,"remaining"),ClockCore.requiredBoolean(j,"running"),
                ClockCore.requiredLong(j,"elapsed"),ClockCore.requiredLong(j,"wall"),ClockCore.requiredInt(j,"boot")).checked()
        } catch (e: ClockDataException) {
            ClockCore.reportDataError(context,"timer",e);throw e
        } catch (e: Exception) {
            val failure=ClockDataException("Beschädigte Uhrdaten (timer)",e)
            ClockCore.reportDataError(context,"timer",failure);throw failure
        }
    }
    private fun save(s: TimerState) {
        ClockCore.commit(ClockCore.prefs(context).edit().putString("timer",encoded(s)))
    }
    private fun encoded(s: TimerState): String {
        val value=s.checked()
        return JSONObject().put("duration",value.durationMs)
            .put("remaining",value.remainingMs).put("running",value.running).put("elapsed",value.deadlineElapsedMs)
            .put("wall",value.deadlineWallMs).put("boot",value.bootCount).toString()
    }
    companion object { internal const val TIMER_ID = Long.MIN_VALUE }
}
