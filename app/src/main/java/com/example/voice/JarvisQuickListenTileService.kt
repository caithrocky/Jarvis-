package com.example.voice

import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.example.JarvisApplication
import com.example.R
import com.example.assistant.AccessibilityDiagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * System Quick Settings Tile (`ZYRAX Listen`).
 * Truthfully reflects whether ZYRAX's live wake-word listener is active or stopped,
 * always stops both voice + non-pinned orb overlays when disabled, and launches via
 * a transparent foreground trampoline when enabled from closed-app state so Android
 * 11–16 grants full foreground microphone eligibility.
 */
@RequiresApi(Build.VERSION_CODES.N)
class JarvisQuickListenTileService : TileService() {

    private val tileScope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.Main.immediate +
            AccessibilityDiagnostics.coroutineExceptionHandler("JarvisQuickListenTileService", affectsAccessibilityHealth = false)
    )

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTileFromState()
    }

    override fun onStartListening() {
        super.onStartListening()
        refreshTileFromState()
    }

    override fun onClick() {
        super.onClick()
        val app = application as? JarvisApplication ?: return
        val tileWasShowingActive = qsTile?.state == Tile.STATE_ACTIVE
        tileScope.launch {
            val prefsEnabled = runCatching {
                app.preferencesRepository.settingsFlow.first().wakeWordEnabled
            }.getOrDefault(false)
            val hasMic = app.voiceEngine.hasMicPermission()
            val isListeningLive = isLiveListening(app)

            // Treat as disable if live OR if prefs+tile both appeared active to user
            val shouldDisable = isListeningLive || (prefsEnabled && tileWasShowingActive)

            if (shouldDisable) {
                runCatching { app.preferencesRepository.setWakeWordEnabled(false) }
                app.voiceEngine.stopAllListening()
                JarvisVoiceService.stop(this@JarvisQuickListenTileService)
                if (!app.commandCoordinator.manualOrbPinned) {
                    JarvisFloatingOrbService.stop(this@JarvisQuickListenTileService)
                }
                JarvisVoiceService.suppressOrbAutoStart = true
                applyTileVisual(
                    state = Tile.STATE_INACTIVE,
                    subtitle = getString(R.string.quick_tile_subtitle_off)
                )
            } else {
                JarvisVoiceService.suppressOrbAutoStart = false
                val activateAction = Runnable {
                    tileScope.launch {
                        if (!hasMic) {
                            launchTrampolineAndCollapse(needsMicPermission = true)
                            return@launch
                        }
                        runCatching { app.preferencesRepository.setWakeWordEnabled(true) }
                        if (app.voiceEngine.isMuted.value) {
                            app.voiceEngine.setMuted(false)
                        }
                        app.commandCoordinator.attachVoiceEngineCallbacks()

                        if (app.commandCoordinator.isAppInForeground) {
                            JarvisVoiceService.start(
                                this@JarvisQuickListenTileService,
                                allowFromResumedActivity = true,
                                fromQuickTile = true
                            )
                            applyTileVisual(
                                state = Tile.STATE_ACTIVE,
                                subtitle = getString(R.string.quick_tile_subtitle_on)
                            )
                        } else {
                            // Launch translucent resumed activity across all OEMs / Android versions
                            // so Android grants while-in-use microphone FGS privileges reliably.
                            launchTrampolineAndCollapse(needsMicPermission = false)
                        }
                    }
                }
                if (isLocked) {
                    runCatching { unlockAndRun(activateAction) }
                        .onFailure { activateAction.run() }
                } else {
                    activateAction.run()
                }
            }
        }
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    private fun isLiveListening(app: JarvisApplication): Boolean {
        return JarvisVoiceService.isServiceRunning &&
            !app.voiceEngine.isMuted.value &&
            app.voiceEngine.phase.value != VoicePipelinePhase.STOPPED
    }

    private fun refreshTileFromState() {
        val app = application as? JarvisApplication ?: return
        tileScope.launch {
            val prefsEnabled = runCatching {
                app.preferencesRepository.settingsFlow.first().wakeWordEnabled
            }.getOrDefault(false)
            val hasMic = app.voiceEngine.hasMicPermission()
            val isMuted = app.voiceEngine.isMuted.value
            val isListeningLive = isLiveListening(app)

            val (targetState, subtitle) = when {
                !hasMic -> Tile.STATE_INACTIVE to getString(R.string.quick_tile_subtitle_no_mic)
                isMuted -> Tile.STATE_INACTIVE to getString(R.string.quick_tile_subtitle_muted)
                isListeningLive -> Tile.STATE_ACTIVE to getString(R.string.quick_tile_subtitle_on)
                prefsEnabled -> Tile.STATE_INACTIVE to getString(R.string.quick_tile_subtitle_resume)
                else -> Tile.STATE_INACTIVE to getString(R.string.quick_tile_subtitle_off)
            }
            applyTileVisual(targetState, subtitle)
        }
    }

    private fun applyTileVisual(state: Int, subtitle: String) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.quick_tile_label)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_zyrax_tile)
        tile.state = state
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        runCatching { tile.updateTile() }
    }

    private fun launchTrampolineAndCollapse(needsMicPermission: Boolean) {
        val intent = Intent(this, QuickListenActivationActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra(QuickListenActivationActivity.EXTRA_NEEDS_MIC, needsMicPermission)
            putExtra(QuickListenActivationActivity.EXTRA_FROM_QUICK_TILE, true)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    9411,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }.onFailure { err ->
            AccessibilityDiagnostics.recordNonFatalError(
                "QuickTile.startActivityAndCollapse",
                err,
                this,
                affectsAccessibilityHealth = false
            )
            runCatching { startActivity(intent) }
        }
    }

    companion object {
        fun syncTileState(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            val appCtx = context.applicationContext ?: context
            runCatching {
                requestListeningState(
                    appCtx,
                    ComponentName(appCtx, JarvisQuickListenTileService::class.java)
                )
            }
        }

        fun requestAddTileToSystem(
            context: Context,
            onOutcome: (String) -> Unit
        ) {
            val appCtx = context.applicationContext ?: context
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val sbm = context.getSystemService(StatusBarManager::class.java)
                if (sbm == null) {
                    onOutcome("Quick Settings manager unavailable — edit Quick Settings manually to add \"ZYRAX Listen\".")
                    return
                }
                val component = ComponentName(appCtx, JarvisQuickListenTileService::class.java)
                val label = appCtx.getString(R.string.quick_tile_label)
                val icon = Icon.createWithResource(appCtx, R.drawable.ic_zyrax_tile)
                runCatching {
                    sbm.requestAddTileService(
                        component,
                        label,
                        icon,
                        context.mainExecutor
                    ) { resultCode ->
                        val msg = when (resultCode) {
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED ->
                                "ZYRAX Listen added to your Quick Settings! Toggle it anytime even when ZYRAX is closed."
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                                "ZYRAX Listen Quick Tile is already in your Quick Settings panel, Sir."
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED ->
                                "Tile not added — you can add \"ZYRAX Listen\" anytime via Quick Settings Edit."
                            else ->
                                "Quick Settings tile request finished (code $resultCode)."
                        }
                        onOutcome(msg)
                    }
                }.onFailure {
                    onOutcome("Swipe down twice -> Edit Quick Settings -> drag \"ZYRAX Listen\" into active tiles.")
                }
            } else {
                onOutcome("Swipe down twice from the top of your screen, tap Edit, and drag \"ZYRAX Listen\" into Quick Settings.")
            }
        }
    }
}
