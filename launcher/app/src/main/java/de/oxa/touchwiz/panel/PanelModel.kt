package de.oxa.touchwiz.panel

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Android-freie Regeln des S3-Benachrichtigungsfelds (SystemUI I9300XXUGOL2, Android 4.3).
 * Quellen: QuickSettingPanel/QuickSettingButton/SilentModeQuickSettingButton (SystemUI),
 * DatabaseHelper.getQuickSettingsList (SecSettingsProvider), status_bar_expanded.xml.
 */

/** Zustand einer Schnelleinstellungstaste wie QuickSettingButton.setActivateStatus (1/2/3). */
enum class ToggleState { ON, OFF, DIM }

/**
 * Tasten in der Werksreihenfolge `quick_settings_list` nach dem Gerätefilter des S3
 * (getQuickSettingsList: AirView/AirGesture/SmartPause/SmartScroll/PersonalMode entfallen).
 * [icon] ist der Präfix der tw-assets-Grafiken `qp_ic_<icon>_{on,off,dim}`.
 */
enum class ToggleId(val label: String, val icon: String) {
    WIFI("WLAN", "wifi"),
    LOCATION("GPS", "gps"),
    SILENT_MODE("Ton", "sound"),
    AUTO_ROTATE("Bildschirm\ndrehen", "rotation"),
    BLUETOOTH("Bluetooth", "bluetooth"),
    EBOOK("Lese-\nModus", "reading"),
    MOBILE_DATA("Mobile\nDaten", "data"),
    DORMANT_MODE("Ruhe-\nmodus", "dormant"),
    POWER_SAVING("Energie\nsparen", "powersave"),
    MULTI_WINDOW("Multi-\nWindow", "multiwindow"),
    SCREEN_MIRRORING("Screen\nMirroring", "cast"),
    WIFI_HOTSPOT("WLAN-\nHotspot", "hotspot"),
    S_BEAM("S Beam", "sbeam"),
    NFC("NFC", "nfc"),
    DRIVING_MODE("Freisprech-\nmodus", "driving"),
    SMART_STAY("Smart\nStay", "smartstay"),
    SYNC("Sync", "sync"),
    AIRPLANE_MODE("Offline-\nModus", "airplane"),
}

object PanelModel {
    /** `notification_panel_active_number_of_apps` für 320 dpi (getDefQuickBtnNum → 10). */
    const val SINGLE_LINE_BUTTONS = 10
    /** `quick_settings_num_columns`. */
    const val COLUMNS = 5

    val defaultOrder: List<ToggleId> = ToggleId.values().toList()

    /** Liest eine gespeicherte Reihenfolge; unbekannte/doppelte Einträge fallen weg, fehlende hinten an. */
    fun parseOrder(saved: String?): List<ToggleId> {
        if (saved.isNullOrBlank()) return defaultOrder
        val byName = ToggleId.values().associateBy { it.name }
        val seen = LinkedHashSet<ToggleId>()
        saved.split(';').mapNotNull { byName[it.trim()] }.forEach { seen += it }
        defaultOrder.forEach { if (it !in seen) seen += it }
        return seen.toList()
    }

    fun formatOrder(order: List<ToggleId>): String = order.joinToString(";") { it.name }

    /** `quick_setting_active_apps_min_num` (SecSettings). */
    const val MIN_ACTIVE = 5

    /** Aktive Tasten (oben im Feld) und verfügbare Tasten wie NotificationPanelMenu.loadAppslist. */
    data class Layout(val active: List<ToggleId>, val available: List<ToggleId>) {
        val order: List<ToggleId> get() = active + available
        val count: Int get() = active.size
    }

    fun layout(saved: String?, activeCount: Int): Layout {
        val order = parseOrder(saved)
        val n = activeCount.coerceIn(minOf(MIN_ACTIVE, order.size), order.size)
        return Layout(order.take(n), order.drop(n))
    }

    val defaultLayout: Layout get() = layout(null, SINGLE_LINE_BUTTONS)

    /** Ergebnis einer Bearbeitung; [error] = Mindestanzahl erreicht (Layout unverändert). */
    data class Edit(val layout: Layout, val error: Boolean = false)

    /** Position einer Taste: [available] = untere Fläche, [index] innerhalb der Fläche. */
    data class Slot(val available: Boolean, val index: Int)

    /**
     * Ablegen auf einer Taste bzw. leeren Fläche (changeQuickSettingsByPanel): belegte Taste → tauschen,
     * leerer Platz → ans Ende der Zielfläche verschieben (Mindestanzahl aktiver Tasten beachten).
     */
    fun dropOnPanel(l: Layout, from: Slot, to: Slot): Edit {
        val a = l.active.toMutableList()
        val v = l.available.toMutableList()
        val src = if (from.available) v else a
        val dst = if (to.available) v else a
        if (from.index !in src.indices) return Edit(l)
        if (to.index >= dst.size) {
            if (!from.available && to.available && a.size <= MIN_ACTIVE) return Edit(l, true)
            if (src === dst) return Edit(l)
            dst.add(src.removeAt(from.index))
        } else {
            val t = src[from.index]
            src[from.index] = dst[to.index]
            dst[to.index] = t
        }
        return Edit(Layout(a, v))
    }

    /** Ablegen auf dem Einfügebalken vor [to] (changeQuickSettingsByBar). */
    fun dropOnBar(l: Layout, from: Slot, to: Slot): Edit {
        val a = l.active.toMutableList()
        val v = l.available.toMutableList()
        val src = if (from.available) v else a
        val dst = if (to.available) v else a
        if (from.index !in src.indices) return Edit(l)
        if (!from.available && to.available && a.size <= MIN_ACTIVE) return Edit(l, true)
        val item = src.removeAt(from.index)
        var at = to.index
        if (src === dst && from.index < at) at -= 1
        dst.add(at.coerceIn(0, dst.size), item)
        return Edit(Layout(a, v))
    }

    /**
     * Ringer-Zyklus wie SilentModeQuickSettingButton.onClick: Vibration(1) → Lautlos(0),
     * Lautlos(0) → Ton(2), Ton(2) → Vibration(1) bzw. Lautlos ohne Vibrator.
     * Android: RINGER_MODE_SILENT=0, VIBRATE=1, NORMAL=2.
     */
    fun nextRinger(current: Int, hasVibrator: Boolean): Int = when (current) {
        1 -> 0
        0 -> 2
        2 -> if (hasVibrator) 1 else 0
        else -> 2
    }

    /** Anzeige des Ton-Knopfs (SilentModeQuickSettingButton.updateStatus). */
    fun ringerLabel(mode: Int): String = when (mode) {
        1 -> "Vibrieren"
        0 -> "Lautlos"
        else -> "Ton"
    }

    /** Symbolschlüssel und LED: Ton/Vibrieren leuchten, Lautlos ist aus (Feature.mSoundProfile = false). */
    fun ringerIcon(mode: Int): Pair<String, ToggleState> = when (mode) {
        1 -> "qp_ic_vibrate" to ToggleState.ON
        0 -> "qp_ic_mute" to ToggleState.OFF
        else -> "qp_ic_sound" to ToggleState.ON
    }

    /** Grafikname für Taste und Zustand; Drehen hat kein „dim“-Bild (AutoRotate: dimIcon = 0). */
    fun iconName(id: ToggleId, state: ToggleState): String = when {
        id == ToggleId.AUTO_ROTATE -> if (state == ToggleState.ON) "qp_ic_rotation_on" else "qp_ic_rotation_off"
        else -> "qp_ic_${id.icon}_" + when (state) {
            ToggleState.ON -> "on"
            ToggleState.OFF -> "off"
            ToggleState.DIM -> "dim"
        }
    }

    // ---------------------------------------------------------------- Helligkeit

    private const val R = 0.5f
    private const val A = 0.17883277f
    private const val B = 0.28466892f
    private const val C = 0.55991073f

    /** AOSP-HLG-Kurve (BrightnessUtils): Einstellungswert → Reglerbruchteil 0..1. */
    fun brightnessToSlider(value: Int, min: Int = 1, max: Int = 255): Float {
        if (max <= min) return 0f
        val normalized = ((value.coerceIn(min, max) - min).toFloat() / (max - min)) * 12f
        val ret = if (normalized <= 1f) sqrt(normalized) * R else A * ln(normalized - B) + C
        return ret.coerceIn(0f, 1f)
    }

    /** Umkehrung von [brightnessToSlider]. */
    fun sliderToBrightness(fraction: Float, min: Int = 1, max: Int = 255): Int {
        val f = fraction.coerceIn(0f, 1f)
        val normalized = if (f <= R) (f / R) * (f / R) else exp((f - C) / A) + B
        val v = min + (normalized / 12f) * (max - min)
        return Math.round(v).coerceIn(min, max)
    }

    // ---------------------------------------------------------------- Liste

    /** Für die Liste relevante, Android-unabhängige Eigenschaften einer Benachrichtigung. */
    data class Entry(
        val key: String,
        val ongoing: Boolean,
        val clearable: Boolean,
        val groupKey: String?,
        val summary: Boolean,
        val rank: Int,
        val suspended: Boolean = false,
    )

    data class Sections(val ongoing: List<Entry>, val latest: List<Entry>) {
        val empty: Boolean get() = ongoing.isEmpty() && latest.isEmpty()
        /** „Löschen“ nur, wenn eine Benachrichtigung entfernbar ist. */
        val clearable: Boolean get() = (ongoing + latest).any { it.clearable }
    }

    /**
     * „Aktuell“ (laufend) und „Benachrichtigungen“ wie onGoingItems/latestItems. Gruppen-
     * Zusammenfassungen entfallen, solange Kinder sichtbar sind; gesperrte Apps entfallen.
     */
    fun sections(entries: List<Entry>): Sections {
        val visible = entries.filter { !it.suspended }
        val withChildren = visible.filter { !it.summary && it.groupKey != null }.mapNotNull { it.groupKey }.toSet()
        val shown = visible.filter { !(it.summary && it.groupKey != null && it.groupKey in withChildren) }
            .sortedBy { it.rank }
        return Sections(shown.filter { it.ongoing }, shown.filter { !it.ongoing })
    }

    // ---------------------------------------------------------------- Ziehen

    /**
     * Öffnen/Schließen nach dem Loslassen: schnelle Bewegung entscheidet nach Richtung,
     * sonst die halbe Höhe (PanelView.fling-Logik vereinfacht).
     */
    fun settleOpen(expanded: Float, full: Float, velocityY: Float, flingThreshold: Float): Boolean {
        if (full <= 0f) return false
        if (abs(velocityY) >= flingThreshold) return velocityY > 0f
        return expanded >= full / 2f
    }

    /** Wischen einer Zeile zur Seite entfernt sie ab 40 % Breite oder bei schnellem Wurf. */
    fun dismissBySwipe(dx: Float, width: Float, velocityX: Float, flingThreshold: Float): Boolean {
        if (width <= 0f) return false
        if (abs(velocityX) >= flingThreshold && (velocityX > 0f) == (dx > 0f) && abs(dx) > width * 0.1f) return true
        return abs(dx) >= width * 0.4f
    }
}
