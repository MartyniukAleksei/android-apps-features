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

class ShortsBlockerService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var prefs: BlockerPrefs
    private lateinit var overlayController: ShortsOverlayController
    private lateinit var telegramPauseOverlay: TelegramPauseOverlayController
    private val telegramPausePolicy = TelegramPausePolicy()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastAutoExitMs: Long = 0L
    private var screenOffReceiverRegistered = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                overlayController.hide()
                telegramPauseOverlay.hide()
                telegramPausePolicy.onScreenOff()
            }
        }
    }

    private val evaluateYouTubeRunnable = Runnable { evaluateYouTubeScreen() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        prefs = BlockerPrefs(this)
        prefs.prefs.registerOnSharedPreferenceChangeListener(this)

        overlayController = ShortsOverlayController(this) {
            prefs.incrementBlockedTap()
        }

        telegramPauseOverlay = TelegramPauseOverlayController(
            context = this,
            onCloseTelegram = {
                prefs.recordTelegramCanceled()
                telegramPausePolicy.onUserCanceled()
                performGlobalAction(GLOBAL_ACTION_HOME)
            },
            onProceedTelegram = {
                prefs.recordTelegramOpened()
                telegramPausePolicy.onUserProceeded()
            }
        )

        if (!screenOffReceiverRegistered) {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenOffReceiver, filter)
            }
            screenOffReceiverRegistered = true
        }

        scheduleYouTubeEvaluation(delayMs = 50L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()

        // Ignore events originating from our own overlay windows.
        if (pkg == packageName) return

        val nowMs = SystemClock.elapsedRealtime()

        // 1. Telegram mindful pause handling
        if (TelegramPausePolicy.isTelegramPackage(pkg)) {
            mainHandler.removeCallbacks(evaluateYouTubeRunnable)
            if (::overlayController.isInitialized) overlayController.hide()

            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
            ) {
                handleTelegramForegroundEvent(event, nowMs)
            } else {
                telegramPausePolicy.onTelegramActivity()
            }
            return
        }

        // 2. YouTube Shorts blocking handling
        if (pkg == ShortsDetector.YOUTUBE_PACKAGE) {
            val topAppPkg = getTopInteractiveAppPackage()
            if (TelegramPausePolicy.shouldTreatAsLeftTelegram(topAppPkg)) {
                if (::telegramPauseOverlay.isInitialized && telegramPauseOverlay.isShowing) {
                    telegramPauseOverlay.hide()
                }
                telegramPausePolicy.onLeftTelegram(nowMs)
            }

            scheduleYouTubeEvaluation(delayMs = 0L)
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
            ) {
                mainHandler.postDelayed(evaluateYouTubeRunnable, 180L)
                mainHandler.postDelayed(evaluateYouTubeRunnable, 400L)
            }
            return
        }

        // 3. Any other app: zero traversal on content events; only update foreground state on window changes.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            val topAppPkg = getTopInteractiveAppPackage()
            if (topAppPkg != ShortsDetector.YOUTUBE_PACKAGE) {
                mainHandler.removeCallbacks(evaluateYouTubeRunnable)
                if (::overlayController.isInitialized) overlayController.hide()
            }
            if (TelegramPausePolicy.shouldTreatAsLeftTelegram(topAppPkg)) {
                if (::telegramPauseOverlay.isInitialized && telegramPauseOverlay.isShowing) {
                    telegramPauseOverlay.hide()
                }
                telegramPausePolicy.onLeftTelegram(nowMs)
            }
        }
    }

    private fun handleTelegramForegroundEvent(event: AccessibilityEvent, nowMs: Long) {
        if (!::telegramPauseOverlay.isInitialized) return

        if (!prefs.telegramPauseEnabled) {
            telegramPauseOverlay.hide()
            return
        }

        // Ignore background notifications/toasts if Telegram is not actually the foreground app.
        val topAppPkg = getTopInteractiveAppPackage()
        if (!TelegramPausePolicy.isTelegramPackage(topAppPkg)) return

        val isCall = TelegramPausePolicy.isCallActivityClass(event.className)
        if (isCall) {
            telegramPauseOverlay.hide()
            telegramPausePolicy.onTelegramForeground(nowMs, isCallScreen = true)
            return
        }

        val shouldPause = telegramPausePolicy.onTelegramForeground(nowMs, isCallScreen = false)
        if (shouldPause && !telegramPauseOverlay.isShowing) {
            val todayAttempts = prefs.recordTelegramAttempt()
            telegramPauseOverlay.show(
                delaySeconds = prefs.telegramDelaySeconds,
                todayAttempts = todayAttempts,
                todayCanceled = prefs.telegramTodayCanceled
            )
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

            BlockerPrefs.KEY_TG_PAUSE_ENABLED -> {
                if (!prefs.telegramPauseEnabled && ::telegramPauseOverlay.isInitialized) {
                    telegramPauseOverlay.hide()
                }
            }
        }
    }

    override fun onInterrupt() {
        if (::overlayController.isInitialized) {
            overlayController.hide()
        }
        if (::telegramPauseOverlay.isInitialized) {
            telegramPauseOverlay.hide()
        }
    }

    override fun onDestroy() {
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        if (::prefs.isInitialized) {
            prefs.prefs.unregisterOnSharedPreferenceChangeListener(this)
        }
        if (::overlayController.isInitialized) {
            overlayController.hide()
        }
        if (::telegramPauseOverlay.isInitialized) {
            telegramPauseOverlay.hide()
        }
        if (screenOffReceiverRegistered) {
            try {
                unregisterReceiver(screenOffReceiver)
            } catch (_: Exception) {
                // Ignore if already unregistered
            }
            screenOffReceiverRegistered = false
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

        // Prefer clicking the Home tab when we are on the Shorts tab so YouTube never exits to Launcher.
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

        // If another application dialog/PIP/system shade sits above YouTube, hide the overlay.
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
    }
}
