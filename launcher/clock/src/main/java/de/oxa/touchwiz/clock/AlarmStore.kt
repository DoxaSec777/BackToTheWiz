package de.oxa.touchwiz.clock

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

internal class ClockDataException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** Only anonymous scheduling/playback core lives in DE. Names and URI grants stay in CE. */
internal object ClockCore {
    val lock = Any()
    private const val DATA_ERROR = "data_error"
    fun prefs(context: Context): SharedPreferences = context.applicationContext.createDeviceProtectedStorageContext()
        .getSharedPreferences("clock_core", Context.MODE_PRIVATE)
    fun unlocked(context: Context): Boolean = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
    fun privatePrefs(context: Context): SharedPreferences? {
        if (!unlocked(context)) return null
        // Application remains CE (manifest does not default to DE); do not use a DE wrapper.
        val app=context.applicationContext
        check(!app.isDeviceProtectedStorage) { "Private Uhrdaten benötigen Credential Protected Storage" }
        return app.getSharedPreferences("clock_private",Context.MODE_PRIVATE)
    }
    fun commit(editor: SharedPreferences.Editor) { check(editor.commit()) { "Uhrdaten konnten nicht gespeichert werden" } }
    private fun required(j: JSONObject,key: String): Any = if (!j.has(key) || j.isNull(key))
        throw ClockDataException("Fehlendes Feld $key") else j.get(key)
    internal fun requiredString(j: JSONObject,key: String): String = required(j,key) as? String
        ?: throw ClockDataException("Feld $key hat den falschen Typ")
    internal fun requiredBoolean(j: JSONObject,key: String): Boolean = required(j,key) as? Boolean
        ?: throw ClockDataException("Feld $key hat den falschen Typ")
    internal fun requiredLong(j: JSONObject,key: String): Long = (required(j,key) as? Number)?.let {
        val value=it.toLong()
        require(value.toDouble() == it.toDouble()) { "Feld $key hat den falschen Typ" }
        value
    } ?: throw ClockDataException("Feld $key hat den falschen Typ")
    internal fun requiredInt(j: JSONObject,key: String): Int = requiredLong(j,key).let {
        require(it in Int.MIN_VALUE..Int.MAX_VALUE) { "Feld $key liegt außerhalb des Bereichs" }
        it.toInt()
    }
    internal fun requiredObject(j: JSONObject,key: String): JSONObject = required(j,key) as? JSONObject
        ?: throw ClockDataException("Feld $key hat den falschen Typ")
    internal fun requiredArray(j: JSONObject,key: String): JSONArray = required(j,key) as? JSONArray
        ?: throw ClockDataException("Feld $key hat den falschen Typ")
    internal fun requiredArrayLong(a: JSONArray,index: Int,key: String): Long = (a.get(index) as? Number)?.let {
        val value=it.toLong()
        require(value.toDouble() == it.toDouble()) { "Feld $key hat den falschen Typ" }
        value
    } ?: throw ClockDataException("Feld $key hat den falschen Typ")
    fun array(text: String?): JSONArray = try { JSONArray(text ?: "[]") } catch (e: Exception) {
        throw ClockDataException("Beschädigte Uhrdaten",e)
    }
    fun dataError(context: Context): String? = prefs(context).getString(DATA_ERROR,null)
    internal fun reportDataError(context: Context,key: String,error: Throwable) {
        val message="Beschädigte Uhrdaten ($key): ${error.message ?: error.javaClass.simpleName}"
        Log.e("S3Clock",message,error)
        runCatching { prefs(context).edit().putString(DATA_ERROR,message).commit() }
    }
    fun <T> list(context: Context,key: String,decode: (JSONObject)->T): List<T> = try {
        val a=array(prefs(context).getString(key,null))
        (0 until a.length()).map { i -> decode(a.getJSONObject(i)) }
    } catch (e: ClockDataException) {
        reportDataError(context,key,e);throw e
    } catch (e: Exception) {
        val failure=ClockDataException("Beschädigte Uhrdaten ($key)",e)
        reportDataError(context,key,failure);throw failure
    }
    internal fun rescheduledBoot(context: Context): Int {
        val p=prefs(context)
        if (!p.contains("rescheduled_boot")) return -2 // Absent only: first-run sentinel.
        return try {
            val value=p.all["rescheduled_boot"] as? Int ?: throw ClockDataException("Ungültiger Bootzähler-Typ")
            require(value >= -1) { "Ungültiger Bootzähler" }
            value
        } catch (e: Exception) {
            val failure=ClockDataException("Beschädigte Uhrdaten (rescheduled_boot)",e)
            reportDataError(context,"rescheduled_boot",failure);throw failure
        }
    }
    internal fun nextId(context: Context,existing: List<AlarmSpec>): Long {
        val p=prefs(context)
        return try {
            val value=if (!p.contains("next_id") && existing.isEmpty()) 1L else
                p.all["next_id"] as? Long ?: throw ClockDataException("Ungültiger Weckerzähler-Typ")
            require(value > 0 && existing.all { it.id < value }) { "Ungültiger oder veralteter Weckerzähler" }
            value
        } catch (e: Exception) {
            val failure=ClockDataException("Beschädigte Uhrdaten (next_id)",e)
            reportDataError(context,"next_id",failure);throw failure
        }
    }
    fun prepareBoot(context: Context) = synchronized(lock) {
        val p=prefs(context);val boot=ClockTime.boot(context)
        val previous=rescheduledBoot(context)
        if (previous != boot) {
            val retained=RingMath.afterBoot(rings(context),previous,boot)
            commit(p.edit().putString("rings",encodedEvents(retained)).putInt("rescheduled_boot",boot))
        }
    }
    fun suppressed(context: Context): Set<String> = synchronized(lock) {
        val p=prefs(context)
        if (!p.contains("suppressed")) return@synchronized emptySet()
        try {
            val raw=p.all["suppressed"] as? Set<*> ?: throw ClockDataException("Feld suppressed hat den falschen Typ")
            val values=raw.map { it as? String ?: throw ClockDataException("Feld suppressed hat den falschen Typ") }
            values.forEach {
                val parts=it.split(':')
                require(parts.size == 3 && parts[0] == "alarm" && parts[1].toLongOrNull() != null && parts[2].toLongOrNull() != null) {
                    "Ungültiger Unterdrückungsdatensatz"
                }
            }
            values.filter { it.substringAfterLast(':').toLong() >= System.currentTimeMillis()-7L*24*60*60*1000 }.toSet()
        } catch (e: ClockDataException) {
            reportDataError(context,"suppressed",e);throw e
        } catch (e: Exception) {
            val failure=ClockDataException("Beschädigte Uhrdaten (suppressed)",e)
            reportDataError(context,"suppressed",failure);throw failure
        }
    }
    fun suppress(context: Context,event: RingEvent) = synchronized(lock) {
        commit(prefs(context).edit().putStringSet("suppressed",suppressed(context)+event.key))
    }
    fun events(context: Context): List<RingEvent> = synchronized(lock) {
        list(context,"events") { event(it) }
    }
    fun encodedEvents(value: List<RingEvent>): String = JSONArray().also { a -> value.forEach { a.put(json(it.checked())) } }.toString()
    fun events(context: Context, value: List<RingEvent>) = synchronized(lock) {
        commit(prefs(context).edit().putString("events",encodedEvents(value)))
    }
    fun rings(context: Context): List<RingEvent> = synchronized(lock) {
        list(context,"rings") { event(it) }
    }
    fun rings(context: Context, value: List<RingEvent>) = synchronized(lock) {
        commit(prefs(context).edit().putString("rings",encodedEvents(value)))
    }
    /** Validate every input before changing any delivery state; names/URI grants remain CE-only. */
    internal fun deliver(context: Context,event: RingEvent,scheduled: List<RingEvent>): Boolean = synchronized(lock) {
        val ring=event.checked().copy(startedMs=0)
        // A stale/early timer is not a delivery failure and must not trigger fallback playback.
        val timer=if (event.kind == "timer") TimerController(context).prepareClaim(event) ?: return@synchronized false else null
        val p=prefs(context)
        val keys=listOf("events","rings","suppressed","rescheduled_boot") + if (timer != null) listOf("timer") else emptyList()
        val raw=p.all
        val before=keys.associateWith { raw[it] }
        val boot=ClockTime.boot(context)
        val previous=rescheduledBoot(context)
        val queue=RingMath.afterBoot(rings(context),previous,boot)
        val suppressed=suppressed(context).let { if (event.kind == "alarm" && event.phase == "main") it+event.key else it }
        val nextEvents=encodedEvents(AlarmMath.afterDelivery(event,scheduled))
        val nextRings=encodedEvents(RingMath.merge(queue,ring))
        val editor=p.edit().putString("events",nextEvents).putString("rings",nextRings)
            .putStringSet("suppressed",suppressed).putInt("rescheduled_boot",boot)
        if (timer != null) editor.putString("timer",timer)
        commitDelivery(context,editor,before)
        true
    }
    private fun commitDelivery(context: Context,editor: SharedPreferences.Editor,before: Map<String,*>) {
        try { commit(editor) } catch (e: Exception) {
            // SharedPreferences may update memory even when its disk commit reports false.
            // Restore the exact prior raw values, not a decoded/re-encoded approximation.
            runCatching { restoreDelivery(context,before) }.onFailure { e.addSuppressed(it) }
            reportDataError(context,"delivery",e)
            throw e
        }
    }
    @Suppress("UNCHECKED_CAST")
    private fun restoreDelivery(context: Context,before: Map<String,*>) {
        val editor=prefs(context).edit()
        for (key in before.keys) {
            when (val raw=before[key]) {
                null -> editor.remove(key)
                is String -> editor.putString(key,raw)
                is Int -> editor.putInt(key,raw)
                is Set<*> -> editor.putStringSet(key,raw as Set<String>)
                else -> error("Ungültiger Zustellungsdatentyp") // Only validated fields enter the transaction.
            }
        }
        commit(editor)
    }
    fun spec(j: JSONObject): AlarmSpec = AlarmSpec(
        id=requiredLong(j,"id"), hour=requiredInt(j,"hour"), minute=requiredInt(j,"minute"), days=requiredInt(j,"days"),
        weekly=requiredBoolean(j,"weekly"),enabled=requiredBoolean(j,"enabled"),kind=requiredString(j,"kind"),
        tone=requiredString(j,"tone"),volume=requiredInt(j,"volume"),snoozeMinutes=requiredInt(j,"snoozeMinutes"),
        snoozeRepeats=requiredInt(j,"snoozeRepeats"),smartMinutes=requiredInt(j,"smartMinutes"),smartTone=requiredString(j,"smartTone"),
        snoozeEnabled=requiredBoolean(j,"snoozeEnabled"),revision=requiredLong(j,"revision")
    ).checked()
    fun json(value: AlarmSpec): JSONObject = value.checked().directBootCore().let { s -> JSONObject()
        .put("id",s.id).put("hour",s.hour).put("minute",s.minute).put("days",s.days).put("weekly",s.weekly)
        .put("enabled",s.enabled).put("kind",s.kind).put("tone",s.tone).put("volume",s.volume)
        .put("snoozeMinutes",s.snoozeMinutes).put("snoozeRepeats",s.snoozeRepeats).put("snoozeEnabled",s.snoozeEnabled)
        .put("revision",s.revision)
        .put("smartMinutes",s.smartMinutes).put("smartTone",s.smartTone) }
    private fun json(e: RingEvent): JSONObject = JSONObject().put("key",e.key).put("id",e.alarmId)
        .put("occurrence",e.occurrenceMs).put("due",e.dueMs).put("phase",e.phase).put("snooze",e.snoozeCount)
        .put("spec",json(e.spec)).put("kind",e.kind).put("started",e.startedMs).put("zone",e.zone).put("silenced",e.silenced)
        .put("revision",e.revision)
    private fun event(j: JSONObject): RingEvent {
        val persistedSpec=spec(requiredObject(j,"spec"))
        val event=RingEvent(requiredString(j,"key"),requiredLong(j,"id"),requiredLong(j,"occurrence"),requiredLong(j,"due"),
            requiredString(j,"phase"),requiredInt(j,"snooze"),persistedSpec,requiredString(j,"kind"),
            requiredLong(j,"started"),requiredString(j,"zone"),requiredBoolean(j,"silenced"),requiredLong(j,"revision")).checked()
        runCatching { ZoneId.of(event.zone) }.getOrElse { throw ClockDataException("Ungültige Zeitzone",it) }
        return event
    }
}

class AlarmStore(private val context: Context) {
    fun all(): List<AlarmSpec> = synchronized(ClockCore.lock) { cores().map { details(it) } }
    fun find(id: Long): AlarmSpec? = all().firstOrNull { it.id == id }
    internal fun coreAll(): List<AlarmSpec> = synchronized(ClockCore.lock) { cores() }
    internal fun core(id: Long): AlarmSpec? = synchronized(ClockCore.lock) { cores().firstOrNull { it.id == id } }
    fun save(spec: AlarmSpec): AlarmSpec {
        val result = synchronized(ClockCore.lock) {
            val all = cores().toMutableList()
            val p = ClockCore.prefs(context)
            val nextId=ClockCore.nextId(context,all)
            // Deleted IDs cannot be resurrected by an editor holding an obsolete definition.
            require(spec.id == 0L || all.any { it.id == spec.id }) { "Wecker existiert nicht mehr" }
            val saved = AlarmMath.revise(all,spec,nextId)
            val id = saved.id
            val following=maxOf(Math.addExact(id,1),nextId)
            val private = ClockCore.privatePrefs(context) ?: error("Bitte zuerst das Gerät entsperren")
            ClockCore.commit(private.edit().putString("alarm_$id",JSONObject().put("name",saved.name)
                .put("tone",saved.tone).put("smartTone",saved.smartTone).toString()))
            all.removeAll { it.id == id }; all.add(saved.directBootCore())
            write(all, p.edit().putLong("next_id",following)
                .putStringSet("suppressed",ClockCore.suppressed(context).filterNot { it.startsWith("alarm:$id:") }.toSet()))
            AlarmScheduler.cancel(context,id)
            saved
        }
        return result
    }
    fun delete(id: Long) {
        synchronized(ClockCore.lock) {
            write(cores().filterNot { it.id == id })
            ClockCore.privatePrefs(context)?.let { ClockCore.commit(it.edit().remove("alarm_$id")) }
            AlarmScheduler.cancel(context,id)
        }
    }
    internal fun stop(event: RingEvent,snooze: Boolean,explicitDismiss: Boolean = false): RingMath.Transition = synchronized(ClockCore.lock) {
        val before=ClockCore.rings(context)
        val transition=RingMath.stop(before,ClockCore.events(context),event,snooze,System.currentTimeMillis(),explicitDismiss)
        val current=cores().firstOrNull { it.id == event.alarmId }
        val consume=before.size != transition.rings.size && transition.dismissed && AlarmMath.canStopConsume(event,current,explicitDismiss)
        val all=cores().map { if (consume && it.id == event.alarmId && it.revision == event.revision)
            AlarmMath.consumed(it,event.occurrenceMs,ZoneId.of(event.zone)) else it }
        val suppress=consume || (transition.suppressedKey == event.key && AlarmMath.acceptsDelivery(event,current))
        val suppressed=ClockCore.suppressed(context).let { if (suppress) it+event.key else it }
        // A single DE transaction: never clear an active alarm before its snooze is durable.
        write(all,ClockCore.prefs(context).edit().putString("events",ClockCore.encodedEvents(transition.events))
            .putString("rings",ClockCore.encodedEvents(transition.rings)).putStringSet("suppressed",suppressed))
        transition
    }
    internal fun consume(spec: AlarmSpec, occurrence: Long, zone: ZoneId) = synchronized(ClockCore.lock) {
        val all = cores()
        val current = all.firstOrNull { it.id == spec.id } ?: return@synchronized
        if (current.revision != spec.revision) return@synchronized
        write(all.map { if (it.id == spec.id && it.revision == spec.revision) AlarmMath.consumed(it,occurrence,zone) else it })
    }
    internal fun details(core: AlarmSpec): AlarmSpec {
        val p = ClockCore.privatePrefs(context) ?: return core
        return try {
            val raw=p.getString("alarm_${core.id}",null) ?: return core
            val j = JSONObject(raw)
            val name=ClockCore.requiredString(j,"name")
            val tone=ClockCore.requiredString(j,"tone")
            val smartTone=ClockCore.requiredString(j,"smartTone")
            require(name.length <= 100) { "Alarmname ist zu lang" }
            core.copy(name=name,tone=tone,smartTone=smartTone).checked()
        } catch (e: ClockDataException) {
            ClockCore.reportDataError(context,"alarm_${core.id}",e)
            throw e
        } catch (e: Exception) {
            val failure=ClockDataException("Beschädigte Uhrdaten (alarm_${core.id})",e)
            ClockCore.reportDataError(context,"alarm_${core.id}",failure)
            throw failure
        }
    }
    private fun cores(): List<AlarmSpec> = ClockCore.list(context,"alarms") { ClockCore.spec(it).also { require(it.id > 0) } }
    private fun write(specs: List<AlarmSpec>, editor: SharedPreferences.Editor = ClockCore.prefs(context).edit()) {
        ClockCore.commit(editor.putString("alarms",JSONArray().also { a -> specs.forEach { a.put(ClockCore.json(it)) } }.toString()))
    }
}
