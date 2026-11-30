package de.oxa.touchwiz.clock

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.*
import android.provider.AlarmClock
import android.provider.Settings
import android.text.InputFilter
import android.text.format.DateFormat
import android.util.Log
import android.view.*
import android.widget.*
import org.json.JSONArray
import java.time.ZoneId
import java.util.Locale

/** Five original ClockPackage areas, backed by the modern alarm service. */
class ClockActivity:Activity() {
    override fun attachBaseContext(base:Context) {
        super.attachBaseContext(base)
        ClockTheme.sduosOverride(base)?.let { applyOverrideConfiguration(it) }
    }
    private lateinit var root:LinearLayout
    private lateinit var body:FrameLayout
    private lateinit var tabs:S3Tabs
    private val prefs by lazy { getSharedPreferences("clock_ui",MODE_PRIVATE) }
    private val alarms by lazy { AlarmStore(this) }
    private val stopwatch by lazy { StopwatchController(this) }
    private val timer by lazy { TimerController(this) }
    private val handler=Handler(Looper.getMainLooper())
    private var selected=0
    private var resumed=false
    private var scheduleFailure:String?=null
    private var scheduleBanner:TextView?=null
    private var digitView:ClockDigits?=null
    private var activeTick=false
    private var desk:DeskClockView?=null
    private var pendingDeskImage:Intent?=null
    private var preview:MediaPlayer?=null
    private var previewFocus:AudioFocusRequest?=null
    private val endPreview=Runnable { stopPreview() }
    private var pendingTone:((String)->Unit)?=null
    private val pendingToneUris=linkedSetOf<String>()
    private val tabNames=arrayOf("Alarm","Weltuhr","Stoppuhr","Timer","Tischuhr")
    private val tabKeys=arrayOf("alarm","worldclock","stopwatch","timer","deskclock")
    private val ticker=object:Runnable {
        override fun run() {
            if(!resumed || !activeTick) return
            ClockUiRecovery.tick({
            if(selected==2) digitView?.setMillis(stopwatch.elapsed())
            if(selected==3) {
                val remaining=timer.remaining()
                digitView?.setMillis(if(remaining>0) ((remaining+999)/1000)*1000 else 0)
                if(remaining<=0) {
                    if(!timer.read().running) { activeTick=false;renderTab();return@tick }
                    handler.postDelayed(this,500);return@tick
                }
            }
            handler.postDelayed(this,if(selected==2)33 else 200)
            },::renderDataError)
        }
    }
    private fun dp(v:Int)=ClockTheme.dp(this,v)
    private fun text(s:String,size:Float=18f,color:Int=Color.WHITE)=ClockTheme.text(this,s,size,color)
    private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
    private fun guarded(block:()->Unit) { try { block() } catch(e:Exception) { AlertDialog.Builder(this).setTitle("Uhr").setMessage(e.message?:"Die Aktion konnte nicht ausgeführt werden.").setPositiveButton("OK",null).show() } }
    private fun savedDeskImages(): List<String> =
        DeskPrefsCodec.decode(getSharedPreferences("desk_clock", MODE_PRIVATE).all).images
    private fun releaseUnusedToneUris(candidates: Collection<String>) {
        if (candidates.isEmpty()) return
        val releasable = UriPermissionModel.releaseFromStores(candidates, ::savedDeskImages) { alarms.all().flatMap { listOf(it.tone, it.smartTone) } }
        for (uri in releasable) runCatching {
            contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    private fun discardPendingToneUris() {
        val pending = pendingToneUris.toList()
        pendingToneUris.clear()
        pendingTone = null
        releaseUnusedToneUris(pending)
    }

    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        @Suppress("DEPRECATION")
        val restoredImage=state?.getParcelable<Intent>("pending_desk_image")
        pendingDeskImage=restoredImage
        state?.getStringArrayList("pending_tone_uris")?.let { releaseUnusedToneUris(it) }
        if(Build.VERSION.SDK_INT>=30) window.setDecorFitsSystemWindows(false)
        window.statusBarColor=Color.BLACK;window.navigationBarColor=Color.BLACK
        root=ClockTheme.column(this).apply { setBackgroundColor(Color.BLACK) }
        root.setOnApplyWindowInsetsListener { v,i ->
            if(Build.VERSION.SDK_INT>=30) {
                val bars=i.getInsets(WindowInsets.Type.systemBars())
                val cut=i.displayCutout
                v.setPadding(maxOf(bars.left,cut?.safeInsetLeft?:0),maxOf(bars.top,if(i.isVisible(WindowInsets.Type.statusBars()))cut?.safeInsetTop?:0 else 0),maxOf(bars.right,cut?.safeInsetRight?:0),bars.bottom)
            } else v.setPadding(i.systemWindowInsetLeft,i.systemWindowInsetTop,i.systemWindowInsetRight,i.systemWindowInsetBottom)
            i
        }
        // Original S III layout: the TouchWiz tab strip sits directly below the status bar.
        tabs=S3Tabs(this,tabNames,tabKeys.map { "cp_clock_tab_$it" }.toTypedArray()) { showTab(it) }.apply { tag="clock_tabs" }
        root.addView(tabs,LinearLayout.LayoutParams(-1,dp(64)))
        scheduleBanner=text("",14f).apply { visibility=View.GONE;setPadding(dp(12),dp(8),dp(12),dp(8)) }
        root.addView(scheduleBanner,LinearLayout.LayoutParams(-1,-2))
        body=FrameLayout(this);root.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        selected=state?.getInt("tab")?:prefs.getInt("tab",0)
        intent?.action?.let { if(it==AlarmClock.ACTION_SHOW_ALARMS)selected=0 else if(it==AlarmClock.ACTION_SHOW_TIMERS)selected=3 }
        // Keep default priority so the search IME receives the first Back before navigation.
        if(Build.VERSION.SDK_INT>=33) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleSystemBack() }
        renderTabs()
    }
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() { handleSystemBack() }
    @Suppress("DEPRECATION")
    private fun handleSystemBack() {
        val world=if(::body.isInitialized) body.getChildAt(0) as? WorldClockView else null
        if(world?.consumeBack()==true) return
        if(Build.VERSION.SDK_INT>=33) finish() else super.onBackPressed()
    }
    override fun onNewIntent(intent:Intent) { super.onNewIntent(intent);setIntent(intent);if(intent.action==AlarmClock.ACTION_SHOW_TIMERS)showTab(3)else if(intent.action==AlarmClock.ACTION_SHOW_ALARMS)showTab(0) }
    override fun onConfigurationChanged(newConfig:Configuration) {
        super.onConfigurationChanged(newConfig)
        // The manifest handles orientation in-place: rebuild the timer's portrait/landscape keypad.
        if(::body.isInitialized && selected==3) renderTab()
    }
    override fun onSaveInstanceState(out:Bundle) { out.putInt("tab",selected);out.putParcelable("pending_desk_image",pendingDeskImage);out.putStringArrayList("pending_tone_uris",ArrayList(pendingToneUris));super.onSaveInstanceState(out) }
    override fun onResume() {
        super.onResume();resumed=true
        ClockUiRecovery.resume(::reschedule,::isDataError,{ scheduleFailure=it?.let { e->"Alarme konnten nicht geplant werden: ${e.message ?: "Bitte Berechtigungen prüfen."}" } },::renderTab,::renderDataError)
    }
    override fun onStop() { resumed=false;activeTick=false;handler.removeCallbacks(ticker);stopPreview();desk=null;digitView=null;body.removeAllViews();super.onStop() }
    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopPreview()
        discardPendingToneUris()
        super.onDestroy()
    }
    private fun showTab(index:Int) { selected=index.coerceIn(0,4);prefs.edit().putInt("tab",selected).apply();renderTabs();renderTab() }
    private fun renderTabs() { tabs.select(selected) }
    private fun renderTab() {
        if(!::body.isInitialized) return
        ClockUiRecovery.tick(::renderTabUnsafe,::renderDataError)
    }
    private fun renderTabUnsafe() {
        handler.removeCallbacks(ticker);activeTick=false;digitView=null;desk=null;body.removeAllViews()
        val view:View=when(selected) {
            1->WorldClockView(this)
            2->stopwatchView()
            3->timerView()
            4->DeskClockView(this).also { desk=it }
            else->alarmView()
        }
        body.addView(view,FrameLayout.LayoutParams(-1,-1))
        scheduleBanner?.visibility=View.GONE
        scheduleFailure?.let { message->scheduleBanner?.apply { text=message;visibility=View.VISIBLE } }
        deliverDeskImage()
        if(resumed && activeTick) handler.post(ticker)
    }
    private fun deliverDeskImage() {
        val data=pendingDeskImage ?: return
        if(!resumed) return // Activity results arrive before onResume after recreation.
        if(selected!=4) { pendingDeskImage=null;toast("Bild bitte in der Tischuhr erneut auswählen.");return }
        val target=desk ?: return
        // Wait until the freshly mounted view is attached; never deliver to a detached old desk.
        body.post {
            if(pendingDeskImage!==data) return@post
            pendingDeskImage=null
            if(resumed && desk===target && target.isAttachedToWindow) {
                try { target.onImageResult(data) }
                catch(e:Exception) { Log.e("S3Clock","Bildauswahl nicht übernommen",e);toast("Bild bitte erneut auswählen.") }
            } else toast("Bild bitte erneut auswählen.")
        }
    }
    private fun isDataError(it:Exception)=it is ClockDataException || it is DeskDataException
    private fun renderDataError(error:Exception) {
        if(pendingDeskImage!=null) { pendingDeskImage=null;toast("Bild bitte nach Behebung des Datenfehlers erneut auswählen.") }
        handler.removeCallbacks(ticker);activeTick=false;digitView=null;desk=null;body.removeAllViews()
        scheduleBanner?.visibility=View.GONE
        val panel=ClockTheme.column(this).apply { gravity=Gravity.CENTER;setPadding(dp(24),dp(24),dp(24),dp(24)) }
        panel.addView(text(if(isDataError(error))"Uhrdaten beschädigt" else "Uhransicht nicht verfügbar",20f,0xFFD7D7D7.toInt()).apply { gravity=Gravity.CENTER })
        panel.addView(text("Die gespeicherten Daten wurden nicht überschrieben. Beheben Sie den Datenfehler und öffnen Sie die Uhr erneut.",15f,0xFFB6CAD6.toInt()).apply { gravity=Gravity.CENTER;textAlignment=View.TEXT_ALIGNMENT_CENTER;setPadding(0,dp(12),0,0) })
        Log.e("S3Clock","Uhransicht wegen beschädigter Daten nicht gerendert",error)
        body.addView(panel,FrameLayout.LayoutParams(-1,-1))
    }
    private fun checkScheduled() { AlarmScheduler.lastError(this)?.let { error(it) } }
    private fun reschedule() { AlarmScheduler.scheduleAll(this);checkScheduled() }
    private fun banner(parent:LinearLayout) {
        AlarmScheduler.lastError(this)?.let { message ->parent.addView(text(message,14f).apply { setPadding(dp(12),dp(8),dp(12),dp(8)) }) }
        val notification=getSystemService(NotificationManager::class.java)
        val exact=Build.VERSION.SDK_INT<31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        val full=Build.VERSION.SDK_INT<34 || notification.canUseFullScreenIntent()
        if(!notification.areNotificationsEnabled() || !exact || !full) {
            parent.addView(ClockTheme.button(this,"Wecker-Berechtigungen prüfen") { permissionsDialog() },LinearLayout.LayoutParams(-1,dp(48)))
        }
    }
    /** layout/alarm_list.xml + alarm_list_item.xml of the S III/S Duos ClockPackage. */
    private fun alarmView():View {
        val outer=ClockTheme.column(this)
        outer.addView(s3SubHeader(this,"Alarm erstellen",56f,"cp_list_icon_create","cp_list_icon_create_pressed",{ editAlarm(null) }) { showMenu(it) })
        val all=alarms.all().let { entries ->if(prefs.getString("sort","time")=="recent") entries.sortedByDescending { it.id } else entries.sortedWith(compareBy<AlarmSpec>{it.hour}.thenBy{it.minute}) }
        if(all.isEmpty()) {
            val empty=FrameLayout(this)
            val centre=ClockTheme.column(this).apply { gravity=Gravity.CENTER_HORIZONTAL }
            centre.addView(ImageView(this).apply { setImageDrawable(S3.d(this@ClockActivity,"cp_noalarm"));scaleType=ImageView.ScaleType.FIT_CENTER;alpha=.45f },LinearLayout.LayoutParams(dp(126),dp(126)))
            centre.addView(S3.title(this,"Keine Alarme",17f,0xFF6E6E6E.toInt()).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(-2,-2).apply { topMargin=dp(10) })
            // alarm_list.xml anchors this group to the tab content origin; body starts below the 56dp create header.
            empty.addView(centre,FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_HORIZONTAL).apply { topMargin=dp(61) })
            val intro=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL;setPadding(dp(15),0,dp(15),dp(24)) }
            intro.addView(ImageView(this).apply { setImageDrawable(S3.d(this@ClockActivity,"cp_noitem_add_alarm")) })
            intro.addView(TextView(this).apply { text="Tippen Sie auf Alarm erstellen, um einen neuen Alarm auf dem Gerät zu erstellen.";textSize=17f;setTextColor(0xFF6E6E6E.toInt());setPadding(dp(10),0,0,0);typeface=ClockTheme.font(this@ClockActivity) },LinearLayout.LayoutParams(0,-2,1f))
            empty.addView(intro,FrameLayout.LayoutParams(-1,-2).apply { topMargin=dp(239) })
            outer.addView(empty,LinearLayout.LayoutParams(-1,0,1f));return outer
        }
        val scroll=ScrollView(this);val list=ClockTheme.column(this);scroll.addView(list)
        val is24=DateFormat.is24HourFormat(this)
        for(alarm in all) {
            val item=FrameLayout(this).apply {
                background=S3.states(this@ClockActivity,null,"cp_fw_tw_list_pressed_holo_dark");isClickable=true
                contentDescription="Alarm "+ClockUiModel.alarmTime(alarm.hour,alarm.minute,true)+" "+alarm.name
                setOnClickListener { editAlarm(alarm) };setOnLongClickListener { deleteAlarm(alarm);true }
            }
            val left=ClockTheme.column(this)
            left.addView(TextView(this).apply { text=alarm.name.ifBlank { "Alarm" };textSize=17f;setTextColor(0xFFB6CAD6.toInt());setSingleLine(true);ellipsize=android.text.TextUtils.TruncateAt.END;setPadding(dp(16),0,0,0);typeface=ClockTheme.font(this@ClockActivity);setShadowLayer(.5f,1f,1f,0xD9000000.toInt()) },LinearLayout.LayoutParams(-1,dp(20)).apply { topMargin=dp(4);rightMargin=dp(64) })
            val time=LinearLayout(this).apply { gravity=Gravity.BOTTOM;setPadding(dp(16),0,0,0) }
            val shown=if(is24) String.format(Locale.ROOT,"%02d:%02d",alarm.hour,alarm.minute) else ClockUiModel.alarmTime(alarm.hour,alarm.minute,false)
            time.addView(S3.title(this,shown,36f,0xFFD7D7D7.toInt()).apply { typeface=S3.light(this@ClockActivity);alpha=if(alarm.enabled)1f else .5f })
            if(!is24) time.addView(S3.title(this,if(alarm.hour<12)"AM" else "PM",17f,0xFFD7D7D7.toInt()).apply { setPadding(dp(4),0,0,dp(3)) })
            left.addView(time,LinearLayout.LayoutParams(-1,dp(40)))
            left.addView(s3DayLetters(this,alarm.days).apply { setPadding(dp(16),0,0,0) },LinearLayout.LayoutParams(-2,dp(19)))
            item.addView(left,FrameLayout.LayoutParams(-1,-1).apply { rightMargin=dp(64) })
            item.addView(View(this).apply { background=S3.d(this@ClockActivity,"cp_fw_tw_divider_vertical_dark") },FrameLayout.LayoutParams(dp(1),dp(28),Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin=dp(63) })
            item.addView(ImageView(this).apply {
                setImageDrawable(S3.d(this@ClockActivity,if(alarm.enabled)"cp_worldclock_icon_on" else "cp_worldclock_icon_off","cp_alarm_icon_on","cp_alarm_icon_off"));scaleType=ImageView.ScaleType.CENTER_INSIDE
                contentDescription=if(alarm.enabled)"Alarm ausschalten" else "Alarm einschalten";isClickable=true
                setOnClickListener { guarded { if(!alarm.enabled && !canSchedule())return@guarded;alarms.save(alarm.copy(enabled=!alarm.enabled));if(alarm.enabled)AlarmScheduler.cancel(this@ClockActivity,alarm.id);reschedule();renderTab() } }
            },FrameLayout.LayoutParams(dp(53),-1,Gravity.END))
            list.addView(item,LinearLayout.LayoutParams(-1,dp(92)))
            list.addView(View(this).apply { setBackgroundColor(0xFF464646.toInt()) },LinearLayout.LayoutParams(-1,dp(1)))
        }
        outer.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        return outer
    }
    private fun deleteAlarm(alarm:AlarmSpec) {
        AlertDialog.Builder(this).setTitle("Alarm löschen?").setMessage(alarm.name.ifBlank { ClockUiModel.alarmTime(alarm.hour,alarm.minute,true) })
            .setNegativeButton("Abbrechen",null).setPositiveButton("Löschen") { _,_->guarded { AlarmScheduler.cancel(this,alarm.id);alarms.delete(alarm.id);releaseUnusedToneUris(listOf(alarm.tone));reschedule();renderTab() } }.show()
    }
    private fun canSchedule():Boolean {
        if(Build.VERSION.SDK_INT>=31 && !getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) { permissionsDialog();return false }
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),701);toast("Danach bitte erneut speichern oder starten.");return false }
        if(!getSystemService(NotificationManager::class.java).areNotificationsEnabled()) { permissionsDialog();return false }
        return true
    }
    /** Apply the direct S Duos framework arrow/digit treatment to this editor instance only. */
    private fun styleSduosTimePicker(view:S3NumberPicker) {
        for(i in 0 until view.childCount) when(val child=view.getChildAt(i)) {
            is TextView -> {
                child.textSize=35f;child.setTextColor(0xFFD5D5D5.toInt());child.typeface=ClockTheme.font(this)
                child.setShadowLayer(0f,0f,0f,0);child.layoutParams=LinearLayout.LayoutParams(-1,dp(74))
            }
            is ImageView -> {
                val up=i==0
                child.setImageDrawable(S3.states(this,if(up)"cp_fw_tw_numberpicker_up_normal_holo_dark" else "cp_fw_tw_numberpicker_down_normal_holo_dark",if(up)"cp_fw_tw_numberpicker_up_pressed_holo_dark" else "cp_fw_tw_numberpicker_down_pressed_holo_dark"))
                child.scaleType=ImageView.ScaleType.CENTER_INSIDE
                child.layoutParams=LinearLayout.LayoutParams(dp(87),dp(44))
            }
        }
    }
    /** layout-sw320dp-hdpi-v13/alarm_detail.xml and the direct c61 S Duos reference. */
    private fun editAlarm(existing:AlarmSpec?) {
        var original=existing?:AlarmSpec()
        val dialog=Dialog(this,android.R.style.Theme_Holo_NoActionBar_Fullscreen)
        val panel=ClockTheme.column(this).apply { setBackgroundColor(Color.BLACK) }
        val is24=DateFormat.is24HourFormat(this)
        var days=original.days
        var kind=original.kind
        var tone=original.tone
        var snoozeMinute=original.snoozeMinutes
        var repeats=original.snoozeRepeats.takeIf{it>0}?:3
        var smartMinutes=original.smartMinutes.takeIf{it>0}?:5
        var smartTone=original.smartTone
        val kinds=arrayOf("Melodie","Vibration","Vibration und Melodie","Informationen")
        val kindValues=arrayOf("sound","vibrate","both","briefing")
        val smartKeys=arrayOf("clock_smart_fairy","clock_smart_birds","clock_smart_mist","clock_smart_forest","clock_smart_serenity","clock_smart_rain")
        val smartLabels=arrayOf("Fairy fountain","Birdsong by the lake","Sparkling mist","The secret forest","Gelassenheit","Gentle spring rain")
        lateinit var save:()->Unit
        // Header: original up + launcher clock icon, Abbrechen | Speichern; no editor title.
        val header=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL;background=S3.d(this@ClockActivity,"cp_tw_header_background_dark_h","cp_dark_header");setPadding(dp(8),0,0,0) }
        val up=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL;contentDescription="Zurück";isClickable=true;setOnClickListener { dialog.dismiss() } }
        val upDrawable=S3.d(this,"cp_fw_tw_ic_ab_back_holo_dark") ?: dialog.context.obtainStyledAttributes(intArrayOf(android.R.attr.homeAsUpIndicator)).let { a->val image=a.getDrawable(0);a.recycle();image }
        up.addView(ImageView(this).apply { setImageDrawable(upDrawable);scaleType=ImageView.ScaleType.CENTER_INSIDE },LinearLayout.LayoutParams(dp(16),dp(32)))
        up.addView(ImageView(this).apply { setImageDrawable(S3.d(this@ClockActivity,"cp_icon"));scaleType=ImageView.ScaleType.CENTER_INSIDE },LinearLayout.LayoutParams(dp(32),dp(32)))
        header.addView(up,LinearLayout.LayoutParams(0,-1,1f))
        fun headerButton(label:String,action:()->Unit)=TextView(this).apply { text=label;textSize=20f;setTextColor(0xFFE3E3E3.toInt());gravity=Gravity.CENTER;setPadding(dp(14),0,dp(14),0);typeface=ClockTheme.font(this@ClockActivity);background=S3.states(this@ClockActivity,null,"cp_fw_tw_list_pressed_holo_dark");isClickable=true;setOnClickListener { action() } }
        header.addView(View(this).apply { background=S3.d(this@ClockActivity,"cp_fw_tw_divider_vertical_dark") },LinearLayout.LayoutParams(dp(1),dp(28)))
        header.addView(headerButton("Abbrechen") { dialog.dismiss() },LinearLayout.LayoutParams(-2,-1))
        header.addView(View(this).apply { background=S3.d(this@ClockActivity,"cp_fw_tw_divider_vertical_dark") },LinearLayout.LayoutParams(dp(1),dp(28)))
        header.addView(headerButton("Speichern") { save() },LinearLayout.LayoutParams(-2,-1))
        panel.addView(header,LinearLayout.LayoutParams(-1,dp(48)))
        val scroll=ScrollView(this);val form=ClockTheme.column(this);scroll.addView(form)
        form.addView(S3.separator(this))
        val now=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL;setPadding(dp(16),dp(8),0,dp(6)) }
        now.addView(ImageView(this).apply { setImageDrawable(S3.d(this@ClockActivity,"cp_worldclock_icon_time")) },LinearLayout.LayoutParams(dp(25),dp(25)))
        now.addView(S3.title(this,DateFormat.getTimeFormat(this).format(java.util.Date()),18.67f,0xFFC8C8C8.toInt()).apply { setPadding(dp(6),0,0,0) })
        form.addView(now)
        // Modern stock TimePicker is a scrolling wheel; the original S Duos has explicit arrows.
        val picker=LinearLayout(this).apply { gravity=Gravity.CENTER;contentDescription="Alarmzeit";setPadding(0,dp(10),0,dp(10)) }
        var isPm=original.hour>=12
        val hourPicker=S3NumberPicker(this,if(is24)0 else 1,if(is24)23 else 12,"Stunden").apply { value=ClockEditorTime.displayHour(original.hour,is24) }
        val minutePicker=S3NumberPicker(this,0,59,"Minuten").apply { value=original.minute }
        styleSduosTimePicker(hourPicker);styleSduosTimePicker(minutePicker)
        val period=S3.title(this,if(isPm)"PM" else "AM",17f).apply { gravity=Gravity.CENTER;isClickable=true;setPadding(dp(4),0,dp(4),0) }
        period.visibility=if(is24)View.GONE else View.VISIBLE
        fun updatePeriod() { period.text=if(isPm)"PM" else "AM";period.contentDescription="${period.text}, zum Wechseln tippen" }
        period.setOnClickListener { isPm=!isPm;updatePeriod() }
        var previousHour=hourPicker.value
        hourPicker.onChange={ next->if(ClockEditorTime.changesPeriod(previousHour,next,is24)) { isPm=!isPm;updatePeriod() };previousHour=next }
        updatePeriod()
        picker.addView(hourPicker,LinearLayout.LayoutParams(dp(87),dp(162)).apply { rightMargin=S3.dp(this@ClockActivity,2.5f) })
        picker.addView(S3.title(this,":",35f,0xFFAAB0B3.toInt()).apply { gravity=Gravity.CENTER;setPadding(0,0,0,dp(5)) },LinearLayout.LayoutParams(-2,dp(162)))
        picker.addView(minutePicker,LinearLayout.LayoutParams(dp(87),dp(162)).apply { leftMargin=S3.dp(this@ClockActivity,2.5f) })
        picker.addView(period,LinearLayout.LayoutParams(-2,dp(162)))
        form.addView(picker,LinearLayout.LayoutParams(-1,-2))
        form.addView(S3.separator(this))
        val weekly=TwCheck(this)
        val dayRow=LinearLayout(this).apply { setPadding(dp(12),0,dp(12),0) }
        val order=intArrayOf(0,1,2,3,4,5,6);val labels=arrayOf("M","D","M","D","F","S","S")
        lateinit var weekLabel:TextView
        lateinit var weekRow:LinearLayout
        fun updateWeeklyState() {
            val enabled=days!=0
            weekly.isEnabled=enabled
            if(!enabled) weekly.checked=false
            // style_txt_color3's unpressed selector wins before its disabled fallback.
            weekLabel.setTextColor(0xFF6B6B6B.toInt())
            weekRow.isEnabled=enabled
        }
        for(i in order.indices) {
            val bit=1 shl order[i]
            val day=TextView(this).apply {
                text=labels[i];textSize=21f;gravity=Gravity.CENTER;typeface=ClockTheme.font(this@ClockActivity);isClickable=true
                fun style() { val on=days and bit!=0;background=S3.states(this@ClockActivity,if(on)"cp_btn_select" else "cp_btn_normal","cp_btn_press");setTextColor(if(on)Color.WHITE else if(i==6)0xFFE25151.toInt() else 0xFFB6CEE0.toInt());contentDescription="${arrayOf("Montag","Dienstag","Mittwoch","Donnerstag","Freitag","Samstag","Sonntag")[i]} ${if(on)"ausgewählt" else "nicht ausgewählt"}" }
                style();setOnClickListener { val before=days;days=days xor bit;if(days==0)weekly.checked=false else if(before==0)weekly.checked=true;updateWeeklyState();style() }
            }
            dayRow.addView(day,LinearLayout.LayoutParams(0,dp(29),1f).apply { setMargins(dp(4),0,dp(4),0) })
        }
        weekRow=S3.listRow(this).apply { minimumHeight=0;setPadding(dp(16),0,dp(10),0) }
        weekLabel=S3.title(this,"Wöchentliche Wiederholung",17f,0xFF6B6B6B.toInt()).apply { setSingleLine(false);maxLines=2 }
        weekRow.addView(weekLabel,LinearLayout.LayoutParams(0,-2,1f))
        weekly.checked=original.weekly && days!=0
        weekly.isEnabled=days!=0
        weekRow.addView(weekly,LinearLayout.LayoutParams(dp(44),dp(44)))
        weekRow.setOnClickListener { if(days!=0) weekly.performClick() }
        updateWeeklyState()
        val repeatBlock=ClockTheme.column(this)
        repeatBlock.addView(S3.title(this,"Alarm wiederholen",22f,0xFFC8C8C8.toInt()).apply { setPadding(dp(16),dp(6),0,0) },LinearLayout.LayoutParams(-1,dp(32)))
        repeatBlock.addView(dayRow,LinearLayout.LayoutParams(-1,dp(44)))
        repeatBlock.addView(weekRow,LinearLayout.LayoutParams(-1,dp(47)))
        form.addView(repeatBlock,LinearLayout.LayoutParams(-1,dp(123)))
        form.addView(S3.separator(this))
        val (typeRow,typeValue)=S3.valueRow(this,"Alarmtyp",kinds[kindValues.indexOf(kind).coerceAtLeast(0)])
        form.addView(typeRow);form.addView(S3.separator(this))
        val (briefRow,_)=S3.valueRow(this,"Briefing-Inhalt","Briefing-Inhalt festlegen")
        briefRow.setOnClickListener { briefingSettings() };briefRow.visibility=if(kind=="briefing")View.VISIBLE else View.GONE
        form.addView(briefRow)
        typeRow.setOnClickListener { sduosChoiceDialog("Alarmtyp",kinds,kindValues.indexOf(kind)) { w->kind=kindValues[w];typeValue.text=kinds[w];briefRow.visibility=if(kind=="briefing")View.VISIBLE else View.GONE } }
        form.addView(S3.separator(this))
        val volume=SeekBar(this).apply {
            max=7;progress=original.volume.coerceIn(0,7);contentDescription="Alarmlautstärke"
            S3.d(this@ClockActivity,"cp_fw_tw_scrubber_control_holo")?.let { thumb=it }
            val track=S3.d(this@ClockActivity,"cp_fw_tw_progress_bg_holo_dark");val fill=S3.d(this@ClockActivity,"cp_fw_tw_progress_primary_holo_dark")
            if(track!=null && fill!=null) progressDrawable=android.graphics.drawable.LayerDrawable(arrayOf(track,android.graphics.drawable.ClipDrawable(fill,Gravity.START,android.graphics.drawable.ClipDrawable.HORIZONTAL))).apply { setId(0,android.R.id.background);setId(1,android.R.id.progress) }
        }
        val volumeIcon=ImageView(this).apply {
            val active=S3.d(this@ClockActivity,"cp_fw_tw_ic_audio_vol_holo_dark")
            val dim=S3.d(this@ClockActivity,"cp_fw_tw_ic_audio_vol_holo_dark_dim")
            setImageDrawable(android.graphics.drawable.StateListDrawable().apply {
                dim?.let { addState(intArrayOf(-android.R.attr.state_enabled),it) }
                active?.let { addState(intArrayOf(),it) }
            })
            isEnabled=volume.isEnabled;scaleType=ImageView.ScaleType.CENTER_INSIDE
        }
        val volumeRow=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL;setPadding(dp(16),dp(8),dp(8),dp(8)) }
        volumeRow.addView(volumeIcon,LinearLayout.LayoutParams(dp(25),dp(25)))
        volumeRow.addView(volume,LinearLayout.LayoutParams(0,-2,1f));form.addView(volumeRow);form.addView(S3.separator(this))
        val (toneRow,toneValue)=S3.valueRow(this,"Alarmton",toneLabel(tone))
        toneRow.setOnClickListener { chooseTone(tone) { value->tone=value;toneValue.text=toneLabel(value) } }
        form.addView(toneRow)
        form.addView(S3.section(this,"Weitere Einstellungen"))
        fun switchRow(label:String,value:String,on:Boolean,open:()->Unit):Triple<LinearLayout,TextView,TwSwitch> {
            val row=S3.listRow(this)
            val texts=ClockTheme.column(this)
            texts.addView(S3.title(this,label,22f,0xFFC8C8C8.toInt()))
            val sub=S3.title(this,value,14f,0xFF6B6B6B.toInt()).apply { setPadding(0,dp(4),0,0);setSingleLine(false);maxLines=2 }
            texts.addView(sub)
            texts.isClickable=true;texts.setOnClickListener { open() }
            row.addView(texts,LinearLayout.LayoutParams(0,-2,1f))
            row.addView(View(this).apply { background=S3.d(this@ClockActivity,"cp_fw_tw_divider_vertical_dark") },LinearLayout.LayoutParams(dp(1),dp(28)).apply { rightMargin=dp(12) })
            val sw=TwSwitch(this).apply { checked=on;contentDescription=label };row.addView(sw)
            return Triple(row,sub,sw)
        }
        fun snoozeText()=ClockUiModel.snoozeLabel(snoozeMinute,repeats)
        fun smartText()="$smartMinutes Minuten, ${smartLabels[smartKeys.indexOf(smartTone).coerceAtLeast(0)]}"
        lateinit var snoozeSub:TextView;lateinit var smartSub:TextView
        val (snoozeRow,s1,snoozeSwitch)=switchRow("Erinnern",snoozeText(),original.snoozeEnabled) {
            val values=intArrayOf(3,5,10,15,30);val counts=intArrayOf(1,2,3,5,10)
            var selectedMinute=snoozeMinute;var selectedRepeats=repeats
            val page=ClockTheme.column(this)
            page.addView(sduosSection("Dauer"))
            val durationChecks=ArrayList<TwCheck>()
            values.forEach { value ->
                val option=sduosRadioRow("$value Minuten",value==selectedMinute) {
                    selectedMinute=value;durationChecks.forEach { it.checked=false };durationChecks.first { it.contentDescription?.toString()?.startsWith("$value Minuten")==true }.checked=true
                }
                durationChecks += option.second;page.addView(option.first,LinearLayout.LayoutParams(-1,dp(56)));page.addView(S3.separator(this))
            }
            page.addView(sduosSection("Wiederholen"))
            val repeatChecks=ArrayList<TwCheck>()
            counts.forEach { value ->
                val option=sduosRadioRow("$value Mal",value==selectedRepeats) {
                    selectedRepeats=value;repeatChecks.forEach { it.checked=false };repeatChecks.first { it.contentDescription?.toString()?.startsWith("$value Mal")==true }.checked=true
                }
                repeatChecks += option.second;page.addView(option.first,LinearLayout.LayoutParams(-1,dp(56)));page.addView(S3.separator(this))
            }
            showEditorSubpage(page) { snoozeMinute=selectedMinute;repeats=selectedRepeats;snoozeSub.text=snoozeText() }
        }
        snoozeSub=s1;form.addView(snoozeRow);form.addView(S3.separator(this))
        val (smartRow,s2,smartSwitch)=switchRow("Intelligenter Alarm",smartText(),original.smartMinutes>0) {
            fun openSmartPage() {
                val values=ClockUiModel.sduosSmartMinutes();var selectedMinutes=smartMinutes;var selectedTone=smartTone
                val page=ClockTheme.column(this);page.addView(sduosSection("Dauer"))
                val durationChecks=ArrayList<TwCheck>()
                values.forEach { value ->
                    val option=sduosRadioRow(if(value==1)"1 Minute" else "$value Minuten",value==selectedMinutes) {
                        selectedMinutes=value;durationChecks.forEach { it.checked=false };durationChecks.first { it.contentDescription?.toString()?.startsWith(if(value==1)"1 Minute" else "$value Minuten")==true }.checked=true
                    }
                    durationChecks += option.second;page.addView(option.first,LinearLayout.LayoutParams(-1,dp(56)));page.addView(S3.separator(this))
                }
                page.addView(sduosSection("Ton"))
                val toneChecks=ArrayList<TwCheck>()
                smartLabels.forEachIndexed { index,label ->
                    val option=sduosRadioRow(label,smartKeys[index]==selectedTone) {
                        selectedTone=smartKeys[index];toneChecks.forEach { it.checked=false };toneChecks[index].checked=true;guarded { previewTone(selectedTone) }
                    }
                    toneChecks += option.second;page.addView(option.first,LinearLayout.LayoutParams(-1,dp(56)));page.addView(S3.separator(this))
                }
                showEditorSubpage(page) { smartMinutes=selectedMinutes;smartTone=selectedTone;smartSub.text=smartText();stopPreview() }
            }
            val notice=getSharedPreferences("clock_ui",MODE_PRIVATE)
            if(notice.getBoolean("smart_alarm_notice_dismissed",false)) {
                openSmartPage()
            } else {
                val never=CheckBox(this).apply { text="Nicht erneut anzeigen";setTextColor(0xFFE7E7E7.toInt());textSize=18f }
                AlertDialog.Builder(this).setTitle("Intelligenter Alarm")
                    .setMessage("Wenn Sie den intelligenten Alarm einstellen, beginnt der Alarmton ganz leise ein paar Minuten früher und nimmt langsam an Lautstärke zu.")
                    .setView(never).setNegativeButton("Abbrechen",null).setPositiveButton("OK") { _,_->
                        if(never.isChecked)notice.edit().putBoolean("smart_alarm_notice_dismissed",true).apply()
                        openSmartPage()
                    }.show()
            }
        }
        smartSub=s2;form.addView(smartRow);form.addView(S3.separator(this))
        val nameRow=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL;setPadding(dp(16),dp(6),dp(12),dp(6)) }
        nameRow.addView(S3.title(this,"Name",17f))
        val name=EditText(this).apply { setText(original.name);filters=arrayOf(InputFilter.LengthFilter(100));setTextColor(Color.WHITE);setSingleLine(true);contentDescription="Alarmname";background=S3.d(this@ClockActivity,"cp_fw_tw_textfield_default_holo_dark") }
        nameRow.addView(name,LinearLayout.LayoutParams(0,-2,1f).apply { leftMargin=dp(13) })
        form.addView(nameRow);form.addView(View(this),LinearLayout.LayoutParams(-1,dp(7)));form.addView(S3.separator(this))
        panel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        save={ guarded {
            if((existing==null || original.enabled) && !canSchedule())return@guarded
            val previousTone=original.tone
            val saved = try {
                alarms.save(original.copy(hour=ClockEditorTime.hour24(hourPicker.value,is24,isPm),minute=minutePicker.value,days=days,weekly=weekly.checked && days!=0,name=name.text.toString().trim(),kind=kind,tone=tone,volume=volume.progress,snoozeMinutes=snoozeMinute,snoozeRepeats=if(snoozeSwitch.checked)repeats else 0,snoozeEnabled=snoozeSwitch.checked,smartMinutes=if(smartSwitch.checked)smartMinutes else 0,smartTone=smartTone))
            } catch (e: Exception) {
                tone=previousTone
                toneValue.text=toneLabel(previousTone)
                val pending=pendingToneUris.toList()
                pendingToneUris.clear();pendingTone=null
                releaseUnusedToneUris(pending)
                throw e
            }
            original=saved
            releaseUnusedToneUris(listOf(previousTone))
            val orphanPending=pendingToneUris.filter { it != original.tone }
            pendingToneUris.clear();pendingTone=null
            releaseUnusedToneUris(orphanPending)
            reschedule();dialog.dismiss();renderTab()
            val due=AlarmMath.next(original,System.currentTimeMillis(),ZoneId.systemDefault())
            if(original.enabled && due!=null) { val m=(due-System.currentTimeMillis())/60000;toast("Alarm in ${m/60} Stunden und ${m%60} Minuten eingestellt.") }
        } }
        panel.setOnApplyWindowInsetsListener { v,i ->
            if(Build.VERSION.SDK_INT>=30) { val b=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime());v.setPadding(b.left,b.top,b.right,b.bottom) }
            else @Suppress("DEPRECATION") v.setPadding(i.systemWindowInsetLeft,i.systemWindowInsetTop,i.systemWindowInsetRight,i.systemWindowInsetBottom)
            i
        }
        dialog.setContentView(panel);dialog.setOnDismissListener { stopPreview();discardPendingToneUris() };dialog.show();dialog.window?.setLayout(-1,-1)
        dialog.window?.let { w-> if(Build.VERSION.SDK_INT>=30) w.setDecorFitsSystemWindows(false);w.statusBarColor=Color.BLACK;w.navigationBarColor=Color.BLACK }
    }
    private fun sduosDialogRows(title:String,labels:Array<String>,selected:Int?=null,onSelected:(Int)->Unit) {
        val choice=Dialog(this,android.R.style.Theme_Holo_Dialog_NoActionBar)
        val panel=ClockTheme.column(this).apply { setBackgroundColor(0xFF1E3341.toInt()) }
        val header=TextView(this).apply {
            text=title;textSize=24f;setTextColor(0xFFE7E7E7.toInt());gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(26),0,dp(16),0);typeface=ClockTheme.font(this@ClockActivity)
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0xFF587B94.toInt(),0xFF35536A.toInt()))
        }
        panel.addView(header,LinearLayout.LayoutParams(-1,dp(56)))
        val list=ClockTheme.column(this)
        labels.forEachIndexed { index,label ->
            val row=FrameLayout(this).apply {
                isClickable=true;isFocusable=true;contentDescription=label
                background=S3.states(this@ClockActivity,null,"cp_fw_tw_list_pressed_holo_dark")
            }
            row.addView(TextView(this).apply {
                text=label;textSize=22f;setTextColor(0xFFE1E1E1.toInt());gravity=Gravity.CENTER_VERTICAL
                setPadding(dp(26),0,dp(if(selected==null)16 else 60),0);typeface=ClockTheme.font(this@ClockActivity);includeFontPadding=false
            },FrameLayout.LayoutParams(-1,-1))
            if(selected!=null) {
                val radio=TwCheck(this).apply { checked=index==selected;isClickable=false;isFocusable=false;contentDescription="$label ${if(index==selected)"ausgewählt" else "nicht ausgewählt"}" }
                row.addView(radio,FrameLayout.LayoutParams(dp(56),dp(56),Gravity.END))
            }
            row.setOnClickListener { choice.dismiss();onSelected(index) }
            list.addView(row,LinearLayout.LayoutParams(-1,dp(56)))
            if(index<label.lastIndex) list.addView(S3.separator(this))
        }
        val scroll=ScrollView(this).apply { isFillViewport=true;addView(list) }
        panel.addView(scroll,LinearLayout.LayoutParams(-1,-2))
        choice.setContentView(panel)
        choice.setOnDismissListener { stopPreview() }
        choice.setOnShowListener {
            choice.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            choice.window?.setLayout((resources.displayMetrics.widthPixels-dp(30)).coerceAtLeast(dp(280)).coerceAtMost(dp(450)),-2)
        }
        choice.show()
        choice.window?.setLayout((resources.displayMetrics.widthPixels-dp(30)).coerceAtLeast(dp(280)).coerceAtMost(dp(450)),-2)
    }
    private fun sduosChoiceDialog(title:String,labels:Array<String>,selected:Int,onSelected:(Int)->Unit) =
        sduosDialogRows(title,labels,selected,onSelected)
    private fun sduosListDialog(title:String,labels:Array<String>,onSelected:(Int)->Unit) =
        sduosDialogRows(title,labels,null,onSelected)
    private fun sduosSection(text:String)=TextView(this).apply {
        this.text=text;textSize=18f;setTextColor(0xFFE1E1E1.toInt());gravity=Gravity.CENTER_VERTICAL
        setPadding(dp(16),0,dp(16),0);typeface=android.graphics.Typeface.create(ClockTheme.font(this@ClockActivity),android.graphics.Typeface.BOLD)
        background=S3.d(this@ClockActivity,"cp_fw_tw_list_section_divider_holo_dark","cp_sub_header_bg")
    }.also { it.layoutParams=LinearLayout.LayoutParams(-1,dp(32)) }
    private fun sduosRadioRow(label:String,selected:Boolean,onClick:()->Unit):Pair<FrameLayout,TwCheck> {
        val row=FrameLayout(this).apply { isClickable=true;isFocusable=true;background=S3.states(this@ClockActivity,null,"cp_fw_tw_list_pressed_holo_dark");contentDescription=label }
        row.addView(TextView(this).apply { text=label;textSize=22f;setTextColor(0xFFD0D0D0.toInt());gravity=Gravity.CENTER_VERTICAL;setPadding(dp(26),0,dp(60),0);typeface=ClockTheme.font(this@ClockActivity);includeFontPadding=false },FrameLayout.LayoutParams(-1,-1))
        val check=TwCheck(this).apply { checked=selected;isClickable=false;isFocusable=false;contentDescription="$label ${if(selected)"ausgewählt" else "nicht ausgewählt"}" }
        row.addView(check,FrameLayout.LayoutParams(dp(56),dp(56),Gravity.END))
        row.setOnClickListener { onClick() }
        return row to check
    }
    private fun showEditorSubpage(content:View,onSave:()->Unit) {
        val sub=Dialog(this,android.R.style.Theme_Holo_NoActionBar_Fullscreen)
        val panel=ClockTheme.column(this).apply { setBackgroundColor(Color.BLACK) }
        val header=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL;background=S3.d(this@ClockActivity,"cp_tw_header_background_dark_h","cp_dark_header");setPadding(dp(8),0,0,0) }
        val up=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL;contentDescription="Zurück";isClickable=true;setOnClickListener { sub.dismiss() } }
        val upDrawable=S3.d(this,"cp_fw_tw_ic_ab_back_holo_dark") ?: sub.context.obtainStyledAttributes(intArrayOf(android.R.attr.homeAsUpIndicator)).let { a->val image=a.getDrawable(0);a.recycle();image }
        up.addView(ImageView(this).apply { setImageDrawable(upDrawable);scaleType=ImageView.ScaleType.CENTER_INSIDE },LinearLayout.LayoutParams(dp(16),dp(32)))
        up.addView(ImageView(this).apply { setImageDrawable(S3.d(this@ClockActivity,"cp_icon"));scaleType=ImageView.ScaleType.CENTER_INSIDE },LinearLayout.LayoutParams(dp(32),dp(32)))
        header.addView(up,LinearLayout.LayoutParams(0,-1,1f))
        fun action(label:String,block:()->Unit)=TextView(this).apply { text=label;textSize=20f;setTextColor(0xFFE3E3E3.toInt());gravity=Gravity.CENTER;setPadding(dp(14),0,dp(14),0);typeface=ClockTheme.font(this@ClockActivity);background=S3.states(this@ClockActivity,null,"cp_fw_tw_list_pressed_holo_dark");isClickable=true;setOnClickListener { block() } }
        header.addView(View(this).apply { background=S3.d(this@ClockActivity,"cp_fw_tw_divider_vertical_dark") },LinearLayout.LayoutParams(dp(1),dp(28)))
        header.addView(action("Abbrechen") { sub.dismiss() },LinearLayout.LayoutParams(-2,-1))
        header.addView(View(this).apply { background=S3.d(this@ClockActivity,"cp_fw_tw_divider_vertical_dark") },LinearLayout.LayoutParams(dp(1),dp(28)))
        header.addView(action("Speichern") { runCatching { onSave();sub.dismiss() }.onFailure { toast("Einstellung konnte nicht übernommen werden.") } },LinearLayout.LayoutParams(-2,-1))
        panel.addView(header,LinearLayout.LayoutParams(-1,dp(48)))
        panel.addView(ScrollView(this).apply { addView(content) },LinearLayout.LayoutParams(-1,0,1f))
        sub.setContentView(panel);sub.show();sub.window?.setLayout(-1,-1)
        sub.window?.let { w->if(Build.VERSION.SDK_INT>=30)w.setDecorFitsSystemWindows(false);w.statusBarColor=Color.BLACK;w.navigationBarColor=Color.BLACK }
    }
    private fun tones():List<Pair<String,String>> = runCatching { JSONArray(assets.open("tones.json").bufferedReader().use { it.readText() }).let { array->(0 until array.length()).map { array.getJSONObject(it).let { o->o.getString("key") to o.getString("label") } } } }.getOrDefault(listOf("clock_alarm" to "Samsung-Weckton"))
    private fun toneLabel(key:String)=tones().firstOrNull { it.first==key }?.second ?: if(key.startsWith("content:"))"Eigene Audiodatei" else key
    private fun chooseTone(current:String,callback:(String)->Unit) {
        val options=tones()
        val labels=arrayOf("Töne","Zu Eigene Dateien wechseln")
        sduosListDialog("Alarmton",labels) { source ->
            if(source==0) {
                sduosChoiceDialog("Alarmton",options.map { it.second }.toTypedArray(),options.indexOfFirst { it.first==current }.coerceAtLeast(0)) { selected ->
                    guarded { previewTone(options[selected].first) }
                    callback(options[selected].first)
                }
            } else {
                pendingTone=callback
                runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),730) }
                    .onFailure { pendingTone=null;toast("Kein Dokument-Audioanbieter verfügbar.") }
            }
        }
    }
    private fun previewTone(key:String) {
        stopPreview()
        val attributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val focus=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes).setOnAudioFocusChangeListener { if(it==AudioManager.AUDIOFOCUS_LOSS || it==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)stopPreview() }.build()
        previewFocus=focus
        if(getSystemService(AudioManager::class.java).requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { stopPreview();toast("Audiovorschau derzeit nicht verfügbar.");return }
        try {
            val id=resources.getIdentifier(key,"raw",packageName)
            require(id!=0) { "Ton nicht verfügbar" }
            val player=MediaPlayer();preview=player;player.setAudioAttributes(attributes)
            resources.openRawResourceFd(id).use { fd->player.setDataSource(fd.fileDescriptor,fd.startOffset,fd.length) }
            player.setVolume(0.6f,0.6f);player.setOnCompletionListener { stopPreview() };player.prepare();player.start();handler.postDelayed(endPreview,10000)
        } catch(e:Exception) { stopPreview();throw e }
    }
    private fun stopPreview() {
        handler.removeCallbacks(endPreview);preview?.release();preview=null
        previewFocus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) };previewFocus=null
    }
    /** stopwatch.xml / timer.xml button bar: 7dp padding, start 260x44 at x=28, pairs 149x45 at x=7 and x=164. */
    private fun sduosButton(label:String,normal:String,textColor:Int,action:()->Unit)=Button(this).apply {
        text=label;isAllCaps=false;textSize=20f;setTextColor(textColor);typeface=ClockTheme.font(this@ClockActivity)
        setPadding(0,0,0,0);includeFontPadding=false;minHeight=0;minimumHeight=0;minWidth=0;minimumWidth=0
        background=S3.states(this@ClockActivity,normal,"cp_button_bg_focus");stateListAnimator=null
        setOnClickListener { action() }
    }
    private fun sduosButtonBar(vararg buttons:Pair<Button,Int>):FrameLayout = FrameLayout(this).apply {
        setPadding(dp(7),dp(7),dp(7),dp(8))
        for((button,x) in buttons) addView(button,FrameLayout.LayoutParams(if(buttons.size==1) dp(260) else dp(149),if(buttons.size==1) dp(44) else dp(45)).apply { leftMargin=dp(x) })
    }
    private fun lapText(value:String,size:Float,color:Int)=TextView(this).apply {
        text=value;textSize=size;setTextColor(color);typeface=ClockTheme.font(this@ClockActivity);includeFontPadding=false
        setShadowLayer(.5f,1f,1f,0xFF000000.toInt())
    }
    private fun stopwatchView():View {
        val outer=ClockTheme.column(this)
        val digits=ClockDigits(this).also { digitView=it;it.setMillis(stopwatch.elapsed()) };outer.addView(digits,LinearLayout.LayoutParams(-1,-2))
        val state=stopwatch.read();activeTick=state.running
        val scroll=ScrollView(this).apply { isVerticalScrollBarEnabled=true };val list=ClockTheme.column(this);scroll.addView(list)
        for(i in state.laps.indices.reversed()) {
            val total=ClockUiModel.elapsed(state.laps[i]);val delta=ClockUiModel.elapsed(state.laps[i]-(if(i>0)state.laps[i-1]else 0))
            // stopwatch_list_item.xml: index 45dp/25dp #6793AF, total 15dp #D2D2D2, split 133dp/30dp + 26dp/16dp #EBEBEB.
            val row=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(6),0,dp(6)) }
            row.addView(lapText(String.format(Locale.ROOT,"%02d",i+1),25f,0xFF6793AF.toInt()).apply { gravity=Gravity.END or Gravity.CENTER_VERTICAL;setShadowLayer(0f,0f,0f,0) },LinearLayout.LayoutParams(dp(45),-2).apply { leftMargin=dp(11) })
            row.addView(lapText(total.first,15f,0xFFD2D2D2.toInt()),LinearLayout.LayoutParams(-2,-2).apply { leftMargin=dp(12) })
            row.addView(lapText("."+total.second,15f,0xFFD2D2D2.toInt()),LinearLayout.LayoutParams(-2,-2))
            row.addView(lapText(delta.first,30f,0xFFEBEBEB.toInt()).apply { gravity=Gravity.END or Gravity.CENTER_VERTICAL },LinearLayout.LayoutParams(0,-2,1f))
            row.addView(lapText("."+delta.second,16f,0xFFEBEBEB.toInt()),LinearLayout.LayoutParams(dp(26),-2).apply { topMargin=dp(4) })
            list.addView(row);list.addView(View(this).apply { setBackgroundColor(0xFF464646.toInt()) },LinearLayout.LayoutParams(-1,dp(1)))
        }
        outer.addView(scroll,LinearLayout.LayoutParams(-1,0,1f).apply { topMargin=-dp(8) })
        val bar=if(!state.running && stopwatch.elapsed()==0L) sduosButtonBar(sduosButton("Start","cp_green_button",Color.WHITE) { guarded { stopwatch.start();renderTab() } } to 21)
        else sduosButtonBar(
            sduosButton(if(state.running)"Stopp" else "Neustart",if(state.running)"cp_red_button" else "cp_green_button",Color.WHITE) { guarded { if(state.running)stopwatch.pause() else stopwatch.start();renderTab() } } to 0,
            sduosButton(if(state.running)"Runde" else "Zurücksetzen","cp_gray_button",0xFFD0D0D0.toInt()) { guarded { if(state.running) { if(!stopwatch.lap())toast("Maximal 999 Runden.") } else stopwatch.reset();renderTab() } } to 157)
        outer.addView(bar,LinearLayout.LayoutParams(-1,-2));return outer
    }
    private fun timerView():View {
        val landscape=resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE
        val outer=ClockTheme.column(this);banner(outer)
        val state=timer.read();val remaining=timer.remaining()
        var fields=ClockUiModel.timerDecode(prefs.getString("timer_fields",null))
        val editing=ClockUiModel.timerEditing(state.running,remaining,state.durationMs)
        // timer.xml: 30dp top margin, labels 78dp wide/24dp high with 23dp gaps, number panel 2dp below.
        val labels=LinearLayout(this).apply { gravity=Gravity.CENTER }
        for((i,label) in arrayOf("Stunden","Minuten","Sekunden").withIndex())
            labels.addView(lapText(label,17f,0xFFD7D7D7.toInt()).apply { gravity=Gravity.CENTER;setShadowLayer(0f,0f,0f,0) },LinearLayout.LayoutParams(dp(78),dp(24)).apply { if(i>0)leftMargin=dp(23) })
        outer.addView(labels,LinearLayout.LayoutParams(-1,dp(24)).apply { topMargin=dp(30) })
        val digits=ClockDigits(this,true).also { digitView=it }
        if(editing) digits.setFields(fields,true) else digits.setMillis(((remaining+999)/1000)*1000)
        outer.addView(digits,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(2) });activeTick=state.running
        if(!landscape) outer.addView(View(this),LinearLayout.LayoutParams(-1,0,1f))
        if(editing && landscape) {
            fun update(next:TimerFields) { fields=next;digits.setFields(next,true);prefs.edit().putString("timer_fields",ClockUiModel.timerEncode(next)).apply() }
            digits.onFieldSelected={ unit->update(ClockUiModel.timerSelect(fields,unit)) }
            // Original layout-land/timer.xml: 1..5/delete above 6..0/Start, not a tall portrait keypad.
            val keypad=ClockTheme.column(this).apply { background=S3.d(this@ClockActivity,"cp_timer_keypad_bg");setPadding(dp(4),dp(12),dp(4),dp(5)) }
            for(keys in ClockTimerLayout.keys(landscape)) {
                val row=LinearLayout(this)
                for(key in keys) {
                    val view:View=when(key) {
                        "start"->sduosButton("Start","cp_green_button",Color.WHITE) { guarded {
                            val duration=fields.durationMs
                            if(duration<=0L)toast("Bitte eine Zeit eingeben.") else if(canSchedule()) timer.start(duration)
                            checkScheduled();renderTab()
                        } }
                        "del"->ImageButton(this).apply {
                            setImageDrawable(S3.states(this@ClockActivity,"cp_keypad_icon_del","cp_keypad_icon_del_p"));scaleType=ImageView.ScaleType.CENTER
                            background=S3.states(this@ClockActivity,"cp_timer_btn_option","cp_timer_btn_press");contentDescription="Löschen"
                            setOnClickListener { update(ClockUiModel.timerPress(fields,null)) }
                        }
                        else->Button(this).apply {
                            text=key;contentDescription="Ziffer $key";isAllCaps=false;textSize=40f;setTextColor(0xFFD0D0D0.toInt());typeface=ClockTheme.font(this@ClockActivity)
                            setPadding(0,0,0,0);includeFontPadding=false;minHeight=0;minimumHeight=0;minWidth=0;minimumWidth=0;stateListAnimator=null
                            background=S3.states(this@ClockActivity,"cp_timer_btn_normal","cp_timer_btn_press")
                            setOnClickListener { update(ClockUiModel.timerPress(fields,key.toInt())) }
                        }
                    }
                    row.addView(view,LinearLayout.LayoutParams(0,dp(43),1f).apply { setMargins(dp(2),dp(2),dp(2),dp(2)) })
                }
                keypad.addView(row,LinearLayout.LayoutParams(-1,-2))
            }
            outer.addView(keypad,LinearLayout.LayoutParams(-1,-2))
        } else if(editing) {
            fun update(next:TimerFields) { fields=next;digits.setFields(next,true);prefs.edit().putString("timer_fields",ClockUiModel.timerEncode(next)).apply() }
            digits.onFieldSelected={ unit -> update(ClockUiModel.timerSelect(fields,unit)) }
            // timer_keypad_bg 320x228dp, padding 4/13; keys 100x47 at x=0/105/211, y=0/53/106/159; delete 102x47.
            val keypad=FrameLayout(this).apply { background=S3.d(this@ClockActivity,"cp_timer_keypad_bg");setPadding(dp(4),dp(13),dp(3),dp(4)) }
            val rows=arrayOf(arrayOf("1","2","3"),arrayOf("4","5","6"),arrayOf("7","8","9"),arrayOf("","0","del"))
            for((r,keys) in rows.withIndex()) for((c,key) in keys.withIndex()) {
                val view:View=if(key=="del") ImageButton(this).apply {
                    setImageDrawable(S3.states(this@ClockActivity,"cp_keypad_icon_del","cp_keypad_icon_del_p"));scaleType=ImageView.ScaleType.CENTER
                    background=S3.states(this@ClockActivity,"cp_timer_btn_option","cp_timer_btn_press");contentDescription="Löschen"
                    setOnClickListener { update(ClockUiModel.timerPress(fields,null)) }
                } else Button(this).apply {
                    isAllCaps=false;setPadding(0,0,0,0);includeFontPadding=false;textSize=40f;setTextColor(0xFFD0D0D0.toInt());typeface=ClockTheme.font(this@ClockActivity)
                    setShadowLayer(1f,0f,-1f,0xFF000000.toInt());minHeight=0;minimumHeight=0;minWidth=0;minimumWidth=0;stateListAnimator=null
                    background=S3.states(this@ClockActivity,"cp_timer_btn_normal","cp_timer_btn_press")
                    if(key.isEmpty()) { isClickable=false;isEnabled=false;background=S3.d(this@ClockActivity,"cp_timer_btn_normal") }
                    else { text=key;contentDescription="Ziffer $key";setOnClickListener { update(ClockUiModel.timerPress(fields,key.toInt())) } }
                }
                keypad.addView(view,FrameLayout.LayoutParams(if(key=="del") dp(102) else dp(100),dp(47)).apply { leftMargin=dp(intArrayOf(0,105,211)[c]);topMargin=dp(intArrayOf(0,53,106,159)[r]) })
            }
            outer.addView(keypad,LinearLayout.LayoutParams(dp(320),dp(228)).apply { gravity=Gravity.CENTER_HORIZONTAL })
            outer.addView(sduosButtonBar(sduosButton("Start","cp_green_button",Color.WHITE) { guarded {
                val duration=fields.durationMs
                if(duration<=0L)toast("Bitte eine Zeit eingeben.") else if(canSchedule()) timer.start(duration)
                checkScheduled();renderTab()
            } } to 21),LinearLayout.LayoutParams(-1,-2))
        } else if(state.running) {
            val stop=sduosButton("Stopp","cp_red_button",Color.WHITE) { guarded { timer.pause();checkScheduled();renderTab() } }
            val reset=sduosButton("Zurücksetzen","cp_gray_button",0xFFD0D0D0.toInt()) { guarded { timer.reset();renderTab() } }
            outer.addView(if(landscape) timerLandscapeButtons(stop,reset) else sduosButtonBar(stop to 0,reset to 157),LinearLayout.LayoutParams(-1,-2))
        } else {
            val restart=sduosButton("Neustart","cp_green_button",Color.WHITE) { guarded { if(canSchedule())timer.resume();checkScheduled();renderTab() } }
            val reset=sduosButton("Zurücksetzen","cp_gray_button",0xFFD0D0D0.toInt()) { guarded { timer.reset();renderTab() } }
            outer.addView(if(landscape) timerLandscapeButtons(restart,reset) else sduosButtonBar(restart to 0,reset to 157),LinearLayout.LayoutParams(-1,-2))
        }
        // Insets, permission banners and large fonts may leave less height than the original hardware.
        // Only landscape scrolls; portrait retains its exact fixed keypad/digit/button geometry.
        return if(landscape) ScrollView(this).apply { isFillViewport=true;addView(outer,FrameLayout.LayoutParams(-1,-2)) } else outer
    }
    private fun timerLandscapeButtons(vararg buttons:Button):View = LinearLayout(this).apply {
        setPadding(dp(6),dp(7),dp(6),dp(8))
        for(button in buttons) addView(button,LinearLayout.LayoutParams(0,dp(45),1f).apply { setMargins(dp(6),0,dp(6),0) })
    }
    private fun showMenu(anchor:View) {
        val popup=PopupMenu(this,anchor)
        val items=if(selected==0)listOf("Löschen","Sortieren","Einstellungen","Wecker-Berechtigungen","Datum und Uhrzeit","Kompatibilität") else listOf("Wecker-Einstellungen","Wecker-Berechtigungen","Datum und Uhrzeit","Kompatibilität")
        for(label in items)popup.menu.add(label)
        popup.setOnMenuItemClickListener { item ->when(item.title.toString()) {
            "Löschen"->{ val all=alarms.all();val chosen=BooleanArray(all.size);AlertDialog.Builder(this).setTitle("Alarme löschen").setMultiChoiceItems(all.map{ClockUiModel.alarmTime(it.hour,it.minute,true)+" "+it.name}.toTypedArray(),chosen) { _,i,checked->chosen[i]=checked }.setNegativeButton("Abbrechen",null).setPositiveButton("Löschen") { _,_->guarded { try { all.forEachIndexed { i,a->if(chosen[i]) { AlarmScheduler.cancel(this,a.id);alarms.delete(a.id) } } } finally { releaseUnusedToneUris(all.filterIndexed { i,_->chosen[i] }.flatMap { listOf(it.tone,it.smartTone) }) };reschedule();renderTab() } }.show() }
            "Sortieren"->AlertDialog.Builder(this).setTitle("Alarme sortieren").setItems(arrayOf("Nach Uhrzeit","Zuletzt erstellt")) { _,i->prefs.edit().putString("sort",if(i==0)"time" else"recent").apply();if(selected==0)renderTab() }.show()
            "Einstellungen","Wecker-Einstellungen"->alarmSettings()
            "Wecker-Berechtigungen"->permissionsDialog()
            "Datum und Uhrzeit"->startActivity(Intent(Settings.ACTION_DATE_SETTINGS))
            "Kompatibilität"->AlertDialog.Builder(this).setTitle("S3 Uhr auf GrapheneOS").setMessage("Fünf nachgebaute Uhr-Bereiche mit privaten S3-Grafiken und -Tönen.\n\nNicht verfügbar: Einschalten eines ausgeschalteten Telefons, Samsung-Standortalarm, Samsung-News/S-Voice und Samsung-Dock-Lautsprechersteuerung.\n\nBriefing nutzt vorhandene lokale Sprachausgabe; Wetter kommt nur aus deinem TouchWiz-Cache. Kalender wird nur nach Freigabe gelesen. Der Stummmodus und Nicht-stören können sich je nach Systemeinstellung auf den Alarm auswirken. Ein manuelles „Stopp erzwingen“ entfernt Android-seitig geplante Alarme; danach die App wieder öffnen.\n\nVor dem Einsatz als einziger Wecker bitte einen Test bei ausgeschaltetem Bildschirm durchführen.").setPositiveButton("OK",null).show()
        };true };popup.show()
    }
    private fun alarmSettings() {
        val setting=AlarmSettings(this);val form=ClockTheme.column(this).apply { setPadding(dp(16),dp(8),dp(16),dp(8)) }
        val sound=CheckBox(this).apply { text="Ton im Lautlos-Modus";isChecked=setting.soundInSilent;setTextColor(Color.WHITE) };form.addView(sound)
        val vibration=CheckBox(this).apply { text="Vibration im Lautlos-Modus";isChecked=setting.vibrateInSilent;setTextColor(Color.WHITE) };form.addView(vibration)
        val actions=arrayOf("Keine","Erinnern","Ablehnen","Stumm");val values=arrayOf("none","snooze","dismiss","silence")
        form.addView(text("Lautstärketasten",18f));val spinner=Spinner(this).apply { adapter=ArrayAdapter(this@ClockActivity,android.R.layout.simple_spinner_dropdown_item,actions);setSelection(values.indexOf(setting.volumeAction).coerceAtLeast(0)) };form.addView(spinner)
        form.addView(ClockTheme.button(this,"Briefing-Inhalt") { briefingSettings() })
        AlertDialog.Builder(this).setTitle("Einstellungen").setView(form).setNegativeButton("Abbrechen",null).setPositiveButton("Speichern") { _,_->setting.soundInSilent=sound.isChecked;setting.vibrateInSilent=vibration.isChecked;setting.volumeAction=values[spinner.selectedItemPosition] }.show()
    }
    private fun briefingSettings() {
        val p=getSharedPreferences("clock_briefing",MODE_PRIVATE)
        val form=ClockTheme.column(this).apply { setPadding(dp(16),dp(12),dp(16),dp(12)) }
        form.addView(text("Uhrzeit und Datum werden vorgelesen, sofern eine lokale Sprachausgabe installiert ist.",16f))
        val weather=CheckBox(this).apply { text="Wetter aus TouchWiz";isChecked=p.getBoolean("weather",false);setTextColor(Color.WHITE) }
        val calendar=CheckBox(this).apply { text="Heutige Termine";isChecked=p.getBoolean("calendar",false);setTextColor(Color.WHITE) }
        form.addView(weather);form.addView(calendar)
        AlertDialog.Builder(this).setTitle("Briefing-Inhalt").setView(form)
            .setNegativeButton("Abbrechen",null).setPositiveButton("Speichern") { _,_->
                p.edit().putBoolean("weather",weather.isChecked).putBoolean("calendar",calendar.isChecked).apply()
                if(calendar.isChecked && checkSelfPermission(Manifest.permission.READ_CALENDAR)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR),702)
            }.show()
    }
    private fun permissionsDialog() {
        val nm=getSystemService(NotificationManager::class.java);val exact=Build.VERSION.SDK_INT<31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        val full=Build.VERSION.SDK_INT<34 || nm.canUseFullScreenIntent()
        val labels=arrayOf("Benachrichtigungen: ${if(nm.areNotificationsEnabled())"erlaubt" else"nicht erlaubt"}","Exakte Wecker: ${if(exact)"erlaubt" else"nicht erlaubt"}","Vollbild am Sperrbildschirm: ${if(full)"erlaubt" else"nicht erlaubt"}","System-Weckerlautstärke", "Testwecker in 5 Sekunden", "Aktiven Alarm öffnen")
        AlertDialog.Builder(this).setTitle("Wecker prüfen").setItems(labels) { _,i->guarded { when(i) {
            0->if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),701)else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
            1->if(!exact && Build.VERSION.SDK_INT>=31)startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))else toast("Exakte Alarme sind erlaubt.")
            2->if(Build.VERSION.SDK_INT>=34)startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,Uri.parse("package:$packageName")))else toast("Vollbild wird von diesem Android unterstützt.")
            3->startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
            4->if(canSchedule())AlertDialog.Builder(this).setTitle("Testwecker starten?").setMessage("Der Test klingelt in 5 Sekunden. Deine normalen Wecker werden nicht verändert.").setNegativeButton("Abbrechen",null).setPositiveButton("Test starten") { _,_->guarded { AlarmScheduler.testAlarm(this,5) } }.show()
            5->startActivity(Intent(this,ClockRingActivity::class.java))
        } } }.setNegativeButton("Schließen",null).show()
    }
    @Deprecated("legacy callback")
    override fun onActivityResult(request:Int,result:Int,data:Intent?) {
        super.onActivityResult(request,result,data)
        if(request==420) {
            if(result==RESULT_OK && data!=null) { pendingDeskImage=Intent(data);deliverDeskImage() }
            else pendingDeskImage=null
            return
        }
        if(request!=730) return
        val uri=data?.data
        val callback=pendingTone
        pendingTone=null
        if(result!=RESULT_OK || uri==null) {
            uri?.let { releaseUnusedToneUris(listOf(it.toString())) }
            return
        }
        val value=uri.toString()
        if(callback==null) {
            releaseUnusedToneUris(listOf(value))
            return
        }
        val persistedBefore=runCatching {
            contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri.toString() }
        }.getOrElse {
            toast("Dauerhafte Tonfreigabe konnte nicht geprüft werden.")
            return
        }
        val newlyAcquired=UriPermissionModel.newlyAcquired(listOf(value),persistedBefore)
        guarded {
            try {
                if(newlyAcquired.isNotEmpty()) contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
                check(contentResolver.persistedUriPermissions.any { it.uri==uri && it.isReadPermission })
                pendingToneUris += newlyAcquired
                callback(value)
            } catch(e:Exception) {
                releaseUnusedToneUris(newlyAcquired)
                throw e
            }
        }
    }
    override fun onRequestPermissionsResult(request:Int,permissions:Array<out String>,grants:IntArray) {
        super.onRequestPermissionsResult(request,permissions,grants);desk?.refresh()
        if(request==701 && grants.firstOrNull()!=PackageManager.PERMISSION_GRANTED)toast("Ohne Freigabe werden keine neuen Wecker aktiviert.")
        if(request==702 && grants.firstOrNull()!=PackageManager.PERMISSION_GRANTED)getSharedPreferences("clock_briefing",MODE_PRIVATE).edit().putBoolean("calendar",false).apply()
    }
}
