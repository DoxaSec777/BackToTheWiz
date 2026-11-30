package de.oxa.touchwiz.clock

import android.content.Context

/** Defaults keep alarms audible in silent/vibrate mode (ICS ClockPackage "Ton im Lautlos-Modus"). */
class AlarmSettings(context: Context) {
    private val app=context.applicationContext
    private val prefs = app.createDeviceProtectedStorageContext()
        .getSharedPreferences("clock_settings",Context.MODE_PRIVATE)
    private fun bad(key: String,error: Throwable): Nothing {
        val failure=if (error is ClockDataException) error else ClockDataException("Beschädigte Uhrdaten ($key)",error)
        ClockCore.reportDataError(app,key,failure)
        throw failure
    }
    private fun bool(key: String,default: Boolean): Boolean {
        if (!prefs.contains(key)) return default
        return try { prefs.getBoolean(key,default) } catch (e: Exception) { bad(key,e) }
    }
    var soundInSilent: Boolean
        get() = bool("soundInSilent",AlarmDefaults.SOUND_IN_SILENT)
        set(value) { ClockCore.commit(prefs.edit().putBoolean("soundInSilent",value)) }
    var vibrateInSilent: Boolean
        get() = bool("vibrateInSilent",AlarmDefaults.VIBRATE_IN_SILENT)
        set(value) { ClockCore.commit(prefs.edit().putBoolean("vibrateInSilent",value)) }
    var volumeAction: String
        get() {
            if (!prefs.contains("volumeAction")) return "silence"
            val value=try { prefs.all["volumeAction"] as? String ?: throw ClassCastException("volumeAction") } catch (e: Exception) { bad("volumeAction",e) }
            if (value !in ACTIONS) bad("volumeAction",IllegalArgumentException("Ungültige Lautstärkeaktion"))
            return value
        }
        set(value) { require(value in ACTIONS); ClockCore.commit(prefs.edit().putString("volumeAction",value)) }
    companion object { private val ACTIONS = setOf("none","snooze","dismiss","silence") }
}
