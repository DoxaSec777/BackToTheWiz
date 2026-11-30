package de.oxa.touchwiz.clock

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import java.util.concurrent.atomic.AtomicReference

/** Dependency-free tests. Installed only on the disposable emulator, never on the Pixel. */
class ClockChecks:Instrumentation() {
    private var count=0
    private var audioOnly=false
    private var fallbackOnly=false
    private var timerRearmOnly=false
    private fun check(value:Boolean,message:String) { if(!value)throw AssertionError(message);count++ }
    override fun onCreate(arguments:Bundle?) { audioOnly=arguments?.getString("audio")=="true";fallbackOnly=arguments?.getString("fallback")=="true";timerRearmOnly=arguments?.getString("timer_rearm")=="true";super.onCreate(arguments);start() }
    override fun onStart() {
        val result=Bundle();var activity:Activity?=null
        try {
            val ctx=targetContext
            check(Build.MODEL=="Android SDK built for x86_64","clock instrumentation is emulator-only")
            check(ctx.packageName=="de.oxa.touchwiz.clock","separate package identity")
            if(timerRearmOnly) {
                val cases=TimerRearmAdapterChecks.run(this)
                check(cases==2,"TimerRearmAdapterChecks executed both cases")
                result.putString("stream","TimerRearmAdapterChecks: $cases cases passed\n")
                finish(Activity.RESULT_OK,result)
                return
            }
            if(fallbackOnly) {
                val cases=FallbackAdapterChecks.run(ctx)
                result.putString("stream","FallbackAdapterChecks: $cases cases passed\n")
                finish(Activity.RESULT_OK,result)
                return
            }
            if(audioOnly) {
                activity=startActivitySync(Intent(ctx,ClockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                waitForIdleSync()
                count+=ClockAudioChecks.run(this)
                runOnMainSync { activity?.finish() }
                result.putString("stream","ClockAudioChecks: $count assertions passed\n")
                finish(Activity.RESULT_OK,result)
                return
            }
            check(ctx.checkSelfPermission("android.permission.INTERNET")!=PackageManager.PERMISSION_GRANTED,"clock has no own network permission")
            check(ctx.checkSelfPermission("de.oxa.touchwiz.permission.READ_WEATHER")==PackageManager.PERMISSION_GRANTED,"same-signature weather access granted")
            // Real PendingIntent broadcasts must run off main and before any Activity exists.
            val fallbackCases=FallbackAdapterChecks.run(ctx)
            val keys=mutableListOf("cp_icon","cp_stopwatch_bg","cp_timer_number_bg","cp_noalarm","cp_cradle_bg")
            for(n in 0..9)for(prefix in listOf("cp_number_0","cp_number_mini_0","cp_timer_number_0","cp_dask_cradle_num_0"))keys.add(prefix+n)
            for(key in keys) {
                val id=ctx.resources.getIdentifier(key,"drawable",ctx.packageName)
                check(id!=0,"original graphic $key exists")
                val options=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                BitmapFactory.decodeResource(ctx.resources,id,options)
                check(options.outWidth>0 && options.outHeight>0,"original graphic $key decodes")
            }
            for(key in listOf("clock_alarm","clock_tick","clock_briefing","clock_smart_fairy","clock_smart_birds","clock_smart_mist","clock_smart_forest","clock_smart_serenity","clock_smart_rain")) {
                val id=ctx.resources.getIdentifier(key,"raw",ctx.packageName)
                val player=MediaPlayer.create(ctx,id)
                try { check(player!=null && player.duration>0,"original tone $key prepares") } finally { player?.release() }
            }
            val store=AlarmStore(ctx)
            check(store.all().size<=10,"room for private test fixtures")
            val label="CLOCK_PRIVATE_PROBE_2026"
            val created=store.save(AlarmSpec(enabled=false,name=label))
            try {
                check(created.id>0,"alarm id assigned")
                check(AlarmStore(ctx).find(created.id)?.name==label,"alarm name survives store recreation")
                val de=ctx.createDeviceProtectedStorageContext().dataDir
                val exposed=de.walkTopDown().filter { it.isFile && it.length()<1_000_000 && it.extension in listOf("xml","json") }.any { it.readText().contains(label) }
                check(!exposed,"private alarm labels stay out of device-protected storage")
                check(runCatching { store.save(created.copy(hour=25)) }.isFailure,"invalid hour rejected")
            } finally { store.delete(created.id) }
            val sw=StopwatchController(ctx)
            sw.reset();sw.start();Thread.sleep(60)
            check(sw.elapsed()>0,"stopwatch advances on monotonic clock")
            check(sw.lap(),"running stopwatch records lap")
            sw.pause();val elapsed=sw.elapsed();Thread.sleep(30)
            check(sw.elapsed()==elapsed,"paused stopwatch remains stable")
            check(StopwatchController(ctx).read().laps.size==1,"laps persist across controller recreation")
            sw.reset()
            val timer=TimerController(ctx)
            try {
                timer.start(60000);val before=timer.remaining();Thread.sleep(40)
                val events=org.json.JSONArray(ctx.createDeviceProtectedStorageContext().getSharedPreferences("clock_core",Context.MODE_PRIVATE).getString("events","[]"))
                val timerEvent=(0 until events.length()).map { events.getJSONObject(it) }.first { it.optString("kind")=="timer" }
                check(timerEvent.getJSONObject("spec").getString("tone")=="clock_tick","timer uses original Ticktac tone")
                check(timer.remaining()<before && timer.read().running,"timer counts down")
                timer.pause();val remaining=timer.remaining();Thread.sleep(30)
                check(timer.remaining()==remaining && !timer.read().running,"paused timer remains stable")
                timer.resume();check(timer.read().running,"timer resumes")
            } finally { timer.reset() }
            count += ClockPersistenceChecks.run(ctx)
            val adapterCases=BackendAdapterChecks.run(ctx)
            activity=startActivitySync(Intent(ctx,ClockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val error=AtomicReference<Throwable?>()
            runOnMainSync {
                try {
                    val digits=ClockDigits(activity!!)
                    digits.setMillis(12340)
                    digits.measure(View.MeasureSpec.makeMeasureSpec(720,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(244,View.MeasureSpec.EXACTLY));digits.layout(0,0,720,244)
                    val bitmap=Bitmap.createBitmap(720,244,Bitmap.Config.ARGB_8888);digits.draw(Canvas(bitmap))
                    val pixels=IntArray(720*244);bitmap.getPixels(pixels,0,720,0,0,720,244)
                    check(pixels.count { (it ushr 24)>0 && ((it ushr 16)and 255)>200 && ((it ushr 8)and 255)>200 && (it and 255)>200 }>500,"LCD bitmap digits really render")
                    bitmap.recycle()
                    fun find(v:View,description:String):View? {
                        if(v.contentDescription?.toString()==description)return v
                        if(v is ViewGroup)for(i in 0 until v.childCount)find(v.getChildAt(i),description)?.let { return it }
                        return null
                    }
                    fun missingGraphic(v:View):Boolean =
                        (v is android.widget.TextView && v.text.toString()=="Originalgrafik fehlt") ||
                        (v is ViewGroup && (0 until v.childCount).any { missingGraphic(v.getChildAt(it)) })
                    for(tab in listOf("Alarm","Weltuhr","Stoppuhr","Timer","Tischuhr","Alarm")) {
                        val target=find(activity!!.window.decorView,"Tab $tab")
                        check(target!=null && target.performClick(),"tab $tab constructs without failure")
                        if(tab=="Tischuhr") check(!missingGraphic(activity!!.window.decorView),"S Duos desk clock uses its original cradle_bg instead of missing S3 day/night resources")
                    }
                    check(activity!!.window.decorView.findViewWithTag<View>("clock_header")==null,"original layout has no extra app header")
                    check(activity!!.window.decorView.findViewWithTag<View>("clock_tabs").visibility==View.VISIBLE,"desk detach restores tabs")
                } catch(t:Throwable) { error.set(t) }
            }
            error.get()?.let { throw it }
            runOnMainSync {
                fun selectDesk(v:View):Boolean {
                    if(v.contentDescription?.toString()=="Tab Tischuhr") return v.performClick()
                    return v is ViewGroup && (0 until v.childCount).any { selectDesk(v.getChildAt(it)) }
                }
                check(selectDesk(activity!!.window.decorView),"desk clock attaches for wallpaper check")
            }
            waitForIdleSync();Thread.sleep(400)
            runOnMainSync {
                fun missing(v:View):Boolean = (v is android.widget.TextView && v.text.toString()=="Originalgrafik fehlt") ||
                    (v is ViewGroup && (0 until v.childCount).any { missing(v.getChildAt(it)) })
                try { check(!missing(activity!!.window.decorView),"attached S Duos desk clock resolves an original background") } catch(t:Throwable) { error.set(t) }
            }
            error.get()?.let { throw it }
            runOnMainSync { activity?.finish() }
            result.putString("stream","ClockChecks: $count assertions passed\nBackendAdapterChecks: $adapterCases cases passed\nFallbackAdapterChecks: $fallbackCases cases passed\n")
            finish(Activity.RESULT_OK,result)
        } catch(t:Throwable) {
            activity?.let { runOnMainSync { it.finish() } }
            result.putString("stream","ClockChecks FAILED: ${android.util.Log.getStackTraceString(t)}")
            finish(Activity.RESULT_CANCELED,result)
        }
    }
}
