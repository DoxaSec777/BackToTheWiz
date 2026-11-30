package de.oxa.touchwiz.clock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import java.time.ZoneId

object AlarmScheduler {
    fun scheduleAll(context: Context) = scheduleAll(context,false)
    internal fun scheduleAll(context: Context,rebuildWallClock: Boolean) = synchronized(ClockCore.lock) {
        ClockCore.prepareBoot(context)
        val old = ClockCore.events(context)
        val existing=if (rebuildWallClock) old.filterNot { it.kind == "alarm" && it.phase in setOf("main","smart") } else old
        val active=ClockCore.rings(context).let { if (rebuildWallClock) it.filterNot { e -> e.phase == "smart" } else it }
        val plan = AlarmMath.plan(AlarmStore(context).coreAll(),existing,active,System.currentTimeMillis(),ZoneId.systemDefault(),ClockCore.suppressed(context)).toMutableList()
        TimerController(context).scheduledEvent()?.let { plan.add(it) }
        if (rebuildWallClock) ClockCore.rings(context,active)
        replace(context,old,plan)
        if (rebuildWallClock) changed(context)
    }
    fun cancel(context: Context, id: Long) = synchronized(ClockCore.lock) {
        val old = ClockCore.events(context)
        replace(context,old,old.filterNot { it.alarmId == id })
        ClockCore.rings(context).filter { it.alarmId == id }.forEach { ClockRingService.clearFallback(context,it.key) }
        ClockCore.rings(context,ClockCore.rings(context).filterNot { it.alarmId == id })
        changed(context)
    }
    fun testAlarm(context: Context, seconds: Int) = synchronized(ClockCore.lock) {
        require(seconds in 1..3600) { "Testverzögerung: 1 bis 3600 Sekunden" }
        ClockCore.prepareBoot(context)
        val now=System.currentTimeMillis()
        val key="test:$now:${SystemClock.elapsedRealtimeNanos()}"
        val event=RingEvent(key,-now,now+seconds*1000L,now+seconds*1000L,spec=AlarmSpec(id=-now,snoozeRepeats=0),kind="test")
        val old=ClockCore.events(context)
        replace(context,old,old+event)
    }
    fun lastError(context: Context): String? = ClockCore.dataError(context) ?: ClockCore.prefs(context).getString("schedule_error",null)
    internal fun enqueue(context: Context, event: RingEvent) = synchronized(ClockCore.lock) {
        val old=ClockCore.events(context)
        replace(context,old,old.filterNot { it.eventKey == event.eventKey }+event)
    }
    internal fun cancelOccurrence(context: Context, key: String) = synchronized(ClockCore.lock) {
        val old=ClockCore.events(context)
        replace(context,old,old.filterNot { it.key == key })
    }
    /** Repair only a matching early timer's consumed platform wakeup. Keep its persisted eventKey:
     * a global replan can fail on independently corrupt rings, and a stale event owns no wakeup.
     */
    internal fun rearmEarlyTimer(context: Context,event: RingEvent) = synchronized(ClockCore.lock) {
        val trigger=TimerController(context).earlyWakeupAt(event) ?: return@synchronized
        val show=PendingIntent.getActivity(context,0,Intent().setComponent(ComponentName(context,"${context.packageName}.ClockActivity"))
            .setAction("android.intent.action.SHOW_ALARMS"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        context.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(trigger,show),
            pending(context,event,PendingIntent.FLAG_UPDATE_CURRENT)!!)
    }
    internal fun replace(context: Context, old: List<RingEvent>, next: List<RingEvent>) {
        val manager=context.getSystemService(AlarmManager::class.java)
        val keys=next.map { it.eventKey }.toSet()
        old.filterNot { it.eventKey in keys }.forEach { e ->
            pending(context,e,PendingIntent.FLAG_NO_CREATE)?.let { manager.cancel(it); it.cancel() }
        }
        ClockCore.events(context,next)
        var error: String?=null
        next.forEach { event ->
            try {
                val show=PendingIntent.getActivity(context,0,Intent().setComponent(ComponentName(context,"${context.packageName}.ClockActivity"))
                    .setAction("android.intent.action.SHOW_ALARMS"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(maxOf(event.dueMs,System.currentTimeMillis()+250),show),pending(context,event,PendingIntent.FLAG_UPDATE_CURRENT)!!)
            } catch (e: SecurityException) {
                error="Genaue Wecker sind nicht erlaubt. Bitte in den Android-Einstellungen freigeben."
                Log.e("S3Clock",error,e)
            } catch (e: RuntimeException) {
                error="Weckerplanung fehlgeschlagen: ${e.javaClass.simpleName}"
                Log.e("S3Clock",error,e)
            }
        }
        ClockCore.commit(ClockCore.prefs(context).edit().putString("schedule_error",error))
    }
    private fun pending(context: Context,e: RingEvent,flags: Int): PendingIntent? = PendingIntent.getBroadcast(context,0,
        Intent(context,AlarmReceiver::class.java).setAction(AlarmReceiver.FIRE)
            .setData(Uri.parse("s3clock://event/"+Uri.encode(e.eventKey))).putExtra("event",e.eventKey),flags or PendingIntent.FLAG_IMMUTABLE)
    internal fun changed(context: Context) { context.sendBroadcast(Intent(ClockRingService.CHANGED).setPackage(context.packageName)) }
}
