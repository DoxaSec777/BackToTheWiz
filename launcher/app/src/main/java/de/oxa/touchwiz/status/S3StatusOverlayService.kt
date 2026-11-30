package de.oxa.touchwiz.status

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Point
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import de.oxa.touchwiz.panel.PanelController

/**
 * Systemweite S3-Statusleiste: zeichnet die Leiste als Bedienungshilfen-Overlay exakt über die
 * Statusleiste des Systems. Berührungen gehen durch (Herunterziehen öffnet weiter die normalen
 * Benachrichtigungen). Ausgeblendet, wenn das System seine Leiste versteckt (Vollbild, eigene
 * TouchWiz-Leiste im Launcher) oder die Benachrichtigungsleiste bzw. der Sperrbildschirm offen ist.
 * Liest keine Fensterinhalte, nur Fenstertyp, Titel und Lage.
 */
class S3StatusOverlayService : AccessibilityService() {

    private var bar: S3StatusBarView? = null
    private var barH = 0
    private var shown = false
    private val displaySize = Point()
    private var observedRotation = -1
    private var observedStatusHeight = 0
    private var panel: PanelController? = null
    private var touchable = false
    /** Benachrichtigungszugriff verbunden/getrennt → Berührungsmodus der Leiste neu bestimmen. */
    private val touchModeListener: () -> Unit = { updateTouchMode() }

    @Suppress("DEPRECATION")
    private fun refreshDisplay(): Boolean {
        val display = bar?.display ?: getSystemService(WindowManager::class.java).defaultDisplay
        if (display.rotation != observedRotation) {
            observedRotation = display.rotation
            observedStatusHeight = 0
        }
        display.getRealSize(displaySize)
        return displaySize.x > displaySize.y
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val wm = getSystemService(WindowManager::class.java)
        barH = statusBarHeight(wm)
        if (barH <= 0) return
        val pc = PanelController(this)
        panel = pc
        PanelController.current = pc
        de.oxa.touchwiz.panel.PanelNotifications.addListener(touchModeListener)
        val v = S3StatusBarView(this)
        v.setOnTouchListener { _, e -> if (touchable) pc.onBarTouch(e) else false }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            barH,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            title = "S3StatusBar"
        }
        if (Build.VERSION.SDK_INT >= 30) {
            wm.currentWindowMetrics.windowInsets.displayCutout?.boundingRects
                ?.firstOrNull { it.top == 0 }?.let { v.cutout = Rect(it) }
        }
        runCatching { wm.addView(v, lp) }.onSuccess {
            bar = v
            v.setOnApplyWindowInsetsListener { _, insets ->
                updateGeometry(insets)
                insets
            }
            shown = true
            updateGeometry()
            evaluate()
            updateTouchMode()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        observedStatusHeight = 0
        panel?.closeNow()
        bar?.post {
            updateGeometry(forceLayout = true)
            bar?.requestApplyInsets()
            evaluate()
        }
    }

    /** Services überleben Rotation: Höhe und Aussparung dürfen nicht vom Start eingefroren bleiben. */
    private fun updateGeometry(insets: WindowInsets? = null, forceLayout: Boolean = false) {
        val v = bar ?: return
        val wm = getSystemService(WindowManager::class.java)
        val landscape = refreshDisplay()
        val current = if (Build.VERSION.SDK_INT >= 30) insets ?: wm.currentWindowMetrics.windowInsets else null
        val newHeight = current?.let {
            StatusBarGeometry.height(it.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top,
                it.displayCutout?.safeInsetTop ?: 0, observedStatusHeight, landscape)
        } ?: statusBarHeight(wm)
        if (newHeight <= 0) return
        v.cutout = current?.displayCutout?.boundingRects
            ?.firstOrNull { it.top < newHeight && it.bottom > 0 }?.let { Rect(it) }
        val lp = v.layoutParams as WindowManager.LayoutParams
        if (forceLayout || lp.height != newHeight) {
            barH = newHeight
            lp.height = newHeight
            wm.updateViewLayout(v, lp)
        }
        v.invalidate()
    }

    private fun statusBarHeight(wm: WindowManager): Int {
        if (Build.VERSION.SDK_INT >= 30) {
            val i = wm.currentWindowMetrics.windowInsets
            return StatusBarGeometry.height(
                i.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top,
                i.displayCutout?.safeInsetTop ?: 0,
                observedStatusHeight, refreshDisplay(),
            )
        }
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id != 0) resources.getDimensionPixelSize(id) else 0
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> evaluate()
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                panel?.onForegroundChanged(event.packageName?.toString(), event.className?.toString(), event.windowId, event.contentChangeTypes)
                evaluate()
            }
        }
    }

    /** Sichtbar, solange die System-Statusleiste sichtbar und die Benachrichtigungsleiste zu ist. */
    private fun evaluate() {
        val v = bar ?: return
        val list = runCatching { windows }.getOrDefault(emptyList())
        refreshDisplay()
        val screenH = displaySize.y
        val screenW = displaySize.x
        var statusBar = false
        var shade = false
        var candidateHeight = 0
        var namedStatus = false
        val r = Rect()
        for (w in list) {
            if (w.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
            w.getBoundsInScreen(r)
            val title = w.title?.toString().orEmpty()
            if (r.top <= 0 && r.bottom > 0 && r.width() > screenW/2 && r.height() in 1..(screenH/3)) {
                if (title.equals("StatusBar",true)) {
                    candidateHeight = r.height()
                    namedStatus = true
                    statusBar = true
                } else if (title.isEmpty() && !namedStatus && (candidateHeight==0 || r.height()<candidateHeight)) {
                    candidateHeight = r.height()
                    statusBar = true
                }
            }
            if (title.equals("StatusBar", true) || (r.top <= 0 && r.height() in 1..barH + 4)) statusBar = true
            // Im Querformat ist die Navigation rechts ein hohes, schmales Systemfenster, keine Shade.
            if (title.contains("NotificationShade", true) ||
                (r.top <= 0 && r.height() > screenH / 2 && r.width() > screenW / 2)
            ) shade = true
            if (DEBUG) Log.d(TAG, "window type=${w.type} title=$title bounds=$r")
        }
        if (candidateHeight>0 && candidateHeight!=observedStatusHeight) {
            observedStatusHeight = candidateHeight
            updateGeometry(forceLayout = true)
        }
        val show = statusBar && !shade
        if (shade) panel?.onSystemShade()
        updateTouchMode()
        if (show != shown) {
            shown = show
            v.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
        }
    }

    /**
     * Mit eigenem S3-Feld nimmt die Leiste Berührungen an (Herunterziehen öffnet das S3-Feld,
     * zwei Finger das System-Feld); sonst gehen Berührungen wie bisher an die System-Leiste.
     */
    private fun updateTouchMode() {
        val v = bar ?: return
        val want = panel?.enabled == true
        if (want == touchable) return
        touchable = want
        val lp = v.layoutParams as? WindowManager.LayoutParams ?: return
        lp.flags = if (want) lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { getSystemService(WindowManager::class.java).updateViewLayout(v, lp) }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        de.oxa.touchwiz.panel.PanelNotifications.removeListener(touchModeListener)
        panel?.destroy()
        if (PanelController.current === panel) PanelController.current = null
        panel = null
        bar?.let { b -> runCatching { getSystemService(WindowManager::class.java).removeView(b) } }
        bar = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "S3StatusOverlay"
        private const val DEBUG = false
    }
}
