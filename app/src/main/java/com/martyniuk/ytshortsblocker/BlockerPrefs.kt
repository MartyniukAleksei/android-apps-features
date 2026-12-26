package com.martyniuk.ytshortsblocker

import android.content.Context
import android.content.SharedPreferences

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

    fun incrementBlockedTap() {
        blockedTapCount += 1
    }

    fun incrementBlockedOpen() {
        blockedOpenCount += 1
    }

    fun resetCounters() {
        prefs.edit()
            .putInt(KEY_BLOCKED_TAP_COUNT, 0)
            .putInt(KEY_BLOCKED_OPEN_COUNT, 0)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "yt_shorts_blocker_prefs"
        const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        const val KEY_AUTO_EXIT_ENABLED = "auto_exit_enabled"
        const val KEY_HAPTIC_ENABLED = "haptic_enabled"
        const val KEY_OVERLAY_STYLE = "overlay_style"
        const val KEY_BLOCKED_TAP_COUNT = "blocked_tap_count"
        const val KEY_BLOCKED_OPEN_COUNT = "blocked_open_count"
        const val KEY_LAST_DETECTED_RECT = "last_detected_rect"
    }
}
