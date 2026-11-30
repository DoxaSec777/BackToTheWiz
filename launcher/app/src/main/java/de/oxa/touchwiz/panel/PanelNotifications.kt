package de.oxa.touchwiz.panel

import android.app.Notification
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import de.oxa.touchwiz.theme.TwPrefs
import java.lang.ref.WeakReference
import java.util.Locale

/** Eine Benachrichtigung für das S3-Feld (Inhalt wird nur angezeigt, nicht gespeichert). */
data class PanelItem(
    val sbn: StatusBarNotification,
    val ongoing: Boolean,
    val clearable: Boolean,
    val rank: Int,
    val summary: Boolean,
    val suspended: Boolean,
) {
    val key: String get() = sbn.key
    fun entry() = PanelModel.Entry(key, ongoing, clearable, sbn.notification.group?.let { sbn.packageName + "/" + it },
        summary, rank, suspended)
}

/** Verbindung NotificationListener → Benachrichtigungsfeld (gleicher Prozess). */
object PanelNotifications {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<() -> Unit>()
    private var service: WeakReference<NotificationListenerService>? = null

    var items: List<PanelItem> = emptyList()
        private set

    val connected: Boolean get() = service?.get() != null

    fun attach(s: NotificationListenerService?) {
        service = s?.let { WeakReference(it) }
        if (s == null) publish(emptyList())
    }

    fun publish(list: List<PanelItem>) = main.post {
        items = list
        listeners.toList().forEach { it() }
    }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    fun cancel(key: String) = runCatching { service?.get()?.cancelNotification(key) }.isSuccess
    fun cancelAll() = runCatching { service?.get()?.cancelAllNotifications() }.isSuccess

    /** DND (S3 „Ruhemodus“) über den Listener; liefert false ohne Verbindung. */
    fun requestInterruptionFilter(filter: Int): Boolean =
        runCatching { service?.get()?.requestInterruptionFilter(filter) != null }.getOrDefault(false)
}

/** S3-Freisprechmodus: liest neue, nicht stille Benachrichtigungen vor, solange eingeschaltet. */
object DrivingMode {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val spoken = LinkedHashSet<String>()

    fun onPosted(ctx: Context, sbn: StatusBarNotification, important: Boolean) {
        if (!TwPrefs(ctx).drivingMode || !important) return
        val n = sbn.notification
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0 || (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        val id = sbn.key + "@" + n.`when`
        if (!spoken.add(id)) return
        while (spoken.size > 64) spoken.remove(spoken.first())
        val app = runCatching {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, PackageManager.ApplicationInfoFlags.of(0))).toString()
        }.getOrDefault(sbn.packageName)
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        speak(ctx, listOf(app, title, text).filter { it.isNotBlank() }.joinToString(". "))
    }

    fun stop() {
        tts?.shutdown()
        tts = null
        ready = false
    }

    private fun speak(ctx: Context, text: String) {
        val t = tts
        if (t != null && ready) {
            t.speak(text, TextToSpeech.QUEUE_ADD, null, "s3drive")
            return
        }
        if (t != null) return
        tts = TextToSpeech(ctx.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) {
                tts?.language = Locale.getDefault()
                tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "s3drive")
            }
        }
    }
}
