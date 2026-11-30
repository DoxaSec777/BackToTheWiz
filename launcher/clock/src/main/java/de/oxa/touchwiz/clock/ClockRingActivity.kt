package de.oxa.touchwiz.clock

import android.app.Activity
import android.app.KeyguardManager
import android.content.*
import android.graphics.Color
import android.os.*
import android.text.format.DateFormat
import android.view.*
import android.widget.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Ringing screen of the S III/S Duos ClockPackage (layout alarm_alert.xml / timer_alarm.xml):
 * clockpackage_bg, analog alarm clock, time and name, AlarmSlidingTab circles.
 * Full-screen UI is launched only through the alarm notification's immutable activity PI.
 */
class ClockRingActivity : Activity() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        ClockTheme.sduosOverride(base)?.let { applyOverrideConfiguration(it) }
    }
    private val handler=Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private var selected: String?=null
    private var rendered=""
    private var listening=false
    private val changes=object : BroadcastReceiver() { override fun onReceive(c: Context,i: Intent) { render() } }
    private val tick=object : Runnable { override fun run() { render();handler.postDelayed(this,500) } }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true);setTurnScreenOn(true) }
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { /* Explicit alarm controls, not Back. */ }
        selected=savedInstanceState?.getString("key") ?: intent?.getStringExtra("key")
        root=FrameLayout(this)
        root.setOnApplyWindowInsetsListener { v,insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val safe=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(safe.left,safe.top,safe.right,safe.bottom)
            } else @Suppress("DEPRECATION") v.setPadding(insets.systemWindowInsetLeft,insets.systemWindowInsetTop,insets.systemWindowInsetRight,insets.systemWindowInsetBottom)
            insets
        }
        setContentView(root)
    }
    override fun onStart() {
        super.onStart()
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(changes,IntentFilter(ClockRingService.CHANGED),ClockRingService.INTERNAL_CHANGED_PERMISSION,handler,Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(changes,IntentFilter(ClockRingService.CHANGED),ClockRingService.INTERNAL_CHANGED_PERMISSION,handler)
        listening=true;render();handler.postDelayed(tick,500)
    }
    override fun onStop() {
        handler.removeCallbacks(tick)
        if (listening) { unregisterReceiver(changes);listening=false }
        // Do not retain an unlocked personal label across sleep/keyguard transitions.
        rendered="";root.removeAllViews()
        super.onStop()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) render()
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent);setIntent(intent);selected=intent.getStringExtra("key");rendered="";render() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putString("key",selected);super.onSaveInstanceState(outState) }
    private fun nowText(): String = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a",Locale.GERMANY))
    private fun render() {
        if (isFinishing || !::root.isInitialized) return
        val queue=try { ClockCore.rings(this) } catch (e: RuntimeException) { showDataError(e);return }
        if (queue.isEmpty()) { finish();return }
        val locked=runCatching { getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false }.getOrDefault(true)
        val current=queue.firstOrNull { it.key == selected } ?: queue.first().also { selected=it.key }
        val canSnooze=RingMath.canSnooze(current,System.currentTimeMillis())
        val minute=nowText()
        val timer=current.kind == "timer"
        val timerDuration=if(timer) runCatching { TimerController(this).read().durationMs }.getOrNull() else null
        val displayTime=RingScreenContent.timeText(timer,minute,timerDuration)
        val signature=queue.joinToString { "${it.key}:${it.phase}:${it.snoozeCount}:${it.silenced}" }+"/$selected/$locked/$canSnooze/$displayTime"
        if (rendered == signature) return
        rendered=signature;root.removeAllViews()
        val smart=current.phase == "smart"
        root.background=S3.d(this,if (timer) "cp_alarm_bg" else if (smart) "cp_smart_alarm_bg" else "cp_alarm_bg","cp_tw_background_holo_dark")
        val detail=if (locked) current.spec else runCatching { AlarmStore(this).details(current.spec) }.getOrElse {
            ClockCore.reportDataError(this,"alarm_${current.alarmId}",it)
            current.spec
        }
        val frame=AlertFrame(this,timer)
        frame.clock=if (timer) ImageView(this).apply { setImageDrawable(S3.d(this@ClockRingActivity,"cp_timer"));scaleType=ImageView.ScaleType.FIT_CENTER;contentDescription="Timer" } else S3AnalogClock(this)
        frame.time=ClockTheme.text(this,displayTime,34f,0xFFF5F5F5.toInt()).apply {
            typeface=S3.light(this@ClockRingActivity);gravity=Gravity.CENTER;setShadowLayer(2f,2f,2f,Color.BLACK)
            contentDescription=if(!timer) "Aktuelle Uhrzeit $displayTime" else if(timerDuration!=null && timerDuration>0) "Timerdauer $displayTime" else "Timerdauer nicht verfügbar"
        }
        val name=RingScreenPrivacy.label(current.kind,locked,detail.name)
        frame.name=ClockTheme.text(this,name,24f,0xFFCCCCCC.toInt()).apply { typeface=S3.light(this@ClockRingActivity);gravity=Gravity.CENTER;setSingleLine(true);ellipsize=android.text.TextUtils.TruncateAt.MARQUEE;isSelected=true;setShadowLayer(2f,-1f,-1f,Color.BLACK) }
        if (current.silenced || queue.size > 1) {
            val notes=listOfNotNull(if (current.silenced) "Stummgeschaltet" else null,if (queue.size > 1) "${queue.size} aktive Wecker – tippen zum Wechseln" else null).joinToString(" · ")
            frame.extra=ClockTheme.text(this,notes,16f,0xFFCCCCCC.toInt()).apply {
                gravity=Gravity.CENTER
                if (queue.size > 1) setOnClickListener { val i=queue.indexOfFirst { it.key == selected };selected=queue[(i+1)%queue.size].key;rendered="";render() }
            }
        }
        frame.tab=S3SlidingTab(this).apply {
            snooze=canSnooze;this.smart=smart
            contentDescription=if (canSnooze) "Kreis ziehen: links Beenden, rechts Schlummern" else "Kreis ziehen, um den Wecker zu beenden"
            onTrigger={ kind -> ClockRingService.command(this@ClockRingActivity,if (kind == S3SlidingTab.Kind.SNOOZE) ClockRingService.SNOOZE else ClockRingService.DISMISS,current.key) }
        }
        root.addView(frame,FrameLayout.LayoutParams(-1,-1))
    }
    private fun showDataError(error: RuntimeException) {
        if (rendered == "data-error") return
        android.util.Log.e("S3Clock","Klingelanzeige: beschädigte Weckdaten",error)
        rendered="data-error";root.removeAllViews();root.setBackgroundColor(Color.BLACK)
        val message=ClockTheme.column(this).apply {
            gravity=Gravity.CENTER
            addView(ClockTheme.text(this@ClockRingActivity,"Weckdaten konnten nicht geladen werden.").apply { gravity=Gravity.CENTER })
            addView(ClockTheme.button(this@ClockRingActivity,"Schließen") { finish() })
        }
        root.addView(message,FrameLayout.LayoutParams(-1,-1))
    }
    override fun onKeyDown(keyCode: Int,event: KeyEvent): Boolean {
        if (keyCode in setOf(KeyEvent.KEYCODE_VOLUME_DOWN,KeyEvent.KEYCODE_VOLUME_UP,KeyEvent.KEYCODE_VOLUME_MUTE)) {
            if (event.repeatCount == 0) {
                val queue=runCatching { ClockCore.rings(this) }.getOrElse { return true }
                val target=queue.firstOrNull { it.key == selected } ?: queue.firstOrNull()
                if (target != null) {
                    val command=RingMath.volumeCommand(AlarmSettings(this).volumeAction,RingMath.canSnooze(target,System.currentTimeMillis()))
                    when (command) {
                        "snooze" -> ClockRingService.command(this,ClockRingService.SNOOZE,target.key)
                        "dismiss" -> ClockRingService.command(this,ClockRingService.DISMISS,target.key)
                        "silence" -> ClockRingService.command(this,ClockRingService.SILENCE,target.key)
                    }
                }
            }
            return true // Do not mutate a global audio stream, even for the "none" action.
        }
        return super.onKeyDown(keyCode,event)
    }
    override fun onKeyUp(keyCode: Int,event: KeyEvent): Boolean =
        if (keyCode in setOf(KeyEvent.KEYCODE_VOLUME_DOWN,KeyEvent.KEYCODE_VOLUME_UP,KeyEvent.KEYCODE_VOLUME_MUTE)) true else super.onKeyUp(keyCode,event)
    @Deprecated("Use explicit alarm controls") override fun onBackPressed() { /* Alarm controls remain available. */ }

    /** Places the S Duos 320x533 dp portrait composition proportionally inside the safe area. */
    private class AlertFrame(context: Context,private val timer: Boolean) : ViewGroup(context) {
        var clock: View?=null; set(v) { field=v;v?.let { addView(it) } }
        var time: TextView?=null; set(v) { field=v;v?.let { addView(it) } }
        var name: TextView?=null; set(v) { field=v;v?.let { addView(it) } }
        var extra: TextView?=null; set(v) { field=v;v?.let { addView(it) } }
        var tab: S3SlidingTab?=null; set(v) { field=v;v?.let { addView(it) } }
        private val density=context.resources.displayMetrics.density
        private fun scale(w: Int,h: Int)=S3AlertModel.scale(w/density,h/density)
        private fun exact(v: View,w: Int,h: Int)=v.measure(MeasureSpec.makeMeasureSpec(w,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(h,MeasureSpec.EXACTLY))
        override fun onMeasure(wSpec: Int,hSpec: Int) {
            val w=MeasureSpec.getSize(wSpec);val h=MeasureSpec.getSize(hSpec);val s=scale(w,h);val k=s*density
            clock?.let { exact(it,((if (timer) 156 else 166)*k).toInt(),((if (timer) 267 else 242)*k).toInt()) }
            time?.let { it.textSize=30f*s;exact(it,w,(42*k).toInt()) }
            name?.let { it.textSize=22f*s;exact(it,w,(32*k).toInt()) }
            extra?.let { it.textSize=16f*s;exact(it,w,(32*k).toInt()) }
            tab?.let { it.unit=k;exact(it,w,(180*k).toInt()) }
            setMeasuredDimension(w,h)
        }
        override fun onLayout(changed: Boolean,l: Int,t: Int,r: Int,b: Int) {
            val w=r-l;val h=b-t;val k=scale(w,h)*density
            val top=((h-533*k)/2f).coerceAtLeast(0f)
            clock?.let { val x=(w-it.measuredWidth)/2;val y=(top+(if (timer) 52 else 43)*k).toInt();it.layout(x,y,x+it.measuredWidth,y+it.measuredHeight) }
            time?.let { val y=(top+(if (timer) 286 else 266)*k).toInt();it.layout(0,y,w,y+it.measuredHeight) }
            name?.let { val y=(top+(if (timer) 328 else 333)*k).toInt();it.layout(0,y,w,y+it.measuredHeight) }
            // The S Duos handle is positioned in the lower control band; keep it clear of navigation insets.
            tab?.let { val cy=(top+470*k).toInt();val y=cy-it.measuredHeight/2;it.layout(0,y,w,y+it.measuredHeight) }
            extra?.let { val bottom=(tab?.let { it.top+it.measuredHeight/2-(48*k).toInt() } ?: h);it.layout(0,bottom-it.measuredHeight,w,bottom) }
        }
    }
}
