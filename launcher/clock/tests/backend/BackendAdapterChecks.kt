package de.oxa.touchwiz.clock

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import org.json.JSONObject
import org.json.JSONArray
import java.time.ZoneId

/** Real-Android adapter probes for the parent's disposable-emulator runner; never touch app prefs.
 * Compile-only in the isolated backend lane. run(context) returns the executed case count.
 */
object BackendAdapterChecks {
    fun run(context: Context): Int {
        check(Build.HARDWARE in setOf("ranchu","goldfish")) { "Disposable Android emulator only" }
        val de=context.createDeviceProtectedStorageContext()
        val name="backend_review_${System.nanoTime()}"
        val disk=de.getSharedPreferences(name,Context.MODE_PRIVATE)
        val tracked=TrackedPrefs(disk)
        var serviceStarts=0
        val isolated=object: ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun createDeviceProtectedStorageContext(): Context = this
            override fun getSharedPreferences(ignored: String,mode: Int): SharedPreferences = tracked
            override fun startForegroundService(intent: Intent): ComponentName {
                serviceStarts++
                return ComponentName(context,ClockRingService::class.java)
            }
            override fun sendBroadcast(intent: Intent) = Unit // Keep the disposable fixture isolated.
        }
        val fixtureWakeups=mutableSetOf<String>()
        fun cancelFixtureWakeups() {
            val manager=context.getSystemService(AlarmManager::class.java)
            for (eventKey in fixtureWakeups) {
                val intent=Intent(context,AlarmReceiver::class.java).setAction(AlarmReceiver.FIRE)
                    .setData(Uri.parse("s3clock://event/"+Uri.encode(eventKey))).putExtra("event",eventKey)
                PendingIntent.getBroadcast(context,0,intent,PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                    ?.let { manager.cancel(it);it.cancel() }
            }
            fixtureWakeups.clear()
        }
        var count=0
        fun test(body: ()->Unit) {
            check(disk.edit().clear().commit())
            tracked.commits.clear();tracked.failStateCommit=false
            try { body();count++ } finally { cancelFixtureWakeups() }
        }
        fun raw()=disk.all.filterKeys { it != "data_error" }
        val now=System.currentTimeMillis()
        val spec=AlarmSpec(id=1,smartMinutes=15,snoozeEnabled=true,snoozeRepeats=1)
        val main=RingEvent("alarm:1:$now",1,now,now,spec=spec)
        val other=main.copy(key="alarm:2:$now",alarmId=2,spec=spec.copy(id=2))
        fun seed(events: List<RingEvent> = listOf(main)) {
            check(disk.edit().putString("events",ClockCore.encodedEvents(events))
                .putString("rings",ClockCore.encodedEvents(listOf(other)))
                .putStringSet("suppressed",emptySet()).putInt("rescheduled_boot",ClockTime.boot(context)).commit())
        }
        val timerKeys=setOf("events","rings","suppressed","rescheduled_boot","timer")
        fun receive(event: RingEvent) {
            val deliver=AlarmReceiver::class.java.getDeclaredMethod("deliver",Context::class.java,String::class.java)
            deliver.isAccessible=true
            try { deliver.invoke(AlarmReceiver(),isolated,event.eventKey) }
            finally { ClockRingService.clearFallback(isolated,event.key) }
        }
        fun seedTimer(remaining: Long = 0): RingEvent {
            val elapsed=SystemClock.elapsedRealtime()
            val boot=ClockTime.boot(context)
            val deadline=if (remaining == 0L) (elapsed-1000).coerceAtLeast(0) else elapsed+remaining
            // Whitespace and unknown metadata make exact raw rollback distinguishable from re-encoding.
            val rawTimer="  "+JSONObject().put("duration",60_000).put("remaining",60_000)
                .put("running",true).put("elapsed",deadline).put("wall",now+remaining)
                .put("boot",boot).put("unknown","preserve me").toString()+"  "
            val timer=RingEvent("timer:$boot:$deadline",TimerController.TIMER_ID,now,now,
                spec=AlarmSpec(id=TimerController.TIMER_ID,kind="both",tone="clock_tick",snoozeRepeats=0),kind="timer")
            fixtureWakeups.add(timer.eventKey)
            seed(listOf(timer,main))
            check(disk.edit().putString("timer",rawTimer).commit())
            return timer
        }
        try {
            for (bad in listOf<Any>("{broken rings",7)) test {
                val timer=seedTimer()
                val edit=disk.edit()
                if (bad is String) edit.putString("rings",bad) else edit.putInt("rings",bad as Int)
                check(edit.commit())
                val before=raw()
                check(runCatching { ClockCore.deliver(isolated,timer,ClockCore.events(isolated)) }.isFailure)
                check(raw() == before) { "invalid rings consumed the running timer" }
                serviceStarts=0
                receive(timer)
                check(serviceStarts == 0 && raw() == before) { "receiver stopped timer before validating corrupt rings" }
                check(tracked.commits.none { "timer" in it || "events" in it || "rings" in it })
            }
            test {
                val timer=seedTimer()
                val before=raw()
                tracked.failStateCommit=true
                check(runCatching { ClockCore.deliver(isolated,timer,ClockCore.events(isolated)) }.isFailure)
                check(raw() == before) { "failed delivery must restore original raw timer, not stopped/re-encoded timer" }
                check(tracked.commits.take(2) == listOf(timerKeys,timerKeys)) { "timer stop escaped delivery transaction/rollback" }
                tracked.commits.clear();tracked.failStateCommit=true;serviceStarts=0
                receive(timer)
                check(serviceStarts == 0 && raw() == before) { "receiver lost running timer on delivery commit failure" }
                check(tracked.commits.take(2) == listOf(timerKeys,timerKeys))
                tracked.commits.clear()
                check(ClockCore.deliver(isolated,timer,ClockCore.events(isolated))) { "restored timer must be retryable" }
                check(tracked.commits == listOf(timerKeys))
                check(!TimerController(isolated).read().running)
                check(ClockCore.rings(isolated).count { it.key == timer.key } == 1)
            }
            test {
                val timer=seedTimer()
                val pending=ClockCore.events(isolated)
                check(ClockCore.deliver(isolated,timer,pending))
                check(tracked.commits == listOf(timerKeys)) { "timer delivery is not one durable transaction" }
                check(ClockCore.events(isolated) == listOf(main))
                check(ClockCore.rings(isolated).map { it.key }.toSet() == setOf(timer.key,other.key))
                check(ClockCore.suppressed(isolated).isEmpty())
                val stopped=TimerController(isolated).read()
                check(stopped == TimerState(60_000,0,false,bootCount=ClockTime.boot(context)))
                val before=raw()
                tracked.commits.clear()
                check(!ClockCore.deliver(isolated,timer,pending)) { "duplicate delivery accepted a stopped timer" }
                check(before == raw() && tracked.commits.isEmpty())
            }
            for (rejection in listOf("early","stale","reboot")) test {
                val timer=seedTimer(if (rejection == "early") 60_000 else 0)
                val rejected=if (rejection == "stale") timer.copy(key=timer.key.substringBeforeLast(':')+":0") else timer
                fixtureWakeups.add(rejected.eventKey)
                if (rejection == "reboot") {
                    val j=JSONObject(disk.getString("timer",null)!!)
                    j.put("boot",ClockTime.boot(context)+1)
                    check(disk.edit().putString("timer",j.toString()).commit())
                }
                check(disk.edit().putString("events",ClockCore.encodedEvents(listOf(rejected,main))).commit())
                val before=raw()
                check(!ClockCore.deliver(isolated,rejected,listOf(rejected,main)))
                check(raw() == before && tracked.commits.isEmpty()) { "$rejection timer rejection must not recover/write storage" }
                serviceStarts=0
                val deliver=AlarmReceiver::class.java.getDeclaredMethod("deliver",Context::class.java,String::class.java)
                deliver.isAccessible=true
                deliver.invoke(AlarmReceiver(),isolated,rejected.eventKey)
                check(serviceStarts == 0 && raw() == before && tracked.commits.isEmpty())
            }
            for (bad in listOf<Any?>(null,"{broken timer",17,true,3L,2.5f,setOf("raw"))) test {
                val timer=seedTimer()
                val edit=disk.edit()
                when (bad) {
                    null -> edit.remove("timer")
                    is String -> edit.putString("timer",bad)
                    is Int -> edit.putInt("timer",bad)
                    is Boolean -> edit.putBoolean("timer",bad)
                    is Long -> edit.putLong("timer",bad)
                    is Float -> edit.putFloat("timer",bad)
                    is Set<*> -> edit.putStringSet("timer",setOf("raw"))
                }
                check(edit.commit())
                val before=raw()
                val attempt=runCatching { ClockCore.deliver(isolated,timer,ClockCore.events(isolated)) }
                if (bad == null) check(attempt.getOrThrow() == false) else check(attempt.isFailure)
                check(raw() == before) { "corrupt/absent timer must remain byte/type-exact" }
                check(tracked.commits.none { "timer" in it || "events" in it || "rings" in it })
            }
            for (bad in listOf<Any?>(null,"{unrelated timer",13,true,3L,2.5f,setOf("raw"))) test {
                seed()
                val edit=disk.edit()
                when (bad) {
                    null -> edit.remove("timer")
                    is String -> edit.putString("timer",bad)
                    is Int -> edit.putInt("timer",bad)
                    is Boolean -> edit.putBoolean("timer",bad)
                    is Long -> edit.putLong("timer",bad)
                    is Float -> edit.putFloat("timer",bad)
                    is Set<*> -> edit.putStringSet("timer",setOf("raw"))
                }
                check(edit.commit())
                val before=raw()
                tracked.forbidTimerRead=true
                try {
                    tracked.failStateCommit=true
                    check(runCatching { ClockCore.deliver(isolated,main,ClockCore.events(isolated)) }.isFailure)
                    check(raw() == before) { "normal failed alarm delivery changed unrelated timer absence/type" }
                    check(tracked.commits.none { "timer" in it })
                    tracked.commits.clear()
                    check(ClockCore.deliver(isolated,main,ClockCore.events(isolated)))
                    check(disk.contains("timer") == (bad != null) && disk.all["timer"] == bad)
                    check(tracked.commits == listOf(setOf("events","rings","suppressed","rescheduled_boot")))
                } finally { tracked.forbidTimerRead=false }
            }
            test {
                seed(listOf(main,main.copy(phase="smart",dueMs=now-900_000),other))
                ClockCore.deliver(isolated,main,ClockCore.events(isolated))
                check(tracked.commits == listOf(setOf("events","rings","suppressed","rescheduled_boot")))
                check(ClockCore.events(isolated) == listOf(other))
                check(ClockCore.rings(isolated).map { it.key }.toSet() == setOf(main.key,other.key))
                check(ClockCore.suppressed(isolated) == setOf(main.key))
            }
            test {
                val smart=main.copy(phase="smart",dueMs=now-900_000)
                seed(listOf(main,smart))
                ClockCore.deliver(isolated,smart,ClockCore.events(isolated))
                check(tracked.commits.size == 1)
                check(ClockCore.events(isolated) == listOf(main))
                check(ClockCore.suppressed(isolated).isEmpty())
            }
            for (key in listOf("rings","suppressed","rescheduled_boot")) test {
                seed()
                check(disk.edit().putString(key,"{broken raw $key").commit())
                val before=raw()
                check(runCatching { ClockCore.deliver(isolated,main,ClockCore.events(isolated)) }.isFailure)
                check(before == raw()) { "corruption must preserve raw $key" }
                check(disk.getString("data_error",null)?.contains(key) == true)
                check(tracked.commits.none { "events" in it || "rings" in it })
            }
            test {
                seed()
                val before=raw()
                tracked.failStateCommit=true
                check(runCatching { ClockCore.deliver(isolated,main,ClockCore.events(isolated)) }.isFailure)
                check(before == raw()) { "failed commit must restore raw state, including in-memory preferences" }
                check(disk.getString("data_error",null)?.contains("delivery") == true)
            }
            for (bad in listOf<Any>("wrong type",0L,-1L,1)) test {
                val editor=disk.edit()
                when (bad) {
                    is String -> editor.putString("next_id",bad)
                    is Long -> editor.putLong("next_id",bad)
                    is Int -> editor.putInt("next_id",bad)
                }
                check(editor.commit())
                val before=raw()
                check(runCatching { ClockCore.nextId(isolated,emptyList()) }.isFailure)
                check(before == raw())
                check(disk.getString("data_error",null)?.contains("next_id") == true)
            }
            test {
                check(ClockCore.nextId(isolated,emptyList()) == 1L)
                check(runCatching { ClockCore.nextId(isolated,listOf(spec)) }.isFailure)
                check(disk.getString("data_error",null)?.contains("next_id") == true)
            }
            test {
                check(disk.edit().putLong("next_id",1).commit())
                check(runCatching { ClockCore.nextId(isolated,listOf(spec)) }.isFailure)
                check(disk.getLong("next_id",0) == 1L)
                check(disk.getString("data_error",null)?.contains("next_id") == true)
            }
            for (bad in listOf<Any>("wrong type",-2,-3,2L)) test {
                val editor=disk.edit()
                when (bad) {
                    is String -> editor.putString("rescheduled_boot",bad)
                    is Int -> editor.putInt("rescheduled_boot",bad)
                    is Long -> editor.putLong("rescheduled_boot",bad)
                }
                check(editor.commit())
                val before=raw()
                check(runCatching { ClockCore.rescheduledBoot(isolated) }.isFailure)
                check(before == raw())
                check(disk.getString("data_error",null)?.contains("rescheduled_boot") == true)
            }
            test {
                check(ClockCore.rescheduledBoot(isolated) == -2)
                check(disk.edit().putInt("rescheduled_boot",-1).commit())
                check(ClockCore.rescheduledBoot(isolated) == -1)
            }
            test {
                check(disk.edit().putString("alarms","[]").putLong("next_id",Long.MAX_VALUE).commit())
                val before=raw()
                check(runCatching { AlarmStore(isolated).save(AlarmSpec()) }.isFailure)
                check(before == raw())
            }
            test {
                check(disk.edit().putString("alarms","[]").putLong("next_id",2).commit())
                val before=raw()
                check(runCatching { AlarmStore(isolated).save(spec) }.isFailure)
                check(before == raw()) // An obsolete editor cannot reuse a deleted ID.
            }
            for (phase in listOf("main","snooze","smart")) test {
                val target=main.copy(phase=phase,dueMs=if (phase == "smart") now-900_000 else now,
                    snoozeCount=if (phase == "snooze") 1 else 0,
                    spec=spec.copy(snoozeEnabled=phase != "main"))
                check(disk.edit().putString("alarms",JSONArray().put(ClockCore.json(target.spec)).toString())
                    .putString("events",ClockCore.encodedEvents(listOf(main)))
                    .putString("rings",ClockCore.encodedEvents(listOf(target))).commit())
                AlarmStore(isolated).stop(target,true)
                check(AlarmStore(isolated).core(1)?.enabled == (phase == "smart"))
                check((main.key in ClockCore.suppressed(isolated)) == (phase != "smart"))
                if (phase == "smart") check(ClockCore.events(isolated) == listOf(main))
            }
            for (explicit in listOf(false,true)) for (days in listOf(0,8)) for (stale in listOf(false,true)) test {
                val definition=spec.copy(days=days,revision=if (stale) 1 else 0)
                val zone=ZoneId.of("UTC")
                val due=AlarmMath.next(definition,now,zone)!!
                val pending=RingEvent("alarm:1:$due",1,due,due,spec=definition)
                val smart=pending.copy(phase="smart",dueMs=due-900_000,spec=definition.copy(revision=0),revision=0)
                check(disk.edit().putString("alarms",JSONArray().put(ClockCore.json(definition)).toString())
                    .putString("events",ClockCore.encodedEvents(listOf(pending)))
                    .putString("rings",ClockCore.encodedEvents(listOf(smart))).commit())
                val stopped=AlarmStore(isolated).stop(smart,false,explicitDismiss=explicit)
                val current=AlarmStore(isolated).coreAll()
                val suppressed=ClockCore.suppressed(isolated)
                val expected=if (explicit && !stale) AlarmMath.consumed(definition,due,zone) else definition
                check(current.single() == expected) { "smart stop violated original occurrence consumption" }
                check((smart.key in suppressed) == (explicit && !stale))
                val plan=AlarmMath.plan(current,stopped.events,stopped.rings,now,zone,suppressed)
                check(plan.any { it.key == smart.key && it.phase == "main" } == (!explicit || stale))
            }
            for (days in listOf(0,8)) test {
                val definition=spec.copy(days=days)
                val zone=ZoneId.of("UTC")
                val due=AlarmMath.next(definition,now,zone)!!
                val pending=RingEvent("alarm:1:$due",1,due,due,spec=definition)
                val smart=pending.copy(phase="smart",dueMs=due-900_000)
                check(disk.edit().putString("alarms",JSONArray().put(ClockCore.json(definition)).toString())
                    .putString("events",ClockCore.encodedEvents(listOf(pending)))
                    .putString("rings",ClockCore.encodedEvents(listOf(smart))).commit())
                val stopped=AlarmStore(isolated).stop(smart,true)
                check(AlarmStore(isolated).core(1) == definition)
                check(ClockCore.rings(isolated).isEmpty())
                check(ClockCore.suppressed(isolated).isEmpty())
                check(stopped.events == listOf(pending))
                val plan=AlarmMath.plan(listOf(definition),stopped.events,stopped.rings,due-900_000,zone,ClockCore.suppressed(isolated))
                check(plan == listOf(pending)) { "smart snooze recreated/upgraded/postponed its original main" }
            }
            test {
                val privateSpec=spec.copy(name="private fixture",tone="content://private/tone",smartTone="content://private/smart")
                val event=main.copy(spec=privateSpec)
                seed(listOf(event))
                ClockCore.deliver(isolated,event,ClockCore.events(isolated))
                check(disk.getString("rings","")?.contains("private") == false)
            }
            test {
                // Real receiver + store + scheduler: corrupt unrelated timer may not gate output.
                seed()
                check(disk.edit().putString("alarms",JSONArray().put(ClockCore.json(spec)).toString())
                    .putString("timer","{broken unrelated timer").commit())
                serviceStarts=0
                val deliver=AlarmReceiver::class.java.getDeclaredMethod("deliver",Context::class.java,String::class.java)
                deliver.isAccessible=true
                deliver.invoke(AlarmReceiver(),isolated,main.eventKey)
                check(serviceStarts == 1) { "future reschedule failure suppressed validated alarm output" }
                check(ClockCore.rings(isolated).any { it.key == main.key })
                check(disk.getString("data_error",null)?.contains("timer") == true)
            }
        } finally {
            cancelFixtureWakeups()
            check(de.deleteSharedPreferences(name))
        }
        return count
    }

    private class TrackedPrefs(private val base: SharedPreferences): SharedPreferences by base {
        val commits=mutableListOf<Set<String>>()
        var failStateCommit=false
        var forbidTimerRead=false
        override fun getString(key: String,defValue: String?): String? {
            check(!forbidTimerRead || key != "timer") { "normal alarm delivery read unrelated timer" }
            return base.getString(key,defValue)
        }
        override fun edit(): SharedPreferences.Editor = TrackingEditor(base.edit())
        private inner class TrackingEditor(private val editor: SharedPreferences.Editor): SharedPreferences.Editor by editor {
            private val keys=mutableSetOf<String>()
            override fun putString(key: String,value: String?): SharedPreferences.Editor { keys.add(key);editor.putString(key,value);return this }
            override fun putStringSet(key: String,value: MutableSet<String>?): SharedPreferences.Editor { keys.add(key);editor.putStringSet(key,value);return this }
            override fun putInt(key: String,value: Int): SharedPreferences.Editor { keys.add(key);editor.putInt(key,value);return this }
            override fun remove(key: String): SharedPreferences.Editor { keys.add(key);editor.remove(key);return this }
            override fun commit(): Boolean {
                commits.add(keys.toSet())
                val saved=editor.commit()
                // Also exercise the documented memory-before-disk-failure behavior without fake APIs.
                if (failStateCommit && "events" in keys) { failStateCommit=false;return false }
                return saved
            }
        }
    }
}
