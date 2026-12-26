package com.martyniuk.ytshortsblocker

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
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

/**
 * Full-screen mindful delay overlay shown when opening Telegram (inspired by one sec).
 * Uses TYPE_ACCESSIBILITY_OVERLAY so no extra overlay permission is required.
 */
class TelegramPauseOverlayController(
    private val context: Context,
    private val onCloseTelegram: () -> Unit,
    private val onProceedTelegram: () -> Unit
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var overlayView: View? = null
    private var countDownTimer: CountDownTimer? = null
    private var breathAnimator: AnimatorSet? = null

    var isShowing: Boolean = false
        private set

    fun show(
        delaySeconds: Int,
        todayAttempts: Int,
        todayCanceled: Int
    ) {
        if (isShowing) return

        val themedContext = ContextThemeWrapper(context, R.style.Theme_YTShortsBlocker)
        val root = object : FrameLayout(themedContext) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    hide()
                    onCloseTelegram()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }

        val content = LayoutInflater.from(themedContext)
            .inflate(R.layout.overlay_telegram_pause, root, true)

        val breathCircle = content.findViewById<View>(R.id.breathCircleContainer)
        val tvCountdown = content.findViewById<TextView>(R.id.tvCountdown)
        val tvStats = content.findViewById<TextView>(R.id.tvPauseStats)
        val btnClose = content.findViewById<TextView>(R.id.btnCloseTelegram)
        val btnProceed = content.findViewById<TextView>(R.id.btnProceedTelegram)

        tvStats.text = context.getString(
            R.string.tg_pause_stats_format,
            todayAttempts,
            todayCanceled
        )
        tvCountdown.text = delaySeconds.toString()
        btnProceed.isEnabled = false
        btnProceed.alpha = 0.45f
        btnProceed.text = context.getString(R.string.tg_pause_btn_wait, delaySeconds)

        btnClose.setOnClickListener {
            hide()
            onCloseTelegram()
        }

        btnProceed.setOnClickListener {
            if (!btnProceed.isEnabled) return@setOnClickListener
            hide()
            onProceedTelegram()
        }

        val params = createLayoutParams()
        root.alpha = 0f

        try {
            windowManager.addView(root, params)
            overlayView = root
            isShowing = true

            root.animate().alpha(1f).setDuration(220L).start()
            startBreathingAnimation(breathCircle)
            startCountdown(delaySeconds, tvCountdown, btnProceed)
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
                btnProceed.text = context.getString(R.string.tg_pause_btn_proceed)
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
