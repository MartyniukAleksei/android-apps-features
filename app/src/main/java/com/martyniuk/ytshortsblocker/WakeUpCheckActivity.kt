package com.martyniuk.ytshortsblocker

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.martyniuk.ytshortsblocker.databinding.ActivityWakeupCheckBinding

class WakeUpCheckActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWakeupCheckBinding

    private val stateListener: (WakeUpCheckState) -> Unit = { state ->
        runOnUiThread { renderState(state) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        configureLockScreenDisplay()

        binding = ActivityWakeupCheckBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Prevent accidental swipe-back dismissal without explicitly confirming awake.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Intentionally disabled until user taps "Я не сплю!"
            }
        })

        binding.btnConfirmAwake.setOnClickListener {
            confirmAwake()
        }
    }

    override fun onStart() {
        super.onStart()
        WakeUpCheckService.addStateListener(stateListener)
    }

    override fun onStop() {
        WakeUpCheckService.removeStateListener(stateListener)
        super.onStop()
    }

    private fun configureLockScreenDisplay() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            km.requestDismissKeyguard(this, null)
        }
    }

    private fun renderState(state: WakeUpCheckState) {
        if (!state.active) {
            finish()
            return
        }

        if (state.sirenRinging) {
            binding.wakeUpRoot.setBackgroundColor(Color.parseColor("#3B0A0A"))
            binding.tvWakeUpBadge.text = getString(R.string.wakeup_badge_alarm)
            binding.tvWakeUpBadge.setTextColor(Color.parseColor("#FCA5A5"))
            binding.tvWakeUpCountdown.text = "!"
            binding.tvWakeUpTitle.text = getString(R.string.wakeup_alarm_title)
            binding.tvWakeUpSubtitle.text = getString(R.string.wakeup_alarm_subtitle)
            binding.btnConfirmAwake.text = getString(R.string.wakeup_btn_stop_alarm)
        } else {
            binding.wakeUpRoot.setBackgroundColor(Color.parseColor("#0B1220"))
            binding.tvWakeUpBadge.text = getString(R.string.wakeup_badge_gentle)
            binding.tvWakeUpBadge.setTextColor(Color.parseColor("#FBBF24"))
            binding.tvWakeUpCountdown.text = state.secondsUntilSiren.toString()
            binding.tvWakeUpTitle.text = getString(R.string.wakeup_gentle_title)
            binding.tvWakeUpSubtitle.text = getString(R.string.wakeup_gentle_subtitle)
            binding.btnConfirmAwake.text = getString(R.string.wakeup_btn_awake)
        }
    }

    private fun confirmAwake() {
        val stopIntent = Intent(this, WakeUpCheckService::class.java).apply {
            action = WakeUpCheckService.ACTION_CONFIRM_AWAKE
        }
        startService(stopIntent)

        val prefs = BlockerPrefs(this)
        val remaining = prefs.morningFocusRemainingMinutes()
        val msg = if (remaining > 0) {
            getString(R.string.wakeup_confirmed_with_focus, remaining)
        } else {
            getString(R.string.wakeup_confirmed_toast)
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        finish()
    }
}
