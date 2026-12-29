package com.martyniuk.ytshortsblocker

/**
 * Pure Kotlin rules for:
 * 1. Detecting Samsung Clock (and standard Android Clock) alarm ringing/dismissal events.
 * 2. Determining which apps get the 30-second mindful pause during the 30-minute Morning Focus window.
 * 3. Per-app session state so each guarded app (Telegram, YouTube, Instagram, TikTok, Reddit, etc.)
 *    tracks its own unlocked session cleanly without false re-triggers.
 */
object MorningRoutineRules {

    const val SAMSUNG_CLOCK_PACKAGE = "com.sec.android.app.clockpackage"
    const val GOOGLE_CLOCK_PACKAGE = "com.google.android.deskclock"
    const val AOSP_CLOCK_PACKAGE = "com.android.deskclock"

    val CLOCK_PACKAGES: Set<String> = setOf(
        SAMSUNG_CLOCK_PACKAGE,
        GOOGLE_CLOCK_PACKAGE,
        AOSP_CLOCK_PACKAGE
    )

    val ALARM_STARTED_ACTIONS: Set<String> = setOf(
        "com.samsung.sec.android.clockpackage.alarm.ALARM_ALERT",
        "com.samsung.sec.android.clockpackage.alarm.ALARM_STARTED_IN_ALERT",
        "com.android.deskclock.ALARM_ALERT",
        "com.google.android.deskclock.ALARM_ALERT"
    )

    val ALARM_STOPPED_ACTIONS: Set<String> = setOf(
        "com.samsung.sec.android.clockpackage.alarm.ALARM_STOPPED_IN_ALERT",
        "com.android.deskclock.ALARM_DISMISS",
        "com.android.deskclock.ALARM_DONE",
        "com.google.android.deskclock.ALARM_DISMISS",
        "com.google.android.deskclock.ALARM_DONE"
    )

    /**
     * Apps subject to the strengthened 30-second pause during the 30-minute Morning Focus period.
     * Maps package name -> short user-facing display label.
     */
    val MORNING_GUARDED_APPS: Map<String, String> = mapOf(
        "org.telegram.messenger" to "Telegram",
        "org.telegram.messenger.web" to "Telegram",
        "org.thunderdog.challegram" to "Telegram X",
        "com.google.android.youtube" to "YouTube",
        "com.instagram.android" to "Instagram",
        "com.instagram.barcelona" to "Threads",
        "com.zhiliaoapp.musically" to "TikTok",
        "com.ss.android.ugc.trill" to "TikTok",
        "com.reddit.frontpage" to "Reddit",
        "com.twitter.android" to "X",
        "com.facebook.katana" to "Facebook"
    )

    fun isClockPackage(packageName: String?): Boolean {
        return packageName != null && packageName in CLOCK_PACKAGES
    }

    /**
     * Distinguishes the active alarm-ringing Activity (e.g. Samsung's AlarmViewActivity /
     * AlarmAlertActivity) from the regular Clock main screen where the user just sets alarms.
     */
    fun isAlarmRingingActivityClass(className: CharSequence?): Boolean {
        val name = className?.toString() ?: return false
        if (name.contains("ClockPackage", ignoreCase = true) &&
            !name.contains("Alert", ignoreCase = true) &&
            !name.contains("AlarmView", ignoreCase = true)
        ) {
            return false
        }
        return name.contains("AlarmAlert", ignoreCase = true) ||
            name.contains("AlarmView", ignoreCase = true) ||
            name.contains("AlarmActivity", ignoreCase = true) ||
            name.contains("AlertActivity", ignoreCase = true) ||
            name.contains("AlarmFullScreen", ignoreCase = true)
    }

    fun isMorningGuardedPackage(packageName: String?): Boolean {
        return packageName != null && packageName in MORNING_GUARDED_APPS
    }

    fun displayNameForPackage(packageName: String): String {
        return MORNING_GUARDED_APPS[packageName] ?: "Приложение"
    }
}

/**
 * Tracks Samsung/Android Clock ringing -> dismissed transition with deduplication,
 * so both BroadcastReceiver and AccessibilityService signals converge into a single trigger.
 */
class AlarmDismissDetector(
    private val triggerCooldownMs: Long = 30_000L
) {
    private var alarmRingingActive = false
    private var alarmRingingStartedAtMs = 0L
    private var lastTriggerAtMs = 0L

    fun onAlarmRingingDetected(nowMs: Long) {
        alarmRingingActive = true
        alarmRingingStartedAtMs = nowMs
    }

    /**
     * Called when an explicit ALARM_STOPPED / ALARM_DISMISS broadcast arrives.
     * Returns true if the morning routine should be triggered now.
     */
    fun onExplicitAlarmStopped(nowMs: Long): Boolean {
        alarmRingingActive = false
        return tryConsumeTrigger(nowMs)
    }

    /**
     * Called when foreground moves away from the clock's alarm ringing screen.
     * Returns true if the alarm was actively ringing and just got dismissed.
     */
    fun onForegroundChanged(topAppPackage: String?, nowMs: Long): Boolean {
        if (!alarmRingingActive) return false
        if (MorningRoutineRules.isClockPackage(topAppPackage)) return false
        if (topAppPackage.isNullOrBlank()) return false

        // Only consider dismissal valid if alarm ringing was seen within the last 10 minutes.
        val ringingAgeMs = nowMs - alarmRingingStartedAtMs
        alarmRingingActive = false
        if (ringingAgeMs !in 0L..600_000L) return false

        return tryConsumeTrigger(nowMs)
    }

    private fun tryConsumeTrigger(nowMs: Long): Boolean {
        if (lastTriggerAtMs > 0L && (nowMs - lastTriggerAtMs) in 0L until triggerCooldownMs) {
            return false
        }
        lastTriggerAtMs = nowMs
        return true
    }
}

/**
 * Manages per-package mindful pause sessions (so unlocking Instagram during Morning Focus
 * doesn't unlock TikTok, and watching a video inside YouTube doesn't re-trigger YouTube's pause).
 */
class MultiAppPauseManager(
    private val leaveGraceMs: Long = TelegramPausePolicy.DEFAULT_LEAVE_GRACE_MS
) {
    private val policies = mutableMapOf<String, TelegramPausePolicy>()

    private fun policyFor(packageName: String): TelegramPausePolicy {
        return policies.getOrPut(packageName) { TelegramPausePolicy(leaveGraceMs) }
    }

    fun onAppForeground(packageName: String, nowMs: Long, isCallScreen: Boolean = false): Boolean {
        return policyFor(packageName).onTelegramForeground(nowMs, isCallScreen)
    }

    fun onAppActivity(packageName: String) {
        policies[packageName]?.onTelegramActivity()
    }

    fun onUserProceeded(packageName: String) {
        policyFor(packageName).onUserProceeded()
    }

    fun onUserCanceled(packageName: String) {
        policyFor(packageName).onUserCanceled()
    }

    fun onForegroundSwitchedTo(topAppPackage: String?, nowMs: Long) {
        if (!TelegramPausePolicy.shouldTreatAsLeftTelegram(topAppPackage)) {
            // Note: shouldTreatAsLeftTelegram returns false for null, transient system UI, and Telegram.
            // If topAppPackage is Telegram, other non-Telegram apps WERE left.
            if (TelegramPausePolicy.isTelegramPackage(topAppPackage)) {
                for ((pkg, policy) in policies) {
                    if (!TelegramPausePolicy.isTelegramPackage(pkg)) {
                        policy.onLeftTelegram(nowMs)
                    }
                }
            }
            return
        }

        for ((pkg, policy) in policies) {
            if (pkg != topAppPackage) {
                policy.onLeftTelegram(nowMs)
            }
        }
    }

    fun onScreenOff() {
        for (policy in policies.values) {
            policy.onScreenOff()
        }
    }
}
