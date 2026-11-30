package de.oxa.touchwiz.toggles

import android.bluetooth.BluetoothManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle

/**
 * Schaltet WLAN und Bluetooth für das S3-Benachrichtigungsfeld. `call(method, "1"|"0")` mit
 * method = wifi | bluetooth | ping; Ergebnis `ok`. Nur Aufrufer mit TOGGLE-Berechtigung (Signatur).
 */
class ToggleProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (ctx.checkCallingPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("TOGGLE-Berechtigung fehlt")
        }
        val on = arg == "1"
        val ok = runCatching {
            when (method) {
                "ping" -> true
                "wifi" -> @Suppress("DEPRECATION") ctx.getSystemService(WifiManager::class.java).setWifiEnabled(on)
                "bluetooth" -> {
                    val a = ctx.getSystemService(BluetoothManager::class.java)?.adapter
                    @Suppress("DEPRECATION", "MissingPermission")
                    when {
                        a == null -> false
                        on -> a.isEnabled || a.enable()
                        else -> !a.isEnabled || a.disable()
                    }
                }
                else -> false
            }
        }.getOrDefault(false)
        return Bundle().apply { putBoolean("ok", ok) }
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0

    companion object {
        const val PERMISSION = "de.oxa.touchwiz.permission.TOGGLE"
    }
}
