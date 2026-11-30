package de.oxa.touchwiz.clock

import android.app.AlarmManager
import android.app.Instrumentation
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import org.json.JSONObject
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Parent-owned disposable-emulator gate; call run(instrumentation) OFF main, BEFORE ClockActivity.
 * Requires quiescent core, no native AlarmClock, notifications/exact alarms allowed, and shell
 * SET_TIME + WRITE_SECURE_SETTINGS (already verified on the parent's emulator). No real device.
 *
 * Uses existing APIs ONLY, so the SAME test APK can run against the pre-fix target APK for RED.
 * No call/reflection into earlyWakeupAt/rearmEarlyTimer, no fake AlarmManager, no receiver shortcut.
 * A real +120s wall jump consumes the original platform RTC alarm while elapsed time is early;
 * corrupt rings blocks TIME_SET's global plan. Observe a new native trigger, then an actual
 * production fallback at the monotonic deadline. Separately consume a stale native timer while
 * a different current timer remains armed. Returns TWO executed cases, not assertion count.
 *
 * Finally cancels only exact fixture PIs/tags, drains actual broadcasts/receiver work, restores
 * wall time as saved wall + elapsed delta, original auto_time (including absence), and every
 * original typed preference. Cleanup also runs on expected old-APK RED; failures are suppressed
 * onto the original assertion instead of hiding it. Never run concurrently with other Clock gates.
 */
object TimerRearmAdapterChecks {
    private const val FALLBACK_ID=533344
    private const val CORRUPT_RINGS="{broken rings: early RTC wakeup must not destroy the future timer"
    private const val TAG="TimerRearmChecks"

    fun run(instrumentation: Instrumentation): Int {
        check(Build.HARDWARE in setOf("ranchu","goldfish") &&
            (Build.FINGERPRINT.startsWith("generic") || Build.MODEL.contains("sdk",ignoreCase=true))) {
            "TimerRearmAdapterChecks changes global time: DISPOSABLE EMULATOR ONLY, never Pixel"
        }
        check(Looper.myLooper() != Looper.getMainLooper()) { "Run off main before opening ClockActivity" }
        check(Build.VERSION.SDK_INT >= 34) { "This SDK-37 emulator gate captures shell stdout AND stderr (API 34+)" }
        val context=instrumentation.targetContext
        check(context.packageName == "de.oxa.touchwiz.clock") { "Use Clock instrumentation targetContext" }
        val manager=context.getSystemService(AlarmManager::class.java)
        val notifications=context.getSystemService(NotificationManager::class.java)
        check(Build.VERSION.SDK_INT < 31 || manager.canScheduleExactAlarms()) { "Allow emulator exact alarms first" }
        check(notifications.areNotificationsEnabled()) { "Allow emulator notifications first" }
        broadcastsIdle(instrumentation)
        val prefs=ClockCore.prefs(context)
        val saved=raw(prefs)
        check(ClockCore.events(context).isEmpty() && ClockCore.rings(context).isEmpty()) {
            "Remove emulator events and stop all rings first"
        }
        check(AlarmStore(context).all().none { it.enabled }) { "Disable emulator alarm definitions first" }
        check(saved["timer"] == null || (saved["timer"] is String &&
            !JSONObject(saved["timer"] as String).getBoolean("running"))) { "Stop emulator timer first" }
        check(manager.nextAlarmClock == null) { "Native AlarmClock must be empty; do not cancel unrelated alarms" }
        check(notifications.activeNotifications.none { it.id in setOf(533343,533345,FALLBACK_ID) }) {
            "Stop emulator ring service and remove existing fallbacks first"
        }
        val autoTime=Settings.Global.getString(context.contentResolver,Settings.Global.AUTO_TIME)
        check(autoTime == null || autoTime in setOf("0","1")) { "Unexpected original auto_time: $autoTime" }
        val anchorElapsed=SystemClock.elapsedRealtime()
        val anchorWall=System.currentTimeMillis()
        val boot=Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT,-1)
        val fixtures=mutableListOf<RingEvent>()
        val originalShow=PendingIntent.getActivity(context,0,showIntent(context),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        var touched=false
        var primary: Throwable?=null
        var cases=0
        fun live(event: RingEvent)=notifications.activeNotifications.any { it.id == FALLBACK_ID && it.tag == event.key }
        fun unchanged(before: Map<String,Any?>) {
            check(raw(prefs).filterKeys { it != "data_error" } == before) {
                "Early/stale/fallback delivery mutated raw state (only data_error may be added)"
            }
            check(prefs.getString("rings",null) == CORRUPT_RINGS)
        }
        fun seed(timer: String,events: List<RingEvent>): Map<String,Any?> {
            synchronized(ClockCore.lock) {
                check(prefs.edit().putString("alarms","[]").putString("timer",timer)
                    .putString("events",ClockCore.encodedEvents(events)).putString("rings",CORRUPT_RINGS)
                    .putStringSet("suppressed",emptySet()).putInt("rescheduled_boot",boot)
                    .remove("data_error").remove("schedule_error").commit())
            }
            return raw(prefs).filterKeys { it != "data_error" }
        }
        fun arm(event: RingEvent) {
            val show=PendingIntent.getActivity(context,0,showIntent(context),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(event.dueMs,show),
                fire(context,event,PendingIntent.FLAG_UPDATE_CURRENT)!!)
        }
        fun cancelWakeups() {
            fixtures.forEach { event -> fire(context,event,PendingIntent.FLAG_NO_CREATE)?.let { manager.cancel(it);it.cancel() } }
        }
        try {
            touched=true // Set before the first command: even a partial shell failure needs restoration.
            shell(instrumentation,"settings put global auto_time 0")
            check(Settings.Global.getString(context.contentResolver,Settings.Global.AUTO_TIME) == "0")
            broadcastsIdle(instrumentation)

            // Case 1: the ONLY first delivery is Android consuming a real RTC alarm after a time jump.
            val elapsed=SystemClock.elapsedRealtime()
            val wall=System.currentTimeMillis()
            val deadline=elapsed+25_000
            val timer=event(boot,deadline,wall+25_000).also { fixtures.add(it) }
            val before=seed(timerRaw(boot,deadline,wall+25_000,25_000),listOf(timer))
            arm(timer)
            await("initial exact native timer") { manager.nextAlarmClock?.triggerTime == timer.dueMs }
            check(!live(timer))
            val jumpElapsed=SystemClock.elapsedRealtime()
            val jumpWall=System.currentTimeMillis()+120_000
            shell(instrumentation,"cmd alarm set-time $jumpWall")
            check(abs(System.currentTimeMillis()-(jumpWall+SystemClock.elapsedRealtime()-jumpElapsed)) < 2_000) {
                "Shell clock jump did not take effect (SET_TIME required); not a regression RED"
            }
            check(SystemClock.elapsedRealtime() < deadline-8_000) { "Clock setup too slow to exercise EARLY wakeup" }
            await("Consumed RTC wakeup was not rearmed for the current monotonic timer (old-APK regression)",8_000) {
                check(!live(timer)) { "Premature fallback before elapsed deadline" }
                unchanged(before)
                val next=manager.nextAlarmClock?.triggerTime
                val expected=System.currentTimeMillis()+(deadline-SystemClock.elapsedRealtime())
                next != null && next > System.currentTimeMillis() && abs(next-expected) <= 1_000
            }
            broadcastsIdle(instrumentation)
            check(prefs.getString("data_error",null)?.contains("rings") == true) {
                "TIME_SET must actually reach the globally blocked rings read"
            }
            val trigger=manager.nextAlarmClock!!.triggerTime
            Log.i(TAG,"REAL RTC consumed/rearmed: oldDue=${timer.dueMs}, native=$trigger, elapsedDeadline=$deadline")
            while (SystemClock.elapsedRealtime() < deadline) {
                check(!live(timer)) { "Premature fallback before elapsed deadline" }
                unchanged(before)
                SystemClock.sleep(20)
            }
            await("real rearmed platform wakeup -> production timer fallback",8_000) { live(timer) }
            check(SystemClock.elapsedRealtime() >= deadline)
            broadcastsIdle(instrumentation)
            unchanged(before)
            val posted=notifications.activeNotifications.single { it.id == FALLBACK_ID && it.tag == timer.key }.notification
            check(posted.channelId == "clock_system_fallback_v1")
            check(notifications.getNotificationChannel(posted.channelId).importance != NotificationManager.IMPORTANCE_NONE)
            check(manager.nextAlarmClock == null) { "Delivered repair left an orphan future wakeup" }
            Log.i(TAG,"REAL elapsed-deadline fallback observed: elapsed=${SystemClock.elapsedRealtime()}, deadline=$deadline")
            cases++
            cancelWakeups()
            notifications.cancel(timer.key,FALLBACK_ID)
            await("first exact fallback cleanup") { !live(timer) }

            // Case 2: consume a different stale RTC alarm, retaining a separately armed current timer.
            val staleWall=System.currentTimeMillis()
            val currentDeadline=SystemClock.elapsedRealtime()+120_000
            val current=event(boot,currentDeadline,staleWall+120_000).also { fixtures.add(it) }
            val stale=event(boot,currentDeadline-1_000,staleWall+2_000).also { fixtures.add(it) }
            val staleBefore=seed(timerRaw(boot,currentDeadline,current.dueMs,120_000),listOf(stale,current))
            arm(current);arm(stale)
            val currentPi=fire(context,current,PendingIntent.FLAG_NO_CREATE)!!
            await("stale native timer armed first") { manager.nextAlarmClock?.triggerTime == stale.dueMs }
            await("stale RTC consumed; separate current native timer retained",8_000) {
                check(!live(stale) && !live(current)) { "Stale timer produced fallback" }
                manager.nextAlarmClock?.triggerTime == current.dueMs
            }
            broadcastsIdle(instrumentation)
            unchanged(staleBefore)
            check(!live(stale) && !live(current))
            check(fire(context,current,PendingIntent.FLAG_NO_CREATE) == currentPi) { "Stale delivery replaced current PI identity" }
            check(manager.nextAlarmClock?.triggerTime == current.dueMs) { "Stale delivery moved/cancelled current wakeup" }
            // Removing JUST current must expose no spuriously rearmed stale alarm at the same time.
            manager.cancel(currentPi)
            await("no stale rearm hidden behind current timer") { manager.nextAlarmClock == null }
            unchanged(staleBefore)
            Log.i(TAG,"REAL stale RTC consumed: separate current native deadline/PI preserved; no stale rearm")
            cases++
        } catch (failure: Throwable) {
            primary=failure
            throw failure
        } finally {
            if (touched) {
                val failures=mutableListOf<Throwable>()
                fun cleanup(label: String,body: ()->Unit) {
                    try { body() } catch (failure: Throwable) { failures.add(AssertionError("Cleanup: $label",failure)) }
                }
                cleanup("cancel only fixture wakeups") { cancelWakeups() }
                cleanup("drain consumed alarm broadcasts") { broadcastsIdle(instrumentation) }
                // Keep TIME_SET (and auto-time's possible subsequent broadcast) from planning fixtures.
                cleanup("quarantine while restoring clock") {
                    synchronized(ClockCore.lock) {
                        check(prefs.edit().putString("events","[]").putString("rings",CORRUPT_RINGS)
                            .putString("timer",timerRaw(boot,0,0,0,false)).commit())
                    }
                }
                cleanup("restore real wall anchor plus elapsed delta") {
                    val restoreElapsed=SystemClock.elapsedRealtime()
                    val restoreWall=anchorWall+restoreElapsed-anchorElapsed
                    shell(instrumentation,"cmd alarm set-time $restoreWall")
                    check(abs(System.currentTimeMillis()-(restoreWall+SystemClock.elapsedRealtime()-restoreElapsed)) < 2_000)
                }
                cleanup("drain restoration TIME_SET") { broadcastsIdle(instrumentation) }
                cleanup("restore exact global auto_time") {
                    shell(instrumentation,if (autoTime == null) "settings delete global auto_time" else "settings put global auto_time $autoTime")
                    check(Settings.Global.getString(context.contentResolver,Settings.Global.AUTO_TIME) == autoTime)
                }
                cleanup("drain auto-time/receiver work") { broadcastsIdle(instrumentation) }
                cleanup("final scoped PI and notification cleanup") {
                    cancelWakeups()
                    for (event in fixtures) {
                        notifications.cancel(event.key,FALLBACK_ID)
                        cancelFallbackIntents(context,event)
                    }
                    if (originalShow == null) PendingIntent.getActivity(context,0,showIntent(context),
                        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.cancel()
                    await("no fixture notifications") { fixtures.none { live(it) } }
                    check(manager.nextAlarmClock == null)
                }
                cleanup("restore exact original typed core preferences") {
                    synchronized(ClockCore.lock) { restore(prefs,saved);check(raw(prefs) == saved) }
                    check(Settings.Global.getString(context.contentResolver,Settings.Global.AUTO_TIME) == autoTime)
                }
                if (failures.isNotEmpty()) {
                    val failure=primary ?: failures.removeAt(0)
                    failures.forEach { failure.addSuppressed(it) }
                    if (primary == null) throw failure
                } else Log.i(TAG,"CLEANUP VERIFIED: wall anchor, auto_time=$autoTime, typed core, exact fixture PIs/notifications, receiver idle")
            }
        }
        return cases
    }

    private fun event(boot: Int,deadline: Long,due: Long)=RingEvent("timer:$boot:$deadline",Long.MIN_VALUE,due,due,
        spec=AlarmSpec(id=Long.MIN_VALUE,kind="both",tone="clock_tick",snoozeRepeats=0),kind="timer").checked()
    private fun timerRaw(boot: Int,deadline: Long,wall: Long,duration: Long,running: Boolean=true): String =
        "  "+JSONObject().put("duration",duration).put("remaining",duration).put("running",running)
            .put("elapsed",deadline).put("wall",wall).put("boot",boot).put("unknown","preserve raw timer bytes").toString()+"  "
    private fun showIntent(context: Context)=Intent().setComponent(ComponentName(context,"${context.packageName}.ClockActivity"))
        .setAction("android.intent.action.SHOW_ALARMS")
    private fun fire(context: Context,event: RingEvent,flags: Int): PendingIntent?=PendingIntent.getBroadcast(context,0,
        Intent(context,AlarmReceiver::class.java).setAction(AlarmReceiver.FIRE)
            .setData(Uri.parse("s3clock://event/"+Uri.encode(event.eventKey))).putExtra("event",event.eventKey),
        flags or PendingIntent.FLAG_IMMUTABLE)
    private fun cancelFallbackIntents(context: Context,event: RingEvent) {
        val flags=PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        PendingIntent.getActivity(context,0,Intent(context,ClockRingActivity::class.java)
            .setData(Uri.parse("s3clock://ring/"+Uri.encode(event.key))),flags)?.cancel()
        for (action in listOf(ClockRingService.DISMISS,ClockRingService.SNOOZE)) PendingIntent.getBroadcast(context,0,
            Intent(context,AlarmReceiver::class.java).setAction(action)
                .setData(Uri.parse("s3clock://action/"+Uri.encode("${event.key}:$action"))),flags)?.cancel()
    }
    private fun broadcastsIdle(instrumentation: Instrumentation) {
        // Drain system dispatch too: a worker barrier alone can race a not-yet-dispatched FIRE/TIME_SET.
        val idle=shell(instrumentation,"am wait-for-broadcast-idle --flush-broadcast-loopers")
        check(idle.contains("All broadcast queues are idle!")) { "System broadcast drain did not complete: $idle" }
        instrumentation.waitForIdleSync()
        AlarmReceiver.worker.submit {}.get(5,TimeUnit.SECONDS)
    }
    private fun shell(instrumentation: Instrumentation,command: String): String {
        val fds=instrumentation.uiAutomation.executeShellCommandRwe(command)
        fds[1].close() // None of these commands needs stdin.
        val tasks=listOf(fds[0],fds[2]).map { fd ->
            FutureTask { ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText() } }
                .also { task -> Thread(task,"timer-rearm-shell").apply { isDaemon=true;start() } }
        }
        val output=try { tasks.joinToString("\n") { it.get(15,TimeUnit.SECONDS) } }
            finally { fds.forEach { fd -> runCatching { fd.close() } } }
        check(!Regex("(?i)(permission denial|permission denied|exception|error:|unknown command|unknown option|not found|(?:^|\\n)failed\\b)").containsMatchIn(output)) {
            "Shell prerequisite failed: $command\n$output"
        }
        return output
    }
    private fun await(message: String,timeoutMs: Long=5_000,condition: ()->Boolean) {
        val end=SystemClock.elapsedRealtime()+timeoutMs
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
            else -> error("Unsupported original preference type: $key")
        }
        check(editor.commit())
    }
}
