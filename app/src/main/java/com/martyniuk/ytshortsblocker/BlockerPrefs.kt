package com.martyniuk.ytshortsblocker

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate

enum class OverlayStyle(val key: String) {
    HIDE_SOLID("hide_solid"),
    LOCKED_BADGE("locked_badge"),
    INVISIBLE("invisible");

    companion object {
        fun fromKey(key: String?): OverlayStyle {
            return entries.firstOrNull { it.key == key } ?: HIDE_SOLID
        }
    }
}

class BlockerPrefs(context: Context) {

    val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // --- YouTube Shorts settings ---

    var overlayEnabled: Boolean
        get() = prefs.getBoolean(KEY_OVERLAY_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_OVERLAY_ENABLED, value).apply()

    var autoExitEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_EXIT_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_EXIT_ENABLED, value).apply()

    var hapticFeedbackEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAPTIC_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_HAPTIC_ENABLED, value).apply()

    var overlayStyle: OverlayStyle
        get() = OverlayStyle.fromKey(prefs.getString(KEY_OVERLAY_STYLE, OverlayStyle.HIDE_SOLID.key))
        set(value) = prefs.edit().putString(KEY_OVERLAY_STYLE, value.key).apply()

    var blockedTapCount: Int
        get() = prefs.getInt(KEY_BLOCKED_TAP_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_BLOCKED_TAP_COUNT, value).apply()

    var blockedOpenCount: Int
        get() = prefs.getInt(KEY_BLOCKED_OPEN_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_BLOCKED_OPEN_COUNT, value).apply()

    var lastDetectedRect: String
        get() = prefs.getString(KEY_LAST_DETECTED_RECT, "") ?: ""
        set(value) = prefs.edit().putString(KEY_LAST_DETECTED_RECT, value).apply()

    // --- Telegram Mindful Pause settings ---

    var telegramPauseEnabled: Boolean
        get() = prefs.getBoolean(KEY_TG_PAUSE_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_TG_PAUSE_ENABLED, value).apply()

    var telegramDelaySeconds: Int
        get() = prefs.getInt(KEY_TG_DELAY_SECONDS, DEFAULT_TG_DELAY_SECONDS)
            .coerceIn(MIN_TG_DELAY_SECONDS, MAX_TG_DELAY_SECONDS)
        set(value) = prefs.edit()
            .putInt(KEY_TG_DELAY_SECONDS, value.coerceIn(MIN_TG_DELAY_SECONDS, MAX_TG_DELAY_SECONDS))
            .apply()

    val telegramTodayAttempts: Int
        get() {
            ensureTodayStatsDate()
            return prefs.getInt(KEY_TG_TODAY_ATTEMPTS, 0)
        }

    val telegramTodayCanceled: Int
        get() {
            ensureTodayStatsDate()
            return prefs.getInt(KEY_TG_TODAY_CANCELED, 0)
        }

    val telegramTodayOpened: Int
        get() {
            ensureTodayStatsDate()
            return prefs.getInt(KEY_TG_TODAY_OPENED, 0)
        }

    // --- Morning Routine (Samsung Clock Hook + 5-min Wake-Up Check + 30-min Anti-Doomscroll) ---

    var morningAlarmHookEnabled: Boolean
        get() = prefs.getBoolean(KEY_MORNING_HOOK_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_MORNING_HOOK_ENABLED, value).apply()

    var wakeUpCheckEnabled: Boolean
        get() = prefs.getBoolean(KEY_WAKEUP_CHECK_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_WAKEUP_CHECK_ENABLED, value).apply()

    var morningFocusEnabled: Boolean
        get() = prefs.getBoolean(KEY_MORNING_FOCUS_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_MORNING_FOCUS_ENABLED, value).apply()

    var morningFocusUntilMs: Long
        get() = prefs.getLong(KEY_MORNING_FOCUS_UNTIL_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_MORNING_FOCUS_UNTIL_MS, value).apply()

    var scheduledWakeUpCheckAtMs: Long
        get() = prefs.getLong(KEY_WAKEUP_CHECK_AT_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_WAKEUP_CHECK_AT_MS, value).apply()

    var lastAlarmDetectedAtMs: Long
        get() = prefs.getLong(KEY_LAST_ALARM_DETECTED_MS, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_ALARM_DETECTED_MS, value).apply()

    fun isMorningFocusActive(nowWallMs: Long = System.currentTimeMillis()): Boolean {
        return morningFocusEnabled && morningFocusUntilMs > nowWallMs
    }

    fun morningFocusRemainingMinutes(nowWallMs: Long = System.currentTimeMillis()): Int {
        val remainingMs = morningFocusUntilMs - nowWallMs
        if (!morningFocusEnabled || remainingMs <= 0L) return 0
        return ((remainingMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
    }

    fun activateMorningFocus(
        nowWallMs: Long = System.currentTimeMillis(),
        durationMinutes: Int = DEFAULT_MORNING_FOCUS_MINUTES
    ) {
        morningFocusUntilMs = nowWallMs + durationMinutes * 60_000L
    }

    fun clearMorningFocus() {
        morningFocusUntilMs = 0L
    }

    fun incrementBlockedTap() {
        blockedTapCount += 1
    }

    fun incrementBlockedOpen() {
        blockedOpenCount += 1
    }

    fun recordTelegramAttempt(): Int {
        ensureTodayStatsDate()
        val next = prefs.getInt(KEY_TG_TODAY_ATTEMPTS, 0) + 1
        prefs.edit().putInt(KEY_TG_TODAY_ATTEMPTS, next).apply()
        return next
    }

    fun recordTelegramCanceled() {
        ensureTodayStatsDate()
        val next = prefs.getInt(KEY_TG_TODAY_CANCELED, 0) + 1
        prefs.edit().putInt(KEY_TG_TODAY_CANCELED, next).apply()
    }

    fun recordTelegramOpened() {
        ensureTodayStatsDate()
        val next = prefs.getInt(KEY_TG_TODAY_OPENED, 0) + 1
        prefs.edit().putInt(KEY_TG_TODAY_OPENED, next).apply()
    }

    fun resetCounters() {
        prefs.edit()
            .putInt(KEY_BLOCKED_TAP_COUNT, 0)
            .putInt(KEY_BLOCKED_OPEN_COUNT, 0)
            .putInt(KEY_TG_TODAY_ATTEMPTS, 0)
            .putInt(KEY_TG_TODAY_CANCELED, 0)
            .putInt(KEY_TG_TODAY_OPENED, 0)
            .putString(KEY_TG_STATS_DATE, currentDateKey())
            .apply()
    }

    private fun ensureTodayStatsDate() {
        val today = currentDateKey()
        val saved = prefs.getString(KEY_TG_STATS_DATE, null)
        if (saved != today) {
            prefs.edit()
                .putString(KEY_TG_STATS_DATE, today)
                .putInt(KEY_TG_TODAY_ATTEMPTS, 0)
                .putInt(KEY_TG_TODAY_CANCELED, 0)
                .putInt(KEY_TG_TODAY_OPENED, 0)
                .apply()
        }
    }

    private fun currentDateKey(): String = LocalDate.now().toString()

    companion object {
        private const val PREFS_NAME = "yt_shorts_blocker_prefs"
        const val DEFAULT_TG_DELAY_SECONDS = 7
        const val MIN_TG_DELAY_SECONDS = 3
        const val MAX_TG_DELAY_SECONDS = 30

        const val DEFAULT_MORNING_FOCUS_MINUTES = 30
        const val MORNING_FOCUS_PAUSE_SECONDS = 30
        const val WAKEUP_CHECK_DELAY_MINUTES = 5

        const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        const val KEY_AUTO_EXIT_ENABLED = "auto_exit_enabled"
        const val KEY_HAPTIC_ENABLED = "haptic_enabled"
        const val KEY_OVERLAY_STYLE = "overlay_style"
        const val KEY_BLOCKED_TAP_COUNT = "blocked_tap_count"
        const val KEY_BLOCKED_OPEN_COUNT = "blocked_open_count"
        const val KEY_LAST_DETECTED_RECT = "last_detected_rect"

        const val KEY_TG_PAUSE_ENABLED = "tg_pause_enabled"
        const val KEY_TG_DELAY_SECONDS = "tg_delay_seconds"
        const val KEY_TG_STATS_DATE = "tg_stats_date"
        const val KEY_TG_TODAY_ATTEMPTS = "tg_today_attempts"
        const val KEY_TG_TODAY_CANCELED = "tg_today_canceled"
        const val KEY_TG_TODAY_OPENED = "tg_today_opened"

        const val KEY_MORNING_HOOK_ENABLED = "morning_hook_enabled"
        const val KEY_WAKEUP_CHECK_ENABLED = "wakeup_check_enabled"
        const val KEY_MORNING_FOCUS_ENABLED = "morning_focus_enabled"
        const val KEY_MORNING_FOCUS_UNTIL_MS = "morning_focus_until_ms"
        const val KEY_WAKEUP_CHECK_AT_MS = "wakeup_check_at_ms"
        const val KEY_LAST_ALARM_DETECTED_MS = "last_alarm_detected_ms"
    }
}
