package com.martyniuk.ytshortsblocker

/**
 * Pure Kotlin state machine deciding when to show the mindful pause overlay for Telegram.
 *
 * Key rules:
 * - Triggers when entering Telegram from another app.
 * - Does NOT re-trigger while the user stays inside Telegram.
 * - Grants a short grace window after leaving an unlocked session (e.g. picking a photo,
 *   opening a link briefly, or checking a system dialog) so it never feels broken.
 * - If the user explicitly pressed "Exit" on the pause screen, no grace window is granted.
 * - Never blocks incoming Telegram VoIP/video calls.
 * - Locking the screen immediately resets any unlocked session.
 */
class TelegramPausePolicy(
    private val leaveGraceMs: Long = DEFAULT_LEAVE_GRACE_MS
) {

    private var inTelegram = false
    private var sessionUnlocked = false
    private var lastLeftUnlockedAtMs: Long = 0L

    fun onTelegramForeground(nowMs: Long, isCallScreen: Boolean): Boolean {
        if (isCallScreen) {
            inTelegram = true
            sessionUnlocked = true
            return false
        }

        if (inTelegram) {
            // Already inside Telegram: only prompt if the session isn't unlocked yet.
            return !sessionUnlocked
        }

        inTelegram = true
        if (sessionUnlocked) {
            // Returning within short grace period (e.g. from camera/gallery/share sheet)
            val elapsedSinceLeave = nowMs - lastLeftUnlockedAtMs
            if (lastLeftUnlockedAtMs > 0L && elapsedSinceLeave in 0L..leaveGraceMs) {
                return false
            }
            sessionUnlocked = false
        }

        return true
    }

    fun onUserProceeded() {
        inTelegram = true
        sessionUnlocked = true
        lastLeftUnlockedAtMs = 0L
    }

    fun onUserCanceled() {
        inTelegram = false
        sessionUnlocked = false
        lastLeftUnlockedAtMs = 0L
    }

    fun onLeftTelegram(nowMs: Long) {
        if (!inTelegram) return
        inTelegram = false
        if (sessionUnlocked) {
            lastLeftUnlockedAtMs = nowMs
        }
    }

    fun onScreenOff() {
        inTelegram = false
        sessionUnlocked = false
        lastLeftUnlockedAtMs = 0L
    }

    companion object {
        const val DEFAULT_LEAVE_GRACE_MS = 15_000L

        val TELEGRAM_PACKAGES: Set<String> = setOf(
            "org.telegram.messenger",
            "org.telegram.messenger.web",
            "org.thunderdog.challegram"
        )

        fun isTelegramPackage(packageName: String?): Boolean {
            return packageName != null && packageName in TELEGRAM_PACKAGES
        }

        fun isCallActivityClass(className: CharSequence?): Boolean {
            val name = className?.toString() ?: return false
            return name.contains("VoIP", ignoreCase = true) ||
                name.contains("CallActivity", ignoreCase = true) ||
                name.contains("GroupCall", ignoreCase = true)
        }
    }
}
