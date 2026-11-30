package de.oxa.touchwiz.status

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import de.oxa.touchwiz.panel.DrivingMode
import de.oxa.touchwiz.panel.PanelItem
import de.oxa.touchwiz.panel.PanelNotifications

/**
 * Liefert Statussymbole nicht-stiller Benachrichtigungen und die Liste für das S3-Benachrichtigungsfeld.
 * Inhalte werden nur im Feld angezeigt (bzw. im Freisprechmodus vorgelesen), nie gespeichert.
 */
class S3NotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        PanelNotifications.attach(this)
        publish()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        publish()
        if (sbn != null) {
            val r = Ranking()
            val known = runCatching { currentRanking?.getRanking(sbn.key, r) == true }.getOrDefault(false)
            DrivingMode.onPosted(this, sbn, known && !r.isAmbient && r.importance >= NotificationManager.IMPORTANCE_DEFAULT)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = publish()
    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) = publish(rankingMap)

    override fun onListenerDisconnected() {
        PanelNotifications.attach(null)
        StatusHub.setNotifications(emptyList())
    }

    override fun onDestroy() {
        PanelNotifications.attach(null)
        DrivingMode.stop()
        super.onDestroy()
    }

    private fun publish(rankingMap: RankingMap? = null) {
        val rankings = rankingMap ?: runCatching { currentRanking }.getOrNull()
        val all = runCatching { activeNotifications?.toList() }.getOrNull().orEmpty()
        val icons = ArrayList<StatusBarNotification>()
        val items = ArrayList<PanelItem>()
        for (sbn in all) {
            val n = sbn.notification
            val ranking = Ranking()
            val known = runCatching { rankings?.getRanking(sbn.key, ranking) == true }.getOrDefault(false)
            val summary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
            val suspended = known && ranking.isSuspended
            val suppressed = known && (suspended ||
                (Build.VERSION.SDK_INT >= 28 && (ranking.suppressedVisualEffects and
                    NotificationManager.Policy.SUPPRESSED_EFFECT_STATUS_BAR) != 0))
            if (n.smallIcon != null && NotificationIconPolicy.shouldShow(
                    ranking.importance, ranking.isAmbient, known, summary, suppressed)
            ) icons += sbn
            items += PanelItem(
                sbn = sbn,
                ongoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0,
                clearable = sbn.isClearable,
                rank = if (known) ranking.rank else Int.MAX_VALUE,
                summary = summary,
                suspended = suspended,
            )
        }
        StatusHub.setNotifications(
            icons.sortedByDescending { it.postTime }
                .distinctBy { it.packageName to it.notification.smallIcon.resId }
                .take(12)
                .map { NotifIcon(it.key, it.packageName, it.notification.smallIcon) },
        )
        PanelNotifications.publish(items)
    }
}
