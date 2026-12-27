package com.martyniuk.ytshortsblocker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramPausePolicyTest {

    @Test
    fun pausesOnFirstEntryAndDoesNotRetriggerAfterProceed() {
        val policy = TelegramPausePolicy(leaveGraceMs = 15_000L)

        // First launch of Telegram -> must show pause
        assertTrue(policy.onTelegramForeground(nowMs = 1_000L, isCallScreen = false))

        // Still on Telegram before user proceeds -> still needs pause
        assertTrue(policy.onTelegramForeground(nowMs = 1_500L, isCallScreen = false))

        // User waits and taps "Open Telegram"
        policy.onUserProceeded()

        // Navigating chats inside Telegram -> no pause
        assertFalse(policy.onTelegramForeground(nowMs = 5_000L, isCallScreen = false))
    }

    @Test
    fun honorsGraceWindowAfterLeavingUnlockedSession() {
        val policy = TelegramPausePolicy(leaveGraceMs = 15_000L)

        assertTrue(policy.onTelegramForeground(nowMs = 1_000L, isCallScreen = false))
        policy.onUserProceeded()

        // Briefly leave Telegram (e.g. open gallery or share sheet) and return after 5s
        policy.onLeftTelegram(nowMs = 10_000L)
        assertFalse(policy.onTelegramForeground(nowMs = 15_000L, isCallScreen = false))

        // Leave Telegram for 20s (> 15s grace) -> pause triggers again
        policy.onLeftTelegram(nowMs = 20_000L)
        assertTrue(policy.onTelegramForeground(nowMs = 40_001L, isCallScreen = false))
    }

    @Test
    fun ignoresNullAndTransientSystemWindowsDuringMediaViewer() {
        assertFalse(TelegramPausePolicy.shouldTreatAsLeftTelegram(null))
        assertFalse(TelegramPausePolicy.shouldTreatAsLeftTelegram(""))
        assertFalse(TelegramPausePolicy.shouldTreatAsLeftTelegram("com.android.systemui"))
        assertFalse(TelegramPausePolicy.shouldTreatAsLeftTelegram("android"))
        assertFalse(TelegramPausePolicy.shouldTreatAsLeftTelegram("com.samsung.android.honeyboard"))
        assertFalse(TelegramPausePolicy.shouldTreatAsLeftTelegram("org.telegram.messenger"))

        // Real user apps and Launcher MUST count as leaving Telegram
        assertTrue(TelegramPausePolicy.shouldTreatAsLeftTelegram("com.sec.android.app.launcher"))
        assertTrue(TelegramPausePolicy.shouldTreatAsLeftTelegram("com.google.android.youtube"))
        assertTrue(TelegramPausePolicy.shouldTreatAsLeftTelegram("com.android.chrome"))
    }

    @Test
    fun telegramActivityRefreshesUnlockedSession() {
        val policy = TelegramPausePolicy(leaveGraceMs = 15_000L)

        assertTrue(policy.onTelegramForeground(nowMs = 1_000L, isCallScreen = false))
        policy.onUserProceeded()

        // Simulate a long in-app video (> 15s) followed by closing PhotoViewer back to chat
        policy.onTelegramActivity()
        assertFalse(policy.onTelegramForeground(nowMs = 60_000L, isCallScreen = false))
    }

    @Test
    fun noGraceWindowAfterCancel() {
        val policy = TelegramPausePolicy(leaveGraceMs = 15_000L)

        assertTrue(policy.onTelegramForeground(nowMs = 1_000L, isCallScreen = false))
        policy.onUserCanceled()

        // Immediately trying to open Telegram again -> must pause again
        assertTrue(policy.onTelegramForeground(nowMs = 2_000L, isCallScreen = false))
    }

    @Test
    fun screenOffResetsUnlockedSession() {
        val policy = TelegramPausePolicy(leaveGraceMs = 15_000L)

        assertTrue(policy.onTelegramForeground(nowMs = 1_000L, isCallScreen = false))
        policy.onUserProceeded()
        policy.onScreenOff()

        // Unlocking phone back into Telegram -> fresh pause
        assertTrue(policy.onTelegramForeground(nowMs = 2_000L, isCallScreen = false))
    }

    @Test
    fun neverBlocksIncomingVoipCall() {
        val policy = TelegramPausePolicy(leaveGraceMs = 15_000L)

        assertFalse(policy.onTelegramForeground(nowMs = 1_000L, isCallScreen = true))
        assertTrue(TelegramPausePolicy.isCallActivityClass("org.telegram.ui.VoIPActivity"))
        assertTrue(TelegramPausePolicy.isCallActivityClass("org.telegram.ui.GroupCallActivity"))
        assertFalse(TelegramPausePolicy.isCallActivityClass("org.telegram.ui.LaunchActivity"))
    }

    @Test
    fun recognizesSupportedTelegramPackages() {
        assertTrue(TelegramPausePolicy.isTelegramPackage("org.telegram.messenger"))
        assertTrue(TelegramPausePolicy.isTelegramPackage("org.telegram.messenger.web"))
        assertTrue(TelegramPausePolicy.isTelegramPackage("org.thunderdog.challegram"))
        assertFalse(TelegramPausePolicy.isTelegramPackage("com.google.android.youtube"))
        assertFalse(TelegramPausePolicy.isTelegramPackage(null))
    }
}
