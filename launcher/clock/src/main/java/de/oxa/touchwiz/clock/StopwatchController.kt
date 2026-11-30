package de.oxa.touchwiz.clock

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

class StopwatchController(private val context: Context) {
    fun read(): StopwatchState = synchronized(ClockCore.lock) { snapshot() }
    fun elapsed(): Long = synchronized(ClockCore.lock) {
        val state=snapshot()
        StopwatchMath.elapsed(state,SystemClock.elapsedRealtime(),ClockTime.boot(context))
    }
    fun start() = mutate { s, now, boot -> StopwatchMath.start(s,now,boot) }
    fun pause() = mutate { s, now, boot -> StopwatchMath.pause(s,now,boot) }
    fun lap(): Boolean = synchronized(ClockCore.lock) {
        val next=StopwatchMath.lap(snapshot(),SystemClock.elapsedRealtime(),ClockTime.boot(context)) ?: return@synchronized false
        save(next); true
    }
    fun reset() = synchronized(ClockCore.lock) {
        load()
        save(StopwatchState(bootCount=ClockTime.boot(context)))
    }
    private fun mutate(action: (StopwatchState,Long,Int)->StopwatchState) = synchronized(ClockCore.lock) {
        save(action(snapshot(),SystemClock.elapsedRealtime(),ClockTime.boot(context)))
    }
    private fun snapshot(): StopwatchState {
        val old=load()
        val now=SystemClock.elapsedRealtime(); val boot=ClockTime.boot(context)
        val recovered=StopwatchMath.recover(old,boot)
        val value=StopwatchMath.checkpoint(recovered,now,boot)
        // Bound preference writes to one per second while displayed, not every UI frame.
        if (old.bootCount != boot || value.checkpointMs-old.checkpointMs >= 1000) save(value)
        return value
    }
    private fun load(): StopwatchState {
        val prefs=ClockCore.prefs(context)
        if (!prefs.contains("stopwatch")) return StopwatchState()
        return try {
            val raw=prefs.getString("stopwatch",null) ?: throw ClockDataException("Leerer Stoppuhrdatensatz")
            val j=JSONObject(raw)
            val a=ClockCore.requiredArray(j,"laps")
            val laps=(0 until a.length()).map { ClockCore.requiredArrayLong(a,it,"laps") }
            StopwatchState(ClockCore.requiredBoolean(j,"running"),laps,
                ClockCore.requiredLong(j,"accumulated"),ClockCore.requiredLong(j,"anchor"),ClockCore.requiredInt(j,"boot"),ClockCore.requiredLong(j,"checkpoint")).checked()
        } catch (e: ClockDataException) {
            ClockCore.reportDataError(context,"stopwatch",e);throw e
        } catch (e: Exception) {
            val failure=ClockDataException("Beschädigte Uhrdaten (stopwatch)",e)
            ClockCore.reportDataError(context,"stopwatch",failure);throw failure
        }
    }
    private fun save(s: StopwatchState) {
        val value=s.checked()
        ClockCore.commit(ClockCore.prefs(context).edit().putString("stopwatch",JSONObject().put("running",value.running)
            .put("laps",JSONArray(value.laps)).put("accumulated",value.accumulatedMs).put("anchor",value.anchorElapsedMs)
            .put("boot",value.bootCount).put("checkpoint",value.checkpointMs).toString()))
    }
}
