package com.martyniuk.ytshortsblocker

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.martyniuk.ytshortsblocker.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: BlockerPrefs

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshMorningSection()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = BlockerPrefs(this)
        bindControls()
    }

    override fun onResume() {
        super.onResume()
        prefs.prefs.registerOnSharedPreferenceChangeListener(this)
        refreshUi()
    }

    override fun onPause() {
        prefs.prefs.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        runOnUiThread {
            refreshStats()
            refreshMorningSection()
        }
    }

    private fun bindControls() {
        binding.btnOpenAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        binding.btnOpenAppInfo.setOnClickListener {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
            startActivity(intent)
        }

        binding.btnOpenYoutube.setOnClickListener {
            val ytIntent = packageManager.getLaunchIntentForPackage(ShortsDetector.YOUTUBE_PACKAGE)
            if (ytIntent != null) {
                startActivity(ytIntent)
            } else {
                Toast.makeText(this, R.string.youtube_not_installed, Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnOpenTelegram.setOnClickListener {
            val tgIntent = TelegramPausePolicy.TELEGRAM_PACKAGES
                .firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }
            if (tgIntent != null) {
                startActivity(tgIntent)
            } else {
                Toast.makeText(this, R.string.telegram_not_installed, Toast.LENGTH_SHORT).show()
            }
        }

        // Morning routine controls
        binding.switchMorningHook.setOnCheckedChangeListener { _, isChecked ->
            prefs.morningAlarmHookEnabled = isChecked
        }

        binding.switchWakeUpCheck.setOnCheckedChangeListener { _, isChecked ->
            prefs.wakeUpCheckEnabled = isChecked
            if (!isChecked) {
                WakeUpCheckScheduler.cancel(this)
            }
            refreshMorningSection()
        }

        binding.switchMorningFocus.setOnCheckedChangeListener { _, isChecked ->
            prefs.morningFocusEnabled = isChecked
            if (!isChecked) {
                prefs.clearMorningFocus()
            }
            refreshMorningSection()
        }

        binding.btnTestWakeUp.setOnClickListener {
            val now = System.currentTimeMillis()
            if (prefs.scheduledWakeUpCheckAtMs > now) {
                WakeUpCheckScheduler.cancel(this)
                Toast.makeText(this, R.string.toast_wakeup_canceled, Toast.LENGTH_SHORT).show()
            } else {
                WakeUpCheckScheduler.scheduleInSeconds(this, 10)
                Toast.makeText(this, R.string.toast_wakeup_test_scheduled, Toast.LENGTH_LONG).show()
            }
            refreshMorningSection()
        }

        binding.btnToggleMorningFocusNow.setOnClickListener {
            if (prefs.isMorningFocusActive()) {
                prefs.clearMorningFocus()
                Toast.makeText(this, R.string.toast_morning_focus_stopped, Toast.LENGTH_SHORT).show()
            } else {
                prefs.morningFocusEnabled = true
                prefs.activateMorningFocus()
                Toast.makeText(this, R.string.toast_morning_focus_started, Toast.LENGTH_SHORT).show()
            }
            refreshMorningSection()
        }

        binding.btnGrantNotifications.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        binding.btnGrantFullScreen.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.fromParts("package", packageName, null)
                }
                startActivity(intent)
            }
        }

        // Telegram mindful pause controls
        binding.switchTelegramPause.setOnCheckedChangeListener { _, isChecked ->
            prefs.telegramPauseEnabled = isChecked
            updateTelegramControlsEnabled(isChecked)
        }

        binding.radioGroupTgDelay.setOnCheckedChangeListener { _, checkedId ->
            val delaySec = when (checkedId) {
                R.id.radioTgDelay5 -> 5
                R.id.radioTgDelay7 -> 7
                R.id.radioTgDelay10 -> 10
                R.id.radioTgDelay15 -> 15
                else -> BlockerPrefs.DEFAULT_TG_DELAY_SECONDS
            }
            prefs.telegramDelaySeconds = delaySec
        }

        // YouTube Shorts controls
        binding.switchOverlay.setOnCheckedChangeListener { _, isChecked ->
            prefs.overlayEnabled = isChecked
            updateOverlayControlsEnabled(isChecked)
        }

        binding.switchAutoExit.setOnCheckedChangeListener { _, isChecked ->
            prefs.autoExitEnabled = isChecked
        }

        binding.switchHaptic.setOnCheckedChangeListener { _, isChecked ->
            prefs.hapticFeedbackEnabled = isChecked
        }

        binding.radioGroupStyle.setOnCheckedChangeListener { _, checkedId ->
            val style = when (checkedId) {
                R.id.radioStyleSolid -> OverlayStyle.HIDE_SOLID
                R.id.radioStyleBadge -> OverlayStyle.LOCKED_BADGE
                R.id.radioStyleInvisible -> OverlayStyle.INVISIBLE
                else -> OverlayStyle.HIDE_SOLID
            }
            prefs.overlayStyle = style
        }

        binding.btnResetStats.setOnClickListener {
            prefs.resetCounters()
            refreshStats()
        }
    }

    private fun refreshUi() {
        val active = isAccessibilityServiceEnabled()

        binding.tvStatusBadge.text = getString(
            if (active) R.string.status_active else R.string.status_inactive
        )
        binding.tvStatusBadge.setTextColor(
            ContextCompat.getColor(
                this,
                if (active) R.color.status_active_text else R.color.status_inactive_text
            )
        )
        binding.tvStatusBadge.background.mutate().setTint(
            ContextCompat.getColor(
                this,
                if (active) R.color.status_active_bg else R.color.status_inactive_bg
            )
        )

        binding.tvStatusHint.text = getString(
            if (active) R.string.status_hint_active else R.string.status_hint_inactive
        )

        // Morning controls state
        refreshMorningSection()

        // Telegram controls state
        binding.switchTelegramPause.isChecked = prefs.telegramPauseEnabled
        updateTelegramControlsEnabled(prefs.telegramPauseEnabled)

        val tgDelayId = when (prefs.telegramDelaySeconds) {
            5 -> R.id.radioTgDelay5
            7 -> R.id.radioTgDelay7
            10 -> R.id.radioTgDelay10
            15 -> R.id.radioTgDelay15
            else -> R.id.radioTgDelay7
        }
        if (binding.radioGroupTgDelay.checkedRadioButtonId != tgDelayId) {
            binding.radioGroupTgDelay.check(tgDelayId)
        }

        // YouTube controls state
        binding.switchOverlay.isChecked = prefs.overlayEnabled
        binding.switchAutoExit.isChecked = prefs.autoExitEnabled
        binding.switchHaptic.isChecked = prefs.hapticFeedbackEnabled
        updateOverlayControlsEnabled(prefs.overlayEnabled)

        val radioId = when (prefs.overlayStyle) {
            OverlayStyle.HIDE_SOLID -> R.id.radioStyleSolid
            OverlayStyle.LOCKED_BADGE -> R.id.radioStyleBadge
            OverlayStyle.INVISIBLE -> R.id.radioStyleInvisible
        }
        if (binding.radioGroupStyle.checkedRadioButtonId != radioId) {
            binding.radioGroupStyle.check(radioId)
        }

        refreshStats()
    }

    private fun refreshMorningSection() {
        binding.switchMorningHook.isChecked = prefs.morningAlarmHookEnabled
        binding.switchWakeUpCheck.isChecked = prefs.wakeUpCheckEnabled
        binding.switchMorningFocus.isChecked = prefs.morningFocusEnabled

        val now = System.currentTimeMillis()
        val focusActive = prefs.isMorningFocusActive(now)
        val remainingMin = prefs.morningFocusRemainingMinutes(now)
        val checkAtMs = prefs.scheduledWakeUpCheckAtMs
        val checkPending = checkAtMs > now
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

        binding.tvMorningStatus.text = when {
            focusActive && checkPending -> getString(
                R.string.morning_status_both_active,
                remainingMin,
                timeFmt.format(Date(checkAtMs))
            )

            focusActive -> getString(R.string.morning_status_focus_active, remainingMin)
            checkPending -> getString(
                R.string.morning_status_check_scheduled,
                timeFmt.format(Date(checkAtMs))
            )

            else -> getString(R.string.morning_status_idle)
        }

        binding.btnTestWakeUp.text = getString(
            if (checkPending) R.string.btn_cancel_wakeup else R.string.btn_test_wakeup
        )
        binding.btnToggleMorningFocusNow.text = getString(
            if (focusActive) R.string.btn_stop_morning_focus else R.string.btn_start_morning_focus
        )

        val needsNotifPerm = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        binding.btnGrantNotifications.visibility = if (needsNotifPerm) View.VISIBLE else View.GONE

        val needsFullScreenPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val canUseFullScreen = nm.canUseFullScreenIntent()
            !canUseFullScreen
        } else {
            false
        }
        binding.btnGrantFullScreen.visibility = if (needsFullScreenPerm) View.VISIBLE else View.GONE
    }

    private fun updateTelegramControlsEnabled(enabled: Boolean) {
        binding.radioTgDelay5.isEnabled = enabled
        binding.radioTgDelay7.isEnabled = enabled
        binding.radioTgDelay10.isEnabled = enabled
        binding.radioTgDelay15.isEnabled = enabled
    }

    private fun updateOverlayControlsEnabled(enabled: Boolean) {
        binding.radioStyleSolid.isEnabled = enabled
        binding.radioStyleBadge.isEnabled = enabled
        binding.radioStyleInvisible.isEnabled = enabled
        binding.switchHaptic.isEnabled = enabled
    }

    private fun refreshStats() {
        binding.tvTgAttempts.text = prefs.telegramTodayAttempts.toString()
        binding.tvTgCanceled.text = prefs.telegramTodayCanceled.toString()
        binding.tvTapCount.text = prefs.blockedTapCount.toString()
        binding.tvOpenCount.text = prefs.blockedOpenCount.toString()

        val rect = prefs.lastDetectedRect
        binding.tvLastRect.text = if (rect.isNotEmpty()) {
            getString(R.string.last_rect_value, rect)
        } else {
            getString(R.string.last_rect_none)
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        if (ShortsBlockerService.isRunning) return true
        val expected = ComponentName(this, ShortsBlockerService::class.java).flattenToString()
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val component = splitter.next()
            if (component.equals(expected, ignoreCase = true)) {
                return true
            }
        }
        return false
    }
}
