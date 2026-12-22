package com.example.voice

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import com.example.JarvisApplication
import com.example.assistant.AccessibilityDiagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class JarvisVoiceService : Service() {

    private val serviceScope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.Main.immediate +
            AccessibilityDiagnostics.coroutineExceptionHandler("JarvisVoiceService", affectsAccessibilityHealth = false)
    )
    private var sleepAudioWakeLock: PowerManager.WakeLock? = null
    private var muteObserverJob: kotlinx.coroutines.Job? = null

    override fun onCreate() {
        super.onCreate()
        AccessibilityDiagnostics.installUncaughtExceptionReporter(applicationContext ?: this)
        JarvisNotificationHelper.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? JarvisApplication
        if (app == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            isServiceRunning = false
            suppressOrbAutoStart = true
            releaseSleepWakeLock()
            serviceScope.launch {
                runCatching { app.preferencesRepository.setWakeWordEnabled(false) }
            }
            runCatching { app.voiceEngine.stopAllListening() }
            if (!app.commandCoordinator.manualOrbPinned) {
                runCatching { JarvisFloatingOrbService.stop(this) }
            }
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            JarvisQuickListenTileService.syncTileState(this)
            stopSelf()
            return START_NOT_STICKY
        }

        val hasExemption = hasBackgroundMicFgsExemption(this)
        val statusText = if (hasExemption) {
            "Closed-app wake active — say \"Hey ZYRAX\" anytime"
        } else {
            "Say \"Hey ZYRAX\" • Set Default Assistant for closed-app wake"
        }
        val notification = JarvisNotificationHelper.buildVoiceForegroundNotification(this, statusText)
        val foregroundStarted = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    JarvisNotificationHelper.VOICE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(JarvisNotificationHelper.VOICE_NOTIFICATION_ID, notification)
            }
            true
        }.onFailure { err ->
            // On Android 14+ (API 34+), launching a microphone FGS from background/boot throws ForegroundServiceStartNotAllowedException.
            // Stop cleanly rather than crashing the shared process hosting JarvisAccessibilityService.
            AccessibilityDiagnostics.recordNonFatalError(
                "JarvisVoiceService.startForeground",
                err,
                this,
                affectsAccessibilityHealth = false
            )
        }.getOrDefault(false)

        if (!foregroundStarted) {
            isServiceRunning = false
            releaseSleepWakeLock()
            runCatching { JarvisNotificationHelper.postResumeListenerNotification(this) }
            JarvisQuickListenTileService.syncTileState(this)
            stopSelf()
            return START_NOT_STICKY
        }

        isServiceRunning = true
        app.commandCoordinator.attachVoiceEngineCallbacks()
        app.voiceEngine.startAlwaysOnWakeWordLoop()
        syncSleepWakeLock(app)
        JarvisQuickListenTileService.syncTileState(this)

        // Keep a single mute observer active so repeated starts never stack duplicate collectors
        if (muteObserverJob?.isActive != true) {
            muteObserverJob = serviceScope.launch {
                app.voiceEngine.isMuted.collectLatest { muted ->
                    if (muted) releaseSleepWakeLock() else acquireSleepWakeLock()
                }
            }
        }

        val fromQuickTile = intent?.getBooleanExtra(EXTRA_FROM_QUICK_TILE, false) == true
        if (!fromQuickTile && !suppressOrbAutoStart) {
            // Ensure Mini Orb overlay daemon stands ready in collapsed standby when app is closed & permission granted
            serviceScope.launch {
                val s = runCatching { app.preferencesRepository.settingsFlow.first() }.getOrNull()
                if (s != null &&
                    s.wakeWordEnabled &&
                    s.floatingOrbEnabled &&
                    !suppressOrbAutoStart &&
                    !app.commandCoordinator.isAppInForeground &&
                    Settings.canDrawOverlays(this@JarvisVoiceService)
                ) {
                    runCatching {
                        JarvisFloatingOrbService.start(this@JarvisVoiceService, expandBubble = false)
                    }
                }
            }
        }
        return START_STICKY
    }

    private fun syncSleepWakeLock(app: JarvisApplication) {
        if (!app.voiceEngine.isMuted.value && app.voiceEngine.hasMicPermission()) {
            acquireSleepWakeLock()
        } else {
            releaseSleepWakeLock()
        }
    }

    private fun acquireSleepWakeLock() {
        val current = sleepAudioWakeLock
        if (current != null && current.isHeld) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        runCatching {
            val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JarvisAI::SleepAudioWakeLock").apply {
                setReferenceCounted(false)
                acquire()
            }
            sleepAudioWakeLock = lock
        }
    }

    private fun releaseSleepWakeLock() {
        runCatching {
            sleepAudioWakeLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        }
        sleepAudioWakeLock = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val app = application as? JarvisApplication ?: return
        if (!app.voiceEngine.hasMicPermission() || app.voiceEngine.isMuted.value) return
        // On Android 12+ (API 31+), restart in background when ZYRAX holds VoiceInteractionService
        // or unrestricted battery exemption; otherwise post a 1-tap notification to resume cleanly.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBackgroundMicFgsExemption(applicationContext)) {
            runCatching { JarvisNotificationHelper.postResumeListenerNotification(applicationContext) }
            return
        }

        val alarmManager = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val restartIntent = Intent(applicationContext, BootRecoveryReceiver::class.java).apply {
            action = BootRecoveryReceiver.ACTION_RESTART_LISTENER
        }
        val pi = PendingIntent.getBroadcast(
            applicationContext,
            9402,
            restartIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val triggerAt = SystemClock.elapsedRealtime() + 600L
        runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    if (alarmManager.canScheduleExactAlarms()) {
                        alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                    } else {
                        alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                    }
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                }
                else -> {
                    alarmManager.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                }
            }
        }.onFailure {
            runCatching { alarmManager.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi) }
        }
    }

    override fun onDestroy() {
        isServiceRunning = false
        muteObserverJob?.cancel()
        muteObserverJob = null
        releaseSleepWakeLock()
        serviceScope.cancel()
        JarvisQuickListenTileService.syncTileState(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.voice.ACTION_START"
        const val ACTION_STOP = "com.example.voice.ACTION_STOP"
        const val EXTRA_FROM_QUICK_TILE = "extra_from_quick_tile"
        @Volatile
        var suppressOrbAutoStart: Boolean = false

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        fun hasBackgroundMicFgsExemption(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
            if (ZyraxVoiceInteractionService.isBound || ZyraxVoiceInteractionService.isAssistantDefault(context)) {
                return true
            }
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            return pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        }

        fun isProcessForegroundEligible(context: Context? = null): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
            if (context != null && hasBackgroundMicFgsExemption(context)) return true
            val info = android.app.ActivityManager.RunningAppProcessInfo()
            return runCatching {
                android.app.ActivityManager.getMyMemoryState(info)
                info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
            }.getOrDefault(false)
        }

        fun start(
            context: Context,
            allowFromResumedActivity: Boolean = false,
            fromQuickTile: Boolean = false
        ) {
            if (!allowFromResumedActivity && !isProcessForegroundEligible(context)) {
                AccessibilityDiagnostics.recordNonFatalError(
                    "JarvisVoiceService.start",
                    IllegalStateException("Skipped background FGS launch on API ${Build.VERSION.SDK_INT} (needs Default Assistant or Unrestricted Battery)"),
                    context,
                    affectsAccessibilityHealth = false
                )
                runCatching { JarvisNotificationHelper.postResumeListenerNotification(context) }
                return
            }
            val intent = Intent(context, JarvisVoiceService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_FROM_QUICK_TILE, fromQuickTile)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { err ->
                AccessibilityDiagnostics.recordNonFatalError(
                    "JarvisVoiceService.start",
                    err,
                    context,
                    affectsAccessibilityHealth = false
                )
                runCatching { JarvisNotificationHelper.postResumeListenerNotification(context) }
            }
        }

        fun stop(context: Context) {
            isServiceRunning = false
            val intent = Intent(context, JarvisVoiceService::class.java).apply {
                action = ACTION_STOP
            }
            val stopSent = runCatching {
                context.startService(intent)
                true
            }.getOrDefault(false)
            if (!stopSent) {
                runCatching { context.stopService(Intent(context, JarvisVoiceService::class.java)) }
            }
            JarvisQuickListenTileService.syncTileState(context)
        }
    }
}
