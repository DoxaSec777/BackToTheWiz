package de.oxa.touchwiz.status

/** Differenzen genau einer WLAN-Schnittstelle; ein Wechsel beginnt mit einer neuen Messbasis. */
class WifiActivity {
    private var lastIface: String? = null
    private var lastRx = -1L
    private var lastTx = -1L

    fun sample(iface: String?, rx: Long, tx: Long): Int {
        if (iface == null || rx < 0 || tx < 0) {
            reset()
            return 0
        }
        val activity = if (iface == lastIface && lastRx >= 0 && lastTx >= 0) {
            (if (rx > lastRx) 1 else 0) or (if (tx > lastTx) 2 else 0)
        } else 0
        lastIface = iface
        lastRx = rx
        lastTx = tx
        return activity
    }

    fun reset() {
        lastIface = null
        lastRx = -1L
        lastTx = -1L
    }
}
