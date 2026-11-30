package de.oxa.touchwiz.clock

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Supplemental real Android persistence tests. Never installed on a personal device. */
internal object ClockPersistenceChecks {
    fun run(context: Context): Int {
        val core=context.createDeviceProtectedStorageContext().getSharedPreferences("clock_core",Context.MODE_PRIVATE)
        val private=context.getSharedPreferences("clock_private",Context.MODE_PRIVATE)
        val originalCore=core.all.toMap()
        val originalPrivate=private.all.toMap()
        var count=0
        fun check(value: Boolean,message: String) { if(!value) throw AssertionError(message);count++ }
        require(ClockCore.rings(context).isEmpty()) { "Persistence fixtures must not interrupt a ringing alarm" }
        try {
            val alarm=AlarmStore(context).save(AlarmSpec(enabled=false,name="CORRUPTION_FIXTURE"))
            check(core.edit().putString("timer",JSONObject().put("duration",60000L).put("remaining",60000L)
                .put("running",false).put("elapsed",0L).put("wall",0L).put("boot",ClockTime.boot(context)).toString())
                .putString("stopwatch",JSONObject().put("running",false).put("laps",JSONArray()).put("accumulated",0L)
                    .put("anchor",0L).put("boot",ClockTime.boot(context)).put("checkpoint",0L).toString()).commit(),"fixture state persisted without cancelling active AlarmManager registrations")
            val validCore=core.all.toMap()
            val validPrivate=private.all.toMap()
            fun resetFixture() { restore(core,validCore);restore(private,validPrivate) }
            fun rejects(prefs: SharedPreferences,key: String,raw: String,read: ()->Unit) {
                resetFixture()
                check(prefs.edit().putString(key,raw).commit(),"fixture $key persisted")
                val failure=runCatching(read).exceptionOrNull()
                check(failure?.javaClass?.simpleName=="ClockDataException","corrupt $key rejected as a data error, got ${failure?.javaClass?.simpleName}")
                check(prefs.getString(key,null)==raw,"corrupt $key raw bytes preserved")
                check(!core.getString("data_error",null).isNullOrBlank(),"corrupt $key durably reported")
            }
            fun alteredAlarm(change: (JSONObject)->Unit): String {
                val array=JSONArray(validCore["alarms"] as String)
                val item=(0 until array.length()).map { array.getJSONObject(it) }.first { it.getLong("id")==alarm.id }
                change(item);return array.toString()
            }
            rejects(core,"alarms","[") { AlarmStore(context).all() }
            rejects(core,"alarms",alteredAlarm { it.remove("hour") }) { AlarmStore(context).all() }
            rejects(core,"alarms",alteredAlarm { it.put("enabled","true") }) { AlarmStore(context).all() }
            rejects(core,"alarms",alteredAlarm { it.put("hour",25) }) { AlarmStore(context).all() }
            val privateKey="alarm_${alarm.id}"
            rejects(private,privateKey,"{") { AlarmStore(context).all() }
            rejects(private,privateKey,JSONObject(validPrivate[privateKey] as String).apply { remove("name") }.toString()) { AlarmStore(context).all() }
            rejects(private,privateKey,JSONObject(validPrivate[privateKey] as String).apply { put("tone",false) }.toString()) { AlarmStore(context).all() }
            fun alteredState(key: String,change: (JSONObject)->Unit)=JSONObject(validCore[key] as String).apply(change).toString()
            rejects(core,"timer","{") { TimerController(context).read() }
            rejects(core,"timer",alteredState("timer") { it.remove("running") }) { TimerController(context).read() }
            rejects(core,"timer",alteredState("timer") { it.put("running","false") }) { TimerController(context).read() }
            rejects(core,"timer",alteredState("timer") { it.put("remaining",-1) }) { TimerController(context).read() }
            rejects(core,"stopwatch","{") { StopwatchController(context).read() }
            rejects(core,"stopwatch",alteredState("stopwatch") { it.remove("laps") }) { StopwatchController(context).read() }
            rejects(core,"stopwatch",alteredState("stopwatch") { it.put("running","false") }) { StopwatchController(context).read() }
            rejects(core,"stopwatch",alteredState("stopwatch") { it.put("accumulated",-1) }) { StopwatchController(context).read() }
            return count
        } finally {
            restore(core,originalCore)
            restore(private,originalPrivate)
            AlarmScheduler.scheduleAll(context) // Reconcile AlarmManager after restoring the durable fixture snapshot.
        }
    }
    private fun restore(prefs: SharedPreferences,values: Map<String,*>) {
        val editor=prefs.edit().clear()
        for((key,value) in values) when(value) {
            is String -> editor.putString(key,value)
            is Int -> editor.putInt(key,value)
            is Long -> editor.putLong(key,value)
            is Boolean -> editor.putBoolean(key,value)
            is Float -> editor.putFloat(key,value)
            is Set<*> -> editor.putStringSet(key,value.map { it as String }.toSet())
            else -> error("Unsupported fixture preference type")
        }
        check(editor.commit()) { "Fixture preferences could not be restored" }
    }
}
