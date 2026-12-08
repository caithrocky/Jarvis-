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
 * Translucent, zero-history trampoline Activity used when toggling the System Quick Settings Tile
 * or tap-to-resume notification while ZYRAX is closed.
 *
 * Holds brief resumed foreground focus until JarvisVoiceService enters foreground with
 * FOREGROUND_SERVICE_TYPE_MICROPHONE and starts continuous wake-word detection cleanly.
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
        val fromQuickTile = intent?.getBooleanExtra(EXTRA_FROM_QUICK_TILE, false) == true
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
            app.commandCoordinator.attachVoiceEngineCallbacks()
            runCatching { app.preferencesRepository.setWakeWordEnabled(true) }
            if (app.voiceEngine.isMuted.value) {
                app.voiceEngine.setMuted(false)
            }
            JarvisVoiceService.start(
                context = this@QuickListenActivationActivity,
                allowFromResumedActivity = true,
                fromQuickTile = fromQuickTile
            )

            // Hold translucent focus until JarvisVoiceService enters foreground and starts wake loop
            var waitedMs = 0L
            while ((!JarvisVoiceService.isServiceRunning ||
                    app.voiceEngine.phase.value == VoicePipelinePhase.STOPPED) &&
                waitedMs < 1_200L
            ) {
                delay(30L)
                waitedMs += 30L
            }
            if (JarvisVoiceService.isServiceRunning) {
                app.voiceEngine.ensureAlwaysListeningStandby()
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
        const val EXTRA_FROM_QUICK_TILE = "extra_from_quick_tile"
    }
}
