package com.martyniuk.ytshortsblocker

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.lang.ref.WeakReference

class ShortsBlockerService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var prefs: BlockerPrefs
    private lateinit var overlayController: ShortsOverlayController
    private lateinit var pauseOverlay: TelegramPauseOverlayController
    private val pauseManager = MultiAppPauseManager()
    private val alarmDismissDetector = AlarmDismissDetector()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastAutoExitMs: Long = 0L
    private var screenOffReceiverRegistered = false
    private var alarmReceiverRegistered = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                overlayController.hide()
                pauseOverlay.hide()
                pauseManager.onScreenOff()
            }
        }
    }

    private val alarmBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (!::prefs.isInitialized || !prefs.morningAlarmHookEnabled) return

            val nowMs = SystemClock.elapsedRealtime()
            when {
                action in MorningRoutineRules.ALARM_STARTED_ACTIONS -> {
                    alarmDismissDetector.onAlarmRingingDetected(nowMs)
                }

                action in MorningRoutineRules.ALARM_STOPPED_ACTIONS -> {
                    if (alarmDismissDetector.onExplicitAlarmStopped(nowMs)) {
                        triggerMorningRoutine()
                    }
                }
            }
        }
    }

    private val evaluateYouTubeRunnable = Runnable { evaluateYouTubeScreen() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        instanceRef = WeakReference(this)
        prefs = BlockerPrefs(this)
        prefs.prefs.registerOnSharedPreferenceChangeListener(this)

        overlayController = ShortsOverlayController(this) {
            prefs.incrementBlockedTap()
        }

        pauseOverlay = TelegramPauseOverlayController(
            context = this,
            onCloseApp = { pkg ->
                if (TelegramPausePolicy.isTelegramPackage(pkg)) {
                    prefs.recordTelegramCanceled()
                }
                pauseManager.onUserCanceled(pkg)
                performGlobalAction(GLOBAL_ACTION_HOME)
            },
            onProceedApp = { pkg ->
                if (TelegramPausePolicy.isTelegramPackage(pkg)) {
                    prefs.recordTelegramOpened()
                }
                pauseManager.onUserProceeded(pkg)
                if (pkg == ShortsDetector.YOUTUBE_PACKAGE) {
                    scheduleYouTubeEvaluation(delayMs = 100L)
                }
            }
        )

        registerReceivers()
        scheduleYouTubeEvaluation(delayMs = 50L)
    }

    private fun registerReceivers() {
        if (!screenOffReceiverRegistered) {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenOffReceiver, filter)
            }
            screenOffReceiverRegistered = true
        }

        if (!alarmReceiverRegistered) {
            val alarmFilter = IntentFilter().apply {
                for (action in MorningRoutineRules.ALARM_STARTED_ACTIONS) addAction(action)
                for (action in MorningRoutineRules.ALARM_STOPPED_ACTIONS) addAction(action)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // External Samsung/Clock broadcasts require RECEIVER_EXPORTED on Android 13+.
                registerReceiver(alarmBroadcastReceiver, alarmFilter, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(alarmBroadcastReceiver, alarmFilter)
            }
            alarmReceiverRegistered = true
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()

        // Ignore events originating from our own app/overlay windows.
        if (pkg == packageName) return

        val nowMs = SystemClock.elapsedRealtime()
        val isWindowEvent = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED

        // 0. Samsung / Android Clock alarm ringing detection (backup signal for broadcasts)
        if (MorningRoutineRules.isClockPackage(pkg)) {
            if (prefs.morningAlarmHookEnabled &&
                MorningRoutineRules.isAlarmRingingActivityClass(event.className)
            ) {
                alarmDismissDetector.onAlarmRingingDetected(nowMs)
            }
            if (isWindowEvent) {
                hideYouTubeOverlay()
            }
            return
        }

        // Check if a ringing alarm just got dismissed when another window appears
        if (isWindowEvent && prefs.morningAlarmHookEnabled) {
            val topPkgForAlarm = getTopInteractiveAppPackage() ?: pkg
            if (alarmDismissDetector.onForegroundChanged(topPkgForAlarm, nowMs)) {
                triggerMorningRoutine()
            }
        }

        // 1. YouTube handling (Morning Focus 30s pause + always-on Shorts button blocker)
        if (pkg == ShortsDetector.YOUTUBE_PACKAGE) {
            val topAppPkg = getTopInteractiveAppPackage()
            if (topAppPkg == ShortsDetector.YOUTUBE_PACKAGE) {
                pauseManager.onForegroundSwitchedTo(topAppPkg, nowMs)
            }

            if (isWindowEvent) {
                handleGuardedAppForeground(ShortsDetector.YOUTUBE_PACKAGE, event, nowMs)
            } else {
                pauseManager.onAppActivity(ShortsDetector.YOUTUBE_PACKAGE)
            }

            if (!::pauseOverlay.isInitialized || !pauseOverlay.isShowing) {
                scheduleYouTubeEvaluation(delayMs = 0L)
                if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                    event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
                ) {
                    mainHandler.postDelayed(evaluateYouTubeRunnable, 180L)
                    mainHandler.postDelayed(evaluateYouTubeRunnable, 400L)
                }
            }
            return
        }

        // 2. Telegram & Morning-guarded social apps (Instagram, TikTok, Reddit, X, Facebook, Threads)
        if (pkg != null && MorningRoutineRules.isMorningGuardedPackage(pkg)) {
            hideYouTubeOverlay()

            if (isWindowEvent) {
                handleGuardedAppForeground(pkg, event, nowMs)
            } else {
                pauseManager.onAppActivity(pkg)
            }
            return
        }

        // 3. Any other app: zero traversal on content events; only update foreground state on window changes.
        if (isWindowEvent) {
            val topAppPkg = getTopInteractiveAppPackage()
            if (topAppPkg != ShortsDetector.YOUTUBE_PACKAGE) {
                hideYouTubeOverlay()
            }
            if (::pauseOverlay.isInitialized && pauseOverlay.isShowing) {
                val activeOverlayPkg = pauseOverlay.activePackageName
                if (activeOverlayPkg != null && topAppPkg != null && topAppPkg != activeOverlayPkg &&
                    TelegramPausePolicy.shouldTreatAsLeftTelegram(topAppPkg)
                ) {
                    pauseOverlay.hide()
                }
            }
            pauseManager.onForegroundSwitchedTo(topAppPkg, nowMs)
        }
    }

    private fun handleGuardedAppForeground(
        pkg: String,
        event: AccessibilityEvent,
        nowMs: Long
    ) {
        if (!::pauseOverlay.isInitialized) return

        val topAppPkg = getTopInteractiveAppPackage()
        if (topAppPkg != pkg) return

        pauseManager.onForegroundSwitchedTo(topAppPkg, nowMs)

        val isTelegram = TelegramPausePolicy.isTelegramPackage(pkg)
        val morningActive = prefs.isMorningFocusActive()

        // Decide whether this app should currently trigger a mindful pause.
        val shouldGuardNow = when {
            morningActive -> true
            isTelegram && prefs.telegramPauseEnabled -> true
            else -> false
        }

        if (!shouldGuardNow) {
            if (pauseOverlay.activePackageName == pkg) {
                pauseOverlay.hide()
            }
            return
        }

        // Never block incoming Telegram voice/video calls (even during Morning Focus).
        val isCall = isTelegram && TelegramPausePolicy.isCallActivityClass(event.className)
        if (isCall) {
            pauseOverlay.hide()
            pauseManager.onAppForeground(pkg, nowMs, isCallScreen = true)
            return
        }

        val shouldPause = pauseManager.onAppForeground(pkg, nowMs, isCallScreen = false)
        if (shouldPause && (!pauseOverlay.isShowing || pauseOverlay.activePackageName != pkg)) {
            if (pkg == ShortsDetector.YOUTUBE_PACKAGE) {
                hideYouTubeOverlay()
            }

            val delaySeconds = if (morningActive) {
                BlockerPrefs.MORNING_FOCUS_PAUSE_SECONDS
            } else {
                prefs.telegramDelaySeconds
            }

            val todayAttempts = if (isTelegram) prefs.recordTelegramAttempt() else 0
            val todayCanceled = if (isTelegram) prefs.telegramTodayCanceled else 0

            pauseOverlay.show(
                PauseOverlayConfig(
                    packageName = pkg,
                    appDisplayName = MorningRoutineRules.displayNameForPackage(pkg),
                    delaySeconds = delaySeconds,
                    isMorningMode = morningActive,
                    morningRemainingMinutes = prefs.morningFocusRemainingMinutes(),
                    todayAttempts = todayAttempts,
                    todayCanceled = todayCanceled
                )
            )
        }
    }

    private fun triggerMorningRoutine() {
        val nowWallMs = System.currentTimeMillis()
        prefs.lastAlarmDetectedAtMs = nowWallMs

        if (prefs.morningFocusEnabled) {
            prefs.activateMorningFocus(nowWallMs, BlockerPrefs.DEFAULT_MORNING_FOCUS_MINUTES)
            // Reset unlocked sessions so opening any guarded app immediately applies the 30s morning pause.
            pauseManager.onScreenOff()
        }

        if (prefs.wakeUpCheckEnabled) {
            WakeUpCheckScheduler.scheduleInMinutes(this, BlockerPrefs.WAKEUP_CHECK_DELAY_MINUTES)
        }
    }

    private fun hideYouTubeOverlay() {
        mainHandler.removeCallbacks(evaluateYouTubeRunnable)
        if (::overlayController.isInitialized) {
            overlayController.hide()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlayController.isInitialized) {
            overlayController.resetCalibration()
            overlayController.refreshThemeStyle(prefs.overlayStyle)
            scheduleYouTubeEvaluation(delayMs = 120L)
        }
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            BlockerPrefs.KEY_OVERLAY_ENABLED,
            BlockerPrefs.KEY_AUTO_EXIT_ENABLED,
            BlockerPrefs.KEY_OVERLAY_STYLE,
            BlockerPrefs.KEY_HAPTIC_ENABLED -> {
                if (!prefs.overlayEnabled && ::overlayController.isInitialized) {
                    overlayController.hide()
                }
                scheduleYouTubeEvaluation(delayMs = 50L)
            }

            BlockerPrefs.KEY_TG_PAUSE_ENABLED,
            BlockerPrefs.KEY_MORNING_FOCUS_ENABLED,
            BlockerPrefs.KEY_MORNING_FOCUS_UNTIL_MS -> {
                if (::pauseOverlay.isInitialized && pauseOverlay.isShowing) {
                    val activePkg = pauseOverlay.activePackageName
                    val stillGuarded = prefs.isMorningFocusActive() ||
                        (TelegramPausePolicy.isTelegramPackage(activePkg) && prefs.telegramPauseEnabled)
                    if (!stillGuarded) {
                        pauseOverlay.hide()
                    }
                }
                if (key == BlockerPrefs.KEY_MORNING_FOCUS_UNTIL_MS && prefs.isMorningFocusActive()) {
                    // Freshly activated Morning Focus -> require 30s pause on next guarded app open.
                    pauseManager.onScreenOff()
                }
            }
        }
    }

    override fun onInterrupt() {
        if (::overlayController.isInitialized) overlayController.hide()
        if (::pauseOverlay.isInitialized) pauseOverlay.hide()
    }

    override fun onDestroy() {
        isRunning = false
        instanceRef = null
        mainHandler.removeCallbacksAndMessages(null)
        if (::prefs.isInitialized) {
            prefs.prefs.unregisterOnSharedPreferenceChangeListener(this)
        }
        if (::overlayController.isInitialized) overlayController.hide()
        if (::pauseOverlay.isInitialized) pauseOverlay.hide()
        if (screenOffReceiverRegistered) {
            try {
                unregisterReceiver(screenOffReceiver)
            } catch (_: Exception) {
                // Ignore
            }
            screenOffReceiverRegistered = false
        }
        if (alarmReceiverRegistered) {
            try {
                unregisterReceiver(alarmBroadcastReceiver)
            } catch (_: Exception) {
                // Ignore
            }
            alarmReceiverRegistered = false
        }
        super.onDestroy()
    }

    private fun scheduleYouTubeEvaluation(delayMs: Long) {
        mainHandler.removeCallbacks(evaluateYouTubeRunnable)
        if (delayMs <= 0L) {
            mainHandler.post(evaluateYouTubeRunnable)
        } else {
            mainHandler.postDelayed(evaluateYouTubeRunnable, delayMs)
        }
    }

    private fun evaluateYouTubeScreen() {
        if (!::overlayController.isInitialized) return
        if (::pauseOverlay.isInitialized && pauseOverlay.isShowing) {
            overlayController.hide()
            return
        }

        if (getTopInteractiveAppPackage() != ShortsDetector.YOUTUBE_PACKAGE ||
            isImeOrOverlayWindowBlocking()
        ) {
            overlayController.hide()
            return
        }

        val root = rootInActiveWindow
        if (root == null || root.packageName?.toString() != ShortsDetector.YOUTUBE_PACKAGE) {
            overlayController.hide()
            return
        }

        val (screenW, screenH) = getScreenSize()
        val shortsTab = ShortsDetector.findShortsTab(root, screenW, screenH)

        // 1. Auto-exit if Shorts player is open or Shorts tab became selected.
        if (prefs.autoExitEnabled) {
            val shortsPlayerOpen = ShortsDetector.isShortsPlayerVisible(root)
            val shortsTabSelected = shortsTab?.isSelected == true

            if (shortsPlayerOpen || shortsTabSelected) {
                overlayController.hide()
                triggerAutoExit(shortsTab)
                return
            }
        }

        // 2. Show/update overlay over the Shorts bottom tab button if visible & unobstructed.
        if (prefs.overlayEnabled && shortsTab != null) {
            if (ShortsDetector.isCoveredByBottomSheet(root, shortsTab.bounds)) {
                overlayController.hide()
            } else {
                prefs.lastDetectedRect =
                    "[${shortsTab.bounds.left}, ${shortsTab.bounds.top}, ${shortsTab.bounds.right}, ${shortsTab.bounds.bottom}]"
                overlayController.showOrUpdate(
                    targetRect = shortsTab.bounds,
                    style = prefs.overlayStyle,
                    hapticEnabled = prefs.hapticFeedbackEnabled
                )
            }
        } else {
            overlayController.hide()
        }
    }

    private fun triggerAutoExit(shortsTab: ShortsTabInfo?) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAutoExitMs < AUTO_EXIT_COOLDOWN_MS) return
        lastAutoExitMs = now

        prefs.incrementBlockedOpen()

        val clickedHome = if (shortsTab?.isSelected == true && shortsTab.homeTabNode != null) {
            shortsTab.homeTabNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } else {
            false
        }

        if (!clickedHome) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    private fun getTopInteractiveAppPackage(): String? {
        val currentWindows = windows
        if (!currentWindows.isNullOrEmpty()) {
            val topAppPkg = currentWindows
                .asSequence()
                .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .sortedByDescending { it.layer }
                .mapNotNull { it.root?.packageName?.toString() }
                .firstOrNull { it != packageName }
            if (topAppPkg != null) return topAppPkg
        }

        return rootInActiveWindow?.packageName?.toString()?.takeIf { it != packageName }
    }

    private fun isImeOrOverlayWindowBlocking(): Boolean {
        val currentWindows = windows ?: return false
        var ytLayer = Int.MIN_VALUE

        for (w in currentWindows) {
            if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                return true
            }
            if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                w.root?.packageName?.toString() == ShortsDetector.YOUTUBE_PACKAGE
            ) {
                if (w.layer > ytLayer) ytLayer = w.layer
            }
        }

        for (w in currentWindows) {
            if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && w.isFocused) {
                return true
            }
            if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION && w.layer > ytLayer) {
                val pkg = w.root?.packageName?.toString()
                if (pkg != null && pkg != ShortsDetector.YOUTUBE_PACKAGE && pkg != packageName) {
                    return true
                }
            }
        }
        return false
    }

    private fun getScreenSize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels to dm.heightPixels
        }
    }

    companion object {
        private const val AUTO_EXIT_COOLDOWN_MS = 650L

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var instanceRef: WeakReference<ShortsBlockerService>? = null

        fun launchActivityIfRunning(intent: Intent): Boolean {
            val service = instanceRef?.get() ?: return false
            return try {
                service.startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
