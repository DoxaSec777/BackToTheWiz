package de.oxa.touchwiz

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import de.oxa.touchwiz.apps.AppEntry
import de.oxa.touchwiz.apps.AppRepo
import de.oxa.touchwiz.apps.IconLoader
import de.oxa.touchwiz.core.Item
import de.oxa.touchwiz.core.LauncherModel
import de.oxa.touchwiz.core.Profile
import de.oxa.touchwiz.core.TwCore
import de.oxa.touchwiz.theme.TwPrefs
import de.oxa.touchwiz.ui.*
import de.oxa.touchwiz.widgets.WidgetFrame
import java.io.File

/** Real, dependency-free UI regression checks; emulator-only runner selected explicitly. */
class SduosStyleChecks(private val instrumentation: Instrumentation) {
    private var group = "dock"
    private var passed = 0


    private fun check(value: Boolean, name: String) {
        if (!value) throw AssertionError(name)
        passed++
    }

    fun run(group: String) {
        this.group = group
        val result = Bundle()
        try {
            if (group == "menus") {
                menuChecks()
            } else if (group == "chrome") {
                chromeChecks()
            } else if (group == "layers") {
                layerChecks()
            } else {
                onUi {
                    when (group) {
                        "dock" -> dockChecks()
                        "drawer" -> drawerChecks()
                        "empty" -> emptyChecks()
                        "indicator" -> indicatorChecks()
                        "weather" -> weatherPlaceholderChecks()
                        else -> error("Unknown S Duos check group: $group")
                    }
                }
            }
            result.putString("stream", "SduosStyleChecks[$group]: $passed assertions passed\n")
            result.putInt("passed", passed)
            instrumentation.finish(-1, result)
        } catch (e: Throwable) {
            result.putString("stream", "FAIL[$group]: $e\n")
            instrumentation.finish(0, result)
        }
    }

    /**
     * Geometry and colours measured on the user's real GT-S7562 (480 px wide) screenshots:
     * dialog window 304/320 of width, rows 72/480, title gradient, body #1D2E3C,
     * section #80BEBEBE over body, background dimmed to 40 %; options panel 413/480 wide,
     * centred, flush with the visible bottom, neutral #313131 rows of 72/480.
     */
    private fun chromeChecks() {
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        instrumentation.waitForIdleSync()
        android.os.SystemClock.sleep(1200)
        val density = activity.resources.displayMetrics.density
        val screenW = activity.resources.displayMetrics.widthPixels.toFloat()
        fun near(actual: Float, expected: Float, tolerance: Float) = kotlin.math.abs(actual - expected) <= tolerance
        fun avg(bitmap: android.graphics.Bitmap, cx: Int, cy: Int, r: Int = 4): IntArray {
            var red = 0; var green = 0; var blue = 0; var n = 0
            for (y in cy - r..cy + r) for (x in cx - r..cx + r) {
                val c = bitmap.getPixel(x.coerceIn(0, bitmap.width - 1), y.coerceIn(0, bitmap.height - 1))
                red += Color.red(c); green += Color.green(c); blue += Color.blue(c); n++
            }
            return intArrayOf(red / n, green / n, blue / n)
        }
        fun color(actual: IntArray, expected: IntArray, tolerance: Int) = (0..2).all { kotlin.math.abs(actual[it] - expected[it]) <= tolerance }
        fun node(label: String): Pair<android.graphics.Rect, android.graphics.Rect> {
            automation.waitForIdle(150, 5000)
            for (window in automation.windows) {
                val root = window.root ?: continue
                val found = root.findAccessibilityNodeInfosByText(label).firstOrNull { (it.text ?: it.contentDescription)?.toString() == label }
                    ?: run {
                        fun walk(n: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo? {
                            if (n.contentDescription?.toString() == label || n.text?.toString() == label) return n
                            for (i in 0 until n.childCount) n.getChild(i)?.let { c -> walk(c)?.let { return it } }
                            return null
                        }
                        walk(root)
                    }
                if (found != null) {
                    val b = android.graphics.Rect(); found.getBoundsInScreen(b)
                    val w = android.graphics.Rect(); window.getBoundsInScreen(w)
                    return b to w
                }
            }
            error("No accessible node $label")
        }

        val before = automation.takeScreenshot() ?: error("No screenshot before dialog")
        onUi { activity.onEmptyLongPress(0) }
        android.os.SystemClock.sleep(700)
        val dialogShot = automation.takeScreenshot() ?: error("No dialog screenshot")
        val (title, dialogWindow) = node("Home-Bildschirm")
        val (firstRow, _) = node("Festlegen für")
        val (section, _) = node("Elemente hinzufügen")
        check(near(dialogWindow.width() / screenW, 304f / 320f, 0.02f), "dialog window has the S Duos 304/320 width")
        check(near(firstRow.height() / screenW, 72f / 480f, 0.012f), "dialog rows have S Duos 72/480 proportion")
        val outside = intArrayOf((screenW * 0.5f).toInt(), (dialogWindow.top - 30 * density).toInt().coerceAtLeast(1))
        val b0 = avg(before, outside[0], outside[1], 8); val b1 = avg(dialogShot, outside[0], outside[1], 8)
        check((0..2).all { b0[it] < 25 || near(b1[it].toFloat() / b0[it], 0.40f, 0.07f) }, "background is dimmed to 40 % like the S Duos (got ${b1.toList()} from ${b0.toList()})")
        val titleColor = avg(dialogShot, title.right - (24 * density).toInt(), title.centerY())
        check(color(titleColor, intArrayOf(66, 95, 118), 22), "title bar uses S Duos blue-grey gradient, not S3 cyan (got ${titleColor.toList()})")
        val bodyColor = avg(dialogShot, firstRow.right - (24 * density).toInt(), firstRow.centerY())
        check(color(bodyColor, intArrayOf(29, 46, 60), 10), "dialog body is S Duos #1D2E3C (got ${bodyColor.toList()})")
        val sectionColor = avg(dialogShot, section.right - (24 * density).toInt(), section.centerY(), 2)
        check(color(sectionColor, intArrayOf(108, 116, 123), 14), "section bar is #80BEBEBE over body (got ${sectionColor.toList()})")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        android.os.SystemClock.sleep(400)

        onUi {
            val home = views(activity.window.decorView).filterIsInstance<HomeScreen>().single()
            check(views(home).single { it.contentDescription == "Menü" }.performLongClick(), "options popup opens")
        }
        android.os.SystemClock.sleep(600)
        val optionsShot = automation.takeScreenshot() ?: error("No options screenshot")
        val (edit, popupWindow) = node("Seite bearbeiten")
        val frame = android.graphics.Rect()
        onUi { activity.window.decorView.getWindowVisibleDisplayFrame(frame) }
        val visibleWidth = popupWindow.width() - 16f * density
        check(near(visibleWidth / screenW, 413f / 480f, 0.02f), "options panel has S Duos 413/480 width (got ${visibleWidth / screenW})")
        check(kotlin.math.abs((popupWindow.left - frame.left) - (frame.right - popupWindow.right)) <= 3, "options panel is horizontally centred")
        check(kotlin.math.abs(popupWindow.bottom - frame.bottom) <= 3, "options panel sits flush on the visible bottom edge")
        check(near(edit.height() / screenW, 72f / 480f, 0.012f), "options rows have S Duos 72/480 proportion")
        val panelColor = avg(optionsShot, edit.right - (24 * density).toInt(), edit.centerY())
        check(color(panelColor, intArrayOf(49, 49, 49), 8), "options panel is neutral S Duos grey, not S3 blue-grey (got ${panelColor.toList()})")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        android.os.SystemClock.sleep(300)
    }

    private fun dockChecks() {
        check(HomeScreen.MENU_SLOT == 4, "S Duos menu occupies the rightmost dock slot, not the centre")
        val ctx = instrumentation.targetContext
        val p = Profile.parse(TwCore.computeProfile(360f, 640f, 25f, 0f, 4, 5))
        val icons = IconLoader(ctx, TwPrefs(ctx))
        val file = File(ctx.cacheDir, "sduos-style-dock-check.json")
        file.delete()
        val model = LauncherModel.open(file, 4, 4)
        try {
            val home = HomeScreen(ctx, p, icons, AppRepo(ctx), object : HomeScreen.Listener {
                override fun onLaunch(entry: AppEntry) {}
                override fun onItemLongPress(item: Item, view: View) {}
                override fun onFolderOpen(folder: Item) {}
                override fun onEmptyLongPress(page: Int) {}
                override fun onDrawerRequested() {}
                override fun onPinchIn() {}
                override fun widgetView(item: Item): WidgetFrame = error("No widget in this test")
            })
            home.render(model)
            val density = ctx.resources.displayMetrics.density
            val width = (p.width * density).toInt()
            val height = (p.height * density).toInt()
            home.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            home.layout(0, 0, width, height)
            val dock = (0 until home.childCount).map(home::getChildAt).filterIsInstance<LinearLayout>().single()
            check(dock.childCount == 5, "four user slots plus menu remain present")
            check(dock.getChildAt(4).contentDescription == "Menü", "menu view is actually rendered at the right edge")
            check(dock.background == null || dock.background.alpha == 0, "no artificial dock strip obscures the original wallpaper")
            val info = DragInfo(DragSource.DRAWER, -1, "app", "test/.Activity", 1, 1)
            val y = (p.hotseatTop + 20f) * density
            for (slot in 0..3) {
                val x = width * (slot + .5f) / 5f
                check(home.dropTargetAt(x, y, x, y, info) == DropTarget.Dock(slot), "visible dock position $slot maps to logical slot $slot")
                val rect = home.targetRect(DropTarget.Dock(slot), 1, 1)!!
                check(kotlin.math.abs(rect.centerX() - x) <= 1f, "drop outline agrees with dock slot $slot")
            }
            val menuX = width * .9f
            check(home.dropTargetAt(menuX, y, menuX, y, info) == DropTarget.None, "rightmost menu cannot be overwritten")
            home.setDockInsets(12, 18)
            val band = (width - 30f) / 5f
            val x = 12f + 3.5f * band
            check(home.dropTargetAt(x, y, x, y, info) == DropTarget.Dock(3), "rounded-corner dock insets preserve final user-slot mapping")
        } finally {
            model.close()
            file.delete()
            icons.shutdown()
        }
    }

    private fun weatherPlaceholderChecks() {
        val base = instrumentation.targetContext
        val prefFile = "sduos-weather-style-fixture"
        base.getSharedPreferences(prefFile, android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val ctx = object : android.content.ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(prefFile, mode)
        }
        val prefs = TwPrefs(ctx)
        val service = de.oxa.touchwiz.widgets.WeatherService(prefs)
        try {
            val p = Profile.parse(TwCore.computeProfile(360f, 640f, 25f, 0f, 4, 5))
            val view = de.oxa.touchwiz.widgets.WeatherClockView(ctx, p, prefs, service, {}, {})
            val density = ctx.resources.displayMetrics.density
            val width = (350f * density).toInt()
            val height = (209f * density).toInt()
            view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, width, height)
            val actual = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
            val expected = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                view.draw(android.graphics.Canvas(actual))
                ctx.getDrawable(R.drawable.aw_sky_default)!!.apply { setBounds(0, 0, width, height); draw(android.graphics.Canvas(expected)) }
                val x = (width * .9f).toInt()
                val y = (height * .8f).toInt()
                val a = actual.getPixel(x, y)
                val b = expected.getPixel(x, y)
                val delta = maxOf(kotlin.math.abs(Color.red(a) - Color.red(b)), kotlin.math.abs(Color.green(a) - Color.green(b)), kotlin.math.abs(Color.blue(a) - Color.blue(b)))
                check(delta <= 4, "unconfigured weather shows original blue default sky, not a fabricated grass/weather scene")
                check(views(view).filterIsInstance<TextView>().any { it.text.toString() == "Stadt hinzufügen" && it.visibility == View.VISIBLE }, "city prompt remains present without requesting location")
            } finally { actual.recycle(); expected.recycle() }
        } finally {
            service.shutdown()
            base.getSharedPreferences(prefFile, android.content.Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    private fun indicatorChecks() {
        val ctx = instrumentation.targetContext
        val indicator = PageIndicator(ctx, 16f, 12f)
        val width = (360f * ctx.resources.displayMetrics.density).toInt()
        val height = (20f * ctx.resources.displayMetrics.density).toInt()
        indicator.layout(0, 0, width, height)
        val first = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
        val second = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            indicator.update(3, 1, 0)
            indicator.draw(android.graphics.Canvas(first))
            check((0 until width).any { Color.alpha(first.getPixel(it, height / 2)) > 0 }, "page indicator actually paints visible markers")
            indicator.update(3, 1, 2)
            indicator.draw(android.graphics.Canvas(second))
            check(first.sameAs(second), "S Duos uses only rounded page dots, never an inserted house glyph")
        } finally {
            first.recycle()
            second.recycle()
        }
    }

    private fun emptyChecks() {
        val ctx = instrumentation.targetContext
        val p = Profile.parse(TwCore.computeProfile(360f, 640f, 25f, 0f, 4, 5))
        val icons = IconLoader(ctx, TwPrefs(ctx))
        val file = File(ctx.cacheDir, "sduos-style-empty-check.json")
        file.delete()
        var model = LauncherModel.open(file, 4, 4)
        try {
            val home = HomeScreen(ctx, p, icons, AppRepo(ctx), object : HomeScreen.Listener {
                override fun onLaunch(entry: AppEntry) {}
                override fun onItemLongPress(item: Item, view: View) {}
                override fun onFolderOpen(folder: Item) {}
                override fun onEmptyLongPress(page: Int) {}
                override fun onDrawerRequested() {}
                override fun onPinchIn() {}
                override fun widgetView(item: Item): WidgetFrame = error("No widget in this test")
            })
            check(model.shouldShowEmptyHint(0), "real JNI exposes an unused empty page")
            home.render(model)
            fun hints(page: Int) = views(home.pager.getChildAt(page)).filterIsInstance<TextView>().filter {
                it.text.toString() == "Tippen und halten Sie den Bildschirm, um Elemente hinzuzufügen." && it.visibility == View.VISIBLE
            }
            check(hints(0).size == 1, "never-used page displays the original two-line long-press hint")
            check(!hints(0).single().isClickable, "hint cannot consume the empty-page long press")
            check(model.addApp("style.fixture/.Activity", 0, 0, 0), "fixture occupies page without changing user workspace")
            val id = model.items.single().id
            home.render(model)
            check(hints(0).isEmpty(), "occupied page has no empty hint")
            check(model.remove(id), "fixture removed")
            home.render(model)
            check(hints(0).isEmpty(), "clearing a used page does not resurrect onboarding hint")
            check(hints(1).size == 1, "other never-used pages retain their own hint")
            model.close()
            model = LauncherModel.open(file, 4, 4)
            check(!model.shouldShowEmptyHint(0) && model.shouldShowEmptyHint(1), "page history survives real JNI save and reopen")
        } finally {
            model.close()
            file.delete()
            icons.shutdown()
        }
    }

    private fun onUi(block: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync { try { block() } catch (e: Throwable) { failure = e } }
        failure?.let { throw it }
    }

    private fun layerChecks() {
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        instrumentation.waitForIdleSync()
        var drawer: AppDrawer? = null
        var home: HomeScreen? = null
        onUi {
            val children = views(activity.window.decorView)
            drawer = children.filterIsInstance<AppDrawer>().single()
            home = children.filterIsInstance<HomeScreen>().single()
            check(home!!.visibility == View.VISIBLE, "home is initially visible")
            drawer!!.open()
        }
        android.os.SystemClock.sleep(350)
        onUi {
            check(home!!.visibility == View.INVISIBLE, "home icons, widgets and dock never ghost through the transparent drawer")
            drawer!!.close()
        }
        android.os.SystemClock.sleep(300)
        onUi {
            check(home!!.visibility == View.VISIBLE, "closing drawer restores the same home layer")
            drawer!!.open()
            drawer!!.close()
            drawer!!.open()
        }
        android.os.SystemClock.sleep(350)
        onUi {
            check(home!!.visibility == View.INVISIBLE, "rapid reopen cancels stale close animations without revealing home")
            drawer!!.close()
        }
        android.os.SystemClock.sleep(300)
        onUi { check(home!!.visibility == View.VISIBLE, "home returns after rapid reopen is closed") }
    }

    private fun views(root: View): List<View> = buildList {
        add(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) addAll(views(root.getChildAt(i)))
    }

    private fun activeLabels(): List<String> {
        val result = ArrayList<String>()
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo) {
            node.text?.toString()?.takeIf { it.isNotEmpty() }?.let(result::add)
            node.contentDescription?.toString()?.takeIf { it.isNotEmpty() }?.let(result::add)
            for (i in 0 until node.childCount) node.getChild(i)?.let { child -> walk(child); child.recycle() }
        }
        instrumentation.uiAutomation.waitForIdle(150, 5000)
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: error("No active test window")
        try { walk(root) } finally { root.recycle() }
        return result.distinct()
    }

    private fun clickActive(label: String): Boolean {
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo): Boolean {
            if (node.isClickable && (node.text?.toString() == label || node.contentDescription?.toString() == label)) {
                return node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val done = try { walk(child) } finally { child.recycle() }
                if (done) return true
            }
            return false
        }
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return false
        return try { walk(root) } finally { root.recycle() }
    }

    private fun menuChecks() {
        val automation = instrumentation.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val activity = instrumentation.startActivitySync(Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        instrumentation.waitForIdleSync()
        onUi { activity.onEmptyLongPress(0) }
        android.os.SystemClock.sleep(200)
        var labels = activeLabels()
        check("Home-Bildschirm" in labels, "long press uses the photographed Home-Bildschirm title, not a Material add dialog")
        check("Festlegen für" in labels && "Elemente hinzufügen" in labels, "long press separates wallpaper from add-item section")
        check(listOf("Apps und Widgets", "Ordner", "Seite").all { it in labels }, "all photographed add-item rows exist")
        check("Als Startseite festlegen" !in labels && "Einstellungen" !in labels, "long press does not append unrelated options")
        check(clickActive("Apps und Widgets"), "apps row is accessible and clickable")
        android.os.SystemClock.sleep(300)
        onUi {
            val all = views(activity.window.decorView)
            check(all.filterIsInstance<AppDrawer>().single().isOpen, "menu action opens drawer after dialog dismissal")
            check(all.filterIsInstance<HomeScreen>().single().visibility == View.INVISIBLE, "menu action cannot reveal home beneath drawer")
        }
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        android.os.SystemClock.sleep(300)
        onUi {
            val home = views(activity.window.decorView).filterIsInstance<HomeScreen>().single()
            check(views(home).single { it.contentDescription == "Menü" }.performLongClick(), "holding dock menu exposes hardware-menu equivalent on modern phones")
        }
        android.os.SystemClock.sleep(200)
        labels = activeLabels()
        val expected = listOf("Seite bearbeiten", "Ordner erstellen", "Suche", "Einstellungen")
        check(labels.filter { it in expected } == expected, "bottom options popup keeps the four photographed entries in order")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        android.os.SystemClock.sleep(200)
        check("Ordner erstellen" !in activeLabels(), "back dismisses options without closing launcher")
    }

    private fun drawerChecks() {
        val ctx = instrumentation.targetContext
        val p = Profile.parse(TwCore.computeProfile(360f, 640f, 25f, 0f, 4, 5))
        val icons = IconLoader(ctx, TwPrefs(ctx))
        try {
            val drawer = AppDrawer(ctx, p, icons, object : AppDrawer.Listener {
                override fun onLaunch(entry: AppEntry) {}
                override fun onLongPress(entry: AppEntry, view: View) {}
                override fun onWidgetLongPress(entry: WidgetEntry, view: View) {}
            })
            val background = drawer.background as? ColorDrawable
            check(background != null && Color.alpha(background.color) <= 48, "drawer retains the original wallpaper with at most 15 percent darkening")
            val labels = views(drawer).filterIsInstance<TextView>()
            check(labels.any { it.text.toString() == "Menü" }, "drawer first tab uses original German Menü label")
            check(labels.any { it.text.toString() == "Widgets" }, "widget tab remains available")
            val download = views(drawer).filterIsInstance<ImageView>().singleOrNull { it.contentDescription == "Heruntergeladene Apps" }
            check(download != null, "drawer has a separate accessible download filter button")
            check(download!!.drawable != null, "download button uses a real packaged original graphic")
            download.performClick()
            check(download.isSelected, "download filter becomes active")
            download.performClick()
            check(!download.isSelected, "download filter can return to all apps")
            val width = (p.width * ctx.resources.displayMetrics.density).toInt()
            drawer.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((p.height * ctx.resources.displayMetrics.density).toInt(), View.MeasureSpec.EXACTLY))
            drawer.layout(0, 0, width, drawer.measuredHeight)
            check(download.width <= width / 4, "download icon is not an equal-width third text tab")
        } finally {
            icons.shutdown()
        }
    }
}
