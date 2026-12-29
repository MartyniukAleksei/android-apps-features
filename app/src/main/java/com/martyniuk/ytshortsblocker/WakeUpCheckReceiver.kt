package com.martyniuk.ytshortsblocker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.content.ContextCompat

class WakeUpCheckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != WakeUpCheckScheduler.ACTION_FIRE_WAKEUP_CHECK) return

        val appContext = context.applicationContext
        val prefs = BlockerPrefs(appContext)
        prefs.scheduledWakeUpCheckAtMs = 0L

        // Acquire a brief wake lock so CPU and screen stay awake while foreground service starts.
        try {
            val pm = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "NoShorts:WakeUpCheck"
            )
            wl.acquire(10_000L)
        } catch (_: Exception) {
            // Fallback: Activity turnScreenOn + FullScreenIntent still wake the device
        }

        val serviceIntent = Intent(appContext, WakeUpCheckService::class.java).apply {
            action = WakeUpCheckService.ACTION_START_CHECK
        }
        ContextCompat.startForegroundService(appContext, serviceIntent)
    }
}
