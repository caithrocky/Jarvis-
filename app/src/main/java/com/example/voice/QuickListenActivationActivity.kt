package com.example.voice

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.JarvisApplication
import com.example.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Translucent, zero-history trampoline Activity used exclusively when toggling the
 * System Quick Settings Tile or tap-to-resume notification while ZYRAX is closed.
 *
 * Satisfies Android 14–16 (targetSdk 36) `while-in-use` eligibility for starting
 * `FOREGROUND_SERVICE_TYPE_MICROPHONE`, then finishes invisibly so the user stays
 * right where they were while ZYRAX keeps listening in the background.
 */
class QuickListenActivationActivity : ComponentActivity() {

    private var activationStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    override fun onResume() {
        super.onResume()
        if (activationStarted) return
        activationStarted = true

        val app = application as? JarvisApplication
        if (app == null) {
            finish()
            return
        }

        val needsMicFlag = intent?.getBooleanExtra(EXTRA_NEEDS_MIC, false) == true
        if (needsMicFlag || !app.voiceEngine.hasMicPermission()) {
            val mainIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_REQUEST_MIC_FROM_TILE, true)
            }
            startActivity(mainIntent)
            finish()
            return
        }

        lifecycleScope.launch {
            runCatching { app.preferencesRepository.setWakeWordEnabled(true) }
            if (app.voiceEngine.isMuted.value) {
                app.voiceEngine.setMuted(false)
            }
            JarvisVoiceService.start(this@QuickListenActivationActivity, allowFromResumedActivity = true)

            // Hold translucent focus briefly until JarvisVoiceService enters foreground cleanly
            var waitedMs = 0L
            while (!JarvisVoiceService.isServiceRunning && waitedMs < 480L) {
                delay(30L)
                waitedMs += 30L
            }
            JarvisQuickListenTileService.syncTileState(this@QuickListenActivationActivity)
            finish()
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }
    }

    companion object {
        const val EXTRA_NEEDS_MIC = "extra_needs_mic"
    }
}
