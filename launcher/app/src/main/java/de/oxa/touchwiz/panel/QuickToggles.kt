package de.oxa.touchwiz.panel

import android.Manifest
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Vibrator
import android.provider.Settings
import android.telephony.TelephonyManager
import de.oxa.touchwiz.theme.TwPrefs

/** Was das Feld nach einem Tipp tun soll. */
sealed class ToggleResult {
    /** Zustand wurde direkt umgeschaltet; Feld bleibt offen. */
    object Done : ToggleResult()
    /** Einstellungsseite öffnen; Feld schließt. */
    data class Open(val intent: Intent) : ToggleResult()
    /** Bedienungshilfen-Aktion (z. B. geteilter Bildschirm); Feld schließt. */
    data class Global(val action: Int) : ToggleResult()
    /** Hinweis anzeigen; Feld bleibt offen. */
    data class Hint(val text: String) : ToggleResult()
}

/**
 * Zustände und Aktionen der S3-Schnelleinstellungen auf einem aktuellen Android ohne Systemrechte.
 * Direkt geschaltet wird nur, was eine normale App darf (Ton, Ruhemodus/DND, Sync, mit „Systemeinstellungen
 * ändern“ auch Drehen und Helligkeit, mit per ADB erteiltem WRITE_SECURE_SETTINGS auch GPS/Lese-Modus);
 * alles andere öffnet – wie der lange Druck beim S3 – die passende Einstellungsseite.
 */
class QuickToggles(private val ctx: Context) {
    private val cr: ContentResolver = ctx.contentResolver
    private val main = Handler(Looper.getMainLooper())
    private var onChange: (() -> Unit)? = null
    private var syncHandle: Any? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { notifyChange() }
    }
    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) { notifyChange() }
    }

    private fun notifyChange() = main.post { onChange?.invoke() }

    fun register(cb: () -> Unit) {
        if (onChange != null) { onChange = cb; return }
        onChange = cb
        val f = IntentFilter().apply {
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction("android.bluetooth.adapter.action.STATE_CHANGED")
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(LocationManager.MODE_CHANGED_ACTION)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED)
            addAction("android.net.wifi.WIFI_AP_STATE_CHANGED")
        }
        runCatching { ctx.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED) }
        listOf(
            Settings.System.getUriFor(Settings.System.ACCELEROMETER_ROTATION),
            Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS),
            Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE),
            Settings.Secure.getUriFor(NIGHT_DISPLAY),
            Settings.Global.getUriFor("mobile_data"),
            Settings.Global.getUriFor("bluetooth_on"),
        ).forEach { runCatching { cr.registerContentObserver(it, false, observer) } }
        syncHandle = runCatching {
            ContentResolver.addStatusChangeListener(ContentResolver.SYNC_OBSERVER_TYPE_SETTINGS) { notifyChange() }
        }.getOrNull()
    }

    fun unregister() {
        if (onChange == null) return
        onChange = null
        runCatching { ctx.unregisterReceiver(receiver) }
        runCatching { cr.unregisterContentObserver(observer) }
        syncHandle?.let { runCatching { ContentResolver.removeStatusChangeListener(it) } }
        syncHandle = null
    }

    // ------------------------------------------------------------------ Zustand

    fun label(id: ToggleId): String =
        if (id == ToggleId.SILENT_MODE) PanelModel.ringerLabel(ringer()) else id.label

    fun icon(id: ToggleId): String =
        if (id == ToggleId.SILENT_MODE) PanelModel.ringerIcon(ringer()).first else PanelModel.iconName(id, state(id))

    fun state(id: ToggleId): ToggleState = runCatching { stateOrThrow(id) }.getOrDefault(ToggleState.OFF)

    private fun on(b: Boolean) = if (b) ToggleState.ON else ToggleState.OFF

    private fun stateOrThrow(id: ToggleId): ToggleState = when (id) {
        ToggleId.WIFI -> when (ctx.getSystemService(WifiManager::class.java).wifiState) {
            WifiManager.WIFI_STATE_ENABLED -> ToggleState.ON
            WifiManager.WIFI_STATE_ENABLING, WifiManager.WIFI_STATE_DISABLING -> ToggleState.DIM
            else -> ToggleState.OFF
        }
        ToggleId.LOCATION -> on(ctx.getSystemService(LocationManager::class.java).isLocationEnabled)
        ToggleId.SILENT_MODE -> PanelModel.ringerIcon(ringer()).second
        ToggleId.AUTO_ROTATE -> on(Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) != 0)
        ToggleId.BLUETOOTH -> btState()
        ToggleId.EBOOK -> on(Settings.Secure.getInt(cr, NIGHT_DISPLAY, 0) != 0)
        ToggleId.MOBILE_DATA -> {
            val tm = ctx.getSystemService(TelephonyManager::class.java)
            if (tm == null || tm.simState != TelephonyManager.SIM_STATE_READY) ToggleState.DIM else on(tm.isDataEnabled)
        }
        ToggleId.DORMANT_MODE -> on(
            ctx.getSystemService(NotificationManager::class.java).currentInterruptionFilter.let {
                it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
            },
        )
        ToggleId.POWER_SAVING -> on(ctx.getSystemService(PowerManager::class.java).isPowerSaveMode)
        ToggleId.MULTI_WINDOW -> ToggleState.OFF
        ToggleId.SCREEN_MIRRORING -> ToggleState.OFF
        ToggleId.WIFI_HOTSPOT -> on(hotspotOn())
        ToggleId.S_BEAM -> ToggleState.DIM
        ToggleId.NFC -> NfcAdapter.getDefaultAdapter(ctx)?.let { on(it.isEnabled) } ?: ToggleState.DIM
        ToggleId.DRIVING_MODE -> on(TwPrefs(ctx).drivingMode)
        ToggleId.SMART_STAY -> ToggleState.DIM
        ToggleId.SYNC -> on(ContentResolver.getMasterSyncAutomatically())
        ToggleId.AIRPLANE_MODE -> on(Settings.Global.getInt(cr, Settings.Global.AIRPLANE_MODE_ON, 0) != 0)
    }

    private fun btState(): ToggleState {
        val a = ctx.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return ToggleState.DIM
        return when (runCatching { a.state }.getOrNull()) {
            android.bluetooth.BluetoothAdapter.STATE_ON -> ToggleState.ON
            android.bluetooth.BluetoothAdapter.STATE_TURNING_ON, android.bluetooth.BluetoothAdapter.STATE_TURNING_OFF -> ToggleState.DIM
            null -> on(Settings.Global.getInt(cr, "bluetooth_on", 0) != 0)
            else -> ToggleState.OFF
        }
    }

    /** Hilfs-App de.oxa.touchwiz.toggles (Ziel-SDK 28) schaltet WLAN/Bluetooth direkt. */
    private fun helper(method: String, enable: Boolean): Boolean = runCatching {
        cr.call(HELPER, method, if (enable) "1" else "0", null)?.getBoolean("ok") == true
    }.getOrDefault(false)

    val helperInstalled: Boolean
        get() = runCatching { cr.call(HELPER, "ping", null, null)?.getBoolean("ok") == true }.getOrDefault(false)

    /**
     * Interner Ruftonmodus (wie die Lautstärketasten). AudioManager.ringerMode ist der externe Modus und
     * meldet bei aktivem „Bitte nicht stören“ fälschlich Lautlos.
     */
    private fun ringer(): Int = runCatching { Settings.Global.getInt(cr, "mode_ringer") }
        .getOrElse { runCatching { ctx.getSystemService(AudioManager::class.java).ringerMode }.getOrDefault(AudioManager.RINGER_MODE_NORMAL) }

    private fun hotspotOn(): Boolean = runCatching {
        val wm = ctx.getSystemService(WifiManager::class.java)
        wm.javaClass.getMethod("isWifiApEnabled").invoke(wm) as Boolean
    }.getOrDefault(false)

    private val canWriteSystem: Boolean get() = Settings.System.canWrite(ctx)
    private val canWriteSecure: Boolean
        get() = ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    // ------------------------------------------------------------------ Aktionen

    fun click(id: ToggleId): ToggleResult = runCatching { clickOrThrow(id) }.getOrElse { ToggleResult.Open(settingsFor(id)) }

    private fun clickOrThrow(id: ToggleId): ToggleResult = when (id) {
        ToggleId.WIFI -> if (state(id) != ToggleState.DIM && helper("wifi", state(id) == ToggleState.OFF)) ToggleResult.Done
        else ToggleResult.Open(panel(Settings.Panel.ACTION_WIFI, Settings.ACTION_WIFI_SETTINGS))
        ToggleId.LOCATION -> if (canWriteSecure) {
            val enabled = state(id) == ToggleState.ON
            Settings.Secure.putInt(cr, Settings.Secure.LOCATION_MODE,
                if (enabled) Settings.Secure.LOCATION_MODE_OFF else Settings.Secure.LOCATION_MODE_HIGH_ACCURACY)
            ToggleResult.Done
        } else ToggleResult.Open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        ToggleId.SILENT_MODE -> {
            val am = ctx.getSystemService(AudioManager::class.java)
            val vib = ctx.getSystemService(Vibrator::class.java)?.hasVibrator() == true
            setRinger(am, PanelModel.nextRinger(ringer(), vib))
            ToggleResult.Done
        }
        ToggleId.AUTO_ROTATE -> if (canWriteSystem) {
            Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, if (state(id) == ToggleState.ON) 0 else 1)
            ToggleResult.Done
        } else ToggleResult.Open(writeSettingsGrant())
        ToggleId.BLUETOOTH -> if (state(id) != ToggleState.DIM && helper("bluetooth", state(id) == ToggleState.OFF)) ToggleResult.Done
        else ToggleResult.Open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        ToggleId.EBOOK -> if (canWriteSecure) {
            Settings.Secure.putInt(cr, NIGHT_DISPLAY, if (state(id) == ToggleState.ON) 0 else 1)
            ToggleResult.Done
        } else ToggleResult.Open(Intent(Settings.ACTION_NIGHT_DISPLAY_SETTINGS))
        ToggleId.MOBILE_DATA -> ToggleResult.Open(panel(Settings.Panel.ACTION_INTERNET_CONNECTIVITY, Settings.ACTION_DATA_ROAMING_SETTINGS))
        ToggleId.DORMANT_MODE -> {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val target = if (state(id) == ToggleState.ON) NotificationManager.INTERRUPTION_FILTER_ALL
            else NotificationManager.INTERRUPTION_FILTER_PRIORITY
            when {
                nm.isNotificationPolicyAccessGranted -> { nm.setInterruptionFilter(target); ToggleResult.Done }
                PanelNotifications.requestInterruptionFilter(target) -> ToggleResult.Done
                else -> ToggleResult.Open(Intent(ZEN_SETTINGS))
            }
        }
        ToggleId.POWER_SAVING -> ToggleResult.Open(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
        ToggleId.MULTI_WINDOW -> ToggleResult.Global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
        ToggleId.SCREEN_MIRRORING -> ToggleResult.Open(Intent(Settings.ACTION_CAST_SETTINGS))
        ToggleId.WIFI_HOTSPOT -> ToggleResult.Open(Intent(TETHER_SETTINGS))
        ToggleId.S_BEAM -> ToggleResult.Hint("S Beam gibt es auf diesem Gerät nicht mehr (Android Beam wurde mit Android 10 entfernt).")
        ToggleId.NFC -> if (NfcAdapter.getDefaultAdapter(ctx) == null) ToggleResult.Hint("Dieses Gerät hat kein NFC.")
        else ToggleResult.Open(panel(Settings.Panel.ACTION_NFC, Settings.ACTION_NFC_SETTINGS))
        ToggleId.DRIVING_MODE -> {
            val p = TwPrefs(ctx)
            p.drivingMode = !p.drivingMode
            if (!p.drivingMode) DrivingMode.stop()
            notifyChange()
            ToggleResult.Done
        }
        ToggleId.SMART_STAY -> ToggleResult.Hint("Smart Stay braucht Samsungs Blickerkennung und ist hier nicht verfügbar.")
        ToggleId.SYNC -> {
            ContentResolver.setMasterSyncAutomatically(!ContentResolver.getMasterSyncAutomatically())
            ToggleResult.Done
        }
        ToggleId.AIRPLANE_MODE -> ToggleResult.Open(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
    }

    /**
     * Ton/Vibrieren/Lautlos ohne „Bitte nicht stören“: ein externes RINGER_MODE_SILENT schaltet seit
     * Android 9 DND ein. Lautlos daher über die Klingeltonlautstärke (interner Ruftonmodus wie die
     * Lautstärketasten), Ton/Vibrieren direkt.
     */
    private fun setRinger(am: AudioManager, target: Int) {
        // Ein extern gesetzter Ruftonmodus kann „Bitte nicht stören“ ein- oder ausschalten; der S3-Ton-Schalter
        // ändert nur den Ton. Vorherigen Filter danach wiederherstellen.
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val before = runCatching { nm.currentInterruptionFilter }.getOrNull()
        setRingerRaw(am, target)
        val after = runCatching { nm.currentInterruptionFilter }.getOrNull()
        if (before != null && after != null && before != after && before != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
            runCatching {
                if (nm.isNotificationPolicyAccessGranted) nm.setInterruptionFilter(before)
                else PanelNotifications.requestInterruptionFilter(before)
            }
        }
    }

    private fun setRingerRaw(am: AudioManager, target: Int) {
        if (target == AudioManager.RINGER_MODE_SILENT) {
            // AudioService wechselt Vibrieren → Lautlos nur, wenn die vorige Richtung nicht schon
            // „leiser“ war (mPrevVolDirection). ADJUST_SAME setzt die Richtung zurück, ohne die Lautstärke zu ändern.
            repeat(2) {
                if (ringer() == AudioManager.RINGER_MODE_SILENT) return
                am.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_SAME, AudioManager.FLAG_ALLOW_RINGER_MODES)
                am.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_LOWER, AudioManager.FLAG_ALLOW_RINGER_MODES)
            }
        } else {
            am.ringerMode = target
        }
    }

    /** Langer Druck: Einstellungsseite wie QuickSettingButton.onLongClick. */
    fun settingsFor(id: ToggleId): Intent = when (id) {
        ToggleId.WIFI -> Intent(Settings.ACTION_WIFI_SETTINGS)
        ToggleId.LOCATION -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
        ToggleId.SILENT_MODE -> Intent(Settings.ACTION_SOUND_SETTINGS)
        ToggleId.AUTO_ROTATE -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
        ToggleId.BLUETOOTH -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        ToggleId.EBOOK -> Intent(Settings.ACTION_NIGHT_DISPLAY_SETTINGS)
        ToggleId.MOBILE_DATA -> Intent(Settings.ACTION_DATA_USAGE_SETTINGS)
        ToggleId.DORMANT_MODE -> Intent(ZEN_SETTINGS)
        ToggleId.POWER_SAVING -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
        ToggleId.MULTI_WINDOW -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
        ToggleId.SCREEN_MIRRORING -> Intent(Settings.ACTION_CAST_SETTINGS)
        ToggleId.WIFI_HOTSPOT -> Intent(TETHER_SETTINGS)
        ToggleId.S_BEAM, ToggleId.NFC -> Intent(Settings.ACTION_NFC_SETTINGS)
        ToggleId.DRIVING_MODE -> Intent("com.android.settings.TTS_SETTINGS")
        ToggleId.SMART_STAY -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
        ToggleId.SYNC -> Intent(Settings.ACTION_SYNC_SETTINGS)
        ToggleId.AIRPLANE_MODE -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
    }

    private fun panel(action: String, fallback: String): Intent {
        val i = Intent(action)
        return if (i.resolveActivity(ctx.packageManager) != null) i else Intent(fallback)
    }

    fun writeSettingsGrant(): Intent =
        Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + ctx.packageName))

    // ------------------------------------------------------------------ Helligkeit

    val brightnessWritable: Boolean get() = canWriteSystem

    fun autoBrightness(): Boolean =
        Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, 0) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

    fun brightnessFraction(): Float =
        PanelModel.brightnessToSlider(Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128))

    fun setBrightnessFraction(f: Float): Boolean = canWriteSystem && runCatching {
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, PanelModel.sliderToBrightness(f))
    }.getOrDefault(false)

    fun setAutoBrightness(auto: Boolean): Boolean = canWriteSystem && runCatching {
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
            if (auto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
    }.getOrDefault(false)

    companion object {
        const val NIGHT_DISPLAY = "night_display_activated"
        val HELPER: Uri = Uri.parse("content://de.oxa.touchwiz.toggles")
        const val ZEN_SETTINGS = "android.settings.ZEN_MODE_SETTINGS"
        const val TETHER_SETTINGS = "android.settings.TETHER_SETTINGS"
    }
}
