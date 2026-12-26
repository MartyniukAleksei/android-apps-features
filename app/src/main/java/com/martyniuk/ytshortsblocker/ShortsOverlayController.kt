package com.martyniuk.ytshortsblocker

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.abs

/**
 * Displays a TYPE_ACCESSIBILITY_OVERLAY directly over YouTube's Shorts bottom-tab button.
 * Requires no SYSTEM_ALERT_WINDOW permission because it runs inside the AccessibilityService.
 */
class ShortsOverlayController(
    private val context: Context,
    private val onBlockedTap: () -> Unit
) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var overlayView: FrameLayout? = null
    private var iconView: ImageView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var lastTargetRect: Rect? = null
    private var currentStyle: OverlayStyle? = null
    private var isShowing = false

    // Self-calibrated Y offset for OEM ROMs that shift FLAG_LAYOUT_IN_SCREEN by statusBarHeight.
    private var calibratedYOffset: Int = 0
    private var calibratedForRect: Rect? = null

    fun showOrUpdate(targetRect: Rect, style: OverlayStyle, hapticEnabled: Boolean) {
        if (targetRect.width() <= 0 || targetRect.height() <= 0) {
            hide()
            return
        }

        val view = overlayView ?: createOverlayView().also { overlayView = it }
        view.setOnClickListener {
            if (hapticEnabled) {
                val feedback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    HapticFeedbackConstants.REJECT
                } else {
                    HapticFeedbackConstants.VIRTUAL_KEY
                }
                it.performHapticFeedback(feedback)
            }
            onBlockedTap()
        }

        if (currentStyle != style) {
            applyStyle(view, style)
            currentStyle = style
        }

        val params = layoutParams ?: createLayoutParams(targetRect).also { layoutParams = it }
        val desiredX = targetRect.left
        val desiredY = targetRect.top - calibratedYOffset
        val desiredW = targetRect.width()
        val desiredH = targetRect.height()

        val boundsChanged = lastTargetRect != targetRect ||
            params.x != desiredX ||
            params.y != desiredY ||
            params.width != desiredW ||
            params.height != desiredH

        params.x = desiredX
        params.y = desiredY
        params.width = desiredW
        params.height = desiredH

        try {
            if (!isShowing) {
                windowManager.addView(view, params)
                isShowing = true
                lastTargetRect = Rect(targetRect)
                scheduleOffsetCalibration(view, Rect(targetRect))
            } else if (boundsChanged) {
                windowManager.updateViewLayout(view, params)
                lastTargetRect = Rect(targetRect)
                scheduleOffsetCalibration(view, Rect(targetRect))
            }
        } catch (_: Exception) {
            hide()
        }
    }

    fun hide() {
        val view = overlayView ?: return
        if (!isShowing) return
        try {
            windowManager.removeViewImmediate(view)
        } catch (_: Exception) {
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
                // Already detached
            }
        } finally {
            isShowing = false
            lastTargetRect = null
        }
    }

    fun resetCalibration() {
        calibratedYOffset = 0
        calibratedForRect = null
    }

    fun refreshThemeStyle(style: OverlayStyle) {
        val view = overlayView ?: return
        applyStyle(view, style)
        currentStyle = style
    }

    private fun createOverlayView(): FrameLayout {
        val container = FrameLayout(context).apply {
            isClickable = true
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            contentDescription = null
        }

        val iconSizePx = (22 * context.resources.displayMetrics.density).toInt()
        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_block_shorts)
            layoutParams = FrameLayout.LayoutParams(iconSizePx, iconSizePx, Gravity.CENTER)
            visibility = View.GONE
        }
        container.addView(icon)
        iconView = icon
        return container
    }

    private fun createLayoutParams(targetRect: Rect): WindowManager.LayoutParams {
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        return WindowManager.LayoutParams(
            targetRect.width(),
            targetRect.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = targetRect.left
            y = targetRect.top - calibratedYOffset
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun applyStyle(view: FrameLayout, style: OverlayStyle) {
        val isDark = (context.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        when (style) {
            OverlayStyle.HIDE_SOLID -> {
                // Matches YouTube's bottom pivot_bar background in dark (#0F0F0F) and light (#FFFFFF) themes.
                view.setBackgroundColor(if (isDark) Color.parseColor("#0F0F0F") else Color.WHITE)
                iconView?.visibility = View.GONE
            }

            OverlayStyle.LOCKED_BADGE -> {
                view.setBackgroundColor(
                    if (isDark) Color.parseColor("#E6121212") else Color.parseColor("#E6F4F4F4")
                )
                iconView?.apply {
                    visibility = View.VISIBLE
                    setColorFilter(
                        if (isDark) Color.parseColor("#9E9E9E") else Color.parseColor("#616161")
                    )
                }
            }

            OverlayStyle.INVISIBLE -> {
                view.setBackgroundColor(Color.TRANSPARENT)
                iconView?.visibility = View.GONE
            }
        }
    }

    private fun scheduleOffsetCalibration(view: FrameLayout, targetRect: Rect) {
        if (calibratedForRect == targetRect) return
        view.post {
            if (!isShowing || lastTargetRect != targetRect) return@post
            val params = layoutParams ?: return@post
            val loc = IntArray(2)
            view.getLocationOnScreen(loc)
            val deltaY = loc[1] - targetRect.top
            if (abs(deltaY) in 1..220) {
                calibratedYOffset += deltaY
                calibratedForRect = Rect(targetRect)
                params.y = targetRect.top - calibratedYOffset
                try {
                    windowManager.updateViewLayout(view, params)
                } catch (_: Exception) {
                    // Ignore if detached mid-post
                }
            } else {
                calibratedForRect = Rect(targetRect)
            }
        }
    }
}
