package com.martyniuk.ytshortsblocker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.CountDownTimer
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import kotlin.math.ceil

data class WakeUpCheckState(
    val active: Boolean,
    val secondsUntilSiren: Int,
    val sirenRinging: Boolean
)

/**
 * Foreground service driving the 5-minute Wake-Up Check:
 * - Phase 1 (60s): gentle pulsing vibration + full-screen check UI ("Ты точно не спишь?").
 * - Phase 2 (after 60s): loud ALARM-stream ringtone + intense vibration until confirmed.
 */
class WakeUpCheckService : Service() {

    private var countDownTimer: CountDownTimer? = null
    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var isRunningCheck = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONFIRM_AWAKE -> {
                stopCheckAndShutdown()
                return START_NOT_STICKY
            }

            ACTION_START_CHECK, null -> {
                if (!isRunningCheck) {
                    startWakeUpCheck()
                } else {
                    bringActivityToFront()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startWakeUpCheck() {
        isRunningCheck = true
        ensureNotificationChannel()

        val notification = buildNotification(sirenRinging = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        updateState(
            WakeUpCheckState(
                active = true,
                secondsUntilSiren = GENTLE_PHASE_SECONDS,
                sirenRinging = false
            )
        )

        startGentleVibration()
        bringActivityToFront()

        countDownTimer?.cancel()
        countDownTimer = object : CountDownTimer(GENTLE_PHASE_SECONDS * 1_000L, 500L) {
            override fun onTick(millisUntilFinished: Long) {
                val secsLeft = ceil(millisUntilFinished / 1000.0).toInt().coerceAtLeast(1)
                updateState(
                    WakeUpCheckState(
                        active = true,
                        secondsUntilSiren = secsLeft,
                        sirenRinging = false
                    )
                )
            }

            override fun onFinish() {
                escalateToLoudAlarm()
            }
        }.start()
    }

    private fun escalateToLoudAlarm() {
        updateState(
            WakeUpCheckState(
                active = true,
                secondsUntilSiren = 0,
                sirenRinging = true
            )
        )

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(sirenRinging = true))

        startUrgentVibration()
        startAlarmAudio()
        bringActivityToFront()
    }

    private fun bringActivityToFront() {
        val activityIntent = Intent(this, WakeUpCheckActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            )
        }
        try {
            // If AccessibilityService is active, launching via it bypasses Android 10+ BAL restrictions.
            val launchedByA11y = ShortsBlockerService.launchActivityIfRunning(activityIntent)
            if (!launchedByA11y) {
                startActivity(activityIntent)
            }
        } catch (_: Exception) {
            // Full-screen notification intent serves as system fallback
        }
    }

    private fun startAlarmAudio() {
        stopAlarmAudio()

        try {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            val targetVol = (maxVol * 0.75f).toInt().coerceAtLeast(1)
            if (currentVol < targetVol) {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, targetVol, 0)
            }
        } catch (_: Exception) {
            // Do Not Disturb policies may restrict volume change on some devices
        }

        val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: return

        try {
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(applicationContext, alarmUri)
                isLooping = true
                prepare()
                start()
            }
        } catch (_: Exception) {
            stopAlarmAudio()
        }
    }

    private fun stopAlarmAudio() {
        try {
            mediaPlayer?.apply {
                if (isPlaying) stop()
                release()
            }
        } catch (_: Exception) {
            // Ignore cleanup errors
        } finally {
            mediaPlayer = null
        }
    }

    private fun resolveVibrator(): Vibrator {
        vibrator?.let { return it }
        val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            manager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator = v
        return v
    }

    private fun startGentleVibration() {
        try {
            val v = resolveVibrator()
            v.cancel()
            // Gentle pulse every ~3.5 seconds
            val timings = longArrayOf(0L, 280L, 220L, 280L, 3000L)
            val amplitudes = intArrayOf(0, 150, 0, 150, 0)
            v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, 0))
        } catch (_: Exception) {
            // Ignore if device has no vibrator
        }
    }

    private fun startUrgentVibration() {
        try {
            val v = resolveVibrator()
            v.cancel()
            val timings = longArrayOf(0L, 600L, 250L, 600L, 250L)
            val amplitudes = intArrayOf(0, 255, 0, 255, 0)
            v.vibrate(VibrationEffect.createWaveform(timings, amplitudes, 0))
        } catch (_: Exception) {
            // Ignore
        }
    }

    private fun stopVibration() {
        try {
            vibrator?.cancel()
        } catch (_: Exception) {
            // Ignore
        }
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.wakeup_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.wakeup_channel_desc)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
            setSound(null, null) // We play controlled MediaPlayer audio only after 60s
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(sirenRinging: Boolean): Notification {
        val fullScreenIntent = Intent(this, WakeUpCheckActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this,
            5101,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val confirmIntent = Intent(this, WakeUpCheckService::class.java).apply {
            action = ACTION_CONFIRM_AWAKE
        }
        val confirmPendingIntent = PendingIntent.getService(
            this,
            5102,
            confirmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = getString(
            if (sirenRinging) R.string.wakeup_alarm_title else R.string.wakeup_gentle_title
        )
        val text = getString(
            if (sirenRinging) R.string.wakeup_alarm_subtitle else R.string.wakeup_gentle_subtitle
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_block_shorts)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setContentIntent(fullScreenPendingIntent)
            .addAction(0, getString(R.string.wakeup_btn_awake), confirmPendingIntent)
            .build()
    }

    private fun stopCheckAndShutdown() {
        countDownTimer?.cancel()
        countDownTimer = null
        stopAlarmAudio()
        stopVibration()
        isRunningCheck = false
        updateState(WakeUpCheckState(active = false, secondsUntilSiren = 0, sirenRinging = false))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        countDownTimer?.cancel()
        stopAlarmAudio()
        stopVibration()
        isRunningCheck = false
        updateState(WakeUpCheckState(active = false, secondsUntilSiren = 0, sirenRinging = false))
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_CHECK = "com.martyniuk.ytshortsblocker.ACTION_START_WAKEUP_CHECK"
        const val ACTION_CONFIRM_AWAKE = "com.martyniuk.ytshortsblocker.ACTION_CONFIRM_AWAKE"
        private const val CHANNEL_ID = "wakeup_check_channel_v1"
        private const val NOTIFICATION_ID = 4201
        const val GENTLE_PHASE_SECONDS = 60

        @Volatile
        var currentState: WakeUpCheckState =
            WakeUpCheckState(active = false, secondsUntilSiren = 0, sirenRinging = false)
            private set

        private val listeners = mutableSetOf<(WakeUpCheckState) -> Unit>()

        fun addStateListener(listener: (WakeUpCheckState) -> Unit) {
            synchronized(listeners) {
                listeners.add(listener)
            }
            listener(currentState)
        }

        fun removeStateListener(listener: (WakeUpCheckState) -> Unit) {
            synchronized(listeners) {
                listeners.remove(listener)
            }
        }

        private fun updateState(newState: WakeUpCheckState) {
            currentState = newState
            val snapshot = synchronized(listeners) { listeners.toList() }
            for (listener in snapshot) {
                listener(newState)
            }
        }
    }
}
