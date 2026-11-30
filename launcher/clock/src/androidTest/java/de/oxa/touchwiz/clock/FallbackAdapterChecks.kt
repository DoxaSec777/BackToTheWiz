package de.oxa.touchwiz.clock

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Real Android adapter checks. Parent copies this source into its emulator test source set.
 * Call FallbackAdapterChecks.run(targetContext) off the main thread, BEFORE opening ClockActivity.
 * No mocks: posts production notifications and sends their real immutable Beenden PendingIntents.
 * Requires a disposable, quiescent emulator with notification permission already granted.
 * Temporarily replaces core fixture fields, restores the exact typed preference snapshot in finally.
 * Does not start a service, schedule a future alarm, operate a device, or change channel settings.
 */
object FallbackAdapterChecks {
    private const val FALLBACK_ID=533344
    private const val CORRUPT_RINGS="{broken rings: fallback dismissal must preserve these exact bytes"

    fun run(context: Context): Int {
        check(Build.HARDWARE in setOf("ranchu","goldfish") &&
            (Build.FINGERPRINT.startsWith("generic") || Build.MODEL.contains("sdk",ignoreCase=true))) {
            "FallbackAdapterChecks is destructive-fixture instrumentation for a disposable emulator ONLY"
        }
        check(context.packageName == "de.oxa.touchwiz.clock") { "Use instrumentation targetContext" }
        check(Looper.myLooper() != Looper.getMainLooper()) { "Run off main; real broadcasts need its looper" }
        val manager=context.getSystemService(NotificationManager::class.java)
        check(manager.areNotificationsEnabled()) { "Grant emulator notification permission before this gate" }
        // Complete prior receiver work before observing/snapshotting the production preference file.
        receiverIdle()
        val prefs=ClockCore.prefs(context)
        val saved=raw(prefs)
        check(ClockCore.rings(context).isEmpty() && ClockCore.events(context).isEmpty()) {
            "Stop all rings and remove scheduled events on the disposable emulator first"
        }
        check(AlarmStore(context).coreAll().none { it.enabled }) { "Disable emulator alarms before this gate" }
        check(saved["timer"] == null || !JSONObject(saved["timer"] as String).getBoolean("running")) {
            "Stop the emulator timer before this gate"
        }
        check(manager.activeNotifications.none { it.id in setOf(533343,533345,FALLBACK_ID) }) {
            "Stop the ring service/remove existing fallbacks before this gate"
        }
        val now=System.currentTimeMillis()
        val nonce=SystemClock.elapsedRealtimeNanos()
        val target=RingEvent("test:$now:$nonce",-now,now,now,
            spec=AlarmSpec(id=-now,snoozeRepeats=0),kind="test").checked()
        val other=target.copy(key="test:$now:${nonce+1}").checked()
        val keys=setOf(target.key,other.key)
        var cases=0
        fun liveKeys(): Set<String> = manager.activeNotifications
            .filter { it.id == FALLBACK_ID && it.tag in keys }.mapNotNull { it.tag }.toSet()
        fun postPair() {
            ClockRingService.postFallback(context,target)
            ClockRingService.postFallback(context,other)
            await("two exact-tag production fallbacks") { liveKeys() == keys }
            for (key in keys) {
                val notification=manager.activeNotifications.single { it.id == FALLBACK_ID && it.tag == key }.notification
                check(notification.channelId == "clock_system_fallback_v1")
                check(manager.getNotificationChannel(notification.channelId).importance != NotificationManager.IMPORTANCE_NONE)
                val dismiss=notification.actions.orEmpty().single { it.title.toString() == "Beenden" }.actionIntent
                if (Build.VERSION.SDK_INT >= 31) check(dismiss.isImmutable) { "Beenden must remain immutable" }
            }
        }
        fun seed() {
            // Only fixture keys are replaced; unknown metadata is deliberately retained.
            check(prefs.edit().putString("alarms","[]").putString("events","[]")
                .putString("rings",ClockCore.encodedEvents(listOf(target,other)))
                .putStringSet("suppressed",emptySet()).putInt("rescheduled_boot",ClockTime.boot(context))
                .putString("timer",JSONObject().put("duration",0).put("remaining",0).put("running",false)
                    .put("elapsed",0).put("wall",0).put("boot",ClockTime.boot(context)).toString())
                .remove("data_error").remove("schedule_error").commit())
        }
        fun corrupt(): Map<String,Any?> {
            check(prefs.edit().putString("rings",CORRUPT_RINGS).commit())
            return raw(prefs).filterKeys { it != "data_error" }
        }
        fun unchanged(before: Map<String,Any?>) {
            check(prefs.getString("rings",null) == CORRUPT_RINGS) { "Corrupt raw rings were reset or re-encoded" }
            check(raw(prefs).filterKeys { it != "data_error" } == before) {
                "A fallback-only action mutated durable records (only data_error may be added)"
            }
        }
        fun sendBeenden(key: String) {
            val notification=manager.activeNotifications.single { it.id == FALLBACK_ID && it.tag == key }.notification
            notification.actions.orEmpty().single { it.title.toString() == "Beenden" }.actionIntent.send()
        }
        try {
            // The regression: notify TWO distinct tags with the SAME id, THEN corrupt rings.
            // Sending the ACTUAL action crosses PendingIntent -> AlarmReceiver -> production command.
            seed();postPair()
            var before=corrupt()
            sendBeenden(target.key)
            await("only requested fallback dismissed through its actual Beenden PendingIntent") {
                liveKeys() == setOf(other.key)
            }
            receiverIdle()
            unchanged(before)
            check(prefs.getString("data_error",null)?.contains("rings") == true)
            cases++

            // A successful fallback acknowledgment must not signal successful snooze or silence.
            seed();postPair();before=corrupt()
            for (action in listOf(ClockRingService.SNOOZE,ClockRingService.SILENCE)) {
                val result=runCatching { ClockRingService.command(context,action,target.key) }
                check(result.exceptionOrNull() is ClockDataException) { "$action concealed persistence failure" }
                check(liveKeys() == keys) { "$action dismissed an unpersisted fallback" }
                unchanged(before)
                cases++
            }
            // Null-key dismiss cannot choose any notification from an unreadable queue.
            check(runCatching { ClockRingService.command(context,ClockRingService.DISMISS,null) }
                .exceptionOrNull() is ClockDataException)
            check(liveKeys() == keys);unchanged(before);cases++

            // Unknown action is rejected before even reading corrupt rings or changing data_error.
            val withMarker=raw(prefs)
            check(runCatching { ClockRingService.command(context,"unknown-action",target.key) }
                .exceptionOrNull() is IllegalArgumentException)
            check(raw(prefs) == withMarker && liveKeys() == keys);cases++

            // Exact unknown key is harmless, not a request to dismiss the first/other fallback.
            ClockRingService.command(context,ClockRingService.DISMISS,"missing-fallback:$nonce")
            check(liveKeys() == keys);unchanged(before);cases++

            // Ordinary valid-queue Beenden must STILL stop durably, not merely hide a notification.
            seed()
            sendBeenden(target.key)
            await("normal exact dismiss removes target ring durably") {
                ClockCore.rings(context).map { it.key } == listOf(other.key) && liveKeys() == setOf(other.key)
            }
            receiverIdle()
            check(ClockCore.events(context).isEmpty())
            check(ClockCore.rings(context).single() == other)
            check(prefs.getString("data_error",null) == null)
            cases++

            // Preserve ordinary null-key selection of the first VALID ring (production command).
            postPair()
            ClockRingService.command(context,ClockRingService.DISMISS,null)
            await("normal null-key dismiss selects only the first valid ring") { liveKeys() == setOf(target.key) }
            check(ClockCore.rings(context).isEmpty());cases++
        } finally {
            // Never cancelAll: even test cleanup is scoped to our exact tags/id.
            receiverIdle()
            keys.forEach { manager.cancel(it,FALLBACK_ID) }
            restore(prefs,saved)
            check(raw(prefs) == saved) { "Exact emulator core preference snapshot was not restored" }
            await("fixture fallback cleanup") { liveKeys().isEmpty() }
        }
        return cases // Eight executed cases, not assertion count; parent must report this runner.
    }

    private fun receiverIdle() {
        AlarmReceiver.worker.submit {}.get(5,TimeUnit.SECONDS)
    }
    private fun await(message: String,condition: ()->Boolean) {
        val end=SystemClock.elapsedRealtime()+5_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < end) { "Timed out: $message" }
            SystemClock.sleep(25)
        }
    }
    private fun raw(prefs: SharedPreferences): Map<String,Any?> = prefs.all.mapValues { (_,value) ->
        if (value is Set<*>) value.toSet() else value
    }
    private fun restore(prefs: SharedPreferences,saved: Map<String,Any?>) {
        val editor=prefs.edit()
        (prefs.all.keys-saved.keys).forEach { editor.remove(it) }
        for ((key,value) in saved) when (value) {
            null -> editor.remove(key)
            is String -> editor.putString(key,value)
            is Int -> editor.putInt(key,value)
            is Long -> editor.putLong(key,value)
            is Float -> editor.putFloat(key,value)
            is Boolean -> editor.putBoolean(key,value)
            is Set<*> -> editor.putStringSet(key,value.map { it as String }.toSet())
            else -> error("Unsupported original SharedPreferences type: $key")
        }
        check(editor.commit())
    }
}
