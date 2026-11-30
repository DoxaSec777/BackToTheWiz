package de.oxa.touchwiz.clock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.util.concurrent.Executors

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result=goAsync()
        worker.execute {
            try {
                if (intent.action == FIRE) deliver(context,intent.getStringExtra("event") ?: "")
                else if (intent.action in setOf(ClockRingService.DISMISS,ClockRingService.SNOOZE,ClockRingService.SILENCE))
                    ClockRingService.command(context,intent.action!!,intent.getStringExtra("key"))
            } catch (e: Exception) { Log.e("S3Clock","Weckerzustellung fehlgeschlagen",e) }
            finally { result.finish() }
        }
    }
    private fun deliver(context: Context, eventKey: String) = synchronized(ClockCore.lock) {
        // Locate and validate the anonymous event before reading the independently corruptible queue.
        val scheduled=ClockCore.events(context)
        val e=scheduled.firstOrNull { it.eventKey == eventKey } ?: return@synchronized
        val current=if (e.kind == "alarm") AlarmStore(context).core(e.alarmId) else null
        if (e.kind == "alarm" && !AlarmMath.acceptsDelivery(e,current)) {
            ClockCore.events(context,AlarmMath.afterDelivery(e,scheduled))
            AlarmScheduler.scheduleAll(context);return@synchronized
        }
        val ring=e.copy(startedMs=0) // Timeout starts when selected, not while waiting behind another alarm.
        try {
            if (!ClockCore.deliver(context,e,scheduled)) {
                // RTC can fire early after TIME_SET. Its replacement must not depend on rings,
                // mutate delivery state, or turn a scheduling failure into premature playback.
                runCatching { AlarmScheduler.rearmEarlyTimer(context,e) }
                    .onFailure { Log.e("S3Clock","Früher Timer-Weckruf konnte nicht erneuert werden",it) }
                return@synchronized
            }
        } catch (failure: Exception) {
            Log.e("S3Clock","Weckerzustand konnte nicht übernommen werden",failure)
            // A validated event still needs a visible alarm if rings/boot/suppression are corrupt.
            ClockRingService.postFallback(context,ring)
            return@synchronized
        }
        // A reschedule error must not prevent playback of the already durable delivery.
        runCatching { AlarmScheduler.scheduleAll(context) }
            .onFailure { Log.e("S3Clock","Neuplanung nach Zustellung fehlgeschlagen",it) }
        try { context.startForegroundService(Intent(context,ClockRingService::class.java).setAction(ClockRingService.PLAY)) }
        catch (failure: RuntimeException) {
            Log.e("S3Clock","Android hat den Weckdienststart abgelehnt",failure)
            ClockRingService.postFallback(context,ring)
        }
        AlarmScheduler.changed(context)
    }
    companion object {
        const val FIRE="de.oxa.touchwiz.clock.FIRE"
        internal val worker=Executors.newSingleThreadExecutor { r -> Thread(r,"clock-scheduler").apply { isDaemon=true } }
    }
}
