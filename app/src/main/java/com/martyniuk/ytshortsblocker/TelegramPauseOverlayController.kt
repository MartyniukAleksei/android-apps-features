package com.martyniuk.ytshortsblocker

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.CountDownTimer
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.ceil

data class PauseOverlayConfig(
    val packageName: String,
    val appDisplayName: String,
    val delaySeconds: Int,
    val isMorningMode: Boolean,
    val morningRemainingMinutes: Int,
    val todayAttempts: Int,
    val todayCanceled: Int
)

/**
 * Full-screen mindful delay overlay shown when opening Telegram (normal mode)
 * or Telegram/YouTube/Social apps during the 30-minute Morning Focus mode.
 * Uses TYPE_ACCESSIBILITY_OVERLAY so no extra overlay permission is required.
 */
class TelegramPauseOverlayController(
    private val context: Context,
    private val onCloseApp: (packageName: String) -> Unit,
    private val onProceedApp: (packageName: String) -> Unit
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var overlayView: View? = null
    private var countDownTimer: CountDownTimer? = null
    private var breathAnimator: AnimatorSet? = null

    var isShowing: Boolean = false
        private set

    var activePackageName: String? = null
        private set

    fun show(config: PauseOverlayConfig) {
        if (isShowing) {
            if (activePackageName == config.packageName) return
            hide()
        }

        val themedContext = ContextThemeWrapper(context, R.style.Theme_YTShortsBlocker)
        val root = object : FrameLayout(themedContext) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    val pkg = activePackageName ?: config.packageName
                    hide()
                    onCloseApp(pkg)
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }

        val content = LayoutInflater.from(themedContext)
            .inflate(R.layout.overlay_telegram_pause, root, true)

        val tvBadge = content.findViewById<TextView>(R.id.tvPauseAppBadge)
        val breathCircle = content.findViewById<View>(R.id.breathCircleContainer)
        val tvCountdown = content.findViewById<TextView>(R.id.tvCountdown)
        val tvTitle = content.findViewById<TextView>(R.id.tvPauseTitle)
        val tvSubtitle = content.findViewById<TextView>(R.id.tvPauseSubtitle)
        val tvStats = content.findViewById<TextView>(R.id.tvPauseStats)
        val btnClose = content.findViewById<TextView>(R.id.btnCloseTelegram)
        val btnProceed = content.findViewById<TextView>(R.id.btnProceedTelegram)

        if (config.isMorningMode) {
            tvBadge.text = context.getString(
                R.string.morning_pause_badge,
                config.appDisplayName.uppercase()
            )
            tvBadge.setTextColor(Color.parseColor("#FBBF24"))
            tvTitle.text = context.getString(R.string.morning_pause_title)
            tvSubtitle.text = context.getString(R.string.morning_pause_subtitle)
            tvStats.text = context.getString(
                R.string.morning_pause_remaining,
                config.morningRemainingMinutes
            )
        } else {
            tvBadge.text = config.appDisplayName.uppercase()
            tvBadge.setTextColor(Color.parseColor("#7DD3FC"))
            tvTitle.text = context.getString(R.string.tg_pause_title)
            tvSubtitle.text = context.getString(R.string.tg_pause_subtitle)
            tvStats.text = context.getString(
                R.string.tg_pause_stats_format,
                config.todayAttempts,
                config.todayCanceled
            )
        }

        btnClose.text = context.getString(R.string.pause_btn_close_app, config.appDisplayName)
        tvCountdown.text = config.delaySeconds.toString()
        btnProceed.isEnabled = false
        btnProceed.alpha = 0.45f
        btnProceed.text = context.getString(R.string.tg_pause_btn_wait, config.delaySeconds)

        btnClose.setOnClickListener {
            val pkg = activePackageName ?: config.packageName
            hide()
            onCloseApp(pkg)
        }

        btnProceed.setOnClickListener {
            if (!btnProceed.isEnabled) return@setOnClickListener
            val pkg = activePackageName ?: config.packageName
            hide()
            onProceedApp(pkg)
        }

        val params = createLayoutParams()
        root.alpha = 0f

        try {
            windowManager.addView(root, params)
            overlayView = root
            isShowing = true
            activePackageName = config.packageName

            root.animate().alpha(1f).setDuration(220L).start()
            startBreathingAnimation(breathCircle)
            startCountdown(config.delaySeconds, config.appDisplayName, tvCountdown, btnProceed)
        } catch (_: Exception) {
            hide()
        }
    }

    fun hide() {
        countDownTimer?.cancel()
        countDownTimer = null

        breathAnimator?.cancel()
        breathAnimator = null

        val view = overlayView
        overlayView = null
        if (view != null && isShowing) {
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Exception) {
                try {
                    windowManager.removeView(view)
                } catch (_: Exception) {
                    // Already detached
                }
            }
        }
        isShowing = false
        activePackageName = null
    }

    private fun startBreathingAnimation(target: View) {
        val scaleX = ObjectAnimator.ofFloat(target, View.SCALE_X, 0.94f, 1.07f).apply {
            duration = 2200L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        val scaleY = ObjectAnimator.ofFloat(target, View.SCALE_Y, 0.94f, 1.07f).apply {
            duration = 2200L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
        }
        breathAnimator = AnimatorSet().apply {
            playTogether(scaleX, scaleY)
            start()
        }
    }

    private fun startCountdown(
        delaySeconds: Int,
        appDisplayName: String,
        tvCountdown: TextView,
        btnProceed: TextView
    ) {
        val totalMs = delaySeconds * 1000L
        countDownTimer = object : CountDownTimer(totalMs, 250L) {
            override fun onTick(millisUntilFinished: Long) {
                val secsLeft = ceil(millisUntilFinished / 1000.0).toInt().coerceAtLeast(1)
                tvCountdown.text = secsLeft.toString()
                btnProceed.text = context.getString(R.string.tg_pause_btn_wait, secsLeft)
            }

            override fun onFinish() {
                tvCountdown.text = "✓"
                btnProceed.isEnabled = true
                btnProceed.alpha = 1f
                btnProceed.text = context.getString(R.string.pause_btn_proceed_app, appDisplayName)
            }
        }.start()
    }

    private fun createLayoutParams(): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }
}
