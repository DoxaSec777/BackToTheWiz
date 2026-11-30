package de.oxa.touchwiz

import android.app.Activity
import android.app.AlertDialog
import android.app.SearchManager
import android.app.WallpaperManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PointF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.RecognizerIntent
import android.text.InputType
import android.util.SizeF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import de.oxa.touchwiz.apps.AppEntry
import de.oxa.touchwiz.apps.AppRepo
import de.oxa.touchwiz.apps.IconLoader
import de.oxa.touchwiz.core.Item
import de.oxa.touchwiz.core.LauncherModel
import de.oxa.touchwiz.core.Profile
import de.oxa.touchwiz.core.TwCore
import de.oxa.touchwiz.status.S3NotificationListener
import de.oxa.touchwiz.status.S3StatusBarView
import de.oxa.touchwiz.theme.TwAssets
import de.oxa.touchwiz.theme.TwPrefs
import de.oxa.touchwiz.ui.AppDrawer
import de.oxa.touchwiz.ui.DragController
import de.oxa.touchwiz.ui.DragInfo
import de.oxa.touchwiz.ui.DragLayer
import de.oxa.touchwiz.ui.DragSource
import de.oxa.touchwiz.ui.DropTarget
import de.oxa.touchwiz.ui.EditAction
import de.oxa.touchwiz.ui.EditBar
import de.oxa.touchwiz.ui.FolderPanel
import de.oxa.touchwiz.ui.HomeScreen
import de.oxa.touchwiz.ui.HomeMenuAction
import de.oxa.touchwiz.ui.S3HomeMenus
import de.oxa.touchwiz.ui.PageOverview
import de.oxa.touchwiz.ui.WallpaperView
import de.oxa.touchwiz.ui.WidgetEntry
import de.oxa.touchwiz.ui.px
import de.oxa.touchwiz.ui.pxF
import de.oxa.touchwiz.widgets.Place
import de.oxa.touchwiz.widgets.SearchBarView
import de.oxa.touchwiz.widgets.WeatherClockView
import de.oxa.touchwiz.widgets.WeatherService
import de.oxa.touchwiz.widgets.WidgetFrame
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class MainActivity :
    Activity(),
    HomeScreen.Listener,
    AppDrawer.Listener,
    FolderPanel.Listener,
    PageOverview.Listener,
    DragController.Listener {

    private lateinit var root: DragLayer
    private lateinit var prefs: TwPrefs
    private lateinit var repo: AppRepo
    private lateinit var icons: IconLoader
    private lateinit var weather: WeatherService
    private lateinit var dragController: DragController
    private lateinit var widgetHost: AppWidgetHost
    private lateinit var awm: AppWidgetManager
    private lateinit var wallpaper: WallpaperView

    private var profile: Profile? = null
    private var model: LauncherModel? = null
    private var modelGrid: Pair<Int, Int> = 0 to 0
    private var home: HomeScreen? = null
    private var drawer: AppDrawer? = null
    private var homeMenus: S3HomeMenus? = null
    private var editBar: EditBar? = null
    private var outline: View? = null
    private var folderPanel: FolderPanel? = null
    private var overview: PageOverview? = null
    private var statusBar: S3StatusBarView? = null
    private var cutoutRect: android.graphics.Rect? = null
    private var insetTop = -1
    private var insetBottom = -1
    private val widgetCache = HashMap<Long, WidgetFrame>()

    // Zustand des laufenden Ziehvorgangs
    private var dragInfo: DragInfo? = null
    private var lastTarget: DropTarget? = null
    private var lastDrag = FloatArray(4)
    private val handler = Handler(Looper.getMainLooper())
    private var edgeDir = 0
    private val edgeRunnable = Runnable { edgeScrollStep() }
    private val io = Executors.newSingleThreadExecutor()

    /** System-Widget, das gerade gebunden/konfiguriert wird. */
    private data class PendingWidget(val id: Int, val info: AppWidgetProviderInfo, val page: Int, val x: Int, val y: Int, val sx: Int, val sy: Int)
    private var pendingWidget: PendingWidget? = null
    private var pendingWallpaperTarget = 0

    private val pkgReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshApps()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = TwPrefs(this)
        // Symbolzuordnung (assets/icon_map.json, erzeugt von tools/tw-assets) vor dem App-Laden.
        runCatching {
            TwCore.iconMapLoad(assets.open("icon_map.json").bufferedReader().use { it.readText() })
        }
        repo = AppRepo(this)
        icons = IconLoader(this, prefs)
        weather = WeatherService(prefs)
        awm = AppWidgetManager.getInstance(this)
        widgetHost = AppWidgetHost(applicationContext, WIDGET_HOST_ID)
        root = DragLayer(this)
        wallpaper = WallpaperView(this, weather)
        wallpaper.onLoadError = { toast(getString(R.string.wp_failed)) }
        wallpaper.load(prefs)
        dragController = DragController(root, this)
        root.controller = dragController
        setContentView(root)
        applyStatusBarMode()
        root.setOnApplyWindowInsetsListener { _, insets ->
            onInsets(insets)
            insets
        }
        if (Build.VERSION.SDK_INT >= 33) {
            // Predictive Back (Ziel-SDK 36): ohne Callback würde der Launcher beendet.
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                OnBackInvokedCallback { closeTopLayer() },
            )
        }
        registerReceiver(
            pkgReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            },
        )
    }

    override fun onStart() {
        super.onStart()
        wallpaper.setActive(true)
        runCatching { widgetHost.startListening() }
    }

    override fun onStop() {
        wallpaper.setActive(false)
        runCatching { widgetHost.stopListening() }
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyStatusBarMode()
    }

    /** Mit S3-Statusleiste die System-Leiste im Launcher ausblenden (Wischen zeigt sie kurz). */
    private fun applyStatusBarMode() {
        if (Build.VERSION.SDK_INT < 30) return
        val c = window.insetsController ?: return
        if (prefs.s3StatusBar) {
            c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsets.Type.statusBars())
        } else {
            c.show(WindowInsets.Type.statusBars())
        }
    }

    /** Herunterziehen auf der S3-Leiste: Benachrichtigungen öffnen (wie SystemUI). */
    @android.annotation.SuppressLint("WrongConstant")
    private fun expandNotifications() {
        val ok = runCatching {
            val sbm = getSystemService("statusbar") ?: error("statusbar")
            sbm.javaClass.getMethod("expandNotificationsPanel").invoke(sbm)
        }.isSuccess
        if (!ok && Build.VERSION.SDK_INT >= 30) window.insetsController?.show(WindowInsets.Type.statusBars())
    }

    override fun onResume() {
        super.onResume()
        if (hasNetwork()) weather.refreshIfStale()
    }

    override fun onDestroy() {
        homeMenus?.dismiss()
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(pkgReceiver) }
        model?.close()
        model = null
        icons.shutdown()
        weather.shutdown()
        io.shutdownNow()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        homeMenus?.dismiss()
        // HOME-Taste: Ebenen schließen, Startseite zeigen.
        folderPanel?.close(animate = false)
        overview?.close()
        drawer?.close()
        home?.pager?.snapTo(model?.homePage ?: 0)
    }

    @Suppress("DEPRECATION")
    @Deprecated("Nur für Android < 13; ab 13 über OnBackInvokedCallback")
    override fun onBackPressed() {
        // Der Launcher wird durch Zurück nie beendet.
        closeTopLayer()
    }

    private fun closeTopLayer() {
        if (homeMenus?.dismiss() == true) return
        when {
            folderPanel?.isOpen == true -> folderPanel?.close()
            overview?.isOpen == true -> overview?.close()
            drawer?.isOpen == true -> drawer?.close()
        }
    }

    private fun onInsets(insets: WindowInsets) {
        val top: Int
        val bottom: Int
        if (Build.VERSION.SDK_INT >= 30) {
            // Sichtbarkeit ignorieren: Die System-Statusleiste ist mit S3-Leiste ausgeblendet.
            val sb = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
            val nav = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
            top = maxOf(sb.top, insets.displayCutout?.safeInsetTop ?: 0)
            bottom = nav.bottom
            cutoutRect = insets.displayCutout?.boundingRects?.firstOrNull { it.top <= 0 }
        } else {
            @Suppress("DEPRECATION")
            top = insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            bottom = insets.systemWindowInsetBottom
        }
        if (top == insetTop && bottom == insetBottom && home != null) return
        insetTop = top
        insetBottom = bottom
        rebuild(top, bottom)
    }

    private fun rebuild(top: Int, bottom: Int) {
        homeMenus?.dismiss()
        val dm = resources.displayMetrics
        val d = dm.density
        val p = Profile.parse(
            TwCore.computeProfile(dm.widthPixels / d, dm.heightPixels / d, top / d, bottom / d, 0, 0),
        )
        profile = p
        homeMenus = S3HomeMenus(this, p.scale)

        // App-Liste zuerst laden: Standard-Apps und Bereinigung hängen davon ab.
        repo.reload()

        val grid = p.home.cols to p.home.rows
        if (model == null || modelGrid != grid) {
            model?.close()
            val m = LauncherModel.open(File(filesDir, WORKSPACE), grid.first, grid.second)
            model = m
            modelGrid = grid
            if (m.fresh) m.initDefaults(defaults())
            migrate(m)
        }

        // Widget-Ansichten hängen vom Profil ab: neu erzeugen.
        widgetCache.values.forEach { (it.parent as? ViewGroup)?.removeView(it) }
        widgetCache.clear()

        val h = HomeScreen(this, p, icons, repo, this)
        val dr = AppDrawer(this, p, icons, this)
        dr.onOpenChanged = { open -> h.visibility = if (open) View.INVISIBLE else View.VISIBLE }
        val fp = FolderPanel(this, p, icons, repo, this)
        val ov = PageOverview(this, p, this)
        val bar = EditBar(this, p)
        val ol = View(this).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                cornerRadius = pxF(8f)
                setColor(0x33FFFFFF)
                setStroke(pxF(2f).toInt(), 0xAAFFFFFF.toInt())
            }
        }
        home = h
        drawer = dr
        folderPanel = fp
        overview = ov
        editBar = bar
        outline = ol

        root.removeAllViews()
        fun content() = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        ).apply {
            topMargin = top
            bottomMargin = bottom
        }
        root.addView(wallpaper, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        statusBar = if (prefs.s3StatusBar && top > 0) {
            S3StatusBarView(this).also { sb ->
                sb.cutout = cutoutRect
                sb.onPullDown = { expandNotifications() }
                // Mit laufendem Overlay-Dienst öffnet das Herunterziehen das S3-Feld (folgt dem Finger).
                sb.setOnTouchListener { _, e ->
                    de.oxa.touchwiz.panel.PanelController.current?.takeIf { it.enabled }?.onBarTouch(e) ?: false
                }
                root.addView(sb, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, top, Gravity.TOP))
            }
        } else {
            null
        }
        root.addView(h, content())
        root.addView(dr, content())
        root.addView(fp, content())
        root.addView(ov, content())
        root.addView(ol, FrameLayout.LayoutParams(1, 1, Gravity.TOP or Gravity.START))
        root.addView(
            bar,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, (p.editBarH * d).toInt()).apply {
                topMargin = top
            },
        )
        h.pager.onScrollFraction = { f -> wallpaper.setFraction(f) }
        // Abgerundete Displayecken: Dock einrücken, falls es in die Rundung reicht (Gestennavigation)
        root.rootWindowInsets?.let { ins ->
            val dockTop = top + p.hotseatTop * d
            val ci = de.oxa.touchwiz.ui.Corners.bandInsets(ins, dockTop, dockTop + p.hotseatH * d, dm.widthPixels)
            h.setDockInsets(ci[0], ci[1])
        }

        syncModelWithApps()
        h.render(model!!)
        dr.render(repo.all)
    }

    /**
     * Ältere Layouts (vor Meilenstein 3) bekommen einmalig die S3-Google-Suchleiste unter der
     * Uhr – nur wenn die Zeile frei ist; vorhandene Elemente werden nicht verschoben.
     */
    private fun migrate(m: LauncherModel) {
        if (prefs.migratedM3) return
        prefs.migratedM3 = true
        if (m.items.any { it.component == "tw_search" }) return
        val row = m.items.firstOrNull { it.isDesktop && it.page == m.homePage && it.component in setOf("tw_clock", "tw_weather") }
            ?.let { it.y + it.spanY } ?: return
        val free = (0 until m.cols).all { x -> m.itemAtCell(m.homePage, x, row) == null }
        if (free && row < m.rows) m.addWidget("tw_search", m.homePage, m.cols, 1, 0, row, push = false)
    }

    /** Entfernt Verknüpfungen zu nicht mehr installierten Apps (nur bei gültiger Liste). */
    private fun syncModelWithApps() {
        val m = model ?: return
        val installed = repo.all.map { it.component }
        if (installed.isEmpty()) return
        m.prune(installed)
    }

    private fun refreshApps() {
        if (profile == null) return
        repo.reload()
        icons.clear()
        syncModelWithApps()
        renderHome()
        drawer?.render(repo.all)
    }

    private fun renderHome() {
        val m = model ?: return
        // Widgets entfernter Elemente aus dem Zwischenspeicher werfen.
        val ids = m.items.filter { it.isWidget }.map { it.id }.toSet()
        widgetCache.keys.filter { it !in ids }.forEach { widgetCache.remove(it) }
        home?.render(m)
    }

    /** Erstbelegung nach res/xml/default_workspace.xml des S3 (Startseite 4 von 7). */
    private fun defaults(): JSONObject {
        fun ref(c: String?): Any = c?.let { JSONObject().put("component", it).put("user", 0) } ?: JSONObject.NULL
        fun refs(vararg cs: String?): JSONArray {
            val arr = JSONArray()
            cs.filterNotNull().distinct().forEach { arr.put(JSONObject().put("component", it).put("user", 0)) }
            return arr
        }
        fun cat(c: String) = Intent(Intent.ACTION_MAIN).addCategory(c)

        val phone = repo.resolve(Intent(Intent.ACTION_DIAL))
        val contacts = repo.resolve(cat(Intent.CATEGORY_APP_CONTACTS))
        val messages = repo.resolve(cat(Intent.CATEGORY_APP_MESSAGING))
        val browser = repo.resolve(cat(Intent.CATEGORY_APP_BROWSER))
        val camera = repo.resolve(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
        val gallery = repo.resolve(cat(Intent.CATEGORY_APP_GALLERY))
        val settings = repo.settings()
        val store = repo.byPackage("app.grapheneos.apps") ?: repo.byPackage("org.fdroid.fdroid")
        val play = repo.byPackage("com.android.vending")
        val clock = repo.byPackage("de.oxa.touchwiz.clock") ?: repo.resolve(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        val calendar = repo.resolve(cat(Intent.CATEGORY_APP_CALENDAR))
        val files = if (Build.VERSION.SDK_INT >= 29) repo.resolve(cat(Intent.CATEGORY_APP_FILES)) else null
        val email = repo.resolve(cat(Intent.CATEGORY_APP_EMAIL))

        // Dock: Telefon, Kontakte, Nachrichten, Internet (S3-Hotseat)
        val hotseat = JSONArray()
        listOf(phone, contacts, messages, browser).forEach { hotseat.put(ref(it)) }
        // Startseite: Wetter-Uhr 4x2, Google-Suche 4x1, darunter Kamera, Store, Play Store …
        val widgets = JSONArray()
            .put(JSONArray().put("tw_weather").put(4).put(2))
            .put(JSONArray().put("tw_search").put(4).put(1))
        return JSONObject()
            .put("hotseat", hotseat)
            .put("home_row", refs(camera, store, play, gallery, settings))
            .put("left_row", refs(files, email, calendar, clock, gallery, settings))
            .put("home_widgets", widgets)
    }

    // ---- Startbildschirm ------------------------------------------------------

    override fun onLaunch(entry: AppEntry) {
        launch(entry.component)
    }

    /** Langdruck auf ein Element: wie TouchWiz sofort ziehen (Bearbeitungsleiste oben). */
    override fun onItemLongPress(item: Item, view: View) {
        startDrag(
            DragInfo(
                source = DragSource.HOME,
                itemId = item.id,
                kind = item.kind,
                component = item.component,
                spanX = item.spanX,
                spanY = item.spanY,
            ),
            view,
        )
    }

    override fun onFolderOpen(folder: Item) {
        val m = model ?: return
        folderPanel?.open(folder, m.folderItems(folder.id))
    }

    /** S-Duos-Langdruckdialog; die vier zusätzlichen Aktionen gehören ins Hardware-Menü. */
    override fun onEmptyLongPress(page: Int) {
        val m = model ?: return
        if (page !in 0 until m.pages || dragInfo != null) return
        homeMenus?.showHome(m.pages < MAX_PAGES) { action -> performHomeMenuAction(action, page) }
    }

    override fun onOptionsRequested() {
        if (dragInfo != null || drawer?.isOpen == true || overview?.isOpen == true || folderPanel?.isOpen == true) return
        val page = home?.pager?.page ?: return
        homeMenus?.showOptions(root, insetBottom.coerceAtLeast(0)) { action -> performHomeMenuAction(action, page) }
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_MENU) {
            onOptionsRequested()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun performHomeMenuAction(action: HomeMenuAction, page: Int) {
        when (action) {
            HomeMenuAction.WALLPAPER -> chooseWallpaper()
            HomeMenuAction.APPS_WIDGETS -> drawer?.open()
            HomeMenuAction.CREATE_FOLDER -> askFolderName { name ->
                val current = model ?: return@askFolderName
                if (page !in 0 until current.pages || !current.createFolder(page, name)) toast(errorText(current.lastError))
                renderHome()
            }
            HomeMenuAction.ADD_PAGE -> {
                val current = model ?: return
                if (!current.addPage()) toast(errorText(current.lastError))
                renderHome()
                home?.pager?.snapTo(current.pages - 1)
            }
            HomeMenuAction.EDIT_PAGES -> openOverview()
            HomeMenuAction.SEARCH -> openSearch()
            HomeMenuAction.SETTINGS -> showSettings()
        }
    }

    override fun onDrawerRequested() {
        drawer?.open()
    }

    override fun onPinchIn() {
        if (dragInfo == null) openOverview()
    }

    override fun widgetView(item: Item): WidgetFrame {
        widgetCache[item.id]?.let { f ->
            (f.parent as? ViewGroup)?.removeView(f)
            // Beim Ziehen wurde die Ansicht ausgeblendet; zwischengespeicherte Widgets wieder zeigen.
            f.visibility = View.VISIBLE
            f.alpha = 1f
            return f
        }
        val p = profile!!
        val content: View = when (item.component) {
            "tw_weather", "tw_clock" -> WeatherClockView(this, p, prefs, weather, ::openClock, ::askCity)
            "tw_search" -> SearchBarView(this, p, ::openSearch, ::openVoiceSearch)
            else -> appWidgetView(item, p)
        }
        val f = WidgetFrame(this, content)
        widgetCache[item.id] = f
        return f
    }

    private fun appWidgetView(item: Item, p: Profile): View {
        val id = item.appWidgetId
        val info = if (id >= 0) runCatching { awm.getAppWidgetInfo(id) }.getOrNull() else null
        if (info == null) {
            return TextView(this).apply {
                text = getString(R.string.widget_unavailable)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setBackgroundColor(0x55000000)
            }
        }
        val hv = widgetHost.createView(this, id, info)
        val g = p.home
        val w = item.spanX * g.cellW + (item.spanX - 1) * g.gapX
        val h = item.spanY * g.cellH + (item.spanY - 1) * g.gapY
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                hv.updateAppWidgetSize(Bundle(), listOf(SizeF(w, h)))
            } else {
                @Suppress("DEPRECATION")
                hv.updateAppWidgetSize(null, w.toInt(), h.toInt(), w.toInt(), h.toInt())
            }
        }
        return hv
    }

    // ---- Anwendungsmenü ------------------------------------------------------

    /** Langdruck im Menü: Menü schließt sich, die App hängt am Finger (TouchWiz-Verhalten). */
    override fun onLongPress(entry: AppEntry, view: View) {
        startDrag(DragInfo(DragSource.DRAWER, -1, "app", entry.component, 1, 1), view)
    }

    override fun onWidgetLongPress(entry: WidgetEntry, view: View) {
        val component = entry.builtin ?: entry.provider?.provider?.flattenToString() ?: return
        startDrag(DragInfo(DragSource.WIDGETS, -1, "widget", component, entry.spanX, entry.spanY, entry.provider), view)
    }

    // ---- Ordner ----------------------------------------------------------------

    override fun onFolderItemLongPress(item: Item, view: View) {
        startDrag(DragInfo(DragSource.FOLDER, item.id, "app", item.component, 1, 1), view)
    }

    override fun onFolderRename(folder: Item) {
        askFolderName(folder.title) { name ->
            val m = model ?: return@askFolderName
            m.renameFolder(folder.id, name)
            renderHome()
            m.item(folder.id)?.let { folderPanel?.open(it, m.folderItems(it.id)) }
        }
    }

    override fun onFolderAddApps(folder: Item) {
        val m = model ?: return
        val inside = m.folderItems(folder.id).map { it.component }.toSet()
        val candidates = repo.all.filter { it.component !in inside }
        if (candidates.isEmpty()) return
        val checked = BooleanArray(candidates.size)
        AlertDialog.Builder(this)
            .setTitle(R.string.folder_add_apps)
            .setMultiChoiceItems(candidates.map { it.label }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                candidates.forEachIndexed { i, e -> if (checked[i]) m.merge(folder.id, component = e.component) }
                renderHome()
                m.item(folder.id)?.let { folderPanel?.open(it, m.folderItems(it.id)) }
            }
            .setNegativeButton(R.string.menu_cancel, null)
            .show()
    }

    override fun onFolderClosed() = Unit

    private fun askFolderName(initial: String = "", done: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial.ifEmpty { getString(R.string.folder_default_name) })
            selectAll()
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.folder_name_title)
            .setView(padded(input))
            .setPositiveButton(android.R.string.ok) { _, _ -> done(input.text.toString().trim()) }
            .setNegativeButton(R.string.menu_cancel, null)
            .show()
    }

    // ---- Seitenübersicht ------------------------------------------------------

    private fun openOverview() {
        val h = home ?: return
        val m = model ?: return
        drawer?.close()
        val w = h.pager.width.coerceAtLeast(1)
        val aspect = h.pager.height.toFloat() / w
        overview?.open(h.pageThumbnails(0.3f), m.homePage, h.pager.page, MAX_PAGES, aspect)
    }

    private fun reopenOverview() {
        renderHome()
        // Neue Seiten brauchen erst ein Layout, bevor Miniaturen gezeichnet werden können.
        handler.postDelayed({ if (overview?.isOpen == true) openOverview() }, 80)
    }

    override fun onOverviewSelect(page: Int) {
        overview?.close()
        home?.pager?.snapTo(page, animate = false)
    }

    override fun onOverviewSetHome(page: Int) {
        model?.setHomePage(page)
        reopenOverview()
    }

    override fun onOverviewAdd() {
        val m = model ?: return
        if (!m.addPage()) toast(errorText(m.lastError))
        reopenOverview()
    }

    override fun onOverviewMove(from: Int, to: Int) {
        val m = model ?: return
        if (!m.movePage(from, to)) toast(errorText(m.lastError))
        reopenOverview()
    }

    override fun onOverviewRemove(page: Int) {
        val m = model ?: return
        val doRemove = {
            val widgets = m.appWidgetIds(page)
            if (m.removePage(page)) {
                widgets.forEach { runCatching { widgetHost.deleteAppWidgetId(it) } }
            } else {
                toast(errorText(m.lastError))
            }
            reopenOverview()
        }
        if (m.itemsOnPage(page).isEmpty()) {
            doRemove()
        } else {
            AlertDialog.Builder(this)
                .setMessage(R.string.page_remove_confirm)
                .setPositiveButton(R.string.menu_remove) { _, _ -> doRemove() }
                .setNegativeButton(R.string.menu_cancel, null)
                .show()
        }
    }

    override fun onOverviewClosed() = Unit

    // ---- Ziehen & Ablegen ----------------------------------------------------

    private fun startDrag(info: DragInfo, view: View) {
        if (dragController.isDragging || model == null) return
        val bmp = snapshot(view) ?: return
        val pos = positionInRoot(view)
        dragInfo = info
        lastTarget = null
        when (info.source) {
            DragSource.DRAWER, DragSource.WIDGETS -> drawer?.close()
            DragSource.FOLDER -> folderPanel?.close()
            DragSource.HOME -> view.visibility = View.INVISIBLE
        }
        val actions = buildList {
            add(EditAction.CREATE_PAGE)
            if (info.isApp && info.source != DragSource.FOLDER) add(EditAction.CREATE_FOLDER)
            if (info.isApp) add(EditAction.APP_INFO)
            when (info.source) {
                DragSource.DRAWER -> add(EditAction.UNINSTALL)
                DragSource.HOME, DragSource.FOLDER -> add(EditAction.REMOVE)
                DragSource.WIDGETS -> Unit
            }
        }
        editBar?.show(actions)
        dragController.start(bmp, pos.x, pos.y)
    }

    private fun snapshot(v: View): Bitmap? {
        if (v.width <= 0 || v.height <= 0) return null
        v.isPressed = false
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        return bmp
    }

    private fun positionInRoot(v: View): PointF {
        val a = IntArray(2)
        val b = IntArray(2)
        v.getLocationInWindow(a)
        root.getLocationInWindow(b)
        return PointF((a[0] - b[0]).toFloat(), (a[1] - b[1]).toFloat())
    }

    private fun computeTarget(info: DragInfo, x: Float, y: Float, cx: Float, cy: Float): DropTarget {
        val bar = editBar
        if (bar != null && bar.isActive && y >= bar.top && y < bar.bottom) {
            return bar.actionAt(x - bar.left, y - bar.top)?.let { DropTarget.Action(it) } ?: DropTarget.None
        }
        val h = home ?: return DropTarget.None
        return h.dropTargetAt(x - h.left, y - h.top, cx - h.left, cy - h.top, info)
    }

    override fun onDragMove(x: Float, y: Float, cx: Float, cy: Float) {
        val info = dragInfo ?: return
        lastDrag = floatArrayOf(x, y, cx, cy)
        val t = computeTarget(info, x, y, cx, cy)
        editBar?.setHover((t as? DropTarget.Action)?.action)
        if (t != lastTarget) {
            showOutline(t, info)
            lastTarget = t
        }
        updateEdgeScroll(x, y, t)
    }

    private fun showOutline(t: DropTarget, info: DragInfo) {
        val o = outline ?: return
        val h = home ?: return
        val r = h.targetRect(t, info.spanX, info.spanY)
        if (r == null) {
            o.visibility = View.GONE
            return
        }
        (o.background as? GradientDrawable)?.setColor(if (t is DropTarget.Merge) 0x663EA8FF else 0x33FFFFFF)
        val lp = o.layoutParams as FrameLayout.LayoutParams
        lp.width = r.width().toInt()
        lp.height = r.height().toInt()
        o.layoutParams = lp
        o.translationX = r.left + h.left
        o.translationY = r.top + h.top
        o.visibility = View.VISIBLE
    }

    /** Am linken/rechten Rand verweilen blättert nach 500 ms (config_scrollZoneScrollDelay). */
    private fun updateEdgeScroll(x: Float, y: Float, t: DropTarget) {
        val h = home ?: return
        val dir = if (t is DropTarget.Cell || t is DropTarget.Merge) h.edgeDirection(x - h.left, y - h.top) else 0
        if (dir == edgeDir) return
        handler.removeCallbacks(edgeRunnable)
        edgeDir = dir
        if (dir != 0) handler.postDelayed(edgeRunnable, 500)
    }

    private fun edgeScrollStep() {
        val h = home ?: return
        if (dragInfo == null || edgeDir == 0) return
        h.pager.snapTo(h.pager.page + edgeDir)
        edgeDir = 0
        // Weiterblättern, solange der Finger am Rand bleibt.
        handler.postDelayed({
            if (dragInfo != null) onDragMove(lastDrag[0], lastDrag[1], lastDrag[2], lastDrag[3])
        }, 350)
    }

    override fun onDragDrop(x: Float, y: Float, cx: Float, cy: Float, cancelled: Boolean) {
        handler.removeCallbacks(edgeRunnable)
        edgeDir = 0
        outline?.visibility = View.GONE
        editBar?.hide()
        val info = dragInfo ?: return
        dragInfo = null
        lastTarget = null
        val t = if (cancelled) DropTarget.None else computeTarget(info, x, y, cx, cy)
        handleDrop(info, t)
    }

    /** Neues oder vorhandenes Element auf einer Startseite ablegen (belegte Zellen werden freigeräumt). */
    private fun placeAt(info: DragInfo, page: Int, x: Int, y: Int): Boolean {
        val m = model ?: return false
        return when {
            !info.isNew -> m.move(info.itemId, hotseat = false, page = page, x = x, y = y, push = true)
            info.isApp -> m.addApp(info.component, page, x, y, push = true)
            info.provider != null -> {
                beginBindWidget(info.provider, page, x, y, info.spanX, info.spanY)
                true
            }
            else -> m.addWidget(info.component, page, info.spanX, info.spanY, x, y, push = true)
        }
    }

    private fun handleDrop(info: DragInfo, t: DropTarget) {
        val m = model ?: return
        var snapToPage: Int? = null
        when (t) {
            is DropTarget.Cell -> if (!placeAt(info, t.page, t.x, t.y)) toast(errorText(m.lastError))
            is DropTarget.Dock -> {
                val ok = when {
                    info.isWidget -> {
                        toast(getString(R.string.msg_widget_not_dock))
                        true
                    }
                    info.isNew -> m.addToHotseat(info.component, t.slot)
                    else -> m.move(info.itemId, hotseat = true, page = 0, x = t.slot, y = 0)
                }
                if (!ok) toast(errorText(m.lastError))
            }
            is DropTarget.Merge -> {
                val ok = if (info.isNew) m.merge(t.targetId, component = info.component) else m.merge(t.targetId, id = info.itemId)
                if (!ok) toast(errorText(m.lastError))
            }
            is DropTarget.Action -> when (t.action) {
                EditAction.CREATE_PAGE -> {
                    if (!m.addPage()) {
                        toast(errorText(m.lastError))
                    } else {
                        val p = m.pages - 1
                        if (!placeAt(info, p, 0, 0)) toast(errorText(m.lastError))
                        snapToPage = p
                    }
                }
                EditAction.CREATE_FOLDER -> {
                    val page = home?.pager?.page ?: m.homePage
                    val src = if (info.isNew) null else m.item(info.itemId)
                    askFolderName { name ->
                        val onPage = src?.isDesktop == true && src.page == page
                        val ok = m.createFolder(
                            page, name,
                            x = if (onPage) src?.x else null,
                            y = if (onPage) src?.y else null,
                            item = src?.id,
                            component = if (info.isNew) info.component else null,
                        )
                        if (!ok) toast(errorText(m.lastError))
                        renderHome()
                    }
                }
                EditAction.REMOVE -> if (!info.isNew) removeItem(info.itemId)
                EditAction.APP_INFO -> openAppInfo(info.component)
                EditAction.UNINSTALL -> uninstall(info.component)
            }
            DropTarget.None -> Unit
        }
        renderHome()
        snapToPage?.let { home?.pager?.snapTo(it) }
    }

    private fun removeItem(id: Long) {
        val m = model ?: return
        val item = m.item(id) ?: return
        val doRemove = {
            val wid = item.appWidgetId
            if (m.remove(id)) {
                if (wid >= 0) runCatching { widgetHost.deleteAppWidgetId(wid) }
                widgetCache.remove(id)
            } else {
                toast(errorText(m.lastError))
            }
            renderHome()
        }
        if (item.isFolder && m.folderItems(id).isNotEmpty()) {
            AlertDialog.Builder(this)
                .setMessage(R.string.folder_remove_confirm)
                .setPositiveButton(R.string.menu_remove) { _, _ -> doRemove() }
                .setNegativeButton(R.string.menu_cancel, null)
                .show()
        } else {
            doRemove()
        }
    }

    private fun errorText(code: String?): String = when {
        code == null -> getString(R.string.msg_error)
        code == "no_space" -> getString(R.string.msg_no_space)
        code == "max_pages" -> getString(R.string.msg_max_pages)
        code == "occupied" -> getString(R.string.msg_dock_slot_busy)
        code == "min_pages" -> getString(R.string.msg_last_page)
        code.contains("only apps") || code.contains("target") -> getString(R.string.msg_folder_no_nest)
        else -> code
    }

    // ---- System-Widgets ---------------------------------------------------------

    private fun beginBindWidget(info: AppWidgetProviderInfo, page: Int, x: Int, y: Int, sx: Int, sy: Int) {
        val id = widgetHost.allocateAppWidgetId()
        pendingWidget = PendingWidget(id, info, page, x, y, sx, sy)
        val allowed = runCatching { awm.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null) }.getOrDefault(false)
        if (allowed) {
            configureOrAddWidget()
        } else {
            val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQ_BIND_WIDGET)
            } catch (_: ActivityNotFoundException) {
                abortWidget()
            }
        }
    }

    private fun configureOrAddWidget() {
        val pw = pendingWidget ?: return
        if (pw.info.configure != null) {
            try {
                widgetHost.startAppWidgetConfigureActivityForResult(this, pw.id, 0, REQ_CONFIG_WIDGET, null)
                return
            } catch (_: Exception) {
                // Konfiguration nicht startbar: Widget trotzdem hinzufügen.
            }
        }
        finishAddWidget()
    }

    private fun finishAddWidget() {
        val pw = pendingWidget ?: return
        pendingWidget = null
        val m = model ?: return
        if (!m.addWidget(Item.APPWIDGET + pw.id, pw.page, pw.sx, pw.sy, pw.x, pw.y, push = true)) {
            runCatching { widgetHost.deleteAppWidgetId(pw.id) }
            toast(errorText(m.lastError))
        }
        renderHome()
    }

    private fun abortWidget() {
        pendingWidget?.let { runCatching { widgetHost.deleteAppWidgetId(it.id) } }
        pendingWidget = null
        toast(getString(R.string.msg_widget_failed))
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_BIND_WIDGET -> if (resultCode == RESULT_OK) configureOrAddWidget() else abortWidget()
            REQ_CONFIG_WIDGET -> if (resultCode == RESULT_OK) finishAddWidget() else abortWidget()
            REQ_PICK_IMAGE -> data?.data?.takeIf { resultCode == RESULT_OK }?.let { importWallpaper(it, pendingWallpaperTarget) }
        }
    }

    // ---- Hintergrund ---------------------------------------------------------

    /** S3: „Hintergrund festlegen“ → Startbildschirm / Sperrbildschirm / beide → Bildauswahl. */
    private fun chooseWallpaper() {
        val targets = arrayOf(getString(R.string.wp_home), getString(R.string.wp_lock), getString(R.string.wp_both))
        AlertDialog.Builder(this)
            .setTitle(R.string.home_set_wallpaper)
            .setItems(targets) { _, which -> pickWallpaper(which) }
            .show()
    }

    private fun pickWallpaper(target: Int) {
        val grid = GridLayout(this).apply {
            columnCount = 3
            setPadding(px(8f), px(8f), px(8f), px(8f))
        }
        val dm = resources.displayMetrics
        val tw = (dm.widthPixels - px(80f)) / 3
        var dialog: AlertDialog? = null
        fun cell(view: View, label: String, onClick: () -> Unit) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(px(4f), px(4f), px(4f), px(4f))
                isClickable = true
                setOnClickListener {
                    dialog?.dismiss()
                    onClick()
                }
                addView(view, LinearLayout.LayoutParams(tw, (tw * 1.1f).toInt()))
                addView(TextView(this@MainActivity).apply {
                    text = label
                    textSize = 12f
                    gravity = Gravity.CENTER
                    maxLines = 2
                }, LinearLayout.LayoutParams(tw, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            grid.addView(box)
        }
        if (target == 0) {
            val live = ImageView(this).apply {
                setImageResource(R.drawable.ww_preview)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            cell(live, getString(R.string.wp_windy)) { applyWallpaper(0, TwPrefs.WALLPAPER_WINDY) }
        }
        for (wp in TwAssets.wallpapers) {
            val iv = ImageView(this).apply {
                setImageResource(wp.thumb)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            cell(iv, wp.label) { applyWallpaper(target, wp.key) }
        }
        val gal = ImageView(this).apply {
            setImageResource(R.drawable.ic_folder)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setBackgroundColor(0x22000000)
        }
        cell(gal, getString(R.string.wp_gallery)) {
            pendingWallpaperTarget = target
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), REQ_PICK_IMAGE)
            } catch (_: ActivityNotFoundException) {
                toast(getString(R.string.msg_launch_failed))
            }
        }
        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.home_set_wallpaper)
            .setView(ScrollView(this).apply { addView(grid) })
            .setNegativeButton(R.string.menu_cancel, null)
            .show()
    }

    /** target: 0 = Startbildschirm, 1 = Sperrbildschirm, 2 = beide. */
    private fun applyWallpaper(target: Int, key: String) {
        if (key == TwPrefs.WALLPAPER_WINDY && target != 0) {
            toast(getString(R.string.wp_windy_home_only))
            return
        }
        if (target == 0 || target == 2) {
            prefs.wallpaper = key
            wallpaper.load(prefs, force = true)
        }
        if (target == 1 || target == 2) setLockWallpaper(key)
        if (key == TwPrefs.WALLPAPER_WINDY) {
            if (!prefs.hasCity) askCity() else weather.refreshIfStale()
        }
    }

    private fun setLockWallpaper(key: String) {
        val ctx = applicationContext
        io.execute {
            val ok = runCatching {
                val bmp = WallpaperView.decode(ctx, key, resources.displayMetrics.heightPixels) ?: error("decode")
                WallpaperManager.getInstance(ctx).setBitmap(bmp, null, true, WallpaperManager.FLAG_LOCK)
            }.isSuccess
            handler.post { toast(getString(if (ok) R.string.wp_lock_done else R.string.wp_failed)) }
        }
    }

    private fun importWallpaper(uri: Uri, target: Int) {
        val ctx = applicationContext
        io.execute {
            val ok = runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                var sample = 1
                while (opts.outHeight / (sample * 2) >= 2600 || opts.outWidth / (sample * 2) >= 2600) sample *= 2
                val bmp = contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                } ?: error("decode")
                WallpaperView.customFile(ctx).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            }.isSuccess
            handler.post {
                if (ok) applyWallpaper(target, TwPrefs.WALLPAPER_CUSTOM) else toast(getString(R.string.wp_failed))
            }
        }
    }

    // ---- Wetter, Suche, Uhr --------------------------------------------------

    /** GrapheneOS: „Netzwerk“ ist eine abschaltbare Berechtigung (bei App-Updates nicht automatisch erteilt). */
    private fun hasNetwork(): Boolean =
        checkSelfPermission(android.Manifest.permission.INTERNET) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun explainNetwork() {
        AlertDialog.Builder(this)
            .setTitle(R.string.net_denied_title)
            .setMessage(R.string.net_denied_text)
            .setPositiveButton(R.string.net_open_settings) { _, _ ->
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } catch (_: ActivityNotFoundException) {
                    toast(getString(R.string.msg_launch_failed))
                }
            }
            .setNegativeButton(R.string.menu_cancel, null)
            .show()
    }

    private fun askCity() {
        if (!hasNetwork()) {
            explainNetwork()
            return
        }
        val input = EditText(this).apply {
            hint = getString(R.string.city_hint)
            setText(prefs.weatherCity)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        fun go(q: String) {
            if (q.isEmpty()) return
            weather.search(q) { places, err ->
                when {
                    places.isEmpty() && err != null && !hasNetwork() -> explainNetwork()
                    places.isEmpty() -> toast(if (err != null) getString(R.string.weather_failed) + " ($err)" else getString(R.string.city_none))
                    places.size == 1 -> weather.setPlace(places[0])
                    else -> choosePlace(places)
                }
            }
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle(R.string.city_title)
            .setView(padded(input))
            .setPositiveButton(android.R.string.search_go) { _, _ -> go(input.text.toString().trim()) }
            .setNegativeButton(R.string.menu_cancel, null)
            .create()
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                dlg.dismiss()
                go(input.text.toString().trim())
                true
            } else {
                false
            }
        }
        dlg.show()
    }

    private fun choosePlace(places: List<Place>) {
        AlertDialog.Builder(this)
            .setTitle(R.string.city_title)
            .setItems(places.map { it.display }.toTypedArray()) { _, i -> weather.setPlace(places[i]) }
            .show()
    }

    private fun openClock() {
        try {
            val intent = packageManager.getLaunchIntentForPackage("de.oxa.touchwiz.clock")
                ?.setAction(AlarmClock.ACTION_SHOW_ALARMS) ?: Intent(AlarmClock.ACTION_SHOW_ALARMS)
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            toast(getString(R.string.msg_launch_failed))
        }
    }

    private fun openSearch() {
        val input = EditText(this).apply {
            hint = getString(R.string.search_hint)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
        }
        val dlg = AlertDialog.Builder(this)
            .setView(padded(input))
            .setPositiveButton(android.R.string.search_go) { _, _ -> webSearch(input.text.toString()) }
            .setNegativeButton(R.string.menu_cancel, null)
            .create()
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                dlg.dismiss()
                webSearch(input.text.toString())
                true
            } else {
                false
            }
        }
        dlg.window?.setGravity(Gravity.TOP)
        dlg.show()
        input.requestFocus()
        dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
    }

    private fun webSearch(q: String) {
        val query = q.trim()
        if (query.isEmpty()) return
        val search = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(search)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                toast(getString(R.string.msg_no_search))
            }
        }
    }

    private fun openVoiceSearch() {
        try {
            startActivity(Intent(RecognizerIntent.ACTION_WEB_SEARCH).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.msg_no_voice))
        }
    }

    // ---- Einstellungen ---------------------------------------------------------

    private fun showSettings() {
        val items = listOf(
            getString(if (prefs.s3Icons) R.string.settings_icons_on else R.string.settings_icons_off),
            if (prefs.hasCity) getString(R.string.settings_city, prefs.weatherCity) else getString(R.string.settings_city_none),
            getString(R.string.home_set_wallpaper),
            getString(if (prefs.s3StatusBar) R.string.settings_statusbar_on else R.string.settings_statusbar_off),
            getString(R.string.settings_statusbar_system),
            getString(R.string.settings_notif_icons),
            if (prefs.s3Panel) "S3-Benachrichtigungsfeld: an (Test)" else "S3-Benachrichtigungsfeld: aus (Test)",
            getString(R.string.settings_default_home),
            getString(R.string.settings_reset),
            getString(R.string.settings_about),
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_title)
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    0 -> {
                        prefs.s3Icons = !prefs.s3Icons
                        icons.clear()
                        renderHome()
                        drawer?.render(repo.all)
                    }
                    1 -> askCity()
                    2 -> chooseWallpaper()
                    3 -> {
                        prefs.s3StatusBar = !prefs.s3StatusBar
                        applyStatusBarMode()
                        rebuild(insetTop.coerceAtLeast(0), insetBottom.coerceAtLeast(0))
                    }
                    4 -> explainAndOpen(R.string.statusbar_system_text, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    5 -> explainAndOpen(
                        R.string.statusbar_notif_text,
                        if (Build.VERSION.SDK_INT >= 30) {
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                ComponentName(this, S3NotificationListener::class.java).flattenToString(),
                            )
                        } else {
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        },
                    )
                    6 -> prefs.s3Panel = !prefs.s3Panel
                    7 -> try {
                        startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
                    } catch (_: ActivityNotFoundException) {
                        startActivity(Intent(Settings.ACTION_SETTINGS))
                    }
                    8 -> confirmReset()
                    9 -> AlertDialog.Builder(this)
                        .setTitle(R.string.app_name)
                        .setMessage(getString(R.string.about_text, TwCore.version()))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
            .show()
    }

    private fun explainAndOpen(text: Int, intent: Intent) {
        AlertDialog.Builder(this)
            .setMessage(text)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                try {
                    startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
            .setNegativeButton(R.string.menu_cancel, null)
            .show()
    }

    private fun confirmReset() {
        AlertDialog.Builder(this)
            .setMessage(R.string.settings_reset_confirm)
            .setPositiveButton(R.string.settings_reset) { _, _ ->
                model?.let { m -> m.appWidgetIds().forEach { runCatching { widgetHost.deleteAppWidgetId(it) } } }
                model?.close()
                model = null
                File(filesDir, WORKSPACE).delete()
                rebuild(insetTop.coerceAtLeast(0), insetBottom.coerceAtLeast(0))
            }
            .setNegativeButton(R.string.menu_cancel, null)
            .show()
    }

    // ---- Hilfsfunktionen -----------------------------------------------------

    private fun padded(v: View): View = FrameLayout(this).apply {
        setPadding(px(20f), px(8f), px(20f), 0)
        addView(v)
    }

    private fun launch(component: String) {
        val cn = ComponentName.unflattenFromString(component)
        if (cn == null) {
            toast(getString(R.string.msg_launch_failed))
            return
        }
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(cn)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            drawer?.close()
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.msg_launch_failed))
        } catch (_: SecurityException) {
            toast(getString(R.string.msg_launch_failed))
        }
    }

    private fun openAppInfo(component: String) {
        val pkg = ComponentName.unflattenFromString(component)?.packageName ?: return
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.msg_launch_failed))
        }
    }

    private fun uninstall(component: String) {
        val pkg = ComponentName.unflattenFromString(component)?.packageName ?: return
        try {
            startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.msg_launch_failed))
        }
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val WORKSPACE = "workspace.json"
        private const val WIDGET_HOST_ID = 0x5357
        private const val MAX_PAGES = 7
        private const val REQ_BIND_WIDGET = 11
        private const val REQ_CONFIG_WIDGET = 12
        private const val REQ_PICK_IMAGE = 13
    }
}
