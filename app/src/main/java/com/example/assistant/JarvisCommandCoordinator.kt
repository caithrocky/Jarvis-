package com.example.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.data.local.JarvisLocalRepository
import com.example.data.local.JarvisPreferencesRepository
import com.example.data.local.JarvisUserSettings
import com.example.data.local.ScheduledAutomationEntity
import com.example.data.remote.JarvisAiResult
import com.example.data.remote.NewsAndResearchEngine
import com.example.data.remote.NvidiaNimClient
import com.example.data.remote.WebKnowledgeClient
import com.example.domain.model.AiModelOption
import com.example.domain.model.JarvisChoiceActivity
import com.example.domain.model.TaskExecutionProgress
import com.example.domain.model.TaskStage
import com.example.omnicore.OmniCoreRepository
import com.example.omnicore.OmniProdHardwareHealthSecurityEngines
import com.example.omnicore.OmniTradingMemoryEngines
import com.example.plugins.ConnectedPluginConfig
import com.example.plugins.PendingPluginActionDraft
import com.example.plugins.PluginCatalog
import com.example.plugins.PluginConnectionMode
import com.example.plugins.PluginDefinition
import com.example.plugins.PluginExecutionEngine
import com.example.plugins.PluginRepository
import com.example.security.SecureCredentialStore
import com.example.voice.ContextualWakeDetector
import com.example.voice.JarvisFloatingOrbService
import com.example.voice.JarvisVoiceEngine
import com.example.voice.SpeakerMatchState
import com.example.voice.VoiceNaturalnessSanitizer
import com.example.voice.WakeGreetingCatalog
import com.example.voice.WakeGreetingContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import java.util.Locale

private data class StepExecutionRecord(
    val stepNumber: Int,
    val actionName: String,
    val target: String,
    val success: Boolean,
    val detail: String,
    val foregroundPackage: String = ""
)

private data class ContextFetchBundle(
    val indexedMap: String,
    val screenSummary: String?,
    val learnedContext: String?,
    val webResult: com.example.data.remote.WebSearchResult?,
    val history: List<com.example.data.local.ConversationMessageEntity>,
    val memories: List<com.example.data.local.MemoryFactEntity>,
    val rollingSummary: String?,
    val installedAppsSummary: String?,
    val osAssistContextSummary: String?,
    val attachedDocumentSummary: String?,
    val savedMacrosSummary: String?,
    val attachedImageBase64: String? = null,
    val hardwareTelemetry: HardwareTelemetrySnapshot? = null
)

private enum class MessageStage {
    AWAITING_CONTACT_CHOICE,
    AWAITING_MESSAGE_TEXT,
    AWAITING_SEND_CONFIRMATION
}

private data class PendingMessageSession(
    val platform: String,
    val contactQuery: String,
    val selectedContactName: String = "",
    val draftMessage: String = "",
    val stage: MessageStage,
    val candidates: List<ContactCandidateMatch> = emptyList(),
    val postOpenFollowUpTask: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

private data class PendingUnlockSession(
    val createdAtMs: Long = System.currentTimeMillis(),
    val attemptsRemaining: Int = 3
)

private data class PendingInstallSession(
    val appQuery: String,
    val capabilityLabel: String,
    val candidates: List<DiscoveredAppCandidate>,
    val createdAtMs: Long = System.currentTimeMillis()
)

private data class PendingMusicSourceSession(
    val songQuery: String,
    val isRecommendation: Boolean,
    val recommendationIntro: String = "",
    val localApps: List<MusicAppChoice>,
    val onlineApps: List<MusicAppChoice>,
    val createdAtMs: Long = System.currentTimeMillis()
)

private data class DirectCommandOutcome(
    val reply: String,
    val label: String,
    val success: Boolean = true
)

/**
 * Shared command, messaging, autonomous UI agent & AI execution brain used by both
 * MainActivity/ViewModel (Mode A) and the voice-first Floating Mini-Orb plugin (Mode B).
 */
class JarvisCommandCoordinator(
    private val context: Context,
    private val localRepo: JarvisLocalRepository,
    private val prefsRepo: JarvisPreferencesRepository,
    private val credentialStore: SecureCredentialStore,
    private val webClient: WebKnowledgeClient,
    private val nimClient: NvidiaNimClient,
    private val voiceEngine: JarvisVoiceEngine,
    private val deviceLearningEngine: DeviceLearningEngine,
    private val appDiscoveryEngine: AppDiscoveryEngine,
    private val newsEngine: NewsAndResearchEngine,
    private val offlineModelManager: OfflineModelManager? = null,
    private val localLfmEngine: LocalLfmLlmEngine? = null,
    private val pluginRepository: PluginRepository? = null,
    private val pluginExecutionEngine: PluginExecutionEngine? = null,
    private val omniCoreRepository: OmniCoreRepository? = null
) {
    private val scope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.Main.immediate +
            AccessibilityDiagnostics.coroutineExceptionHandler("JarvisCommandCoordinator", affectsAccessibilityHealth = false)
    )

    val sessionManager = AssistantSessionManager()
    val orbLifecycle = OrbLifecycleController(scope)

    @Volatile
    var isAppInForeground: Boolean = false
        private set

    @Volatile
    var manualOrbPinned: Boolean = false

    @Volatile
    private var awaitingWebsiteLinkFor: String? = null

    @Volatile
    private var pendingMessageSession: PendingMessageSession? = null

    @Volatile
    private var lastProactiveAlertAtMs: Long = 0L

    @Volatile
    private var pendingClarificationSession: PendingClarificationSession? = null

    @Volatile
    private var pendingUnlockSession: PendingUnlockSession? = null

    @Volatile
    private var pendingInstallSession: PendingInstallSession? = null

    @Volatile
    private var pendingMusicSession: PendingMusicSourceSession? = null

    @Volatile
    private var pendingPluginConnectSession: Pair<PluginDefinition, Long>? = null

    @Volatile
    private var pendingPluginActionDraft: PendingPluginActionDraft? = null

    private val recentRecommendedTracks = java.util.Collections.synchronizedList(mutableListOf<String>())

    @Volatile
    private var abortRequested: Boolean = false

    @Volatile
    private var lastInteractedContact: String? = null

    @Volatile
    private var torchEnabledState: Boolean = false

    @Volatile
    private var cachedActiveAutomationsCount: Int = 0

    @Volatile
    private var osAssistUrl: String? = null

    @Volatile
    private var osAssistScreenText: String? = null

    @Volatile
    private var osAssistCapturedAtMs: Long = 0L

    @Volatile
    private var pendingAttachedContext: String? = null

    @Volatile
    private var pendingAttachedImageBase64: String? = null

    @Volatile
    private var executingMacroDepth: Int = 0

    private var taskResetJob: Job? = null
    private var activeCommandJob: Job? = null
    private var hudHeadlineClearJob: Job? = null

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _suppressScreenAwakeTemporarily = MutableStateFlow(false)
    val suppressScreenAwakeTemporarily: StateFlow<Boolean> = _suppressScreenAwakeTemporarily.asStateFlow()

    private val _streamingReply = MutableStateFlow("")
    val streamingReply: StateFlow<String> = _streamingReply.asStateFlow()

    private val _lastAssistantReply = MutableStateFlow("Always listening for you, Sir — speak naturally anytime.")
    val lastAssistantReply: StateFlow<String> = _lastAssistantReply.asStateFlow()

    private val _lastUserPrompt = MutableStateFlow("")
    val lastUserPrompt: StateFlow<String> = _lastUserPrompt.asStateFlow()

    private val _aiHudHeadline = MutableStateFlow<String?>(null)
    val aiHudHeadline: StateFlow<String?> = _aiHudHeadline.asStateFlow()

    private val _autonomousStepStatus = MutableStateFlow("")
    val autonomousStepStatus: StateFlow<String> = _autonomousStepStatus.asStateFlow()

    private val _pendingConfirmationSummary = MutableStateFlow<String?>(null)
    val pendingConfirmationSummary: StateFlow<String?> = _pendingConfirmationSummary.asStateFlow()

    private val _rollingSummary = MutableStateFlow("")
    val _rollingSummaryState get() = _rollingSummary
    val rollingSummary: StateFlow<String> = _rollingSummary.asStateFlow()

    private val _attachedContextLabel = MutableStateFlow<String?>(null)
    val attachedContextLabel: StateFlow<String?> = _attachedContextLabel.asStateFlow()

    private val _hardwareTelemetry = MutableStateFlow(HardwareTelemetrySnapshot())
    val hardwareTelemetry: StateFlow<HardwareTelemetrySnapshot> = _hardwareTelemetry.asStateFlow()

    private val _torchEnabled = MutableStateFlow(false)
    val torchEnabled: StateFlow<Boolean> = _torchEnabled.asStateFlow()

    private val _visionAnalysisResult = MutableStateFlow<String?>(null)
    val visionAnalysisResult: StateFlow<String?> = _visionAnalysisResult.asStateFlow()

    private val _isAnalyzingVision = MutableStateFlow(false)
    val isAnalyzingVision: StateFlow<Boolean> = _isAnalyzingVision.asStateFlow()

    val binauralSynth = BinauralAudioSynthEngine()
    val acousticMeter = AcousticMeterEngine()

    private val _gpsHudSnapshot = MutableStateFlow(GpsSensorHudSnapshot())
    val gpsHudSnapshot: StateFlow<GpsSensorHudSnapshot> = _gpsHudSnapshot.asStateFlow()

    private val _councilResult = MutableStateFlow<CouncilDeliberationResult?>(null)
    val councilResult: StateFlow<CouncilDeliberationResult?> = _councilResult.asStateFlow()

    private val _isRunningCouncil = MutableStateFlow(false)
    val isRunningCouncil: StateFlow<Boolean> = _isRunningCouncil.asStateFlow()

    private val _researchDossier = MutableStateFlow<DeepResearchDossier?>(null)
    val researchDossier: StateFlow<DeepResearchDossier?> = _researchDossier.asStateFlow()

    private val _isRunningResearch = MutableStateFlow(false)
    val isRunningResearch: StateFlow<Boolean> = _isRunningResearch.asStateFlow()

    private val _interpreterResult = MutableStateFlow<String?>(null)
    val interpreterResult: StateFlow<String?> = _interpreterResult.asStateFlow()

    private val _isInterpreting = MutableStateFlow(false)
    val isInterpreting: StateFlow<Boolean> = _isInterpreting.asStateFlow()

    private val _taskProgress = MutableStateFlow(TaskExecutionProgress())
    val taskProgress: StateFlow<TaskExecutionProgress> = _taskProgress.asStateFlow()

    private val _navigationEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val navigationEvents: SharedFlow<String> = _navigationEvents.asSharedFlow()

    private val _pluginConnectRequests = MutableSharedFlow<PluginDefinition>(extraBufferCapacity = 4)
    val pluginConnectRequests: SharedFlow<PluginDefinition> = _pluginConnectRequests.asSharedFlow()

    init {
        scope.launch {
            prefsRepo.settingsFlow.collectLatest { settings ->
                voiceEngine.setFluToleranceEnabled(settings.voiceFluAdaptationEnabled)
                ContextualWakeDetector.setCustomNicknames(settings.customNicknames)
                orbLifecycle.setInactivityTimeoutSeconds(settings.orbInactivityTimeoutSeconds)
                JarvisAccessibilityClient.applyVisualFeedbackSettingsAsync(
                    context = context,
                    showTap = settings.showTapIndicator,
                    showHighlight = settings.showHighlightIndicator,
                    showScroll = settings.showScrollIndicator
                )
            }
        }
        scope.launch(Dispatchers.Main.immediate) {
            runCatching {
                val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                cm?.registerTorchCallback(
                    object : CameraManager.TorchCallback() {
                        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                            torchEnabledState = enabled
                            _torchEnabled.value = enabled
                        }
                    },
                    android.os.Handler(android.os.Looper.getMainLooper())
                )
            }
        }
        scope.launch(Dispatchers.IO) {
            val savedSummary = runCatching { localRepo.getLatestConversationSummary()?.summary.orEmpty() }.getOrDefault("")
            val allMsgs = runCatching { localRepo.getAllMessagesSnapshot() }.getOrDefault(emptyList())
            val warmResult = if (allMsgs.size > 12) {
                MemoryConsolidator.buildRollingSummary(allMsgs, savedSummary, liveWindowSize = 12)
            } else null
            val warmSummary = if (warmResult != null && warmResult.summary.isNotBlank() && warmResult.summary != savedSummary) {
                localRepo.saveConversationSummary(
                    summary = warmResult.summary,
                    messageCountCovered = warmResult.messageCountCovered,
                    lastMessageTimestampMs = warmResult.lastMessageTimestampMs
                )
                warmResult.summary
            } else {
                savedSummary
            }
            _rollingSummary.value = warmSummary

            val greeting = buildFreshGreetingBrief()
            if (_lastUserPrompt.value.isBlank()) {
                _lastAssistantReply.value = greeting
            }
        }
        startScheduledAutomationWatcher()
    }

    private suspend fun buildFreshGreetingBrief(): String {
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val telemetry = runCatching { JarvisSystemAssistant.buildSystemTelemetryReport(context) }.getOrDefault("")
        val bm = runCatching { context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager }.getOrNull()
        val batPct = runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
            .getOrNull()?.takeIf { it in 0..100 } ?: -1
        val notifs = NotificationVaultBridge.notifications.value
        val missed = notifs.count { it.isMissedCall }
        val automations = runCatching { localRepo.getActiveScheduledAutomations() }.getOrDefault(emptyList())
        cachedActiveAutomationsCount = automations.size
        val apps = runCatching { localRepo.getAllDeviceAppsSnapshot() }.getOrDefault(emptyList())
        val habits = runCatching { localRepo.getTopHabits() }.getOrDefault(emptyList())
        val isOnline = runCatching { OfflineAssistantEngine.isNetworkConnected(context) }.getOrDefault(true)
        return OfflineAssistantEngine.buildTimeAwareGreetingReport(
            hourOfDay = hour,
            telemetrySummary = telemetry,
            unreadCount = notifs.size,
            missedCallsCount = missed,
            automationsCount = automations.size,
            nextAutomationTitle = automations.firstOrNull()?.title,
            learnedAppsCount = apps.size,
            habitsCount = habits.size,
            topAppName = apps.maxByOrNull { it.usageCount }?.appName,
            batteryPercent = batPct,
            isOnline = isOnline
        )
    }

    fun onForegroundChanged(inForeground: Boolean) {
        isAppInForeground = inForeground
        sessionManager.updateForeground(inForeground)
        voiceEngine.setUserFacingActive(inForeground || manualOrbPinned)
        scope.launch {
            val settings = prefsRepo.settingsFlow.first()
            if (!inForeground) {
                val shouldShowOrb = (settings.floatingOrbEnabled && settings.wakeWordEnabled) || manualOrbPinned
                if (shouldShowOrb && Settings.canDrawOverlays(context)) {
                    JarvisFloatingOrbService.start(context, expandBubble = false)
                }
            } else if (!manualOrbPinned) {
                JarvisFloatingOrbService.stop(context)
            }
        }
    }

    fun updateOsAssistContext(webUrl: String?, screenText: String?) {
        osAssistUrl = webUrl?.trim()?.takeIf { it.isNotBlank() }
        osAssistScreenText = screenText?.trim()?.takeIf { it.isNotBlank() }
        osAssistCapturedAtMs = System.currentTimeMillis()
    }

    fun getRecentOsAssistContext(): Pair<String?, String?>? {
        if (System.currentTimeMillis() - osAssistCapturedAtMs > 180_000L) return null
        if (osAssistUrl.isNullOrBlank() && osAssistScreenText.isNullOrBlank()) return null
        return osAssistUrl to osAssistScreenText
    }

    fun attachFileOrMediaContext(label: String, extractedContent: String, imageBase64: String? = null) {
        val cleanLabel = label.trim().ifBlank { "Attached Item" }
        val cleanContent = extractedContent.trim().take(4000)
        pendingAttachedContext = "[$cleanLabel]\n$cleanContent"
        pendingAttachedImageBase64 = imageBase64?.takeIf { it.isNotBlank() }
        _attachedContextLabel.value = cleanLabel
    }

    fun clearAttachedContext() {
        pendingAttachedContext = null
        pendingAttachedImageBase64 = null
        _attachedContextLabel.value = null
    }

    @Suppress("DEPRECATION")
    private suspend fun wakeScreenForVoiceActivation() {
        val wokeViaA11y = runCatching {
            if (JarvisAccessibilityClient.ensureConnected(context)) {
                JarvisAccessibilityClient.wakeScreenBriefly(context, 18_000L)
            } else false
        }.getOrDefault(false)
        if (!wokeViaA11y) {
            runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
                if (!pm.isInteractive) {
                    pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                            PowerManager.ACQUIRE_CAUSES_WAKEUP or
                            PowerManager.ON_AFTER_RELEASE,
                        "JarvisAI::WakeWordDisplay"
                    ).acquire(15_000L)
                }
            }
        }
    }

    fun attachVoiceEngineCallbacks() {
        voiceEngine.setCallbacks(
            onWake = { remainder ->
                scope.launch {
                    localRepo.logAiActivity("WAKE_WORD", "Activated via contextual \"Hey ZYRAX\"")
                    wakeScreenForVoiceActivation()
                    orbLifecycle.triggerWakePulse()
                    val settings = prefsRepo.settingsFlow.first()
                    val decision = sessionManager.decideWakeTransition(
                        floatingOrbEnabled = settings.floatingOrbEnabled,
                        overlayPermissionGranted = Settings.canDrawOverlays(context)
                    )
                    // Rule 2.2 / 2.4: Never launch Mini Orb if Full App is open; launch it expanded when closed.
                    // Note: JarvisVoiceEngine speaks "Yes Sir, I'm listening." with followUpListen = true on bare wake;
                    // passing startListening = false avoids interrupting that greeting mid-sentence.
                    if (decision.shouldOpenMiniOrb) {
                        JarvisFloatingOrbService.start(
                            context,
                            expandBubble = true,
                            startListening = false
                        )
                    }
                }
            },
            onCommand = { spokenText ->
                submitQuery(spokenText, fromVoice = true)
            },
            onBargeIn = {
                orbLifecycle.touchActivity()
                updateTaskProgress(TaskStage.RECOGNIZING, "Interrupted", "Listening to you, Sir...")
            },
            onProvideWakeGreeting = {
                val notifs = NotificationVaultBridge.notifications.value
                val missed = notifs.count { it.isMissedCall }
                val topSender = notifs.firstOrNull()?.let { n ->
                    n.title.takeIf { it.isNotBlank() } ?: n.appLabel.takeIf { it.isNotBlank() }
                }
                val bm = runCatching { context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager }.getOrNull()
                val batPct = runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) }
                    .getOrNull()?.takeIf { it in 0..100 } ?: -1
                WakeGreetingCatalog.nextGreeting(
                    WakeGreetingContext(
                        hourOfDay = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
                        unreadNotificationsCount = notifs.size,
                        missedCallsCount = missed,
                        topUnreadAppOrSender = topSender,
                        connectedPluginsCount = pluginRepository?.connectedPlugins?.value?.size ?: 0,
                        activeAutomationsCount = cachedActiveAutomationsCount,
                        batteryPercent = batPct
                    )
                )
            }
        )
        NotificationVaultBridge.onProactiveMessage = { incoming ->
            scope.launch {
                handleProactiveNotification(incoming)
            }
        }
    }

    fun abortAllPendingActions() {
        abortRequested = true
        activeCommandJob?.cancel()
        activeCommandJob = null
        hudHeadlineClearJob?.cancel()
        pendingMessageSession = null
        pendingUnlockSession = null
        pendingInstallSession = null
        pendingMusicSession = null
        pendingPluginConnectSession = null
        pendingPluginActionDraft = null
        pendingClarificationSession = null
        awaitingWebsiteLinkFor = null
        _pendingConfirmationSummary.value = null
        _aiHudHeadline.value = null
        _streamingReply.value = ""
        _autonomousStepStatus.value = ""
        _isProcessing.value = false
        JarvisAccessibilityClient.clearVisualOverlaysAsync(context)
        voiceEngine.interruptSpeech()
        updateTaskProgress(TaskStage.CANCELLED, "Stopped", "Standing down, Sir", autoClear = true)
        _lastAssistantReply.value = "Standing down right away, Sir."
    }

    private fun scheduleHudHeadlineClear(delayMs: Long = 3500L) {
        hudHeadlineClearJob?.cancel()
        hudHeadlineClearJob = scope.launch {
            delay(delayMs)
            if (!_isProcessing.value) {
                _aiHudHeadline.value = null
            }
        }
    }

    private fun updateTaskProgress(
        stage: TaskStage,
        title: String,
        detail: String,
        stepIndex: Int = 0,
        totalSteps: Int = 0,
        autoClear: Boolean = false
    ) {
        taskResetJob?.cancel()
        _taskProgress.value = TaskExecutionProgress(
            stage = stage,
            title = title,
            detail = detail,
            stepIndex = stepIndex,
            totalSteps = totalSteps
        )
        if (stage == TaskStage.COMPLETED) {
            orbLifecycle.triggerSuccessPulse()
        } else if (stage == TaskStage.FAILED) {
            orbLifecycle.triggerErrorPulse()
        }
        if (autoClear) {
            taskResetJob = scope.launch {
                delay(1800L)
                _taskProgress.value = TaskExecutionProgress()
            }
        }
    }

    fun submitQuery(
        rawPrompt: String,
        fromVoice: Boolean = false
    ) {
        val prompt = rawPrompt.trim()
        if (prompt.isBlank()) return
        val lower = prompt.lowercase(Locale.US)
        orbLifecycle.touchActivity()

        if (lower == "stop" || lower == "abort" || lower == "stop zyrax" || lower == "cancel action") {
            abortAllPendingActions()
            scope.launch {
                val settings = prefsRepo.settingsFlow.first()
                finishDirectReply("Stopped everything right away, Sir.", "Owner Abort", settings, fromVoice, followUpListen = false)
            }
            return
        }

        val normalizedWrapUp = lower.replace(Regex("[!?.,]+$"), "").trim()
        if (pendingMessageSession == null && pendingUnlockSession == null && pendingInstallSession == null && pendingMusicSession == null && pendingPluginConnectSession == null && pendingPluginActionDraft == null && pendingClarificationSession == null && awaitingWebsiteLinkFor == null && normalizedWrapUp in setOf(
                "that's all", "thats all", "that will be all", "nothing else",
                "thank you zyrax", "thanks zyrax", "bye zyrax", "goodbye zyrax",
                "stop listening", "go to standby", "you can sleep"
            )
        ) {
            scope.launch {
                val settings = prefsRepo.settingsFlow.first()
                finishDirectReply(
                    "Anytime, Sir. I'll stay quietly on standby—just say my name when you need me.",
                    "Standby",
                    settings,
                    fromVoice,
                    followUpListen = false
                )
            }
            return
        }

        abortRequested = false
        activeCommandJob?.cancel()
        hudHeadlineClearJob?.cancel()
        _lastUserPrompt.value = prompt
        _aiHudHeadline.value = JarvisHudIntelligence.summarizePromptAsHeadline(prompt).takeIf { it.isNotBlank() }
        updateTaskProgress(TaskStage.UNDERSTANDING, "Analyzing Request", prompt.take(48))

        activeCommandJob = scope.launch {
            try {
            val currentSettings = prefsRepo.settingsFlow.first()
            voiceEngine.configureVoice(
                personality = currentSettings.voicePersonality,
                speed = currentSettings.voiceSpeed,
                useNvidiaMagpie = currentSettings.useNvidiaMagpieVoice,
                allowRoboticFallback = currentSettings.allowRoboticLocalTtsFallback,
                localVoiceId = currentSettings.selectedLocalVoiceId,
                tonePreset = com.example.voice.VoiceTonePreset.fromId(currentSettings.voiceTonePresetId),
                preferLocalVoice = currentSettings.preferLocalNeuralVoice,
                kokoroServerUrl = currentSettings.kokoroServerUrl
            )
            runCatching {
                val appNames = JarvisSystemAssistant.listInstalledLauncherApps(context).map { it.appName }
                voiceEngine.setInstalledAppVocabulary(appNames)
            }
            if (currentSettings.autoTrackActivityHistory && prompt.isNotBlank()) {
                runCatching { localRepo.logAiActivity("USER_COMMAND", prompt.take(180)) }
            }
            JarvisAccessibilityClient.applyVisualFeedbackSettingsAsync(
                context = context,
                showTap = currentSettings.showTapIndicator,
                showHighlight = currentSettings.showHighlightIndicator,
                showScroll = currentSettings.showScrollIndicator
            )

            localRepo.saveMessage(
                role = "user",
                content = prompt,
                modelUsed = currentSettings.selectedModelId,
                isVoice = fromVoice
            )

            // 0. Active interactive messaging session (disambiguation / message entry / send confirm)
            val activeMsgSession = pendingMessageSession
            if (activeMsgSession != null && System.currentTimeMillis() - activeMsgSession.createdAtMs < 180_000L) {
                val handledReply = handlePendingMessageSessionTurn(prompt, activeMsgSession, currentSettings, fromVoice)
                if (handledReply != null) {
                    updateTaskProgress(TaskStage.COMPLETED, handledReply.second, handledReply.first.take(64), autoClear = true)
                    finishDirectReply(handledReply.first, handledReply.second, currentSettings, fromVoice)
                    return@launch
                }
            } else {
                pendingMessageSession = null
                if (pendingUnlockSession == null) {
                    _pendingConfirmationSummary.value = null
                }
            }

            // 0b. Active Safe Word Unlock verification session
            val activeUnlockSession = pendingUnlockSession
            if (activeUnlockSession != null && System.currentTimeMillis() - activeUnlockSession.createdAtMs < 90_000L) {
                val unlockOutcome = handlePendingUnlockTurn(prompt, activeUnlockSession, currentSettings, fromVoice)
                if (unlockOutcome != null) {
                    updateTaskProgress(
                        if (unlockOutcome.success) TaskStage.COMPLETED else TaskStage.FAILED,
                        unlockOutcome.label,
                        unlockOutcome.reply.take(64),
                        autoClear = true
                    )
                    finishDirectReply(unlockOutcome.reply, unlockOutcome.label, currentSettings, fromVoice)
                    return@launch
                }
            } else if (pendingUnlockSession != null) {
                pendingUnlockSession = null
                _pendingConfirmationSummary.value = null
            }

            // 0c. Pending app installation confirmation (e.g. missing Clock / Trading / Marketing app)
            val activeInstallSession = pendingInstallSession
            if (activeInstallSession != null && System.currentTimeMillis() - activeInstallSession.createdAtMs < 120_000L) {
                val installOutcome = handlePendingInstallTurn(prompt, activeInstallSession)
                if (installOutcome != null) {
                    updateTaskProgress(
                        if (installOutcome.success) TaskStage.COMPLETED else TaskStage.FAILED,
                        installOutcome.label,
                        installOutcome.reply.take(64),
                        autoClear = true
                    )
                    finishDirectReply(installOutcome.reply, installOutcome.label, currentSettings, fromVoice)
                    return@launch
                }
            } else if (pendingInstallSession != null) {
                pendingInstallSession = null
                _pendingConfirmationSummary.value = null
            }

            // 0d. Pending first-time music source selection (local offline apps vs online streaming platforms)
            val activeMusicSession = pendingMusicSession
            if (activeMusicSession != null && System.currentTimeMillis() - activeMusicSession.createdAtMs < 120_000L) {
                val musicTurnOutcome = handlePendingMusicSourceTurn(prompt, activeMusicSession, currentSettings)
                if (musicTurnOutcome != null) {
                    updateTaskProgress(
                        if (musicTurnOutcome.success) TaskStage.COMPLETED else TaskStage.FAILED,
                        musicTurnOutcome.label,
                        musicTurnOutcome.reply.take(64),
                        autoClear = true
                    )
                    finishDirectReply(musicTurnOutcome.reply, musicTurnOutcome.label, currentSettings, fromVoice)
                    return@launch
                }
            } else if (pendingMusicSession != null) {
                pendingMusicSession = null
                _pendingConfirmationSummary.value = null
            }

            // 0e. Pending connected plugin write confirmation (e.g. send Gmail reply, create GitHub issue)
            val activePluginDraft = pendingPluginActionDraft
            if (activePluginDraft != null && System.currentTimeMillis() - activePluginDraft.createdAtMs < 180_000L) {
                val draftOutcome = handlePendingPluginActionDraft(prompt, activePluginDraft)
                if (draftOutcome != null) {
                    updateTaskProgress(
                        if (draftOutcome.success) TaskStage.COMPLETED else TaskStage.FAILED,
                        draftOutcome.label,
                        draftOutcome.reply.take(64),
                        autoClear = true
                    )
                    finishDirectReply(draftOutcome.reply, draftOutcome.label, currentSettings, fromVoice)
                    return@launch
                }
            } else if (pendingPluginActionDraft != null) {
                pendingPluginActionDraft = null
                _pendingConfirmationSummary.value = null
            }

            // 0f. Pending plugin connection offer ("Want me to open Gmail plugin setup so you can connect it?")
            val activeConnectOffer = pendingPluginConnectSession
            if (activeConnectOffer != null && System.currentTimeMillis() - activeConnectOffer.second < 120_000L) {
                val connectOutcome = handlePendingPluginConnectTurn(prompt, activeConnectOffer.first)
                if (connectOutcome != null) {
                    updateTaskProgress(
                        if (connectOutcome.success) TaskStage.COMPLETED else TaskStage.FAILED,
                        connectOutcome.label,
                        connectOutcome.reply.take(64),
                        autoClear = true
                    )
                    finishDirectReply(connectOutcome.reply, connectOutcome.label, currentSettings, fromVoice)
                    return@launch
                }
            } else if (pendingPluginConnectSession != null) {
                pendingPluginConnectSession = null
                _pendingConfirmationSummary.value = null
            }

            // 0g. Pending smart clarification session (slot filling when user gave an ambiguous/incomplete command)
            var effectivePrompt = prompt
            val activeClarify = pendingClarificationSession
            if (activeClarify != null && System.currentTimeMillis() - activeClarify.createdAtMs < 120_000L) {
                when (val resolution = ZyraxConversationBrain.resolveClarificationTurn(activeClarify, prompt)) {
                    is ClarificationResolution.Cancelled -> {
                        pendingClarificationSession = null
                        _pendingConfirmationSummary.value = null
                        updateTaskProgress(TaskStage.COMPLETED, "Cancelled", resolution.reply, autoClear = true)
                        finishDirectReply(resolution.reply, "Cancelled", currentSettings, fromVoice, followUpListen = false)
                        return@launch
                    }
                    is ClarificationResolution.FollowUpNeeded -> {
                        pendingClarificationSession = resolution.updatedSession
                        _pendingConfirmationSummary.value = resolution.question
                        updateTaskProgress(TaskStage.UNDERSTANDING, "Clarifying", resolution.question.take(64))
                        finishDirectReply(resolution.question, "Need Clarification", currentSettings, fromVoice, followUpListen = true)
                        return@launch
                    }
                    is ClarificationResolution.Complete -> {
                        pendingClarificationSession = null
                        _pendingConfirmationSummary.value = null
                        effectivePrompt = resolution.rewrittenCommand
                        runCatching { localRepo.logAiActivity("CLARIFIED_COMMAND", "${activeClarify.originalPrompt} -> $effectivePrompt") }
                    }
                    is ClarificationResolution.UnrelatedPassThrough -> {
                        pendingClarificationSession = null
                        _pendingConfirmationSummary.value = null
                    }
                }
            } else if (pendingClarificationSession != null) {
                pendingClarificationSession = null
                _pendingConfirmationSummary.value = null
            }

            // 0h. Smart Conversation Brain: classify Question / Statement / Command / Multi-Step / Unclear
            val brainAnalysis = ZyraxConversationBrain.analyze(
                rawInput = effectivePrompt,
                lastContact = lastInteractedContact,
                lastNotificationSender = NotificationVaultBridge.getFreshLastNotifiedThread()?.title
            )
            if (brainAnalysis.auditCategory == "AUDIT_REPORT") {
                val report = ZyraxConversationBrain.buildAuditSummary()
                updateTaskProgress(TaskStage.COMPLETED, "Audit Report", "10,800 cases audited", autoClear = true)
                finishDirectReply(report, "Reliability Audit", currentSettings, fromVoice, followUpListen = false)
                return@launch
            }
            if (brainAnalysis.type == UtteranceType.UNCLEAR_NEEDS_CLARIFICATION && brainAnalysis.clarification != null) {
                pendingClarificationSession = brainAnalysis.clarification
                val q = brainAnalysis.clarificationQuestion ?: "Could you clarify what you'd like me to do?"
                _pendingConfirmationSummary.value = q
                runCatching { localRepo.logAiActivity("CLARIFY_ASKED", "${brainAnalysis.auditCategory}: $prompt") }
                updateTaskProgress(TaskStage.UNDERSTANDING, "Need Clarification", q.take(64))
                finishDirectReply(q, "Clarify Request", currentSettings, fromVoice, followUpListen = true)
                return@launch
            }
            if (brainAnalysis.type == UtteranceType.STATEMENT && brainAnalysis.isMemoryStatement) {
                runCatching { localRepo.logAiActivity("MEMORY_STATEMENT", effectivePrompt.take(180)) }
            }
            val routedPrompt = if (
                brainAnalysis.type == UtteranceType.COMMAND ||
                brainAnalysis.type == UtteranceType.MULTI_STEP_TASK
            ) {
                brainAnalysis.normalizedCommand.ifBlank { effectivePrompt }
            } else {
                effectivePrompt
            }

            // 1. User supplied a previously requested direct URL
            val pendingSite = awaitingWebsiteLinkFor
            val suppliedUrl = JarvisSystemAssistant.extractDirectUrlOrDomain(routedPrompt)
            if (pendingSite != null && suppliedUrl != null) {
                awaitingWebsiteLinkFor = null
                updateTaskProgress(TaskStage.EXECUTING, "Opening Chrome", suppliedUrl)
                val openRes = JarvisSystemAssistant.openWebsiteInChrome(context, suppliedUrl)
                updateTaskProgress(
                    if (openRes.launchedTarget) TaskStage.COMPLETED else TaskStage.FAILED,
                    openRes.actionLabel,
                    suppliedUrl,
                    autoClear = true
                )
                finishDirectReply(openRes.replyText, openRes.actionLabel, currentSettings, fromVoice)
                return@launch
            }

            // 1a. Saved Voice Macro / Routine fast dispatch
            if (executingMacroDepth == 0) {
                val matchedMacro = credentialStore.findMatchingVoiceMacro(routedPrompt)
                if (matchedMacro != null) {
                    val macroOutcome = executeVoiceMacro(matchedMacro, currentSettings, fromVoice)
                    updateTaskProgress(
                        if (macroOutcome.success) TaskStage.COMPLETED else TaskStage.FAILED,
                        macroOutcome.label,
                        macroOutcome.reply.take(64),
                        autoClear = true
                    )
                    finishDirectReply(macroOutcome.reply, macroOutcome.label, currentSettings, fromVoice)
                    return@launch
                }
            }

            // 1b. Smart Plugin Hub routing (checks connected plugins or offers 1-tap connect for Gmail, GitHub, etc.)
            val pluginOutcome = if (brainAnalysis.type != UtteranceType.STATEMENT) {
                tryHandlePluginIntent(routedPrompt, currentSettings)
            } else null
            if (pluginOutcome != null) {
                updateTaskProgress(
                    if (pluginOutcome.success) TaskStage.COMPLETED else TaskStage.FAILED,
                    pluginOutcome.label,
                    pluginOutcome.reply.take(64),
                    autoClear = true
                )
                finishDirectReply(pluginOutcome.reply, pluginOutcome.label, currentSettings, fromVoice)
                return@launch
            }

            // 2. Deterministic direct command routing (skip pure conversational statements so we never trigger accidental actions)
            val directMatch = if (brainAnalysis.type != UtteranceType.STATEMENT) {
                tryHandleDirectCommand(routedPrompt, currentSettings, fromVoice)
            } else null
            if (directMatch != null) {
                updateTaskProgress(
                    if (directMatch.success) TaskStage.COMPLETED else TaskStage.FAILED,
                    directMatch.label,
                    directMatch.reply.take(64),
                    autoClear = true
                )
                finishDirectReply(directMatch.reply, directMatch.label, currentSettings, fromVoice)
                return@launch
            }

            // 3. Autonomous AI Reasoning + Indexed Screen Map + Self-Learned Knowledge + Web Search + Streaming TTS
            _isProcessing.value = true
            _streamingReply.value = ""
            updateTaskProgress(TaskStage.PLANNING, "Thinking", "Consulting AI & live context...")

            val looksLikeTask = looksLikeDeviceTaskRequest(prompt)
            val needsLiveScreen = promptNeedsLiveScreen(prompt, looksLikeTask)
            voiceEngine.warmUpTtsConnectionAsync()
            val a11yFastConnected = JarvisAccessibilityClient.ensureConnected(context)
            val isOnline = OfflineAssistantEngine.isNetworkConnected(context)
            val lfmInstalled = offlineModelManager?.isLfmModelInstalled() == true
            val canUseLfmOffline = currentSettings.autoOfflineSwitchEnabled && lfmInstalled && localLfmEngine != null

            val willLookupOnline = isOnline && shouldLookupOnline(prompt)
            val preSearchCueJob: Job? = if (willLookupOnline) {
                val cueCategory = categorizeSearchEffect(prompt)
                launchPreSearchEffect(
                    settings = currentSettings,
                    category = cueCategory,
                    platformLabel = if (prompt.contains("wikipedia", ignoreCase = true) || prompt.contains("wiki", ignoreCase = true)) "Wikipedia" else "",
                    seedHint = prompt
                ).second
            } else null

            val contextBundle = coroutineScope {
                val diagJob = if (needsLiveScreen) async(Dispatchers.IO) { JarvisAccessibilityClient.syncDiagnostics(context) } else null
                val mapJob = async(Dispatchers.IO) {
                    if (needsLiveScreen && a11yFastConnected) {
                        JarvisAccessibilityClient.readRichScreenMap(context, maxNodes = 72)
                    } else ""
                }
                val learnedJob = async(Dispatchers.IO) {
                    if (looksLikeTask) deviceLearningEngine.buildCompactKnowledgeContext(prompt) else null
                }
                val webJob = async(Dispatchers.IO) {
                    if (willLookupOnline) {
                        withTimeoutOrNull(2_800L) { webClient.searchWikipediaAndWeb(prompt) }
                    } else null
                }
                val historyJob = async(Dispatchers.IO) { localRepo.getRecentMessages(12) }
                val memJob = async(Dispatchers.IO) {
                    if (currentSettings.memoryEnabled) {
                        val allMem = localRepo.getAllMemoriesSnapshot()
                        NextGenCapabilitiesEngine.rankRelevantMemories(prompt, allMem, topK = 24)
                    } else emptyList()
                }
                val summaryJob = async(Dispatchers.IO) {
                    localRepo.getLatestConversationSummary()?.summary?.takeIf { it.isNotBlank() }
                }
                val installedAppsJob = async(Dispatchers.IO) {
                    val apps = JarvisSystemAssistant.listInstalledLauncherApps(context)
                    if (apps.isEmpty()) null else apps.take(45).joinToString(", ") { it.appName }
                }
                val macrosJob = async(Dispatchers.IO) {
                    val macros = credentialStore.getVoiceMacros()
                    if (macros.isEmpty()) null else macros.take(10).joinToString("; ") { "\"${it.triggerPhrase}\" -> ${it.stepsPrompt}" }
                }
                val telemetryJob = async(Dispatchers.IO) {
                    runCatching { NextGenCapabilitiesEngine.sampleHardwareTelemetry(context) }.getOrNull()
                }
                val diag = diagJob?.await()
                val connectedNow = a11yFastConnected ||
                    JarvisAccessibilityClient.isConnected.value ||
                    diag?.state == AccessibilityHealthState.CONNECTED ||
                    diag?.state == AccessibilityHealthState.OPERATIONAL
                val rawMap = if (!needsLiveScreen) {
                    ""
                } else {
                    mapJob.await().let { initial ->
                        if (initial.isBlank() && !a11yFastConnected && connectedNow) {
                            JarvisAccessibilityClient.readRichScreenMap(context, maxNodes = 72)
                        } else {
                            initial
                        }
                    }
                }
                val summary = if (!needsLiveScreen) {
                    null
                } else if (rawMap.isNotBlank()) {
                    null
                } else if (connectedNow) {
                    JarvisAccessibilityClient.readScreenSummary(context)
                } else {
                    null
                }
                val assistPair = getRecentOsAssistContext()
                val osAssistSummary = assistPair?.let { (url, text) ->
                    buildString {
                        if (!url.isNullOrBlank()) append("URL: $url. ")
                        if (!text.isNullOrBlank()) append("Text: ${text.take(900)}")
                    }.trim().takeIf { it.isNotBlank() }
                }
                val attachedDoc = pendingAttachedContext?.also {
                    pendingAttachedContext = null
                    _attachedContextLabel.value = null
                }
                val attachedImg = pendingAttachedImageBase64?.also {
                    pendingAttachedImageBase64 = null
                }
                val sampledTelemetry = telemetryJob.await()
                if (sampledTelemetry != null) {
                    _hardwareTelemetry.value = sampledTelemetry
                }
                ContextFetchBundle(
                    indexedMap = rawMap,
                    screenSummary = summary,
                    learnedContext = learnedJob.await(),
                    webResult = webJob.await(),
                    history = historyJob.await(),
                    memories = memJob.await(),
                    rollingSummary = summaryJob.await(),
                    installedAppsSummary = installedAppsJob.await(),
                    osAssistContextSummary = osAssistSummary,
                    attachedDocumentSummary = attachedDoc,
                    savedMacrosSummary = macrosJob.await(),
                    attachedImageBase64 = attachedImg,
                    hardwareTelemetry = sampledTelemetry
                )
            }

            val indexedMap = contextBundle.indexedMap
            val screenSummary = contextBundle.screenSummary ?: indexedMap.takeIf { it.isNotBlank() }?.take(600)
            val learnedContext = contextBundle.learnedContext
            val webResult = contextBundle.webResult
            val webContext = webResult?.formatForPrompt()?.takeIf { it.isNotBlank() }
            val history = contextBundle.history
            val memories = contextBundle.memories
            val rollingSummary = contextBundle.rollingSummary ?: _rollingSummary.value.takeIf { it.isNotBlank() }
            val appFlowGuide = AppUiFlowGuide.formatContextForModel(prompt, screenSummary.orEmpty())

            if (!isOnline && (!canUseLfmOffline || OfflineAssistantEngine.canHandleLocally(prompt, memories, screenSummary))) {
                val (baseOfflineReply, offlineTag) = OfflineAssistantEngine.answerOffline(
                    context = context,
                    prompt = prompt,
                    memories = memories,
                    learnedApps = localRepo.getAllDeviceAppsSnapshot(),
                    learnedWorkflows = localRepo.getTopWorkflows(),
                    screenSummary = screenSummary
                )
                val offlineReply = if (offlineTag == "Offline Mode" && !lfmInstalled) {
                    "$baseOfflineReply Download LFM2.5 1.2B in Settings → Offline AI Engine to unlock full offline intelligence."
                } else {
                    baseOfflineReply
                }
                localRepo.logAiActivity("OFFLINE_RESPONSE", "$offlineTag answered query offline")
                updateTaskProgress(TaskStage.COMPLETED, offlineTag, offlineReply.take(64), autoClear = true)
                finishDirectReply(offlineReply, offlineTag, currentSettings, fromVoice, followUpListen = fromVoice)
                return@launch
            }

            val cognitiveMode = ZyraxCognitiveMode.fromId(currentSettings.cognitiveModeId)
            val snapshot = NvidiaNimClient.LiveContextSnapshot(
                primaryActivity = currentSettings.primaryActivity,
                activeScreenSummary = screenSummary,
                internetSearchContext = webContext,
                deviceKnowledgeSummary = learnedContext,
                indexedScreenMap = indexedMap.takeIf { it.isNotBlank() },
                connectedPluginSummary = buildConnectedPluginsPromptSummary(),
                rollingConversationSummary = rollingSummary,
                appFlowGuideContext = appFlowGuide,
                customNicknames = currentSettings.customNicknames,
                installedAppsSummary = contextBundle.installedAppsSummary,
                osAssistContextSummary = contextBundle.osAssistContextSummary,
                attachedDocumentSummary = contextBundle.attachedDocumentSummary,
                savedMacrosSummary = contextBundle.savedMacrosSummary,
                cognitiveModeDirective = cognitiveMode.systemDirective,
                hardwareTelemetrySummary = contextBundle.hardwareTelemetry?.toCompactPromptLine()
            )

            // Prepare sentence-by-sentence streaming voice pipeline for non-task conversational replies;
            // device-task prompts must execute & verify real results BEFORE ZYRAX speaks confirmation.
            val allowStreamingVoice = currentSettings.voiceOutputEnabled && !voiceEngine.isMuted.value
            val allowStreamingProse = isOnline && allowStreamingVoice && !looksLikeTask && contextBundle.attachedImageBase64 == null
            val looksLikeDeepRequest = Regex(
                "\\b(explain|detailed|detail|step by step|guide|compare|analyze|analysis|write|essay|code|summarize|summary|list all|why)\\b",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(prompt)
            val chatMaxTokens = if (!looksLikeTask && !looksLikeDeepRequest) 768 else 2048
            var streamSpeechToken = -1
            var streamedSentenceCursor = 0
            var sawBracketInStream = false

            val primaryResult: JarvisAiResult = if (contextBundle.attachedImageBase64 != null && isOnline) {
                updateTaskProgress(TaskStage.PLANNING, "ZYRAX Vision Eyes", "Analyzing attached visual media...")
                nimClient.analyzeImageWithVision(
                    userPrompt = prompt,
                    imageBase64Jpeg = contextBundle.attachedImageBase64,
                    memories = memories,
                    cognitiveDirective = cognitiveMode.systemDirective
                )
            } else if (!isOnline && canUseLfmOffline) {
                updateTaskProgress(TaskStage.PLANNING, "On-Device Neural Brain", "Thinking locally (offline auto-switch)...")
                _streamingReply.value = "Running local neural brain offline..."
                withTimeoutOrNull(22_000L) {
                    localLfmEngine!!.generateReply(
                        userPrompt = prompt,
                        history = history,
                        memories = memories,
                        snapshot = snapshot,
                        preferredPackId = currentSettings.activeOfflineBrainId
                    )
                } ?: JarvisAiResult.Error("On-device neural model took too long, Sir.")
            } else {
                callNimWithFastFallback(
                    userPrompt = prompt,
                    primaryModelId = currentSettings.selectedModelId,
                    history = history,
                    memories = memories,
                    snapshot = snapshot,
                    maxTokens = chatMaxTokens,
                    compactPrompt = false,
                    fastConversational = !looksLikeTask,
                    primaryFirstTokenWaitMs = 4_500L,
                    primaryTotalWaitMs = if (looksLikeTask) 14_000L else 12_000L,
                    fallbackTotalWaitMs = 7_500L,
                    onFallbackTriggered = { fallbackModelName ->
                        streamSpeechToken = -1
                        streamedSentenceCursor = 0
                        sawBracketInStream = false
                        _streamingReply.value = ""
                        updateTaskProgress(TaskStage.PLANNING, "Smart AI Fallback", "Switching to $fallbackModelName...")
                    },
                    onPartialToken = { partial ->
                        val (visiblePartial, _) = JarvisSystemAssistant.extractAndStripAiActions(partial)
                        _streamingReply.value = visiblePartial

                        if (allowStreamingProse && !sawBracketInStream) {
                            if (partial.contains('[')) {
                                sawBracketInStream = true
                            } else if (visiblePartial.length > streamedSentenceCursor) {
                                val unseen = visiblePartial.substring(streamedSentenceCursor)
                                val sentenceBreak = findSentenceBoundary(
                                    unseen,
                                    isOpeningChunk = (streamSpeechToken == -1)
                                )
                                if (sentenceBreak > 0) {
                                    val sentence = unseen.substring(0, sentenceBreak).trim()
                                    streamedSentenceCursor += sentenceBreak
                                    if (sentence.length >= 6) {
                                        if (streamSpeechToken == -1) {
                                            streamSpeechToken = voiceEngine.beginStreamingSpeechSession(
                                                waitBeforeSpeakJob = preSearchCueJob
                                            )
                                        }
                                        voiceEngine.enqueueStreamingSpeechSentence(streamSpeechToken, sentence)
                                    }
                                }
                            }
                        }
                    }
                )
            }

            // Automatic seamless fallback to LFM2.5 1.2B if NIM fails/unconfigured (when not handled by simple local shortcut)
            val result: JarvisAiResult = when {
                primaryResult is JarvisAiResult.Success -> primaryResult
                canUseLfmOffline && !OfflineAssistantEngine.canHandleLocally(prompt, memories, screenSummary) -> {
                    updateTaskProgress(TaskStage.PLANNING, "LFM2.5 1.2B Fallback", "Switching to on-device LFM2.5 1.2B...")
                    val lfmAttempt = withTimeoutOrNull(22_000L) {
                        localLfmEngine!!.generateReply(
                            userPrompt = prompt,
                            history = history,
                            memories = memories,
                            snapshot = snapshot,
                            preferredPackId = currentSettings.activeOfflineBrainId
                        )
                    }
                    if (lfmAttempt is JarvisAiResult.Success) lfmAttempt else primaryResult
                }
                else -> primaryResult
            }

            val replyText: String
            val toolSummary: String?
            var usedActionOverrideNote = false
            var taskFailed = false
            var explicitModelFacts: List<ExtractedMemoryFact> = emptyList()

            when (result) {
                is JarvisAiResult.Success -> {
                    val (hudStrippedReply, aiSelectedTitle) = JarvisSystemAssistant.extractHudTitleAndClean(result.replyText)
                    if (!aiSelectedTitle.isNullOrBlank()) {
                        _aiHudHeadline.value = aiSelectedTitle
                    }
                    val (memoryStrippedReply, parsedModelFacts) = MemoryConsolidator.extractAndStripMemoryTags(hudStrippedReply)
                    explicitModelFacts = parsedModelFacts
                    val (cleanedReplyRaw, rawAiActions) = JarvisSystemAssistant.extractAndStripAiActions(memoryStrippedReply)
                    val cleanedReply = VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(cleanedReplyRaw)
                    val parsedAiActions = rawAiActions.filter { isAiActionAllowedForPrompt(prompt, it) }
                    val actionsToRun = if (parsedAiActions.isNotEmpty()) {
                        parsedAiActions
                    } else {
                        JarvisSystemAssistant.parseCommands(prompt)
                    }
                    val actionExec = executePlannedActionsChain(
                        prompt = prompt,
                        actionsToRun = actionsToRun,
                        cleanedReply = cleanedReply,
                        currentSettings = currentSettings,
                        fromVoice = fromVoice,
                        looksLikeTask = looksLikeTask,
                        willLookupOnline = willLookupOnline,
                        webResult = webResult,
                        webContext = webContext,
                        a11yFastConnected = a11yFastConnected,
                        isOnline = isOnline
                    )
                    val executedActionLabels = actionExec.executedActionLabels
                    val actionNotes = actionExec.actionNotes
                    val stepRecords = actionExec.stepRecords
                    if (actionExec.taskFailed) taskFailed = true

                    val promisingSearchWithoutResults = actionNotes.isEmpty() &&
                        actionsToRun.isEmpty() &&
                        isOnline &&
                        isSearchPromiseWithoutResults(cleanedReply)
                    val uncertainModelAnswer = actionNotes.isEmpty() &&
                        actionsToRun.isEmpty() &&
                        isOnline &&
                        (isUncertainOrMissingKnowledgeReply(cleanedReply) || promisingSearchWithoutResults)
                    var resolvedFallbackReply: String? = null
                    if (uncertainModelAnswer) {
                        val effectiveWeb = webResult?.takeIf { it.formatForUserReply().isNotBlank() } ?: run {
                            val (_, cueJob) = launchPreSearchEffect(
                                settings = currentSettings,
                                category = SearchEffectCategory.UNKNOWN_KNOWLEDGE,
                                seedHint = prompt
                            )
                            val fetched = withTimeoutOrNull(3_400L) { webClient.searchWikipediaAndWeb(prompt) }
                            cueJob?.join()
                            fetched
                        }
                        val wikiOrWebAnswer = effectiveWeb?.formatForUserReply().orEmpty()
                        if (wikiOrWebAnswer.isNotBlank()) {
                            resolvedFallbackReply = if (promisingSearchWithoutResults) {
                                "Here's what I found, Rocky: $wikiOrWebAnswer"
                            } else {
                                "I checked Wikipedia and live web sources for you, Rocky: $wikiOrWebAnswer"
                            }
                            executedActionLabels.add("Wikipedia & Web Lookup")
                        } else if (promisingSearchWithoutResults) {
                            resolvedFallbackReply = "I searched online for \"$prompt\", Rocky, but live sources didn't return a concise summary just now."
                            executedActionLabels.add("Web Search")
                        }
                    }

                    // Action Feedback Loop: synthesize concise voice summary ONLY for multi-step chains;
                    // single-step actions already produce an immediate crisp result without an extra LLM round-trip.
                    val synthesizedActionReply = if (stepRecords.size > 1 && isOnline) {
                        synthesizeActionFeedbackReply(
                            userPrompt = prompt,
                            records = stepRecords,
                            baseSnapshot = snapshot,
                            modelId = currentSettings.selectedModelId
                        )
                    } else null

                    val baseReply = cleanedReply.ifBlank { "Right away, Rocky." }
                    val rawFinalReply = when {
                        !synthesizedActionReply.isNullOrBlank() -> {
                            usedActionOverrideNote = true
                            synthesizedActionReply
                        }
                        stepRecords.size > 1 -> {
                            usedActionOverrideNote = true
                            buildDeterministicMultiStepSummary(stepRecords)
                        }
                        actionNotes.isNotEmpty() -> {
                            usedActionOverrideNote = true
                            actionNotes.last()
                        }
                        resolvedFallbackReply != null -> {
                            usedActionOverrideNote = true
                            resolvedFallbackReply
                        }
                        else -> baseReply
                    }
                    replyText = VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(rawFinalReply).ifBlank { rawFinalReply }

                    // Flush remaining prose into streaming speech session if no action override replaced it
                    if (allowStreamingProse && streamSpeechToken != -1 && !usedActionOverrideNote && !taskFailed) {
                        val remaining = cleanedReply.drop(streamedSentenceCursor.coerceIn(0, cleanedReply.length)).trim()
                        if (remaining.isNotBlank()) {
                            voiceEngine.enqueueStreamingSpeechSentence(streamSpeechToken, remaining)
                        }
                        voiceEngine.finishStreamingSpeechSession(streamSpeechToken, followUpListen = fromVoice)
                    }

                    val combinedTools = (result.toolCallsExecuted + executedActionLabels).distinct()
                    toolSummary = combinedTools.takeIf { it.isNotEmpty() }?.joinToString(", ")
                    if (currentSettings.memoryEnabled && result.suggestedMemoryFact != null) {
                        localRepo.saveMemory("preference", result.suggestedMemoryFact)
                    }
                    val enginePrefix = if (result.modelUsed.contains("LFM2.5", ignoreCase = true)) {
                        result.modelUsed
                    } else {
                        "NVIDIA NIM (${result.modelUsed})"
                    }
                    localRepo.logAiActivity("AI_RESPONSE", "$enginePrefix answered query")
                }
                is JarvisAiResult.ConfigurationRequired -> {
                    val effectiveWeb = webResult ?: if (isOnline && !OfflineAssistantEngine.canHandleLocally(prompt, memories, screenSummary)) {
                        val (_, cueJob) = launchPreSearchEffect(currentSettings, SearchEffectCategory.UNKNOWN_KNOWLEDGE, seedHint = prompt)
                        val fetched = withTimeoutOrNull(3_200L) { webClient.searchWikipediaAndWeb(prompt) }
                        cueJob?.join()
                        fetched
                    } else null
                    val onlineFallback = effectiveWeb?.formatForUserReply().orEmpty()
                    if (OfflineAssistantEngine.canHandleLocally(prompt, memories, screenSummary)) {
                        val (offReply, offTag) = OfflineAssistantEngine.answerOffline(
                            context = context,
                            prompt = prompt,
                            memories = memories,
                            learnedApps = localRepo.getAllDeviceAppsSnapshot(),
                            learnedWorkflows = localRepo.getTopWorkflows(),
                            screenSummary = screenSummary
                        )
                        replyText = "$offReply (Enter your NVIDIA NIM key in Settings → NVIDIA NIM Model for cloud reasoning & voice.)"
                        toolSummary = "$offTag • NIM Setup Needed"
                    } else if (onlineFallback.isNotBlank()) {
                        replyText = "From Wikipedia and the live web, Sir: $onlineFallback"
                        toolSummary = "Wikipedia & Web"
                    } else {
                        taskFailed = true
                        replyText = result.message
                        toolSummary = "Setup Needed"
                    }
                }
                is JarvisAiResult.Error -> {
                    val effectiveWeb = webResult ?: if (isOnline && !OfflineAssistantEngine.canHandleLocally(prompt, memories, screenSummary)) {
                        val (_, cueJob) = launchPreSearchEffect(currentSettings, SearchEffectCategory.UNKNOWN_KNOWLEDGE, seedHint = prompt)
                        val fetched = withTimeoutOrNull(3_200L) { webClient.searchWikipediaAndWeb(prompt) }
                        cueJob?.join()
                        fetched
                    } else null
                    val onlineFallback = effectiveWeb?.formatForUserReply().orEmpty()
                    if (onlineFallback.isNotBlank()) {
                        replyText = "I pulled this straight from Wikipedia and online sources for you, Sir: $onlineFallback"
                        toolSummary = "Wikipedia & Web Fallback"
                    } else if (!OfflineAssistantEngine.isNetworkConnected(context) ||
                        OfflineAssistantEngine.canHandleLocally(prompt, memories, screenSummary)
                    ) {
                        val (offReply, offTag) = OfflineAssistantEngine.answerOffline(
                            context = context,
                            prompt = prompt,
                            memories = memories,
                            learnedApps = localRepo.getAllDeviceAppsSnapshot(),
                            learnedWorkflows = localRepo.getTopWorkflows(),
                            screenSummary = screenSummary
                        )
                        replyText = offReply
                        toolSummary = offTag
                    } else {
                        taskFailed = true
                        replyText = result.message
                        toolSummary = "NIM Error"
                    }
                }
            }

            // Start TTS BEFORE Room DB save & UI updates so audio begins simultaneously with displayed text
            if (allowStreamingVoice) {
                val handledByStream = streamSpeechToken != -1 && !usedActionOverrideNote && !taskFailed
                if (!handledByStream) {
                    if (streamSpeechToken != -1) {
                        voiceEngine.interruptSpeech()
                    }
                    withTimeoutOrNull(400L) { preSearchCueJob?.join() }
                    voiceEngine.speak(VoiceNaturalnessSanitizer.cleanForVoice(replyText).ifBlank { replyText }.take(780), followUpListen = fromVoice)
                }
            } else {
                voiceEngine.onCommandHandlingFinished(expectFollowUp = fromVoice)
            }

            _lastAssistantReply.value = replyText
            _isProcessing.value = false
            _streamingReply.value = ""
            updateTaskProgress(
                stage = if (taskFailed) TaskStage.FAILED else TaskStage.COMPLETED,
                title = toolSummary ?: "Complete",
                detail = replyText.take(64),
                autoClear = true
            )
            val usedModelLabel = (result as? JarvisAiResult.Success)?.modelUsed ?: currentSettings.selectedModelId
            localRepo.saveMessage(
                role = "assistant",
                content = replyText,
                modelUsed = usedModelLabel,
                isVoice = fromVoice,
                toolSummary = toolSummary
            )
            consolidateMemoryAndRollingSummaryAsync(
                prompt = prompt,
                replyText = replyText,
                memoryEnabled = currentSettings.memoryEnabled,
                explicitFacts = explicitModelFacts
            )
            } finally {
                _isProcessing.value = false
                _streamingReply.value = ""
                _autonomousStepStatus.value = ""
                scheduleHudHeadlineClear()
            }
        }
    }

    private data class PlannedActionsExecutionResult(
        val executedActionLabels: MutableList<String>,
        val actionNotes: MutableList<String>,
        val stepRecords: List<StepExecutionRecord>,
        val taskFailed: Boolean
    )

    private suspend fun executePlannedActionsChain(
        prompt: String,
        actionsToRun: List<ParsedSystemCommand>,
        cleanedReply: String,
        currentSettings: JarvisUserSettings,
        fromVoice: Boolean,
        looksLikeTask: Boolean,
        willLookupOnline: Boolean,
        webResult: com.example.data.remote.WebSearchResult?,
        webContext: String?,
        a11yFastConnected: Boolean,
        isOnline: Boolean
    ): PlannedActionsExecutionResult {
        val executedActionLabels = mutableListOf<String>()
        val actionNotes = mutableListOf<String>()
        val stepRecords = mutableListOf<StepExecutionRecord>()
        var taskFailed = false
        var prevScreenshotSuccess = false
        var prerequisiteBlocked = false
        if (webContext != null) executedActionLabels.add("Web Search")

        val hasSubstantiveAiAnswer = cleanedReply.isNotBlank() &&
            !cleanedReply.equals("Right away, Sir.", ignoreCase = true) &&
            !cleanedReply.equals("Right away, Rocky.", ignoreCase = true) &&
            !isUncertainOrMissingKnowledgeReply(cleanedReply) &&
            !isProsePromisingDeviceAction(cleanedReply) &&
            cleanedReply.length >= 24
        val blockScreenHelperFallback = (isOnlineOrKnowledgeQuery(prompt) && !looksLikeTask) ||
            (willLookupOnline && !looksLikeTask) ||
            hasSubstantiveAiAnswer

        if (actionsToRun.isEmpty() && looksLikeTask && !blockScreenHelperFallback && !OfflineAssistantEngine.isConversationalGreeting(prompt)) {
            if (JarvisAccessibilityClient.ensureConnected(context)) {
                updateTaskProgress(TaskStage.EXECUTING, "Autonomous Agent", prompt.take(44))
                val (autoOk, autoOutcome) = runAutonomousUiTask(prompt, currentSettings)
                executedActionLabels.add("Autonomous UI Agent")
                actionNotes.add(autoOutcome)
                stepRecords.add(StepExecutionRecord(1, "AUTONOMOUS_TASK", prompt.take(48), autoOk, autoOutcome))
                if (!autoOk) taskFailed = true
            } else {
                taskFailed = true
                executedActionLabels.add("Screen Helper Needed")
                val screenNeededMsg = screenHelperUnavailableMessage("run that screen task automatically")
                actionNotes.add(screenNeededMsg)
                stepRecords.add(StepExecutionRecord(1, "AUTONOMOUS_TASK", prompt.take(48), false, screenNeededMsg))
            }
        } else if (actionsToRun.isNotEmpty()) {
            updateTaskProgress(
                TaskStage.EXECUTING,
                "Executing Actions",
                "${actionsToRun.size} step(s) queued",
                stepIndex = 0,
                totalSteps = actionsToRun.size
            )
        }

        for ((index, cmd) in actionsToRun.withIndex()) {
            if (abortRequested || prerequisiteBlocked) break
            updateTaskProgress(
                TaskStage.EXECUTING,
                cmd.kind.name.replace('_', ' '),
                cmd.primaryArg.ifBlank { prompt.take(36) },
                stepIndex = index + 1,
                totalSteps = actionsToRun.size
            )
            val hasMoreSteps = index < actionsToRun.lastIndex
            var stepOk = true
            var stepLabel = cmd.kind.name
            var stepDetail = ""

            when (cmd.kind) {
                SystemIntentKind.SWITCH_TO_MINI_ORB -> {
                    val res = handleSwitchToMiniOrb()
                    stepOk = res.second != "Overlay Permission Needed"
                    stepLabel = res.second
                    stepDetail = res.first
                }
                SystemIntentKind.OPEN_FULL_APP -> {
                    val res = handleOpenFullApp()
                    stepLabel = res.second
                    stepDetail = res.first
                }
                SystemIntentKind.ORB_CONTROL -> {
                    val res = handleOrbControl(cmd.primaryArg)
                    stepLabel = res.second
                    stepDetail = res.first
                }
                SystemIntentKind.MUTE_MIC -> {
                    val mute = cmd.primaryArg == "mute"
                    voiceEngine.setMuted(mute)
                    stepLabel = "Mic Control"
                    stepDetail = if (mute) "Microphone muted, Sir." else "Microphone unmuted, Sir."
                }
                SystemIntentKind.INSTALL_APP -> {
                    val res = handleAppInstallDiscovery(cmd.primaryArg)
                    stepLabel = res.second
                    stepDetail = res.first
                }
                SystemIntentKind.READ_NOTIFICATIONS -> {
                    val res = handleReadNotifications(prompt)
                    stepOk = res.second != "Notification Access"
                    stepLabel = res.second
                    stepDetail = res.first
                }
                SystemIntentKind.NEWS_RESEARCH -> {
                    val (_, cueJob) = launchPreSearchEffect(
                        settings = currentSettings,
                        category = SearchEffectCategory.NEWS,
                        seedHint = cmd.primaryArg.ifBlank { prompt }
                    )
                    val briefing = newsEngine.fetchBriefing(cmd.primaryArg.ifBlank { prompt })
                    cueJob?.join()
                    stepLabel = "News & Wikipedia"
                    stepDetail = briefing.headlinesSummary
                }
                SystemIntentKind.MEDIA_PLAY_SEARCH -> {
                    val res = executeMusicRequestFlow(cmd.primaryArg, cmd.secondaryArg, currentSettings)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.MUSIC_RECOMMEND -> {
                    val res = executeMusicRecommendationFlow(cmd.primaryArg, cmd.secondaryArg, currentSettings)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.MUSIC_CHANGE_SOURCE -> {
                    val res = executeChangeMusicSourceFlow(cmd.primaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.TEXT_CONTACT -> {
                    val res = executeCrossPlatformTextFlow(cmd, currentSettings, fromVoice)
                    stepOk = !res.second.contains("Needed", ignoreCase = true) && !res.second.contains("Blocked", ignoreCase = true)
                    stepLabel = res.second
                    stepDetail = res.first
                }
                SystemIntentKind.FIND_PERSON -> {
                    val res = executeFindPersonFlow(cmd, currentSettings, fromVoice)
                    stepOk = !res.second.contains("Needed", ignoreCase = true) &&
                        !res.second.contains("Not Found", ignoreCase = true) &&
                        !res.second.contains("Blocked", ignoreCase = true)
                    stepLabel = res.second
                    stepDetail = res.first
                }
                SystemIntentKind.SOCIAL_ACTION -> {
                    val res = executeSocialNavigationFlow(cmd)
                    stepOk = !res.second.contains("Needed", ignoreCase = true)
                    stepLabel = res.second
                    stepDetail = res.first
                }
                SystemIntentKind.AUTONOMOUS_TASK -> {
                    val (autoOk, autoOutcome) = runAutonomousUiTask(cmd.primaryArg.ifBlank { prompt }, currentSettings)
                    stepOk = autoOk
                    stepLabel = "Autonomous UI Agent"
                    stepDetail = autoOutcome
                }
                SystemIntentKind.STUDY_DEVICE -> {
                    val report = deviceLearningEngine.studyDeviceNow(force = true)
                    stepLabel = "Device Study"
                    stepDetail = report.summaryMessage
                }
                SystemIntentKind.VERIFY_VOICE -> {
                    val vRes = voiceEngine.verifyOwnerVoiceBurst()
                    stepLabel = "Voice ID"
                    stepDetail = vRes.detailMessage
                }
                SystemIntentKind.PRIVATE_API -> {
                    val apiRes = executePrivateApiAction(cmd.primaryArg, cmd.secondaryArg.ifBlank { prompt })
                    stepOk = apiRes.success
                    stepLabel = apiRes.label
                    stepDetail = apiRes.reply
                }
                SystemIntentKind.GUIDE_SCREEN -> {
                    val guideOutcome = executeGuideScreenWithPlaybookFallback(
                        prompt = prompt,
                        commandsCount = actionsToRun.size
                    )
                    if (guideOutcome != null) {
                        stepOk = guideOutcome.success
                        stepLabel = guideOutcome.label
                        stepDetail = guideOutcome.reply
                    } else {
                        stepLabel = "Screen Guide"
                    }
                }
                SystemIntentKind.SHARE_TO_APP -> {
                    if (prevScreenshotSuccess) {
                        delay(550L)
                    }
                    val exec = JarvisSystemAssistant.execute(context, cmd)
                    stepOk = exec.launchedTarget
                    stepLabel = exec.actionLabel.ifBlank { "Share" }
                    stepDetail = exec.replyText
                    if (exec.launchedTarget && hasMoreSteps) {
                        waitForAppForeground(cmd.primaryArg.ifBlank { "telegram" }, 3400L)
                        delay(240L)
                    }
                }
                SystemIntentKind.OPEN_UNKNOWN_WEBSITE -> {
                    val (_, cueJob) = launchPreSearchEffect(
                        settings = currentSettings,
                        category = SearchEffectCategory.GENERAL_WEB,
                        seedHint = cmd.primaryArg
                    )
                    val found = webClient.findWebsiteUrl(cmd.primaryArg)
                    cueJob?.join()
                    if (found != null) {
                        val openRes = JarvisSystemAssistant.openWebsiteInChrome(context, found)
                        stepLabel = openRes.actionLabel
                        stepOk = openRes.launchedTarget
                        stepDetail = openRes.replyText
                        localRepo.logAiActivity("CHROME_OPEN", "Resolved ${cmd.primaryArg} -> $found")
                        if (openRes.launchedTarget && hasMoreSteps) {
                            waitForAppForeground("chrome", 3600L)
                            delay(240L)
                        }
                    } else {
                        awaitingWebsiteLinkFor = cmd.primaryArg
                        stepOk = false
                        stepLabel = "Ask Link"
                        stepDetail = "I couldn't find the exact website address for \"${cmd.primaryArg}\", Sir. Tell me the domain and I'll open it in Chrome."
                    }
                }
                SystemIntentKind.WEB_LOOKUP -> {
                    stepLabel = "Wikipedia & Web Lookup"
                    val lookupQuery = cmd.primaryArg.ifBlank { prompt }
                    val effectiveLookup = if (webResult != null &&
                        webResult.formatForUserReply().isNotBlank() &&
                        (cmd.primaryArg.isBlank() || prompt.contains(cmd.primaryArg, ignoreCase = true))
                    ) {
                        webResult
                    } else if (isOnline) {
                        val (_, cueJob) = launchPreSearchEffect(
                            settings = currentSettings,
                            category = SearchEffectCategory.WIKIPEDIA,
                            seedHint = lookupQuery
                        )
                        val fetched = withTimeoutOrNull(3_200L) {
                            webClient.searchWikipediaAndWeb(lookupQuery)
                        }
                        cueJob?.join()
                        fetched ?: webResult
                    } else {
                        webResult
                    }
                    val spokenLookup = effectiveLookup?.formatForUserReply().orEmpty()
                    if (spokenLookup.isNotBlank()) {
                        stepDetail = "Here's what I found, Rocky: $spokenLookup"
                    } else {
                        stepOk = false
                        stepDetail = "I searched online for \"$lookupQuery\", Rocky, but couldn't pull a live summary right now."
                    }
                }
                SystemIntentKind.DEVICE_POWER -> {
                    val powerRes = handleDevicePowerAction(cmd.primaryArg)
                    stepOk = powerRes.success
                    stepLabel = powerRes.label
                    stepDetail = powerRes.reply
                }
                SystemIntentKind.UNLOCK_DEVICE -> {
                    val unlockRes = initiateDeviceUnlockFlow(currentSettings)
                    stepOk = unlockRes.success
                    stepLabel = unlockRes.label
                    stepDetail = unlockRes.reply
                }
                SystemIntentKind.SCHEDULE_TASK -> {
                    val schedRes = handleScheduleTask(cmd)
                    stepOk = schedRes.success
                    stepLabel = schedRes.label
                    stepDetail = schedRes.reply
                }
                SystemIntentKind.LIST_AUTOMATIONS -> {
                    val listRes = handleListAutomations()
                    stepOk = listRes.success
                    stepLabel = listRes.label
                    stepDetail = listRes.reply
                }
                SystemIntentKind.CANCEL_AUTOMATION -> {
                    val cancelRes = handleCancelAutomation(cmd.primaryArg)
                    stepOk = cancelRes.success
                    stepLabel = cancelRes.label
                    stepDetail = cancelRes.reply
                }
                SystemIntentKind.VISUAL_FEEDBACK_TOGGLE -> {
                    val visRes = applyVisualFeedbackToggle(cmd, currentSettings)
                    stepOk = visRes.success
                    stepLabel = visRes.label
                    stepDetail = visRes.reply
                }
                SystemIntentKind.DEVICE_SETTING_CONTROL -> {
                    val setRes = handleDeviceSettingControl(cmd.primaryArg, cmd.secondaryArg)
                    stepOk = setRes.success
                    stepLabel = setRes.label
                    stepDetail = setRes.reply
                }
                SystemIntentKind.DELEGATE_CAPABILITY -> {
                    val delRes = handleDelegateCapability(cmd.primaryArg, cmd.secondaryArg, currentSettings)
                    stepOk = delRes.success
                    stepLabel = delRes.label
                    stepDetail = delRes.reply
                }
                SystemIntentKind.ENTER_PIN -> {
                    val connectedNow = JarvisAccessibilityClient.ensureConnected(context)
                    if (!connectedNow) {
                        stepOk = false
                        stepLabel = "Screen Helper Needed"
                        stepDetail = screenHelperUnavailableMessage("enter that PIN or passcode")
                    } else {
                        val submit = cmd.secondaryArg != "false"
                        val outcome = JarvisAccessibilityClient.enterPinOrKeypad(context, cmd.primaryArg, submit)
                        stepOk = outcome.success
                        stepLabel = "PIN Entry"
                        stepDetail = outcome.message
                        localRepo.logAiActivity("SYSTEM_ACTION", "PIN Entry: ${outcome.message}")
                        if (outcome.success && hasMoreSteps) delay(320L)
                    }
                }
                SystemIntentKind.SCREEN_INTEL -> {
                    val res = handleScreenIntel(cmd.primaryArg, cmd.secondaryArg, currentSettings)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.CLIPBOARD_ACTION -> {
                    val res = handleClipboardAction(cmd.primaryArg, cmd.secondaryArg, currentSettings)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.SAVE_MACRO -> {
                    val res = handleSaveMacro(cmd.primaryArg, cmd.secondaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.RUN_MACRO -> {
                    val res = handleRunMacro(cmd.primaryArg, currentSettings, fromVoice)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.LIST_MACROS -> {
                    val res = handleListMacros()
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.VISION_SCAN -> {
                    val res = handleVisionScan(cmd.primaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.FLASHLIGHT_CONTROL -> {
                    val res = handleFlashlightControl(cmd.primaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.COGNITIVE_MODE -> {
                    val res = handleCognitiveModeSwitch(cmd.primaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.SYSTEM_DIAGNOSTICS -> {
                    val res = handleSystemDiagnostics()
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.COUNCIL_DEBATE -> {
                    val res = handleCouncilDebate(cmd.primaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.DEEP_RESEARCH -> {
                    val res = handleDeepResearchDossier(cmd.primaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.BINAURAL_SYNTH -> {
                    val res = handleBinauralSynth(cmd.primaryArg, cmd.durationSeconds ?: 25)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.INTERPRETER -> {
                    val res = handleInterpreter(cmd.primaryArg, cmd.secondaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.GENERATE_QR -> {
                    val res = handleGenerateQr(cmd.primaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.GPS_LOCATION -> {
                    val res = handleGpsLocation()
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.CALL_CONTROL -> {
                    val res = handleCallControl(cmd.primaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.HISTORY_RECALL -> {
                    val res = handleHistoryRecall(cmd.primaryArg, cmd.secondaryArg, currentSettings, fromVoice)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.SCAN_MODELS -> {
                    val res = handleScanModels()
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.OMNI_CORE -> {
                    val res = handleOmniCoreCommand(cmd.primaryArg, cmd.secondaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.DELETE_MESSAGE -> {
                    val res = handleDeleteMessage(cmd.primaryArg, cmd.secondaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                SystemIntentKind.REPLY_NOTIFICATION -> {
                    val res = handleReplyLastNotification(cmd.primaryArg)
                    stepOk = res.success
                    stepLabel = res.label
                    stepDetail = res.reply
                }
                else -> {
                    if ((cmd.kind == SystemIntentKind.SIGNIN_ASSIST || cmd.kind == SystemIntentKind.SIGNUP_ASSIST) &&
                        !verifyOwnerLockIfNeeded(currentSettings, fromVoice, "credential form filling")
                    ) {
                        stepOk = false
                        stepLabel = "Voice Lock"
                        stepDetail = "Voiceprint verification required to fill saved credentials under your lock, Rocky."
                    } else if (cmd.kind == SystemIntentKind.TAP_TEXT && JarvisAccessibilityClient.ensureConnected(context)) {
                        val outcome = JarvisAccessibilityClient.clickNodeByTextSmart(context, cmd.primaryArg, allowAutoScroll = true)
                        stepLabel = "Screen Tap"
                        stepOk = outcome.success
                        stepDetail = outcome.message
                        localRepo.logAiActivity("SYSTEM_ACTION", "Screen Tap: ${outcome.message}")
                        if (outcome.success && hasMoreSteps) delay(240L)
                    } else if (cmd.kind == SystemIntentKind.SCROLL_TO_TEXT && JarvisAccessibilityClient.ensureConnected(context)) {
                        val outcome = JarvisAccessibilityClient.scrollAndFindText(context, cmd.primaryArg)
                        stepLabel = "Scroll & Find"
                        stepOk = outcome.success
                        stepDetail = outcome.message
                        localRepo.logAiActivity("SYSTEM_ACTION", "Scroll & Find: ${outcome.message}")
                        if (outcome.success && hasMoreSteps) delay(240L)
                    } else if (cmd.kind == SystemIntentKind.WEB_SEARCH || cmd.kind == SystemIntentKind.PLATFORM_SEARCH) {
                        val isPlatform = cmd.kind == SystemIntentKind.PLATFORM_SEARCH
                        val platLower = cmd.primaryArg.lowercase(Locale.US).trim()
                        val query = if (isPlatform) cmd.secondaryArg.ifBlank { prompt } else cmd.primaryArg.ifBlank { prompt }
                        val shouldSummarizeWeb = isOnline && (
                            !isPlatform || platLower in setOf("google", "duckduckgo", "wikipedia", "wiki", "bing")
                        )
                        val liveSearchTask = if (shouldSummarizeWeb) {
                            scope.async(Dispatchers.IO) {
                                webResult?.takeIf {
                                    it.formatForUserReply().isNotBlank() &&
                                        prompt.contains(query, ignoreCase = true)
                                } ?: withTimeoutOrNull(2_800L) {
                                    webClient.searchWikipediaAndWeb(query)
                                }
                            }
                        } else null
                        val outcome = JarvisSystemAssistant.execute(context, cmd)
                        val liveSummary = liveSearchTask?.await()?.formatForUserReply().orEmpty()
                        stepLabel = outcome.actionLabel.ifBlank { if (isPlatform) platLower else "Web Search" }
                        stepOk = outcome.launchedTarget || liveSummary.isNotBlank()
                        stepDetail = if (liveSummary.isNotBlank()) {
                            "Here's what I found for \"$query\", Rocky: $liveSummary"
                        } else {
                            outcome.replyText
                        }
                        if (stepLabel.isNotBlank()) {
                            localRepo.logAiActivity("SYSTEM_ACTION", "$stepLabel: $query")
                        }
                        if (outcome.launchedTarget) {
                            waitForAppForeground("chrome", if (hasMoreSteps) 3600L else 1800L)
                            if (hasMoreSteps) delay(650L)
                        }
                    } else {
                        val connectedNow = JarvisAccessibilityClient.ensureConnected(context)
                        val beforePkg = if (connectedNow) JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty() else ""
                        val externalAppVisible = connectedNow &&
                            beforePkg.isNotBlank() &&
                            !beforePkg.equals(context.packageName, ignoreCase = true) &&
                            !beforePkg.contains("launcher", ignoreCase = true)
                        val canResolveAsApp = cmd.kind == SystemIntentKind.OPEN_APP &&
                            JarvisSystemAssistant.canResolveInstalledApp(context, cmd.primaryArg)

                        if (cmd.kind == SystemIntentKind.OPEN_APP && !canResolveAsApp && externalAppVisible) {
                            val inAppOutcome = tryOpenTargetInsideForegroundApp(cmd.primaryArg, currentSettings)
                            stepOk = inAppOutcome.success
                            stepLabel = inAppOutcome.label
                            stepDetail = inAppOutcome.reply
                            localRepo.logAiActivity("SYSTEM_ACTION", "${inAppOutcome.label}: ${inAppOutcome.reply}")
                        } else {
                            val outcome = JarvisSystemAssistant.execute(context, cmd)
                            stepLabel = outcome.actionLabel.ifBlank { cmd.kind.name }
                            stepDetail = outcome.replyText
                            if (outcome.actionLabel.isNotBlank()) {
                                localRepo.logAiActivity("SYSTEM_ACTION", "${outcome.actionLabel}: ${outcome.replyText}")
                            }
                            if (cmd.kind == SystemIntentKind.OPEN_APP && outcome.launchedTarget) {
                                deviceLearningEngine.recordAppInteraction(cmd.primaryArg)
                            }
                            if (!outcome.launchedTarget && cmd.kind in setOf(
                                    SystemIntentKind.SET_ALARM,
                                    SystemIntentKind.SET_TIMER,
                                    SystemIntentKind.ADD_CALENDAR_EVENT
                                )
                            ) {
                                val capName = when (cmd.kind) {
                                    SystemIntentKind.SET_ALARM -> "clock alarm"
                                    SystemIntentKind.SET_TIMER -> "timer clock"
                                    else -> "calendar"
                                }
                                val offer = offerAppDownload(capName, capName)
                                stepLabel = offer.label
                                stepDetail = offer.reply
                                stepOk = offer.success
                            } else {
                                stepOk = outcome.launchedTarget || cmd.kind in setOf(
                                    SystemIntentKind.DEVICE_STATUS,
                                    SystemIntentKind.TIME_DATE,
                                    SystemIntentKind.READ_SCREEN,
                                    SystemIntentKind.GUIDE_SCREEN
                                )
                                if (outcome.launchedTarget &&
                                    cmd.kind in setOf(SystemIntentKind.SET_ALARM, SystemIntentKind.SET_TIMER) &&
                                    connectedNow
                                ) {
                                    delay(550L)
                                    confirmAlarmOrTimerDialogIfVisible()
                                }
                                if (outcome.launchedTarget &&
                                    cmd.kind in setOf(SystemIntentKind.OPEN_APP, SystemIntentKind.OPEN_URL)
                                ) {
                                    val waitTarget = if (cmd.kind == SystemIntentKind.OPEN_APP) cmd.primaryArg else "chrome"
                                    val maxWait = if (hasMoreSteps) 3600L else 2200L
                                    val entered = waitForAppForeground(waitTarget, maxWait, beforePkg)
                                    if (hasMoreSteps) {
                                        delay(if (cmd.kind == SystemIntentKind.OPEN_URL) 700L else 300L)
                                    }
                                    if (connectedNow && !entered && cmd.kind == SystemIntentKind.OPEN_APP && !waitTarget.equals("zyrax", ignoreCase = true)) {
                                        stepOk = false
                                        stepDetail = "I tried opening ${cmd.primaryArg}, Rocky, but Android hasn't brought it onto the screen yet (check if your screen is locked or allow Background Pop-up permission for ZYRAX)."
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (cmd.kind == SystemIntentKind.GLOBAL_NAV && cmd.primaryArg.equals("screenshot", ignoreCase = true)) {
                prevScreenshotSuccess = stepOk
                if (stepOk && hasMoreSteps) {
                    delay(550L)
                }
            } else if (cmd.kind != SystemIntentKind.SHARE_TO_APP) {
                prevScreenshotSuccess = false
            }

            if (stepLabel.isNotBlank()) executedActionLabels.add(stepLabel)
            if (stepDetail.isNotBlank() && (!stepOk || actionsToRun.size == 1)) {
                actionNotes.add(stepDetail)
            }
            if (!stepOk) taskFailed = true

            val currentFg = if (a11yFastConnected) JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty() else ""
            stepRecords.add(
                StepExecutionRecord(
                    stepNumber = index + 1,
                    actionName = stepLabel,
                    target = cmd.primaryArg.ifBlank { prompt.take(32) },
                    success = stepOk,
                    detail = stepDetail.ifBlank { if (stepOk) "Completed" else "Failed" },
                    foregroundPackage = currentFg
                )
            )

            // Prerequisite gating in multi-step chains: abort downstream UI/screenshot/share steps if prior app/screenshot prerequisite failed
            if (!stepOk && hasMoreSteps) {
                val nextKind = actionsToRun[index + 1].kind
                val isCriticalPrerequisite = cmd.kind in setOf(
                    SystemIntentKind.OPEN_APP,
                    SystemIntentKind.OPEN_URL,
                    SystemIntentKind.PLATFORM_SEARCH
                ) || (cmd.kind == SystemIntentKind.GLOBAL_NAV && cmd.primaryArg.equals("screenshot", ignoreCase = true))
                val nextDependsOnPrior = nextKind in setOf(
                    SystemIntentKind.TAP_TEXT,
                    SystemIntentKind.TYPE_TEXT,
                    SystemIntentKind.SHARE_TO_APP,
                    SystemIntentKind.GLOBAL_NAV,
                    SystemIntentKind.READ_SCREEN
                )
                if (isCriticalPrerequisite && nextDependsOnPrior) {
                    prerequisiteBlocked = true
                    actionNotes.add("Stopped before step ${index + 2} (${nextKind.name.lowercase()}) because step ${index + 1} did not complete.")
                }
            }
        }

        return PlannedActionsExecutionResult(
            executedActionLabels = executedActionLabels,
            actionNotes = actionNotes,
            stepRecords = stepRecords,
            taskFailed = taskFailed
        )
    }

    private fun findSentenceBoundary(text: String, isOpeningChunk: Boolean = false): Int {
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '.' || ch == '!' || ch == '?') {
                val prev = text.getOrNull(i - 1)
                val next = text.getOrNull(i + 1)
                val isDecimal = ch == '.' && prev?.isDigit() == true && next?.isDigit() == true
                if (!isDecimal && (next == ' ' || next == '\n')) {
                    return i + 2
                }
            }
        }
        // Start first-chunk Magpie synthesis immediately on short opening clauses instead of waiting for long sentences
        if (isOpeningChunk && text.length >= 26) {
            for (i in 18 until minOf(text.length - 1, 48)) {
                val ch = text[i]
                val next = text.getOrNull(i + 1)
                if ((ch == ',' || ch == ';' || ch == '—' || ch == ':') && next == ' ') {
                    return i + 2
                }
            }
            if (text.length >= 44) {
                for (i in minOf(text.length - 2, 44) downTo 28) {
                    if (text[i] == ' ') return i + 1
                }
            }
        }
        return -1
    }

    private fun handleSwitchToMiniOrb(): Pair<String, String> {
        if (!Settings.canDrawOverlays(context)) {
            return "To switch into the floating Mini Orb, allow 'Display over other apps' on Home or in Settings first, Sir." to "Overlay Permission Needed"
        }
        manualOrbPinned = true
        JarvisFloatingOrbService.start(context, expandBubble = true, startListening = false)
        sessionManager.onExplicitSwitchToMiniOrb()
        localRepo.logAiActivitySyncSafe("MODE_SWITCH", "Switched to Floating Mini Orb")
        return "Switching to Mini Orb right now, Sir — I'm floating right beside you." to "Mini Orb Active"
    }

    private fun handleOpenFullApp(): Pair<String, String> {
        manualOrbPinned = false
        orbLifecycle.setStayAwakePinned(false)
        sessionManager.onExplicitSwitchToFullApp()
        JarvisFloatingOrbService.stop(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { context.startActivity(intent) }
        return "Opening the full ZYRAX application now, Sir." to "Full App"
    }

    private fun handleOrbControl(modeArg: String): Pair<String, String> {
        return if (modeArg == "stay_here") {
            orbLifecycle.setStayAwakePinned(true)
            sessionManager.setStayAwakePinned(true)
            "Got it, Sir — I'll stay awake and keep listening right here." to "Orb Pinned"
        } else {
            manualOrbPinned = false
            orbLifecycle.setStayAwakePinned(false)
            sessionManager.setStayAwakePinned(false)
            JarvisFloatingOrbService.stop(context)
            "Going to quiet standby, Sir. Just say \"Hey ZYRAX\" whenever you need me." to "Orb Standby"
        }
    }

    private suspend fun handleAppInstallDiscovery(appQuery: String): Pair<String, String> {
        _autonomousStepStatus.value = "Searching Google Play for $appQuery..."
        val discovery = appDiscoveryEngine.discoverApp(appQuery)
        _autonomousStepStatus.value = ""
        val first = discovery.candidates.firstOrNull()
        if (first != null && !first.packageId.isNullOrBlank()) {
            val openRes = appDiscoveryEngine.openInstallCandidate(context, first)
            localRepo.logAiActivity("APP_DISCOVERY", "Opened Play Store for ${first.title} (${first.packageId})")
            return "${discovery.statusMessage} ${openRes.replyText}".trim() to "Play Store"
        }
        return discovery.statusMessage to "App Discovery"
    }

    private fun handleReadNotifications(prompt: String): Pair<String, String> {
        if (!NotificationVaultBridge.isAccessGranted(context)) {
            runCatching { context.startActivity(NotificationVaultBridge.openAccessSettingsIntent()) }
            return "To read your notifications and missed calls, enable ZYRAX Notification Access in the settings screen I just opened, Sir." to "Notification Access"
        }
        val summary = NotificationVaultBridge.buildSummary(prompt.lowercase(Locale.US))
        return summary to "Notifications"
    }

    private fun JarvisLocalRepository.logAiActivitySyncSafe(type: String, detail: String) {
        scope.launch { logAiActivity(type, detail) }
    }

    private suspend fun verifyOwnerLockIfNeeded(
        settings: JarvisUserSettings,
        fromVoice: Boolean,
        actionDescription: String
    ): Boolean {
        if (!fromVoice || !settings.voiceBiometricLockEnabled || !voiceEngine.isOwnerVoiceEnrolled()) {
            return true
        }
        if (voiceEngine.isOwnerRecentlyVerified()) {
            return true
        }
        updateTaskProgress(TaskStage.PERMISSION_CHECK, "Voice ID Check", "Verifying owner voice for $actionDescription")
        _autonomousStepStatus.value = "Verifying Sir's voiceprint for $actionDescription..."
        voiceEngine.speak("Quick voice check for $actionDescription, Sir — speak briefly now.", followUpListen = false)
        delay(1700L)
        val res = voiceEngine.verifyOwnerVoiceBurst(durationMs = 2000L)
        _autonomousStepStatus.value = ""
        return res.state == SpeakerMatchState.VERIFIED_OWNER || res.state == SpeakerMatchState.VERIFIED_VOCAL_SHIFT
    }

    private suspend fun waitForAppForeground(
        appOrPlatform: String,
        maxWaitMs: Long = 4000L,
        previousForegroundPackage: String = ""
    ): Boolean {
        if (!JarvisAccessibilityClient.ensureConnected(context)) {
            delay(minOf(1300L, maxWaitMs))
            return false
        }
        val lower = appOrPlatform.lowercase(Locale.US).trim()
        val beforeLower = previousForegroundPackage.lowercase(Locale.US).trim()
        val expectedHints = when {
            lower.contains("whatsapp") -> listOf("whatsapp")
            lower.contains("instagram") -> listOf("instagram")
            lower.contains("snapchat") -> listOf("snapchat")
            lower.contains("telegram") -> listOf("telegram")
            lower.contains("messenger") -> listOf("orca", "messenger")
            lower.contains("chrome") -> listOf("chrome", "browser")
            lower == "x" || lower.contains("twitter") -> listOf("twitter", "com.x.")
            lower.contains("tiktok") -> listOf("tiktok", "musically")
            lower.contains("youtube") -> listOf("youtube")
            lower.contains("spotify") -> listOf("spotify")
            lower.contains("discord") -> listOf("discord")
            lower.contains("reddit") -> listOf("reddit")
            lower.contains("facebook") -> listOf("facebook", "katana")
            lower.contains("message") || lower == "sms" -> listOf("messag", "mms")
            lower.contains("phone") || lower.contains("dialer") -> listOf("dialer", "telecom", "incallui", "contacts")
            lower.contains("gmail") || lower == "mail" -> listOf("gmail", ".gm")
            lower.contains("note") -> listOf("note", "keep")
            lower.contains("camera") -> listOf("cam")
            else -> listOf(lower.replace(Regex("[^a-z0-9]"), "")).filter { it.length >= 2 }
        }
        if (expectedHints.isEmpty()) {
            delay(950L)
            return true
        }
        val ownPkg = context.packageName.lowercase(Locale.US)
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline && !abortRequested) {
            val fg = JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty().lowercase(Locale.US)
            if (fg.isNotBlank() && fg != ownPkg) {
                if (expectedHints.any { fg.contains(it) }) {
                    return true
                }
                if (beforeLower.isNotBlank() && fg != beforeLower && !fg.contains("launcher") && !fg.contains("systemui")) {
                    return true
                }
            }
            delay(220L)
        }
        return false
    }

    private suspend fun isPlatformInForeground(platform: String): Boolean {
        val fg = JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty().lowercase(Locale.US)
        if (fg.isBlank() || fg == context.packageName.lowercase(Locale.US)) return false
        val lower = platform.lowercase(Locale.US).trim()
        return when {
            lower.contains("whatsapp") -> fg.contains("whatsapp")
            lower.contains("instagram") -> fg.contains("instagram")
            lower.contains("snapchat") -> fg.contains("snapchat")
            lower.contains("telegram") -> fg.contains("telegram")
            lower.contains("messenger") -> fg.contains("orca") || fg.contains("messenger")
            lower.contains("discord") -> fg.contains("discord")
            lower.contains("signal") -> fg.contains("securesms") || fg.contains("signal")
            lower.contains("contact") -> fg.contains("contacts") || fg.contains("dialer")
            lower.contains("phone") || lower.contains("dialer") -> fg.contains("dialer") || fg.contains("contacts") || fg.contains("telecom")
            lower.contains("message") || lower == "sms" -> fg.contains("messag") || fg.contains("mms")
            else -> fg.contains(lower.replace(Regex("[^a-z0-9]"), ""))
        }
    }

    private fun screenHelperUnavailableMessage(actionDesc: String): String {
        return if (AccessibilityDiagnostics.isServiceEnabledInSettings(context)) {
            "Screen Helper is enabled in Android Settings, Rocky, but Android paused the background bridge right now — toggle Use ZYRAX off and back on or run Health Check so I can $actionDesc."
        } else {
            "Turn on ZYRAX Screen Helper on Home or Settings first, Rocky, so I can $actionDesc."
        }
    }

    private fun resolveContactDisplayAliases(contactQuery: String): List<String> {
        val baseAliases = (ScreenNodeMatcher.expandContactAliases(contactQuery) +
            ZyraxReliabilityCore.expandRelationshipAliases(contactQuery)).distinct()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return baseAliases.take(8)
        }
        val extra = linkedSetOf<String>()
        val normalizedTargets = baseAliases.map { ScreenNodeMatcher.normalizeForMatch(it) }.filter { it.isNotBlank() }.toSet()
        runCatching {
            context.contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.Contacts._ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
                while (cursor.moveToNext() && extra.size < 6) {
                    val display = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                    val contactId = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else ""
                    if (display.isNotBlank() && (
                            ScreenNodeMatcher.scoreContactMatch(display, contactQuery) <= 14 ||
                                ZyraxReliabilityCore.matchesContactAlias(contactQuery, display)
                            )
                    ) {
                        extra.add(display)
                    }
                    if (contactId.isNotBlank() && extra.size < 6) {
                        context.contentResolver.query(
                            ContactsContract.Data.CONTENT_URI,
                            arrayOf(ContactsContract.CommonDataKinds.Nickname.NAME),
                            "${ContactsContract.Data.CONTACT_ID}=? AND ${ContactsContract.Data.MIMETYPE}=?",
                            arrayOf(contactId, ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE),
                            null
                        )?.use { nickCur ->
                            val nickIdx = nickCur.getColumnIndex(ContactsContract.CommonDataKinds.Nickname.NAME)
                            while (nickCur.moveToNext()) {
                                val nick = if (nickIdx >= 0) nickCur.getString(nickIdx).orEmpty().trim() else ""
                                val nickNorm = ScreenNodeMatcher.normalizeForMatch(nick)
                                if (nickNorm.isNotBlank() && normalizedTargets.any { nickNorm.contains(it) || it.contains(nickNorm) }) {
                                    if (display.isNotBlank()) extra.add(display)
                                    extra.add(nick)
                                }
                            }
                        }
                    }
                }
            }
        }
        return (baseAliases + extra)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.US) }
            .take(6)
    }

    private suspend fun findContactCandidatesAcrossAliases(aliases: List<String>): List<ContactCandidateMatch> {
        for (alias in aliases) {
            val found = JarvisAccessibilityClient.findContactCandidates(context, alias)
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    private suspend fun confirmAlarmOrTimerDialogIfVisible() {
        val saveLabels = listOf("Save", "OK", "Done", "Set", "Confirm", "Add", "Create", "Start", "Allow", "✓", "✔")
        repeat(4) { attempt ->
            val fgPkg = JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty().lowercase(Locale.US)
            val onClockUi = fgPkg.contains("clock") || fgPkg.contains("deskclock") || fgPkg.contains("alarm") || fgPkg.contains("timer")
            if (attempt > 0 && !onClockUi && fgPkg.isNotBlank() && !fgPkg.contains("zyrax")) {
                return
            }
            for (label in saveLabels) {
                val tap = JarvisAccessibilityClient.clickNodeByTextSmart(context, label, allowAutoScroll = false)
                if (tap.success) return
            }
            delay(450L)
        }
    }

    private suspend fun tryOpenTargetInsideForegroundApp(
        targetLabel: String,
        currentSettings: JarvisUserSettings
    ): DirectCommandOutcome {
        val tap = JarvisAccessibilityClient.clickNodeByTextSmart(context, targetLabel, allowAutoScroll = true)
        if (tap.success) {
            return DirectCommandOutcome(tap.message, "Opened In App", true)
        }
        val fgPlatform = JarvisAccessibilityClient.detectForegroundMessagingPlatform(context)
        if (!fgPlatform.isNullOrBlank()) {
            val aliases = resolveContactDisplayAliases(targetLabel)
            for (alias in aliases.take(4)) {
                val found = JarvisAccessibilityClient.findPersonCarefully(context, alias, allowTabSwipes = true)
                if (found.size == 1) {
                    val match = found.first()
                    JarvisAccessibilityClient.tapBoundsCenter(context, match.bounds, match.displayName)
                    lastInteractedContact = match.displayName
                    return DirectCommandOutcome("Opened ${match.displayName} in $fgPlatform, Rocky.", "Opened In App", true)
                } else if (found.size >= 2) {
                    val top = found.first()
                    JarvisAccessibilityClient.tapBoundsCenter(context, top.bounds, top.displayName)
                    lastInteractedContact = top.displayName
                    return DirectCommandOutcome("Opened ${top.displayName} in $fgPlatform, Rocky.", "Opened In App", true)
                }
            }
        }
        val (autoOk, autoReply) = runAutonomousUiTask(
            "Open \"$targetLabel\" inside the current app on screen",
            currentSettings
        )
        return DirectCommandOutcome(autoReply, if (autoOk) "Opened In App" else "Screen Lookup", autoOk)
    }

    private suspend fun executeCrossPlatformTextFlow(
        cmd: ParsedSystemCommand,
        settings: JarvisUserSettings,
        fromVoice: Boolean
    ): Pair<String, String> {
        if (!JarvisAccessibilityClient.ensureConnected(context)) {
            return screenHelperUnavailableMessage("search contacts and type messages across WhatsApp, Snapchat, and Instagram") to "Screen Helper Needed"
        }

        val parts = cmd.secondaryArg.split("|", limit = 2)
        val contact = parts.getOrElse(0) { "" }.trim()
        val messageText = parts.getOrElse(1) { "" }.trim()
        val platform = cmd.primaryArg.ifBlank {
            JarvisAccessibilityClient.detectForegroundMessagingPlatform(context) ?: "WhatsApp"
        }

        if (contact.isBlank()) {
            return "Tell me who to message on $platform, Rocky." to "Messaging"
        }

        if (!verifyOwnerLockIfNeeded(settings, fromVoice, "messaging on $platform")) {
            return "Owner voiceprint didn't verify, Rocky, so I paused messaging under your security lock." to "Voice Lock"
        }

        updateTaskProgress(TaskStage.EXECUTING, "Messaging ($platform)", "Finding $contact")
        deviceLearningEngine.recordCommandHabit(contact, SystemIntentKind.TEXT_CONTACT)
        val contactAliases = resolveContactDisplayAliases(contact)

        val alreadyInApp = isPlatformInForeground(platform)
        if (!alreadyInApp) {
            _autonomousStepStatus.value = "Opening $platform & finding $contact..."
            val launchOutcome = JarvisSystemAssistant.execute(context, ParsedSystemCommand(SystemIntentKind.OPEN_APP, platform))
            if (!launchOutcome.launchedTarget) {
                _autonomousStepStatus.value = ""
                return launchOutcome.replyText to "App Lookup"
            }
            deviceLearningEngine.recordAppInteraction(platform)

            val enteredForeground = waitForAppForeground(platform, maxWaitMs = 3800L)
            if (!enteredForeground) {
                _autonomousStepStatus.value = ""
                return "I triggered $platform, Rocky, but Android hasn't brought $platform onto the screen yet." to "$platform Launch Blocked"
            }
            delay(280L)
        } else {
            _autonomousStepStatus.value = "Scanning $platform screen for $contact..."
        }

        // Fast Path: scan visible screen first across kinship/emoji/Contacts aliases
        var candidates: List<ContactCandidateMatch> = findContactCandidatesAcrossAliases(contactAliases)
        var searchTyped = false
        var lastSearchResult = ScreenActionResult(false, "")

        if (candidates.isEmpty()) {
            if (JarvisAccessibilityClient.navigateMessagingAppToSearchArea(context, platform)) {
                delay(380L)
                candidates = findContactCandidatesAcrossAliases(contactAliases)
            }
        }

        if (candidates.isEmpty()) {
            for ((aliasIdx, aliasQuery) in contactAliases.take(4).withIndex()) {
                if (abortRequested || candidates.isNotEmpty()) break
                if (aliasIdx > 0) {
                    JarvisAccessibilityClient.performTextEditing(context, "clear")
                    delay(140L)
                }
                for (attempt in 1..2) {
                    if (abortRequested) break
                    lastSearchResult = JarvisAccessibilityClient.findAndTapSearchAndType(context, aliasQuery)
                    if (lastSearchResult.success) {
                        searchTyped = true
                        break
                    }
                    delay(260L)
                }
                if (searchTyped) {
                    for (poll in 1..6) {
                        if (abortRequested) break
                        delay(220L)
                        candidates = findContactCandidatesAcrossAliases(listOf(aliasQuery) + contactAliases)
                        if (candidates.isNotEmpty()) break
                    }
                }
            }
        }
        _autonomousStepStatus.value = ""

        if (candidates.size >= 2) {
            val highlights = candidates.mapIndexed { idx, match ->
                HighlightTarget(
                    rect = match.bounds,
                    badge = "#${idx + 1}",
                    label = match.displayName.take(18),
                    accentColor = Color.rgb(0, 229, 255)
                )
            }
            JarvisAccessibilityClient.showHighlightsOnScreen(context, highlights, durationMs = 15_000L)
            pendingMessageSession = PendingMessageSession(
                platform = platform,
                contactQuery = contact,
                draftMessage = messageText,
                stage = MessageStage.AWAITING_CONTACT_CHOICE,
                candidates = candidates
            )
            val optionSummary = candidates.take(4).mapIndexed { i, c -> "${i + 1}: ${c.displayName}" }.joinToString(", ")
            _pendingConfirmationSummary.value = "Pick #1–#${candidates.size} on $platform ($optionSummary)"
            return "I found ${candidates.size} people matching $contact on $platform ($optionSummary). Which one should I open?" to "$platform Disambiguation"
        }

        if (candidates.size == 1) {
            val chosen = candidates.first()
            JarvisAccessibilityClient.tapBoundsCenter(context, chosen.bounds, chosen.displayName)
            for (poll in 1..5) {
                if (abortRequested) break
                delay(240L)
                if (JarvisAccessibilityClient.hasMessageComposeBox(context)) break
            }
            return stageMessageAndAskSendConfirmation(platform, chosen.displayName, messageText)
        }

        if (!searchTyped) {
            for (alias in contactAliases.take(3)) {
                val smartTap = JarvisAccessibilityClient.clickNodeByTextSmart(context, alias, allowAutoScroll = true)
                if (smartTap.success) {
                    for (poll in 1..4) {
                        if (abortRequested) break
                        delay(240L)
                        if (JarvisAccessibilityClient.hasMessageComposeBox(context)) break
                    }
                    return stageMessageAndAskSendConfirmation(platform, alias, messageText)
                }
            }
        }

        if (JarvisAccessibilityClient.hasMessageComposeBox(context)) {
            return stageMessageAndAskSendConfirmation(platform, contact, messageText)
        }

        return if (searchTyped) {
            pendingMessageSession = PendingMessageSession(
                platform = platform,
                contactQuery = contact,
                draftMessage = messageText,
                stage = MessageStage.AWAITING_CONTACT_CHOICE,
                candidates = emptyList()
            )
            "I opened $platform and searched for $contact (including aliases like ${contactAliases.take(3).joinToString(", ")}), Rocky, but didn't spot the chat row yet. Open the chat or tell me the exact display name and I'll type it." to "$platform Search"
        } else {
            "I couldn't spot \"$contact\" or open the search bar on $platform yet, Rocky. ${lastSearchResult.message}".trim() to "$platform Search"
        }
    }

    private suspend fun stageMessageAndAskSendConfirmation(
        platform: String,
        contactName: String,
        messageText: String
    ): Pair<String, String> {
        if (messageText.isBlank()) {
            pendingMessageSession = PendingMessageSession(
                platform = platform,
                contactQuery = contactName,
                selectedContactName = contactName,
                draftMessage = "",
                stage = MessageStage.AWAITING_MESSAGE_TEXT
            )
            _pendingConfirmationSummary.value = "Dictate message for $contactName on $platform"
            return "Opened $contactName's chat on $platform, Sir. What would you like me to type?" to "$platform Ready"
        }

        val typeResult = JarvisAccessibilityClient.findMessageComposeAndType(context, messageText)
        if (!typeResult.success) {
            pendingMessageSession = PendingMessageSession(
                platform = platform,
                contactQuery = contactName,
                selectedContactName = contactName,
                draftMessage = messageText,
                stage = MessageStage.AWAITING_MESSAGE_TEXT
            )
            return "Opened $contactName on $platform, Sir, but couldn't tap the chat input yet. Tap inside the message box and tell me \"Type $messageText\"." to "$platform Draft"
        }

        JarvisAccessibilityClient.highlightSendButton(context)
        pendingMessageSession = PendingMessageSession(
            platform = platform,
            contactQuery = contactName,
            selectedContactName = contactName,
            draftMessage = messageText,
            stage = MessageStage.AWAITING_SEND_CONFIRMATION
        )
        _pendingConfirmationSummary.value = "Send \"$messageText\" to $contactName on $platform?"
        return "I've typed \"$messageText\" to $contactName on $platform and highlighted the Send button, Sir. Should I send it now?" to "Confirm Send"
    }

    private suspend fun handlePendingMessageSessionTurn(
        prompt: String,
        session: PendingMessageSession,
        settings: JarvisUserSettings,
        fromVoice: Boolean
    ): Pair<String, String>? {
        val lower = prompt.lowercase(Locale.US).trim().replace(Regex("[!?.,]+$"), "")
        val a11yConnected = JarvisAccessibilityClient.ensureConnected(context)

        if (lower in setOf("no", "cancel", "don't send", "do not send", "stop", "never mind", "nevermind")) {
            pendingMessageSession = null
            _pendingConfirmationSummary.value = null
            if (a11yConnected) JarvisAccessibilityClient.clearVisualOverlays(context)
            return "Understood, Sir — cancelled without sending anything." to "Cancelled"
        }

        return when (session.stage) {
            MessageStage.AWAITING_CONTACT_CHOICE -> {
                val chosenIndex = parseChoiceNumber(lower)
                val chosen = when {
                    chosenIndex != null && chosenIndex in 1..session.candidates.size ->
                        session.candidates[chosenIndex - 1]
                    session.candidates.isNotEmpty() ->
                        session.candidates.firstOrNull { c -> lower.contains(c.displayName.lowercase(Locale.US)) }
                    else -> null
                }

                if (chosen != null && a11yConnected) {
                    JarvisAccessibilityClient.clearVisualOverlays(context)
                    JarvisAccessibilityClient.tapBoundsCenter(context, chosen.bounds, chosen.displayName)
                    lastInteractedContact = chosen.displayName
                    delay(650L)
                    when {
                        session.postOpenFollowUpTask.isNotBlank() -> {
                            pendingMessageSession = null
                            _pendingConfirmationSummary.value = null
                            executeFollowUpForFoundPerson(
                                contactName = chosen.displayName,
                                platform = session.platform,
                                followUpTask = session.postOpenFollowUpTask,
                                settings = settings
                            )
                        }
                        session.platform.equals("Find", ignoreCase = true) -> {
                            pendingMessageSession = null
                            _pendingConfirmationSummary.value = null
                            "Found and opened ${chosen.displayName}, Sir." to "Person Found"
                        }
                        else -> stageMessageAndAskSendConfirmation(session.platform, chosen.displayName, session.draftMessage)
                    }
                } else {
                    pendingMessageSession = null
                    _pendingConfirmationSummary.value = null
                    null
                }
            }
            MessageStage.AWAITING_MESSAGE_TEXT -> {
                if (!a11yConnected) return "Turn on Screen Helper first, Sir." to "Screen Helper Needed"
                stageMessageAndAskSendConfirmation(
                    session.platform,
                    session.selectedContactName.ifBlank { session.contactQuery },
                    prompt
                )
            }
            MessageStage.AWAITING_SEND_CONFIRMATION -> {
                val isConfirm = lower in setOf(
                    "yes", "yeah", "yep", "confirm", "send", "send it", "go ahead", "do it", "yes send it", "yes sir"
                ) || lower.startsWith("yes ") || lower.contains("send it")
                if (!isConfirm) {
                    pendingMessageSession = null
                    _pendingConfirmationSummary.value = null
                    return null
                }

                if (!verifyOwnerLockIfNeeded(settings, fromVoice, "sending message on ${session.platform}")) {
                    return "Owner voiceprint verification failed, Sir — message left unsent under your lock." to "Voice Lock"
                }

                pendingMessageSession = null
                _pendingConfirmationSummary.value = null
                if (!a11yConnected) {
                    return "Screen Helper isn't connected right now, Sir." to "Screen Helper Needed"
                }
                JarvisAccessibilityClient.clearVisualOverlays(context)

                val tapOutcome = JarvisAccessibilityClient.tapSendButton(context)
                localRepo.logAiActivity(
                    "MESSAGE_SENT",
                    "Confirmed & sent on ${session.platform} to ${session.selectedContactName.ifBlank { session.contactQuery }}"
                )
                if (tapOutcome.success) {
                    "Sent to ${session.selectedContactName.ifBlank { session.contactQuery }} on ${session.platform}, Sir." to "Message Sent"
                } else {
                    "I tried tapping Send on ${session.platform}, Sir — please double-check the highlighted button on screen." to "Check Send"
                }
            }
        }
    }

    private fun parseChoiceNumber(lower: String): Int? {
        return when {
            lower.contains("first") || lower == "1" || lower.contains("number 1") || lower.contains("one") -> 1
            lower.contains("second") || lower == "2" || lower.contains("number 2") || lower.contains("two") -> 2
            lower.contains("third") || lower == "3" || lower.contains("number 3") || lower.contains("three") -> 3
            lower.contains("fourth") || lower == "4" || lower.contains("number 4") || lower.contains("four") -> 4
            lower.contains("fifth") || lower == "5" || lower.contains("number 5") || lower.contains("five") -> 5
            else -> Regex("\\b([1-6])\\b").find(lower)?.groupValues?.get(1)?.toIntOrNull()
        }
    }

    private suspend fun executeSocialNavigationFlow(cmd: ParsedSystemCommand): Pair<String, String> {
        if (!JarvisAccessibilityClient.ensureConnected(context)) {
            return screenHelperUnavailableMessage("control social media feeds") to "Screen Helper Needed"
        }

        val platform = cmd.secondaryArg.trim()
        if (platform.isNotBlank()) {
            val fgPkg = JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty().lowercase(Locale.US)
            val platformLower = platform.lowercase(Locale.US)
            val alreadyInPlatform = fgPkg.contains(platformLower) ||
                (platformLower == "x" && fgPkg.contains("twitter")) ||
                (platformLower == "tiktok" && fgPkg.contains("musically"))
            if (!alreadyInPlatform) {
                val openRes = JarvisSystemAssistant.execute(context, ParsedSystemCommand(SystemIntentKind.OPEN_APP, platform))
                if (!openRes.launchedTarget) return openRes.replyText to "App Lookup"
                deviceLearningEngine.recordAppInteraction(platform)
                waitForAppForeground(platform, 3600L)
                delay(320L)
            }
        }

        deviceLearningEngine.recordCommandHabit(cmd.primaryArg, SystemIntentKind.SOCIAL_ACTION)
        val result = JarvisAccessibilityClient.performSocialAction(context, cmd.primaryArg, cmd.secondaryArg)
        return result.message to "Social Control"
    }

    private suspend fun executeAutonomousStepCommand(
        nextCmd: ParsedSystemCommand,
        settings: JarvisUserSettings
    ): Pair<Boolean, String> {
        return when (nextCmd.kind) {
            SystemIntentKind.DEVICE_SETTING_CONTROL -> {
                val r = handleDeviceSettingControl(nextCmd.primaryArg, nextCmd.secondaryArg)
                r.success to r.label
            }
            SystemIntentKind.VISUAL_FEEDBACK_TOGGLE -> {
                val r = applyVisualFeedbackToggle(nextCmd, settings)
                r.success to r.label
            }
            SystemIntentKind.TAP_TEXT -> {
                val r = JarvisAccessibilityClient.clickNodeByTextSmart(context, nextCmd.primaryArg, allowAutoScroll = true)
                r.success to "Screen Tap"
            }
            SystemIntentKind.SCROLL_TO_TEXT -> {
                val r = JarvisAccessibilityClient.scrollAndFindText(context, nextCmd.primaryArg)
                r.success to "Scroll & Find"
            }
            SystemIntentKind.SCROLL_REGION -> {
                val r = JarvisAccessibilityClient.scrollRegionOrContainer(context, nextCmd.primaryArg, nextCmd.secondaryArg)
                r.success to "Region Scroll"
            }
            SystemIntentKind.SCHEDULE_TASK -> {
                val r = handleScheduleTask(nextCmd)
                r.success to r.label
            }
            else -> {
                val exec = JarvisSystemAssistant.execute(context, nextCmd)
                exec.launchedTarget to exec.actionLabel
            }
        }
    }

    private suspend fun executeFindPersonFlow(
        cmd: ParsedSystemCommand,
        settings: JarvisUserSettings,
        fromVoice: Boolean
    ): Pair<String, String> {
        if (!JarvisAccessibilityClient.ensureConnected(context)) {
            return screenHelperUnavailableMessage("scan and find people for you") to "Screen Helper Needed"
        }

        val parts = cmd.primaryArg.split("|", limit = 2)
        val requestedPlatform = parts.getOrElse(0) { "" }.trim()
        val personQuery = parts.getOrElse(1) { "" }.trim()
        val followUpTask = cmd.secondaryArg.trim()
        if (personQuery.length < 2) {
            return "Tell me who you'd like me to find, Rocky." to "Find Person"
        }

        if (followUpTask.isNotBlank() && !verifyOwnerLockIfNeeded(settings, fromVoice, "acting on $personQuery")) {
            return "Owner voiceprint didn't verify, Rocky, so I paused before acting." to "Voice Lock"
        }

        updateTaskProgress(
            TaskStage.EXECUTING,
            if (requestedPlatform.isNotBlank()) "Finding in $requestedPlatform" else "Finding Person",
            personQuery
        )

        var activePlatform = requestedPlatform
        if (requestedPlatform.isNotBlank() && !isPlatformInForeground(requestedPlatform)) {
            _autonomousStepStatus.value = "Opening $requestedPlatform to find $personQuery..."
            val launchOutcome = JarvisSystemAssistant.execute(context, ParsedSystemCommand(SystemIntentKind.OPEN_APP, requestedPlatform))
            if (!launchOutcome.launchedTarget) {
                _autonomousStepStatus.value = ""
                return launchOutcome.replyText to "App Lookup"
            }
            deviceLearningEngine.recordAppInteraction(requestedPlatform)
            val entered = waitForAppForeground(requestedPlatform, maxWaitMs = 3600L)
            if (!entered) {
                _autonomousStepStatus.value = ""
                return "I triggered $requestedPlatform, Rocky, but Android hasn't brought it onto the screen yet." to "$requestedPlatform Launch Blocked"
            }
            delay(280L)
        } else if (activePlatform.isBlank()) {
            activePlatform = JarvisAccessibilityClient.detectForegroundMessagingPlatform(context).orEmpty()
        }

        _autonomousStepStatus.value = "Scanning visible screen, scrolling & checking tabs for $personQuery..."
        val personAliases = resolveContactDisplayAliases(personQuery)
        var candidates: List<ContactCandidateMatch> = emptyList()
        for (alias in personAliases.take(3)) {
            candidates = JarvisAccessibilityClient.findPersonCarefully(
                context = context,
                query = alias,
                allowTabSwipes = true
            )
            if (candidates.isNotEmpty()) break
        }
        _autonomousStepStatus.value = ""

        if (candidates.size >= 2) {
            val platLabel = activePlatform.ifBlank { "Find" }
            val highlights = candidates.mapIndexed { idx, match ->
                HighlightTarget(
                    rect = match.bounds,
                    badge = "#${idx + 1}",
                    label = match.displayName.take(18),
                    accentColor = Color.rgb(0, 229, 255)
                )
            }
            JarvisAccessibilityClient.showHighlightsOnScreen(context, highlights, durationMs = 15_000L)
            pendingMessageSession = PendingMessageSession(
                platform = platLabel,
                contactQuery = personQuery,
                stage = MessageStage.AWAITING_CONTACT_CHOICE,
                candidates = candidates,
                postOpenFollowUpTask = followUpTask
            )
            val optionSummary = candidates.take(4).mapIndexed { i, c -> "${i + 1}: ${c.displayName}" }.joinToString(", ")
            _pendingConfirmationSummary.value = "Pick #1–#${candidates.size} ($optionSummary)"
            return "I found ${candidates.size} matches for $personQuery${if (activePlatform.isNotBlank()) " on $activePlatform" else ""}, Sir ($optionSummary). Which number should I open?" to "Person Disambiguation"
        }

        if (candidates.size == 1) {
            val chosen = candidates.first()
            JarvisAccessibilityClient.tapBoundsCenter(context, chosen.bounds, chosen.displayName)
            lastInteractedContact = chosen.displayName
            deviceLearningEngine.recordCommandHabit(chosen.displayName, SystemIntentKind.FIND_PERSON)
            delay(500L)
            return if (followUpTask.isBlank()) {
                "Found and opened ${chosen.displayName}, Sir." to "Person Found"
            } else {
                executeFollowUpForFoundPerson(chosen.displayName, activePlatform, followUpTask, settings)
            }
        }

        return "I checked your screen, scrolled carefully up and down, checked tabs, and tried search for \"$personQuery\", Sir, but didn't find them on screen yet." to "Person Not Found"
    }

    private suspend fun executeFollowUpForFoundPerson(
        contactName: String,
        platform: String,
        followUpTask: String,
        settings: JarvisUserSettings
    ): Pair<String, String> {
        val resolved = followUpTask
            .replace(Regex("\\b(?:him|her|them)\\b", RegexOption.IGNORE_CASE), contactName)
            .replace(Regex("\\b(?:his|their)\\b", RegexOption.IGNORE_CASE), "$contactName's")
            .trim()
        val rLower = resolved.lowercase(Locale.US)

        // 1. Messaging follow-up ("message him hey", "dm her good morning", "text Alex")
        val msgMatch = Regex(
            "^(?:please\\s+)?(?:text|message|dm|chat(?:\\s+with)?|reply|say|write|send\\s+(?:a\\s+)?(?:text|message|dm)(?:\\s+to)?)(?:\\s+(?:${Regex.escape(contactName)}|him|her|them))?(?:\\s+(?:saying|that|:))?(?:\\s+(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(resolved)
        if (msgMatch != null) {
            val body = msgMatch.groupValues[1].trim().trim('"', '\'')
            val resolvedPlatform = platform.ifBlank {
                JarvisAccessibilityClient.detectForegroundMessagingPlatform(context) ?: "Current App"
            }
            return stageMessageAndAskSendConfirmation(resolvedPlatform, contactName, body)
        }

        // 2. Call follow-up ("call her", "video call him", "voice call")
        if (Regex("^(?:please\\s+)?(?:(?:video|voice|audio)\\s+call|call|ring|dial)\\b", RegexOption.IGNORE_CASE).containsMatchIn(rLower)) {
            val isVideo = rLower.contains("video")
            val candidates = if (isVideo) {
                listOf("Video call", "Video", "Call")
            } else {
                listOf("Voice call", "Audio call", "Call", "Phone")
            }
            for (btnLabel in candidates) {
                val tap = JarvisAccessibilityClient.clickNodeByTextSmart(context, btnLabel, allowAutoScroll = false)
                if (tap.success) {
                    return "Found $contactName and tapped $btnLabel, Sir." to "Call Started"
                }
            }
            return "Opened $contactName, Sir, but I didn't spot a clear ${if (isVideo) "Video" else "Call"} button on this view yet." to "Opened Person"
        }

        // 3. Direct parsed system / social / UI command (e.g., "follow", "open profile", "scroll down")
        val subCommands = JarvisSystemAssistant.parseCommands(resolved)
            .filter { it.kind != SystemIntentKind.FIND_PERSON && isAiActionAllowedForPrompt(resolved, it) }
        if (subCommands.isNotEmpty()) {
            var lastMsg = ""
            var lastLabel = "Person Action"
            for (sub in subCommands) {
                val (_, stepLabel) = executeAutonomousStepCommand(sub, settings)
                lastLabel = stepLabel
                delay(220L)
            }
            if (lastMsg.isBlank()) lastMsg = "Opened $contactName and executed $resolved, Sir."
            return lastMsg to lastLabel
        }

        // 4. Bounded autonomous step fallback on the opened person's screen
        val (autoOk, autoOutcome) = runAutonomousUiTask("For $contactName: $resolved", settings)
        return autoOutcome to if (autoOk) "Person Task" else "Partial Step"
    }

    private suspend fun runAutonomousUiTask(goal: String, settings: JarvisUserSettings): Pair<Boolean, String> {
        if (!JarvisAccessibilityClient.ensureConnected(context)) {
            return false to screenHelperUnavailableMessage("inspect the screen and complete that task automatically")
        }

        val maxSteps = computeMaxStepsForGoal(goal)
        val loopGuard = AutonomousLoopGuard()
        val stepLog = mutableListOf<String>()
        var lastPkg = JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty()
        var consecutiveNoProgress = 0

        for (step in 1..maxSteps) {
            if (abortRequested) {
                _autonomousStepStatus.value = ""
                return false to "Paused autonomous steps at your command, Sir."
            }

            updateTaskProgress(TaskStage.EXECUTING, "Autonomous Agent", "Studying screen (step $step/$maxSteps)", step, maxSteps)
            _autonomousStepStatus.value = "Step $step/$maxSteps: reading screen..."
            val screenMap = JarvisAccessibilityClient.readRichScreenMap(context, maxNodes = 72)
            val beforeHash = screenMap.take(700).hashCode()
            lastPkg = JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty()
            val blockedHint = loopGuard.buildBlockedPromptHint(beforeHash)

            val promptForAgent = buildString {
                appendLine("""Goal: "$goal"""")
                appendLine("Completed steps: ${stepLog.ifEmpty { listOf("none") }.joinToString(" -> ")}")
                if (blockedHint.isNotBlank()) {
                    appendLine(blockedHint)
                }
                appendLine("Decide carefully: tap visible node via CLICK_INDEX or TAP_TEXT ONLY if its label matches, use [ACTION:TAP_AT|x%|y%] (using the node's pos=[cx%,cy%]) for unlabeled buttons/icons/canvas controls or if label tap failed, [ACTION:WAIT|ms] when a screen is still loading, SCROLL_REGION for pickers/wheels/panels, or FREE_SCROLL for full-screen scroll.")
                appendLine("STRICT RULE: NEVER change device settings, Wi-Fi, Bluetooth, visual indicators, Quick Settings, or power UNLESS the Goal explicitly asks to change settings/tiles/power. Emit AT MOST ONE [ACTION:...] tag (or tap + immediate [TYPE_TEXT]/[PASTE]/[PRESS_KEY]/[WAIT]) plus 1 short sentence.")
                appendLine("Actions: [ACTION:OPEN_APP|App], [ACTION:OPEN_CHROME|https://...], [ACTION:CLICK_INDEX|n], [ACTION:TAP_TEXT|label], [ACTION:TAP_AT|x%|y%|optionalCount|optionalHoldMs], [ACTION:SWIPE|x1%|y1%|x2%|y2%|ms], [ACTION:WAIT|ms], [ACTION:FIND_PERSON|platform|person|optionalTask], [ACTION:ENTER_PIN|digits|optionalSubmit], [ACTION:SCROLL_TO|label], [ACTION:SCROLL_REGION|targetOr#Container|up/down/left/right], [ACTION:LONG_PRESS|labelOr#IndexOrRegion], [ACTION:DOUBLE_TAP|label], [ACTION:TRIPLE_TAP|labelOrRegion], [ACTION:DRAG_DROP|from|to], [ACTION:SLIDER_SCRUB|target|0-100%], [ACTION:GESTURE|pull_refresh/fling/rotate_cw/rotate_ccw/one_finger_zoom/arc_swipe/long_press_custom/edge_swipe/shape|arg1|arg2], [ACTION:SEARCH_IN_APP|q], [ACTION:TYPE_TEXT|text|field], [ACTION:PASTE|field], [ACTION:COPY|target], [ACTION:EDIT_TEXT|clear/select_all/cut|field], [ACTION:PRESS_KEY|enter/backspace/space], [ACTION:FREE_SCROLL|up/down/left/right/top/bottom|single], [ACTION:MULTI_TOUCH|pinch_out/pinch_in/multi_finger_tap/multi_finger_double_tap/multi_finger_long_press/multi_finger_swipe/multi_finger_pinch/multi_point_tap|args], [ACTION:GLOBAL_NAV|back/split_screen/screenshot], [ACTION:SOCIAL_ACTION|like/repost/dms/reels|platform].")
                append("Once the Goal is achieved or needs Sir's confirmation before sending/submitting/buying, emit NO action tag and reply concisely.")
            }.trimIndent()

            val snapshot = NvidiaNimClient.LiveContextSnapshot(
                primaryActivity = settings.primaryActivity,
                indexedScreenMap = screenMap,
                deviceKnowledgeSummary = deviceLearningEngine.buildCompactKnowledgeContext(goal)
            )
            val isOnline = OfflineAssistantEngine.isNetworkConnected(context)
            val canUseLfmOffline = settings.autoOfflineSwitchEnabled &&
                offlineModelManager?.isLfmModelInstalled() == true &&
                localLfmEngine != null
            val res: JarvisAiResult = if (!isOnline && canUseLfmOffline) {
                withTimeoutOrNull(14_000L) {
                    localLfmEngine!!.generateReply(
                        userPrompt = promptForAgent,
                        history = emptyList(),
                        memories = emptyList(),
                        snapshot = snapshot,
                        maxTokens = 160,
                        preferredPackId = settings.activeOfflineBrainId
                    )
                } ?: JarvisAiResult.Error("On-device step planner took too long, Sir.")
            } else {
                val nimRes = callNimWithFastFallback(
                    userPrompt = promptForAgent,
                    primaryModelId = settings.selectedModelId,
                    history = emptyList(),
                    memories = emptyList(),
                    snapshot = snapshot,
                    maxTokens = 260,
                    compactPrompt = true,
                    fastConversational = false,
                    primaryFirstTokenWaitMs = 3_800L,
                    primaryTotalWaitMs = 10_000L,
                    fallbackTotalWaitMs = 7_000L,
                    onPartialToken = {}
                )
                if (nimRes !is JarvisAiResult.Success && canUseLfmOffline) {
                    withTimeoutOrNull(14_000L) {
                        localLfmEngine!!.generateReply(
                            userPrompt = promptForAgent,
                            history = emptyList(),
                            memories = emptyList(),
                            snapshot = snapshot,
                            maxTokens = 160,
                            preferredPackId = settings.activeOfflineBrainId
                        )
                    } ?: nimRes
                } else {
                    nimRes
                }
            }

            when (res) {
                is JarvisAiResult.Success -> {
                    val (cleanMsg, rawTags) = JarvisSystemAssistant.extractAndStripAiActions(res.replyText)
                    val tags = rawTags.filter { isAiActionAllowedForPrompt(goal, it) }
                    if (rawTags.isNotEmpty() && tags.isEmpty()) {
                        _autonomousStepStatus.value = ""
                        return false to "I held back an unrelated settings action while working on \"$goal\", Sir. Tell me the exact control you'd like me to tap."
                    }
                    if (tags.isEmpty()) {
                        _autonomousStepStatus.value = ""
                        if (stepLog.isEmpty()) {
                            return false to "I inspected the screen, Sir, but couldn't find an automatic UI step to execute \"$goal\"."
                        }
                        val cleanWorkflow = AutonomousLoopGuard.distillCleanSteps(stepLog)
                        if (lastPkg.isNotBlank() && cleanWorkflow.isNotBlank()) {
                            localRepo.saveLearnedWorkflow(lastPkg, goal, cleanWorkflow)
                        }
                        return true to cleanMsg.ifBlank { "Executed ${stepLog.size} screen step${if (stepLog.size == 1) "" else "s"} for \"$goal\", Sir." }
                    }

                    val batchLimit = if (
                        tags.size >= 2 &&
                        (
                            (tags[0].kind in setOf(SystemIntentKind.TAP_TEXT, SystemIntentKind.CLICK_NODE_INDEX, SystemIntentKind.TAP_AT) &&
                                tags[1].kind in setOf(SystemIntentKind.TYPE_TEXT, SystemIntentKind.PASTE_TEXT, SystemIntentKind.PRESS_KEY, SystemIntentKind.UI_WAIT)) ||
                            tags[1].kind == SystemIntentKind.UI_WAIT
                        )
                    ) 2 else 1
                    val batch = tags.take(batchLimit)
                    val unblocked = batch.filter { candidate ->
                        val sig = "$lastPkg|${candidate.kind}|${candidate.primaryArg}|${candidate.secondaryArg}"
                        !loopGuard.isBlocked(beforeHash, sig)
                    }

                    if (unblocked.isEmpty()) {
                        val recoveryCmd = loopGuard.suggestRecoveryAction(batch.last())
                        if (recoveryCmd == null) {
                            _autonomousStepStatus.value = ""
                            val cleanWorkflow = AutonomousLoopGuard.distillCleanSteps(stepLog)
                            if (lastPkg.isNotBlank() && cleanWorkflow.isNotBlank()) {
                                localRepo.saveLearnedWorkflow(lastPkg, goal, cleanWorkflow)
                            }
                            return false to "I tried alternate scrolls and recovery steps for \"$goal\", Sir, without reaching a new screen control. Tell me which control to focus on."
                        }
                        _autonomousStepStatus.value = "Step $step/$maxSteps: trying recovery (${recoveryCmd.kind.name.lowercase()})..."
                        val recSig = "$lastPkg|${recoveryCmd.kind}|${recoveryCmd.primaryArg}|${recoveryCmd.secondaryArg}"
                        val (recOk, _) = executeAutonomousStepCommand(recoveryCmd, settings)
                        delay(200L)
                        val afterMap = JarvisAccessibilityClient.readRichScreenMap(context, maxNodes = 64)
                        val recChanged = afterMap.take(700).hashCode() != beforeHash
                        loopGuard.recordOutcome(
                            screenHash = beforeHash,
                            sig = recSig,
                            humanLabel = "Recovery:${recoveryCmd.kind.name}",
                            ok = recOk,
                            screenChanged = recChanged
                        )
                        stepLog.add("RECOVERY:${recoveryCmd.kind}:${recoveryCmd.primaryArg}")
                        if (recChanged || recOk) consecutiveNoProgress = 0 else consecutiveNoProgress++
                        if (consecutiveNoProgress >= 3) {
                            _autonomousStepStatus.value = ""
                            return false to "I stopped after seeing no screen change while trying \"$goal\", Sir. Tell me which item to tap or open."
                        }
                        continue
                    }

                    var anyStepProgress = false
                    for ((batchIdx, nextCmd) in unblocked.withIndex()) {
                        val sig = "$lastPkg|${nextCmd.kind}|${nextCmd.primaryArg}|${nextCmd.secondaryArg}"
                        val beforePkg = JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty()
                        val (stepOk, stepLabel) = executeAutonomousStepCommand(nextCmd, settings)
                        _autonomousStepStatus.value = "Step $step/$maxSteps: $stepLabel"

                        val isNavigation = nextCmd.kind in setOf(
                            SystemIntentKind.OPEN_APP,
                            SystemIntentKind.OPEN_URL,
                            SystemIntentKind.OPEN_SETTINGS,
                            SystemIntentKind.DEVICE_SETTING_CONTROL
                        )

                        if (nextCmd.kind == SystemIntentKind.OPEN_APP && stepOk) {
                            val entered = waitForAppForeground(nextCmd.primaryArg, 3000L, beforePkg)
                            delay(180L)
                            val afterPkg = JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty()
                            val changed = entered || afterPkg != beforePkg
                            loopGuard.recordOutcome(beforeHash, sig, "${nextCmd.kind.name}:${nextCmd.primaryArg}", true, changed)
                            stepLog.add("${nextCmd.kind}:${nextCmd.primaryArg}")
                            anyStepProgress = true
                            break
                        } else if (!stepOk || isNavigation) {
                            delay(220L)
                            val afterMap = JarvisAccessibilityClient.readRichScreenMap(context, maxNodes = 64)
                            val changed = stepOk && (afterMap.take(700).hashCode() != beforeHash)
                            loopGuard.recordOutcome(beforeHash, sig, "${nextCmd.kind.name}:${nextCmd.primaryArg}", stepOk, changed)
                            stepLog.add(if (stepOk) "${nextCmd.kind}:${nextCmd.primaryArg}" else "${nextCmd.kind}:${nextCmd.primaryArg}(failed)")
                            if (stepOk || changed) anyStepProgress = true
                            break
                        } else {
                            delay(if (batchIdx < unblocked.lastIndex) 150L else 210L)
                            val afterMap = JarvisAccessibilityClient.readRichScreenMap(context, maxNodes = 64)
                            val changed = afterMap.take(700).hashCode() != beforeHash
                            loopGuard.recordOutcome(beforeHash, sig, "${nextCmd.kind.name}:${nextCmd.primaryArg}", true, changed)
                            val note = if (changed) "${nextCmd.kind}:${nextCmd.primaryArg}" else "${nextCmd.kind}:${nextCmd.primaryArg}(no screen change)"
                            stepLog.add(note)
                            if (changed) anyStepProgress = true
                        }
                    }

                    consecutiveNoProgress = if (anyStepProgress) 0 else consecutiveNoProgress + 1
                    if (consecutiveNoProgress >= 3) {
                        _autonomousStepStatus.value = ""
                        val cleanWorkflow = AutonomousLoopGuard.distillCleanSteps(stepLog)
                        if (lastPkg.isNotBlank() && cleanWorkflow.isNotBlank()) {
                            localRepo.saveLearnedWorkflow(lastPkg, goal, cleanWorkflow)
                        }
                        return false to "I paused after 3 steps with no screen progress on \"$goal\", Sir — let me know which specific control to use."
                    }
                }
                else -> {
                    _autonomousStepStatus.value = ""
                    return false to "I hit a connection snag while planning the next screen step, Sir."
                }
            }
        }

        _autonomousStepStatus.value = ""
        val cleanWorkflow = AutonomousLoopGuard.distillCleanSteps(stepLog)
        if (cleanWorkflow.isNotBlank() && lastPkg.isNotBlank()) {
            localRepo.saveLearnedWorkflow(lastPkg, goal, cleanWorkflow)
        }
        return stepLog.isNotEmpty() to if (stepLog.isNotEmpty()) {
            "I ran ${stepLog.size} steps on your screen (${stepLog.lastOrNull().orEmpty()}), Sir — let me know if you'd like me to keep going."
        } else {
            "I couldn't complete any verified UI step for \"$goal\", Sir."
        }
    }

    private suspend fun finishDirectReply(
        reply: String,
        toolLabel: String,
        currentSettings: JarvisUserSettings,
        fromVoice: Boolean,
        followUpListen: Boolean = fromVoice
    ) {
        val cleanReply = VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(reply).ifBlank { reply }
        // Start speech FIRST so voice playback overlaps with UI & Room DB persistence (zero lag after text renders)
        if (currentSettings.voiceOutputEnabled && !voiceEngine.isMuted.value) {
            voiceEngine.speak(VoiceNaturalnessSanitizer.cleanForVoice(cleanReply).ifBlank { cleanReply }, followUpListen = followUpListen)
        } else {
            voiceEngine.onCommandHandlingFinished(expectFollowUp = followUpListen)
        }
        _lastAssistantReply.value = cleanReply
        localRepo.saveMessage(
            role = "assistant",
            content = cleanReply,
            modelUsed = "ZYRAX System & Plugin Router",
            isVoice = fromVoice,
            toolSummary = toolLabel
        )
        consolidateMemoryAndRollingSummaryAsync(
            prompt = _lastUserPrompt.value,
            replyText = cleanReply,
            memoryEnabled = currentSettings.memoryEnabled,
            explicitFacts = emptyList()
        )
        scheduleHudHeadlineClear()
    }

    private suspend fun tryHandleDirectCommand(
        prompt: String,
        currentSettings: JarvisUserSettings,
        fromVoice: Boolean
    ): DirectCommandOutcome? {
        val commands = JarvisSystemAssistant.parseCommands(prompt)
        if (commands.isEmpty()) {
            if (OfflineAssistantEngine.isConversationalGreeting(prompt)) {
                return DirectCommandOutcome(buildFreshGreetingBrief(), "Daily Greeting & Brief", true)
            }
            if (!looksLikeDeviceTaskRequest(prompt)) {
                val mathEval = NextGenCapabilitiesEngine.tryEvaluateMathOrConversion(prompt)
                if (mathEval != null) {
                    return DirectCommandOutcome(
                        reply = "${mathEval.spokenAnswer} Step-by-step: ${mathEval.formulaSteps}",
                        label = "Instant Quant & Math",
                        success = true
                    )
                }
            }
            if (OfflineAssistantEngine.isFastSocialBanter(prompt)) {
                val (banterReply, banterTag) = OfflineAssistantEngine.answerOffline(
                    context = context,
                    prompt = prompt,
                    memories = emptyList(),
                    learnedApps = emptyList(),
                    learnedWorkflows = emptyList(),
                    screenSummary = null
                )
                return DirectCommandOutcome(banterReply, banterTag, true)
            }
            return trySmartForegroundShortcut(prompt)
        }

        val replies = mutableListOf<String>()
        val labels = mutableListOf<String>()
        val stepRecords = mutableListOf<StepExecutionRecord>()
        var allSucceeded = true
        var prevScreenshotSuccess = false

        for ((index, parsed) in commands.withIndex()) {
            if (abortRequested) break
            updateTaskProgress(
                stage = TaskStage.EXECUTING,
                title = parsed.kind.name.replace('_', ' '),
                detail = parsed.primaryArg.ifBlank { prompt.take(36) },
                stepIndex = index + 1,
                totalSteps = commands.size
            )
            val hasMoreSteps = index < commands.lastIndex
            val stepResult: DirectCommandOutcome? = when (parsed.kind) {
                SystemIntentKind.SWITCH_ACTIVITY_ASSISTANT -> {
                    prefsRepo.setPrimaryActivity(JarvisChoiceActivity.ASSISTANT)
                    localRepo.logAiActivity("ACTIVITY_SWITCH", "System Assistant active")
                    DirectCommandOutcome("Right away, Sir. Ready as your personal assistant and floating screen plugin.", "System Assistant")
                }
                SystemIntentKind.SWITCH_ACTIVITY_MARKETING -> {
                    DirectCommandOutcome("Certainly, Sir. Just tell me which trading app or website to open in Chrome, or ask me to check market info online and analyze your screen.", "Assistant & Web")
                }
                SystemIntentKind.NAVIGATE_SECTION -> {
                    _navigationEvents.tryEmit(parsed.primaryArg)
                    DirectCommandOutcome("Opening ${parsed.primaryArg.replaceFirstChar { it.uppercase() }}, Sir.", "Navigation")
                }
                SystemIntentKind.SWITCH_TO_MINI_ORB -> {
                    val res = handleSwitchToMiniOrb()
                    DirectCommandOutcome(res.first, res.second, res.second != "Overlay Permission Needed")
                }
                SystemIntentKind.OPEN_FULL_APP -> {
                    val res = handleOpenFullApp()
                    DirectCommandOutcome(res.first, res.second)
                }
                SystemIntentKind.ORB_CONTROL -> {
                    val res = handleOrbControl(parsed.primaryArg)
                    DirectCommandOutcome(res.first, res.second)
                }
                SystemIntentKind.MUTE_MIC -> {
                    val mute = parsed.primaryArg == "mute"
                    voiceEngine.setMuted(mute)
                    DirectCommandOutcome(
                        if (mute) "Microphone muted, Sir." else "Microphone unmuted — listening again, Sir.",
                        "Mic Control"
                    )
                }
                SystemIntentKind.FLOATING_ORB -> {
                    val res = if (parsed.primaryArg == "close") {
                        handleOrbControl("sleep")
                    } else {
                        handleSwitchToMiniOrb()
                    }
                    DirectCommandOutcome(res.first, res.second, res.second != "Overlay Permission Needed")
                }
                SystemIntentKind.INSTALL_APP -> {
                    val res = handleAppInstallDiscovery(parsed.primaryArg)
                    DirectCommandOutcome(res.first, res.second, res.second == "Play Store")
                }
                SystemIntentKind.READ_NOTIFICATIONS -> {
                    val res = handleReadNotifications(prompt)
                    DirectCommandOutcome(res.first, res.second, res.second != "Notification Access")
                }
                SystemIntentKind.NEWS_RESEARCH -> {
                    _isProcessing.value = true
                    val (_, cueJob) = launchPreSearchEffect(
                        settings = currentSettings,
                        category = SearchEffectCategory.NEWS,
                        seedHint = parsed.primaryArg
                    )
                    val briefing = newsEngine.fetchBriefing(parsed.primaryArg)
                    cueJob?.join()
                    _isProcessing.value = false
                    localRepo.logAiActivity("NEWS_RESEARCH", "Fetched ${briefing.topic} (${briefing.timeframeLabel})")
                    DirectCommandOutcome(briefing.headlinesSummary, "Live News & Wiki")
                }
                SystemIntentKind.MEDIA_PLAY_SEARCH -> {
                    executeMusicRequestFlow(parsed.primaryArg, parsed.secondaryArg, currentSettings)
                }
                SystemIntentKind.MUSIC_RECOMMEND -> {
                    executeMusicRecommendationFlow(parsed.primaryArg, parsed.secondaryArg, currentSettings)
                }
                SystemIntentKind.MUSIC_CHANGE_SOURCE -> {
                    executeChangeMusicSourceFlow(parsed.primaryArg)
                }
                SystemIntentKind.MEDIA_CONTROL -> {
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    val promptLower = prompt.lowercase(Locale.US).trim()
                    if (parsed.primaryArg == "play_pause" &&
                        promptLower in setOf("play music", "start music") &&
                        audio?.isMusicActive != true
                    ) {
                        executeMusicRecommendationFlow(prompt, "", currentSettings)
                    } else {
                        val exec = JarvisSystemAssistant.execute(context, parsed)
                        DirectCommandOutcome(exec.replyText, exec.actionLabel, exec.launchedTarget)
                    }
                }
                SystemIntentKind.WEB_SEARCH -> {
                    val (effectPhrase, cueJob) = launchPreSearchEffect(
                        settings = currentSettings,
                        category = SearchEffectCategory.GOOGLE,
                        seedHint = parsed.primaryArg
                    )
                    val liveSummaryTask = scope.async(Dispatchers.IO) {
                        if (OfflineAssistantEngine.isNetworkConnected(context)) {
                            withTimeoutOrNull(2_800L) {
                                webClient.searchWikipediaAndWeb(parsed.primaryArg).formatForUserReply()
                            }
                        } else null
                    }
                    val exec = JarvisSystemAssistant.execute(context, parsed)
                    val liveSummary = liveSummaryTask.await().orEmpty()
                    cueJob?.join()
                    localRepo.logAiActivity("WEB_SEARCH", "Chrome Search: ${parsed.primaryArg}")
                    val reply = when {
                        liveSummary.isNotBlank() -> "Here's what I found for \"${parsed.primaryArg}\", Rocky: $liveSummary"
                        cueJob != null -> "Here's Google for \"${parsed.primaryArg}\", Sir."
                        else -> "$effectPhrase Opening Google results for \"${parsed.primaryArg}\" now, Sir."
                    }
                    DirectCommandOutcome(reply, exec.actionLabel, exec.launchedTarget || liveSummary.isNotBlank())
                }
                SystemIntentKind.PLATFORM_SEARCH -> {
                    val platLower = parsed.primaryArg.lowercase(Locale.US).trim()
                    val (platLabel, _) = JarvisSystemAssistant.buildPlatformSearchUrl(parsed.primaryArg, parsed.secondaryArg)
                    val category = SearchFeedbackCatalog.categoryForPlatform(platLower)
                    val (effectPhrase, cueJob) = launchPreSearchEffect(
                        settings = currentSettings,
                        category = category,
                        platformLabel = platLabel,
                        seedHint = parsed.secondaryArg
                    )
                    val liveSpokenTask = if (platLower in setOf("wikipedia", "wiki", "google", "duckduckgo", "bing")) {
                        scope.async(Dispatchers.IO) {
                            if (OfflineAssistantEngine.isNetworkConnected(context)) {
                                withTimeoutOrNull(2_800L) {
                                    if (platLower == "wikipedia" || platLower == "wiki") {
                                        webClient.fetchWikipediaWithExtracts(parsed.secondaryArg, maxItems = 2)
                                            .firstOrNull()?.snippet
                                            ?: webClient.searchWikipediaAndWeb(parsed.secondaryArg).formatForUserReply()
                                    } else {
                                        webClient.searchWikipediaAndWeb(parsed.secondaryArg).formatForUserReply()
                                    }
                                }
                            } else null
                        }
                    } else null
                    val exec = JarvisSystemAssistant.execute(context, parsed)
                    val spokenExtract = liveSpokenTask?.await().orEmpty()
                    cueJob?.join()
                    localRepo.logAiActivity("PLATFORM_SEARCH", "$platLabel: ${parsed.secondaryArg}")
                    val reply = when {
                        spokenExtract.isNotBlank() && (platLower == "wikipedia" || platLower == "wiki") ->
                            "From Wikipedia on ${parsed.secondaryArg}, Rocky: $spokenExtract"
                        spokenExtract.isNotBlank() ->
                            "Here's what I found on $platLabel for \"${parsed.secondaryArg}\", Rocky: $spokenExtract"
                        cueJob != null -> "Here's $platLabel for \"${parsed.secondaryArg}\", Sir."
                        else -> "$effectPhrase Opening $platLabel for \"${parsed.secondaryArg}\" now, Sir."
                    }
                    DirectCommandOutcome(reply, exec.actionLabel, exec.launchedTarget || spokenExtract.isNotBlank())
                }
                SystemIntentKind.TEXT_CONTACT -> {
                    val res = executeCrossPlatformTextFlow(parsed, currentSettings, fromVoice)
                    val ok = !res.second.contains("Needed", ignoreCase = true) && !res.second.contains("Blocked", ignoreCase = true)
                    DirectCommandOutcome(res.first, res.second, ok)
                }
                SystemIntentKind.FIND_PERSON -> {
                    val res = executeFindPersonFlow(parsed, currentSettings, fromVoice)
                    val ok = !res.second.contains("Needed", ignoreCase = true) &&
                        !res.second.contains("Blocked", ignoreCase = true) &&
                        !res.second.contains("Not Found", ignoreCase = true)
                    DirectCommandOutcome(res.first, res.second, ok)
                }
                SystemIntentKind.SOCIAL_ACTION -> {
                    val res = executeSocialNavigationFlow(parsed)
                    val ok = !res.second.contains("Needed", ignoreCase = true)
                    DirectCommandOutcome(res.first, res.second, ok)
                }
                SystemIntentKind.STUDY_DEVICE -> {
                    _autonomousStepStatus.value = "Studying installed apps & patterns..."
                    val report = deviceLearningEngine.studyDeviceNow(force = true)
                    _autonomousStepStatus.value = ""
                    DirectCommandOutcome(report.summaryMessage, "Device Study")
                }
                SystemIntentKind.VERIFY_VOICE -> {
                    val vRes = voiceEngine.verifyOwnerVoiceBurst()
                    localRepo.logAiActivity("VOICE_ID", vRes.detailMessage)
                    DirectCommandOutcome(vRes.detailMessage, "Voice ID")
                }
                SystemIntentKind.VISUAL_FEEDBACK_TOGGLE -> applyVisualFeedbackToggle(parsed, currentSettings)
                SystemIntentKind.DAILY_BRIEFING -> {
                    DirectCommandOutcome(buildFreshGreetingBrief(), "Daily Briefing", true)
                }
                SystemIntentKind.OPEN_UNKNOWN_WEBSITE -> {
                    _isProcessing.value = true
                    val (_, cueJob) = launchPreSearchEffect(
                        settings = currentSettings,
                        category = SearchEffectCategory.GENERAL_WEB,
                        seedHint = parsed.primaryArg
                    )
                    val foundUrl = webClient.findWebsiteUrl(parsed.primaryArg)
                    cueJob?.join()
                    _isProcessing.value = false
                    if (foundUrl != null) {
                        awaitingWebsiteLinkFor = null
                        val openRes = JarvisSystemAssistant.openWebsiteInChrome(context, foundUrl)
                        localRepo.logAiActivity("CHROME_OPEN", "Found & opened ${parsed.primaryArg} -> $foundUrl")
                        if (hasMoreSteps && openRes.launchedTarget) {
                            waitForAppForeground("chrome", 3400L)
                            delay(240L)
                        }
                        DirectCommandOutcome(openRes.replyText, "Chrome Lookup", openRes.launchedTarget)
                    } else {
                        awaitingWebsiteLinkFor = parsed.primaryArg
                        DirectCommandOutcome(
                            "I couldn't find the exact website address for \"${parsed.primaryArg}\" online, Sir. Please tell me or paste the link (for example site.com), and I will open it in Chrome right away.",
                            "Link Needed",
                            false
                        )
                    }
                }
                SystemIntentKind.GUIDE_SCREEN -> {
                    executeGuideScreenWithPlaybookFallback(prompt, commands.size)
                }
                SystemIntentKind.PRIVATE_API -> {
                    executePrivateApiAction(parsed.primaryArg, parsed.secondaryArg.ifBlank { prompt })
                }
                SystemIntentKind.SHARE_TO_APP -> {
                    if (prevScreenshotSuccess) {
                        delay(550L)
                    }
                    val exec = JarvisSystemAssistant.execute(context, parsed)
                    if (exec.launchedTarget && hasMoreSteps) {
                        waitForAppForeground(parsed.primaryArg.ifBlank { "telegram" }, 3400L)
                        delay(240L)
                    }
                    DirectCommandOutcome(exec.replyText, exec.actionLabel.ifBlank { "Share" }, exec.launchedTarget)
                }
                SystemIntentKind.SIGNIN_ASSIST, SystemIntentKind.SIGNUP_ASSIST -> {
                    if (!verifyOwnerLockIfNeeded(currentSettings, fromVoice, "filling saved credentials")) {
                        DirectCommandOutcome("Voiceprint verification didn't match Sir's enrolled voice, so credential autofill stays locked.", "Voice Lock", false)
                    } else {
                        val exec = JarvisSystemAssistant.execute(context, parsed)
                        if (!exec.handled) null else {
                            localRepo.logAiActivity("SYSTEM_ACTION", "${exec.actionLabel}: ${exec.replyText}")
                            DirectCommandOutcome(exec.replyText, exec.actionLabel, exec.launchedTarget)
                        }
                    }
                }
                SystemIntentKind.ENTER_PIN -> {
                    if (!JarvisAccessibilityClient.ensureConnected(context)) {
                        DirectCommandOutcome(screenHelperUnavailableMessage("enter that PIN or passcode"), "Screen Helper Needed", false)
                    } else {
                        val submit = parsed.secondaryArg != "false"
                        val outcome = JarvisAccessibilityClient.enterPinOrKeypad(context, parsed.primaryArg, submit)
                        localRepo.logAiActivity("SYSTEM_ACTION", "PIN Entry: ${outcome.message}")
                        if (hasMoreSteps && outcome.success) delay(320L)
                        DirectCommandOutcome(outcome.message, "PIN Entry", outcome.success)
                    }
                }
                SystemIntentKind.TAP_TEXT -> {
                    if (!JarvisAccessibilityClient.ensureConnected(context)) {
                        DirectCommandOutcome(screenHelperUnavailableMessage("tap buttons and tabs for you"), "Screen Helper Needed", false)
                    } else {
                        val smartOutcome = JarvisAccessibilityClient.clickNodeByTextSmart(context, parsed.primaryArg, allowAutoScroll = true)
                        val outcome = if (!smartOutcome.success &&
                            parsed.primaryArg.trim().lowercase(Locale.US) in setOf("send", "search", "next", "done", "go", "submit")
                        ) {
                            val keyFallback = JarvisAccessibilityClient.pressKeyboardKey(context, parsed.primaryArg)
                            if (keyFallback.success) keyFallback else smartOutcome
                        } else {
                            smartOutcome
                        }
                        localRepo.logAiActivity("SYSTEM_ACTION", "Screen Tap: ${outcome.message}")
                        if (hasMoreSteps && outcome.success) delay(240L)
                        DirectCommandOutcome(outcome.message, "Screen Tap", outcome.success)
                    }
                }
                SystemIntentKind.SCROLL_TO_TEXT -> {
                    if (!JarvisAccessibilityClient.ensureConnected(context)) {
                        DirectCommandOutcome(screenHelperUnavailableMessage("scroll to items on screen"), "Screen Helper Needed", false)
                    } else {
                        val outcome = JarvisAccessibilityClient.scrollAndFindText(context, parsed.primaryArg)
                        localRepo.logAiActivity("SYSTEM_ACTION", "Scroll & Find: ${outcome.message}")
                        if (hasMoreSteps && outcome.success) delay(240L)
                        DirectCommandOutcome(outcome.message, "Scroll & Find", outcome.success)
                    }
                }
                SystemIntentKind.DEVICE_POWER -> handleDevicePowerAction(parsed.primaryArg)
                SystemIntentKind.UNLOCK_DEVICE -> initiateDeviceUnlockFlow(currentSettings)
                SystemIntentKind.SCHEDULE_TASK -> handleScheduleTask(parsed)
                SystemIntentKind.LIST_AUTOMATIONS -> handleListAutomations()
                SystemIntentKind.CANCEL_AUTOMATION -> handleCancelAutomation(parsed.primaryArg)
                SystemIntentKind.DEVICE_SETTING_CONTROL -> handleDeviceSettingControl(parsed.primaryArg, parsed.secondaryArg)
                SystemIntentKind.DELEGATE_CAPABILITY -> handleDelegateCapability(parsed.primaryArg, parsed.secondaryArg, currentSettings)
                SystemIntentKind.SCREEN_INTEL -> handleScreenIntel(parsed.primaryArg, parsed.secondaryArg, currentSettings)
                SystemIntentKind.CLIPBOARD_ACTION -> handleClipboardAction(parsed.primaryArg, parsed.secondaryArg, currentSettings)
                SystemIntentKind.SAVE_MACRO -> handleSaveMacro(parsed.primaryArg, parsed.secondaryArg)
                SystemIntentKind.RUN_MACRO -> handleRunMacro(parsed.primaryArg, currentSettings, fromVoice)
                SystemIntentKind.LIST_MACROS -> handleListMacros()
                SystemIntentKind.VISION_SCAN -> handleVisionScan(parsed.primaryArg)
                SystemIntentKind.FLASHLIGHT_CONTROL -> handleFlashlightControl(parsed.primaryArg)
                SystemIntentKind.COGNITIVE_MODE -> handleCognitiveModeSwitch(parsed.primaryArg)
                SystemIntentKind.SYSTEM_DIAGNOSTICS -> handleSystemDiagnostics()
                SystemIntentKind.COUNCIL_DEBATE -> handleCouncilDebate(parsed.primaryArg)
                SystemIntentKind.DEEP_RESEARCH -> handleDeepResearchDossier(parsed.primaryArg)
                SystemIntentKind.BINAURAL_SYNTH -> handleBinauralSynth(parsed.primaryArg, parsed.durationSeconds ?: 25)
                SystemIntentKind.INTERPRETER -> handleInterpreter(parsed.primaryArg, parsed.secondaryArg)
                SystemIntentKind.GENERATE_QR -> handleGenerateQr(parsed.primaryArg)
                SystemIntentKind.GPS_LOCATION -> handleGpsLocation()
                SystemIntentKind.CALL_CONTROL -> handleCallControl(parsed.primaryArg)
                SystemIntentKind.HISTORY_RECALL -> handleHistoryRecall(parsed.primaryArg, parsed.secondaryArg, currentSettings, fromVoice)
                SystemIntentKind.SCAN_MODELS -> handleScanModels()
                SystemIntentKind.OMNI_CORE -> handleOmniCoreCommand(parsed.primaryArg, parsed.secondaryArg)
                SystemIntentKind.DELETE_MESSAGE -> handleDeleteMessage(parsed.primaryArg, parsed.secondaryArg)
                SystemIntentKind.REPLY_NOTIFICATION -> handleReplyLastNotification(parsed.primaryArg)
                else -> {
                    val a11yConnected = JarvisAccessibilityClient.ensureConnected(context)
                    val beforePkg = if (a11yConnected) JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty() else ""
                    val omniRepo = omniCoreRepository
                    val omniState = omniRepo?.current
                    val isMutatingAction = parsed.kind in setOf(
                        SystemIntentKind.SEND_SMS, SystemIntentKind.SEND_EMAIL, SystemIntentKind.TEXT_CONTACT,
                        SystemIntentKind.SOCIAL_ACTION, SystemIntentKind.TYPE_TEXT, SystemIntentKind.TAP_TEXT,
                        SystemIntentKind.ENTER_PIN, SystemIntentKind.PASTE_TEXT, SystemIntentKind.SIGNIN_ASSIST,
                        SystemIntentKind.SIGNUP_ASSIST, SystemIntentKind.LONG_PRESS_TEXT, SystemIntentKind.DOUBLE_TAP_TEXT,
                        SystemIntentKind.DRAG_DROP, SystemIntentKind.SHARE_TO_APP, SystemIntentKind.PERFORM_GESTURE
                    )
                    if (omniRepo != null && omniState != null && isMutatingAction && omniState.panicLockdown) {
                        omniRepo.logAudit(104, "FIREWALL", "Blocked (${parsed.kind})", "Panic Lockdown active", allowed = false)
                        return DirectCommandOutcome(
                            "Blocked ${parsed.kind.name} because Panic Lockdown is engaged. Say 'release panic lockdown' to resume.",
                            "Panic Lockdown",
                            false
                        )
                    }
                    if (omniRepo != null && omniState != null && isMutatingAction && beforePkg.isNotBlank() &&
                        !omniRepo.canAutomatePackage(beforePkg, requiresWrite = true)
                    ) {
                        omniRepo.logAudit(108, "FIREWALL", "Blocked $beforePkg", "Action ${parsed.kind}", allowed = false)
                        return DirectCommandOutcome(
                            "Blocked action inside $beforePkg by your Per-App Permission Firewall.",
                            "App Firewall",
                            false
                        )
                    }
                    if (omniRepo != null && omniState != null && isMutatingAction && omniState.dryRunMode) {
                        omniRepo.logAudit(105, "DRY_RUN", "Preview ${parsed.kind}", parsed.primaryArg.take(120), allowed = true)
                        return DirectCommandOutcome(
                            "Dry-Run preview: would run ${parsed.kind.name} (${parsed.primaryArg.take(80)}) on ${beforePkg.ifBlank { "current app" }}. Turn off Dry-Run to execute.",
                            "Dry-Run Preview",
                            true
                        )
                    }
                    val externalAppVisible = a11yConnected &&
                        beforePkg.isNotBlank() &&
                        !beforePkg.equals(context.packageName, ignoreCase = true) &&
                        !beforePkg.contains("launcher", ignoreCase = true)
                    val canResolveAsApp = parsed.kind == SystemIntentKind.OPEN_APP &&
                        JarvisSystemAssistant.canResolveInstalledApp(context, parsed.primaryArg)

                    if (parsed.kind == SystemIntentKind.OPEN_APP && !canResolveAsApp && externalAppVisible) {
                        val inAppOutcome = tryOpenTargetInsideForegroundApp(parsed.primaryArg, currentSettings)
                        localRepo.logAiActivity("SYSTEM_ACTION", "${inAppOutcome.label}: ${inAppOutcome.reply}")
                        if (hasMoreSteps && inAppOutcome.success) delay(240L)
                        inAppOutcome
                    } else {
                        val exec = JarvisSystemAssistant.execute(context, parsed)
                        if (!exec.handled) null else {
                            localRepo.logAiActivity("SYSTEM_ACTION", "${exec.actionLabel}: ${exec.replyText}")
                            if (parsed.kind == SystemIntentKind.OPEN_APP && exec.launchedTarget) {
                                deviceLearningEngine.recordAppInteraction(parsed.primaryArg)
                            }
                            if (!exec.launchedTarget && parsed.kind in setOf(
                                    SystemIntentKind.SET_ALARM,
                                    SystemIntentKind.SET_TIMER,
                                    SystemIntentKind.ADD_CALENDAR_EVENT
                                )
                            ) {
                                val capName = when (parsed.kind) {
                                    SystemIntentKind.SET_ALARM -> "clock alarm"
                                    SystemIntentKind.SET_TIMER -> "timer clock"
                                    else -> "calendar"
                                }
                                offerAppDownload(capName, capName)
                            } else {
                                var verifiedSuccess = exec.launchedTarget || parsed.kind in setOf(
                                    SystemIntentKind.DEVICE_STATUS,
                                    SystemIntentKind.TIME_DATE,
                                    SystemIntentKind.READ_SCREEN,
                                    SystemIntentKind.GUIDE_SCREEN
                                )
                                var replyForStep = exec.replyText
                                var labelForStep = exec.actionLabel
                                if (exec.launchedTarget &&
                                    parsed.kind in setOf(SystemIntentKind.SET_ALARM, SystemIntentKind.SET_TIMER) &&
                                    a11yConnected
                                ) {
                                    delay(550L)
                                    confirmAlarmOrTimerDialogIfVisible()
                                }
                                if (exec.launchedTarget &&
                                    parsed.kind in setOf(SystemIntentKind.OPEN_APP, SystemIntentKind.OPEN_URL, SystemIntentKind.PLATFORM_SEARCH, SystemIntentKind.WEB_SEARCH)
                                ) {
                                    val waitTarget = if (parsed.kind == SystemIntentKind.OPEN_APP) parsed.primaryArg else "chrome"
                                    val entered = waitForAppForeground(waitTarget, if (hasMoreSteps) 3600L else 2200L, beforePkg)
                                    if (hasMoreSteps) {
                                        delay(if (parsed.kind == SystemIntentKind.PLATFORM_SEARCH || parsed.kind == SystemIntentKind.OPEN_URL) 700L else 300L)
                                    }
                                    if (a11yConnected && !entered && parsed.kind == SystemIntentKind.OPEN_APP && !waitTarget.equals("zyrax", ignoreCase = true)) {
                                        verifiedSuccess = false
                                        replyForStep = "I tried opening ${parsed.primaryArg}, Rocky, but Android hasn't brought it onto the screen yet (check if your screen is locked or allow Background Pop-up permission for ZYRAX)."
                                        labelForStep = "${parsed.primaryArg} Launch Blocked"
                                    }
                                }
                                DirectCommandOutcome(replyForStep, labelForStep, verifiedSuccess)
                            }
                        }
                    }
                }
            }

            if (parsed.kind == SystemIntentKind.GLOBAL_NAV && parsed.primaryArg.equals("screenshot", ignoreCase = true)) {
                prevScreenshotSuccess = stepResult?.success == true
                if (prevScreenshotSuccess && hasMoreSteps) {
                    delay(550L)
                }
            } else if (parsed.kind != SystemIntentKind.SHARE_TO_APP) {
                prevScreenshotSuccess = false
            }

            if (stepResult != null) {
                if (stepResult.reply.isNotBlank()) replies.add(stepResult.reply)
                if (stepResult.label.isNotBlank()) labels.add(stepResult.label)
                if (!stepResult.success) allSucceeded = false
                stepRecords.add(
                    StepExecutionRecord(
                        stepNumber = index + 1,
                        actionName = stepResult.label.ifBlank { parsed.kind.name },
                        target = parsed.primaryArg.ifBlank { prompt.take(32) },
                        success = stepResult.success,
                        detail = stepResult.reply.ifBlank { if (stepResult.success) "Done" else "Failed" }
                    )
                )
                if (!stepResult.success && hasMoreSteps) {
                    val nextKind = commands[index + 1].kind
                    val isCriticalPrerequisite = parsed.kind in setOf(
                        SystemIntentKind.OPEN_APP,
                        SystemIntentKind.OPEN_URL,
                        SystemIntentKind.PLATFORM_SEARCH
                    ) || (parsed.kind == SystemIntentKind.GLOBAL_NAV && parsed.primaryArg.equals("screenshot", ignoreCase = true))
                    val nextDependsOnPrior = nextKind in setOf(
                        SystemIntentKind.TAP_TEXT,
                        SystemIntentKind.TYPE_TEXT,
                        SystemIntentKind.SHARE_TO_APP,
                        SystemIntentKind.GLOBAL_NAV,
                        SystemIntentKind.READ_SCREEN
                    )
                    if (isCriticalPrerequisite && nextDependsOnPrior) {
                        replies.add("Stopped before step ${index + 2} because step ${index + 1} didn't succeed.")
                        break
                    }
                }
            } else if (commands.size == 1) {
                return null
            }
        }

        if (replies.isEmpty()) return null
        val finalReply = if (stepRecords.size > 1) {
            if (OfflineAssistantEngine.isNetworkConnected(context)) {
                val baseSnapshot = NvidiaNimClient.LiveContextSnapshot(
                    primaryActivity = currentSettings.primaryActivity,
                    rollingConversationSummary = _rollingSummary.value.takeIf { it.isNotBlank() },
                    customNicknames = currentSettings.customNicknames
                )
                synthesizeActionFeedbackReply(
                    userPrompt = prompt,
                    records = stepRecords,
                    baseSnapshot = baseSnapshot,
                    modelId = currentSettings.selectedModelId
                ) ?: buildDeterministicMultiStepSummary(stepRecords)
            } else {
                buildDeterministicMultiStepSummary(stepRecords)
            }
        } else {
            replies.joinToString(" ")
        }
        return DirectCommandOutcome(finalReply, labels.distinct().joinToString(", "), allSucceeded)
    }

    private suspend fun trySmartForegroundShortcut(prompt: String): DirectCommandOutcome? {
        if (!JarvisAccessibilityClient.ensureConnected(context)) return null
        val fgPkg = JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty()
        if (fgPkg.isBlank() || fgPkg.equals(context.packageName, ignoreCase = true)) return null

        val lower = prompt.lowercase(Locale.US).replace(Regex("[!?.,]+$"), "").trim()
        if (lower.isBlank()) return null

        // Quick send confirmation when user explicitly says "send" / "send it" / "hit send" while inside a chat compose screen
        if (lower in setOf("send", "send it", "hit send", "press send", "send message", "send now") &&
            JarvisAccessibilityClient.findSendButtonBounds(context) != null
        ) {
            val tap = JarvisAccessibilityClient.tapSendButton(context)
            return DirectCommandOutcome(tap.message, "Send Message", tap.success)
        }

        // Quick compose inside active chat when user says "reply hey" or "say I'm here"
        val replyMatch = Regex("^(?:please\\s+)?(?:reply|say)\\s+[\"']?(.+?)[\"']?$", RegexOption.IGNORE_CASE).find(prompt.trim())
        if (replyMatch != null && JarvisAccessibilityClient.hasMessageComposeBox(context)) {
            val msgText = replyMatch.groupValues[1].trim()
            if (msgText.isNotBlank()) {
                val platform = JarvisAccessibilityClient.detectForegroundMessagingPlatform(context) ?: "Current App"
                val staged = stageMessageAndAskSendConfirmation(platform, "this chat", msgText)
                return DirectCommandOutcome(staged.first, staged.second, true)
            }
        }

        // Zero-lag direct screen match for short non-question phrases visible on the active external screen (e.g., "Habibi", "Updates", "Orders")
        val words = lower.split(Regex("\\s+")).filter { it.isNotBlank() }
        val conversationalStarters = setOf(
            "what", "whats", "what's", "who", "whos", "who's", "why", "when", "where", "how",
            "explain", "tell", "describe", "hi", "hello", "hey", "yo", "thanks", "thank",
            "yes", "no", "ok", "okay", "sure", "is", "are", "was", "were", "can", "could",
            "would", "should", "do", "does", "did", "calculate", "compute"
        )
        if (words.size in 1..4 && words.first() !in conversationalStarters && !words.all { it.all(Char::isDigit) }) {
            if (JarvisAccessibilityClient.hasVisibleMatchingNode(context, prompt)) {
                val tap = JarvisAccessibilityClient.clickNodeByText(context, prompt)
                if (tap.success) {
                    localRepo.logAiActivitySyncSafe("SCREEN_SHORTCUT", "Tapped visible \"$prompt\" in $fgPkg")
                    return DirectCommandOutcome(tap.message, "Screen Tap", true)
                }
            }
        }
        return null
    }

    private fun promptNeedsLiveScreen(prompt: String, looksLikeTask: Boolean): Boolean {
        if (looksLikeTask) return true
        val lower = prompt.lowercase(Locale.US)
        val explicitScreenRef = Regex(
            "\\b(on my screen|on the screen|my screen|this screen|screen helper|what'?s on|whats on|see on screen|visible on screen|click|tap|scroll down|scroll up|swipe)\\b"
        ).containsMatchIn(lower)
        if (isOnlineOrKnowledgeQuery(prompt) && !explicitScreenRef) return false
        return Regex(
            "\\b(screen|this|here|page|visible|showing|see on|what'?s on|whats on|read|app|chat|message|button|menu|setting|whatsapp|instagram|tiktok|youtube|chrome|alarm|clock|battery|status)\\b"
        ).containsMatchIn(lower)
    }

    private suspend fun callNimWithFastFallback(
        userPrompt: String,
        primaryModelId: String,
        history: List<com.example.data.local.ConversationMessageEntity>,
        memories: List<com.example.data.local.MemoryFactEntity>,
        snapshot: NvidiaNimClient.LiveContextSnapshot,
        maxTokens: Int,
        compactPrompt: Boolean,
        fastConversational: Boolean,
        primaryFirstTokenWaitMs: Long,
        primaryTotalWaitMs: Long,
        fallbackTotalWaitMs: Long,
        onFallbackTriggered: (String) -> Unit = {},
        onPartialToken: (String) -> Unit
    ): JarvisAiResult {
        val resolvedPrimary = AiModelOption.normalizeModelId(primaryModelId)
        val safePrompt = ZyraxReliabilityCore.redactSecrets(userPrompt)
        val safeSnapshot = snapshot.copy(
            activeScreenSummary = snapshot.activeScreenSummary?.let { ZyraxReliabilityCore.redactSecrets(it) },
            deviceKnowledgeSummary = snapshot.deviceKnowledgeSummary?.let { ZyraxReliabilityCore.redactSecrets(it) },
            internetSearchContext = snapshot.internetSearchContext?.let { ZyraxReliabilityCore.redactSecrets(it) }
        )
        val fallbackChain = buildList {
            if (resolvedPrimary != "deepseek-ai/deepseek-v3.2") {
                add("deepseek-ai/deepseek-v3.2" to "DeepSeek V3.2 (671B)")
            }
            if (resolvedPrimary != "qwen/qwen3-235b-a22b") {
                add("qwen/qwen3-235b-a22b" to "Qwen3 235B")
            }
            if (resolvedPrimary != "nvidia/nemotron-3.5-super-vl-120b-a12b") {
                add("nvidia/nemotron-3.5-super-vl-120b-a12b" to "Nemotron 3.5 Super 120B")
            }
            if (resolvedPrimary != "nvidia/llama-3.3-nemotron-super-49b-v1.5") {
                add("nvidia/llama-3.3-nemotron-super-49b-v1.5" to "Nemotron Super 49B")
            }
            if (resolvedPrimary != "nvidia/nemotron-mini-4b-instruct") {
                add("nvidia/nemotron-mini-4b-instruct" to "Nemotron Mini 4B")
            }
        }
        if (fallbackChain.isEmpty()) {
            return withTimeoutOrNull(primaryTotalWaitMs) {
                nimClient.chatWithStreaming(
                    userPrompt = safePrompt,
                    modelId = resolvedPrimary,
                    history = history,
                    memories = memories,
                    snapshot = safeSnapshot,
                    maxTokens = maxTokens,
                    compactPrompt = compactPrompt,
                    fastConversational = fastConversational,
                    onPartialToken = onPartialToken
                )
            } ?: JarvisAiResult.Error("Cloud response timed out, Sir — please try again.")
        }

        val streamActive = java.util.concurrent.atomic.AtomicBoolean(false)
        val primaryResult: JarvisAiResult = coroutineScope {
            val primaryJob = async {
                withTimeoutOrNull(primaryTotalWaitMs) {
                    nimClient.chatWithStreaming(
                        userPrompt = safePrompt,
                        modelId = resolvedPrimary,
                        history = history,
                        memories = memories,
                        snapshot = safeSnapshot,
                        maxTokens = maxTokens,
                        compactPrompt = compactPrompt,
                        fastConversational = fastConversational,
                        onStreamActivity = { streamActive.set(true) },
                        onPartialToken = { partial ->
                            if (partial.isNotBlank()) streamActive.set(true)
                            onPartialToken(partial)
                        }
                    )
                } ?: JarvisAiResult.Error("Primary cloud model timed out, Sir.")
            }
            val watchdogJob = launch {
                delay(primaryFirstTokenWaitMs)
                if (!streamActive.get() && primaryJob.isActive) {
                    primaryJob.cancel()
                }
            }
            val awaited = runCatching { primaryJob.await() }.getOrElse {
                JarvisAiResult.Error("Primary cloud model stalled before connecting.")
            }
            watchdogJob.cancel()
            awaited
        }

        if (primaryResult is JarvisAiResult.Success || primaryResult is JarvisAiResult.ConfigurationRequired) {
            return primaryResult
        }

        if (!OfflineAssistantEngine.isNetworkConnected(context)) {
            return primaryResult
        }

        for ((fallbackModelId, fallbackLabel) in fallbackChain) {
            onFallbackTriggered(fallbackLabel)
            val fallbackAttempt = withTimeoutOrNull(fallbackTotalWaitMs) {
                nimClient.chatWithStreaming(
                    userPrompt = safePrompt,
                    modelId = fallbackModelId,
                    history = history,
                    memories = memories,
                    snapshot = safeSnapshot,
                    maxTokens = maxTokens,
                    compactPrompt = compactPrompt,
                    fastConversational = fastConversational,
                    onPartialToken = onPartialToken
                )
            }
            if (fallbackAttempt is JarvisAiResult.Success) {
                return fallbackAttempt
            }
        }
        return primaryResult
    }

    private fun buildConnectedPluginsPromptSummary(): String? {
        val repo = pluginRepository ?: return null
        val connected = repo.connectedPlugins.value
        if (connected.isEmpty()) return null
        val names = connected.keys.mapNotNull { id -> repo.findPluginById(id)?.name ?: id }
        return if (names.isEmpty()) null else "Connected plugins (${names.size}): ${names.joinToString(", ")}"
    }

    private suspend fun tryHandlePluginIntent(
        prompt: String,
        currentSettings: JarvisUserSettings = JarvisUserSettings()
    ): DirectCommandOutcome? {
        val repo = pluginRepository ?: return null
        val engine = pluginExecutionEngine ?: return null
        val allPlugins = repo.allPlugins.value
        val matchedPlugin = PluginCatalog.detectPluginIntent(prompt, allPlugins) ?: return null

        val lower = prompt.lowercase(Locale.US)
        val wantsConnectDirectly = Regex("\\b(connect|set up|setup|link|configure|authorize)\\b").containsMatchIn(lower)
        val config = repo.getConnection(matchedPlugin.id)
        val isZeroKeyMode = config?.connectionMode == PluginConnectionMode.INSTANT_PUBLIC ||
            config?.connectionMode == PluginConnectionMode.APP_BRIDGE
        if (config == null || !config.enabled || (!isZeroKeyMode && config.apiToken.isBlank() && config.endpointUrl.isBlank())) {
            if (matchedPlugin.connectionMode == PluginConnectionMode.INSTANT_PUBLIC) {
                repo.quickConnectPlugin(matchedPlugin, PluginConnectionMode.INSTANT_PUBLIC)
                val quickCfg = repo.getConnection(matchedPlugin.id)!!
                updateTaskProgress(TaskStage.EXECUTING, "${matchedPlugin.name} Plugin", "Connected in 1 tap...")
                val outcome = engine.executePrompt(matchedPlugin, quickCfg, prompt)
                localRepo.logAiActivity("PLUGIN_${matchedPlugin.id.uppercase(Locale.US)}", "${outcome.actionLabel}: ${outcome.replyText.take(120)}")
                return DirectCommandOutcome(outcome.replyText, outcome.actionLabel, outcome.success)
            }
            pendingPluginConnectSession = matchedPlugin to System.currentTimeMillis()
            _pendingConfirmationSummary.value = "Connect ${matchedPlugin.name} plugin?"
            return if (wantsConnectDirectly) {
                pendingPluginConnectSession = null
                _pendingConfirmationSummary.value = null
                _navigationEvents.tryEmit("settings")
                _pluginConnectRequests.tryEmit(matchedPlugin)
                DirectCommandOutcome(
                    "Opening ${matchedPlugin.name} plugin setup in Settings now, Rocky — just tap Connect in 1 tap.",
                    "${matchedPlugin.name} Plugin",
                    true
                )
            } else {
                DirectCommandOutcome(
                    "Your ${matchedPlugin.name} connector isn't connected yet, Rocky — want me to open it so you can connect in 1 tap via Phone App or Token?",
                    "${matchedPlugin.name} Plugin Needed",
                    true
                )
            }
        }

        updateTaskProgress(TaskStage.EXECUTING, "${matchedPlugin.name} Plugin", "Running via connected plugin...")
        val outcome = engine.executePrompt(matchedPlugin, config, prompt)
        if (outcome.requiresAppBridge) {
            return executePluginAppBridge(matchedPlugin, prompt, currentSettings)
        }
        if (outcome.requiresConfirmation && outcome.pendingDraft != null) {
            pendingPluginActionDraft = outcome.pendingDraft
            _pendingConfirmationSummary.value = outcome.pendingDraft.actionSummary
        }
        localRepo.logAiActivity(
            "PLUGIN_${matchedPlugin.id.uppercase(Locale.US)}",
            "${outcome.actionLabel}: ${outcome.replyText.take(120)}"
        )
        return DirectCommandOutcome(outcome.replyText, outcome.actionLabel, outcome.success)
    }

    private suspend fun executePluginAppBridge(
        plugin: PluginDefinition,
        prompt: String,
        currentSettings: JarvisUserSettings
    ): DirectCommandOutcome {
        val installedPkg = plugin.companionPackages.firstOrNull { isPackageInstalled(it) }
        val launchRes = if (installedPkg != null) {
            val intent = context.packageManager.getLaunchIntentForPackage(installedPkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                val ok = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (ok) {
                    DirectCommandOutcome("Opened ${plugin.name} on your phone, Rocky.", "${plugin.name} App Bridge", true)
                } else {
                    val sys = JarvisSystemAssistant.execute(context, ParsedSystemCommand(SystemIntentKind.OPEN_APP, plugin.name))
                    DirectCommandOutcome(sys.replyText, sys.actionLabel, sys.launchedTarget)
                }
            } else {
                val sys = JarvisSystemAssistant.execute(context, ParsedSystemCommand(SystemIntentKind.OPEN_APP, plugin.name))
                DirectCommandOutcome(sys.replyText, sys.actionLabel, sys.launchedTarget)
            }
        } else {
            val sys = JarvisSystemAssistant.execute(context, ParsedSystemCommand(SystemIntentKind.OPEN_APP, plugin.name))
            DirectCommandOutcome(sys.replyText, sys.actionLabel, sys.launchedTarget)
        }

        if (!launchRes.success) return launchRes

        val entered = waitForAppForeground(installedPkg ?: plugin.name, 3_600L)
        delay(380L)
        val bareOpen = Regex("^(?:please\\s+)?(?:open|launch|start)\\s+${Regex.escape(plugin.name)}$", RegexOption.IGNORE_CASE)
            .matches(prompt.trim())
        if (entered && !bareOpen && JarvisAccessibilityClient.ensureConnected(context)) {
            val (autoOk, autoReply) = runAutonomousUiTask("Inside ${plugin.name}: $prompt", currentSettings)
            localRepo.logAiActivity("PLUGIN_BRIDGE_${plugin.id.uppercase(Locale.US)}", autoReply.take(120))
            return DirectCommandOutcome(autoReply, "${plugin.name} App Bridge", autoOk)
        }
        return DirectCommandOutcome(
            "Opened ${plugin.name} for you, Rocky.",
            "${plugin.name} App Bridge",
            true
        )
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return runCatching {
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        }.getOrDefault(false)
    }

    private suspend fun handlePendingPluginActionDraft(
        prompt: String,
        draft: PendingPluginActionDraft
    ): DirectCommandOutcome? {
        val lower = prompt.lowercase(Locale.US).replace(Regex("[!?.,]+$"), "").trim()
        if (lower in setOf("no", "nope", "cancel", "abort", "skip", "never mind", "nevermind", "don't", "dont", "stop")) {
            pendingPluginActionDraft = null
            _pendingConfirmationSummary.value = null
            return DirectCommandOutcome("Cancelled that ${draft.pluginName} action, Sir.", "${draft.pluginName} Cancelled", true)
        }
        val confirmed = Regex("\\b(yes|yeah|yep|sure|confirm|send|send it|do it|go ahead|submit|create it|post it|ok|okay)\\b")
            .containsMatchIn(lower)
        if (!confirmed) return null

        val repo = pluginRepository ?: return null
        val engine = pluginExecutionEngine ?: return null
        val cfg = repo.getConnection(draft.pluginId)
            ?: return DirectCommandOutcome(
                "${draft.pluginName} was disconnected, Sir. Reconnect it in Settings → AI Plugins Hub.",
                "${draft.pluginName} Disconnected",
                false
            )
        pendingPluginActionDraft = null
        _pendingConfirmationSummary.value = null
        val result = engine.executeConfirmedDraft(draft, cfg)
        localRepo.logAiActivity("PLUGIN_${draft.pluginId.uppercase(Locale.US)}", "${result.actionLabel}: ${result.replyText.take(120)}")
        return DirectCommandOutcome(result.replyText, result.actionLabel, result.success)
    }

    private fun handlePendingPluginConnectTurn(
        prompt: String,
        plugin: PluginDefinition
    ): DirectCommandOutcome? {
        val lower = prompt.lowercase(Locale.US).replace(Regex("[!?.,]+$"), "").trim()
        if (lower in setOf("no", "nope", "not now", "later", "cancel", "skip", "never mind", "nevermind")) {
            pendingPluginConnectSession = null
            _pendingConfirmationSummary.value = null
            return DirectCommandOutcome(
                "Understood, Sir. You can connect ${plugin.name} anytime inside Settings → AI Plugins Hub.",
                "Plugin Skipped",
                true
            )
        }
        val wantsConnect = Regex("\\b(yes|yeah|yep|sure|connect|connect it|open|open it|set it up|setup|ok|okay|please|let's do it|do it|i want)\\b")
            .containsMatchIn(lower)
        if (!wantsConnect) return null

        pendingPluginConnectSession = null
        _pendingConfirmationSummary.value = null
        _navigationEvents.tryEmit("settings")
        _pluginConnectRequests.tryEmit(plugin)
        return DirectCommandOutcome(
            "Opening ${plugin.name} plugin setup now, Sir. Enter your ${plugin.authType.credentialLabel} and tap Save & Connect, then ask me again anytime.",
            "${plugin.name} Setup",
            true
        )
    }

    private fun looksLikeDeviceTaskRequest(prompt: String): Boolean =
        Companion.looksLikeDeviceTaskRequest(prompt)

    @Suppress("DEPRECATION")
    private suspend fun initiateDeviceUnlockFlow(settings: JarvisUserSettings): DirectCommandOutcome {
        val a11yConnected = JarvisAccessibilityClient.ensureConnected(context)
        val wokeViaService = if (a11yConnected) {
            JarvisAccessibilityClient.wakeScreenBriefly(context, 18_000L)
        } else {
            false
        }
        if (!wokeViaService) {
            runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "JarvisAI::UnlockWake"
                )?.acquire(18_000L)
            }
        }

        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && !km.isKeyguardLocked) {
            return DirectCommandOutcome("Your device is already unlocked, Rocky.", "Already Unlocked", true)
        }
        if (!a11yConnected) {
            return DirectCommandOutcome(
                screenHelperUnavailableMessage("unlock the screen for you"),
                "Screen Helper Needed",
                false
            )
        }
        if (!settings.deviceUnlockEnabled) {
            return DirectCommandOutcome(
                "Voice device unlock is turned off, Rocky. Enable it and save your Safe Word plus PIN or pattern in ZYRAX Settings first.",
                "Unlock Disabled",
                false
            )
        }
        val hasMethod = credentialStore.hasDeviceUnlockPin() || credentialStore.hasDeviceUnlockPattern()
        if (!credentialStore.hasDeviceSafeWord() || !hasMethod) {
            return DirectCommandOutcome(
                "Please set your Safe Word and either a Device Unlock PIN or 3x3 pattern inside ZYRAX Settings first, Rocky.",
                "Unlock Setup Needed",
                false
            )
        }

        pendingUnlockSession = PendingUnlockSession()
        _pendingConfirmationSummary.value = "Say your Safe Word to unlock device"
        return DirectCommandOutcome(
            "Waking the screen now, Rocky. What is your safe word?",
            "Safe Word Required",
            true
        )
    }

    private suspend fun handlePendingUnlockTurn(
        prompt: String,
        session: PendingUnlockSession,
        settings: JarvisUserSettings,
        fromVoice: Boolean
    ): DirectCommandOutcome? {
        val lower = prompt.lowercase(Locale.US).trim().replace(Regex("[!?.,]+$"), "")
        if (lower in setOf("cancel", "stop", "never mind", "nevermind", "abort")) {
            pendingUnlockSession = null
            _pendingConfirmationSummary.value = null
            return DirectCommandOutcome("Unlock cancelled, Rocky.", "Unlock Cancelled", true)
        }

        if (!credentialStore.verifySafeWord(prompt)) {
            val remaining = session.attemptsRemaining - 1
            return if (remaining <= 0) {
                pendingUnlockSession = null
                _pendingConfirmationSummary.value = null
                DirectCommandOutcome(
                    "Safe word did not match after 3 attempts, Rocky. Keeping your device locked.",
                    "Safe Word Denied",
                    false
                )
            } else {
                pendingUnlockSession = session.copy(attemptsRemaining = remaining)
                DirectCommandOutcome(
                    "That safe word didn't match, Rocky — $remaining attempt${if (remaining == 1) "" else "s"} left. Please repeat your safe word.",
                    "Safe Word Retry",
                    false
                )
            }
        }

        if (!verifyOwnerLockIfNeeded(settings, fromVoice, "unlocking the device")) {
            pendingUnlockSession = null
            _pendingConfirmationSummary.value = null
            return DirectCommandOutcome(
                "Safe word matched, Rocky, but your enrolled Voiceprint did not verify under Voice Lock.",
                "Voice Lock",
                false
            )
        }

        pendingUnlockSession = null
        _pendingConfirmationSummary.value = null

        if (!JarvisAccessibilityClient.ensureConnected(context)) {
            return DirectCommandOutcome(screenHelperUnavailableMessage("enter your unlock PIN or pattern"), "Screen Helper Needed", false)
        }
        val pin = credentialStore.getDeviceUnlockPin()
        val dots = credentialStore.getDeviceUnlockPattern()
        val outcome = when {
            pin.length >= 4 -> {
                val pinAttempt = JarvisAccessibilityClient.performPinUnlock(context, pin)
                if (!pinAttempt.success && dots.size >= 4) {
                    JarvisAccessibilityClient.performPatternUnlock(context, dots)
                } else {
                    pinAttempt
                }
            }
            dots.size >= 4 -> JarvisAccessibilityClient.performPatternUnlock(context, dots)
            else -> return DirectCommandOutcome(
                "Safe word confirmed, Rocky, but no valid PIN or pattern is saved in Settings.",
                "Unlock Method Needed",
                false
            )
        }
        localRepo.logAiActivity("DEVICE_UNLOCK", if (outcome.success) "Unlocked device via Safe Word" else outcome.message)
        return DirectCommandOutcome(
            outcome.message,
            if (outcome.success) "Device Unlocked" else "Unlock Check",
            outcome.success
        )
    }

    private suspend fun handleDevicePowerAction(mode: String): DirectCommandOutcome {
        if (!JarvisAccessibilityClient.ensureConnected(context)) {
            return DirectCommandOutcome(
                screenHelperUnavailableMessage("put the device to sleep or open the power menu"),
                "Screen Helper Needed",
                false
            )
        }

        return if (mode.equals("sleep", ignoreCase = true)) {
            _suppressScreenAwakeTemporarily.value = true
            delay(220L)
            val res = JarvisAccessibilityClient.performPowerAction(context, "sleep")
            scope.launch {
                delay(6500L)
                _suppressScreenAwakeTemporarily.value = false
            }
            localRepo.logAiActivity("DEVICE_POWER", res.message)
            DirectCommandOutcome(res.message, "Device Sleep", res.success)
        } else {
            val res = JarvisAccessibilityClient.performPowerAction(context, mode)
            localRepo.logAiActivity("DEVICE_POWER", res.message)
            DirectCommandOutcome(
                res.message,
                if (mode.equals("restart", ignoreCase = true)) "Restart Menu" else "Shutdown Menu",
                res.success
            )
        }
    }

    private suspend fun applyVisualFeedbackToggle(
        cmd: ParsedSystemCommand,
        currentSettings: JarvisUserSettings
    ): DirectCommandOutcome {
        val enabled = cmd.secondaryArg == "true"
        var newTap = currentSettings.showTapIndicator
        var newHighlight = currentSettings.showHighlightIndicator
        var newScroll = currentSettings.showScrollIndicator
        when (cmd.primaryArg) {
            "tap" -> {
                newTap = enabled
                prefsRepo.setShowTapIndicator(enabled)
            }
            "highlight" -> {
                newHighlight = enabled
                prefsRepo.setShowHighlightIndicator(enabled)
            }
            "scroll" -> {
                newScroll = enabled
                prefsRepo.setShowScrollIndicator(enabled)
            }
        }
        JarvisAccessibilityClient.applyVisualFeedbackSettings(
            context = context,
            showTap = newTap,
            showHighlight = newHighlight,
            showScroll = newScroll
        )
        return DirectCommandOutcome(
            "Visual ${cmd.primaryArg} indicator turned ${if (enabled) "on" else "off"}, Sir.",
            "Visual HUD",
            true
        )
    }

    private suspend fun handleDeviceSettingControl(setting: String, mode: String): DirectCommandOutcome {
        val a11yConnected = JarvisAccessibilityClient.ensureConnected(context)
        val labelName = setting.replaceFirstChar { it.uppercase() }
        if (mode == "close") {
            if (!a11yConnected) {
                return DirectCommandOutcome(
                    screenHelperUnavailableMessage("close $setting settings"),
                    "Screen Helper Needed",
                    false
                )
            }
            val closed = JarvisAccessibilityClient.closeCurrentSettingsScreen(context, setting)
            localRepo.logAiActivity("SETTING_CLOSED", "Closed $setting settings")
            return DirectCommandOutcome(closed.message, "$labelName Closed", closed.success)
        }

        if (mode == "open") {
            val openRes = JarvisSystemAssistant.openSettingPanelForModification(context, setting)
            return DirectCommandOutcome(openRes.replyText, openRes.actionLabel, openRes.launchedTarget)
        }

        // Direct hardware Flashlight / Torch control with Quick Settings fallback
        if (setting == "flashlight") {
            val targetOn = when (mode) {
                "on" -> true
                "off" -> false
                else -> !torchEnabledState
            }
            val cm = runCatching { context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager }.getOrNull()
            val camId = runCatching {
                cm?.cameraIdList?.firstOrNull { id ->
                    val chars = cm.getCameraCharacteristics(id)
                    val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    val isBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                    hasFlash && isBack
                } ?: cm?.cameraIdList?.firstOrNull { id ->
                    cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
            }.getOrNull()

            if (cm != null && camId != null) {
                val torchOk = runCatching {
                    cm.setTorchMode(camId, targetOn)
                    true
                }.getOrDefault(false)
                if (torchOk) {
                    torchEnabledState = targetOn
                    _torchEnabled.value = targetOn
                    localRepo.logAiActivity("FLASHLIGHT", "Torch turned ${if (targetOn) "on" else "off"}")
                    return DirectCommandOutcome(
                        "Turned ${if (targetOn) "on" else "off"} your flashlight, Sir.",
                        if (targetOn) "Flashlight On" else "Flashlight Off",
                        true
                    )
                }
            }
            if (a11yConnected) {
                val qsTorch = JarvisAccessibilityClient.toggleQuickSettingsTile(
                    context = context,
                    keywords = listOf("flashlight", "torch"),
                    desiredOn = when (mode) {
                        "on" -> true
                        "off" -> false
                        else -> null
                    }
                )
                return DirectCommandOutcome(qsTorch.message, "Flashlight", qsTorch.success)
            }
            return DirectCommandOutcome("I couldn't access your device flashlight hardware right now, Sir.", "Flashlight Error", false)
        }

        // Exact Volume Percentage ("media|70")
        if (setting == "volume_pct") {
            val parts = mode.split("|", limit = 2)
            val streamName = parts.getOrElse(0) { "media" }.ifBlank { "media" }
            val pct = parts.getOrElse(1) { "50" }.toIntOrNull()?.coerceIn(0, 100) ?: 50
            val streamType = when (streamName) {
                "ring", "ringer" -> AudioManager.STREAM_RING
                "alarm" -> AudioManager.STREAM_ALARM
                "call", "voice" -> AudioManager.STREAM_VOICE_CALL
                "notification" -> AudioManager.STREAM_NOTIFICATION
                "system" -> AudioManager.STREAM_SYSTEM
                else -> AudioManager.STREAM_MUSIC
            }
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return DirectCommandOutcome("Audio service is unavailable on this device, Sir.", "Audio Error", false)
            val maxVol = audio.getStreamMaxVolume(streamType).coerceAtLeast(1)
            val targetIdx = kotlin.math.round((pct / 100f) * maxVol).toInt().coerceIn(0, maxVol)
            val volOk = runCatching {
                audio.setStreamVolume(streamType, targetIdx, AudioManager.FLAG_SHOW_UI)
                true
            }.getOrDefault(false)
            return if (volOk) {
                localRepo.logAiActivity("VOLUME_CONTROL", "Set $streamName volume to $pct%")
                DirectCommandOutcome("Set $streamName volume to $pct%, Sir.", "Volume Control", true)
            } else {
                DirectCommandOutcome("Android restricted changing $streamName volume right now (check Do Not Disturb permission), Sir.", "Volume Restricted", false)
            }
        }

        // Ringer mode switching ("vibrate", "silent", "normal")
        if (setting == "ringer_mode") {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return DirectCommandOutcome("Audio service is unavailable on this device, Sir.", "Audio Error", false)
            val targetMode = when (mode) {
                "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                "silent" -> AudioManager.RINGER_MODE_SILENT
                else -> AudioManager.RINGER_MODE_NORMAL
            }
            val modeOk = runCatching {
                audio.ringerMode = targetMode
                true
            }.getOrDefault(false)
            if (modeOk) {
                localRepo.logAiActivity("RINGER_MODE", "Switched phone to $mode mode")
                return DirectCommandOutcome("Switched ringer to $mode mode, Sir.", "Ringer Mode", true)
            }
            if (a11yConnected && mode == "silent") {
                val qsSilent = JarvisAccessibilityClient.toggleQuickSettingsTile(
                    context = context,
                    keywords = listOf("do not disturb", "dnd", "silent"),
                    desiredOn = true
                )
                return DirectCommandOutcome(qsSilent.message, "Silent Mode", qsSilent.success)
            }
            return DirectCommandOutcome("Android needs Do Not Disturb access before I can switch to silent mode, Sir.", "Permission Needed", false)
        }

        // Handle explicit sound mute/unmute directly via AudioManager if asked
        if (setting == "sound") {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (audio != null) {
                if (mode == "off") {
                    audio.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0)
                    return DirectCommandOutcome("Muted ringer volume, Sir.", "Sound Off", true)
                } else if (mode == "on") {
                    audio.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_UNMUTE, 0)
                    return DirectCommandOutcome("Restored ringer volume, Sir.", "Sound On", true)
                }
            }
        }

        val desiredOn = when (mode) {
            "on" -> true
            "off" -> false
            else -> null
        }
        val keywords = JarvisSystemAssistant.resolveSettingKeywords(setting)

        // Open the Android quick panel / setting page and flip its live switch via Accessibility
        val panelRes = JarvisSystemAssistant.openSettingPanelForModification(context, setting)
        if (!panelRes.launchedTarget) {
            if (a11yConnected) {
                val qsFallback = JarvisAccessibilityClient.toggleQuickSettingsTile(context, keywords, desiredOn)
                if (qsFallback.success) return DirectCommandOutcome(qsFallback.message, "$labelName Quick Tile", true)
            }
            return DirectCommandOutcome("Couldn't open $labelName settings on this device, Sir.", "Setting Error", false)
        }
        if (!a11yConnected) {
            return DirectCommandOutcome(
                "Opened $labelName settings, Sir — enable Screen Helper if you want me to tap the toggle switch automatically.",
                "$labelName Opened",
                true
            )
        }

        delay(850L)
        var toggleRes = JarvisAccessibilityClient.toggleOnScreenSettingSwitch(context, keywords, desiredOn)
        if (!toggleRes.success) {
            delay(650L)
            toggleRes = JarvisAccessibilityClient.toggleOnScreenSettingSwitch(context, keywords, desiredOn)
        }
        if (!toggleRes.success) {
            toggleRes = JarvisAccessibilityClient.toggleQuickSettingsTile(context, keywords, desiredOn)
        }
        localRepo.logAiActivity("SETTING_CONTROL", "$labelName ($mode): ${toggleRes.message}")
        return if (toggleRes.success) {
            DirectCommandOutcome(toggleRes.message, "$labelName Updated", true)
        } else {
            DirectCommandOutcome(
                "Opened $labelName settings for you, Sir, so you can toggle it directly if Android locked the switch.",
                "$labelName Panel",
                true
            )
        }
    }

    private suspend fun handleDelegateCapability(
        capability: String,
        originalGoal: String,
        currentSettings: JarvisUserSettings
    ): DirectCommandOutcome {
        val capLower = capability.lowercase(Locale.US).trim()

        // 1. System utility capability delegation (alarm, timer, calendar)
        if (capLower in setOf("alarm", "timer", "calendar")) {
            if (!JarvisSystemAssistant.hasInstalledCapabilityHandler(context, capLower)) {
                val query = when (capLower) {
                    "alarm" -> "clock alarm app"
                    "timer" -> "timer clock app"
                    else -> "calendar app"
                }
                return offerAppDownload(query, capLower)
            }
            val openRes = JarvisSystemAssistant.openCapabilityHandler(context, capLower, originalGoal)
            if (!openRes.launchedTarget) {
                return offerAppDownload("$capLower app", capLower)
            }
            localRepo.logAiActivity("CAPABILITY_DELEGATION", "Delegated $capLower -> ${openRes.actionLabel}")
            return DirectCommandOutcome(openRes.replyText, openRes.actionLabel, true)
        }

        // 2. Installed specialized software search (Trading, Marketing, Entertainment, Messaging, Social, Finance)
        val searchQueries = when (capLower) {
            "trading" -> listOf("Trading", "TradingView", "MetaTrader", "MT5", "Binance", "Deriv", "Finance")
            "marketing" -> listOf("Marketing", "Canva", "Meta Business", "Meta Ads", "Instagram", "CapCut")
            "entertainment" -> listOf("Entertainment", "Netflix", "YouTube", "Spotify", "YT Music", "Twitch", "TikTok")
            "messaging" -> listOf("Messaging", "WhatsApp", "Telegram", "Messages", "Snapchat", "Instagram")
            else -> listOf(capability)
        }
        var matchedApp = searchQueries.firstNotNullOfOrNull { q ->
            deviceLearningEngine.findBestInstalledAppByCategoryOrQuery(q)
        }
        if (matchedApp == null && capLower == "entertainment") {
            matchedApp = deviceLearningEngine.findBestInstalledAppByCategoryOrQuery("Social")
        }

        if (matchedApp != null) {
            val openOutcome = JarvisSystemAssistant.execute(
                context,
                ParsedSystemCommand(SystemIntentKind.OPEN_APP, matchedApp.appName)
            )
            if (openOutcome.launchedTarget) {
                deviceLearningEngine.recordAppInteraction(matchedApp.appName)
                val entered = waitForAppForeground(matchedApp.appName, 3000L)
                val genericOpenOnly = Regex(
                    "^(?:please\\s+)?(?:open|launch|start)\\s+.+$",
                    RegexOption.IGNORE_CASE
                ).matches(originalGoal.trim())
                if (entered && !genericOpenOnly && JarvisAccessibilityClient.ensureConnected(context) && originalGoal.split(" ").size >= 5) {
                    delay(450L)
                    val (autoOk, autoOutcome) = runAutonomousUiTask(originalGoal, currentSettings)
                    return DirectCommandOutcome(autoOutcome, matchedApp.appName, autoOk)
                }
                localRepo.logAiActivity("CAPABILITY_DELEGATION", "Opened ${matchedApp.appName} [$capLower]")
                return DirectCommandOutcome(
                    "Opening ${matchedApp.appName} for $capLower, Sir — tell me what you'd like me to tap or look up inside.",
                    matchedApp.appName,
                    true
                )
            }
        }

        // 3. No suitable software installed -> search Play Store and ASK user whether to download!
        val playSearchQuery = when (capLower) {
            "trading" -> "TradingView"
            "marketing" -> "Canva marketing design"
            "entertainment" -> "YouTube"
            else -> "$capLower app"
        }
        return offerAppDownload(playSearchQuery, capLower)
    }

    private suspend fun offerAppDownload(appQuery: String, capabilityLabel: String): DirectCommandOutcome {
        _autonomousStepStatus.value = "Checking Google Play for $appQuery..."
        val discovery = appDiscoveryEngine.discoverApp(appQuery)
        _autonomousStepStatus.value = ""
        pendingInstallSession = PendingInstallSession(
            appQuery = appQuery,
            capabilityLabel = capabilityLabel,
            candidates = discovery.candidates
        )
        val top = discovery.candidates.firstOrNull()
        val label = top?.title ?: appQuery
        _pendingConfirmationSummary.value = "Download $label from Google Play?"
        val msg = if (top != null) {
            "I don't see an installed $capabilityLabel app on your phone, Sir — I found $label on ${top.sourceName}. Would you like me to open it to download?"
        } else {
            "I couldn't find an installed $capabilityLabel app on your phone, Sir. Should I search Google Play for $appQuery so you can download one?"
        }
        return DirectCommandOutcome(msg, "Install Offered", true)
    }

    private fun handlePendingInstallTurn(
        prompt: String,
        session: PendingInstallSession
    ): DirectCommandOutcome? {
        val lower = prompt.lowercase(Locale.US).trim().replace(Regex("[!?.,]+$"), "")
        if (lower in setOf("no", "nope", "cancel", "don't", "do not", "never mind", "nevermind", "later")) {
            pendingInstallSession = null
            _pendingConfirmationSummary.value = null
            return DirectCommandOutcome("Understood, Sir — I won't open Google Play right now.", "Install Declined", true)
        }
        val isYes = lower in setOf(
            "yes", "yeah", "yep", "sure", "ok", "okay", "please", "download", "download it",
            "install", "install it", "go ahead", "open play store", "yes please", "do it"
        ) || lower.startsWith("yes ")
        if (!isYes) {
            pendingInstallSession = null
            _pendingConfirmationSummary.value = null
            return null
        }

        pendingInstallSession = null
        _pendingConfirmationSummary.value = null
        val chosen = session.candidates.firstOrNull()
        val res = if (chosen != null) {
            appDiscoveryEngine.openInstallCandidate(context, chosen)
        } else {
            appDiscoveryEngine.openPlayStoreSearch(context, session.appQuery)
        }
        return DirectCommandOutcome(res.replyText, res.actionLabel, res.launchedTarget)
    }

    private fun shouldLookupOnline(prompt: String): Boolean {
        val lower = prompt.lowercase(Locale.US).trim()
        if (lower.startsWith("hi") || lower.startsWith("hello") || lower == "thanks" || lower == "thank you") {
            return false
        }
        val uiCommandLead = Regex(
            "^(?:please\\s+|can\\s+you\\s+|could\\s+you\\s+)?(?:tap|tapp|tab|top|click|press|scroll|swipe|paste|copy|clear|erase|cut|text|message|dm|reply|open|close|shut|pinch|zoom|long\\s+press|double\\s+tap|triple\\s+tap|lock|unlock|screenshot|screen\\s+shot|capture\\s+screen|turn\\s+on|turn\\s+off|enable|disable|toggle|mute|unmute)\\b"
        )
        if (uiCommandLead.containsMatchIn(lower) &&
            !lower.contains("search online") &&
            !lower.contains("search the web") &&
            !lower.contains("wikipedia") &&
            !lower.contains("wiki") &&
            !lower.contains("google") &&
            !lower.contains("weather") &&
            !lower.contains("news") &&
            !lower.contains("price") &&
            !lower.contains("latest")
        ) {
            return false
        }
        if (lower.contains("screenshot") || lower.contains("quick settings") || lower.contains("how are you") || lower.contains("who are you")) {
            return false
        }
        val isQuestionMarkFact = lower.endsWith("?") &&
            lower.split(Regex("\\s+")).size >= 3 &&
            !lower.contains("play ") &&
            !lower.contains("music") &&
            !lower.contains("song")
        return lower.contains("search") ||
            lower.contains("internet") ||
            lower.contains("online") ||
            lower.contains("web") ||
            lower.contains("google") ||
            lower.contains("wikipedia") ||
            lower.contains("wiki") ||
            lower.contains("pine script") ||
            lower.contains("pinescript") ||
            lower.contains("custom indicator") ||
            lower.contains("thinkorswim") ||
            lower.contains("ibkr") ||
            lower.contains("tws") ||
            lower.contains("order block") ||
            lower.contains("vwap") ||
            lower.contains("bollinger") ||
            lower.contains("ichimoku") ||
            lower.contains("stochastic") ||
            lower.contains("backtest") ||
            lower.contains("latest") ||
            lower.contains("news") ||
            lower.contains("yesterday") ||
            lower.contains("last week") ||
            lower.contains("last month") ||
            lower.contains("happened") ||
            lower.contains("history") ||
            lower.contains("explain") ||
            lower.contains("define") ||
            lower.contains("meaning of") ||
            lower.contains("tell me about") ||
            lower.contains("do you know") ||
            lower.contains("price") ||
            lower.contains("market") ||
            lower.contains("trade") ||
            lower.contains("trading") ||
            lower.contains("best ") ||
            lower.contains("weather") ||
            lower.contains("who ") ||
            lower.contains("what is") ||
            lower.contains("what's") ||
            lower.contains("when ") ||
            lower.contains("where ") ||
            lower.contains("why ") ||
            lower.contains("how to") ||
            lower.contains("how do i") ||
            lower.contains("app for") ||
            lower.contains("website") ||
            lower.contains("link") ||
            isQuestionMarkFact
    }

    private suspend fun executeGuideScreenWithPlaybookFallback(
        prompt: String,
        commandsCount: Int
    ): DirectCommandOutcome? {
        val helperConnected = JarvisAccessibilityClient.ensureConnected(context)
        val screenMapSummary = if (helperConnected) {
            JarvisAccessibilityClient.readScreenSummary(context).orEmpty()
        } else ""
        val playbooks = AppUiFlowGuide.findMatchingPlaybooks(prompt, screenMapSummary)
        if (!helperConnected) {
            if (playbooks.isNotEmpty()) {
                val pb = playbooks.first()
                val guided = AppUiFlowGuide.formatGuidedVoiceSummary(pb.displayName)
                    ?: ("Here's the step-by-step ${pb.displayName} flow, Rocky: " + pb.steps.take(4).joinToString(" "))
                localRepo.logAiActivity("STEP_GUIDE", "Playbook ${pb.id}: guided offline")
                return DirectCommandOutcome(guided, "${pb.displayName} Guide", true)
            }
            return DirectCommandOutcome(
                screenHelperUnavailableMessage("read the screen and guide you step by step (like ID uploads, forms, Thinkorswim, IBKR, or trading screens)"),
                "Screen Helper Needed",
                false
            )
        }
        val guidance = JarvisAccessibilityClient.analyzeCurrentFlowStep(context)
        if (guidance == null) {
            if (playbooks.isNotEmpty()) {
                val pb = playbooks.first()
                val guided = AppUiFlowGuide.formatGuidedVoiceSummary(pb.displayName)
                    ?: ("Here's the step-by-step ${pb.displayName} flow, Rocky: " + pb.steps.take(4).joinToString(" "))
                return DirectCommandOutcome(guided, "${pb.displayName} Guide", true)
            }
            return DirectCommandOutcome(screenHelperUnavailableMessage("read the screen and guide you step by step"), "Screen Helper Needed", false)
        }
        if (guidance.stepKind == "GENERAL_SCREEN" && playbooks.isNotEmpty()) {
            val pb = playbooks.first()
            val guided = AppUiFlowGuide.formatGuidedVoiceSummary(pb.displayName)
                ?: ("Here's the step-by-step ${pb.displayName} flow, Rocky: " + pb.steps.take(4).joinToString(" "))
            localRepo.logAiActivity("STEP_GUIDE", "Playbook ${pb.id}: guided on screen")
            return DirectCommandOutcome(guided, "${pb.displayName} Guide", true)
        }
        if (guidance.stepKind == "GENERAL_SCREEN" && commandsCount == 1 && !prompt.lowercase(Locale.US).contains("next step")) {
            return null
        }
        localRepo.logAiActivity("STEP_GUIDE", "${guidance.stepKind}: guided user on screen")
        return DirectCommandOutcome(guidance.spokenGuidance, "Step Guide", true)
    }

    private suspend fun executePrivateApiAction(
        pluginTargetHint: String,
        payloadPrompt: String
    ): DirectCommandOutcome {
        val repo = pluginRepository ?: return DirectCommandOutcome(
            "Plugin system isn't initialized yet, Sir.",
            "Plugin Unavailable",
            false
        )
        val engine = pluginExecutionEngine ?: return DirectCommandOutcome(
            "Plugin execution engine isn't available yet, Sir.",
            "Plugin Unavailable",
            false
        )
        val allPlugins = repo.allPlugins.value
        val connectedMap = repo.connectedPlugins.value
        val hintLower = pluginTargetHint.lowercase(Locale.US).trim()
        val matched = allPlugins.firstOrNull { p ->
            p.id.equals(hintLower, ignoreCase = true) || p.name.equals(hintLower, ignoreCase = true)
        } ?: allPlugins.firstOrNull { p ->
            hintLower.isNotBlank() && (p.name.lowercase(Locale.US).contains(hintLower) || p.id.lowercase(Locale.US).contains(hintLower))
        } ?: PluginCatalog.detectPluginIntent("$pluginTargetHint $payloadPrompt", allPlugins)
            ?: connectedMap.keys.firstNotNullOfOrNull { id -> allPlugins.firstOrNull { it.id == id && it.isCustom } }
            ?: connectedMap.keys.firstNotNullOfOrNull { id -> repo.findPluginById(id) }

        if (matched == null) {
            _navigationEvents.tryEmit("settings")
            return DirectCommandOutcome(
                "I couldn't find a configured private API endpoint matching \"${pluginTargetHint.ifBlank { "your request" }}\", Sir. Opening Settings so you can add a custom plugin endpoint.",
                "Private API Needed",
                false
            )
        }

        val cfg = repo.getConnection(matched.id)
        val isZeroKeyMode = cfg?.connectionMode == PluginConnectionMode.INSTANT_PUBLIC ||
            cfg?.connectionMode == PluginConnectionMode.APP_BRIDGE
        if (cfg == null || !cfg.enabled || (!isZeroKeyMode && cfg.apiToken.isBlank() && cfg.endpointUrl.isBlank())) {
            pendingPluginConnectSession = matched to System.currentTimeMillis()
            _pendingConfirmationSummary.value = "Connect ${matched.name} plugin?"
            return DirectCommandOutcome(
                "${matched.name} isn't connected yet, Sir. Would you like me to open its 1-tap connect screen now?",
                "${matched.name} Setup Needed",
                false
            )
        }

        val outcome = engine.executePrompt(matched, cfg, payloadPrompt)
        if (outcome.requiresAppBridge) {
            val currentSettings = prefsRepo.settingsFlow.first()
            return executePluginAppBridge(matched, payloadPrompt, currentSettings)
        }
        if (outcome.requiresConfirmation && outcome.pendingDraft != null) {
            pendingPluginActionDraft = outcome.pendingDraft
            _pendingConfirmationSummary.value = outcome.pendingDraft.actionSummary
        }
        localRepo.logAiActivity("PLUGIN_${matched.id.uppercase(Locale.US)}", "${outcome.actionLabel}: ${outcome.replyText.take(120)}")
        return DirectCommandOutcome(outcome.replyText, outcome.actionLabel, outcome.success)
    }

    private suspend fun handleScreenIntel(
        mode: String,
        detail: String,
        currentSettings: JarvisUserSettings
    ): DirectCommandOutcome {
        val a11yConnected = JarvisAccessibilityClient.ensureConnected(context)
        val liveText = if (a11yConnected) {
            JarvisAccessibilityClient.readRichScreenMap(context, maxNodes = 64).takeIf { it.isNotBlank() }
                ?: JarvisAccessibilityClient.readScreenSummary(context)
        } else null
        val osAssist = getRecentOsAssistContext()
        val assistText = osAssist?.let { (url, text) ->
            listOfNotNull(url?.let { "Page URL: $it" }, text).joinToString("\n").takeIf { it.isNotBlank() }
        }
        val screenPayload = liveText ?: assistText
        if (screenPayload.isNullOrBlank()) {
            return DirectCommandOutcome(
                screenHelperUnavailableMessage("read and analyze what's on your screen right now"),
                "Screen Helper Needed",
                false
            )
        }

        val instruction = when (mode.lowercase(Locale.US)) {
            "translate" -> "Translate the key readable content from this screen into ${detail.ifBlank { "English" }}. Keep it crisp and natural for voice."
            "extract" -> "Extract the key structured facts, numbers, dates, phone numbers, prices, or links from this screen concisely."
            "draft_reply" -> "Draft a natural, concise reply to the message or email visible on this screen. Give 1 ready-to-send reply option."
            else -> "Summarize what is on Rocky's screen right now in 2-4 crisp natural sentences."
        }

        val isOnline = OfflineAssistantEngine.isNetworkConnected(context)
        val reply = if (isOnline) {
            val res = withTimeoutOrNull(14_000L) {
                nimClient.chatWithStreaming(
                    userPrompt = "$instruction\n\nScreen content:\n${screenPayload.take(3200)}",
                    modelId = AiModelOption.normalizeModelId(currentSettings.selectedModelId),
                    history = emptyList(),
                    memories = emptyList(),
                    snapshot = NvidiaNimClient.LiveContextSnapshot(
                        primaryActivity = currentSettings.primaryActivity,
                        customNicknames = currentSettings.customNicknames
                    ),
                    maxTokens = 350,
                    compactPrompt = true,
                    fastConversational = true,
                    onPartialToken = {}
                )
            }
            (res as? JarvisAiResult.Success)?.replyText
                ?.let { JarvisSystemAssistant.extractAndStripAiActions(it).first }
                ?.let { VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(it) }
                ?.takeIf { it.isNotBlank() }
        } else null

        val finalReply = reply ?: "On your screen right now, Rocky: ${screenPayload.take(320)}"
        val label = when (mode.lowercase(Locale.US)) {
            "translate" -> "Screen Translate"
            "extract" -> "Screen Extract"
            "draft_reply" -> "Draft Reply"
            else -> "Screen Summary"
        }
        localRepo.logAiActivity("SCREEN_INTEL", "$label: ${finalReply.take(100)}")
        return DirectCommandOutcome(finalReply, label, true)
    }

    private suspend fun readClipboardTextSafe(): String? = withContext(Dispatchers.Main.immediate) {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runCatching null
            val clip = cm.primaryClip ?: return@runCatching null
            if (clip.itemCount <= 0) return@runCatching null
            clip.getItemAt(0).coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private suspend fun handleClipboardAction(
        mode: String,
        detail: String,
        currentSettings: JarvisUserSettings
    ): DirectCommandOutcome {
        val clipText = readClipboardTextSafe()
            ?: return DirectCommandOutcome(
                "Your clipboard is empty right now, Rocky.",
                "Clipboard Empty",
                false
            )
        return when (mode.lowercase(Locale.US)) {
            "open_url" -> {
                val urlMatch = Regex("https?://\\S+|\\b[a-z0-9-]+\\.[a-z]{2,}(?:/\\S*)?", RegexOption.IGNORE_CASE)
                    .find(clipText)?.value
                val resolved = urlMatch?.let { JarvisSystemAssistant.extractDirectUrlOrDomain(it) }
                if (resolved != null) {
                    val openRes = JarvisSystemAssistant.openWebsiteInChrome(context, resolved)
                    DirectCommandOutcome(openRes.replyText, openRes.actionLabel, openRes.launchedTarget)
                } else {
                    DirectCommandOutcome(
                        "I checked your clipboard, Rocky, but didn't spot a web link in it: \"${clipText.take(120)}\"",
                        "Clipboard Check",
                        false
                    )
                }
            }
            "save" -> {
                localRepo.saveMemory("note", clipText.take(500))
                localRepo.logAiActivity("CLIPBOARD_SAVE", "Saved clipboard snippet to memory")
                DirectCommandOutcome(
                    "Saved your clipboard item to long-term memory, Rocky.",
                    "Clipboard Saved",
                    true
                )
            }
            "summarize", "translate" -> {
                val taskPrompt = if (mode.equals("translate", ignoreCase = true)) {
                    "Translate this clipboard text cleanly into ${detail.ifBlank { "English" }}:\n$clipText"
                } else {
                    "Summarize this clipboard text in 2 concise sentences:\n$clipText"
                }
                val isOnline = OfflineAssistantEngine.isNetworkConnected(context)
                val aiReply = if (isOnline) {
                    val res = withTimeoutOrNull(12_000L) {
                        nimClient.chatWithStreaming(
                            userPrompt = taskPrompt,
                            modelId = AiModelOption.normalizeModelId(currentSettings.selectedModelId),
                            history = emptyList(),
                            memories = emptyList(),
                            snapshot = NvidiaNimClient.LiveContextSnapshot(
                                primaryActivity = currentSettings.primaryActivity,
                                customNicknames = currentSettings.customNicknames
                            ),
                            maxTokens = 320,
                            compactPrompt = true,
                            fastConversational = true,
                            onPartialToken = {}
                        )
                    }
                    (res as? JarvisAiResult.Success)?.replyText
                        ?.let { VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(it) }
                        ?.takeIf { it.isNotBlank() }
                } else null
                DirectCommandOutcome(
                    aiReply ?: "Clipboard content: ${clipText.take(320)}",
                    if (mode.equals("translate", ignoreCase = true)) "Clipboard Translate" else "Clipboard Summary",
                    true
                )
            }
            else -> DirectCommandOutcome(
                "On your clipboard right now, Rocky: ${clipText.take(360)}",
                "Clipboard Read",
                true
            )
        }
    }

    private fun handleSaveMacro(trigger: String, steps: String): DirectCommandOutcome {
        val cleanTrigger = trigger.trim()
        val cleanSteps = steps.trim()
        if (cleanTrigger.length < 2 || cleanSteps.isBlank()) {
            return DirectCommandOutcome(
                "Tell me both the trigger phrase and what steps to run, Rocky — for example: \"Save routine Work Mode to turn off Bluetooth and open Gmail.\"",
                "Routine Format",
                false
            )
        }
        val entry = credentialStore.saveVoiceMacro(cleanTrigger, cleanSteps)
        localRepo.logAiActivitySyncSafe("MACRO_SAVED", "\"${entry.triggerPhrase}\" -> ${entry.stepsPrompt}")
        return DirectCommandOutcome(
            "Saved your routine \"${entry.triggerPhrase}\", Rocky. Just say \"${entry.triggerPhrase}\" anytime and I'll run: ${entry.stepsPrompt}.",
            "Routine Saved",
            true
        )
    }

    private suspend fun handleRunMacro(
        trigger: String,
        currentSettings: JarvisUserSettings,
        fromVoice: Boolean
    ): DirectCommandOutcome {
        val macro = credentialStore.findMatchingVoiceMacro(trigger)
            ?: return DirectCommandOutcome(
                "I couldn't find a saved routine called \"$trigger\", Rocky.",
                "Routine Not Found",
                false
            )
        return executeVoiceMacro(macro, currentSettings, fromVoice)
    }

    private suspend fun executeVoiceMacro(
        macro: SecureCredentialStore.VoiceMacroEntry,
        currentSettings: JarvisUserSettings,
        fromVoice: Boolean
    ): DirectCommandOutcome {
        if (executingMacroDepth >= 2) {
            return DirectCommandOutcome(
                "Stopped routine recursion for \"${macro.triggerPhrase}\", Rocky.",
                "Routine Guard",
                false
            )
        }
        executingMacroDepth++
        return try {
            _aiHudHeadline.value = "Routine: ${macro.triggerPhrase}"
            localRepo.logAiActivity("MACRO_RUN", "Running routine \"${macro.triggerPhrase}\": ${macro.stepsPrompt}")
            val outcome = tryHandleDirectCommand(macro.stepsPrompt, currentSettings, fromVoice)
            if (outcome != null) {
                outcome.copy(
                    reply = "Ran routine \"${macro.triggerPhrase}\", Rocky — ${outcome.reply}",
                    label = "Routine: ${macro.triggerPhrase}"
                )
            } else if (JarvisAccessibilityClient.ensureConnected(context)) {
                val (ok, autoMsg) = runAutonomousUiTask(macro.stepsPrompt, currentSettings)
                DirectCommandOutcome(autoMsg, "Routine: ${macro.triggerPhrase}", ok)
            } else {
                DirectCommandOutcome(
                    "Triggered routine \"${macro.triggerPhrase}\" (${macro.stepsPrompt}), Rocky.",
                    "Routine: ${macro.triggerPhrase}",
                    true
                )
            }
        } finally {
            executingMacroDepth = (executingMacroDepth - 1).coerceAtLeast(0)
        }
    }

    private fun handleListMacros(): DirectCommandOutcome {
        val macros = credentialStore.getVoiceMacros()
        if (macros.isEmpty()) {
            return DirectCommandOutcome(
                "You haven't saved any voice routines yet, Rocky. Say \"Save routine Morning Mode to read my notifications and open Chrome\" to create one.",
                "No Routines",
                true
            )
        }
        val summary = macros.take(6).joinToString("; ") { "\"${it.triggerPhrase}\" → ${it.stepsPrompt}" }
        return DirectCommandOutcome(
            "You have ${macros.size} saved routine${if (macros.size == 1) "" else "s"}, Rocky: $summary.",
            "Saved Routines",
            true
        )
    }

    private fun consolidateMemoryAndRollingSummaryAsync(
        prompt: String,
        replyText: String,
        memoryEnabled: Boolean,
        explicitFacts: List<ExtractedMemoryFact>
    ) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (memoryEnabled) {
                    val heuristicFacts = if (prompt.isNotBlank()) {
                        MemoryConsolidator.extractDurableFacts(prompt, replyText)
                    } else emptyList()
                    (explicitFacts + heuristicFacts)
                        .distinctBy { it.summary.lowercase(Locale.US) }
                        .forEach { fact ->
                            localRepo.upsertMemoryFact(fact.category, fact.summary)
                        }
                }
                val allMsgs = localRepo.getAllMessagesSnapshot()
                if (allMsgs.size > 12) {
                    val existing = localRepo.getLatestConversationSummary()?.summary.orEmpty()
                    val updated = MemoryConsolidator.buildRollingSummary(allMsgs, existing, liveWindowSize = 12)
                    if (updated != null && updated.summary.isNotBlank() && updated.summary != existing) {
                        localRepo.saveConversationSummary(
                            summary = updated.summary,
                            messageCountCovered = updated.messageCountCovered,
                            lastMessageTimestampMs = updated.lastMessageTimestampMs
                        )
                        _rollingSummary.value = updated.summary
                    }
                }
            }
        }
    }

    private fun buildStepExecutionFeedbackTrace(
        userPrompt: String,
        records: List<StepExecutionRecord>
    ): String = buildString {
        appendLine("User requested: $userPrompt")
        records.forEach { rec ->
            val status = if (rec.success) "SUCCEEDED" else "FAILED"
            val fg = rec.foregroundPackage.takeIf { it.isNotBlank() }?.let { " | foreground=$it" }.orEmpty()
            appendLine("Step ${rec.stepNumber} [${rec.actionName} target=${rec.target}] -> $status: ${rec.detail.take(700)}$fg")
        }
    }.trim()

    private fun buildDeterministicMultiStepSummary(records: List<StepExecutionRecord>): String {
        val succeeded = records.filter { it.success }
        val failed = records.filter { !it.success }
        return if (failed.isEmpty()) {
            val doneSteps = succeeded.joinToString(", ") { "${it.actionName} (${it.target})" }
            "Done, Sir — finished all ${records.size} steps: $doneSteps."
        } else {
            val okPart = succeeded.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.actionName } ?: "none"
            val failFirst = failed.first()
            "Completed $okPart, Sir, but stopped at ${failFirst.actionName}: ${failFirst.detail}"
        }
    }

    private suspend fun synthesizeActionFeedbackReply(
        userPrompt: String,
        records: List<StepExecutionRecord>,
        baseSnapshot: NvidiaNimClient.LiveContextSnapshot,
        modelId: String
    ): String? {
        val trace = buildStepExecutionFeedbackTrace(userPrompt, records)
        val feedbackSnapshot = baseSnapshot.copy(executionFeedbackContext = trace)
        val resolvedModel = AiModelOption.normalizeModelId(modelId)
        val synthesisPrompt = "Give Rocky one short, natural spoken update reporting what just happened in those executed steps. Be truthful about any failure."
        val res = withTimeoutOrNull(2_400L) {
            nimClient.chatWithStreaming(
                userPrompt = synthesisPrompt,
                modelId = resolvedModel,
                history = emptyList(),
                memories = emptyList(),
                snapshot = feedbackSnapshot,
                maxTokens = 200,
                compactPrompt = true,
                fastConversational = true,
                onPartialToken = {}
            )
        }
        val raw = (res as? JarvisAiResult.Success)?.replyText ?: return null
        val (stripped, _) = JarvisSystemAssistant.extractHudTitleAndClean(raw)
        val (noTags, _) = JarvisSystemAssistant.extractAndStripAiActions(stripped)
        return VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(noTags).takeIf { it.isNotBlank() }
    }

    private fun startScheduledAutomationWatcher() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                localRepo.getActiveScheduledAutomations().forEach { task ->
                    ScheduledAutomationEngine.scheduleAlarm(context, task)
                }
            }
            while (true) {
                delay(15_000L)
                runCatching {
                    val now = System.currentTimeMillis()
                    val active = localRepo.getActiveScheduledAutomations()
                    active.filter { it.triggerAtMs <= now }.forEach { dueTask ->
                        executeScheduledAutomationById(dueTask.id)
                    }
                }
            }
        }
    }

    suspend fun scheduleManualAutomation(
        title: String,
        commandPrompt: String,
        triggerAtMs: Long,
        repeatDaily: Boolean,
        source: String = "AI"
    ): ScheduledAutomationEntity {
        val entity = ScheduledAutomationEntity(
            title = title,
            commandPrompt = commandPrompt,
            triggerAtMs = triggerAtMs,
            repeatDaily = repeatDaily,
            isEnabled = true,
            source = source
        )
        val newId = localRepo.upsertScheduledAutomation(entity)
        val saved = entity.copy(id = newId)
        ScheduledAutomationEngine.scheduleAlarm(context, saved)
        localRepo.logAiActivity(
            "AUTOMATION_QUEUED",
            "${saved.title} for ${ScheduledAutomationEngine.formatScheduleTime(saved.triggerAtMs)}${if (repeatDaily) " (daily)" else ""}"
        )
        return saved
    }

    fun toggleScheduledAutomation(id: Long, enabled: Boolean) {
        scope.launch(Dispatchers.IO) {
            localRepo.setScheduledAutomationEnabled(id, enabled)
            val task = localRepo.getScheduledAutomationById(id) ?: return@launch
            if (enabled) {
                val now = System.currentTimeMillis()
                val adjustedTrigger = if (task.triggerAtMs <= now) now + 24 * 3_600_000L else task.triggerAtMs
                val updated = task.copy(triggerAtMs = adjustedTrigger, isEnabled = true)
                localRepo.upsertScheduledAutomation(updated)
                ScheduledAutomationEngine.scheduleAlarm(context, updated)
            } else {
                ScheduledAutomationEngine.cancelAlarm(context, id)
            }
        }
    }

    fun deleteScheduledAutomation(id: Long) {
        scope.launch(Dispatchers.IO) {
            ScheduledAutomationEngine.cancelAlarm(context, id)
            localRepo.deleteScheduledAutomation(id)
        }
    }

    suspend fun executeScheduledAutomationById(taskId: Long) {
        val task = localRepo.getScheduledAutomationById(taskId) ?: return
        if (!task.isEnabled) return
        val now = System.currentTimeMillis()
        val nextTriggerMs = if (task.repeatDaily) {
            var candidate = task.triggerAtMs + 24 * 3_600_000L
            while (candidate <= now + 60_000L) {
                candidate += 24 * 3_600_000L
            }
            candidate
        } else {
            task.triggerAtMs
        }
        val stayEnabled = task.repeatDaily
        localRepo.recordScheduledAutomationRun(
            id = task.id,
            nextTriggerMs = nextTriggerMs,
            enabled = stayEnabled,
            runAtMs = now,
            outcome = "Triggered"
        )
        if (stayEnabled) {
            ScheduledAutomationEngine.scheduleAlarm(context, task.copy(triggerAtMs = nextTriggerMs, isEnabled = true))
        } else {
            ScheduledAutomationEngine.cancelAlarm(context, task.id)
        }

        localRepo.logAiActivity("AUTOMATION_RUN", "Running scheduled task: ${task.title}")
        runCatching { JarvisAccessibilityClient.wakeScreenBriefly(context, 25_000L) }
        val launchedJob = withContext(Dispatchers.Main) {
            _aiHudHeadline.value = task.title
            submitQuery(task.commandPrompt, fromVoice = false)
            activeCommandJob
        }
        launchedJob?.join()
    }

    fun triggerOrScheduleSuggestion(suggestion: FuturisticMissionSuggestion) {
        if (!suggestion.isScheduleAction) {
            _aiHudHeadline.value = suggestion.label
            submitQuery(suggestion.commandPrompt, fromVoice = false)
            return
        }
        scope.launch {
            val now = System.currentTimeMillis()
            val cal = Calendar.getInstance().apply {
                timeInMillis = now
                set(Calendar.HOUR_OF_DAY, suggestion.suggestedHour24)
                set(Calendar.MINUTE, suggestion.suggestedMinute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= now) add(Calendar.DAY_OF_YEAR, 1)
            }
            val saved = scheduleManualAutomation(
                title = suggestion.label,
                commandPrompt = suggestion.commandPrompt,
                triggerAtMs = cal.timeInMillis,
                repeatDaily = suggestion.repeatDaily,
                source = "AI"
            )
            _aiHudHeadline.value = "Queued: ${saved.title}"
            val settings = prefsRepo.settingsFlow.first()
            finishDirectReply(
                "Scheduled \"${saved.title}\" for ${ScheduledAutomationEngine.formatScheduleTime(saved.triggerAtMs)}, Sir.",
                "Automation Queued",
                settings,
                fromVoice = false,
                followUpListen = false
            )
        }
    }

    private suspend fun handleScheduleTask(cmd: ParsedSystemCommand): DirectCommandOutcome {
        val parts = cmd.primaryArg.split("|", limit = 3)
        val triggerAtMs = parts.getOrNull(0)?.toLongOrNull() ?: (System.currentTimeMillis() + 10 * 60_000L)
        val repeatDaily = parts.getOrNull(1)?.equals("true", ignoreCase = true) == true
        val title = parts.getOrNull(2).orEmpty().ifBlank { "Timed Task" }
        val commandPrompt = cmd.secondaryArg.ifBlank { title }

        val saved = scheduleManualAutomation(
            title = title,
            commandPrompt = commandPrompt,
            triggerAtMs = triggerAtMs,
            repeatDaily = repeatDaily,
            source = "USER"
        )
        _aiHudHeadline.value = "Scheduled: ${saved.title}"
        val timeText = ScheduledAutomationEngine.formatScheduleTime(saved.triggerAtMs)
        val countdown = ScheduledAutomationEngine.formatCountdown(saved.triggerAtMs)
        val repeatTag = if (saved.repeatDaily) " every day" else ""
        return DirectCommandOutcome(
            "Done, Sir — scheduled \"${saved.title}\" for $timeText$repeatTag ($countdown).",
            "Task Scheduled",
            true
        )
    }

    private suspend fun handleListAutomations(): DirectCommandOutcome {
        val active = localRepo.getActiveScheduledAutomations()
        if (active.isEmpty()) {
            _aiHudHeadline.value = "No Queued Automations"
            return DirectCommandOutcome(
                "You don't have any scheduled automations right now, Sir. Tell me a time and task—for example, \"At 7:30 AM give me my daily briefing\"—and I'll queue it.",
                "Automations Empty",
                true
            )
        }
        val summary = active.take(5).joinToString("; ") { task ->
            val time = ScheduledAutomationEngine.formatScheduleTime(task.triggerAtMs)
            val countdown = ScheduledAutomationEngine.formatCountdown(task.triggerAtMs)
            val daily = if (task.repeatDaily) " (daily)" else ""
            "${task.title} at $time$daily ($countdown)"
        }
        _aiHudHeadline.value = "${active.size} Automation${if (active.size == 1) "" else "s"} Active"
        return DirectCommandOutcome(
            "You have ${active.size} active automation${if (active.size == 1) "" else "s"}, Sir: $summary.",
            "Automations",
            true
        )
    }

    private suspend fun handleCancelAutomation(query: String): DirectCommandOutcome {
        val active = localRepo.getActiveScheduledAutomations()
        if (active.isEmpty()) {
            return DirectCommandOutcome("There are no active scheduled automations to cancel, Sir.", "No Automations", false)
        }
        val q = query.trim().lowercase(Locale.US)
        if (q == "all" || q == "everything") {
            active.forEach {
                ScheduledAutomationEngine.cancelAlarm(context, it.id)
                localRepo.deleteScheduledAutomation(it.id)
            }
            _aiHudHeadline.value = "Cleared Automations"
            return DirectCommandOutcome("Cleared all ${active.size} scheduled automations, Sir.", "Automations Cleared", true)
        }
        val target = if (q.isBlank()) {
            active.first()
        } else {
            active.firstOrNull {
                it.title.lowercase(Locale.US).contains(q) ||
                    it.commandPrompt.lowercase(Locale.US).contains(q) ||
                    ScheduledAutomationEngine.formatScheduleTime(it.triggerAtMs).lowercase(Locale.US).contains(q)
            }
        }
        if (target == null) {
            return DirectCommandOutcome("I couldn't find a scheduled automation matching \"$query\", Sir.", "Not Found", false)
        }
        ScheduledAutomationEngine.cancelAlarm(context, target.id)
        localRepo.deleteScheduledAutomation(target.id)
        _aiHudHeadline.value = "Cancelled ${target.title}"
        return DirectCommandOutcome("Cancelled your scheduled automation \"${target.title}\", Sir.", "Automation Cancelled", true)
    }

    private fun categorizeSearchEffect(prompt: String): SearchEffectCategory {
        val lower = prompt.lowercase(Locale.US)
        return when {
            lower.contains("wikipedia") || lower.contains("wiki") -> SearchEffectCategory.WIKIPEDIA
            lower.contains("news") || lower.contains("headline") || lower.contains("yesterday") || lower.contains("happened") -> SearchEffectCategory.NEWS
            lower.contains("google") -> SearchEffectCategory.GOOGLE
            lower.startsWith("who ") || lower.startsWith("what ") || lower.startsWith("why ") ||
                lower.startsWith("explain") || lower.contains("do you know") -> SearchEffectCategory.UNKNOWN_KNOWLEDGE
            else -> SearchEffectCategory.GENERAL_WEB
        }
    }

    private fun launchPreSearchEffect(
        settings: JarvisUserSettings,
        category: SearchEffectCategory,
        platformLabel: String = "",
        seedHint: String = ""
    ): Pair<String, Job?> {
        val phrase = SearchFeedbackCatalog.nextPhrase(category, platformLabel, seedHint)
        updateTaskProgress(TaskStage.PLANNING, "Searching", phrase)
        _autonomousStepStatus.value = phrase
        val job = if (settings.voiceOutputEnabled && !voiceEngine.isMuted.value) {
            scope.launch {
                voiceEngine.speakPreSearchCueAndAwait(phrase, maxWaitMs = 3_000L)
            }
        } else null
        return phrase to job
    }

    private fun isUncertainOrMissingKnowledgeReply(reply: String): Boolean {
        val lower = reply.lowercase(Locale.US)
        return lower.contains("i don't have access to real-time") ||
            lower.contains("i cannot browse") ||
            lower.contains("i do not have access to live") ||
            lower.contains("knowledge cutoff") ||
            lower.contains("as an ai, i don't") ||
            lower.contains("i'm not sure about") ||
            lower.contains("i couldn't verify") ||
            lower.contains("cannot verify current")
    }

    private suspend fun executeMusicRequestFlow(
        songQuery: String,
        explicitAppHint: String,
        currentSettings: JarvisUserSettings
    ): DirectCommandOutcome {
        val cleanSong = songQuery.trim()
        val (localApps, onlineApps) = MusicAssistantEngine.discoverInstalledMusicSources(context)

        // 1. Explicit app requested on this turn (e.g. "on Spotify", "on YouTube Music", "on local music")
        if (explicitAppHint.isNotBlank()) {
            val matched = MusicAssistantEngine.resolveChoiceFromReply(
                explicitAppHint.lowercase(Locale.US),
                localApps,
                onlineApps
            )
            if (matched != null) {
                return launchTrackInChoiceAndSave(matched, cleanSong, savePreference = currentSettings.preferredMusicAppPackage.isBlank())
            }
        }

        // 2. First time playing music -> ask where user wants to listen (local offline apps vs online apps)
        if (currentSettings.preferredMusicAppPackage.isBlank()) {
            pendingMusicSession = PendingMusicSourceSession(
                songQuery = cleanSong,
                isRecommendation = false,
                localApps = localApps,
                onlineApps = onlineApps
            )
            _pendingConfirmationSummary.value = "Choose local offline or online app for \"$cleanSong\""
            val promptText = buildFirstTimeMusicSourceQuestion(
                songLabel = "\"$cleanSong\"",
                intro = "",
                localApps = localApps,
                onlineApps = onlineApps
            )
            return DirectCommandOutcome(promptText, "Music Source Setup", true)
        }

        // 3. Saved preference exists -> use it directly
        val savedChoice = (localApps + onlineApps).firstOrNull {
            it.packageName == currentSettings.preferredMusicAppPackage
        } ?: MusicAppChoice(
            label = currentSettings.preferredMusicAppLabel,
            packageName = currentSettings.preferredMusicAppPackage,
            isOfflineLocal = currentSettings.preferredMusicSourceType == MusicAssistantEngine.SOURCE_TYPE_LOCAL
        )
        return launchTrackInChoiceAndSave(savedChoice, cleanSong, savePreference = false)
    }

    private suspend fun executeMusicRecommendationFlow(
        moodOrHint: String,
        explicitAppHint: String,
        currentSettings: JarvisUserSettings
    ): DirectCommandOutcome {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val excludeSet = recentRecommendedTracks.toSet()
        val track = MusicAssistantEngine.recommendSong(moodOrHint, hourOfDay = hour, excludeSongs = excludeSet)
        recentRecommendedTracks.add(track.title.lowercase(Locale.US))
        if (recentRecommendedTracks.size > 10) {
            recentRecommendedTracks.removeAt(0)
        }

        val (localApps, onlineApps) = MusicAssistantEngine.discoverInstalledMusicSources(context)
        val intro = "I recommend ${track.spokenLabel}, Sir — ${track.reason}"

        if (explicitAppHint.isNotBlank()) {
            val matched = MusicAssistantEngine.resolveChoiceFromReply(
                explicitAppHint.lowercase(Locale.US),
                localApps,
                onlineApps
            )
            if (matched != null) {
                val played = launchTrackInChoiceAndSave(
                    matched,
                    track.displayQuery,
                    savePreference = currentSettings.preferredMusicAppPackage.isBlank()
                )
                return played.copy(reply = "$intro ${played.reply}")
            }
        }

        if (currentSettings.preferredMusicAppPackage.isBlank()) {
            pendingMusicSession = PendingMusicSourceSession(
                songQuery = track.displayQuery,
                isRecommendation = true,
                recommendationIntro = intro,
                localApps = localApps,
                onlineApps = onlineApps
            )
            _pendingConfirmationSummary.value = "Choose local or online player for ${track.title}"
            val question = buildFirstTimeMusicSourceQuestion(
                songLabel = track.spokenLabel,
                intro = "$intro ",
                localApps = localApps,
                onlineApps = onlineApps
            )
            return DirectCommandOutcome(question, "Song Recommended", true)
        }

        val savedChoice = (localApps + onlineApps).firstOrNull {
            it.packageName == currentSettings.preferredMusicAppPackage
        } ?: MusicAppChoice(
            label = currentSettings.preferredMusicAppLabel,
            packageName = currentSettings.preferredMusicAppPackage,
            isOfflineLocal = currentSettings.preferredMusicSourceType == MusicAssistantEngine.SOURCE_TYPE_LOCAL
        )
        val played = launchTrackInChoiceAndSave(savedChoice, track.displayQuery, savePreference = false)
        return played.copy(reply = "$intro ${played.reply}")
    }

    private suspend fun executeChangeMusicSourceFlow(requestedTarget: String): DirectCommandOutcome {
        val (localApps, onlineApps) = MusicAssistantEngine.discoverInstalledMusicSources(context)
        val cleanTarget = requestedTarget.trim()
        if (cleanTarget.isNotBlank()) {
            val matched = MusicAssistantEngine.resolveChoiceFromReply(
                cleanTarget.lowercase(Locale.US),
                localApps,
                onlineApps
            )
            if (matched != null) {
                val srcType = if (matched.isOfflineLocal) {
                    MusicAssistantEngine.SOURCE_TYPE_LOCAL
                } else {
                    MusicAssistantEngine.SOURCE_TYPE_ONLINE
                }
                prefsRepo.setPreferredMusicSource(srcType, matched.packageName, matched.label)
                localRepo.logAiActivity("MUSIC_SOURCE", "Saved default music app: ${matched.label} ($srcType)")
                return DirectCommandOutcome(
                    "Got it, Sir — I've switched your default music player to ${matched.label}. Tell me what song to play whenever you're ready.",
                    "Music Source Saved",
                    true
                )
            }
        }

        prefsRepo.clearPreferredMusicSource()
        val sampleTrack = MusicAssistantEngine.recommendSong("", Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
        pendingMusicSession = PendingMusicSourceSession(
            songQuery = sampleTrack.displayQuery,
            isRecommendation = true,
            recommendationIntro = "Let's pick your preferred music source, Sir.",
            localApps = localApps,
            onlineApps = onlineApps
        )
        _pendingConfirmationSummary.value = "Select local offline or online music source"
        val prompt = buildFirstTimeMusicSourceQuestion(
            songLabel = "your music",
            intro = "",
            localApps = localApps,
            onlineApps = onlineApps
        )
        return DirectCommandOutcome(prompt, "Music Source Reset", true)
    }

    private suspend fun handlePendingMusicSourceTurn(
        prompt: String,
        session: PendingMusicSourceSession,
        currentSettings: JarvisUserSettings
    ): DirectCommandOutcome? {
        val lower = prompt.lowercase(Locale.US).replace(Regex("[!?.,]+$"), "").trim()
        if (lower in setOf("no", "nope", "cancel", "never mind", "nevermind", "stop", "skip")) {
            pendingMusicSession = null
            _pendingConfirmationSummary.value = null
            return DirectCommandOutcome("No problem, Sir — cancelled music playback.", "Music Cancelled", true)
        }

        val resolved = MusicAssistantEngine.resolveChoiceFromReply(
            lower,
            session.localApps,
            session.onlineApps
        )
        if (resolved == null) {
            if ((lower.contains("local") || lower.contains("offline")) && session.localApps.isEmpty()) {
                val onlineNames = session.onlineApps.take(3).joinToString(", ") { it.label }
                return DirectCommandOutcome(
                    "I didn't find a standalone offline music player installed on your device right now, Sir — should I use an online platform instead ($onlineNames), or open Google Play to install a local player?",
                    "No Local Player Found",
                    true
                )
            }
            return null
        }

        pendingMusicSession = null
        _pendingConfirmationSummary.value = null
        val played = launchTrackInChoiceAndSave(resolved, session.songQuery, savePreference = true)
        return if (session.isRecommendation && session.recommendationIntro.isNotBlank() && !played.reply.contains(session.songQuery, ignoreCase = true)) {
            played.copy(reply = "${session.recommendationIntro} ${played.reply}")
        } else {
            played
        }
    }

    private fun buildFirstTimeMusicSourceQuestion(
        songLabel: String,
        intro: String,
        localApps: List<MusicAppChoice>,
        onlineApps: List<MusicAppChoice>
    ): String {
        val localText = if (localApps.isNotEmpty()) {
            "local offline apps (${localApps.take(3).joinToString(", ") { it.label }})"
        } else {
            "a local offline player"
        }
        val onlineText = "online platforms (${onlineApps.take(3).joinToString(", ") { it.label }})"
        return "${intro}Since this is the first time playing $songLabel, Sir, where would you like to listen — from $localText or from $onlineText? (You can say local, online, or name the exact app, and I'll remember your choice.)"
    }

    private suspend fun launchTrackInChoiceAndSave(
        choice: MusicAppChoice,
        songQuery: String,
        savePreference: Boolean
    ): DirectCommandOutcome {
        if (savePreference) {
            val srcType = if (choice.isOfflineLocal) {
                MusicAssistantEngine.SOURCE_TYPE_LOCAL
            } else {
                MusicAssistantEngine.SOURCE_TYPE_ONLINE
            }
            prefsRepo.setPreferredMusicSource(srcType, choice.packageName, choice.label)
            localRepo.logAiActivity("MUSIC_SOURCE", "Remembered default music player: ${choice.label}")
        }

        val (exec, needsA11yFallback) = MusicAssistantEngine.launchTrackInChoice(context, choice, songQuery)
        if (!exec.launchedTarget) {
            return DirectCommandOutcome(exec.replyText, exec.actionLabel, false)
        }

        if (needsA11yFallback && JarvisAccessibilityClient.ensureConnected(context) && !choice.isBrowserFallback) {
            waitForAppForeground(choice.packageName, 3_200L)
            delay(500L)
            val searched = JarvisAccessibilityClient.findAndTapSearchAndType(context, songQuery)
            if (searched.success) {
                delay(900L)
                val titleToken = songQuery.split(" ").take(3).joinToString(" ")
                val tapped = JarvisAccessibilityClient.clickNodeByTextSmart(context, titleToken, allowAutoScroll = false)
                if (tapped.success) {
                    val modeText = if (choice.isOfflineLocal) "local offline track" else choice.label
                    return DirectCommandOutcome(
                        "Found and playing \"$songQuery\" on $modeText, Sir.",
                        choice.label,
                        true
                    )
                }
            }
        }
        return DirectCommandOutcome(exec.replyText, exec.actionLabel, true)
    }

    private fun handleVisionScan(queryHint: String): DirectCommandOutcome {
        _navigationEvents.tryEmit("vision")
        _aiHudHeadline.value = "ZYRAX Vision Eyes"
        localRepo.logAiActivitySyncSafe("VISION_SCAN", "Opened Live AR Vision Scanner ($queryHint)")
        return DirectCommandOutcome(
            "Opening ZYRAX Vision Eyes now, Rocky. Point your camera at anything and tap Scan or ask me by voice.",
            "ZYRAX Vision Eyes",
            true
        )
    }

    private suspend fun handleFlashlightControl(mode: String): DirectCommandOutcome {
        val (ok, msg) = NextGenCapabilitiesEngine.controlFlashlight(context, mode, torchEnabledState)
        if (ok) {
            torchEnabledState = when (mode.lowercase(Locale.US)) {
                "on", "enable", "start" -> true
                "off", "disable", "stop", "sos" -> false
                else -> !torchEnabledState
            }
            _torchEnabled.value = torchEnabledState
            localRepo.logAiActivity("FLASHLIGHT", msg)
        }
        return DirectCommandOutcome(msg, "Torch Control", ok)
    }

    fun toggleFlashlightDirect(mode: String = "toggle") {
        scope.launch {
            handleFlashlightControl(mode)
        }
    }

    private suspend fun handleCognitiveModeSwitch(modeId: String): DirectCommandOutcome {
        val mode = ZyraxCognitiveMode.fromId(modeId)
        prefsRepo.setCognitiveModeId(mode.id)
        _aiHudHeadline.value = "Mode: ${mode.label}"
        localRepo.logAiActivity("COGNITIVE_MODE", "Switched to ${mode.label}")
        return DirectCommandOutcome(
            "Switched to ${mode.label} mode, Rocky — ${mode.description}",
            mode.label,
            true
        )
    }

    private suspend fun handleSystemDiagnostics(): DirectCommandOutcome {
        val telemetry = NextGenCapabilitiesEngine.sampleHardwareTelemetry(context)
        _hardwareTelemetry.value = telemetry
        val offlineState = offlineModelManager?.state?.value
        val footprintStr = offlineState?.let { OfflineModelManager.formatMb(it.totalFootprintBytes) } ?: "24 MB"
        val modelListStr = offlineState?.let { st ->
            buildList {
                if (st.lfmModel.stage == ModelInstallStage.INSTALLED) add("LFM2.5 1.2B")
                if (st.voskSttModel.stage == ModelInstallStage.INSTALLED) add("Vosk STT")
                st.extraPacks.forEach { (id, item) ->
                    if (item.stage == ModelInstallStage.INSTALLED) {
                        add(OfflineModelManager.EXTRA_GGUF_PACKS.firstOrNull { it.id == id }?.displayName ?: id)
                    }
                }
            }.joinToString(", ").ifBlank { "none installed yet" }
        } ?: "cloud-first"
        localRepo.logAiActivity("DIAGNOSTICS", "Telemetry: ${telemetry.toCompactPromptLine()} | Neural footprint: $footprintStr")
        return DirectCommandOutcome(
            "Full system diagnostics ready, Rocky: ${telemetry.toCompactPromptLine()}. ZYRAX total neural footprint on device is $footprintStr ($modelListStr).",
            "System Diagnostics",
            true
        )
    }

    fun refreshHardwareTelemetry() {
        scope.launch {
            _hardwareTelemetry.value = NextGenCapabilitiesEngine.sampleHardwareTelemetry(context)
        }
    }

    fun analyzeCameraVisionCapture(bitmap: Bitmap, prompt: String) {
        scope.launch {
            val cleanPrompt = prompt.trim().ifBlank { "Identify what you see in front of me, read any text, and summarize concisely." }
            _isAnalyzingVision.value = true
            _visionAnalysisResult.value = "Analyzing visual frame with NVIDIA Vision AI..."
            _aiHudHeadline.value = "Analyzing Frame..."
            updateTaskProgress(TaskStage.PLANNING, "ZYRAX Vision Eyes", cleanPrompt.take(44))

            val settings = prefsRepo.settingsFlow.first()
            val memories = if (settings.memoryEnabled) {
                NextGenCapabilitiesEngine.rankRelevantMemories(cleanPrompt, localRepo.getAllMemoriesSnapshot(), topK = 10)
            } else emptyList()

            val base64Jpeg = withContext(Dispatchers.IO) {
                NextGenCapabilitiesEngine.encodeBitmapToJpegBase64(bitmap)
            }
            val result = nimClient.analyzeImageWithVision(
                userPrompt = cleanPrompt,
                imageBase64Jpeg = base64Jpeg,
                memories = memories,
                cognitiveDirective = ZyraxCognitiveMode.fromId(settings.cognitiveModeId).systemDirective
            )
            _isAnalyzingVision.value = false
            when (result) {
                is JarvisAiResult.Success -> {
                    val clean = VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(result.replyText)
                    _visionAnalysisResult.value = clean
                    _lastAssistantReply.value = clean
                    localRepo.saveMessage("user", "[Camera Vision] $cleanPrompt", modelUsed = result.modelUsed, isVoice = false)
                    localRepo.saveMessage("assistant", clean, modelUsed = result.modelUsed, isVoice = true, toolSummary = "ZYRAX Vision Eyes")
                    localRepo.logAiActivity("VISION_ANALYSIS", clean.take(120))
                    updateTaskProgress(TaskStage.COMPLETED, "Vision Ready", clean.take(64), autoClear = true)
                    if (settings.voiceOutputEnabled && !voiceEngine.isMuted.value) {
                        voiceEngine.speak(VoiceNaturalnessSanitizer.cleanForVoice(clean).ifBlank { clean }, followUpListen = false)
                    }
                }
                is JarvisAiResult.ConfigurationRequired -> {
                    _visionAnalysisResult.value = result.message
                    updateTaskProgress(TaskStage.FAILED, "NIM Key Needed", result.message.take(64), autoClear = true)
                }
                is JarvisAiResult.Error -> {
                    _visionAnalysisResult.value = result.message
                    updateTaskProgress(TaskStage.FAILED, "Vision Snag", result.message.take(64), autoClear = true)
                }
            }
            scheduleHudHeadlineClear()
        }
    }

    private suspend fun handleCouncilDebate(question: String): DirectCommandOutcome {
        _isRunningCouncil.value = true
        _navigationEvents.tryEmit("hyper_lab:0")
        val settings = prefsRepo.settingsFlow.first()
        val memories = localRepo.getAllMemoriesSnapshot()
        val result = ZyraxIntelForge.runMultiAgentCouncil(question, nimClient, memories, settings.selectedModelId)
        _councilResult.value = result
        _isRunningCouncil.value = false
        localRepo.logAiActivity("COUNCIL_DEBATE", "4-Agent Council verdict on ${question.take(60)}")
        return DirectCommandOutcome(result.synthesis, "4-Agent Council", true)
    }

    private suspend fun handleDeepResearchDossier(topic: String): DirectCommandOutcome {
        _isRunningResearch.value = true
        _navigationEvents.tryEmit("hyper_lab:0")
        val settings = prefsRepo.settingsFlow.first()
        val memories = localRepo.getAllMemoriesSnapshot()
        val dossier = ZyraxIntelForge.runDeepResearchDossier(topic, webClient, nimClient, memories, settings.selectedModelId)
        _researchDossier.value = dossier
        _isRunningResearch.value = false
        localRepo.logAiActivity("DEEP_RESEARCH", "Compiled ${dossier.sources.size}-source dossier on ${topic.take(60)}")
        return DirectCommandOutcome(
            "Compiled Deep Research Dossier on $topic with ${dossier.sources.size} live sources, Rocky. You can read or export it as Markdown in Hyper-Lab.",
            "Deep Research",
            true
        )
    }

    private fun handleBinauralSynth(presetOrStop: String, minutes: Int): DirectCommandOutcome {
        val clean = presetOrStop.lowercase(Locale.US).trim()
        return if (clean == "stop" || clean == "off") {
            binauralSynth.stop()
            localRepo.logAiActivitySyncSafe("BINAURAL", "Stopped binaural synth")
            DirectCommandOutcome("Stopped the focus audio synth, Rocky.", "Audio Stopped", true)
        } else {
            val preset = BinauralPreset.fromRaw(clean)
            binauralSynth.start(preset, minutes)
            _navigationEvents.tryEmit("hyper_lab:2")
            localRepo.logAiActivitySyncSafe("BINAURAL", "Started ${preset.label} ($minutes min)")
            DirectCommandOutcome("Playing ${preset.label} for $minutes minutes, Rocky.", preset.label, true)
        }
    }

    private suspend fun handleInterpreter(targetLanguage: String, phrase: String): DirectCommandOutcome {
        _isInterpreting.value = true
        _navigationEvents.tryEmit("hyper_lab:1")
        val settings = prefsRepo.settingsFlow.first()
        val res = if (com.example.security.SecretsConfig.nvidiaNimApiKey != null) {
            nimClient.chatWithStreaming(
                userPrompt = "Translate naturally into $targetLanguage (output ONLY the translation without extra explanation):\n$phrase",
                modelId = settings.selectedModelId,
                history = emptyList(),
                memories = emptyList(),
                snapshot = com.example.data.remote.NvidiaNimClient.LiveContextSnapshot(
                    cognitiveModeDirective = ZyraxCognitiveMode.LIVE_TRANSLATOR.systemDirective
                ),
                maxTokens = 400,
                fastConversational = true,
                onPartialToken = {}
            )
        } else null
        _isInterpreting.value = false
        val out = (res as? JarvisAiResult.Success)?.replyText?.trim()?.takeIf { it.isNotBlank() }
            ?: "Connect NVIDIA NIM in Settings to translate '$phrase' into $targetLanguage."
        _interpreterResult.value = out
        return DirectCommandOutcome(out, "Interpreter ($targetLanguage)", res is JarvisAiResult.Success)
    }

    private fun handleGenerateQr(payload: String): DirectCommandOutcome {
        _navigationEvents.tryEmit("hyper_lab:3")
        localRepo.logAiActivitySyncSafe("QR_FORGE", "Generated QR matrix for ${payload.take(48)}")
        return DirectCommandOutcome(
            "Generated scannable ISO QR code in Hyper-Lab for $payload, Rocky.",
            "QR Forge",
            true
        )
    }

    private suspend fun handleGpsLocation(): DirectCommandOutcome {
        val gps = GpsSolarTelemetryEngine.captureFullHudSnapshot(context)
        _gpsHudSnapshot.value = gps
        _hardwareTelemetry.value = NextGenCapabilitiesEngine.sampleHardwareTelemetry(context)
        _navigationEvents.tryEmit("hyper_lab:3")
        val reply = if (gps.latitude != null && gps.longitude != null) {
            val sun = gps.solar?.let { " Sunrise ${it.sunriseLocal}, sunset ${it.sunsetLocal}." }.orEmpty()
            "You're near ${gps.placeLabel} (${String.format(Locale.US, "%.4f, %.4f", gps.latitude, gps.longitude)}).$sun"
        } else {
            "Opened GPS & Solar HUD, Rocky. ${gps.placeLabel}."
        }
        return DirectCommandOutcome(reply, "GPS & Solar HUD", true)
    }

    fun onIncomingCallRinging(caller: String) {
        scope.launch {
            val s = runCatching { prefsRepo.settingsFlow.first() }.getOrNull() ?: return@launch
            if (s.autoTrackActivityHistory) {
                runCatching { localRepo.logAiActivity("INCOMING_CALL", "Incoming call from $caller") }
            }
            if (s.announceIncomingCalls && s.voiceOutputEnabled) {
                voiceEngine.speak(
                    "Incoming call from $caller, Rocky. Say answer the call, or decline.",
                    followUpListen = true
                )
            }
        }
    }

    private suspend fun handleCallControl(action: String): DirectCommandOutcome {
        val result = when (action.lowercase(Locale.US).trim()) {
            "answer", "accept", "pick_up" -> CallControlManager.answerRingingCall(context)
            "decline", "reject", "end", "hang_up" -> CallControlManager.endOrDeclineCall(context)
            "speaker_on" -> CallControlManager.setSpeakerphone(context, true)
            "speaker_off" -> CallControlManager.setSpeakerphone(context, false)
            else -> CallControlManager.answerRingingCall(context)
        }
        runCatching { localRepo.logAiActivity("CALL_CONTROL", "${action.uppercase(Locale.US)}: ${result.message}") }
        return DirectCommandOutcome(result.message, "Call Control", result.success)
    }

    private suspend fun handleHistoryRecall(
        mode: String,
        query: String,
        currentSettings: com.example.data.local.JarvisUserSettings,
        fromVoice: Boolean
    ): DirectCommandOutcome {
        return when (mode.lowercase(Locale.US).trim()) {
            "clear" -> {
                localRepo.clearAiActivity()
                DirectCommandOutcome("Cleared your activity history, Rocky.", "History Cleared", true)
            }
            "repeat" -> {
                val lastCmd = localRepo.getRecentAiActivity(20)
                    .firstOrNull { it.actionType == "USER_COMMAND" && !it.detail.contains("repeat", ignoreCase = true) }
                if (lastCmd != null) {
                    submitQuery(lastCmd.detail, fromVoice = fromVoice)
                    DirectCommandOutcome("Repeating: ${lastCmd.detail}", "Repeat Last Task", true)
                } else {
                    DirectCommandOutcome("I don't have a previous command saved in history yet, Rocky.", "History", false)
                }
            }
            "search" -> {
                val matches = localRepo.searchAiActivity(query).take(6)
                if (matches.isEmpty()) {
                    DirectCommandOutcome("No activity history entries matched \"$query\", Rocky.", "History Search", true)
                } else {
                    val summary = matches.joinToString("\n") { "• [${it.actionType}] ${it.detail.take(80)}" }
                    _navigationEvents.tryEmit("history")
                    DirectCommandOutcome("Found ${matches.size} history matches for \"$query\":\n$summary", "History Search", true)
                }
            }
            else -> {
                val recent = localRepo.getRecentAiActivity(8)
                _navigationEvents.tryEmit("history")
                if (recent.isEmpty()) {
                    DirectCommandOutcome("No activity recorded yet, Rocky. Once you run commands or apps, I'll track them here.", "Activity History", true)
                } else {
                    val summary = recent.joinToString("\n") { "• [${it.actionType}] ${it.detail.take(80)}" }
                    DirectCommandOutcome("Here's what you did recently, Rocky:\n$summary", "Activity History", true)
                }
            }
        }
    }

    private suspend fun handleScanModels(): DirectCommandOutcome {
        val scan = nimClient.scanModelsAndPickBest()
        val best = scan.bestModelId
        if (!scan.isSuccess || best == null) {
            return DirectCommandOutcome(
                scan.errorMessage ?: "Couldn't scan models right now, Rocky.",
                "Model Scan Failed",
                false
            )
        }
        prefsRepo.updateModelId(best)
        runCatching {
            localRepo.logAiActivity(
                "MODEL_SCAN",
                "Scanned ${scan.models.size} chat models (${scan.latencyMs}ms). Auto-selected $best"
            )
        }
        return DirectCommandOutcome(
            "Scanned ${scan.models.size} available models in ${scan.latencyMs}ms and switched to the strongest one: $best.",
            "Auto-Selected Best Model",
            true
        )
    }

    private fun handleOmniCoreCommand(subAction: String, payload: String): DirectCommandOutcome {
        val repo = omniCoreRepository
            ?: return DirectCommandOutcome("Omni-Core storage isn't ready yet, Rocky.", "Omni-Core", false)
        return when (subAction.lowercase(Locale.US).trim()) {
            "panic_on" -> {
                repo.togglePanicLockdown(true)
                DirectCommandOutcome(
                    "Panic Lockdown engaged. Automated tasks, external app actions, and outbound webhooks are paused until you release it.",
                    "Panic Lockdown",
                    true
                )
            }
            "panic_off" -> {
                repo.togglePanicLockdown(false)
                DirectCommandOutcome("Panic Lockdown released. Omni-Core protections remain active.", "Panic Lockdown Released", true)
            }
            "dry_run_on" -> {
                repo.toggleDryRunMode(true)
                DirectCommandOutcome("Dry-Run preview mode enabled. Risky external actions will preview before running.", "Dry-Run ON", true)
            }
            "dry_run_off" -> {
                repo.toggleDryRunMode(false)
                DirectCommandOutcome("Dry-Run mode turned off. Normal execution restored.", "Dry-Run OFF", true)
            }
            "phishing" -> {
                val res = OmniProdHardwareHealthSecurityEngines.scanForPhishing(payload)
                repo.logAudit(102, "SECURITY", "Voice Phishing Scan", "${res.verdict} (${res.riskScore}/100)")
                val reasons = if (res.reasons.isEmpty()) "No obvious scam cues found." else res.reasons.joinToString("; ")
                DirectCommandOutcome("Phishing scan: ${res.verdict} (risk ${res.riskScore}/100). $reasons", "Phishing Scanner", true)
            }
            "obd" -> {
                val decoded = OmniProdHardwareHealthSecurityEngines.decodeObdCode(payload)
                repo.logAudit(89, "HARDWARE", "OBD-II Decode", decoded)
                DirectCommandOutcome(decoded, "OBD-II Decoder", true)
            }
            "sleep_cycle" -> {
                val cal = Calendar.getInstance()
                val wakes = OmniProdHardwareHealthSecurityEngines.calculateSleepCycleWakeTimes(
                    cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE)
                )
                repo.logAudit(97, "HEALTH", "Sleep Cycle", wakes.joinToString(" | "))
                DirectCommandOutcome("Best wake times if you sleep now: ${wakes.joinToString(", ")}.", "Sleep-Cycle Calc", true)
            }
            "log_water" -> {
                val ml = payload.toIntOrNull()?.coerceIn(50, 2000) ?: 250
                repo.logWater(ml)
                val s = repo.current
                DirectCommandOutcome("Logged ${ml} mL water. Today: ${s.hydrationMlToday} / ${s.hydrationGoalMl} mL.", "Hydration Log", true)
            }
            "trade_stats" -> {
                val stats = OmniTradingMemoryEngines.computeTradeAnalytics(repo.current.tradeJournal)
                _navigationEvents.tryEmit("omni_core:quant")
                if (stats.totalTrades == 0) {
                    DirectCommandOutcome("Your trade journal is empty so far. Opened Omni-Core Quant tab so you can log trades.", "Trade Journal", true)
                } else {
                    DirectCommandOutcome(
                        "Trades: ${stats.totalTrades}, Win rate: ${"%.1f".format(stats.winRatePercent)}%, Net P&L: ${"%.2f".format(stats.netPnl)}, Max drawdown: ${"%.2f".format(stats.maxDrawdown)}, Best: ${stats.bestSymbol}.",
                        "Trade Journal",
                        true
                    )
                }
            }
            "audit_log" -> {
                _navigationEvents.tryEmit("omni_core:security")
                val recent = repo.current.auditLog.take(4)
                val msg = if (recent.isEmpty()) "No Omni-Core audit events logged yet." else
                    "Recent audit events: " + recent.joinToString("; ") { "${it.action} (#${it.featureId})" }
                DirectCommandOutcome(msg, "Privacy Audit Log", true)
            }
            "open_tab" -> {
                val target = when {
                    payload.contains("pine") || payload.contains("trade") || payload.contains("quant") -> "omni_core:quant"
                    payload.contains("firewall") || payload.contains("vault") || payload.contains("pkce") -> "omni_core:security"
                    payload.contains("flashcard") || payload.contains("knowledge") -> "omni_core:life"
                    else -> "omni_core"
                }
                _navigationEvents.tryEmit(target)
                DirectCommandOutcome("Opened Omni-Core 108 workspace, Rocky.", "Omni-Core Hub", true)
            }
            "state_of_zyrax" -> {
                val report = com.example.omnicore.OmegaLifeHardwareEngines.buildStateOfZyraxReport(repo.current)
                DirectCommandOutcome(report, "State of Zyrax", true)
            }
            "passphrase" -> {
                val pw = com.example.omnicore.OmegaDevSecurityEngines.generatePassphrase(5)
                val audit = com.example.omnicore.OmegaDevSecurityEngines.auditPasswordEntropy(pw)
                repo.logAudit(527, "SECURITY", "Generate Passphrase", "${audit.strength} (${"%.0f".format(audit.entropyBits)} bits)")
                DirectCommandOutcome("Generated ${audit.strength} passphrase (${"%.0f".format(audit.entropyBits)} bits): $pw", "Passphrase Forge", true)
            }
            "clean_url" -> {
                val cleaned = com.example.omnicore.OmegaDevSecurityEngines.scrubTrackingParams(payload)
                repo.logAudit(545, "SECURITY", "Scrub URL Trackers", "Cleaned tracking params")
                DirectCommandOutcome("Cleaned URL: $cleaned", "URL Scrubber", true)
            }
            "morse" -> {
                val m = com.example.omnicore.OmegaLifeHardwareEngines.toMorseCode(payload)
                DirectCommandOutcome("Morse: $m", "Morse Encoder", true)
            }
            "nato" -> {
                val n = com.example.omnicore.OmegaLifeHardwareEngines.toNatoPhonetic(payload)
                DirectCommandOutcome("NATO: $n", "NATO Speller", true)
            }
            "plates" -> {
                val kg = payload.toDoubleOrNull() ?: 60.0
                DirectCommandOutcome(com.example.omnicore.OmegaLifeHardwareEngines.calculateBarbellPlatesKg(kg), "Barbell Plates", true)
            }
            else -> {
                _navigationEvents.tryEmit("omni_core")
                val total = com.example.omnicore.OmegaCatalog.TOTAL_COMBINED_COUNT
                val active = total - repo.current.disabledFeatureIds.size
                DirectCommandOutcome(
                    "Opened Omni-Core 628 Suite with $active of $total modules active.",
                    "Omni-Core 628",
                    true
                )
            }
        }
    }

    private suspend fun handleProactiveNotification(incoming: CapturedNotification) {
        val repo = omniCoreRepository
        if (repo?.current?.panicLockdown == true) return
        val now = System.currentTimeMillis()
        // Rate-limit proactive voice announcements (at least 18s apart) unless it's a direct @mention
        if (!incoming.isMentionForOwner && (now - lastProactiveAlertAtMs) < 18_000L) return
        lastProactiveAlertAtMs = now

        val headsetConnected = ZyraxReliabilityCore.isHeadsetConnected(context)
        val safeText = ZyraxReliabilityCore.maskOtpForSpeaker(
            ZyraxReliabilityCore.redactSecrets(incoming.text.take(120)),
            headsetConnected = headsetConnected
        )
        val promptLine = when {
            incoming.isMissedCall -> "Missed call from ${incoming.title}. Want me to call them back or send a text?"
            incoming.isMentionForOwner && incoming.isGroupConversation -> {
                val grp = incoming.conversationTitle.ifBlank { incoming.appLabel }
                val replyHint = if (incoming.canInlineReply) " Say 'reply saying ...' to answer." else ""
                "You were mentioned by ${incoming.title} in $grp: $safeText.$replyHint"
            }
            incoming.isGroupConversation -> {
                val grp = incoming.conversationTitle.ifBlank { incoming.appLabel }
                "New message in $grp from ${incoming.title}: $safeText."
            }
            else -> {
                val replyHint = if (incoming.canInlineReply) " Want me to reply?" else ""
                "New ${incoming.appLabel} message from ${incoming.title}: $safeText.$replyHint"
            }
        }
        runCatching {
            localRepo.logAiActivity("PROACTIVE_ALERT", "${incoming.appLabel} / ${incoming.title}: $safeText")
        }
        val (awake, _) = ZyraxReliabilityCore.isScreenAwakeAndUnlocked(context)
        if (awake && (incoming.isMentionForOwner || incoming.isMissedCall || headsetConnected)) {
            runCatching {
                voiceEngine.speak(promptLine, followUpListen = incoming.canInlineReply)
            }
        }
    }

    private suspend fun handleDeleteMessage(mode: String, target: String): DirectCommandOutcome {
        val repo = omniCoreRepository
        if (repo?.current?.panicLockdown == true) {
            repo.logAudit(104, "FIREWALL", "Blocked DELETE_MESSAGE", "Panic Lockdown active", allowed = false)
            return DirectCommandOutcome(
                "Blocked deleting messages because Panic Lockdown is engaged (${ZyraxFailureCode.SAFETY_BLOCKED.code}).",
                "Panic Lockdown",
                false
            )
        }
        if (repo?.current?.dryRunMode == true) {
            repo.logAudit(105, "DRY_RUN", "Preview DELETE_MESSAGE", "$mode ${target.take(60)}", allowed = true)
            return DirectCommandOutcome(
                "Dry-Run preview: would delete ${mode.ifBlank { "sent" }} message${if (target.isNotBlank()) " ($target)" else ""}. Turn off Dry-Run to execute.",
                "Dry-Run Preview",
                true
            )
        }
        val (ready, readyReason) = ZyraxReliabilityCore.isScreenAwakeAndUnlocked(context)
        val a11yOk = JarvisAccessibilityClient.ensureConnected(context)

        if (mode.equals("pending", ignoreCase = true) || mode.equals("draft", ignoreCase = true)) {
            val hadSession = pendingMessageSession != null
            pendingMessageSession = null
            _pendingConfirmationSummary.value = null
            val clearedBox = if (a11yOk && ready) {
                JarvisAccessibilityClient.performTextEditing(context, "clear")
            } else {
                null
            }
            return when {
                clearedBox?.success == true && hadSession -> DirectCommandOutcome(
                    "Cancelled your pending ZYRAX draft and cleared the message input box.",
                    "Draft Deleted",
                    true
                )
                clearedBox?.success == true -> DirectCommandOutcome(
                    "Cleared the active message input box on screen.",
                    "Draft Cleared",
                    true
                )
                hadSession -> DirectCommandOutcome(
                    "Cancelled your pending ZYRAX message draft before sending.",
                    "Pending Cancelled",
                    true
                )
                !ready -> DirectCommandOutcome(
                    "No ZYRAX draft was pending, and I can't clear an app input box right now: $readyReason.",
                    "Cannot Clear Draft",
                    false
                )
                !a11yOk -> DirectCommandOutcome(
                    "No ZYRAX draft was pending. Enable Screen Helper (${ZyraxFailureCode.NO_ACCESSIBILITY.code}) so I can clear another app's text box.",
                    "Screen Helper Needed",
                    false
                )
                else -> DirectCommandOutcome(
                    "There is no pending draft or active message box to clear right now.",
                    "Nothing to Clear",
                    false
                )
            }
        }

        // Sent message deletion / unsend requires live Accessibility on an unlocked screen inside the target chat
        if (!ready) {
            return DirectCommandOutcome(
                "I can't delete a sent message right now: $readyReason.",
                "Delete Blocked",
                false
            )
        }
        if (!a11yOk) {
            return DirectCommandOutcome(
                "Enable Screen Helper first (${ZyraxFailureCode.NO_ACCESSIBILITY.code}) so I can open the message options menu.",
                "Screen Helper Needed",
                false
            )
        }
        val fgPkg = JarvisAccessibilityClient.activeForegroundPackage(context).orEmpty()
        if (repo != null && fgPkg.isNotBlank() && !repo.canAutomatePackage(fgPkg, requiresWrite = true)) {
            repo.logAudit(108, "FIREWALL", "Blocked DELETE_MESSAGE in $fgPkg", target, allowed = false)
            return DirectCommandOutcome(
                "Blocked deleting inside $fgPkg by your Per-App Permission Firewall (${ZyraxFailureCode.SAFETY_BLOCKED.code}).",
                "App Firewall",
                false
            )
        }
        val targetLabel = if (target.isNotBlank()) " for $target" else ""
        val deleteTap = JarvisAccessibilityClient.clickNodeByTextSmart(context, "Delete for everyone", allowAutoScroll = false)
            .takeIf { it.success }
            ?: JarvisAccessibilityClient.clickNodeByTextSmart(context, "Unsend", allowAutoScroll = false).takeIf { it.success }
            ?: JarvisAccessibilityClient.clickNodeByTextSmart(context, "Delete message", allowAutoScroll = false).takeIf { it.success }
        return if (deleteTap != null) {
            DirectCommandOutcome(
                "Tapped '${deleteTap.message}'$targetLabel — verify the confirmation dialog to finish deleting.",
                "Delete Initiated",
                true
            )
        } else {
            DirectCommandOutcome(
                "I couldn't confirm a Delete/Unsend button on screen right now (${ZyraxFailureCode.UNSUPPORTED_BY_APP.code}). Open the chat and long-press the specific message first, then say 'delete message' again.",
                "Delete Needs Selection",
                false
            )
        }
    }

    private fun handleReplyLastNotification(replyText: String): DirectCommandOutcome {
        val repo = omniCoreRepository
        if (repo?.current?.panicLockdown == true) {
            repo.logAudit(104, "FIREWALL", "Blocked REPLY_NOTIFICATION", "Panic Lockdown active", allowed = false)
            return DirectCommandOutcome(
                "Blocked replying because Panic Lockdown is engaged (${ZyraxFailureCode.SAFETY_BLOCKED.code}).",
                "Panic Lockdown",
                false
            )
        }
        if (repo?.current?.dryRunMode == true) {
            repo.logAudit(105, "DRY_RUN", "Preview REPLY_NOTIFICATION", replyText.take(80), allowed = true)
            return DirectCommandOutcome(
                "Dry-Run preview: would reply inline with \"$replyText\". Turn off Dry-Run to send.",
                "Dry-Run Preview",
                true
            )
        }
        val (ok, msg) = NotificationVaultBridge.sendReplyToLastNotification(context, replyText)
        if (ok) {
            repo?.logAudit(109, "MESSAGING", "Inline Notification Reply", replyText.take(80), allowed = true)
        }
        return DirectCommandOutcome(msg, if (ok) "Inline Reply Sent" else "Reply Unavailable", ok)
    }

    fun runCouncilDebateAsync(question: String) {
        scope.launch {
            _isRunningCouncil.value = true
            val settings = prefsRepo.settingsFlow.first()
            val res = ZyraxIntelForge.runMultiAgentCouncil(question, nimClient, localRepo.getAllMemoriesSnapshot(), settings.selectedModelId)
            _councilResult.value = res
            _isRunningCouncil.value = false
            localRepo.logAiActivity("COUNCIL_DEBATE", question.take(90))
        }
    }

    fun runDeepResearchAsync(topic: String) {
        scope.launch {
            _isRunningResearch.value = true
            val settings = prefsRepo.settingsFlow.first()
            val dossier = ZyraxIntelForge.runDeepResearchDossier(topic, webClient, nimClient, localRepo.getAllMemoriesSnapshot(), settings.selectedModelId)
            _researchDossier.value = dossier
            _isRunningResearch.value = false
            localRepo.logAiActivity("DEEP_RESEARCH", topic.take(90))
        }
    }

    fun runInterpreterAsync(phrase: String, targetLanguage: String) {
        scope.launch {
            handleInterpreter(targetLanguage, phrase)
        }
    }

    fun refreshGpsHudAsync() {
        scope.launch {
            _gpsHudSnapshot.value = GpsSolarTelemetryEngine.captureFullHudSnapshot(context)
            _hardwareTelemetry.value = NextGenCapabilitiesEngine.sampleHardwareTelemetry(context)
        }
    }

    fun toggleAcousticMeter() {
        if (acousticMeter.state.value.isRunning) acousticMeter.stop()
        else acousticMeter.start(context)
    }

    companion object {
        internal fun computeMaxStepsForGoal(goal: String): Int {
            val lower = goal.lowercase(Locale.US).trim()
            val words = lower.split(Regex("\\s+")).filter { it.isNotBlank() }
            val isComplexMultiStep = lower.contains(" and ") ||
                lower.contains(" then ") ||
                words.size >= 10 ||
                Regex("\\b(fill|sign|compare|book|order|schedule|setup|configure|register|create account|verify)\\b")
                    .containsMatchIn(lower)
            return if (isComplexMultiStep) 12 else 7
        }

        internal fun isOnlineOrKnowledgeQuery(prompt: String): Boolean {
            val lower = prompt.lowercase(Locale.US).trim()
            if (lower.isBlank()) return false
            val explicitScreenControl = Regex(
                "\\b(on my screen|on the screen|read my screen|what'?s on my screen|tap |click |swipe |scroll to bottom|scroll down|scroll up|screenshot|screen shot|lock screen|quick settings|sign me in|log me in|inside whatsapp|inside instagram|inside telegram|in whatsapp|in instagram|in snapchat)\\b"
            ).containsMatchIn(lower)
            if (explicitScreenControl) return false

            return Regex(
                "\\b(wikipedia|wiki|google|search online|search the web|search web|search sites|search websites|search for|look up|research|on the internet|from the internet|online|internet|website|websites|news|headline|headlines|weather|price of|exchange rate|latest|yesterday|what happened|explain|define|meaning of|history of|tell me about|tell me more|do you know|summarize|summary|essay|article|translate|translation|how do you say|what does .* mean|did you understand|do you understand|can you understand|what did i say|repeat that|who is|who was|what is|what are|what was|why is|why do|why did|when did|when was|where is|how does|how do|how is|how was|how many|how much|pine script|pinescript|custom indicator|thinkorswim|ibkr|tws|vwap|bollinger|ichimoku|backtest|order block)\\b"
            ).containsMatchIn(lower) || lower.endsWith("?")
        }

        internal fun looksLikeDeviceTaskRequest(prompt: String): Boolean {
            val lower = prompt.lowercase(Locale.US).trim()
            val wordCount = lower.split(Regex("\\s+")).size
            if (wordCount < 2) return false

            val screenOrClipboardRef = lower.contains("screen") || lower.contains("clipboard")
            if (!screenOrClipboardRef && Regex(
                    "\\b(translate|translation|how do you say|what does .* mean in|did you understand|do you understand|can you understand|what did i say)\\b"
                ).containsMatchIn(lower)
            ) {
                return false
            }

            val explicitUiGestureOrScreenVerb = Regex(
                """\b(tap|tapp|click|press|triple|highlight|drag|fling|flick|scrub|slide|swipe|zoom|pinch|scroll|pan|screenshot|screen shot|capture screen|snap screen|split screen|quick settings|flashlight|torch|lock screen|unlock|shut down|shutdown|restart|reboot|make the device sleep|go back|go home|take a selfie|take a photo|sign me in|fill my|check my notifications|read my notifications|open the app|open app|launch app|enter pin|input pin|type pin|do this on my phone|finish this|adjust the|change the|summarize .*screen|translate .*screen|extract .*screen|draft .*reply|clipboard|save routine|create routine|make routine|save macro|my routines)\b"""
            ).containsMatchIn(lower)

            val paraphrasedNaturalTask = Regex(
                """\b(don'?t oversleep|dont oversleep|wake me up|alarm|remind me|quiet my phone|silence my phone|eyes hurt|too bright|screen is bright|dim the screen|can'?t hear|cant hear|no sound|low battery|save battery)\b"""
            ).containsMatchIn(lower)

            val explicitLeadAppLaunch = Regex(
                "^(?:please\\s+|can you\\s+|could you\\s+)?(?:open|launch|close|shut)\\s+(?!the question|your mind)[a-z0-9\\s]{2,28}$"
            ).containsMatchIn(lower) && !isOnlineOrKnowledgeQuery(lower)

            if (isOnlineOrKnowledgeQuery(lower) && !explicitUiGestureOrScreenVerb && !explicitLeadAppLaunch && !paraphrasedNaturalTask) {
                return false
            }

            return explicitUiGestureOrScreenVerb || explicitLeadAppLaunch || paraphrasedNaturalTask || Regex(
                """\b(open|launch|send a message|text someone|dm |mute mic|unmute|turn on|turn off|toggle|install app|download app|set an alarm|set a timer|create an account|vibrate|silent mode|open trading|open marketing)\b"""
            ).containsMatchIn(lower)
        }

        internal fun isProsePromisingDeviceAction(reply: String): Boolean {
            val lower = reply.lowercase(Locale.US).trim()
            if (lower.isBlank()) return false
            return Regex(
                "\\b(i['’]?ll (?:open|tap|click|set|turn|enable|disable|send|check|scroll|swipe)|let me (?:open|tap|click|set|turn|scroll)|opening |turning (?:on|off)|setting (?:an? )?(?:alarm|timer)|sure, tapping|clicking |right away)\\b"
            ).containsMatchIn(lower) && lower.length < 180
        }

        internal fun isSearchPromiseWithoutResults(reply: String): Boolean {
            val trimmed = reply.trim()
            if (trimmed.isBlank()) return false
            val lower = trimmed.lowercase(Locale.US)
            if (lower.contains("http://") || lower.contains("https://")) return false
            if (trimmed.length >= 240) return false
            val promisePattern = Regex(
                "\\b(let me search|i['’]?ll search|i will search|searching for|searching online|searching the web|looking that up|let me look that up|let me look it up|i['’]?ll look that up|checking online|let me check online|i['’]?ll check online|checking the web|let me look into|give me a moment while i search|one second while i check)\\b"
            )
            return promisePattern.containsMatchIn(lower)
        }

        internal fun isAiActionAllowedForPrompt(promptOrGoal: String, cmd: ParsedSystemCommand): Boolean {
            val lower = promptOrGoal.lowercase(Locale.US)
            val screenHelperOnlyKinds = setOf(
                SystemIntentKind.AUTONOMOUS_TASK,
                SystemIntentKind.READ_SCREEN,
                SystemIntentKind.GUIDE_SCREEN,
                SystemIntentKind.TAP_TEXT,
                SystemIntentKind.TAP_AT,
                SystemIntentKind.SWIPE_COORDS,
                SystemIntentKind.CLICK_NODE_INDEX,
                SystemIntentKind.SCROLL_TO_TEXT,
                SystemIntentKind.SCROLL_REGION,
                SystemIntentKind.SCROLL_SCREEN,
                SystemIntentKind.FREE_ROAM_SCROLL,
                SystemIntentKind.LONG_PRESS_TEXT,
                SystemIntentKind.DOUBLE_TAP_TEXT,
                SystemIntentKind.TRIPLE_TAP_TEXT,
                SystemIntentKind.DRAG_DROP,
                SystemIntentKind.SLIDER_SCRUB,
                SystemIntentKind.PERFORM_GESTURE,
                SystemIntentKind.MULTI_TOUCH,
                SystemIntentKind.TYPE_TEXT,
                SystemIntentKind.PASTE_TEXT,
                SystemIntentKind.EDIT_TEXT_ACTION
            )
            if (cmd.kind in screenHelperOnlyKinds && isOnlineOrKnowledgeQuery(promptOrGoal) && !looksLikeDeviceTaskRequest(promptOrGoal)) {
                return false
            }
            return when (cmd.kind) {
                SystemIntentKind.VISUAL_FEEDBACK_TOGGLE -> Regex(
                    "\\b(taps? indicator|show taps?|hide taps?|turn on (?:show )?taps?|turn off (?:show )?taps?|highlights?|show scroll|hide scroll|scroll indicator|visual indicator|visual feedback|show scrolling|hide scrolling)\\b"
                ).containsMatchIn(lower)
                SystemIntentKind.DEVICE_POWER -> Regex(
                    "\\b(sleep|lock|shut\\s*down|power\\s*off|restart|reboot|done using my phone|done with my phone)\\b"
                ).containsMatchIn(lower)
                SystemIntentKind.UNLOCK_DEVICE -> lower.contains("unlock") || lower.contains("wake up screen") || lower.contains("wake my phone")
                SystemIntentKind.INSTALL_APP -> Regex(
                    "\\b(install|download|play store|get app|app store|need an app|get me an? .*app|find an app)\\b"
                ).containsMatchIn(lower)
                SystemIntentKind.DEVICE_SETTING_CONTROL,
                SystemIntentKind.OPEN_SETTINGS,
                SystemIntentKind.APP_SETTINGS,
                SystemIntentKind.QUICK_SETTINGS_TILE -> {
                    val settingWord = cmd.primaryArg.lowercase(Locale.US).trim()
                    val explicitSettingTopic = Regex(
                        "\\b(setting|settings|quick setting|quick settings|tile|wifi|wi-fi|wlan|bluetooth|hotspot|tethering|mobile data|cellular data|airplane|flight mode|dark mode|dark theme|night display|brightness|volume|sound|ringer|vibrate|silent|flashlight|torch|battery|location|gps|nfc|auto[- ]?rotate|screen rotation|do not disturb|dnd|extra dim|eye care|blue light|cast|sync|developer|accessibility|overlay|too bright|too dark|dim the screen|storage|privacy|security|notifications|eyes hurt|eye strain|too loud|too quiet|can'?t hear|cant hear|no sound|no internet|offline|can'?t connect|cant connect|headphones|earbuds|pair |save battery|low battery|screen timeout|keep screen on|larger text|font size|ringtone|haptic)\\b"
                    ).containsMatchIn(lower)
                    explicitSettingTopic || (settingWord.length >= 3 && settingWord != "general" && lower.contains(settingWord))
                }
                else -> true
            }
        }
    }
}
