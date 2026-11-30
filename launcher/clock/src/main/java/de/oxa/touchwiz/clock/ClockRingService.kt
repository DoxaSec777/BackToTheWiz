package de.oxa.touchwiz.clock

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.*
import android.net.Uri
import android.os.*
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log

/** Own foreground, focus, player, vibration and bounded wake lock; never touches stream volume/DND. */
class ClockRingService : Service() {
    private val handler=Handler(Looper.getMainLooper())
    private lateinit var audio: AudioManager
    private var vibrator: Vibrator?=null
    private var player: MediaPlayer?=null
    private var focus: AudioFocusRequest?=null
    private var wake: PowerManager.WakeLock?=null
    private var tts: TextToSpeech?=null
    private var speaking=false
    private var prepared=false
    private val focusRetry=RingFocusRetry()
    private val focusAllowed: Boolean get()=focusRetry.allowed
    private val ducked: Boolean get()=focusRetry.ducked
    private var vibrating=false
    private var promoted=false
    private var fingerprint=""
    private var generation=0
    private var current: RingEvent?=null
    private var localDeadline=0L
    private var notedCount=-1
    private val attributes=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val changes=object : BroadcastReceiver() {
        override fun onReceive(c: Context,i: Intent) { if (promoted) refresh() }
    }
    private val tick=object : Runnable {
        override fun run() { if (promoted) { refresh(); if (promoted) handler.postDelayed(this,500) } }
    }
    override fun onCreate() {
        super.onCreate()
        audio=getSystemService(AudioManager::class.java)
        vibrator=if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java)?.defaultVibrator else getSystemService(Vibrator::class.java)
        // Channel creation is guarded together with the first foreground promotion in onStartCommand.
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(changes,IntentFilter(CHANGED),INTERNAL_CHANGED_PERMISSION,handler,Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(changes,IntentFilter(CHANGED),INTERNAL_CHANGED_PERMISSION,handler)
    }
    override fun onBind(intent: Intent?): IBinder?=null
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        // Satisfy the FGS deadline BEFORE parsing durable state or building metadata/actions.
        // A separate bootstrap ID keeps the real alarm notification a fresh full-screen delivery.
        val ready=promoteMinimal()
        val queue=try { ClockCore.rings(this) } catch (e: RuntimeException) {
            Log.e("S3Clock","Klingeldaten sind beschädigt; keine ungeprüften Weckdaten verwenden",e)
            stopRinging();return START_NOT_STICKY
        }
        if (!ready) {
            queue.firstOrNull()?.let { postFallback(this,it) }
            stopRinging();return START_NOT_STICKY
        }
        try {
            promote(NOTIFICATION,notification(this,queue.firstOrNull(),queue.size))
            getSystemService(NotificationManager::class.java).cancel(STARTING_NOTIFICATION)
            queue.forEach { clearFallback(this,it.key) }
            when (intent?.action) {
                DISMISS,SNOOZE,SILENCE -> command(this,intent.action!!,intent.getStringExtra("key"))
            }
            if (intent == null) AlarmScheduler.scheduleAll(this) // Reconcile durable snooze on sticky restart.
            refresh()
        } catch (e: RuntimeException) {
            Log.e("S3Clock","Weckdienst konnte nach minimaler Förderung nicht starten",e)
            queue.firstOrNull()?.let { postFallback(this,it) }
            stopRinging();return START_NOT_STICKY
        }
        handler.removeCallbacks(tick)
        if (promoted) handler.postDelayed(tick,500)
        return if (promoted) START_STICKY else START_NOT_STICKY
    }
    private fun promote(id: Int,notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(id,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(id,notification)
        promoted=true
    }
    private fun promoteMinimal(): Boolean {
        if (promoted) return true
        return try {
            ringChannel(this)
            promote(STARTING_NOTIFICATION,minimalNotification(this))
            true
        } catch (e: RuntimeException) {
            // Android may reject even a valid minimal FGS (permissions/background restrictions).
            Log.e("S3Clock","Android hat auch die minimale Weckdienstförderung abgelehnt",e)
            false
        }
    }
    private fun stopRinging() {
        cleanupOutput();current=null
        handler.removeCallbacks(tick)
        if (promoted) { stopForeground(STOP_FOREGROUND_REMOVE);promoted=false }
        runCatching { getSystemService(NotificationManager::class.java).cancel(STARTING_NOTIFICATION) }
        stopSelf()
    }
    private fun finish(event: RingEvent,snooze: Boolean) = synchronized(ClockCore.lock) {
        val old=ClockCore.events(this)
        val transition=AlarmStore(this).stop(event,snooze)
        AlarmScheduler.replace(this,old,transition.events)
        AlarmScheduler.scheduleAll(this)
    }
    private fun refresh() {
        if (!promoted) return
        try { refreshQueue() } catch (e: RuntimeException) {
            Log.e("S3Clock","Klingelzustand konnte nicht aktualisiert werden",e)
            // Only a previously validated event may seed fallback; never re-read corrupt rings here.
            current?.let { postFallback(this,it) }
            stopRinging()
        }
    }
    private fun refreshQueue() {
        val now=System.currentTimeMillis()
        var queue=ClockCore.rings(this)
        val expired=queue.filter { RingMath.expired(it,now) || (it.key == current?.key && localDeadline > 0 && SystemClock.elapsedRealtime() >= localDeadline) }
        if (expired.isNotEmpty()) {
            expired.forEach { Log.i("S3Clock","Wecker nach Zeitlimit beendet: ${it.key}"); finish(it,false) }
            queue=ClockCore.rings(this);AlarmScheduler.changed(this)
        }
        if (queue.isEmpty()) { stopRinging();return }
        // All occurrences remain durable and independently actionable; one player owns focus.
        // Audible/main alarms precede gentle prealarms; no incoming occurrence overwrites another.
        var next=RingMath.select(queue,current?.key) ?: return
        if (next.startedMs == 0L) {
            next=next.copy(startedMs=now)
            val activated=next
            synchronized(ClockCore.lock) {
                ClockCore.rings(this,ClockCore.rings(this).map { if (it.eventKey == activated.eventKey && it.startedMs == 0L) activated else it })
            }
        }
        val nextFingerprint="${next.key}:${next.phase}:${next.snoozeCount}:${next.silenced}"
        if (nextFingerprint != fingerprint) {
            cleanupOutput();fingerprint=nextFingerprint;current=next
            localDeadline=SystemClock.elapsedRealtime()+if (next.phase == "smart")
                (next.occurrenceMs-now).coerceIn(0,1_800_000)+600_000 else 600_000
            val power=getSystemService(PowerManager::class.java)
            wake=power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"S3Clock:ring").apply { setReferenceCounted(false);acquire(2_700_000) }
            beginOutput(next)
            notedCount=-1
        } else current=next
        applyOutput(next)
        if (notedCount != queue.size) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION,notification(this,next,queue.size))
            notedCount=queue.size
        }
    }
    private fun gain(event: RingEvent): Float = RingMath.gain(event,System.currentTimeMillis(),audio.ringerMode != AudioManager.RINGER_MODE_NORMAL,AlarmSettings(this).soundInSilent)
    private fun beginOutput(event: RingEvent) {
        if (gain(event) <= 0) return
        val requestGeneration=focusRetry.begin(SystemClock.elapsedRealtime()) ?: return
        val token=generation
        val request=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE).setAudioAttributes(attributes)
            .setAcceptsDelayedFocusGain(false).setOnAudioFocusChangeListener({ change ->
                if (token != generation) return@setOnAudioFocusChangeListener
                val state=when (change) {
                    AudioManager.AUDIOFOCUS_GAIN -> "gain"
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> "duck"
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> "transient"
                    AudioManager.AUDIOFOCUS_LOSS -> "loss"
                    else -> return@setOnAudioFocusChangeListener
                }
                // Permanent loss invalidates the request before abandon can dispatch stale callbacks.
                if (focusRetry.change(requestGeneration,state,SystemClock.elapsedRealtime())) releaseAudio()
                if (!focusAllowed) { runCatching { player?.pause() };tts?.stop();speaking=false }
                current?.let { applyOutput(it) } // Policy blocks recursive requests and cooldown polling.
            },handler).build()
        focus=request
        val granted=runCatching { audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
            .getOrElse { Log.w("S3Clock","Wecker-Audiofokus abgelehnt",it);false }
        focusRetry.result(requestGeneration,granted,SystemClock.elapsedRealtime())
        if (!focusAllowed) {
            releaseAudio()
            Log.w("S3Clock","Wecker-Audiofokus nicht verfügbar");return
        }
        val spec=runCatching { AlarmStore(this).details(event.spec) }.getOrElse {
            Log.e("S3Clock","Private Klingeldaten sind beschädigt; Direct-Boot-Ton wird verwendet",it)
            event.spec
        }
        val tone=if (event.phase == "smart") spec.smartTone else if (spec.kind == "briefing") "clock_briefing" else spec.tone
        playTone(tone,allowFallback=true)
        if (event.phase != "smart" && spec.kind == "briefing") briefing()
    }
    private fun playTone(tone: String,allowFallback: Boolean) {
        val token=generation
        val p=MediaPlayer()
        player=p;prepared=false
        try {
            p.setAudioAttributes(attributes);p.isLooping=true
            if (tone.startsWith("content://")) p.setDataSource(this,Uri.parse(tone))
            else {
                val id=resources.getIdentifier(tone,"raw",packageName)
                if (id == 0) p.setDataSource(this,RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
                else resources.openRawResourceFd(id).use { fd -> p.setDataSource(fd.fileDescriptor,fd.startOffset,fd.length) }
            }
            p.setOnPreparedListener {
                if (token != generation || player !== p) return@setOnPreparedListener
                prepared=true;current?.let { applyOutput(it) }
            }
            p.setOnErrorListener { broken,what,extra ->
                Log.w("S3Clock","Wecktonfehler $what/$extra")
                if (token == generation && player === broken) {
                    runCatching { broken.release() };player=null;prepared=false
                    if (allowFallback) playTone("clock_alarm",false)
                }
                true
            }
            p.prepareAsync()
        } catch (e: Exception) {
            Log.w("S3Clock","Weckton nicht verfügbar; Originalton wird verwendet",e)
            runCatching { p.release() };if (player === p) player=null
            if (allowFallback) playTone("clock_alarm",false)
        }
    }
    private fun applyOutput(event: RingEvent) {
        // Ringer/settings may change during a ring that initially had no audible output.
        if (gain(event) > 0) beginOutput(event) // Policy owns request budget, active request and cooldown.
        val volume=if (focusAllowed) gain(event)*(if (ducked) 0.2f else 1f) else 0f
        player?.let { p -> if (prepared) runCatching {
            p.setVolume(volume,volume)
            if (volume > 0 && !speaking) { if (!p.isPlaying) p.start() } else if (p.isPlaying) p.pause()
        } }
        if (volume <= 0 && speaking) { tts?.stop();speaking=false }
        val shouldVibrate=RingMath.vibrates(event,audio.ringerMode != AudioManager.RINGER_MODE_NORMAL,AlarmSettings(this).vibrateInSilent)
        if (shouldVibrate && !vibrating) {
            vibrateAlarm()
            vibrating=true
        } else if (!shouldVibrate && vibrating) { vibrator?.cancel();vibrating=false }
    }
    @Suppress("DEPRECATION")
    private fun vibrateAlarm() {
        val effect=VibrationEffect.createWaveform(longArrayOf(0,500,500),0)
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) vibrator?.vibrate(effect,VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_ALARM).build())
            else vibrator?.vibrate(effect,attributes)
        }
    }
    private fun briefing() {
        val token=generation
        tts=TextToSpeech(this) { status -> handler.post {
            val engine=tts
            if (token != generation || engine == null || status != TextToSpeech.SUCCESS || !focusAllowed) return@post
            // Never request downloadable/network speech or Samsung-only services.
            val voice=runCatching { engine.voices?.firstOrNull { it.locale.language == "de" && !it.isNetworkConnectionRequired && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) } }.getOrNull()
            if (voice == null) return@post
            if (engine.setVoice(voice) != TextToSpeech.SUCCESS) return@post
            engine.setAudioAttributes(attributes)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { handler.post { if (token == generation) { speaking=false;current?.let { applyOutput(it) } } } }
                @Deprecated("Android callback") override fun onError(id: String?) { onDone(id) }
            })
            val text=runCatching { ClockBriefing.text(this@ClockRingService) }.getOrElse {
                Log.w("S3Clock","Briefing nicht verfügbar; Originalton bleibt aktiv",it);return@post
            }
            val volume=current?.let { gain(it) } ?: 0f
            if (volume <= 0) return@post
            speaking=true;runCatching { player?.pause() }
            val params=Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,volume) }
            if (engine.speak(text,TextToSpeech.QUEUE_FLUSH,params,"clock-briefing-$token") == TextToSpeech.ERROR) {
                speaking=false;current?.let { applyOutput(it) }
            }
        } }
    }
    private fun releaseAudio() {
        generation++ // Invalidate player/TTS callbacks before stopping and abandoning focus.
        tts?.let { runCatching { it.stop() };runCatching { it.shutdown() } };tts=null;speaking=false
        player?.let { runCatching { it.stop() };runCatching { it.release() } };player=null;prepared=false
        val oldFocus=focus;focus=null
        oldFocus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
    }
    private fun cleanupOutput() {
        focusRetry.reset();releaseAudio();fingerprint="";localDeadline=0
        runCatching { vibrator?.cancel() };vibrating=false
        wake?.let { if (it.isHeld) it.release() };wake=null
    }
    override fun onDestroy() {
        promoted=false;handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(changes) };cleanupOutput();super.onDestroy()
    }
    companion object {
        const val PLAY="de.oxa.touchwiz.clock.PLAY"
        const val DISMISS="de.oxa.touchwiz.clock.DISMISS"
        const val SNOOZE="de.oxa.touchwiz.clock.SNOOZE"
        const val SILENCE="de.oxa.touchwiz.clock.SILENCE"
        const val CHANGED="de.oxa.touchwiz.clock.CHANGED"
        internal const val INTERNAL_CHANGED_PERMISSION="de.oxa.touchwiz.clock.permission.INTERNAL_CHANGED"
        private const val CHANNEL="clock_ringing_v1"
        private const val FALLBACK_CHANNEL="clock_system_fallback_v1"
        private const val NOTIFICATION=533343
        private const val STARTING_NOTIFICATION=533345
        private const val FALLBACK_NOTIFICATION=533344
        fun command(context: Context,action: String,key: String?=null) {
            require(action in setOf(DISMISS,SNOOZE,SILENCE))
            synchronized(ClockCore.lock) {
                val queue=try { ClockCore.rings(context) } catch (e: ClockDataException) {
                    // Beenden may acknowledge ONLY this fallback when the durable queue is unreadable.
                    // Do not invent a successful stop/snooze/silence or rewrite the corrupt records.
                    if (action == DISMISS && key != null) { clearFallback(context,key);return }
                    throw e
                }
                val target=queue.firstOrNull { it.key == key } ?: if (key == null) queue.firstOrNull() else null
                if (target != null) {
                    if (action == SILENCE) ClockCore.rings(context,queue.map { if (it.key == target.key) it.copy(silenced=true) else it })
                    else {
                        val old=ClockCore.events(context)
                        val transition=AlarmStore(context).stop(target,action == SNOOZE,explicitDismiss = action == DISMISS)
                        AlarmScheduler.replace(context,old,transition.events)
                        AlarmScheduler.scheduleAll(context)
                    }
                    clearFallback(context,target.key)
                } else if (key != null) clearFallback(context,key)
            }
            // Actions work even if Android denied the original FGS; no new FGS is needed to stop one.
            AlarmScheduler.changed(context)
        }
        internal fun clearFallback(context: Context,key: String) { context.getSystemService(NotificationManager::class.java).cancel(key,FALLBACK_NOTIFICATION) }
        private fun ringChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL,"Klingelnde Wecker",NotificationManager.IMPORTANCE_HIGH).apply {
                    description="Wecker und Timer mit eigenen Stopp- und Schlummeraktionen"
                    setSound(null,null);enableVibration(false);lockscreenVisibility=Notification.VISIBILITY_PRIVATE
                })
        }
        private fun minimalNotification(context: Context): Notification {
            // Framework icon + literal text only: no resources, PendingIntents, private names or queue reads.
            return Notification.Builder(context,CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("S3 Uhr").setContentText("Wecker wird vorbereitet")
                .setCategory(Notification.CATEGORY_SERVICE).setOngoing(true).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).build()
        }
        private fun channels(context: Context) {
            ringChannel(context)
            val manager=context.getSystemService(NotificationManager::class.java)
            val attrs=AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
            manager.createNotificationChannel(NotificationChannel(FALLBACK_CHANNEL,"System-Wecker bei Dienstfehler",NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),attrs);enableVibration(true);lockscreenVisibility=Notification.VISIBILITY_PRIVATE
            })
        }
        private fun activity(context: Context,e: RingEvent?): PendingIntent = PendingIntent.getActivity(context,0,
            Intent(context,ClockRingActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .setData(Uri.parse("s3clock://ring/"+Uri.encode(e?.key ?: "active"))).putExtra("key",e?.key),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        private fun action(context: Context,e: RingEvent,action: String): PendingIntent = PendingIntent.getBroadcast(context,0,
            Intent(context,AlarmReceiver::class.java).setAction(action).setData(Uri.parse("s3clock://action/"+Uri.encode("${e.key}:$action"))).putExtra("key",e.key),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        private fun smallIcon(context: Context): Int = context.resources.getIdentifier("cp_clock_tab_alarm","drawable",context.packageName)
            .takeIf { it!=0 } ?: android.R.drawable.ic_lock_idle_alarm
        private fun notification(context: Context,e: RingEvent?,count: Int,channel: String=CHANNEL): Notification {
            val title=when (e?.kind) { "timer" -> "Timer abgelaufen";"test" -> "Testwecker";else -> if (e?.phase == "smart") "Sanftes Wecken" else "Wecker" }
            val public=Notification.Builder(context,channel).setSmallIcon(smallIcon(context))
                .setContentTitle(title).setContentText("S3 Uhr").setCategory(Notification.CATEGORY_ALARM).build()
            val content=activity(context,e)
            val builder=Notification.Builder(context,channel).setSmallIcon(smallIcon(context))
                .setContentTitle(title).setContentText(e?.let { RingMath.notificationContent(it,count) } ?: "S3 Uhr")
                .setCategory(Notification.CATEGORY_ALARM).setOngoing(true).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public).setContentIntent(content)
            val manager=context.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT < 34 || manager.canUseFullScreenIntent()) builder.setFullScreenIntent(content,true)
            if (e != null) {
                builder.addAction(Notification.Action.Builder(null,"Beenden",action(context,e,DISMISS)).build())
                if (RingMath.canSnooze(e,System.currentTimeMillis()))
                    builder.addAction(Notification.Action.Builder(null,"Schlummern",action(context,e,SNOOZE)).build())
            }
            return builder.build()
        }
        fun postFallback(context: Context,event: RingEvent) {
            try {
                val validated=RingFallback.safe(event)
                channels(context)
                context.getSystemService(NotificationManager::class.java).notify(validated.key,FALLBACK_NOTIFICATION,notification(context,validated,1,FALLBACK_CHANNEL))
            } catch (e: RuntimeException) {
                Log.e("S3Clock","Weckerbenachrichtigung ist nicht erlaubt oder nicht verfügbar",e)
            }
        }
    }
}
