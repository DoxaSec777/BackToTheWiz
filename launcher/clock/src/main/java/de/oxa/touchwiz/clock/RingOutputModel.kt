package de.oxa.touchwiz.clock

/** Per-ring bounded focus acquisition. Transient loss waits for the existing request's gain. */
internal class RingFocusRetry {
    private var serial=0L
    private var active: Long?=null
    private var attempts=0
    private var retryAt=0L
    var allowed=false; private set
    var ducked=false; private set

    fun begin(now: Long): Long? {
        if (active != null || attempts >= 4 || now < retryAt) return null
        attempts++
        return (++serial).also { active=it;allowed=false;ducked=false }
    }
    fun result(token: Long,granted: Boolean,now: Long) {
        if (active != token) return
        allowed=granted
        if (!granted) invalidate(now)
    }
    /** True only when the current permanent loss requires releasing the Android resources. */
    fun change(token: Long,change: String,now: Long): Boolean {
        if (active != token) return false
        when (change) {
            "gain" -> { allowed=true;ducked=false }
            "duck" -> ducked=true
            "transient" -> { allowed=false;ducked=false }
            "loss" -> { invalidate(now);return true }
        }
        return false
    }
    private fun invalidate(now: Long) {
        active=null;allowed=false;ducked=false;retryAt=now+5000
    }
    fun reset() {
        active=null;allowed=false;ducked=false;attempts=0;retryAt=0
        // serial is never reset: callbacks from previous rings must stay stale.
    }
}

/** Fallback has no queue/private-store dependency, including when durable rings cannot be parsed. */
internal object RingFallback {
    fun safe(event: RingEvent): RingEvent {
        event.checked()
        java.time.ZoneId.of(event.zone)
        return event.copy(spec=event.spec.directBootCore())
    }
}

internal object RingScreenContent {
    fun timeText(timer:Boolean,wallTime:String,timerDurationMs:Long?):String {
        if(!timer) return wallTime
        val seconds=timerDurationMs?.takeIf { it>0 }?.div(1000) ?: return "—"
        return String.format(java.util.Locale.ROOT,"%02d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)
    }
}

internal object RingScreenPrivacy {
    fun label(kind: String,locked: Boolean,privateName: String): String = when (kind) {
        "timer" -> "Zeit abgelaufen"
        "test" -> "Testwecker"
        else -> if (locked) "Alarm" else privateName.ifBlank { "Alarm" }
    }
}
