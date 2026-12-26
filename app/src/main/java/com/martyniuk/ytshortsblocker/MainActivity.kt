package com.martyniuk.ytshortsblocker

import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.martyniuk.ytshortsblocker.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity(), SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: BlockerPrefs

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
        runOnUiThread { refreshStats() }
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
        binding.tvStatusBadge.background.setTint(
            ContextCompat.getColor(
                this,
                if (active) R.color.status_active_bg else R.color.status_inactive_bg
            )
        )

        binding.tvStatusHint.text = getString(
            if (active) R.string.status_hint_active else R.string.status_hint_inactive
        )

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

    private fun updateOverlayControlsEnabled(enabled: Boolean) {
        binding.radioStyleSolid.isEnabled = enabled
        binding.radioStyleBadge.isEnabled = enabled
        binding.radioStyleInvisible.isEnabled = enabled
        binding.switchHaptic.isEnabled = enabled
    }

    private fun refreshStats() {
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
