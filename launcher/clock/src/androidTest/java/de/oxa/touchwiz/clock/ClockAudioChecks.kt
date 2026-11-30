package de.oxa.touchwiz.clock

import android.app.Instrumentation
import android.content.Context
import android.media.AudioManager
import android.os.ParcelFileDescriptor
import android.os.Process
import java.io.File

/** Actual AlarmManager -> receiver -> foreground service -> AudioService tests; emulator only. */
internal object ClockAudioChecks {
    fun run(test:Instrumentation):Int {
        val ctx=test.targetContext
        require(android.os.Build.MODEL=="Android SDK built for x86_64")
        val audio=ctx.getSystemService(AudioManager::class.java)
        val originalMode=audio.ringerMode
        val originalVolume=audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val prefs=ctx.createDeviceProtectedStorageContext().getSharedPreferences("clock_settings",Context.MODE_PRIVATE)
        val saved=prefs.all.toMap()
        val out=File(ctx.getExternalFilesDir(null),"audio-checks").apply { mkdirs() }
        var count=0
        var fixturesOwned=false
        fun check(value:Boolean,message:String) { if(!value)throw AssertionError(message);count++ }
        fun shell(command:String):String=ParcelFileDescriptor.AutoCloseInputStream(test.uiAutomation.executeShellCommand(command)).bufferedReader().use { it.readText() }
        fun waitUntil(message:String,condition:()->Boolean) {
            val deadline=android.os.SystemClock.elapsedRealtime()+12000
            while(android.os.SystemClock.elapsedRealtime()<deadline) { if(condition())return;Thread.sleep(150) }
            throw AssertionError(message)
        }
        fun activePlayers(dump:String)=dump.lineSequence().filter { it.contains("AudioPlaybackConfiguration") && it.contains("u/pid:${Process.myUid()}/") && it.contains("state:started") && it.contains("usage=USAGE_ALARM") }.toList()
        fun cleanupTests() {
            test.runOnMainSync {
                ClockCore.rings(ctx).filter { it.kind=="test" }.forEach { ClockRingService.command(ctx,ClockRingService.DISMISS,it.key) }
                val old=ClockCore.events(ctx)
                AlarmScheduler.replace(ctx,old,old.filterNot { it.kind=="test" })
            }
            waitUntil("test audio stops after dismissal") { activePlayers(shell("dumpsys audio")).isEmpty() }
        }
        try {
            check(ClockCore.rings(ctx).isEmpty(),"no real ringing alarm may be interrupted")
            check(ClockCore.events(ctx).none { it.kind=="test" },"no existing test fixture")
            check(shell("dumpsys audio").contains("zen mode:ZEN_MODE_OFF"),"DND off is an explicit test prerequisite, not bypassed")
            check(originalVolume>0,"alarm system stream has nonzero volume")
            fixturesOwned=true
            check(prefs.edit().remove("soundInSilent").remove("vibrateInSilent").commit(),"fresh defaults fixture")
            check(AlarmSettings(ctx).soundInSilent,"fresh install defaults to audible silent-mode alarms")
            val modes=listOf("NORMAL" to AudioManager.RINGER_MODE_NORMAL,"VIBRATE" to AudioManager.RINGER_MODE_VIBRATE,"SILENT" to AudioManager.RINGER_MODE_SILENT)
            for((name,mode) in modes) {
                shell("cmd audio set-ringer-mode $name")
                waitUntil("ringer mode $name applied") { audio.ringerMode==mode }
                test.runOnMainSync { AlarmScheduler.testAlarm(ctx,2) }
                waitUntil("scheduled alarm reaches ring service in $name") { ClockCore.rings(ctx).any { it.kind=="test" } }
                waitUntil("actual USAGE_ALARM playback starts in $name") { activePlayers(shell("dumpsys audio")).isNotEmpty() }
                val dump=shell("dumpsys audio")
                File(out,"$name.txt").writeText(dump)
                check(activePlayers(dump).any { it.contains("mutedState:none") },"$name player is started and not system-muted")
                check(!audio.isStreamMute(AudioManager.STREAM_ALARM),"$name alarm stream is not muted")
                check(audio.getStreamVolume(AudioManager.STREAM_ALARM)==originalVolume,"$name app did not alter global alarm volume")
                cleanupTests()
                check(ClockCore.rings(ctx).none { it.kind=="test" },"$name temporary ring removed")
                check(ClockCore.events(ctx).none { it.kind=="test" },"$name temporary schedule removed")
            }
            AlarmSettings(ctx).soundInSilent=false
            test.runOnMainSync { AlarmScheduler.testAlarm(ctx,2) }
            waitUntil("explicit suppression fixture delivered") { ClockCore.rings(ctx).any { it.kind=="test" } }
            Thread.sleep(1500)
            val suppressed=shell("dumpsys audio")
            File(out,"SILENT-explicit-off.txt").writeText(suppressed)
            check(activePlayers(suppressed).isEmpty(),"explicit soundInSilent=false remains respected")
            cleanupTests()
        } finally {
            if(fixturesOwned) try {
                cleanupTests()
            } finally {
            val edit=prefs.edit().clear()
            for((key,value) in saved) when(value) {
                is Boolean -> edit.putBoolean(key,value)
                is String -> edit.putString(key,value)
                is Int -> edit.putInt(key,value)
                is Long -> edit.putLong(key,value)
                is Float -> edit.putFloat(key,value)
                is Set<*> -> edit.putStringSet(key,value.map { it as String }.toSet())
                else -> error("unsupported saved preference")
            }
            check(edit.commit(),"original app settings restored")
            shell("cmd audio set-ringer-mode "+when(originalMode) { AudioManager.RINGER_MODE_SILENT->"SILENT";AudioManager.RINGER_MODE_VIBRATE->"VIBRATE";else->"NORMAL" })
            check(audio.ringerMode==originalMode,"original ringer mode restored")
            check(audio.getStreamVolume(AudioManager.STREAM_ALARM)==originalVolume,"original system alarm volume preserved")
            }
        }
        return count
    }
}
