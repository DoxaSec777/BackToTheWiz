package de.oxa.touchwiz.status

/** Policy for icons only; notifications remain in Android's notification shade. */
object NotificationIconPolicy {
    @JvmStatic
    fun shouldShow(importance: Int, ambient: Boolean, known: Boolean, summary: Boolean, suppressed: Boolean): Boolean =
        known && importance >= android.app.NotificationManager.IMPORTANCE_DEFAULT && !ambient && !summary && !suppressed
}
