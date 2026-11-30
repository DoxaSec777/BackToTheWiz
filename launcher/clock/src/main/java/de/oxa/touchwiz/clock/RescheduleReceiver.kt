package de.oxa.touchwiz.clock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result=goAsync()
        AlarmReceiver.worker.execute {
            try {
                synchronized(ClockCore.lock) {
                    val boot=intent.action in setOf(Intent.ACTION_LOCKED_BOOT_COMPLETED,Intent.ACTION_BOOT_COMPLETED)
                    if (boot) ClockCore.prepareBoot(context)
                    val wallChanged=intent.action in setOf(Intent.ACTION_TIME_CHANGED,Intent.ACTION_TIMEZONE_CHANGED,"android.intent.action.TIMEZONE_OFFSET_CHANGED")
                    // Schedule future receiver deliveries; never start audio/services from boot.
                    AlarmScheduler.scheduleAll(context,wallChanged)
                }
            } catch (e: Exception) { Log.e("S3Clock","Neuplanung fehlgeschlagen",e) }
            finally { result.finish() }
        }
    }
}
