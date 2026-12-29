package com.martyniuk.ytshortsblocker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

object WakeUpCheckScheduler {

    const val ACTION_FIRE_WAKEUP_CHECK = "com.martyniuk.ytshortsblocker.ACTION_FIRE_WAKEUP_CHECK"
    private const val REQUEST_CODE_ALARM = 4101
    private const val REQUEST_CODE_SHOW = 4102

    fun scheduleInMinutes(context: Context, delayMinutes: Int = BlockerPrefs.WAKEUP_CHECK_DELAY_MINUTES): Long {
        return scheduleInMillis(context, delayMinutes * 60_000L)
    }

    fun scheduleInSeconds(context: Context, delaySeconds: Int): Long {
        return scheduleInMillis(context, delaySeconds * 1_000L)
    }

    fun scheduleInMillis(context: Context, delayMs: Long): Long {
        val appContext = context.applicationContext
        val triggerAtMs = System.currentTimeMillis() + delayMs.coerceAtLeast(2_000L)
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val fireIntent = Intent(appContext, WakeUpCheckReceiver::class.java).apply {
            action = ACTION_FIRE_WAKEUP_CHECK
        }
        val firePendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQUEST_CODE_ALARM,
            fireIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val showIntent = Intent(appContext, MainActivity::class.java)
        val showPendingIntent = PendingIntent.getActivity(
            appContext,
            REQUEST_CODE_SHOW,
            showIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Cancel any previous pending wake-up check first
        alarmManager.cancel(firePendingIntent)

        val scheduled = try {
            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                alarmManager.canScheduleExactAlarms()
            } else {
                true
            }
            if (canExact) {
                val clockInfo = AlarmManager.AlarmClockInfo(triggerAtMs, showPendingIntent)
                alarmManager.setAlarmClock(clockInfo, firePendingIntent)
                true
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMs,
                    firePendingIntent
                )
                true
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMs,
                firePendingIntent
            )
            true
        }

        if (scheduled) {
            BlockerPrefs(appContext).scheduledWakeUpCheckAtMs = triggerAtMs
        }
        return triggerAtMs
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val fireIntent = Intent(appContext, WakeUpCheckReceiver::class.java).apply {
            action = ACTION_FIRE_WAKEUP_CHECK
        }
        val firePendingIntent = PendingIntent.getBroadcast(
            appContext,
            REQUEST_CODE_ALARM,
            fireIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(firePendingIntent)
        BlockerPrefs(appContext).scheduledWakeUpCheckAtMs = 0L
    }
}
