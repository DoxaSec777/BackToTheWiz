package de.oxa.touchwiz.status

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.LinkProperties
import android.net.wifi.WifiManager
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager

/** Ein Benachrichtigungssymbol (kleines Symbol der App, wird weiß eingefärbt). */
data class NotifIcon(val key: String, val pkg: String, val icon: Icon)

/** Alles, was die S3-Statusleiste anzeigt. */
data class StatusSnapshot(
    val battLevel: Int = 100,
    val charging: Boolean = false,
    /** Netzteil angeschlossen, lädt aber nicht (Überhitzung, Kälte, schwache USB-Quelle) */
    val notCharging: Boolean = false,
    val airplane: Boolean = false,
    val simReady: Boolean = true,
    /** 0..4, -1 = kein Netz */
    val signal: Int = -1,
    /** Netztyp-Schlüssel: g, e, 3g, h, h_plus, 4g, 4g_plus, 5g, 5g_plus oder null */
    val dataType: String? = null,
    val mobileData: Boolean = false,
    /** 0 keine, 1 empfangen, 2 senden, 3 beides */
    val activity: Int = 0,
    val wifi: Boolean = false,
    val wifiLevel: Int = 0,
    /** WLAN-Datenverkehr: 0 keiner, 1 empfangen, 2 senden, 3 beides */
    val wifiActivity: Int = 0,
    val bluetooth: Boolean = false,
    val ringer: Int = AudioManager.RINGER_MODE_NORMAL,
    val alarm: Boolean = false,
    val notifications: List<NotifIcon> = emptyList(),
)

/**
 * Sammelt den Gerätezustand für die S3-Statusleiste (Launcher und Overlay-Dienst teilen sich
 * diese Quelle im selben Prozess). Ohne Laufzeitrechte: Signalstärke, Datenaktivität und
 * Netztyp kommen über TelephonyCallback; 5G (NSA) über TelephonyDisplayInfo, falls erlaubt.
 */
object StatusHub {

    @Volatile
    var state = StatusSnapshot()
        private set

    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<(StatusSnapshot) -> Unit>()
    private var app: Context? = null
    private var users = 0

    private var rawNetType = TelephonyManager.NETWORK_TYPE_UNKNOWN
    private var overrideType = 0
    private var dataConnected = false
    private var inService = true

    fun addListener(ctx: Context, l: (StatusSnapshot) -> Unit) {
        if (!listeners.add(l)) return
        if (users++ == 0) start(ctx.applicationContext)
        l(state)
    }

    fun removeListener(l: (StatusSnapshot) -> Unit) {
        if (!listeners.remove(l)) return
        if (--users <= 0) {
            users = 0
            stop()
        }
    }

    /** Vom Benachrichtigungs-Listener aufgerufen. */
    fun setNotifications(list: List<NotifIcon>) = update { it.copy(notifications = list) }

    private fun update(f: (StatusSnapshot) -> StatusSnapshot) {
        main.post {
            val n = f(state)
            if (n != state) {
                state = n
                listeners.toList().forEach { it(n) }
            }
        }
    }

    // ---- Quellen ----------------------------------------------------------------

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_BATTERY_CHANGED -> battery(i)
                Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF -> scheduleTraffic()
                else -> refreshMisc(c)
            }
        }
    }

    private var telephonyCb: TelephonyCallback? = null
    private var serviceStateCb: TelephonyCallback? = null
    private var displayCb: TelephonyCallback? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private var wifiCb: ConnectivityManager.NetworkCallback? = null
    private var wifiNetwork: Network? = null
    private var wifiIface: String? = null
    private var btObserver: ContentObserver? = null

    private fun start(ctx: Context) {
        app = ctx
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
            addAction("android.intent.action.SIM_STATE_CHANGED")
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        ctx.registerReceiver(receiver, f)?.let { battery(it) }
        refreshMisc(ctx)

        btObserver = object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean) = refreshMisc(ctx)
        }.also { ctx.contentResolver.registerContentObserver(Settings.Global.getUriFor("bluetooth_on"), false, it) }

        startTelephony(ctx)
        startNetwork(ctx)
        scheduleTraffic()
    }

    // ---- WLAN-Aktivitätspfeile (wie SystemUI: Verkehrsabfrage im Sekundentakt) ----------

    private val wifiTraffic = WifiActivity()
    private var trafficRunning = false
    private val trafficTick = object : Runnable {
        override fun run() {
            val ctx = app
            val interactive = ctx?.getSystemService(PowerManager::class.java)?.isInteractive == true
            if (ctx == null || users == 0 || !state.wifi || !interactive) {
                trafficRunning = false
                wifiTraffic.reset()
                if (state.wifiActivity != 0) update { it.copy(wifiActivity = 0) }
                return
            }
            val iface = wifiIface
            // Nicht Gesamtverkehr minus Mobilfunk: VPN-/USB-/Ethernet-Zähler gehören nicht zum WLAN.
            val rx = if (iface != null && Build.VERSION.SDK_INT >= 31) TrafficStats.getRxBytes(iface) else -1L
            val tx = if (iface != null && Build.VERSION.SDK_INT >= 31) TrafficStats.getTxBytes(iface) else -1L
            val a = wifiTraffic.sample(iface, rx, tx)
            if (a != state.wifiActivity) update { it.copy(wifiActivity = a) }
            main.postDelayed(this, 1000)
        }
    }


    private fun scheduleTraffic() {
        main.post {
            if (!trafficRunning && users > 0 && state.wifi) {
                trafficRunning = true
                main.post(trafficTick)
            }
        }
    }

    private fun stop() {
        val ctx = app ?: return
        runCatching { ctx.unregisterReceiver(receiver) }
        btObserver?.let { runCatching { ctx.contentResolver.unregisterContentObserver(it) } }
        if (Build.VERSION.SDK_INT >= 31) {
            val tm = ctx.getSystemService(TelephonyManager::class.java)
            telephonyCb?.let { runCatching { tm.unregisterTelephonyCallback(it) } }
            serviceStateCb?.let { runCatching { tm.unregisterTelephonyCallback(it) } }
            displayCb?.let { runCatching { tm.unregisterTelephonyCallback(it) } }
        }
        netCb?.let { runCatching { ctx.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        wifiCb?.let { runCatching { ctx.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        telephonyCb = null
        serviceStateCb = null
        displayCb = null
        netCb = null
        wifiCb = null
        wifiNetwork = null
        wifiIface = null
        wifiTraffic.reset()
        btObserver = null
        main.removeCallbacks(trafficTick)
        trafficRunning = false
    }

    private fun battery(i: Intent) {
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
        val pct = if (level < 0) 100 else level * 100 / scale
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            (status == BatteryManager.BATTERY_STATUS_FULL && plugged)
        val notCharging = plugged && status == BatteryManager.BATTERY_STATUS_NOT_CHARGING
        update { it.copy(battLevel = pct, charging = charging, notCharging = notCharging) }
    }

    private fun refreshMisc(ctx: Context) {
        val airplane = Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        val bt = Settings.Global.getInt(ctx.contentResolver, "bluetooth_on", 0) != 0
        val ringer = runCatching { ctx.getSystemService(AudioManager::class.java).ringerMode }.getOrDefault(AudioManager.RINGER_MODE_NORMAL)
        val alarm = runCatching { ctx.getSystemService(AlarmManager::class.java).nextAlarmClock != null }.getOrDefault(false)
        val sim = runCatching {
            ctx.getSystemService(TelephonyManager::class.java).simState == TelephonyManager.SIM_STATE_READY
        }.getOrDefault(true)
        update { it.copy(airplane = airplane, bluetooth = bt, ringer = ringer, alarm = alarm, simReady = sim) }
    }

    private fun startTelephony(ctx: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        val tm = ctx.getSystemService(TelephonyManager::class.java) ?: return
        val cb = object :
            TelephonyCallback(),
            TelephonyCallback.SignalStrengthsListener,
            TelephonyCallback.DataActivityListener,
            TelephonyCallback.DataConnectionStateListener {
            override fun onSignalStrengthsChanged(s: SignalStrength) {
                update { it.copy(signal = if (inService) s.level.coerceIn(0, 4) else -1) }
            }

            override fun onDataActivity(direction: Int) {
                val a = when (direction) {
                    TelephonyManager.DATA_ACTIVITY_IN -> 1
                    TelephonyManager.DATA_ACTIVITY_OUT -> 2
                    TelephonyManager.DATA_ACTIVITY_INOUT -> 3
                    else -> 0
                }
                update { it.copy(activity = a) }
            }

            override fun onDataConnectionStateChanged(state: Int, networkType: Int) {
                dataConnected = state == TelephonyManager.DATA_CONNECTED
                rawNetType = networkType
                publishType()
            }
        }
        runCatching { tm.registerTelephonyCallback(ctx.mainExecutor, cb) }.onSuccess { telephonyCb = cb }

        // Dienstzustand (kein Netz) – ohne Standortrecht bereinigt, reicht für „in Betrieb“.
        val svc = object : TelephonyCallback(), TelephonyCallback.ServiceStateListener {
            override fun onServiceStateChanged(ss: ServiceState) {
                inService = ss.state == ServiceState.STATE_IN_SERVICE
                if (!inService) update { it.copy(signal = -1) }
            }
        }
        runCatching { tm.registerTelephonyCallback(ctx.mainExecutor, svc) }.onSuccess { serviceStateCb = svc }

        // 5G-NSA/LTE-CA-Anzeige; kann je nach Android-Version READ_PHONE_STATE verlangen.
        val disp = object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
            override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
                overrideType = info.overrideNetworkType
                rawNetType = info.networkType
                publishType()
            }
        }
        runCatching { tm.registerTelephonyCallback(ctx.mainExecutor, disp) }.onSuccess { displayCb = disp }
    }

    /** Netztyp wie das S3 anzeigen; LTE heißt „4G“ (wie die I9305-SystemUI), NR „5G“. */
    private fun publishType() {
        val key = when (overrideType) {
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA,
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO -> "4g_plus"
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA -> "5g"
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "5g_plus"
            else -> when (rawNetType) {
                TelephonyManager.NETWORK_TYPE_GPRS -> "g"
                TelephonyManager.NETWORK_TYPE_EDGE -> "e"
                TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_HSUPA,
                TelephonyManager.NETWORK_TYPE_HSPA -> "h"
                TelephonyManager.NETWORK_TYPE_HSPAP -> "h_plus"
                TelephonyManager.NETWORK_TYPE_LTE, TelephonyManager.NETWORK_TYPE_IWLAN -> "4g"
                TelephonyManager.NETWORK_TYPE_NR -> "5g"
                TelephonyManager.NETWORK_TYPE_UNKNOWN -> null
                else -> "3g"
            }
        }
        update { it.copy(dataType = key) }
    }

    private fun startNetwork(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                val cell = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                val level = if (wifi && Build.VERSION.SDK_INT >= 30 && wm != null) {
                    val rssi = caps.signalStrength
                    if (rssi == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) 4
                    else (wm.calculateSignalLevel(rssi) * 4 / wm.maxSignalLevel.coerceAtLeast(1)).coerceIn(0, 4)
                } else {
                    4
                }
                update { it.copy(wifi = wifi, wifiLevel = level, mobileData = cell) }
                if (wifi) scheduleTraffic()
            }

            override fun onLost(network: Network) {
                update { it.copy(wifi = false, mobileData = false) }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb, main) }.onSuccess { netCb = cb }
        val wifi = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                wifiNetwork = network
            }

            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) {
                if (wifiNetwork == network) {
                    wifiIface = lp.interfaceName
                    scheduleTraffic()
                }
            }

            override fun onLost(network: Network) {
                if (wifiNetwork == network) {
                    wifiNetwork = null
                    wifiIface = null
                    wifiTraffic.reset()
                    update { it.copy(wifiActivity = 0) }
                }
            }
        }
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        runCatching { cm.registerNetworkCallback(request, wifi, main) }.onSuccess { wifiCb = wifi }
    }
}
