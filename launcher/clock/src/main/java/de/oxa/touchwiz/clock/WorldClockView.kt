package de.oxa.touchwiz.clock

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Portable S Duos-style world-clock tab. No network, GPS, Samsung services or sensors. */
class WorldClockView(private val activity: Activity) : LinearLayout(activity) {
    private val store = WorldStore(activity)
    private val ui = WorldModel.sduosUiSpec()
    private var cities = emptyList<SavedWorldCity>()
    private var catalogue = emptyList<WorldCity>()
    private var dataError = false
    private var catalogueError: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private var attached = false
    private val dialogs = mutableSetOf<Dialog>()
    private val dialogTicks = mutableMapOf<Dialog, () -> Unit>()
    private var pickerOverlay: FrameLayout? = null
    private var pickerTabs: View? = null
    private var pickerTabsVisibility = VISIBLE
    private val rows = mutableListOf<CityRow>()
    private val listColumn = ClockTheme.column(activity)
    private val listScroll = ScrollView(activity)
    private val mapColumn = ClockTheme.column(activity)
    private val page = FrameLayout(activity)
    private val content = ClockTheme.column(activity)
    private val emptyOverlay = FrameLayout(activity)
    private val body = FrameLayout(activity)
    private val map = OfflineMap()
    private val mapStatus = ClockTheme.text(activity, "", 13f, 0xFFB6CAD6.toInt())
    private val mapButton = ClockTheme.button(activity, "") { showMap(viewState.mode == WorldViewMode.LIST) }
    private val sortButton = ClockTheme.button(activity, "") { showSortOptions() }
    private var viewState = WorldViewState()
    private var mapAvailable = false
    private val warning = ClockTheme.text(activity, "", 14f, 0xFFFFD8A1.toInt())
    private val dateFormatter = DateTimeFormatter.ofPattern(WorldModel.originalDatePattern(), Locale.GERMAN)
    private val ticker = object : Runnable {
        override fun run() {
            if (!attached || !isShown || windowVisibility != VISIBLE) return
            updateTimes()
            handler.postDelayed(this, 1000L - Math.floorMod(System.currentTimeMillis(), 1000L))
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(ui.backgroundColor)
        addView(page, LayoutParams(-1, -1))
        page.addView(content, FrameLayout.LayoutParams(-1, -1))
        page.addView(emptyOverlay, FrameLayout.LayoutParams(-1, -1))
        emptyOverlay.isClickable = false
        // wc_home_main.xml: 50dp tw_sub_header with "Stadt hinzufügen" and the original globe/plus button.
        content.addView(s3SubHeader(activity, ui.headerTitle, 50f, "cp_worldclock_add_btn", null, { showCityPicker() }) { showOptions() })

        val controls = ClockTheme.row(activity).apply {
            setBackgroundColor(ui.backgroundColor)
            setPadding(dp(8), 0, dp(8), 0)
            visibility = GONE // Map and sorting are menu actions, as on the S Duos.
        }
        mapButton.apply {
            textSize = 14f
            minHeight = 0
            minimumHeight = 0
        }
        sortButton.apply {
            textSize = 14f
            minHeight = 0
            minimumHeight = 0
        }
        controls.addView(mapButton, LayoutParams(0, dp(48), 1f))
        controls.addView(sortButton, LayoutParams(0, dp(48), 1f))
        content.addView(controls, LayoutParams(-1, dp(48)))

        warning.setPadding(dp(16), dp(8), dp(16), dp(8))
        warning.setBackgroundColor(ui.backgroundColor)
        warning.setOnClickListener { showDataOptions() }
        content.addView(warning, LayoutParams(-1, -2))
        listScroll.isFillViewport = true
        listScroll.setBackgroundColor(ui.backgroundColor)
        listScroll.addView(listColumn, FrameLayout.LayoutParams(-1, -2))
        body.addView(listScroll, FrameLayout.LayoutParams(-1, -1))

        mapColumn.setBackgroundColor(ui.backgroundColor)
        mapColumn.addView(map, LinearLayout.LayoutParams(-1, 0, 1f))
        mapStatus.setPadding(dp(12), dp(5), dp(12), dp(5))
        mapColumn.addView(mapStatus, LinearLayout.LayoutParams(-1, -2))
        val mapControls = ClockTheme.row(activity).apply {
            setBackgroundColor(ui.backgroundColor)
            setPadding(dp(8), 0, dp(8), 0)
        }
        mapControls.addView(ClockTheme.button(activity, "−") { map.zoomBy(1f / 1.5f) },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        mapControls.addView(ClockTheme.button(activity, "Übersicht") { map.reset() },
            LinearLayout.LayoutParams(0, dp(48), 2f))
        mapControls.addView(ClockTheme.button(activity, "+") { map.zoomBy(1.5f) },
            LinearLayout.LayoutParams(0, dp(48), 1f))
        mapColumn.addView(mapControls, LinearLayout.LayoutParams(-1, -2))
        body.addView(mapColumn, FrameLayout.LayoutParams(-1, -1))
        mapColumn.visibility = GONE
        content.addView(body, LayoutParams(-1, 0, 1f))
        updateViewControls()
        reload()
    }

    private fun dp(value: Int) = ClockTheme.dp(activity, value)

    private fun setIcon(button: Button, key: String, sizeDp: Int) {
        ClockTheme.drawable(activity, key)?.let { drawable ->
            drawable.setBounds(0, 0, dp(sizeDp), dp(sizeDp))
            button.setCompoundDrawables(drawable, null, null, null)
            button.compoundDrawablePadding = dp(4)
        }
    }

    private fun track(dialog: AlertDialog, tick: (() -> Unit)? = null): AlertDialog {
        dialogs += dialog
        if (tick != null) dialogTicks[dialog] = tick
        dialog.setOnDismissListener { dialogs -= dialog; dialogTicks -= dialog }
        dialog.show()
        tick?.invoke()
        return dialog
    }

    private fun message(title: String, text: String) {
        track(AlertDialog.Builder(activity).setTitle(title).setMessage(text)
            .setPositiveButton("OK", null).create())
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private fun reload() {
        mapAvailable = store.mapAssetAvailable() && map.hasTexture
        try {
            val loaded = store.catalogue()
            catalogue = loaded.cities
            catalogueError = if (loaded.unsupported == 0) null else
                "${loaded.unsupported} ungültige oder von Android nicht unterstützte IANA-Orte wurden ausgelassen."
        } catch (_: Exception) {
            catalogueError = "Die Offline-Städteliste konnte nicht geladen werden. Erneut versuchen durch Antippen."
        }
        try {
            cities = store.all()
            dataError = false
        } catch (_: Exception) {
            // Keep the last successfully loaded state visible, but block writes until recovery.
            dataError = true
        }
        updateViewControls()
        rebuildRows()
    }

    private fun updateViewControls() {
        mapButton.text = WorldModel.viewButtonText(viewState.mode, mapAvailable)
        mapButton.contentDescription = if (viewState.mode == WorldViewMode.MAP)
            "Gespeicherte Städte als Liste anzeigen"
        else if (mapAvailable) "Offline-Weltkarte anzeigen"
        else WorldModel.mapUnavailableMessage()
        sortButton.text = WorldModel.sortButtonText(viewState.sort)
        sortButton.contentDescription = "${WorldModel.sortButtonText(viewState.sort)}; Sortierung ändern"
        mapStatus.text = if (mapAvailable)
            "Ziehen: verschieben · Punkte: Stadt auswählen · Zwei Finger oder +/-: zoomen"
        else WorldModel.mapUnavailableMessage()
    }

    private fun updateWarning() {
        val text = if (dataError)
            "Die gespeicherten Städte sind nicht lesbar. Keine Änderungen vorgenommen. Für Wiederherstellung antippen."
        else catalogueError
        warning.text = text.orEmpty()
        warning.visibility = if (text == null) GONE else VISIBLE
    }

    private fun save(next: List<SavedWorldCity>): Boolean {
        if (dataError) { showDataOptions(); return false }
        return try {
            store.save(next)
            // Readback is deliberate: never report a successful modification from a write alone.
            cities = store.all()
            rebuildRows()
            true
        } catch (_: Exception) {
            try { cities = store.all() } catch (_: Exception) { dataError = true }
            rebuildRows()
            message("Speichern nicht bestätigt", "Die Änderung konnte nicht sicher gespeichert werden. " +
                "Die zuletzt lesbare Städteliste wird angezeigt. Bitte freien Speicher und Entsperrung prüfen.")
            false
        }
    }

    private fun addCity(city: WorldCity): Boolean {
        val next = try { WorldModel.add(cities, city) } catch (error: IllegalArgumentException) {
            toast(error.message ?: "Stadt konnte nicht hinzugefügt werden.")
            return false
        }
        return save(next)
    }

    private fun showDataOptions() {
        if (!dataError) { reload(); return }
        track(AlertDialog.Builder(activity).setTitle("Gespeicherte Weltuhren")
            .setMessage("Die Datei wird nicht automatisch überschrieben. Erneut lesen oder die beschädigte Liste " +
                "nach Sicherung ausdrücklich zurücksetzen?")
            .setPositiveButton("Erneut lesen") { _, _ -> reload() }
            .setNeutralButton("Zurücksetzen") { _, _ ->
                track(AlertDialog.Builder(activity).setTitle("Städteliste zurücksetzen?")
                    .setMessage("Alle gespeicherten Weltuhren werden entfernt. Die bisherige Datei bleibt als " +
                        "private Sicherung im App-Speicher erhalten.")
                    .setNegativeButton("Abbrechen", null)
                    .setPositiveButton("Zurücksetzen") { _, _ ->
                        try { store.resetDamaged(); reload() }
                        catch (_: Exception) { message("Zurücksetzen fehlgeschlagen", "Die ursprünglichen Daten wurden nicht absichtlich gelöscht. Bitte Speicher und Entsperrung prüfen.") }
                    }.create())
            }.setNegativeButton("Abbrechen", null).create())
    }

    private data class CityRow(
        val item: SavedWorldCity,
        val time: TextView,
        val details: TextView,
        val analog: WorldAnalogClock
    )

    private fun dipText(view: TextView, size: Int) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
    }

    private fun rebuildRows() {
        rows.clear()
        listColumn.removeAllViews()
        listColumn.setBackgroundColor(ui.backgroundColor)
        emptyOverlay.removeAllViews()
        emptyOverlay.visibility = if (cities.isEmpty() && viewState.mode == WorldViewMode.LIST) VISIBLE else GONE
        if (cities.isEmpty()) {
            val empty = ClockTheme.column(activity).apply {
                gravity = Gravity.CENTER
                isFocusable = true
                contentDescription = "Keine Städte. Stadt hinzufügen"
                setOnClickListener { showCityPicker() }
            }
            // Selector normal, 168px at hdpi. Center over the entire wc_home_main parent, not below its header.
            val emptyIcon = ClockTheme.image(activity, "cp_nocity_normal_n_focus")
            empty.addView(emptyIcon, LayoutParams(dp(112), dp(112)))
            empty.addView(ClockTheme.text(activity, "Keine Städte", 21f, 0xFF3D444B.toInt()).apply {
                gravity = Gravity.CENTER
                dipText(this, 21)
                setShadowLayer(0f, 0f, 0f, 0)
            }, LayoutParams(-1, -2))
            emptyOverlay.addView(empty, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        }
        cities.forEach { item ->
            val root = LinearLayout(activity).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(ui.backgroundColor)
                setPadding(dp(16), 0, dp(5), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener { showDst(item.city.zone) }
                setOnLongClickListener { editCity(item.city.zone); true }
            }
            val left = ClockTheme.column(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            left.addView(ClockTheme.text(activity, "${item.city.name} / ${country(item.city)}", 17f, 0xFFB6CAD6.toInt()).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                dipText(this, ui.cityNameDip)
                includeFontPadding = false
            }, LayoutParams(-1, -2))
            val clock = ClockTheme.text(activity, "", 36f, 0xFFD7D7D7.toInt()).apply {
                dipText(this, ui.digitalTimeDip)
                includeFontPadding = false
            }
            left.addView(clock, LayoutParams(-1, -2))
            val details = ClockTheme.text(activity, "", 17f, 0xFFB6CAD6.toInt()).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                dipText(this, ui.dateDifferenceDip)
                includeFontPadding = false
            }
            left.addView(details, LayoutParams(-1, -2))
            root.addView(left, LayoutParams(0, -1, 1f))
            val analog = WorldAnalogClock(activity)
            analog.contentDescription = "Analoguhr ${item.city.name}"
            root.addView(analog, LayoutParams(dp(ui.analogClockDp), dp(ui.analogClockDp)))
            listColumn.addView(root, LayoutParams(-1, dp(ui.rowHeightDp)))
            listColumn.addView(ClockTheme.line(activity).apply { setBackgroundColor(0xFF464646.toInt()) })
            rows += CityRow(item, clock, details, analog)
        }
        updateWarning()
        updateTimes()
    }

    private fun country(city: WorldCity): String = WorldModel.localizedCountry(city.country)

    private fun clockText(time: WorldTime): String = if (DateFormat.is24HourFormat(activity))
        time.local.format(DateTimeFormatter.ofPattern("HH:mm", Locale.GERMAN))
    else time.local.format(DateTimeFormatter.ofPattern("h:mm", Locale.GERMAN)) +
        if (time.local.hour < 12) " vorm." else " nachm."

    private fun relativeDay(value: Long): String = when (value) {
        -1L -> "gestern"; 0L -> "heute"; 1L -> "morgen"
        else -> if (value < 0) "vor ${-value} Tagen" else "in $value Tagen"
    }

    private fun updateTimes() {
        val instant = Instant.now()
        val deviceZone = ZoneId.systemDefault()
        rows.forEach { row ->
            val time = WorldModel.time(row.item, instant, deviceZone)
            row.time.text = clockText(time)
            row.details.text = time.local.format(dateFormatter)
            row.analog.setTime(time.local)
        }
        dialogTicks.toMap().forEach { (dialog, tick) -> if (dialog.isShowing) tick() }
    }

    private fun showMap(show: Boolean) {
        viewState = viewState.copy(mode = if (show) WorldViewMode.MAP else WorldViewMode.LIST)
        listScroll.visibility = if (show) GONE else VISIBLE
        mapColumn.visibility = if (show) VISIBLE else GONE
        emptyOverlay.visibility = if (!show && cities.isEmpty()) VISIBLE else GONE
        updateViewControls()
        if (show) map.invalidate()
    }

    private fun showSortOptions() {
        val options = WorldModel.sortOptions()
        val selected = options.indexOfFirst { it.first == viewState.sort }.coerceAtLeast(0)
        track(AlertDialog.Builder(activity).setTitle("Städte sortieren")
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), selected) { dialog, position ->
                val sort = options[position].first
                if (save(WorldModel.sort(cities, sort, Instant.now()))) {
                    viewState = viewState.copy(sort = sort)
                    updateViewControls()
                    dialog.dismiss()
                }
            }.setNegativeButton("Abbrechen", null).create())
    }

    private fun showOptions() {
        val mapLabel = if (viewState.mode == WorldViewMode.LIST) "Weltkarte anzeigen" else "Liste anzeigen"
        val labels = arrayOf("Stadt hinzufügen", "Städte löschen", "Reihenfolge ändern", "Sortieren", mapLabel)
        track(AlertDialog.Builder(activity).setTitle("Weltuhr-Optionen").setItems(labels) { _, index ->
            when (index) {
                0 -> showCityPicker()
                1 -> deleteCities()
                2 -> reorderCities()
                3 -> showSortOptions()
                4 -> showMap(viewState.mode == WorldViewMode.LIST)
            }
        }.setNegativeButton("Schließen", null).create())
    }

    private fun reorderCities() {
        if (cities.isEmpty()) { toast("Keine Städte vorhanden."); return }
        track(AlertDialog.Builder(activity).setTitle("Reihenfolge ändern")
            .setItems(cities.map { it.city.name }.toTypedArray()) { _, index -> editCity(cities[index].city.zone) }
            .setNegativeButton("Abbrechen", null).create())
    }

    private fun showDst(zone: String) {
        val item = cities.find { it.city.zone == zone } ?: return
        val options = WorldModel.sduosDstOptions()
        track(AlertDialog.Builder(activity).setTitle("Sommerzeit · ${item.city.name}")
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == item.dst }) { dialog, position ->
                if (save(cities.map { if (it.city.zone == zone) it.copy(dst = options[position].first) else it })) dialog.dismiss()
            }.setNegativeButton("Abbrechen", null).create())
    }

    private fun editCity(zone: String) {
        val index = cities.indexOfFirst { it.city.zone == zone }
        if (index < 0) return
        val city = cities[index].city
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        actions += "Sommerzeit einstellen" to { showDst(zone) }
        actions += "Auf Karte zeigen" to { showMap(true); map.focus(city) }
        if (index > 0) actions += "Nach oben" to { save(WorldModel.move(cities, index, index - 1)); Unit }
        if (index < cities.lastIndex) actions += "Nach unten" to { save(WorldModel.move(cities, index, index + 1)); Unit }
        actions += "Position wählen" to {
            track(AlertDialog.Builder(activity).setTitle("Position · ${city.name}")
                .setItems(cities.mapIndexed { n, item -> "${n + 1}. ${item.city.name}" }.toTypedArray()) { _, target ->
                    val current = cities.indexOfFirst { it.city.zone == zone }
                    save(WorldModel.move(cities, current, target))
                }.setNegativeButton("Abbrechen", null).create())
            Unit
        }
        actions += "Löschen" to {
            track(AlertDialog.Builder(activity).setTitle("${city.name} löschen?")
                .setPositiveButton("Löschen") { _, _ -> save(cities.filterNot { it.city.zone == zone }) }
                .setNegativeButton("Abbrechen", null).create())
            Unit
        }
        track(AlertDialog.Builder(activity).setTitle(city.name).setItems(actions.map { it.first }.toTypedArray()) {
                _, choice -> actions[choice].second()
        }.setNegativeButton("Schließen", null).create())
    }

    private fun deleteCities() {
        if (cities.isEmpty()) { toast("Keine gespeicherten Städte vorhanden."); return }
        val snapshot = cities.toList()
        val selected = BooleanArray(snapshot.size)
        track(AlertDialog.Builder(activity).setTitle("Städte zum Löschen auswählen")
            .setMultiChoiceItems(snapshot.map { it.city.name }.toTypedArray(), selected) { _, index, checked -> selected[index] = checked }
            .setPositiveButton("Löschen") { _, _ ->
                val zones = snapshot.filterIndexed { index, _ -> selected[index] }.map { it.city.zone }.toSet()
                if (zones.isNotEmpty()) save(cities.filterNot { it.city.zone in zones })
                else toast("Keine Städte ausgewählt.")
            }.setNegativeButton("Abbrechen", null).create())
    }

    private fun showMapCity(city: WorldCity) {
        val details = ClockTheme.text(activity, "", 17f).apply {
            setPadding(dp(22), dp(12), dp(22), dp(18))
        }
        val saved = cities.find { it.city.zone == city.zone }
        val builder = AlertDialog.Builder(activity)
            .setTitle(city.name)
            .setView(details)
            .setNegativeButton("Schließen", null)
        if (saved == null) builder.setPositiveButton("Hinzufügen", null)
        else builder.setPositiveButton("Sommerzeit") { _, _ -> showDst(city.zone) }
        val dialog = builder.create()
        track(dialog) {
            val item = saved ?: SavedWorldCity(city)
            val time = WorldModel.time(item, Instant.now(), ZoneId.systemDefault())
            val dst = when (item.dst) {
                DstMode.AUTO -> if (time.hasDst) "Sommerzeit (Auto)" else "Normalzeit (Auto)"
                DstMode.OFF -> "Normalzeit (Aus)"
                DstMode.PLUS_ONE -> "+1 Stunde (manuell)"
            }
            details.text = "${country(city)}\n${clockText(time)} · ${time.local.format(dateFormatter)}\n" +
                "${relativeDay(time.dayDifference)} · ${WorldModel.offsetLabel(time.local.offset.totalSeconds)}\n" +
                "${city.zone} · $dst\n\n" +
                String.format(Locale.GERMAN, "IANA-Koordinaten: %.4f°, %.4f°", city.lat, city.lon)
        }
        if (saved == null) dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (addCity(city)) dialog.dismiss()
        }
    }

    /** Consume navigation Back only while the in-view city picker is open. */
    fun consumeBack(): Boolean {
        if (pickerOverlay == null) return false
        closeCityPicker()
        return true
    }

    private fun closeCityPicker() {
        pickerOverlay?.let { page.removeView(it) }
        pickerOverlay = null
        pickerTabs?.visibility = pickerTabsVisibility
        pickerTabs = null
        rebuildRows()
    }

    private fun showCityPicker() {
        if (pickerOverlay != null) return
        if (dataError) { showDataOptions(); return }
        if (catalogue.isEmpty()) { reload(); if (catalogue.isEmpty()) {
            message("Städteliste nicht verfügbar", "Die Offline-IANA-Städteliste fehlt oder ist nicht lesbar. " +
                "Es werden keine erfundenen Orte als Ersatz angeboten."); return
        } }
        val overlay = FrameLayout(activity).apply {
            setBackgroundColor(Color.BLACK)
            isFocusableInTouchMode = true
            contentDescription = "Stadt hinzufügen. Offline-IANA-Katalog"
        }
        val column = ClockTheme.column(activity)
        val titleBar = ClockTheme.row(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = ClockTheme.drawable(activity, "cp_tw_sub_header_bg_dark")
        }
        titleBar.addView(ClockTheme.text(activity, "‹", 42f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            contentDescription = "Zurück"
            isClickable = true
            isFocusable = true
            setOnClickListener { closeCityPicker() }
        }, LinearLayout.LayoutParams(dp(48), dp(56)))
        titleBar.addView(ClockTheme.image(activity, "cp_worldclock_header_icon").apply {
            contentDescription = "ClockPackage"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }, LinearLayout.LayoutParams(dp(48), dp(56)))
        titleBar.addView(ClockTheme.text(activity, ui.headerTitle, 22f, 0xFFE7E7E7.toInt()).apply {
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
        }, LinearLayout.LayoutParams(0, -1, 1f))
        column.addView(titleBar, LinearLayout.LayoutParams(-1, dp(56)))

        val searchArea = ClockTheme.row(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(11), 0, 0, 0)
            setBackgroundColor(0xFF17232B.toInt())
        }
        val search = EditText(activity).apply {
            hint = "Städte suchen"
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF8B8B8B.toInt())
            typeface = ClockTheme.font(activity)
            textSize = 18f
            setSingleLine(true)
            includeFontPadding = false
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setCompoundDrawablesWithIntrinsicBounds(ClockTheme.drawable(activity, "cp_worldclock_icon_search"), null, null, null)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x00151E24)
                setStroke(dp(1), 0xFF52616A.toInt())
                cornerRadius = dp(3).toFloat()
            }
            setPadding(dp(15), 0, dp(8), 0)
        }
        searchArea.addView(search, LinearLayout.LayoutParams(0, dp(50), 1f))
        val locationDrawable = ClockTheme.drawable(activity, "cp_worldclock_current_button")
        searchArea.addView(ClockTheme.text(activity, if (locationDrawable == null) "◎" else "", 30f, 0xFF94AFC0.toInt()).apply {
            gravity = Gravity.CENTER
            background = locationDrawable
            contentDescription = "Standortauswahl nicht verfügbar; kein GPS wird angefordert. Bitte Stadt manuell suchen."
            isClickable = true
            isFocusable = true
            setOnClickListener { message("Standort nicht verfügbar", "Diese Offline-Version verwendet kein GPS. Bitte eine Stadt manuell suchen.") }
        }, LinearLayout.LayoutParams(dp(50), dp(50)))
        column.addView(searchArea, LinearLayout.LayoutParams(-1, dp(50)))

        val listArea = ClockTheme.row(activity).apply { setBackgroundColor(Color.BLACK) }
        val results = ListView(activity).apply {
            divider = ColorDrawable(0xFF303030.toInt())
            dividerHeight = dp(1)
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        var matches = WorldModel.search(catalogue, "")
        val adapter = object : BaseAdapter() {
            override fun getCount() = matches.size
            override fun getItem(position: Int): WorldCity = matches[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, recycled: View?, parent: ViewGroup?): View {
                val city = getItem(position)
                return ClockTheme.row(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(11), 0, 0, 0)
                    minimumHeight = dp(58)
                    val flag = ImageView(activity).apply {
                        val key = WorldModel.countryFlagKey(city.country)
                        setImageDrawable(ClockTheme.drawable(activity, key) ?: ClockTheme.drawable(activity, "cp_flag_null"))
                        contentDescription = "Flagge ${country(city)}"
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                    }
                    addView(flag, LinearLayout.LayoutParams(dp(43), dp(29)).apply { rightMargin = dp(11) })
                    val labels = ClockTheme.column(activity)
                    labels.addView(ClockTheme.text(activity, "${city.name} / ${country(city)}", 18f, 0xFFD7D7D7.toInt()).apply {
                        includeFontPadding = false
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(-1, -2))
                    val offset = java.time.ZoneId.of(city.zone).rules.getOffset(Instant.now()).totalSeconds
                    labels.addView(ClockTheme.text(activity, WorldModel.gmtLabel(offset), 16f, 0xFF2FA6D7.toInt()).apply {
                        includeFontPadding = false
                    }, LinearLayout.LayoutParams(-1, -2))
                    addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                }
            }
        }
        results.adapter = adapter
        listArea.addView(results, LinearLayout.LayoutParams(0, -1, 1f))
        val index = ClockTheme.column(activity).apply {
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF17232B.toInt())
            contentDescription = "A-Z-Index"
        }
        WorldModel.pickerIndex().forEach { letter ->
            index.addView(ClockTheme.text(activity, letter.toString(), 14f, 0xFF7691A0.toInt()).apply {
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    matches.indexOfFirst { it.name.firstOrNull()?.uppercaseChar() == letter }
                        .takeIf { it >= 0 }?.let(results::setSelection)
                }
            }, LinearLayout.LayoutParams(dp(24), 0, 1f))
        }
        listArea.addView(index, LinearLayout.LayoutParams(dp(24), -1))
        column.addView(listArea, LinearLayout.LayoutParams(-1, 0, 1f))
        overlay.addView(column, FrameLayout.LayoutParams(-1, -1))
        page.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        pickerOverlay = overlay
        pickerTabs = activity.window.decorView.findViewWithTag<View>("clock_tabs")
        pickerTabs?.let { pickerTabsVisibility = it.visibility; it.visibility = GONE }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                matches = WorldModel.search(catalogue, s?.toString().orEmpty())
                adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        results.setOnItemClickListener { _, _, position, _ ->
            if (addCity(matches[position])) closeCityPicker()
        }
        overlay.requestFocus()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        reload()
        scheduleTicker()
    }

    override fun onDetachedFromWindow() {
        attached = false
        handler.removeCallbacks(ticker)
        closeCityPicker()
        dialogs.toList().forEach { it.dismiss() }
        dialogTicks.clear()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (attached) scheduleTicker()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        // Framework may invoke this while the constructor is still initializing fields.
        if (attached) scheduleTicker()
    }

    private fun scheduleTicker() {
        handler.removeCallbacks(ticker)
        if (attached && isShown && windowVisibility == VISIBLE) handler.post(ticker)
    }

    /** A real-coordinate map that is inert when the generated texture is absent. */
    private inner class OfflineMap : View(activity) {
        private val texture = ClockTheme.drawable(activity, "cp_worldmap")
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private var zoom = 1f
        private var panX = 0f
        private var panY = 0f
        private var lastX = 0f
        private var lastY = 0f
        private var downX = 0f
        private var downY = 0f
        private var moved = false
        private var touchPoint: Pair<Float, Float>? = null
        private val scaler = ScaleGestureDetector(activity,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    moved = true
                    zoomBy(detector.scaleFactor, detector.focusX, detector.focusY)
                    return true
                }
            })

        val hasTexture: Boolean get() = texture != null

        init {
            contentDescription = if (hasTexture)
                "Offline-Weltkarte. Mit zwei Fingern oder Plus und Minus vergrößern; durch Ziehen verschieben und Stadtpunkte antippen."
            else WorldModel.mapUnavailableMessage()
            isClickable = true
            isFocusable = true
            setBackgroundColor(ui.backgroundColor)
        }

        fun reset() {
            zoom = 1f
            panX = 0f
            panY = 0f
            invalidate()
        }

        private fun geometry() {
            val normalized = WorldModel.normalizeViewport(
                WorldViewState(WorldViewMode.MAP, viewState.sort, zoom.toDouble(), panX.toDouble(), panY.toDouble()),
                max(1, width).toDouble(), max(1, height).toDouble()
            )
            zoom = normalized.zoom.toFloat()
            panX = normalized.panX.toFloat()
            panY = normalized.panY.toFloat()
            val viewport = WorldProjection.viewport(width.coerceAtLeast(1).toDouble(), height.coerceAtLeast(1).toDouble(),
                zoom.toDouble(), panX.toDouble(), panY.toDouble())
            rect.set(viewport.left.toFloat(), viewport.top.toFloat(),
                (viewport.left + viewport.width).toFloat(), (viewport.top + viewport.height).toFloat())
        }

        fun zoomBy(factor: Float, focusX: Float = width / 2f, focusY: Float = height / 2f) {
            if (!factor.isFinite() || factor <= 0f || !hasTexture) return
            geometry()
            val old = zoom
            zoom = (zoom * factor).coerceIn(1f, 8f)
            val ratio = zoom / old
            panX = (panX + width / 2f - focusX) * ratio - width / 2f + focusX
            panY = (panY + height / 2f - focusY) * ratio - height / 2f + focusY
            geometry()
            invalidate()
        }

        fun focus(city: WorldCity) {
            if (!hasTexture) {
                toast(WorldModel.mapUnavailableMessage())
                return
            }
            post {
                zoom = max(zoom, 3f)
                panX = 0f
                panY = 0f
                geometry()
                val point = point(city)
                panX = width / 2f - point.first
                panY = height / 2f - point.second
                geometry()
                invalidate()
            }
        }

        private fun point(city: WorldCity): Pair<Float, Float> {
            val point = WorldProjection.flat(city.lat, city.lon)
            return Pair(rect.left + point.x.toFloat() * rect.width(), rect.top + point.y.toFloat() * rect.height())
        }

        private fun allPoints(): List<WorldCity> = (catalogue + cities.map { it.city }).distinctBy { it.zone }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            geometry()
            if (texture == null) {
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                paint.textSize = dp(16).toFloat()
                paint.typeface = ClockTheme.font(activity)
                canvas.drawText(WorldModel.mapUnavailableMessage(), dp(12).toFloat(), height / 2f, paint)
                return
            }
            canvas.save()
            canvas.clipRect(rect)
            texture.bounds = Rect(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
            texture.draw(canvas)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1).toFloat()
            paint.color = 0x334CC5EB
            for (lon in -180..180 step 30) {
                val x = rect.left + (lon + 180f) / 360f * rect.width()
                canvas.drawLine(x, rect.top, x, rect.bottom, paint)
            }
            for (lat in -90..90 step 30) {
                val y = rect.top + (90f - lat) / 180f * rect.height()
                canvas.drawLine(rect.left, y, rect.right, y, paint)
            }
            val saved = cities.map { it.city.zone }.toSet()
            paint.style = Paint.Style.FILL
            allPoints().filter { it.zone !in saved }.forEach { city ->
                val (x, y) = point(city)
                paint.color = 0xDDC6DFEA.toInt()
                canvas.drawCircle(x, y, dp(2).toFloat(), paint)
            }
            cities.forEach { item ->
                val (x, y) = point(item.city)
                paint.color = Color.BLACK
                canvas.drawCircle(x, y, dp(6).toFloat(), paint)
                paint.color = 0xFFFFD15D.toInt()
                canvas.drawCircle(x, y, dp(4).toFloat(), paint)
                paint.textSize = dp(12).toFloat()
                paint.typeface = ClockTheme.font(activity)
                val labelWidth = paint.measureText(item.city.name)
                val labelX = (x + dp(8)).coerceIn(0f, max(0f, width.toFloat() - labelWidth - dp(4)))
                val labelY = (y - dp(7)).coerceIn(dp(15).toFloat(), max(dp(15).toFloat(), height.toFloat() - dp(4)))
                paint.color = 0xC0101B24.toInt()
                canvas.drawRect(labelX - dp(2), labelY - dp(13), labelX + labelWidth + dp(2), labelY + dp(3), paint)
                paint.color = Color.WHITE
                canvas.drawText(item.city.name, labelX, labelY, paint)
            }
            canvas.restore()
            paint.color = Color.WHITE
            paint.textSize = dp(12).toFloat()
            canvas.drawText(String.format(Locale.GERMAN, "%.1f× · Gelb: gespeichert", zoom), dp(10).toFloat(), dp(20).toFloat(), paint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!hasTexture) {
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                return true
            }
            scaler.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    lastX = event.x
                    lastY = event.y
                    downX = event.x
                    downY = event.y
                    moved = false
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> moved = true
                MotionEvent.ACTION_MOVE -> {
                    if (!scaler.isInProgress && event.pointerCount == 1) {
                        if (hypot(event.x - downX, event.y - downY) > dp(8)) moved = true
                        if (moved) {
                            panX += event.x - lastX
                            panY += event.y - lastY
                            geometry()
                            invalidate()
                        }
                    }
                    lastX = event.x
                    lastY = event.y
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val remaining = if (event.actionIndex == 0) 1 else 0
                    if (remaining < event.pointerCount) {
                        lastX = event.getX(remaining)
                        lastY = event.getY(remaining)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (!moved) {
                        touchPoint = event.x to event.y
                        performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    moved = true
                }
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            val tap = touchPoint
            touchPoint = null
            if (tap == null) {
                if (hasTexture) showCityPicker() else toast(WorldModel.mapUnavailableMessage())
                return true
            }
            geometry()
            val near = allPoints().map { city ->
                val (x, y) = point(city)
                city to hypot(x - tap.first, y - tap.second)
            }.filter { it.second <= dp(24) }.sortedBy { it.second }.take(12).map { it.first }
            when (near.size) {
                0 -> toast("Kein Stadtpunkt getroffen. Vergrößern oder die Suche verwenden.")
                1 -> showMapCity(near.first())
                else -> track(AlertDialog.Builder(activity).setTitle("Stadt auswählen")
                    .setItems(near.map { "${it.name} · ${country(it)}" }.toTypedArray()) { _, index -> showMapCity(near[index]) }
                    .setNegativeButton("Abbrechen", null).create())
            }
            return true
        }
    }
}

private class WorldAnalogClock(context: Context) : View(context) {
    private val dial = firstDrawable("cp_clock_white", "cp_clock_dark")
    private val hourHand = firstDrawable("cp_world_clock_black_hour", "cp_world_clock_white_hour")
    private val minuteHand = firstDrawable("cp_world_clock_black_minute", "cp_world_clock_white_minute")
    private val secondHand = firstDrawable("cp_world_clock_black_second", "cp_world_clock_white_second")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var time = OffsetDateTime.now()
    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            postDelayed(this, 1000L - Math.floorMod(System.currentTimeMillis(), 1000L))
        }
    }

    private fun firstDrawable(vararg keys: String): Drawable? =
        keys.firstNotNullOfOrNull { ClockTheme.drawable(context, it) }

    fun setTime(value: OffsetDateTime) {
        time = value
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(tick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val side = min(width, height).toFloat()
        if (side <= 0f) return
        val left = (width - side) / 2f
        val top = (height - side) / 2f
        val center = side / 2f
        canvas.save()
        canvas.translate(left, top)
        dial?.let {
            it.bounds = Rect(0, 0, side.toInt(), side.toInt())
            it.draw(canvas)
        } ?: run {
            paint.style = Paint.Style.FILL
            paint.color = 0xFFE8E8E8.toInt()
            canvas.drawCircle(center, center, side * .47f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = side * .025f
            paint.color = 0xFF303030.toInt()
            canvas.drawCircle(center, center, side * .47f, paint)
        }
        val hourAngle = (time.hour % 12) * 30f + time.minute * .5f
        val minuteAngle = time.minute * 6f + time.second * .1f
        val secondAngle = time.second * 6f
        drawHand(canvas, hourHand, hourAngle, side * .27f, side * .045f)
        drawHand(canvas, minuteHand, minuteAngle, side * .37f, side * .03f)
        drawHand(canvas, secondHand, secondAngle, side * .4f, side * .015f)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF202020.toInt()
        canvas.drawCircle(center, center, side * .035f, paint)
        canvas.restore()
    }

    private fun drawHand(canvas: Canvas, drawable: Drawable?, angle: Float, length: Float, width: Float) {
        val center = min(this.width, this.height) / 2f
        if (drawable != null) {
            canvas.save()
            canvas.rotate(angle, center, center)
            drawable.bounds = Rect((center - width).toInt(), (center - length).toInt(),
                (center + width).toInt(), (center + length * .15f).toInt())
            drawable.draw(canvas)
            canvas.restore()
            return
        }
        val radians = Math.toRadians(angle.toDouble())
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = width
        paint.color = if (angle == time.second * 6f) 0xFFB3261E.toInt() else 0xFF202020.toInt()
        canvas.drawLine(center, center, center + sin(radians).toFloat() * length,
            center - cos(radians).toFloat() * length, paint)
    }
}
