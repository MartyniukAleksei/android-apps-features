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
