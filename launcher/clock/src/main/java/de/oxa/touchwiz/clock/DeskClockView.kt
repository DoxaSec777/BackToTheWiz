package de.oxa.touchwiz.clock

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.app.Dialog
import android.app.DatePickerDialog
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.net.Uri
import android.os.*
import android.provider.CalendarContract
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.*
import android.widget.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Local desk mode: never changes system wallpaper, global brightness, audio routing or grants. */
class DeskClockView(private val activity: Activity) : LinearLayout(activity) {
    private val prefs = activity.getSharedPreferences("desk_clock", Context.MODE_PRIVATE)
    private var options = readOptions()
    private val main = Handler(Looper.getMainLooper())
    private var io: ExecutorService? = null
    private var cancellation: CancellationSignal? = null
    private var generation = 0
    private var wallpaperTicket = 0
    private var dataBusy = false
    private var dataDirty = false
    private var active = false
    private var resumed = false
    private var lifecyclePaused = false
    private var ready = false
    private var full = false
    private var saving = false
    private var swallowing = false
    private var lastInput = SystemClock.elapsedRealtime()
    private var lastMinute = Long.MIN_VALUE
    private var selectedDay = LocalDate.now()
    private var manualDay = false
    private var calendarMonth = selectedDay.withDayOfMonth(1)
    private var windowState: WindowState? = null
    private val hiddenParents = linkedMapOf<View, Int>()
    private val dialogs = linkedSetOf<Dialog>()
    private var tts: TextToSpeech? = null
    private var ttsTicket = 0
    private var wallpaperKey = ""
    private val backgroundImage = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val frame = FrameLayout(activity)
    private val scroll = ScrollView(activity).apply { isFillViewport = true }
    private val body = ClockTheme.column(activity)
    private val toolbar = ClockTheme.row(activity).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
    private val face = DeskFace(false)
    private val dateLabel = label(20f)
    private val alarmLabel = label(15f)
    private val wallpaperLabel = label(12f)
    private val weatherLabel = label(15f)
    private val calendarBox = ClockTheme.column(activity)
    private val monthTitle = label(18f)
    private val daysBox = ClockTheme.column(activity)
    private val eventLabel = label(14f)
    private val shortcutRow = ClockTheme.row(activity).apply { gravity = Gravity.CENTER }
    private val saver = FrameLayout(activity).apply { setBackgroundColor(Color.BLACK); visibility = GONE }
    private val saverBody = ClockTheme.column(activity).apply { gravity = Gravity.CENTER; setPadding(dp(20), dp(20), dp(20), dp(20)) }
    private val saverFace = DeskFace(true)
    private val saverDate = label(18f)
    private val saverAlarm = label(14f)
    private var nightButton: View? = null
    private var fullButton: View? = null
    private val colors = intArrayOf(Color.WHITE, 0xffb7e6ff.toInt(), 0xffb7efad.toInt(), 0xffffd198.toInt(), 0xffffbedc.toInt())
    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(a: Activity) { if (a === activity) { lifecyclePaused = false; resumed = true; synchronize() } }
        override fun onActivityPaused(a: Activity) { if (a === activity) { lifecyclePaused = true; resumed = false; synchronize() } }
        override fun onActivityStopped(a: Activity) { if (a === activity) { lifecyclePaused = true; resumed = false; synchronize() } }
        override fun onActivityDestroyed(a: Activity) { if (a === activity) { lifecyclePaused = true; resumed = false; stop() } }
        override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
        override fun onActivityStarted(a: Activity) = Unit
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
    }
    private val tick = object : Runnable {
        override fun run() {
            if (!active) return
            val now = System.currentTimeMillis()
            val elapsed = SystemClock.elapsedRealtime()
            val time = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
            face.time = time; saverFace.time = time
            face.invalidate(); saverFace.invalidate()
            face.contentDescription = DateFormat.getTimeFormat(activity).format(java.util.Date(now))
            saverFace.contentDescription = face.contentDescription
            if (lastMinute != now / 60_000L) {
                lastMinute = now / 60_000L
                val day = DeskCalendar.dayToShow(selectedDay, time.toLocalDate(), manualDay)
                if (day != selectedDay) { selectedDay = day; calendarMonth = day.withDayOfMonth(1); renderCalendar() }
                renderClockDate(time)
                loadWallpaper()
                requestData()
            }
            if (!saving && dialogs.isEmpty() && DeskTiming.saverDue(elapsed, lastInput, options.saverMinutes, active)) enterSaver()
            if (saving) {
                val (x, y) = DeskTiming.saverOffset(elapsed)
                saverBody.translationX = dp(x).toFloat(); saverBody.translationY = dp(y).toFloat()
            }
            main.postDelayed(this, DeskTiming.tickDelay(now))
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(0xff102f4a.toInt())
        addView(frame, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        frame.addView(backgroundImage, FrameLayout.LayoutParams(-1, -1))
        frame.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        body.setPadding(dp(12), dp(6), dp(12), dp(18))
        body.addView(toolbar, LayoutParams(-1, dp(48)))
        nightButton = iconButton("cp_cradle_btn_night_normal", "Tag-/Nachtmodus") { chooseNight() }.also { toolbar.addView(it) }
        fullButton = iconButton("cp_cradle_btn_big", "Vollbild umschalten") { full = !full; applyWindow() }.also { toolbar.addView(it) }
        toolbar.addView(iconButton("cp_cradle_btn_more", "Tischuhr-Einstellungen") { settings() })
        body.addView(face, LayoutParams(-1, dp(116)))
        face.setOnClickListener { save(options.copy(analog = !options.analog)) }
        face.isFocusable = true
        body.addView(dateLabel, LayoutParams(-1, -2))
        dateLabel.setOnClickListener { calendarAction() }
        body.addView(alarmLabel, LayoutParams(-1, -2))
        body.addView(wallpaperLabel, LayoutParams(-1, -2))
        wallpaperLabel.setOnClickListener { chooseWallpaper() }
        body.addView(weatherLabel, LayoutParams(-1, -2))
        weatherLabel.setOnClickListener { requestData(true) }
        val months = ClockTheme.row(activity)
        months.addView(ClockTheme.button(activity, "‹") { changeMonth(-1) }, LayoutParams(dp(46), dp(42)))
        months.addView(monthTitle, LayoutParams(0, -2, 1f))
        months.addView(ClockTheme.button(activity, "›") { changeMonth(1) }, LayoutParams(dp(46), dp(42)))
        calendarBox.addView(months)
        monthTitle.setOnClickListener { datePicker() }
        calendarBox.addView(daysBox)
        calendarBox.addView(eventLabel)
        eventLabel.setOnClickListener { calendarAction() }
        body.addView(calendarBox, LayoutParams(-1, -2))
        body.addView(shortcutRow, LayoutParams(-1, -2))
        saverBody.addView(saverAlarm, LayoutParams(-1, -2))
        saverBody.addView(saverFace, LayoutParams(-1, dp(100)))
        saverBody.addView(saverDate, LayoutParams(-1, -2))
        saver.addView(saverBody, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        saver.contentDescription = "Gedimmter Bildschirmschoner. Zum Beenden tippen."
        saver.isClickable = true; saver.isFocusable = true
        saver.setOnClickListener { wakeSaver() }
        frame.addView(saver, FrameLayout.LayoutParams(-1, -1))
        ready = true
        renderOptions()
    }

    /** Parent calls this after resume/permission results; never requests access implicitly. */
    fun refresh() {
        options = runCatching { readOptions() }.getOrElse { message("Tischuhrdaten beschädigt; die gespeicherten Daten bleiben erhalten."); return }
        wallpaperKey = ""
        lastMinute = Long.MIN_VALUE
        renderOptions()
        synchronize()
        if (active) { loadWallpaper(); requestData(true) }
    }

    /** Parent dispatches ACTION_OPEN_DOCUMENT result for request 420, including null/cancel. */
    fun onImageResult(data: Intent?) {
        if (data == null) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { clip -> for (i in 0 until minOf(clip.itemCount, 20)) clip.getItemAt(i).uri?.let { uris += it } }
        data.data?.let { uris += it }
        val mode = runCatching {
            // Validate the current raw store before taking grants or replacing any references.
            options = readOptions()
            prefs.all["pendingPick"] as? String ?: "gallery"
        }.getOrElse { message("Tischuhrdaten beschädigt; Bildauswahl bitte nach Behebung wiederholen."); return }
        val chosen = uris.distinct().filter { it.scheme == "content" }.take(if (mode == "album") 20 else 1)
        if (chosen.isEmpty()) { message("Kein lesbares Dokumentbild ausgewählt."); return }
        val chosenStrings = chosen.map(Uri::toString)
        val persistedBefore = runCatching {
            activity.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri.toString() }
        }
            .getOrElse { message("Dauerhafte Bildfreigaben konnten nicht geprüft werden."); return }
        val newlyAcquired = UriPermissionModel.newlyAcquired(chosenStrings, persistedBefore).toMutableSet()
        try {
            for (uri in chosen) {
                if (uri.toString() in newlyAcquired)
                    activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                check(activity.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission })
            }
            val images = (if (mode == "gallery") chosen.take(1) else chosen).map(Uri::toString)
            check(save(options.copy(wallpaper = mode, images = images)))
            newlyAcquired.clear()
        } catch (e: Exception) {
            releaseUncommittedImageUris(newlyAcquired)
            message("Bildauswahl konnte nicht gespeichert werden; die bisherigen Bilder bleiben erhalten.")
            return
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        activity.application.registerActivityLifecycleCallbacks(lifecycle)
        resumed = activity.hasWindowFocus()
        lifecyclePaused = false
        synchronize()
    }
    override fun onDetachedFromWindow() {
        resumed = false
        stop()
        activity.application.unregisterActivityLifecycleCallbacks(lifecycle)
        super.onDetachedFromWindow()
    }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (ready && isAttachedToWindow && hasWindowFocus && !lifecyclePaused && !activity.isFinishing) { resumed = true; synchronize() }
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (ready && isAttachedToWindow) synchronize()
    }
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (ready && isAttachedToWindow) synchronize()
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            lastInput = SystemClock.elapsedRealtime()
            if (saving) { swallowing = true; wakeSaver() }
        }
        if (swallowing) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) swallowing = false
            return true
        }
        return super.dispatchTouchEvent(event)
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (saving && event.action == KeyEvent.ACTION_DOWN) { wakeSaver(); return true }
        lastInput = SystemClock.elapsedRealtime()
        return super.dispatchKeyEvent(event)
    }
    private fun synchronize() {
        val visible = ready && isAttachedToWindow && isShown && windowVisibility == VISIBLE && resumed && !activity.isFinishing
        if (visible && !active) {
            active = true
            io = Executors.newSingleThreadExecutor()
            lastInput = SystemClock.elapsedRealtime()
            lastMinute = Long.MIN_VALUE
            windowState = snapshotWindow()
            applyWindow()
            main.removeCallbacks(tick); main.post(tick)
        } else if (!visible) stop()
    }
    private fun stop() {
        active = false; generation++; wallpaperTicket++
        main.removeCallbacksAndMessages(null)
        cancellation?.cancel(); cancellation = null
        io?.shutdownNow(); io = null
        dataBusy = false; dataDirty = false; wallpaperKey = ""
        saving = false; saver.visibility = GONE
        stopSpeech()
        dialogs.toList().forEach(Dialog::dismiss)
        restoreWindow()
        restoreParents()
    }

    private fun readOptions(): DeskOptions = try { DeskPrefsCodec.decode(prefs.all) }
        catch (e: DeskDataException) { throw e }
        catch (e: Exception) { throw DeskDataException("Tischuhrdaten konnten nicht gelesen werden", e) }
    private fun save(value: DeskOptions): Boolean {
        val previous = options
        try {
            options = DeskPreferenceTransaction.save(value, { prefs.all }, ::writePrefs)
        } catch (e: Exception) {
            android.util.Log.e("S3Clock", "Tischuhrdaten konnten nicht gespeichert werden", e)
            message("Tischuhränderung konnte nicht gespeichert werden. Die gespeicherten Daten bitte prüfen und erneut versuchen.")
            return false
        }
        // Rendering is not part of the storage transaction: a committed reference keeps its grant.
        wallpaperKey = ""
        runCatching {
            renderOptions(); applyWindow()
            if (active) { loadWallpaper(); requestData(true) }
        }.onFailure { android.util.Log.e("S3Clock", "Gespeicherte Tischuhransicht nicht aktualisiert", it); message("Gespeichert; Tischuhr bitte erneut öffnen.") }
        releaseUnusedImageUris(previous.images)
        return true
    }
    private fun writePrefs(values: Map<String, Any?>): Boolean {
        val editor = prefs.edit().clear()
        for ((key, stored) in values) when (stored) {
            is String -> editor.putString(key, stored)
            is Boolean -> editor.putBoolean(key, stored)
            is Int -> editor.putInt(key, stored)
            is Long -> editor.putLong(key, stored)
            is Float -> editor.putFloat(key, stored)
            is Set<*> -> {
                check(stored.all { it is String }) { "Ungültige Tischuhr-Metadaten" }
                editor.putStringSet(key, stored.map { it as String }.toSet())
            }
            null -> editor.remove(key)
            else -> error("Ungültige Tischuhr-Metadaten")
        }
        return editor.commit()
    }
    private fun dp(v: Int) = ClockTheme.dp(activity, v)
    private fun releaseUnusedImageUris(previous: Collection<String>) {
        releaseUncommittedImageUris(previous)
    }
    private fun releaseUncommittedImageUris(candidates: Collection<String>) {
        if (candidates.isEmpty()) return
        val releasable = UriPermissionModel.releaseFromStores(candidates, { readOptions().images }) {
            AlarmStore(activity).all().flatMap { listOf(it.tone, it.smartTone) }
        }
        for (uri in releasable) runCatching {
            activity.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    private fun label(size: Float) = ClockTheme.text(activity, "", size).apply {
        gravity = Gravity.CENTER; setPadding(dp(4), dp(4), dp(4), dp(4)); setShadowLayer(dp(2).toFloat(), 1f, 1f, Color.BLACK)
    }
    private fun message(text: String) { if (!activity.isFinishing) Toast.makeText(activity, text, Toast.LENGTH_LONG).show() }
    private fun dialog(builder: AlertDialog.Builder): AlertDialog {
        val d = builder.create()
        dialogs += d
        d.setOnDismissListener { dialogs -= d; lastInput = SystemClock.elapsedRealtime() }
        d.show()
        return d
    }
    private fun iconButton(key: String, description: String, action: () -> Unit): View {
        val image = ClockTheme.drawable(activity, key)
        return if (image != null) ImageButton(activity).apply {
            setImageDrawable(image); scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = ClockTheme.drawable(activity, "cp_cradle_btn_background_night")
            layoutParams = LayoutParams(dp(52), dp(44)); contentDescription = description
            setOnClickListener { action() }
        } else ClockTheme.button(activity, description, action).apply { textSize = 11f }
    }
    private fun renderOptions() {
        val color = colors[options.color]
        listOf(dateLabel, alarmLabel, weatherLabel, monthTitle, eventLabel, saverDate, saverAlarm).forEach { it.setTextColor(color) }
        wallpaperLabel.setTextColor(0xffdddddd.toInt())
        face.analog = options.analog; face.ink = color; saverFace.ink = color
        face.layoutParams = LayoutParams(-1, dp(if (options.analog) 220 else 116))
        face.invalidate(); saverFace.invalidate()
        calendarBox.visibility = if (options.calendar) VISIBLE else GONE
        weatherLabel.visibility = if (options.weather) VISIBLE else GONE
        shortcutRow.visibility = if (options.shortcutsVisible) VISIBLE else GONE
        if (options.weather) weatherLabel.text = "Wetter: Launcher-Cache wird gelesen …"
        renderClockDate(ZonedDateTime.now())
        renderCalendar(); renderShortcuts()
    }
    private fun renderClockDate(now: ZonedDateTime) {
        val text = now.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM yyyy", Locale.GERMAN))
        dateLabel.text = text; saverDate.text = text
    }

    private fun chooseNight() {
        val values = listOf("auto", "day", "night")
        dialog(AlertDialog.Builder(activity).setTitle("Tag-/Nachtmodus")
            .setSingleChoiceItems(arrayOf("Automatisch (06–18 Uhr Tag)", "Tag", "Nacht"), values.indexOf(options.night)) { d, i ->
                save(options.copy(night = values[i])); d.dismiss()
            }.setNegativeButton("Abbrechen", null))
    }
    private fun settings() {
        val entries = arrayOf("Analog / Digital", "Hintergrund", "Kalender und Termine", "Anzeige und Verknüpfungen", "Verknüpfungen bearbeiten", "Uhrfarbe", "Helligkeit", "Bildschirmschoner", "Uhrzeit vorlesen (offline)", "Aktualisieren", "Kompatibilität")
        dialog(AlertDialog.Builder(activity).setTitle("Tischuhr").setItems(entries) { _, i ->
            when (i) {
                0 -> save(options.copy(analog = !options.analog))
                1 -> chooseWallpaper()
                2 -> calendarAction()
                3 -> displaySettings()
                4 -> editShortcuts()
                5 -> dialog(AlertDialog.Builder(activity).setTitle("Uhrfarbe").setSingleChoiceItems(arrayOf("Originalweiß", "Eisblau", "Hellgrün", "Bernstein", "Rosa"), options.color) { d, c -> save(options.copy(color = c)); d.dismiss() })
                6 -> brightness()
                7 -> saverSettings()
                8 -> speakTime()
                9 -> refresh()
                10 -> dialog(AlertDialog.Builder(activity).setTitle("Kompatibilität").setMessage("Dock-Lautsprecher, globales Audio-Routing, Samsung News, Standortwecker und Einschalten eines ausgeschalteten Telefons benötigen Samsung-Hardware oder privilegierte Dienste und sind hier nicht verfügbar.\n\nHelligkeit und Wachhalten gelten nur für dieses sichtbare Fenster. Automatisch bedeutet: Android-Systemhelligkeit, keine eigene Sensorsteuerung. Wetter liest ausschließlich den Launcher-Cache; keine Netzwerkabfrage. Kalenderdaten bleiben auf dem Gerät. Vorlesen benötigt eine bereits installierte Offline-Stimme; es werden keine Sprachdaten heruntergeladen.").setPositiveButton("OK", null))
            }
        }.setNegativeButton("Schließen", null))
    }
    private fun displaySettings() {
        val flags = booleanArrayOf(options.hideStatus, options.keepOn, options.shortcutsVisible, options.tintShortcuts, options.weather)
        dialog(AlertDialog.Builder(activity).setTitle("Anzeige")
            .setMultiChoiceItems(arrayOf("Statusleiste ausblenden", "Bildschirm wach halten", "Verknüpfungen anzeigen", "App-Symbole einfärben", "Wetter aus Launcher-Cache anzeigen"), flags) { _, i, value -> flags[i] = value }
            .setPositiveButton("Speichern") { _, _ -> save(options.copy(hideStatus = flags[0], keepOn = flags[1], shortcutsVisible = flags[2], tintShortcuts = flags[3], weather = flags[4])) }
            .setNegativeButton("Abbrechen", null))
    }
    private fun brightness() {
        val column = ClockTheme.column(activity).apply { setPadding(dp(18), dp(4), dp(18), dp(4)) }
        val auto = CheckBox(activity).apply { text = "Automatisch – Android-Systemeinstellung"; isChecked = options.brightness == -1 }
        val amount = label(16f)
        val slider = SeekBar(activity).apply { max = 99; progress = (if (options.brightness < 0) 50 else options.brightness) - 1; isEnabled = !auto.isChecked }
        fun update() { amount.text = "Nur dieses Fenster: ${slider.progress + 1} %" }
        update()
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, value: Int, user: Boolean) = update()
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })
        auto.setOnCheckedChangeListener { _, checked -> slider.isEnabled = !checked }
        column.addView(auto); column.addView(amount); column.addView(slider)
        dialog(AlertDialog.Builder(activity).setTitle("Helligkeit").setView(column).setPositiveButton("Speichern") { _, _ -> save(options.copy(brightness = if (auto.isChecked) -1 else slider.progress + 1)) }.setNegativeButton("Abbrechen", null))
    }
    private fun saverSettings() {
        val values = listOf(0, 1, 2, 5, 10)
        dialog(AlertDialog.Builder(activity).setTitle("Bildschirmschoner nach Inaktivität")
            .setSingleChoiceItems(arrayOf("Aus", "1 Minute", "2 Minuten", "5 Minuten", "10 Minuten"), values.indexOf(options.saverMinutes)) { d, i -> save(options.copy(saverMinutes = values[i])); d.dismiss() }
            .setPositiveButton("Jetzt starten") { _, _ -> enterSaver() }.setNegativeButton("Abbrechen", null))
    }
    private fun enterSaver() {
        if (!active) return
        saving = true; saver.visibility = VISIBLE; scroll.visibility = INVISIBLE
        saver.requestFocus(); saverFace.time = ZonedDateTime.now(); saverFace.invalidate()
        applyWindow()
    }
    private fun wakeSaver() {
        saving = false; saver.visibility = GONE; scroll.visibility = VISIBLE
        lastInput = SystemClock.elapsedRealtime(); applyWindow()
    }

    private data class WindowState(val flags: Int, val brightness: Float, val systemUi: Int, val statusVisible: Boolean)
    @Suppress("DEPRECATION") // API 26 compatibility; retain flag state as well as modern insets.
    private fun snapshotWindow(): WindowState {
        val w = activity.window
        val visible = if (Build.VERSION.SDK_INT >= 30) w.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.statusBars())
            ?: (w.attributes.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN == 0)
        else w.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN == 0 && w.attributes.flags and WindowManager.LayoutParams.FLAG_FULLSCREEN == 0
        return WindowState(w.attributes.flags, w.attributes.screenBrightness, w.decorView.systemUiVisibility, visible)
    }
    @Suppress("DEPRECATION")
    private fun applyWindow() {
        if (!active) return
        val w = activity.window
        val hidden = options.hideStatus || full || saving
        val mask = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN
        val flags = (if (options.keepOn || saving) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0) or (if (hidden) WindowManager.LayoutParams.FLAG_FULLSCREEN else 0)
        w.setFlags(flags, mask)
        w.attributes = w.attributes.apply { screenBrightness = if (saving) 0.02f else if (options.brightness == -1) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else options.brightness / 100f }
        if (Build.VERSION.SDK_INT >= 30) {
            if (hidden) w.insetsController?.hide(WindowInsets.Type.statusBars()) else w.insetsController?.show(WindowInsets.Type.statusBars())
        } else w.decorView.systemUiVisibility = if (hidden) w.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_FULLSCREEN else w.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN.inv()
        if (full || saving) {
            for (tag in listOf("clock_header", "clock_tabs")) {
                val parent = w.decorView.findViewWithTag<View>(tag) ?: continue
                if (!hiddenParents.containsKey(parent)) hiddenParents[parent] = parent.visibility
                parent.visibility = GONE
            }
        } else restoreParents()
        fullButton?.contentDescription = if (full) "Vollbild beenden" else "Vollbild einschalten"
    }
    @Suppress("DEPRECATION")
    private fun restoreWindow() {
        val old = windowState ?: return
        windowState = null
        val w = activity.window
        w.setFlags(old.flags, WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        w.attributes = w.attributes.apply { screenBrightness = old.brightness }
        if (Build.VERSION.SDK_INT >= 30) {
            if (old.statusVisible) w.insetsController?.show(WindowInsets.Type.statusBars()) else w.insetsController?.hide(WindowInsets.Type.statusBars())
        } else w.decorView.systemUiVisibility = (w.decorView.systemUiVisibility and View.SYSTEM_UI_FLAG_FULLSCREEN.inv()) or (old.systemUi and View.SYSTEM_UI_FLAG_FULLSCREEN)
        scroll.visibility = VISIBLE
    }
    private fun restoreParents() { hiddenParents.forEach { (view, visibility) -> view.visibility = visibility }; hiddenParents.clear() }

    private fun chooseWallpaper() {
        dialog(AlertDialog.Builder(activity).setTitle("Hintergrund")
            .setItems(arrayOf("Original – automatisch Tag/Nacht", "Original – Tag", "Original – Nacht", "Galeriebild auswählen", "Album: bis zu 20 Bilder auswählen (Minutenwechsel)", "Wie Startbildschirm")) { _, i ->
                when (i) {
                    0 -> save(options.copy(wallpaper = "default", night = "auto", images = emptyList()))
                    1 -> save(options.copy(wallpaper = "default", night = "day", images = emptyList()))
                    2 -> save(options.copy(wallpaper = "default", night = "night", images = emptyList()))
                    3, 4 -> {
                        runCatching {
                            val before = prefs.all.toMap()
                            DeskPrefsCodec.decode(before)
                            val mode = if (i == 4) "album" else "gallery"
                            try {
                                check(prefs.edit().putString("pendingPick", mode).commit())
                                check(prefs.all["pendingPick"] == mode)
                            } catch (e: Exception) {
                                runCatching { check(writePrefs(before) && prefs.all == before) }.onFailure { e.addSuppressed(it) }
                                throw e
                            }
                        }.getOrElse { message("Bildauswahl konnte nicht vorbereitet werden; die gespeicherten Daten bitte prüfen."); return@setItems }
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, i == 4).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                        runCatching { activity.startActivityForResult(intent, 420) }.onFailure { message("Kein Dokument-Bildanbieter verfügbar.") }
                    }
                    5 -> {
                        if (Build.VERSION.SDK_INT >= 33) dialog(AlertDialog.Builder(activity).setTitle("Startbildschirm-Hintergrund gesperrt")
                            .setMessage("Android 13 und neuer erlauben dieser App keinen verlässlichen Zugriff auf das tatsächliche Startbildschirmbild. Es wird der Originalhintergrund angezeigt, nicht fälschlich das Android-Standardbild. Wähle dieselbe Bilddatei über die Galerie. Animierte Live-Hintergründe können nicht übernommen werden.")
                            .setPositiveButton("Original verwenden") { _, _ -> save(options.copy(wallpaper = "home", images = emptyList())) }.setNegativeButton("Abbrechen", null))
                        else save(options.copy(wallpaper = "home", images = emptyList()))
                    }
                }
            }.setNegativeButton("Abbrechen", null))
    }
    private fun loadWallpaper() {
        if (!active) return
        val night = DeskTiming.night(options.night, ZonedDateTime.now().hour)
        val stockKey = if (night) "cp_cradle_bg_pm" else "cp_cradle_bg_am"
        // The S Duos provides one cradle_bg, not the S3's day/night variants.
        val stock = ClockTheme.drawable(activity, stockKey) ?: ClockTheme.drawable(activity, "cp_cradle_bg")
        val uri = if (options.images.isEmpty()) null else options.images[if (options.wallpaper == "album") DeskTiming.albumIndex(SystemClock.elapsedRealtime(), options.images.size) else 0]
        val key = "${options.wallpaper}:$stockKey:$uri"
        if (key == wallpaperKey) return
        wallpaperKey = key
        val ticket = ++wallpaperTicket
        val lifetime = generation
        backgroundImage.setImageDrawable(stock)
        wallpaperLabel.text = if (stock == null) "Originalgrafik fehlt" else ""
        if (options.wallpaper == "default") return
        if (options.wallpaper == "home" && Build.VERSION.SDK_INT >= 33) { wallpaperLabel.text = "Startbildschirm nicht zugänglich – Originalhintergrund"; return }
        wallpaperLabel.text = "Hintergrund wird geladen …"
        val mode = options.wallpaper
        io?.execute {
            val result = runCatching {
                if (mode == "home") {
                    val manager = WallpaperManager.getInstance(activity)
                    check(manager.wallpaperInfo == null) { "Live-Hintergrund nicht lesbar" }
                    requireNotNull(manager.drawable)
                } else BitmapDrawable(resources, decodeImage(Uri.parse(requireNotNull(uri))))
            }
            main.post {
                if (!active || generation != lifetime || wallpaperTicket != ticket) return@post
                result.onSuccess { image -> backgroundImage.setImageDrawable(image); wallpaperLabel.text = if (mode == "album") "Album · ${options.images.size} Bilder · Wechsel jede Minute" else if (mode == "home") "Startbildschirmbild" else "Galeriebild" }
                    .onFailure { wallpaperLabel.text = "Hintergrund nicht lesbar / Zugriff gesperrt – Originalhintergrund" }
            }
        }
    }
    private fun decodeImage(uri: Uri): Bitmap {
        val resolver = activity.contentResolver
        if (Build.VERSION.SDK_INT >= 28) return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            val scale = minOf(1f, 2048f / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
        val bitmap = resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) } ?: error("Bilddaten fehlen")
        val orientation = runCatching { resolver.openInputStream(uri).use { ExifInterface(requireNotNull(it)).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } }.getOrDefault(1)
        val matrix = Matrix().apply {
            when (orientation) {
                2 -> setScale(-1f, 1f); 3 -> setRotate(180f); 4 -> setScale(1f, -1f)
                5 -> { setRotate(90f); postScale(-1f, 1f) }; 6 -> setRotate(90f)
                7 -> { setRotate(270f); postScale(-1f, 1f) }; 8 -> setRotate(270f)
            }
        }
        return if (orientation in 2..8) Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true) else bitmap
    }

    private fun calendarAction() {
        if (options.calendar && options.calendarEvents && activity.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
            dialog(AlertDialog.Builder(activity).setTitle("Kalender").setItems(arrayOf("Datum wählen", "Heute", "Nur Monatskalender", "Kalender ausblenden")) { _, i ->
                when (i) { 0 -> datePicker(); 1 -> { manualDay = false; selectedDay = LocalDate.now(); calendarMonth = selectedDay.withDayOfMonth(1); renderCalendar(); requestData(true) }; 2 -> save(options.copy(calendarEvents = false)); 3 -> save(options.copy(calendar = false)) }
            }.setNegativeButton("Abbrechen", null))
            return
        }
        dialog(AlertDialog.Builder(activity).setTitle("Kalender und lokale Termine")
            .setMessage("Der Monatskalender benötigt keinen Zugriff. Für Termine braucht die Tischuhr deine Kalender-Leseberechtigung. Es werden nur lokale, sichtbare Kalender gelesen, keine Daten übertragen.")
            .setPositiveButton("Termine erlauben") { _, _ ->
                if (!save(options.copy(calendar = true, calendarEvents = true))) return@setPositiveButton
                if (activity.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED)
                    runCatching { activity.requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 421) }.onFailure { message("Kalender-Leseberechtigung konnte nicht angefragt werden.") }
                else requestData(true)
            }.setNeutralButton("Nur Monatskalender") { _, _ -> save(options.copy(calendar = true, calendarEvents = false)) }
            .setNegativeButton(if (options.calendar) "Ausblenden" else "Abbrechen") { _, _ -> if (options.calendar) save(options.copy(calendar = false)) })
    }
    private fun datePicker() {
        val d = DatePickerDialog(activity, { _, y, m, day -> manualDay = true; selectedDay = LocalDate.of(y, m + 1, day); calendarMonth = selectedDay.withDayOfMonth(1); renderCalendar(); requestData(true) }, selectedDay.year, selectedDay.monthValue - 1, selectedDay.dayOfMonth)
        dialogs += d; d.setOnDismissListener { dialogs -= d; lastInput = SystemClock.elapsedRealtime() }; d.show()
    }
    private fun changeMonth(delta: Long) { manualDay = true; calendarMonth = calendarMonth.plusMonths(delta); selectedDay = calendarMonth; renderCalendar(); requestData(true) }
    private fun renderCalendar() {
        if (!options.calendar) return
        monthTitle.text = calendarMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.GERMAN))
        daysBox.removeAllViews()
        val header = ClockTheme.row(activity)
        listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So").forEach { name -> header.addView(label(12f).apply { text = name }, LayoutParams(0, dp(28), 1f)) }
        daysBox.addView(header)
        for (week in DeskCalendar.monthCells(calendarMonth).chunked(7)) {
            val row = ClockTheme.row(activity)
            week.forEach { day -> row.addView(label(14f).apply {
                text = day?.toString() ?: ""; setPadding(0, 0, 0, 0); setTextColor(colors[options.color])
                if (day != null) {
                    val date = calendarMonth.withDayOfMonth(day)
                    if (date == selectedDay) setBackgroundColor(0x705fa8d8)
                    if (date == LocalDate.now()) typeface = android.graphics.Typeface.create(typeface, android.graphics.Typeface.BOLD)
                    setOnClickListener { manualDay = true; selectedDay = date; renderCalendar(); requestData(true) }
                    contentDescription = date.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM yyyy", Locale.GERMAN))
                }
            }, LayoutParams(0, dp(30), 1f)) }
            daysBox.addView(row)
        }
        eventLabel.text = if (!options.calendarEvents) "Termine ausgeblendet. Zum Erlauben tippen." else if (activity.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) "Termine werden gelesen …" else "Termine: keine Leseberechtigung. Zum Erlauben tippen."
    }
    private data class DeskData(val alarm: String, val events: String?, val weather: String?)
    private fun requestData(force: Boolean = false) {
        if (!active) return
        if (dataBusy) { if (force) dataDirty = true; return }
        dataBusy = true; dataDirty = false
        val lifetime = generation
        val snapshot = options
        val date = selectedDay
        val signal = CancellationSignal().also { cancellation = it }
        io?.execute {
            val alarm = runCatching {
                val now = System.currentTimeMillis()
                val zone = ZoneId.systemDefault()
                val next = AlarmStore(activity).all().filter { it.enabled }.mapNotNull { spec -> AlarmMath.next(spec, now, zone)?.let { spec to it } }.minByOrNull { it.second }
                if (next == null) "Kein nächster Wecker" else "Nächster Wecker: " + Instant.ofEpochMilli(next.second).atZone(zone).format(DateTimeFormatter.ofPattern("EEE, HH:mm", Locale.GERMAN)) + next.first.name.takeIf { it.isNotBlank() }?.let { " · ${it.take(100)}" }.orEmpty()
            }.getOrDefault("Weckerdaten nicht verfügbar")
            val events = if (snapshot.calendar && snapshot.calendarEvents) runCatching { readEvents(date, signal) }.getOrElse { if (it is SecurityException) "Termine: Leseberechtigung fehlt oder wurde entzogen." else "Kalenderanbieter nicht verfügbar." } else null
            val weather = if (snapshot.weather) runCatching { readWeather(signal) }.getOrElse { if (it is SecurityException) "Wetter nicht verfügbar: Launcher-Zugriff gesperrt." else "Wetter nicht verfügbar: kein lesbarer Launcher-Cache." } else null
            val result = DeskData(alarm, events, weather)
            main.post {
                if (!active || lifetime != generation) return@post
                dataBusy = false; cancellation = null
                alarmLabel.text = result.alarm; saverAlarm.text = result.alarm
                if (!dataDirty && date == selectedDay) result.events?.let { eventLabel.text = it }
                if (!dataDirty && options.weather) result.weather?.let { weatherLabel.text = it }
                if (dataDirty) requestData(true)
            }
        }
    }
    private fun readEvents(date: LocalDate, signal: CancellationSignal): String {
        if (activity.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return "Termine: keine Leseberechtigung. Zum Erlauben tippen."
        val zone = ZoneId.systemDefault()
        val local = DeskCalendar.window(date, zone)
        val utc = DeskCalendar.window(date, ZoneOffset.UTC)
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, minOf(local.first, utc.first)); ContentUris.appendId(builder, maxOf(local.second, utc.second))
        val lines = mutableListOf<String>()
        activity.contentResolver.query(builder.build(), arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY), "visible=1 AND eventStatus!=?", arrayOf(CalendarContract.Events.STATUS_CANCELED.toString()), "begin ASC", signal)?.use { cursor ->
            while (cursor.moveToNext() && lines.size < 6) {
                signal.throwIfCanceled()
                val begin = cursor.getLong(1); val end = cursor.getLong(2); val allDay = cursor.getInt(3) != 0
                if (!DeskCalendar.includes(begin, end, allDay, date, zone)) continue
                val whenText = if (allDay) "Ganztägig" else DateFormat.getTimeFormat(activity).format(java.util.Date(begin))
                lines += "$whenText · ${(cursor.getString(0) ?: "Ohne Titel").take(100)}"
            }
        } ?: return "Kalenderanbieter nicht verfügbar."
        val title = date.format(DateTimeFormatter.ofPattern("d. MMMM", Locale.GERMAN))
        return "$title\n" + if (lines.isEmpty()) "Keine Termine in sichtbaren lokalen Kalendern." else lines.joinToString("\n") + if (lines.size == 6) "\nAnzeige auf 6 Termine begrenzt." else ""
    }
    private fun readWeather(signal: CancellationSignal): String {
        signal.throwIfCanceled()
        val weather = WeatherBridge.read(activity)
        signal.throwIfCanceled()
        if (weather == null || weather.city.isBlank() || weather.temp !in -100..100)
            return "Wetter nicht verfügbar: Launcher-Cache fehlt oder Zugriff gesperrt."
        val stand = if (weather.updatedAt > 0) "Stand " + Instant.ofEpochMilli(weather.updatedAt).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.GERMAN)) else "Aktualität unbekannt"
        return "${weather.city.take(100)} · ${weather.temp} °C · ${weather.text.take(100)}\nLauncher-Cache · $stand"
    }

    private data class AppEntry(val id: String, val title: String)
    private fun shortcutTitle(id: String): String = runCatching { activity.packageManager.getActivityInfo(requireNotNull(ComponentName.unflattenFromString(id)), 0).loadLabel(activity.packageManager).toString() }.getOrDefault("App nicht verfügbar")
    private fun renderShortcuts() {
        shortcutRow.removeAllViews()
        if (!options.shortcutsVisible) return
        for ((index, id) in options.shortcuts.withIndex()) {
            val cell = ClockTheme.column(activity).apply { gravity = Gravity.CENTER; setPadding(dp(3), dp(6), dp(3), dp(6)) }
            val icon = ImageView(activity)
            val name = shortcutTitle(id)
            val drawable = runCatching { activity.packageManager.getActivityIcon(requireNotNull(ComponentName.unflattenFromString(id))) }.getOrNull()
            icon.setImageDrawable(drawable ?: activity.packageManager.defaultActivityIcon)
            if (options.tintShortcuts) icon.setColorFilter(colors[options.color], PorterDuff.Mode.SRC_ATOP)
            cell.addView(icon, LayoutParams(dp(40), dp(40)))
            cell.addView(label(11f).apply { text = name; maxLines = 2; setTextColor(colors[options.color]) }, LayoutParams(-1, -2))
            cell.contentDescription = "$name. Lange drücken zum Bearbeiten."
            cell.setOnClickListener { runCatching { activity.startActivity(Intent.makeMainActivity(requireNotNull(ComponentName.unflattenFromString(id)))) }.onFailure { message("App nicht verfügbar oder Start gesperrt. Lange drücken zum Ändern.") } }
            cell.setOnLongClickListener { shortcutMenu(index); true }
            shortcutRow.addView(cell, LayoutParams(0, -2, 1f))
        }
        if (options.shortcuts.size < 4) shortcutRow.addView(ClockTheme.button(activity, "+") { chooseApp(options.shortcuts.size) }.apply { contentDescription = "App-Verknüpfung hinzufügen" }, LayoutParams(0, dp(64), 1f))
    }
    private fun editShortcuts() {
        val names = options.shortcuts.map(::shortcutTitle).toMutableList()
        if (names.size < 4) names += "+ App hinzufügen"
        dialog(AlertDialog.Builder(activity).setTitle("Verknüpfungen bearbeiten").setItems(names.toTypedArray()) { _, i -> if (i == options.shortcuts.size) chooseApp(i) else shortcutMenu(i) }.setNegativeButton("Schließen", null))
    }
    private fun shortcutMenu(index: Int) {
        if (index !in options.shortcuts.indices) return
        dialog(AlertDialog.Builder(activity).setTitle(shortcutTitle(options.shortcuts[index])).setItems(arrayOf("App ersetzen", "Entfernen", "Nach links", "Nach rechts")) { _, action ->
            val list = options.shortcuts.toMutableList()
            when (action) {
                0 -> { chooseApp(index); return@setItems }
                1 -> list.removeAt(index)
                2, 3 -> { val dest = if (action == 2) index - 1 else index + 1; if (dest in list.indices) { val item = list.removeAt(index); list.add(dest, item) } }
            }
            save(options.copy(shortcuts = list))
        }.setNegativeButton("Abbrechen", null))
    }
    private fun chooseApp(index: Int) {
        if (!active) return
        val lifetime = generation
        io?.execute {
            val apps = runCatching { activity.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map {
                AppEntry(ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString(), it.loadLabel(activity.packageManager).toString())
            }.distinctBy { it.id }.sortedBy { it.title.lowercase(Locale.GERMAN) } }.getOrDefault(emptyList())
            main.post {
                if (!active || lifetime != generation) return@post
                if (apps.isEmpty()) { message("Keine sichtbaren Launcher-Apps gefunden. Paketabfragen können eingeschränkt sein."); return@post }
                val column = ClockTheme.column(activity)
                val search = EditText(activity).apply { hint = "Apps suchen"; isSingleLine = true }
                val list = ListView(activity)
                var shown = apps
                val adapter = ArrayAdapter(activity, android.R.layout.simple_list_item_1, shown.map { it.title })
                list.adapter = adapter
                column.addView(search); column.addView(list, LayoutParams(-1, dp(300)))
                val picker = dialog(AlertDialog.Builder(activity).setTitle("App auswählen").setView(column).setNegativeButton("Abbrechen", null))
                search.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        shown = apps.filter { it.title.contains(s.toString(), true) || it.id.contains(s.toString(), true) }
                        adapter.clear(); adapter.addAll(shown.map { it.title }); adapter.notifyDataSetChanged()
                    }
                    override fun afterTextChanged(s: Editable?) = Unit
                })
                list.setOnItemClickListener { _, _, position, _ ->
                    val item = shown[position]
                    if (item.id in options.shortcuts && options.shortcuts.getOrNull(index) != item.id) { message("Diese App ist bereits hinzugefügt."); return@setOnItemClickListener }
                    val saved = options.shortcuts.toMutableList()
                    if (index in saved.indices) saved[index] = item.id else if (saved.size < 4) saved += item.id
                    save(options.copy(shortcuts = saved)); picker.dismiss()
                }
            }
        }
    }

    private fun stopSpeech() { ttsTicket++; tts?.stop(); tts?.shutdown(); tts = null }
    private fun speakTime() {
        stopSpeech()
        val ticket = ttsTicket
        tts = runCatching { TextToSpeech(activity) { status -> main.post {
            if (!active || ticket != ttsTicket) return@post
            val engine = tts ?: return@post
            val voice = runCatching { engine.voices?.firstOrNull { !it.isNetworkConnectionRequired && it.locale.language == "de" && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) } }.getOrNull()
            if (status != TextToSpeech.SUCCESS || voice == null || engine.setVoice(voice) != TextToSpeech.SUCCESS) {
                message("Keine installierte deutsche Offline-Sprachausgabe verfügbar."); stopSpeech(); return@post
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { main.post { if (ticket == ttsTicket) stopSpeech() } }
                @Deprecated("Android legacy callback") override fun onError(id: String?) { main.post { if (ticket == ttsTicket) { message("Offline-Sprachausgabe fehlgeschlagen."); stopSpeech() } } }
            })
            val text = "Es ist " + DateFormat.getTimeFormat(activity).format(java.util.Date()) + " Uhr."
            if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "desk-time") != TextToSpeech.SUCCESS) { message("Offline-Sprachausgabe konnte nicht gestartet werden."); stopSpeech() }
        } } }.onFailure { message("Sprachausgabe-Dienst nicht verfügbar oder Zugriff gesperrt.") }.getOrNull()
    }

    /** Firmware digits: 54/54/20/54/54 dp, 65 dp high in cradle_digital_clock_tab.xml. */
    private inner class DeskFace(private val small: Boolean) : View(activity) {
        var time: ZonedDateTime = ZonedDateTime.now()
        var analog = false
        var ink = Color.WHITE
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val digitCache = mutableMapOf<String, Drawable?>()
        private fun asset(key: String) = digitCache.getOrPut(key) { ClockTheme.drawable(activity, key)?.mutate() }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            if (analog && !small) { drawAnalog(canvas); return }
            val twentyFour = DateFormat.is24HourFormat(activity)
            val digits = DeskTiming.digital(time.hour, time.minute, twentyFour)
            val referenceWidth = if (twentyFour) 236f else 278f
            val scale = minOf(width / referenceWidth, height / 86f)
            canvas.save(); canvas.translate((width - referenceWidth * scale) / 2, (height - 65f * scale) / 2); canvas.scale(scale, scale)
            var x = 0f
            digits.forEach { ch ->
                val w = if (ch == ':') 20 else 54
                if (ch != ' ') {
                    val key = if (ch == ':') "cp_dask_cradle_${if (small) "s_" else ""}colon" else "cp_dask_cradle_${if (small) "s_" else ""}num_0$ch"
                    val image = asset(key)
                    if (image != null) {
                        image.setBounds(x.toInt(), 0, (x + w).toInt(), 65)
                        image.colorFilter = if (ink == Color.WHITE) null else PorterDuffColorFilter(ink, PorterDuff.Mode.MULTIPLY)
                        image.alpha = if (small) 155 else 255
                        image.draw(canvas)
                    } else {
                        paint.color = ink; paint.alpha = if (small) 155 else 255; paint.textSize = 62f; paint.typeface = ClockTheme.font(activity)
                        canvas.drawText(ch.toString(), x, 58f, paint)
                    }
                }
                x += w
            }
            if (!twentyFour) { paint.color = ink; paint.alpha = if (small) 155 else 220; paint.textSize = 16f; paint.typeface = ClockTheme.font(activity); canvas.drawText(if (time.hour < 12) "AM" else "PM", 241f, 54f, paint) }
            canvas.restore()
        }
        private fun drawAnalog(canvas: Canvas) {
            val radius = minOf(width, height) * .43f
            canvas.save(); canvas.translate(width / 2f, height / 2f)
            paint.alpha = 255; paint.style = Paint.Style.FILL; paint.color = 0x70202a34
            canvas.drawCircle(0f, 0f, radius, paint)
            paint.color = ink; paint.strokeWidth = dp(1).toFloat(); paint.style = Paint.Style.STROKE
            canvas.drawCircle(0f, 0f, radius, paint)
            for (i in 0 until 60) {
                canvas.save(); canvas.rotate(i * 6f)
                paint.strokeWidth = dp(if (i % 5 == 0) 2 else 1).toFloat()
                canvas.drawLine(0f, -radius * (if (i % 5 == 0) .82f else .93f), 0f, -radius * .98f, paint)
                canvas.restore()
            }
            paint.style = Paint.Style.FILL; paint.textAlign = Paint.Align.CENTER; paint.textSize = radius * .19f; paint.typeface = ClockTheme.font(activity)
            canvas.drawText("12", 0f, -radius * .58f, paint); canvas.drawText("3", radius * .67f, paint.textSize / 3, paint)
            canvas.drawText("6", 0f, radius * .76f, paint); canvas.drawText("9", -radius * .67f, paint.textSize / 3, paint)
            fun hand(angle: Float, length: Float, thickness: Int, color: Int) {
                canvas.save(); canvas.rotate(angle); paint.color = color; paint.strokeWidth = dp(thickness).toFloat(); paint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(0f, radius * .12f, 0f, -radius * length, paint); canvas.restore()
            }
            hand((time.hour % 12) * 30f + time.minute / 2f, .48f, 5, ink)
            hand(time.minute * 6f + time.second / 10f, .72f, 3, ink)
            hand(time.second * 6f, .78f, 1, 0xff7fceff.toInt())
            paint.color = ink; canvas.drawCircle(0f, 0f, dp(4).toFloat(), paint)
            paint.textAlign = Paint.Align.LEFT; canvas.restore()
        }
    }
}
