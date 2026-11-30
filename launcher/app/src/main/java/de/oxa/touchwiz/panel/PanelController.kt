package de.oxa.touchwiz.panel

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.Toast
import de.oxa.touchwiz.theme.TwPrefs
import kotlin.math.abs

/**
 * Fenster des S3-Benachrichtigungsfelds als Bedienungshilfen-Overlay zwischen Status- und
 * Navigationsleiste. Das Feld gleitet unter der S3-Statusleiste hervor und folgt dem Finger
 * (PanelView-Verhalten von SystemUI 4.3). Ein Fenster existiert nur, solange das Feld sichtbar ist.
 */
class PanelController(private val service: AccessibilityService) : NotificationPanelView.Host {

    private val wm = service.getSystemService(WindowManager::class.java)
    private val density = service.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(service).scaledTouchSlop
    private val flingThreshold = 500f * density

    private var root: FrameLayout? = null
    private var panel: NotificationPanelView? = null
    private var expanded = 0f
    private var anim: ValueAnimator? = null
    private var tracking = false
    private var fromHandle = false
    private var downRawY = 0f
    private var startExpanded = 0f
    private var moved = false
    private var multi = false
    private var vt: VelocityTracker? = null

    val isOpen: Boolean get() = root != null

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = closeNow()
    }

    init {
        service.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_EXPORTED)
    }

    fun destroy() {
        closeNow()
        runCatching { service.unregisterReceiver(screenOff) }
    }

    /** Eigenes Feld nur, wenn eingeschaltet und der Benachrichtigungszugriff verbunden ist. */
    val enabled: Boolean get() = TwPrefs(service).s3Panel && PanelNotifications.connected

    private var openedAt = 0L

    /** Zuletzt gesehene Vordergrund-Activity ("paket/klasse") und die beim Öffnen. */
    private var foreground: String? = null
    private var foregroundAtOpen: String? = null

    /**
     * Fensterwechsel (TYPE_WINDOW_STATE_CHANGED): Das Feld schließt nur, wenn wirklich eine andere
     * Activity nach vorn kommt (wie SystemUI bei App-Start/Home). Bereichswechsel innerhalb einer App,
     * Tastatur, Lautstärke, Heads-up und das eigene Feld lassen es offen.
     */
    fun onForegroundChanged(pkg: String?, cls: String?, windowId: Int, contentChanges: Int) {
        if (pkg == null || cls == null || contentChanges != 0) return
        if (pkg == "com.android.systemui") return
        if (pkg == service.packageName && cls != "de.oxa.touchwiz.MainActivity") return
        val w = runCatching { service.windows.firstOrNull { it.id == windowId } }.getOrNull() ?: return
        if (w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) return
        val key = "$pkg/$cls"
        foreground = key
        if (root == null || tracking || anim != null) return
        if (android.os.SystemClock.uptimeMillis() - openedAt < 600L) return
        if (key == foregroundAtOpen) return
        android.util.Log.d("S3Panel", "schließen: Vordergrund $foregroundAtOpen -> $key")
        closeNow()
    }

    // ------------------------------------------------------------------ Fenster

    private fun fullHeight(): Float {
        root?.let { r -> (r.height - r.paddingTop - r.paddingBottom).takeIf { r.height > 0 && it > 0 }?.let { return it.toFloat() } }
        val m = wm.currentWindowMetrics
        val i = m.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        return (m.bounds.height() - i.top - i.bottom).toFloat().coerceAtLeast(1f)
    }

    private fun ensureWindow(): Boolean {
        if (root != null) return true
        val r = FrameLayout(service)
        r.clipChildren = true
        val p = NotificationPanelView(service, this)
        r.addView(p, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // Das Feld gleitet unter der Statusleiste hervor (S3-Leiste bleibt sichtbar), unten bis zur Navigationsleiste.
        r.clipToPadding = true
        r.setOnApplyWindowInsetsListener { v, insets ->
            val top = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            val bottom = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
            v.setPadding(0, top, 0, bottom)
            insets
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "S3NotificationPanel"
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }
        if (runCatching { wm.addView(r, lp) }.isFailure) return false
        root = r
        panel = p
        openedAt = android.os.SystemClock.uptimeMillis()
        foregroundAtOpen = foreground
        p.translationY = -fullHeight()
        p.onShown()
        r.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (!tracking && anim == null) apply(expanded) }
        return true
    }

    private fun removeWindow() {
        val r = root ?: return
        panel?.onHidden()
        runCatching { wm.removeViewImmediate(r) }
        root = null
        panel = null
        expanded = 0f
    }

    private fun apply(e: Float) {
        val h = fullHeight()
        expanded = e.coerceIn(0f, h)
        panel?.translationY = expanded - h
    }

    // ------------------------------------------------------------------ Öffnen/Schließen

    fun open() {
        if (!ensureWindow()) return
        animateTo(true)
    }

    override fun collapse() {
        if (root == null) return
        animateTo(false)
    }

    fun closeNow() {
        anim?.cancel()
        anim = null
        tracking = false
        removeWindow()
    }

    private fun animateTo(open: Boolean, velocity: Float = 0f) {
        anim?.cancel()
        val h = fullHeight()
        val target = if (open) h else 0f
        val dist = abs(target - expanded)
        if (dist < 1f) {
            apply(target)
            if (!open) removeWindow()
            return
        }
        val speed = maxOf(abs(velocity), 2500f * density)
        val dur = (dist / speed * 1000f).toLong().coerceIn(120L, 350L)
        anim = ValueAnimator.ofFloat(expanded, target).apply {
            duration = dur
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { apply(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (anim === animation) anim = null
                    if (!cancelled && !open) removeWindow()
                }
            })
            start()
        }
    }

    // ------------------------------------------------------------------ Ziehen

    /** Berührung auf der S3-Statusleiste (Overlay oder Launcher). */
    fun onBarTouch(e: MotionEvent): Boolean = track(e, handle = false)

    override fun handleTouch(e: MotionEvent): Boolean = track(e, handle = true)

    private fun track(e: MotionEvent, handle: Boolean): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                anim?.cancel()
                anim = null
                tracking = true
                fromHandle = handle
                downRawY = e.rawY
                startExpanded = if (handle) fullHeight() else expanded
                moved = false
                multi = false
                vt?.recycle()
                vt = VelocityTracker.obtain().also { it.addMovement(e) }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (!fromHandle && root == null) {
                // Zwei Finger: Android-Schnelleinstellungen (Ausweg zum System-Feld).
                multi = true
                tracking = false
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking || multi) return true
                vt?.addMovement(e)
                val dy = e.rawY - downRawY
                if (!moved && abs(dy) > slop) moved = true
                if (moved) {
                    if (!fromHandle && dy > 0 && !ensureWindow()) return true
                    if (root != null) apply(startExpanded + dy)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!tracking) return true
                tracking = false
                vt?.addMovement(e)
                vt?.computeCurrentVelocity(1000)
                val vy = vt?.yVelocity ?: 0f
                vt?.recycle()
                vt = null
                if (multi) return true
                when {
                    // Antippen der Leiste öffnet; Antippen des Griffs schließt.
                    !moved && e.actionMasked == MotionEvent.ACTION_UP -> if (fromHandle) collapse() else open()
                    root == null -> Unit
                    // Über fremden Apps übernimmt SystemUI den Zug von oben (pilferPointers → CANCEL):
                    // Ziehen nach unten trotzdem als Öffnen werten und das System-Feld wieder schließen.
                    e.actionMasked == MotionEvent.ACTION_CANCEL && !fromHandle && expanded > 0f -> {
                        animateTo(true)
                        dismissSystemShade()
                    }
                    e.actionMasked == MotionEvent.ACTION_CANCEL -> animateTo(expanded > fullHeight() / 2f)
                    else -> animateTo(PanelModel.settleOpen(expanded, fullHeight(), vy, flingThreshold), vy)
                }
            }
        }
        return true
    }

    /**
     * System-Feld erscheint. Kurz nach unserem Herunterziehen hat SystemUI den Zug mitgenommen:
     * dann bleibt das S3-Feld und das System-Feld wird geschlossen. Sonst (zwei Finger, bewusst
     * geöffnet) schließt das S3-Feld.
     */
    fun onSystemShade() {
        if (root == null) return
        if (android.os.SystemClock.uptimeMillis() - openedAt < 2000L && !multi) {
            dismissSystemShade()
        } else {
            closeNow()
        }
    }

    private fun dismissSystemShade() {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        for (d in longArrayOf(80L, 350L)) h.postDelayed({
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        }, d)
    }

    // ------------------------------------------------------------------ Host

    override fun launch(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            service.startActivity(intent)
            closeNow()
        } catch (_: ActivityNotFoundException) {
            hint("Diese Einstellung ist auf diesem Gerät nicht verfügbar.")
        } catch (_: SecurityException) {
            hint("Diese Einstellung ist auf diesem Gerät nicht verfügbar.")
        }
    }

    override fun sendIntent(pi: PendingIntent) {
        val opts: Bundle? = if (Build.VERSION.SDK_INT >= 34) {
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
            else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
        } else null
        runCatching { pi.send(service, 0, null, null, null, null, opts) }
        closeNow()
    }

    override fun globalAction(action: Int) {
        closeNow()
        service.performGlobalAction(action)
    }

    override fun hint(text: String) {
        Toast.makeText(service, text, Toast.LENGTH_LONG).show()
    }

    companion object {
        /** Aktiver Controller des laufenden Overlay-Dienstes (für den Launcher). */
        @Volatile var current: PanelController? = null
    }
}
