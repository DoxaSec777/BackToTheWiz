package de.oxa.touchwiz.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Ein Element des Startbildschirms, Docks oder eines Ordners, wie vom Rust-Modell geliefert. */
data class Item(
    val id: Long,
    val kind: String,
    val container: String,
    val page: Int,
    val x: Int,
    val y: Int,
    val spanX: Int,
    val spanY: Int,
    val component: String,
    val user: Long,
    val folder: Long,
    val title: String,
) {
    val isHotseat: Boolean get() = container == "hotseat"
    val isDesktop: Boolean get() = container == "desktop"
    val inFolder: Boolean get() = container == "folder"
    val isApp: Boolean get() = kind == "app"
    val isFolder: Boolean get() = kind == "folder"
    val isWidget: Boolean get() = kind == "widget"

    /** System-Widget-ID bei "appwidget:<id>", sonst -1. */
    val appWidgetId: Int
        get() = if (isWidget && component.startsWith(APPWIDGET)) {
            component.removePrefix(APPWIDGET).toIntOrNull() ?: -1
        } else {
            -1
        }

    companion object {
        const val APPWIDGET = "appwidget:"
    }
}

/**
 * Dünner Kotlin-Wrapper um das Rust-Modell. Alle Änderungen laufen über [apply]
 * und werden im Rust-Kern atomar gespeichert. Nur vom Haupt-Thread benutzen.
 */
class LauncherModel private constructor(
    private var handle: Long,
    val fresh: Boolean,
) : AutoCloseable {

    var cols: Int = 4; private set
    var rows: Int = 4; private set
    var pages: Int = 7; private set
    var homePage: Int = 3; private set
    var hotseatSlots: Int = 4; private set
    var items: List<Item> = emptyList(); private set
    private var everOccupiedPages: List<Boolean> = emptyList()
    var lastError: String? = null; private set

    companion object {
        fun open(file: File, cols: Int, rows: Int): LauncherModel {
            val h = TwCore.modelOpen(file.absolutePath, cols, rows)
            check(h != 0L) { "Modell konnte nicht geöffnet werden: ${file.absolutePath}" }
            val fresh = TwCore.modelIsFresh(h)
            return LauncherModel(h, fresh).also { it.refresh() }
        }
    }

    private fun refresh() {
        updateFrom(JSONObject(TwCore.modelSnapshot(handle)))
    }

    private fun updateFrom(ws: JSONObject) {
        cols = ws.getInt("cols")
        rows = ws.getInt("rows")
        pages = ws.getInt("pages")
        homePage = ws.getInt("home_page")
        hotseatSlots = ws.getInt("hotseat_slots")
        // Fehlende/unvollständige Historie (z. B. alte JNI): keinen unbelegten
        // Lebenslauf behaupten, sondern den Hinweis vorsichtshalber unterdrücken.
        everOccupiedPages = ws.optJSONArray("ever_occupied_pages")?.let { history ->
            List(history.length()) { history.optBoolean(it, true) }
        } ?: emptyList()
        val arr = ws.getJSONArray("items")
        items = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Item(
                id = o.getLong("id"),
                kind = o.getString("kind"),
                container = o.getString("container"),
                page = o.optInt("page"),
                x = o.getInt("x"),
                y = o.getInt("y"),
                spanX = o.optInt("span_x", 1),
                spanY = o.optInt("span_y", 1),
                component = o.optString("component"),
                user = o.optLong("user"),
                folder = o.optLong("folder"),
                title = o.optString("title"),
            )
        }
    }

    /** Führt eine Operation aus. Liefert false bei Fehler (Grund in [lastError]). */
    fun apply(op: JSONObject): Boolean {
        check(handle != 0L) { "Modell ist geschlossen" }
        val res = JSONObject(TwCore.modelApply(handle, op.toString()))
        res.optJSONObject("ws")?.let { updateFrom(it) }
        val ok = res.optBoolean("ok", false)
        lastError = if (ok) null else res.optString("error", "unknown")
        return ok
    }

    fun initDefaults(defaults: JSONObject): Boolean {
        check(handle != 0L) { "Modell ist geschlossen" }
        val res = JSONObject(TwCore.modelInitDefaults(handle, defaults.toString()))
        res.optJSONObject("ws")?.let { updateFrom(it) }
        val ok = res.optBoolean("ok", false)
        lastError = if (ok) null else res.optString("error", "unknown")
        return ok
    }

    private fun op(name: String) = JSONObject().put("op", name)

    fun addApp(component: String, page: Int? = null, x: Int? = null, y: Int? = null, push: Boolean = false): Boolean {
        val o = op("add_app").put("component", component).put("user", 0).put("push", push)
        page?.let { o.put("page", it) }
        x?.let { o.put("x", it) }
        y?.let { o.put("y", it) }
        return apply(o)
    }

    fun addWidget(kind: String, page: Int, spanX: Int, spanY: Int, x: Int? = null, y: Int? = null, push: Boolean = false): Boolean {
        val o = op("add_widget").put("component", kind).put("page", page)
            .put("span_x", spanX).put("span_y", spanY).put("push", push)
        x?.let { o.put("x", it) }
        y?.let { o.put("y", it) }
        return apply(o)
    }

    fun move(id: Long, hotseat: Boolean, page: Int, x: Int, y: Int, push: Boolean = false): Boolean = apply(
        op("move").put("id", id)
            .put("container", if (hotseat) "hotseat" else "desktop")
            .put("page", page).put("x", x).put("y", y).put("push", push),
    )

    fun remove(id: Long): Boolean = apply(op("remove").put("id", id))

    fun addToHotseat(component: String, slot: Int): Boolean = apply(
        op("add_to_hotseat").put("component", component).put("user", 0).put("slot", slot),
    )

    /** Element [id] oder neue App [component] auf [target] fallen lassen (Ordner anlegen bzw. ergänzen). */
    fun merge(target: Long, id: Long? = null, component: String? = null, title: String = ""): Boolean {
        val o = op("merge").put("target", target).put("user", 0).put("title", title)
        id?.let { o.put("id", it) }
        component?.let { o.put("component", it) }
        return apply(o)
    }

    fun createFolder(page: Int, title: String, x: Int? = null, y: Int? = null, item: Long? = null, component: String? = null): Boolean {
        val o = op("create_folder").put("page", page).put("title", title).put("user", 0)
        x?.let { o.put("x", it) }
        y?.let { o.put("y", it) }
        item?.let { o.put("item", it) }
        component?.let { o.put("component", it) }
        return apply(o)
    }

    fun renameFolder(id: Long, title: String): Boolean = apply(op("rename_folder").put("id", id).put("title", title))
    fun reorderInFolder(id: Long, rank: Int): Boolean = apply(op("reorder_in_folder").put("id", id).put("rank", rank))

    fun prune(installed: List<String>): Boolean {
        val arr = JSONArray()
        installed.forEach { arr.put(JSONObject().put("component", it).put("user", 0)) }
        return apply(op("prune").put("installed", arr))
    }

    fun addPage(at: Int? = null): Boolean = apply(op("add_page").also { o -> at?.let { o.put("at", it) } })
    fun removePage(page: Int): Boolean = apply(op("remove_page").put("page", page))
    fun movePage(from: Int, to: Int): Boolean = apply(op("move_page").put("from", from).put("to", to))
    fun setHomePage(page: Int): Boolean = apply(op("set_home_page").put("page", page))

    fun item(id: Long): Item? = items.firstOrNull { it.id == id }
    fun itemsOnPage(page: Int): List<Item> = items.filter { it.isDesktop && it.page == page }
    /** Nur für gültige, aktuell leere und seit ihrer Anlage nie belegte Seiten. */
    fun shouldShowEmptyHint(page: Int): Boolean =
        page in 0 until pages && everOccupiedPages.getOrNull(page) == false &&
            items.none { it.isDesktop && it.page == page }
    fun dockItemAt(slot: Int): Item? = items.firstOrNull { it.isHotseat && it.x == slot }
    fun folderItems(folder: Long): List<Item> =
        items.filter { it.inFolder && it.folder == folder }.sortedWith(compareBy({ it.x }, { it.id }))

    /** Element, das die Zelle (x, y) auf Seite [page] belegt. */
    fun itemAtCell(page: Int, x: Int, y: Int): Item? = items.firstOrNull {
        it.isDesktop && it.page == page && x >= it.x && x < it.x + it.spanX && y >= it.y && y < it.y + it.spanY
    }

    /** Alle System-Widget-IDs (auch beim Entfernen von Seiten wichtig). */
    fun appWidgetIds(page: Int? = null): List<Int> =
        items.filter { it.appWidgetId >= 0 && (page == null || (it.isDesktop && it.page == page)) }.map { it.appWidgetId }

    override fun close() {
        if (handle != 0L) {
            TwCore.modelClose(handle)
            handle = 0L
        }
    }
}
