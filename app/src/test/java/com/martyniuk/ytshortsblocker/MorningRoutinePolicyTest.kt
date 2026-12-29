package com.martyniuk.ytshortsblocker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MorningRoutinePolicyTest {

    @Test
    fun distinguishesSamsungAlarmRingingFromMainClockScreen() {
        assertTrue(MorningRoutineRules.isClockPackage("com.sec.android.app.clockpackage"))
        assertTrue(MorningRoutineRules.isAlarmRingingActivityClass("com.sec.android.app.clockpackage.alarm.activity.AlarmAlertActivity"))
        assertTrue(MorningRoutineRules.isAlarmRingingActivityClass("com.sec.android.app.clockpackage.alarm.activity.AlarmViewActivity"))
        assertFalse(MorningRoutineRules.isAlarmRingingActivityClass("com.sec.android.app.clockpackage.ClockPackage"))
        assertFalse(MorningRoutineRules.isAlarmRingingActivityClass("android.widget.FrameLayout"))
    }

    @Test
    fun detectsAlarmDismissalToHomeOrLockScreenAndDeduplicates() {
        val detector = AlarmDismissDetector(triggerCooldownMs = 30_000L)

        // Foreground change without an active alarm must NOT trigger
        assertFalse(detector.onForegroundChanged("com.sec.android.app.launcher", nowMs = 1_000L))

        // Samsung Clock alarm starts ringing
        detector.onAlarmRingingDetected(nowMs = 10_000L)

        // Staying on clock does not trigger dismissal yet
        assertFalse(detector.onForegroundChanged("com.sec.android.app.clockpackage", nowMs = 12_000L))

        // User swipes dismiss on lock screen -> com.android.systemui appears -> triggers once!
        assertTrue(detector.onForegroundChanged("com.android.systemui", nowMs = 15_000L))

        // Explicit broadcast arriving 1s later must be deduplicated
        assertFalse(detector.onExplicitAlarmStopped(nowMs = 16_000L))

        // A new alarm 60s later triggers cleanly again
        assertTrue(detector.onExplicitAlarmStopped(nowMs = 76_000L))
    }

    @Test
    fun recognizesAllMorningGuardedApps() {
        assertTrue(MorningRoutineRules.isMorningGuardedPackage("org.telegram.messenger"))
        assertTrue(MorningRoutineRules.isMorningGuardedPackage("com.google.android.youtube"))
        assertTrue(MorningRoutineRules.isMorningGuardedPackage("com.instagram.android"))
        assertTrue(MorningRoutineRules.isMorningGuardedPackage("com.zhiliaoapp.musically"))
        assertTrue(MorningRoutineRules.isMorningGuardedPackage("com.reddit.frontpage"))
        assertTrue(MorningRoutineRules.isMorningGuardedPackage("com.twitter.android"))
        assertTrue(MorningRoutineRules.isMorningGuardedPackage("com.facebook.katana"))
        assertFalse(MorningRoutineRules.isMorningGuardedPackage("com.sec.android.app.clockpackage"))

        assertEquals("YouTube", MorningRoutineRules.displayNameForPackage("com.google.android.youtube"))
        assertEquals("Instagram", MorningRoutineRules.displayNameForPackage("com.instagram.android"))
    }

    @Test
    fun isolatesPerAppSessionsDuringMorningFocus() {
        val manager = MultiAppPauseManager(leaveGraceMs = 15_000L)

        // Opening Instagram triggers pause
        assertTrue(manager.onAppForeground("com.instagram.android", nowMs = 1_000L))
        manager.onUserProceeded("com.instagram.android")
        assertFalse(manager.onAppForeground("com.instagram.android", nowMs = 5_000L))

        // Switching to YouTube must STILL trigger pause for YouTube!
        manager.onForegroundSwitchedTo("com.google.android.youtube", nowMs = 6_000L)
        assertTrue(manager.onAppForeground("com.google.android.youtube", nowMs = 6_000L))
        manager.onUserProceeded("com.google.android.youtube")
        assertFalse(manager.onAppForeground("com.google.android.youtube", nowMs = 10_000L))

        // Screen off resets all apps
        manager.onScreenOff()
        assertTrue(manager.onAppForeground("com.instagram.android", nowMs = 12_000L))
        assertTrue(manager.onAppForeground("com.google.android.youtube", nowMs = 12_000L))
    }
}
