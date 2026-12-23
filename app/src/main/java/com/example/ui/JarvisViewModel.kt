package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.example.JarvisApplication
import com.example.assistant.AccessibilityDiagnostics
import com.example.assistant.AccessibilityHealthState
import com.example.assistant.AcousticMeterState
import com.example.assistant.BinauralPreset
import com.example.assistant.BinauralSynthState
import com.example.assistant.CouncilDeliberationResult
import com.example.assistant.DeepResearchDossier
import com.example.assistant.FuturisticMissionSuggestion
import com.example.assistant.GpsSensorHudSnapshot
import com.example.assistant.HardwareTelemetrySnapshot
import com.example.assistant.JarvisAccessibilityClient
import com.example.assistant.JarvisAccessibilityService
import com.example.assistant.JarvisSystemAssistant
import com.example.assistant.ModelInstallStage
import com.example.assistant.NextGenCapabilitiesEngine
import com.example.assistant.NotificationVaultBridge
import com.example.assistant.OfflineAssistantEngine
import com.example.assistant.OfflineModelManager
import com.example.assistant.OfflineModelsUiState
import com.example.assistant.ScheduledAutomationEngine
import com.example.assistant.ZyraxCognitiveMode
import com.example.data.local.AiActivityLogEntity
import com.example.data.local.ConversationMessageEntity
import com.example.data.local.DeviceAppKnowledgeEntity
import com.example.data.local.JarvisUserSettings
import com.example.data.local.MemoryFactEntity
import com.example.data.local.ScheduledAutomationEntity
import com.example.domain.model.ApiIntegrationStatus
import com.example.domain.model.AssistantUiMode
import com.example.domain.model.OrbState
import com.example.domain.model.TaskExecutionProgress
import com.example.domain.model.TaskStage
import com.example.domain.model.VoicePersonality
import com.example.plugins.ConnectedPluginConfig
import com.example.plugins.PluginAuthType
import com.example.plugins.PluginCatalog
import com.example.plugins.PluginDefinition
import com.example.security.SecretsConfig
import com.example.security.SecureCredentialStore
import com.example.data.remote.ScannedAiModel
import com.example.voice.InstalledVoiceOption
import com.example.voice.JarvisFloatingOrbService
import com.example.voice.JarvisQuickListenTileService
import com.example.voice.VoiceTonePreset
import com.example.voice.JarvisVoiceService
import com.example.voice.SpeakerMatchState
import com.example.voice.VoicePipelinePhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class JarvisSection(val route: String, val label: String) {
    HOME("home", "Home"),
    JARVIS("zyrax", "ZYRAX"),
    VISION("vision", "Vision Eyes"),
    NEURAL_HUB("neural_hub", "Neural Hub"),
    HYPER_LAB("hyper_lab", "Hyper Lab"),
    MEMORY_GRAPH("memory_graph", "Memory Graph"),
    OMNI_CORE("omni_core", "Omni-Core 108"),
    VAULT("vault", "Credentials"),
    HISTORY("history", "Activity"),
    SETTINGS("settings", "Settings")
}

data class JarvisUiState(
    val selectedSection: JarvisSection = JarvisSection.HOME,
    val orbState: OrbState = OrbState.IDLE,
    val audioLevel: Float = 0f,
    val voiceStatusDetail: String = "Standby",
    val partialVoiceText: String = "",
    val bluetoothAudioReady: Boolean = false,
    val isMicMuted: Boolean = false,
    val isAiProcessing: Boolean = false,
    val streamingReply: String = "",
    val apiStatuses: List<ApiIntegrationStatus> = emptyList(),
    val nimReachable: Boolean? = null,
    val diagnosticResult: String? = null,
    val snackbarMessage: String? = null,
    val hasOverlayPermission: Boolean = false,
    val isScreenHelperEnabled: Boolean = false,
    val accessibilityHealthState: AccessibilityHealthState = AccessibilityHealthState.PERMISSION_DISABLED,
    val accessibilityStatusDetail: String = "Permission disabled in Android Accessibility Settings",
    val accessibilityLastFailure: String? = null,
    val hasNotificationAccess: Boolean = false,
    val isDefaultDigitalAssistant: Boolean = false,
    val isBackgroundWakeReady: Boolean = false,
    val isVoiceServiceRunning: Boolean = false,
    val unreadNotificationCount: Int = 0,
    val activeUiMode: AssistantUiMode = AssistantUiMode.FULL_APP,
    val taskProgress: TaskExecutionProgress = TaskExecutionProgress(),
    val signupProfile: SecureCredentialStore.SignupProfile = SecureCredentialStore.SignupProfile(),
    val savedCredentials: List<SecureCredentialStore.SavedCredentialEntry> = emptyList(),
    val manualUpdateCheckTrigger: Int = 0,
    val hasRuntimeNvidiaKeyOverride: Boolean = false,
    val hasBuildConfigNvidiaKey: Boolean = false,
    val learnedAppsCount: Int = 0,
    val learnedWorkflowsCount: Int = 0,
    val ownerHabitsCount: Int = 0,
    val voiceEnrolled: Boolean = false,
    val speakerStatusSummary: String = "Owner Voice ID: Not enrolled",
    val lastSpeakerState: SpeakerMatchState? = null,
    val speakerConfidence: Float = 0f,
    val voiceEnrollmentProgress: String? = null,
    val autonomousStepStatus: String = "",
    val pendingConfirmationSummary: String? = null,
    val hasDeviceSafeWord: Boolean = false,
    val deviceUnlockPatternLength: Int = 0,
    val deviceUnlockPinLength: Int = 0,
    val lastUserPrompt: String = "",
    val aiHudHeadline: String? = null,
    val isOnline: Boolean = true,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val hudRotationTick: Int = 0,
    val nvidiaNimKeySource: String = "Not Set",
    val offlineModelsState: OfflineModelsUiState = OfflineModelsUiState(),
    val isLfmOfflineReady: Boolean = false,
    val isVoskOfflineReady: Boolean = false,
    val pendingMicPermissionRequest: Int = 0,
    val allPlugins: List<PluginDefinition> = PluginCatalog.builtInPlugins,
    val connectedPlugins: Map<String, ConnectedPluginConfig> = emptyMap(),
    val activePluginConnectTarget: PluginDefinition? = null,
    val pluginVerifyStatus: String? = null,
    val isVerifyingPlugin: Boolean = false,
    val rollingSummary: String = "",
    val attachedContextLabel: String? = null,
    val hardwareTelemetry: HardwareTelemetrySnapshot = HardwareTelemetrySnapshot(),
    val torchEnabled: Boolean = false,
    val visionAnalysisResult: String? = null,
    val isAnalyzingVision: Boolean = false,
    val savedVoiceMacros: List<SecureCredentialStore.VoiceMacroEntry> = emptyList(),
    val hyperLabInitialTab: Int = 0,
    val binauralState: BinauralSynthState = BinauralSynthState(),
    val acousticState: AcousticMeterState = AcousticMeterState(),
    val gpsHudSnapshot: GpsSensorHudSnapshot = GpsSensorHudSnapshot(),
    val councilResult: CouncilDeliberationResult? = null,
    val isRunningCouncil: Boolean = false,
    val researchDossier: DeepResearchDossier? = null,
    val isRunningResearch: Boolean = false,
    val interpreterResult: String? = null,
    val isInterpreting: Boolean = false,
    val scannedModels: List<ScannedAiModel> = emptyList(),
    val isScanningModels: Boolean = false,
    val modelScanSummary: String? = null,
    val availableLocalVoices: List<InstalledVoiceOption> = emptyList(),
    val omniCoreInitialTab: Int = 0
)

class JarvisViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as JarvisApplication
    private val localRepo = app.localRepository
    private val prefsRepo = app.preferencesRepository
    private val nimClient = app.nimClient
    private val magpieTtsClient = app.magpieTtsClient
    private val voiceEngine = app.voiceEngine
    private val coordinator = app.commandCoordinator
    private val deviceLearningEngine = app.deviceLearningEngine
    private val credentialStore = app.credentialStore
    private val offlineModelManager = app.offlineModelManager
    private val localLfmEngine = app.localLfmEngine
    private val pluginRepo = app.pluginRepository
    private val pluginEngine = app.pluginExecutionEngine
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val _uiState = MutableStateFlow(JarvisUiState())
    val uiState: StateFlow<JarvisUiState> = _uiState.asStateFlow()

    val settings: StateFlow<JarvisUserSettings> = prefsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), JarvisUserSettings())

    val messages: StateFlow<List<ConversationMessageEntity>> = localRepo.messages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val memories: StateFlow<List<MemoryFactEntity>> = localRepo.memories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val aiLogs: StateFlow<List<AiActivityLogEntity>> = localRepo.aiLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val scheduledAutomations: StateFlow<List<ScheduledAutomationEntity>> = localRepo.scheduledAutomations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val learnedApps: StateFlow<List<DeviceAppKnowledgeEntity>> = localRepo.learnedApps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        coordinator.attachVoiceEngineCallbacks()
        observeVoiceTelemetry()
        observeCoordinatorState()
        observeLearningAndBiometrics()
        observeLiveHudTelemetryLoop()
        observeOfflineModelsAndConnectivity()
        observePluginsHub()
        refreshSystemCapabilitiesState()
        refreshApiStatuses()
        viewModelScope.launch {
            voiceEngine.availableLocalVoices.collect { voices ->
                _uiState.update { it.copy(availableLocalVoices = voices) }
            }
        }
        voiceEngine.refreshLocalVoices()
    }

    private fun observePluginsHub() {
        viewModelScope.launch {
            combine(pluginRepo.allPlugins, pluginRepo.connectedPlugins) { all, connected ->
                all to connected
            }.collect { (all, connected) ->
                _uiState.update { it.copy(allPlugins = all, connectedPlugins = connected) }
            }
        }
        viewModelScope.launch {
            coordinator.pluginConnectRequests.collect { plugin ->
                _uiState.update {
                    it.copy(
                        selectedSection = JarvisSection.SETTINGS,
                        activePluginConnectTarget = plugin,
                        pluginVerifyStatus = null,
                        isVerifyingPlugin = false
                    )
                }
            }
        }
    }

    fun refreshSystemCapabilitiesState() {
        val overlayOk = Settings.canDrawOverlays(app)
        val activeAcc = JarvisAccessibilityService.activeInstance()
        val accSnapshot = AccessibilityDiagnostics.refreshAndEvaluate(app, activeAcc)
        val screenOk = accSnapshot.state.isHealthy &&
            (activeAcc != null || JarvisAccessibilityClient.isConnected.value)
        viewModelScope.launch {
            JarvisAccessibilityClient.syncDiagnostics(app)
        }
        val notifOk = NotificationVaultBridge.isAccessGranted(app)
        val profile = credentialStore.getSignupProfile()
        val credentials = credentialStore.getSavedCredentials()
        val hasRuntimeKey = credentialStore.hasNvidiaNimApiOverride()
        val hasBuildKey = SecretsConfig.hasBuildConfigNvidiaNim
        val voiceEnrolled = voiceEngine.isOwnerVoiceEnrolled()
        val hasSafeWord = credentialStore.hasDeviceSafeWord()
        val patternLen = credentialStore.getDeviceUnlockPattern().size
        val pinLen = credentialStore.getDeviceUnlockPin().length
        val isAssistantDefault = com.example.voice.ZyraxVoiceInteractionService.isAssistantDefault(app)
        val bgWakeReady = JarvisVoiceService.hasBackgroundMicFgsExemption(app)
        val voiceServiceLive = JarvisVoiceService.isServiceRunning
        val onlineNow = OfflineAssistantEngine.isNetworkConnected(app)
        val savedMacros = credentialStore.getVoiceMacros()
        _uiState.update {
            it.copy(
                hasOverlayPermission = overlayOk,
                isScreenHelperEnabled = screenOk,
                accessibilityHealthState = accSnapshot.state,
                accessibilityStatusDetail = accSnapshot.detail,
                accessibilityLastFailure = accSnapshot.lastFailure,
                hasNotificationAccess = notifOk,
                isDefaultDigitalAssistant = isAssistantDefault,
                isBackgroundWakeReady = bgWakeReady,
                isVoiceServiceRunning = voiceServiceLive,
                signupProfile = profile,
                savedCredentials = credentials,
                hasRuntimeNvidiaKeyOverride = hasRuntimeKey,
                hasBuildConfigNvidiaKey = hasBuildKey,
                nvidiaNimKeySource = SecretsConfig.nvidiaNimKeySourceLabel,
                voiceEnrolled = voiceEnrolled,
                hasDeviceSafeWord = hasSafeWord,
                deviceUnlockPatternLength = patternLen,
                deviceUnlockPinLength = pinLen,
                isOnline = onlineNow,
                savedVoiceMacros = savedMacros
            )
        }
    }

    private fun observeOfflineModelsAndConnectivity() {
        viewModelScope.launch {
            offlineModelManager.state.collect { modelsState ->
                _uiState.update { state ->
                    val anyLlmReady = modelsState.lfmModel.stage == ModelInstallStage.INSTALLED ||
                        modelsState.extraPacks.values.any { it.stage == ModelInstallStage.INSTALLED }
                    state.copy(
                        offlineModelsState = modelsState,
                        isLfmOfflineReady = anyLlmReady,
                        isVoskOfflineReady = modelsState.voskSttModel.stage == ModelInstallStage.INSTALLED
                    )
                }
            }
        }
        runCatching {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _uiState.update { it.copy(isOnline = OfflineAssistantEngine.isNetworkConnected(app)) }
                }

                override fun onLost(network: Network) {
                    _uiState.update { it.copy(isOnline = OfflineAssistantEngine.isNetworkConnected(app)) }
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val hasNet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    _uiState.update { it.copy(isOnline = hasNet) }
                }
            }
            networkCallback = cb
            cm.registerDefaultNetworkCallback(cb)
        }
    }

    override fun onCleared() {
        super.onCleared()
        networkCallback?.let { cb ->
            runCatching {
                val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            }
        }
        networkCallback = null
    }

    private fun observeCoordinatorState() {
        viewModelScope.launch {
            combine(
                coordinator.isProcessing,
                coordinator.streamingReply,
                coordinator.autonomousStepStatus,
                coordinator.pendingConfirmationSummary,
                coordinator.taskProgress
            ) { processing, streaming, stepStatus, pendingConfirm, taskProg ->
                Tuple5(processing, streaming, stepStatus, pendingConfirm, taskProg)
            }.collect { (processing, streaming, stepStatus, pendingConfirm, taskProg) ->
                _uiState.update { state ->
                    val orb = voiceEngine.suggestedOrbState(
                        isAiProcessing = processing,
                        hasCriticalAlert = false,
                        taskStage = taskProg.stage
                    )
                    state.copy(
                        isAiProcessing = processing,
                        streamingReply = streaming,
                        autonomousStepStatus = stepStatus,
                        pendingConfirmationSummary = pendingConfirm,
                        taskProgress = taskProg,
                        orbState = orb
                    )
                }
            }
        }
        viewModelScope.launch {
            coordinator.sessionManager.activeMode.collect { mode ->
                _uiState.update { it.copy(activeUiMode = mode) }
            }
        }
        viewModelScope.launch {
            NotificationVaultBridge.notifications.collect { list ->
                _uiState.update { it.copy(unreadNotificationCount = list.size) }
            }
        }
        viewModelScope.launch {
            coordinator.navigationEvents.collect { navTarget ->
                val raw = navTarget.lowercase()
                val tabOverride = raw.substringAfter("hyper_lab:", "").toIntOrNull()
                val section = when {
                    raw == "home" || raw == "dashboard" -> JarvisSection.HOME
                    raw == "zyrax" || raw == "chat" -> JarvisSection.JARVIS
                    raw == "vision" || raw == "vision eyes" || raw == "ar vision" || raw == "scanner" -> JarvisSection.VISION
                    raw == "neural_hub" || raw == "neural hub" || raw == "command center" -> JarvisSection.NEURAL_HUB
                    raw.startsWith("hyper_lab") || raw == "hyper lab" || raw == "binaural" -> JarvisSection.HYPER_LAB
                    raw == "quant" || raw == "crypto" -> JarvisSection.HYPER_LAB
                    raw == "memory_graph" || raw == "memory graph" || raw == "constellation" || raw == "memories" -> JarvisSection.MEMORY_GRAPH
                    raw.startsWith("omni_core") || raw == "omni core" || raw == "omnicore" || raw == "108" -> JarvisSection.OMNI_CORE
                    raw == "vault" || raw == "credentials" || raw == "plugin" -> JarvisSection.VAULT
                    raw == "history" || raw == "activity" -> JarvisSection.HISTORY
                    raw == "settings" -> JarvisSection.SETTINGS
                    else -> JarvisSection.HOME
                }
                val omniTab = when {
                    raw == "omni_core:quant" -> 1
                    raw == "omni_core:security" -> 2
                    raw == "omni_core:life" -> 3
                    else -> null
                }
                if (omniTab != null) {
                    _uiState.update { it.copy(omniCoreInitialTab = omniTab) }
                }
                val resolvedTab = when {
                    tabOverride != null -> tabOverride
                    raw == "quant" || raw == "crypto" -> 4
                    raw == "binaural" -> 2
                    else -> null
                }
                if (resolvedTab != null) {
                    _uiState.update { it.copy(hyperLabInitialTab = resolvedTab) }
                }
                navigateTo(section)
            }
        }
        viewModelScope.launch {
            combine(
                coordinator.hardwareTelemetry,
                coordinator.torchEnabled,
                coordinator.visionAnalysisResult,
                coordinator.isAnalyzingVision
            ) { tel, torch, visionRes, analyzing ->
                Tuple5(tel, torch, visionRes, analyzing, Unit)
            }.collect { (tel, torch, visionRes, analyzing, _) ->
                _uiState.update {
                    it.copy(
                        hardwareTelemetry = tel,
                        torchEnabled = torch,
                        visionAnalysisResult = visionRes,
                        isAnalyzingVision = analyzing
                    )
                }
            }
        }
        viewModelScope.launch {
            coordinator.binauralSynth.state.collect { bin ->
                _uiState.update { it.copy(binauralState = bin) }
            }
        }
        viewModelScope.launch {
            coordinator.acousticMeter.state.collect { ac ->
                _uiState.update { it.copy(acousticState = ac) }
            }
        }
        viewModelScope.launch {
            coordinator.gpsHudSnapshot.collect { gps ->
                _uiState.update { it.copy(gpsHudSnapshot = gps) }
            }
        }
        viewModelScope.launch {
            combine(
                coordinator.councilResult,
                coordinator.isRunningCouncil,
                coordinator.researchDossier,
                coordinator.isRunningResearch,
                coordinator.interpreterResult
            ) { council, runCouncil, dossier, runResearch, interp ->
                Tuple5(council, runCouncil, dossier, runResearch, interp)
            }.collect { (council, runCouncil, dossier, runResearch, interp) ->
                _uiState.update {
                    it.copy(
                        councilResult = council,
                        isRunningCouncil = runCouncil,
                        researchDossier = dossier,
                        isRunningResearch = runResearch,
                        interpreterResult = interp
                    )
                }
            }
        }
        viewModelScope.launch {
            coordinator.isInterpreting.collect { loading ->
                _uiState.update { it.copy(isInterpreting = loading) }
            }
        }
        viewModelScope.launch {
            combine(
                AccessibilityDiagnostics.healthState,
                AccessibilityDiagnostics.statusDetail,
                AccessibilityDiagnostics.lastFailureReason,
                JarvisAccessibilityClient.isConnected
            ) { health, detail, lastFail, connected ->
                val effectiveHealthy = health.isHealthy && connected
                Triple(health, detail, lastFail to effectiveHealthy)
            }.collect { (health, detail, pair) ->
                val (lastFail, healthy) = pair
                _uiState.update {
                    it.copy(
                        isScreenHelperEnabled = healthy,
                        accessibilityHealthState = health,
                        accessibilityStatusDetail = detail,
                        accessibilityLastFailure = lastFail
                    )
                }
            }
        }
        viewModelScope.launch {
            combine(
                coordinator.lastUserPrompt,
                coordinator.aiHudHeadline,
                coordinator.attachedContextLabel
            ) { prompt, aiHeadline, attachLabel ->
                Triple(prompt, aiHeadline, attachLabel)
            }.collect { (prompt, aiHeadline, attachLabel) ->
                _uiState.update {
                    it.copy(
                        lastUserPrompt = prompt,
                        aiHudHeadline = aiHeadline,
                        attachedContextLabel = attachLabel
                    )
                }
            }
        }
    }

    private fun observeLiveHudTelemetryLoop() {
        viewModelScope.launch {
            while (true) {
                JarvisAccessibilityClient.syncDiagnostics(app)
                val (pct, charging) = readBatteryStatus()
                val online = OfflineAssistantEngine.isNetworkConnected(app)
                _uiState.update { state ->
                    state.copy(
                        isOnline = online,
                        batteryPercent = pct,
                        isCharging = charging,
                        hudRotationTick = state.hudRotationTick + 1
                    )
                }
                delay(16_000L)
            }
        }
    }

    private fun readBatteryStatus(): Pair<Int, Boolean> {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val batteryStatus = app.registerReceiver(null, filter)
        val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else 100
        val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }

    private fun observeLearningAndBiometrics() {
        viewModelScope.launch {
            combine(
                localRepo.learnedApps,
                localRepo.learnedWorkflows,
                localRepo.ownerHabits
            ) { apps, workflows, habits ->
                Triple(apps.size, workflows.size, habits.size)
            }.collect { (appsCount, wfCount, habitsCount) ->
                _uiState.update {
                    it.copy(
                        learnedAppsCount = appsCount,
                        learnedWorkflowsCount = wfCount,
                        ownerHabitsCount = habitsCount
                    )
                }
            }
        }

        viewModelScope.launch {
            combine(
                voiceEngine.speakerStatusSummary,
                voiceEngine.lastSpeakerState,
                voiceEngine.speakerConfidence
            ) { summary, matchState, confidence ->
                Triple(summary, matchState, confidence)
            }.collect { (summary, matchState, confidence) ->
                _uiState.update {
                    it.copy(
                        voiceEnrolled = voiceEngine.isOwnerVoiceEnrolled(),
                        speakerStatusSummary = summary,
                        lastSpeakerState = matchState,
                        speakerConfidence = confidence
                    )
                }
            }
        }
    }

    private fun observeVoiceTelemetry() {
        viewModelScope.launch {
            combine(
                voiceEngine.phase,
                voiceEngine.rmsLevel,
                voiceEngine.partialTranscript,
                voiceEngine.statusDetail,
                voiceEngine.bluetoothConnected
            ) { phase, rms, partial, detail, bt ->
                Tuple5(phase, rms, partial, detail, bt)
            }.collect { (_, rms, partial, detail, bt) ->
                _uiState.update { state ->
                    val orb = voiceEngine.suggestedOrbState(
                        isAiProcessing = state.isAiProcessing,
                        hasCriticalAlert = false,
                        taskStage = state.taskProgress.stage
                    )
                    state.copy(
                        orbState = orb,
                        audioLevel = rms,
                        partialVoiceText = partial,
                        voiceStatusDetail = detail,
                        bluetoothAudioReady = bt
                    )
                }
            }
        }

        viewModelScope.launch {
            voiceEngine.isMuted.collect { muted ->
                _uiState.update { it.copy(isMicMuted = muted) }
            }
        }

        viewModelScope.launch {
            voiceEngine.voicePlaybackError.collect { errMsg ->
                _uiState.update { it.copy(snackbarMessage = errMsg) }
            }
        }

        viewModelScope.launch {
            localRepo.latestConversationSummary.collect { summaryEntity ->
                _uiState.update { it.copy(rollingSummary = summaryEntity?.summary.orEmpty()) }
            }
        }

        viewModelScope.launch {
            settings.collect { s ->
                voiceEngine.configureVoice(
                    personality = s.voicePersonality,
                    speed = s.voiceSpeed,
                    useNvidiaMagpie = s.useNvidiaMagpieVoice,
                    allowRoboticFallback = s.allowRoboticLocalTtsFallback,
                    localVoiceId = s.selectedLocalVoiceId,
                    tonePreset = VoiceTonePreset.fromId(s.voiceTonePresetId),
                    preferLocalVoice = s.preferLocalNeuralVoice,
                    kokoroServerUrl = s.kokoroServerUrl
                )
                voiceEngine.setFluToleranceEnabled(s.voiceFluAdaptationEnabled)
                com.example.voice.ContextualWakeDetector.setCustomNicknames(s.customNicknames)
            }
        }
    }

    fun navigateTo(section: JarvisSection) {
        _uiState.update { it.copy(selectedSection = section) }
    }

    fun onAssistTriggered() {
        navigateTo(JarvisSection.JARVIS)
        _uiState.update { it.copy(snackbarMessage = "ZYRAX System Assistant ready, Sir.") }
    }

    fun triggerMicPermissionFromTile() {
        _uiState.update {
            it.copy(
                pendingMicPermissionRequest = it.pendingMicPermissionRequest + 1,
                snackbarMessage = "Allow Microphone so ZYRAX Listen Quick Tile works anywhere."
            )
        }
    }

    fun requestAddQuickSettingsTile(activityOrContext: Context) {
        JarvisQuickListenTileService.requestAddTileToSystem(activityOrContext) { outcomeMsg ->
            _uiState.update { it.copy(snackbarMessage = outcomeMsg) }
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun showStatusSnackbar(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun triggerManualUpdateCheck() {
        _uiState.update {
            it.copy(
                manualUpdateCheckTrigger = it.manualUpdateCheckTrigger + 1,
                snackbarMessage = "Checking GitHub for the latest ZYRAX release..."
            )
        }
    }

    fun toggleMicMute() {
        val mutedNow = voiceEngine.toggleMute()
        _uiState.update {
            it.copy(
                isMicMuted = mutedNow,
                snackbarMessage = if (mutedNow) "Microphone muted, Sir." else "Microphone unmuted, Sir."
            )
        }
    }

    fun switchToMiniOrb() {
        if (!Settings.canDrawOverlays(app)) {
            _uiState.update { it.copy(snackbarMessage = "Grant 'Display over other apps' to switch to Mini Orb.") }
            return
        }
        coordinator.submitQuery("Switch to Mini Orb", fromVoice = false)
    }

    fun onOrbTapped(hasMicPermission: Boolean) {
        if (voiceEngine.isMuted.value) {
            voiceEngine.setMuted(false)
        }
        val currentPhase = voiceEngine.phase.value
        if (currentPhase == VoicePipelinePhase.SPEAKING_RESPONSE) {
            voiceEngine.interruptSpeech()
            return
        }
        if (!hasMicPermission) {
            _uiState.update {
                it.copy(snackbarMessage = "Grant Microphone permission so ZYRAX can listen automatically.")
            }
            return
        }
        voiceEngine.ensureAlwaysListeningStandby()
    }

    fun toggleAlwaysOnVoice(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setWakeWordEnabled(enabled)
            if (enabled) {
                JarvisVoiceService.suppressOrbAutoStart = false
                JarvisVoiceService.start(app, allowFromResumedActivity = true)
                voiceEngine.startAlwaysOnWakeWordLoop()
                localRepo.logAiActivity("VOICE_SERVICE", "Always-on Hey ZYRAX listener enabled")
            } else {
                JarvisVoiceService.stop(app)
                voiceEngine.stopAllListening()
                localRepo.logAiActivity("VOICE_SERVICE", "Always-on Hey ZYRAX listener stopped")
            }
            _uiState.update {
                it.copy(
                    isVoiceServiceRunning = JarvisVoiceService.isServiceRunning,
                    isBackgroundWakeReady = JarvisVoiceService.hasBackgroundMicFgsExemption(app)
                )
            }
            JarvisQuickListenTileService.syncTileState(app)
        }
    }

    fun ensureAlwaysListeningRunning(hasMicPermission: Boolean) {
        if (!hasMicPermission) return
        if (!settings.value.wakeWordEnabled) return
        if (voiceEngine.isMuted.value) return
        val needsService = !JarvisVoiceService.isServiceRunning
        val needsLoop = voiceEngine.phase.value == VoicePipelinePhase.STOPPED
        if (needsService) {
            JarvisVoiceService.suppressOrbAutoStart = false
            JarvisVoiceService.start(app, allowFromResumedActivity = true)
        }
        if (needsLoop) {
            voiceEngine.startAlwaysOnWakeWordLoop()
        }
        _uiState.update {
            it.copy(
                isVoiceServiceRunning = JarvisVoiceService.isServiceRunning,
                isBackgroundWakeReady = JarvisVoiceService.hasBackgroundMicFgsExemption(app)
            )
        }
        JarvisQuickListenTileService.syncTileState(app)
    }

    fun sendUserQuery(rawPrompt: String, fromVoice: Boolean = false) {
        coordinator.submitQuery(rawPrompt, fromVoice = fromVoice)
    }

    fun attachChatDocument(uri: Uri) {
        viewModelScope.launch {
            val (label, content) = withContext(Dispatchers.IO) {
                extractSafAttachment(uri, isVisualMedia = false)
            }
            coordinator.attachFileOrMediaContext(label, content)
            _uiState.update {
                it.copy(snackbarMessage = "Attached \"$label\" — ask ZYRAX about it by voice, Rocky.")
            }
        }
    }

    fun attachChatMedia(uri: Uri) {
        viewModelScope.launch {
            val (label, content, imageBase64) = withContext(Dispatchers.IO) {
                val (lbl, textMeta) = extractSafAttachment(uri, isVisualMedia = true)
                val mime = app.contentResolver.getType(uri).orEmpty()
                val encoded = if (mime.startsWith("image/") || mime.isBlank()) {
                    NextGenCapabilitiesEngine.decodeAndEncodeImageUri(app, uri)
                } else null
                Triple(lbl, textMeta, encoded)
            }
            coordinator.attachFileOrMediaContext(label, content, imageBase64)
            _uiState.update {
                it.copy(
                    snackbarMessage = if (imageBase64 != null) {
                        "Image \"$label\" ready for NVIDIA Vision — ask ZYRAX anything about it!"
                    } else {
                        "Attached media \"$label\" — ask ZYRAX about it anytime."
                    }
                )
            }
        }
    }

    fun clearAttachedContext() {
        coordinator.clearAttachedContext()
    }

    private fun extractSafAttachment(uri: Uri, isVisualMedia: Boolean): Pair<String, String> {
        var displayName = if (isVisualMedia) "Selected Media" else "Selected Document"
        var sizeBytes = -1L
        runCatching {
            app.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        c.getString(nameIdx)?.trim()?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    }
                    if (sizeIdx >= 0) sizeBytes = c.getLong(sizeIdx)
                }
            }
        }
        val mime = app.contentResolver.getType(uri).orEmpty()
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val isTextLike = mime.startsWith("text/") ||
            mime.contains("json") ||
            mime.contains("csv") ||
            mime.contains("xml") ||
            ext in setOf("txt", "md", "csv", "json", "log", "kt", "java", "py", "pine", "js", "ts", "yaml", "yml", "xml", "html", "sql")

        if (isTextLike && !isVisualMedia) {
            val preview = runCatching {
                app.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.bufferedReader(Charsets.UTF_8).use { reader ->
                        val buf = CharArray(3500)
                        val count = reader.read(buf)
                        if (count > 0) String(buf, 0, count) else ""
                    }
                }
            }.getOrNull().orEmpty().trim()
            if (preview.isNotBlank()) {
                return displayName to "MIME: ${mime.ifBlank { "text/plain" }}\nContent:\n$preview"
            }
        }

        val sizeText = if (sizeBytes > 0L) "${(sizeBytes / 1024L).coerceAtLeast(1L)} KB" else "Unknown size"
        val meta = "Filename: $displayName | Type: ${mime.ifBlank { if (isVisualMedia) "media/*" else "application/octet-stream" }} | Size: $sizeText | Source URI: $uri"
        return displayName to meta
    }

    fun openWebsiteInChrome(urlOrSite: String) {
        val trimmed = urlOrSite.trim()
        if (trimmed.isBlank()) return
        val resolved = JarvisSystemAssistant.extractDirectUrlOrDomain(trimmed)
            ?: JarvisSystemAssistant.websiteDirectory[trimmed.lowercase()]
        if (resolved != null) {
            val outcome = JarvisSystemAssistant.openWebsiteInChrome(app, resolved)
            _uiState.update { it.copy(snackbarMessage = outcome.replyText) }
        } else {
            navigateTo(JarvisSection.JARVIS)
            coordinator.submitQuery("Open $trimmed website in Chrome", fromVoice = false)
        }
    }

    // Memory Management
    fun addManualMemory(summary: String, category: String = "preference") {
        val clean = summary.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            localRepo.upsertMemoryFact(category, clean)
            _uiState.update { it.copy(snackbarMessage = "Memory saved, Sir.") }
        }
    }

    fun updateMemory(id: Long, summary: String) {
        if (summary.isBlank()) return
        viewModelScope.launch {
            localRepo.updateMemory(id, summary.trim())
            _uiState.update { it.copy(snackbarMessage = "Memory updated, Sir.") }
        }
    }

    fun buildMemoriesExportText(): String {
        val list = memories.value
        val summary = _uiState.value.rollingSummary
        if (list.isEmpty() && summary.isBlank()) return "Z.Y.R.A.X Memory Vault is currently empty."
        return buildString {
            appendLine("Z.Y.R.A.X Long-Term Memory Export")
            appendLine("====================================")
            if (summary.isNotBlank()) {
                appendLine("Rolling Thread Summary:")
                appendLine(summary)
                appendLine()
            }
            list.forEachIndexed { idx, fact ->
                appendLine("${idx + 1}. [${fact.category}] ${fact.summary}")
            }
        }
    }

    fun deleteMemory(id: Long) = viewModelScope.launch { localRepo.deleteMemory(id) }
    fun clearAllMemories() = viewModelScope.launch { localRepo.clearAllMemories() }
    fun clearConversationSummary() = viewModelScope.launch {
        localRepo.clearConversationSummary()
        _uiState.update { it.copy(snackbarMessage = "Thread summary cleared, Sir.") }
    }
    fun clearChatHistory() = viewModelScope.launch {
        val msgs = localRepo.getAllMessagesSnapshot()
        val existingSummary = localRepo.getLatestConversationSummary()?.summary.orEmpty()
        val archive = com.example.assistant.MemoryConsolidator.buildSessionArchiveSummary(msgs, existingSummary).orEmpty()
        localRepo.clearConversationHistory(archiveSummary = archive.takeIf { it.isNotBlank() })
        _uiState.update {
            it.copy(
                snackbarMessage = if (archive.isNotBlank()) {
                    "Chat cleared — key session context archived for future threads, Sir."
                } else {
                    "Chat history cleared, Sir."
                }
            )
        }
    }

    // Wake Nicknames CRUD
    fun addCustomNickname(nickname: String) = viewModelScope.launch {
        val clean = nickname.trim()
        if (clean.length < 2) {
            _uiState.update { it.copy(snackbarMessage = "Enter a nickname of at least 2 characters, Sir.") }
            return@launch
        }
        prefsRepo.addCustomNickname(clean)
        _uiState.update { it.copy(snackbarMessage = "Added wake nickname \"$clean\", Sir.") }
    }

    fun updateCustomNickname(oldNickname: String, newNickname: String) = viewModelScope.launch {
        val clean = newNickname.trim()
        if (clean.length < 2) {
            _uiState.update { it.copy(snackbarMessage = "Enter a nickname of at least 2 characters, Sir.") }
            return@launch
        }
        prefsRepo.updateCustomNickname(oldNickname, clean)
        _uiState.update { it.copy(snackbarMessage = "Updated nickname \"$oldNickname\" to \"$clean\", Sir.") }
    }

    fun removeCustomNickname(nickname: String) = viewModelScope.launch {
        prefsRepo.removeCustomNickname(nickname)
        _uiState.update { it.copy(snackbarMessage = "Removed nickname \"$nickname\", Sir.") }
    }

    fun resetDefaultNicknames() = viewModelScope.launch {
        prefsRepo.resetDefaultNicknames()
        _uiState.update { it.copy(snackbarMessage = "Restored default wake nicknames, Sir.") }
    }

    // Settings updates
    fun updateModelId(id: String) = viewModelScope.launch { prefsRepo.updateModelId(id) }
    fun updateVoicePersonality(p: VoicePersonality) = viewModelScope.launch { prefsRepo.updateVoicePersonality(p) }
    fun updateVoiceSpeed(speed: Float) = viewModelScope.launch { prefsRepo.updateVoiceSpeed(speed) }
    fun setVoiceOutputEnabled(enabled: Boolean) = viewModelScope.launch { prefsRepo.setVoiceOutputEnabled(enabled) }
    fun setUseNvidiaMagpieVoice(enabled: Boolean) = viewModelScope.launch { prefsRepo.setUseNvidiaMagpieVoice(enabled) }
    fun setAllowRoboticLocalTtsFallback(enabled: Boolean) = viewModelScope.launch { prefsRepo.setAllowRoboticLocalTtsFallback(enabled) }
    fun setMemoryEnabled(enabled: Boolean) = viewModelScope.launch { prefsRepo.setMemoryEnabled(enabled) }
    fun setHighContrastHud(enabled: Boolean) = viewModelScope.launch { prefsRepo.setHighContrastHud(enabled) }
    fun setOrbInactivityTimeoutSeconds(seconds: Int) = viewModelScope.launch {
        prefsRepo.setOrbInactivityTimeoutSeconds(seconds)
    }

    fun setFloatingOrbEnabled(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setFloatingOrbEnabled(enabled)
        if (!enabled) {
            coordinator.manualOrbPinned = false
            JarvisFloatingOrbService.stop(app)
        }
    }

    fun launchFloatingOrbNow() {
        if (!Settings.canDrawOverlays(app)) {
            _uiState.update { it.copy(snackbarMessage = "Grant 'Display over other apps' to launch the floating orb.") }
            return
        }
        coordinator.manualOrbPinned = true
        JarvisFloatingOrbService.start(
            app,
            expandBubble = true,
            startListening = false
        )
        _uiState.update { it.copy(snackbarMessage = "Voice-first floating orb launched over screen.") }
    }

    fun setShowTapIndicator(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setShowTapIndicator(enabled)
    }

    fun setShowHighlightIndicator(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setShowHighlightIndicator(enabled)
    }

    fun setShowScrollIndicator(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setShowScrollIndicator(enabled)
    }

    fun setVoiceBiometricLockEnabled(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setVoiceBiometricLockEnabled(enabled)
    }

    fun setVoiceFluAdaptationEnabled(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setVoiceFluAdaptationEnabled(enabled)
        voiceEngine.setFluToleranceEnabled(enabled)
    }

    fun setAutoLearnDeviceDaily(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setAutoLearnDeviceDaily(enabled)
    }

    fun setFuturisticHudMode(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setFuturisticHudMode(enabled)
    }

    fun setKeepScreenAwakeWhileActive(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setKeepScreenAwakeWhileActive(enabled)
    }

    fun setDeviceUnlockEnabled(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setDeviceUnlockEnabled(enabled)
    }

    fun saveDeviceUnlockSafeWord(safeWord: String) {
        val clean = safeWord.trim()
        if (clean.length < 2) {
            _uiState.update { it.copy(snackbarMessage = "Enter a Safe Word of at least 2 characters, Sir.") }
            return
        }
        credentialStore.saveDeviceSafeWord(clean)
        _uiState.update {
            it.copy(
                hasDeviceSafeWord = true,
                snackbarMessage = "Device Safe Word encrypted & saved locally, Sir."
            )
        }
    }

    fun saveDeviceUnlockPattern(dots: List<Int>) {
        if (dots.size < 4 || dots.any { it !in 1..9 }) {
            _uiState.update { it.copy(snackbarMessage = "Connect at least 4 dots for your unlock pattern, Sir.") }
            return
        }
        credentialStore.saveDeviceUnlockPattern(dots)
        _uiState.update {
            it.copy(
                deviceUnlockPatternLength = dots.size,
                snackbarMessage = "Unlock pattern (${dots.size} dots) encrypted & saved locally, Sir."
            )
        }
    }

    fun saveDeviceUnlockPin(pin: String) {
        val digits = pin.filter { it.isDigit() }
        if (digits.length !in 4..12) {
            _uiState.update { it.copy(snackbarMessage = "Enter a numeric Device Unlock PIN (4-12 digits), Rocky.") }
            return
        }
        credentialStore.saveDeviceUnlockPin(digits)
        _uiState.update {
            it.copy(
                deviceUnlockPinLength = digits.length,
                snackbarMessage = "Device Unlock PIN (${digits.length} digits) encrypted & saved locally, Rocky."
            )
        }
    }

    fun clearDeviceUnlockCredentials() {
        credentialStore.clearDeviceUnlockCredentials()
        viewModelScope.launch { prefsRepo.setDeviceUnlockEnabled(false) }
        _uiState.update {
            it.copy(
                hasDeviceSafeWord = false,
                deviceUnlockPatternLength = 0,
                deviceUnlockPinLength = 0,
                snackbarMessage = "Saved unlock Safe Word, PIN, and pattern cleared from Keystore."
            )
        }
    }

    fun enrollOwnerVoice() {
        if (!voiceEngine.hasMicPermission()) {
            _uiState.update { it.copy(snackbarMessage = "Microphone permission is required to enroll your Voice ID, Sir.") }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(voiceEnrollmentProgress = "Preparing 3-phrase Voice ID capture...")
            }
            val result = voiceEngine.enrollOwnerVoiceProfile { step, phrase ->
                _uiState.update {
                    it.copy(voiceEnrollmentProgress = "Sample $step/3 — Say: \"$phrase\"")
                }
            }
            result.fold(
                onSuccess = { profile ->
                    localRepo.logAiActivity(
                        "VOICE_ID",
                        "Owner Voice ID enrolled (${profile.sampleCount} samples, baseline ${profile.baselinePitchHz.toInt()}Hz)"
                    )
                    _uiState.update {
                        it.copy(
                            voiceEnrolled = true,
                            voiceEnrollmentProgress = null,
                            snackbarMessage = "Owner Voice ID locked to you, Sir (with flu/vocal-shift adaptation active)."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            voiceEnrollmentProgress = null,
                            snackbarMessage = err.message ?: "Voice enrollment failed — please try again, Sir."
                        )
                    }
                }
            )
        }
    }

    fun verifyOwnerVoiceNow() {
        if (!voiceEngine.hasMicPermission()) {
            _uiState.update { it.copy(snackbarMessage = "Grant Microphone permission to verify your voice, Sir.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(voiceEnrollmentProgress = "Speak a short sentence now to verify...") }
            val result = voiceEngine.verifyOwnerVoiceBurst(durationMs = 2200L)
            _uiState.update {
                it.copy(
                    voiceEnrollmentProgress = null,
                    snackbarMessage = result.detailMessage
                )
            }
        }
    }

    fun clearOwnerVoice() {
        voiceEngine.clearOwnerVoiceProfile()
        _uiState.update {
            it.copy(
                voiceEnrolled = false,
                voiceEnrollmentProgress = null,
                snackbarMessage = "Owner Voice ID cleared from device vault."
            )
        }
    }

    fun studyDeviceNow() {
        viewModelScope.launch {
            _uiState.update { it.copy(snackbarMessage = "Studying installed apps, screen controls, and daily habits...") }
            val report = deviceLearningEngine.studyDeviceNow(force = true)
            _uiState.update { it.copy(snackbarMessage = report.summaryMessage) }
        }
    }

    fun abortAutonomousTasks() {
        coordinator.abortAllPendingActions()
        _uiState.update { it.copy(snackbarMessage = "All active ZYRAX screen actions aborted, Sir.") }
    }

    fun cycleHudHeadline() {
        _uiState.update {
            it.copy(
                aiHudHeadline = null,
                hudRotationTick = it.hudRotationTick + 1
            )
        }
    }

    fun triggerOrScheduleSuggestion(suggestion: FuturisticMissionSuggestion) {
        coordinator.triggerOrScheduleSuggestion(suggestion)
    }

    fun runAutomationNow(task: ScheduledAutomationEntity) {
        _uiState.update { it.copy(snackbarMessage = "Running \"${task.title}\" now, Sir.") }
        coordinator.submitQuery(task.commandPrompt, fromVoice = false)
    }

    fun toggleAutomation(id: Long, enabled: Boolean) {
        coordinator.toggleScheduledAutomation(id, enabled)
    }

    fun deleteAutomation(id: Long) {
        coordinator.deleteScheduledAutomation(id)
        _uiState.update { it.copy(snackbarMessage = "Scheduled automation removed, Sir.") }
    }

    fun saveSignupProfile(profile: SecureCredentialStore.SignupProfile) {
        credentialStore.saveSignupProfile(profile)
        _uiState.update {
            it.copy(
                signupProfile = profile,
                snackbarMessage = "Personal profile encrypted & saved locally on device."
            )
        }
    }

    fun saveSiteCredential(
        serviceName: String,
        websiteOrApp: String,
        usernameOrEmail: String,
        password: String,
        notes: String
    ) {
        if (serviceName.isBlank() || usernameOrEmail.isBlank() || password.isBlank()) {
            _uiState.update { it.copy(snackbarMessage = "Enter Service Name, Login/Email, and Password.") }
            return
        }
        val updated = credentialStore.upsertSavedCredential(
            SecureCredentialStore.SavedCredentialEntry(
                serviceName = serviceName,
                websiteOrApp = websiteOrApp,
                usernameOrEmail = usernameOrEmail,
                password = password,
                notes = notes
            )
        )
        _uiState.update {
            it.copy(
                savedCredentials = updated,
                snackbarMessage = "Encrypted login for ${serviceName.trim()} saved."
            )
        }
    }

    fun deleteSiteCredential(id: String) {
        val updated = credentialStore.deleteSavedCredential(id)
        _uiState.update {
            it.copy(
                savedCredentials = updated,
                snackbarMessage = "Saved login removed from vault."
            )
        }
    }

    fun openAndSignInWithCredential(entry: SecureCredentialStore.SavedCredentialEntry) {
        val target = entry.websiteOrApp.ifBlank { entry.serviceName }
        coordinator.submitQuery("Sign me in to $target with my permission", fromVoice = false)
    }

    fun saveNvidiaNimKey(rawKey: String) {
        val saved = credentialStore.saveNvidiaNimApiOverride(rawKey)
        if (!saved) {
            _uiState.update {
                it.copy(snackbarMessage = "Enter a valid NVIDIA NIM API key (starts with nvapi-...), Sir.")
            }
            return
        }
        _uiState.update {
            it.copy(
                hasRuntimeNvidiaKeyOverride = true,
                nvidiaNimKeySource = SecretsConfig.nvidiaNimKeySourceLabel,
                nimReachable = null,
                diagnosticResult = null,
                snackbarMessage = "NVIDIA NIM API key saved — scanning available models..."
            )
        }
        refreshApiStatuses()
        scanAndAutoSelectBestModel(autoTriggered = true)
    }

    fun scanAndAutoSelectBestModel(autoTriggered: Boolean = false) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isScanningModels = true,
                    modelScanSummary = "Scanning available models via your API key..."
                )
            }
            val result = nimClient.scanModelsAndPickBest()
            val best = result.bestModelId
            if (result.isSuccess && best != null) {
                prefsRepo.updateModelId(best)
                runCatching {
                    localRepo.logAiActivity(
                        "MODEL_SCAN",
                        "Scanned ${result.models.size}/${result.totalRawCount} models (${result.latencyMs}ms) • Auto-selected $best"
                    )
                }
                _uiState.update {
                    it.copy(
                        isScanningModels = false,
                        scannedModels = result.models,
                        nimReachable = true,
                        modelScanSummary = "Found ${result.models.size} chat models (${result.latencyMs}ms). Auto-selected best: $best",
                        snackbarMessage = "Best model auto-selected: $best"
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isScanningModels = false,
                        nimReachable = false,
                        modelScanSummary = result.errorMessage ?: "Model scan failed.",
                        snackbarMessage = if (autoTriggered) {
                            "Key saved, but model scan failed: ${result.errorMessage ?: "check key"}"
                        } else {
                            result.errorMessage ?: "Model scan failed."
                        }
                    )
                }
            }
        }
    }

    fun refreshInstalledVoices() {
        voiceEngine.refreshLocalVoices()
        _uiState.update { it.copy(snackbarMessage = "Refreshed installed human-like voices.") }
    }

    fun selectLocalVoice(voiceId: String) = viewModelScope.launch {
        prefsRepo.setSelectedLocalVoiceId(voiceId)
        voiceEngine.refreshLocalVoices()
    }

    fun saveKokoroServerUrl(url: String) = viewModelScope.launch {
        val cleaned = url.trim().trimEnd('/')
        prefsRepo.setKokoroServerUrl(cleaned)
        _uiState.update {
            it.copy(
                snackbarMessage = if (cleaned.isBlank()) {
                    "Kokoro-82M server URL cleared. Free Edge Neural voices stay active."
                } else {
                    "Saved Kokoro-82M server URL."
                }
            )
        }
    }

    fun testKokoroServerUrl(url: String) = viewModelScope.launch {
        val cleaned = url.trim().trimEnd('/')
        _uiState.update { it.copy(snackbarMessage = "Testing Kokoro-82M server...") }
        val (ok, message) = voiceEngine.testKokoroEndpoint(cleaned)
        if (ok) prefsRepo.setKokoroServerUrl(cleaned)
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun previewLocalVoice(voiceId: String) {
        if (voiceEngine.isMediaVolumeZero()) {
            _uiState.update { it.copy(snackbarMessage = "Your media volume is 0 — raise volume to hear voice preview.") }
            return
        }
        voiceEngine.previewSpecificLocalVoice(voiceId)
    }

    fun selectVoiceTonePreset(presetId: String) = viewModelScope.launch {
        prefsRepo.setVoiceTonePresetId(presetId)
    }

    fun setPreferLocalNeuralVoice(prefer: Boolean) = viewModelScope.launch {
        prefsRepo.setPreferLocalNeuralVoice(prefer)
        if (prefer) voiceEngine.refreshLocalVoices()
    }

    fun setAnnounceIncomingCalls(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setAnnounceIncomingCalls(enabled)
    }

    fun setAutoTrackActivityHistory(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setAutoTrackActivityHistory(enabled)
    }

    fun clearActivityHistory() = viewModelScope.launch {
        localRepo.clearAiActivity()
        _uiState.update { it.copy(snackbarMessage = "Activity history cleared.") }
    }

    fun repeatHistoryEntry(detail: String) {
        val cleaned = detail.trim()
        if (cleaned.isNotBlank()) {
            coordinator.submitQuery(cleaned, fromVoice = false)
            navigateTo(JarvisSection.JARVIS)
        }
    }

    fun clearNvidiaNimKeyOverride() {
        credentialStore.clearNvidiaNimApiOverride()
        _uiState.update {
            it.copy(
                hasRuntimeNvidiaKeyOverride = false,
                nvidiaNimKeySource = SecretsConfig.nvidiaNimKeySourceLabel,
                nimReachable = null,
                diagnosticResult = null,
                snackbarMessage = if (SecretsConfig.hasBuildConfigNvidiaNim) {
                    "Cleared custom key — reverted to APK Build Secret."
                } else {
                    "Cleared saved NVIDIA NIM API key from Keystore."
                }
            )
        }
        refreshApiStatuses()
    }

    fun setAutoOfflineSwitchEnabled(enabled: Boolean) = viewModelScope.launch {
        prefsRepo.setAutoOfflineSwitchEnabled(enabled)
    }

    fun downloadLfmOfflineModel() {
        offlineModelManager.downloadLfmModel()
        _uiState.update { it.copy(snackbarMessage = "Downloading LFM2.5 1.2B offline model (~731 MB)...") }
    }

    fun cancelLfmDownload() {
        offlineModelManager.cancelLfmDownload()
        _uiState.update { it.copy(snackbarMessage = "Paused LFM2.5 1.2B download.") }
    }

    fun deleteLfmOfflineModel() {
        viewModelScope.launch {
            localLfmEngine.unloadModel()
            offlineModelManager.deleteLfmModel()
            _uiState.update { it.copy(snackbarMessage = "Removed LFM2.5 1.2B offline model from device.") }
        }
    }

    fun downloadVoskOfflineModel() {
        offlineModelManager.downloadVoskSttModel()
        _uiState.update { it.copy(snackbarMessage = "Downloading Vosk offline voice recognition (~41 MB)...") }
    }

    fun cancelVoskDownload() {
        offlineModelManager.cancelVoskDownload()
        _uiState.update { it.copy(snackbarMessage = "Cancelled offline voice download.") }
    }

    fun deleteVoskOfflineModel() {
        offlineModelManager.deleteVoskSttModel()
        _uiState.update { it.copy(snackbarMessage = "Removed offline voice recognition model from device.") }
    }

    fun downloadStarterNeuralCore() {
        offlineModelManager.downloadStarterNeuralCore()
        _uiState.update {
            it.copy(snackbarMessage = "Installing 772MB+ Offline Neural Core (LFM2.5 1.2B + Vosk STT)...")
        }
    }

    fun downloadExtraPack(packId: String) {
        val spec = OfflineModelManager.EXTRA_GGUF_PACKS.firstOrNull { it.id == packId } ?: return
        offlineModelManager.downloadExtraPack(packId)
        _uiState.update { it.copy(snackbarMessage = "Downloading ${spec.displayName}...") }
    }

    fun cancelExtraPack(packId: String) {
        offlineModelManager.cancelExtraPack(packId)
        _uiState.update { it.copy(snackbarMessage = "Paused neural pack download.") }
    }

    fun deleteExtraPack(packId: String) {
        viewModelScope.launch {
            localLfmEngine.unloadModel()
            offlineModelManager.deleteExtraPack(packId)
            _uiState.update { it.copy(snackbarMessage = "Removed neural pack from device.") }
        }
    }

    fun setActiveOfflineBrain(packId: String) = viewModelScope.launch {
        localLfmEngine.unloadModel()
        prefsRepo.setActiveOfflineBrainId(packId)
        _uiState.update { it.copy(snackbarMessage = "Active local neural brain updated, Rocky.") }
    }

    fun setCognitiveMode(mode: ZyraxCognitiveMode) = viewModelScope.launch {
        prefsRepo.setCognitiveModeId(mode.id)
        _uiState.update { it.copy(snackbarMessage = "Copilot switched to ${mode.label}, Rocky.") }
    }

    fun refreshHardwareTelemetry() {
        coordinator.refreshHardwareTelemetry()
    }

    fun toggleFlashlight(mode: String = "toggle") {
        coordinator.toggleFlashlightDirect(mode)
    }

    fun analyzeVisionCapture(bitmap: Bitmap, prompt: String) {
        coordinator.analyzeCameraVisionCapture(bitmap, prompt)
    }

    fun analyzeVisionImageUri(uri: Uri, prompt: String) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                app.contentResolver.openInputStream(uri)?.use { stream ->
                    android.graphics.BitmapFactory.decodeStream(stream)
                }
            }
            if (bmp != null) {
                coordinator.analyzeCameraVisionCapture(bmp, prompt)
            } else {
                _uiState.update { it.copy(snackbarMessage = "Couldn't decode that photo, Rocky.") }
            }
        }
    }

    fun saveVoiceMacro(trigger: String, steps: String) {
        val cleanTrigger = trigger.trim()
        val cleanSteps = steps.trim()
        if (cleanTrigger.length < 2 || cleanSteps.isBlank()) return
        credentialStore.saveVoiceMacro(cleanTrigger, cleanSteps)
        _uiState.update {
            it.copy(
                savedVoiceMacros = credentialStore.getVoiceMacros(),
                snackbarMessage = "Saved routine \"$cleanTrigger\", Rocky."
            )
        }
    }

    fun deleteVoiceMacro(idOrTrigger: String) {
        credentialStore.deleteVoiceMacro(idOrTrigger)
        _uiState.update {
            it.copy(
                savedVoiceMacros = credentialStore.getVoiceMacros(),
                snackbarMessage = "Removed voice routine."
            )
        }
    }

    fun runVoiceMacro(macro: SecureCredentialStore.VoiceMacroEntry) {
        coordinator.submitQuery(macro.triggerPhrase, fromVoice = false)
    }

    fun previewJarvisVoice() {
        val current = settings.value
        voiceEngine.configureVoice(
            personality = current.voicePersonality,
            speed = current.voiceSpeed,
            useNvidiaMagpie = current.useNvidiaMagpieVoice,
            allowRoboticFallback = current.allowRoboticLocalTtsFallback,
            localVoiceId = current.selectedLocalVoiceId,
            tonePreset = VoiceTonePreset.fromId(current.voiceTonePresetId),
            preferLocalVoice = current.preferLocalNeuralVoice,
            kokoroServerUrl = current.kokoroServerUrl
        )
        if (voiceEngine.isMediaVolumeZero()) {
            _uiState.update { it.copy(snackbarMessage = "Your device media volume is at 0 — turn volume up to hear ZYRAX.") }
            return
        }
        if (current.preferLocalNeuralVoice || !SecretsConfig.hasNvidiaNim) {
            val previewId = current.selectedLocalVoiceId.ifBlank {
                com.example.voice.NeuralVoiceCatalog.DEFAULT_FREE_VOICE_ID
            }
            voiceEngine.previewSpecificLocalVoice(previewId)
            return
        }
        voiceEngine.speak(
            "Hey Rocky, my voice systems are online and ready whenever you call.",
            followUpListen = false
        )
    }

    fun testNvidiaNimConnection() {
        viewModelScope.launch {
            _uiState.update { it.copy(diagnosticResult = "Testing NVIDIA NIM AI & Magpie Neural Voice...") }
            val (nimOk, nimMsg) = nimClient.testConnection(settings.value.selectedModelId)
            val (ttsOk, ttsMsg) = magpieTtsClient.testTtsConnection(settings.value.voicePersonality)

            _uiState.update {
                it.copy(
                    nimReachable = nimOk,
                    diagnosticResult = buildString {
                        appendLine("NVIDIA NIM AI: ${if (nimOk) "OK" else "FAIL"} ($nimMsg)")
                        append("NVIDIA Magpie Voice: ${if (ttsOk) "OK" else "FAIL"} ($ttsMsg)")
                    }
                )
            }
            refreshApiStatuses()
        }
    }

    fun refreshApiStatuses() {
        val state = _uiState.value
        val source = SecretsConfig.nvidiaNimKeySourceLabel
        val statuses = listOf(
            ApiIntegrationStatus(
                id = "nvidia_nim",
                name = "NVIDIA NIM AI & Magpie Voice",
                configured = SecretsConfig.hasNvidiaNim,
                reachable = state.nimReachable,
                statusText = when {
                    SecretsConfig.hasNvidiaNim -> "Configured ($source)"
                    else -> "Missing Key — enter below or set GitHub Secret"
                },
                obtainGuide = "Save your NVIDIA NIM key above inside Settings (persists encrypted across GitHub APK updates), or set NVIDIA_NIM_API_KEY in AI Studio / GitHub Repo Actions Secrets.",
                secretKeys = listOf("NVIDIA_NIM_API_KEY")
            )
        )
        _uiState.update {
            it.copy(
                apiStatuses = statuses,
                nvidiaNimKeySource = source,
                hasRuntimeNvidiaKeyOverride = SecretsConfig.hasRuntimeNvidiaNimOverride,
                hasBuildConfigNvidiaKey = SecretsConfig.hasBuildConfigNvidiaNim
            )
        }
    }

    fun openPluginConnectDialog(plugin: PluginDefinition) {
        _uiState.update {
            it.copy(
                activePluginConnectTarget = plugin,
                pluginVerifyStatus = null,
                isVerifyingPlugin = false
            )
        }
    }

    fun dismissPluginConnectDialog() {
        _uiState.update {
            it.copy(
                activePluginConnectTarget = null,
                pluginVerifyStatus = null,
                isVerifyingPlugin = false
            )
        }
    }

    fun verifyPluginConnection(
        plugin: PluginDefinition,
        accountLabel: String,
        apiToken: String,
        endpointUrl: String,
        httpMethod: String = plugin.defaultHttpMethod,
        authHeaderName: String = plugin.defaultAuthHeaderName,
        authPrefix: String = plugin.defaultAuthPrefix,
        customHeadersJson: String = "",
        bodyTemplate: String = plugin.defaultBodyTemplate
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isVerifyingPlugin = true, pluginVerifyStatus = "Testing ${plugin.name} connection...") }
            val tempCfg = ConnectedPluginConfig(
                pluginId = plugin.id,
                accountLabel = accountLabel.trim(),
                apiToken = apiToken.trim(),
                endpointUrl = endpointUrl.trim(),
                httpMethod = httpMethod.trim().ifBlank { plugin.defaultHttpMethod },
                authHeaderName = authHeaderName.trim().ifBlank { plugin.defaultAuthHeaderName },
                authPrefix = authPrefix.trim(),
                customHeadersJson = customHeadersJson.trim(),
                bodyTemplate = bodyTemplate.trim()
            )
            val (_, msg) = pluginEngine.verifyConnection(plugin, tempCfg)
            _uiState.update { it.copy(isVerifyingPlugin = false, pluginVerifyStatus = msg) }
        }
    }

    fun quickTogglePlugin(plugin: PluginDefinition) {
        if (pluginRepo.isConnected(plugin.id)) {
            disconnectPlugin(plugin.id)
        } else {
            pluginRepo.quickConnectPlugin(plugin, com.example.plugins.PluginConnectionMode.INSTANT_PUBLIC)
            viewModelScope.launch {
                localRepo.logAiActivity("PLUGIN_CONNECT", "1-tap connected ${plugin.name}")
            }
            _uiState.update {
                it.copy(
                    activePluginConnectTarget = null,
                    pluginVerifyStatus = null,
                    isVerifyingPlugin = false,
                    snackbarMessage = "${plugin.name} connected in 1 tap, Rocky."
                )
            }
        }
    }

    fun connectPluginViaAppBridge(plugin: PluginDefinition) {
        pluginRepo.quickConnectPlugin(
            plugin = plugin,
            mode = com.example.plugins.PluginConnectionMode.APP_BRIDGE,
            accountLabel = "Phone App Bridge"
        )
        viewModelScope.launch {
            localRepo.logAiActivity("PLUGIN_CONNECT", "Connected ${plugin.name} via Phone App Bridge")
        }
        _uiState.update {
            it.copy(
                activePluginConnectTarget = null,
                pluginVerifyStatus = null,
                isVerifyingPlugin = false,
                snackbarMessage = "${plugin.name} connected via Phone App Bridge — ready by voice, Rocky."
            )
        }
    }

    fun connectPlugin(
        plugin: PluginDefinition,
        accountLabel: String,
        apiToken: String,
        endpointUrl: String,
        httpMethod: String = plugin.defaultHttpMethod,
        authHeaderName: String = plugin.defaultAuthHeaderName,
        authPrefix: String = plugin.defaultAuthPrefix,
        customHeadersJson: String = "",
        bodyTemplate: String = plugin.defaultBodyTemplate
    ) {
        val cleanToken = apiToken.trim()
        val cleanEndpoint = endpointUrl.trim().ifBlank { plugin.defaultEndpointUrl }
        if (cleanToken.isBlank() && cleanEndpoint.isBlank()) {
            _uiState.update { it.copy(snackbarMessage = "Enter a token or tap Connect via Phone App for ${plugin.name}.") }
            return
        }
        val mode = when (plugin.connectionMode) {
            com.example.plugins.PluginConnectionMode.INSTANT_PUBLIC,
            com.example.plugins.PluginConnectionMode.APP_BRIDGE -> com.example.plugins.PluginConnectionMode.TOKEN_OR_KEY
            else -> plugin.connectionMode
        }
        pluginRepo.saveConnection(
            ConnectedPluginConfig(
                pluginId = plugin.id,
                accountLabel = accountLabel.trim(),
                apiToken = cleanToken,
                endpointUrl = cleanEndpoint,
                httpMethod = httpMethod.trim().ifBlank { plugin.defaultHttpMethod },
                authHeaderName = authHeaderName.trim().ifBlank { plugin.defaultAuthHeaderName },
                authPrefix = authPrefix.trim(),
                customHeadersJson = customHeadersJson.trim(),
                bodyTemplate = bodyTemplate.trim(),
                connectionMode = mode
            )
        )
        viewModelScope.launch {
            localRepo.logAiActivity("PLUGIN_CONNECT", "Connected ${plugin.name} connector")
        }
        _uiState.update {
            it.copy(
                activePluginConnectTarget = null,
                pluginVerifyStatus = null,
                isVerifyingPlugin = false,
                snackbarMessage = "${plugin.name} connected & encrypted in Keystore, Rocky."
            )
        }
    }

    fun disconnectPlugin(pluginId: String) {
        val name = pluginRepo.findPluginById(pluginId)?.name ?: pluginId
        pluginRepo.disconnectPlugin(pluginId)
        _uiState.update {
            it.copy(
                activePluginConnectTarget = null,
                pluginVerifyStatus = null,
                snackbarMessage = "Disconnected $name connector."
            )
        }
    }

    fun addCustomPlugin(
        name: String,
        description: String,
        endpointUrl: String,
        apiToken: String,
        accountLabel: String,
        authType: PluginAuthType,
        httpMethod: String = "POST",
        authHeaderName: String = "Authorization",
        authPrefix: String = "Bearer",
        customHeadersJson: String = "",
        bodyTemplate: String = ""
    ) {
        val created = pluginRepo.addCustomPlugin(
            name = name,
            description = description,
            endpointUrl = endpointUrl,
            apiToken = apiToken,
            accountLabel = accountLabel,
            authType = authType,
            httpMethod = httpMethod,
            authHeaderName = authHeaderName,
            authPrefix = authPrefix,
            customHeadersJson = customHeadersJson,
            bodyTemplate = bodyTemplate
        )
        _uiState.update {
            it.copy(snackbarMessage = "Added custom endpoint \"${created.name}\", Sir.")
        }
    }

    fun removeCustomPlugin(pluginId: String) {
        pluginRepo.removeCustomPlugin(pluginId)
        _uiState.update { it.copy(snackbarMessage = "Removed custom plugin, Sir.") }
    }

    fun openHyperLab(tabIndex: Int = 0) {
        _uiState.update { it.copy(hyperLabInitialTab = tabIndex, selectedSection = JarvisSection.HYPER_LAB) }
    }

    fun runCouncilDebate(question: String) = coordinator.runCouncilDebateAsync(question)
    fun runDeepResearch(topic: String) = coordinator.runDeepResearchAsync(topic)
    fun runInterpreter(phrase: String, targetLanguage: String) = coordinator.runInterpreterAsync(phrase, targetLanguage)
    fun startBinauralSynth(preset: BinauralPreset, minutes: Int) = coordinator.binauralSynth.start(preset, minutes)
    fun stopBinauralSynth() = coordinator.binauralSynth.stop()
    fun toggleAcousticMeter() = coordinator.toggleAcousticMeter()
    fun refreshGpsHud() = coordinator.refreshGpsHudAsync()

    fun downloadQuantAndReasoningPack() {
        offlineModelManager.downloadQuantAndReasoningPack()
        _uiState.update { it.copy(snackbarMessage = "Downloading 2.1GB+ Quant & DeepSeek-R1 Neural Pack...") }
    }

    fun addMemoryFact(category: String, summary: String) {
        viewModelScope.launch {
            localRepo.upsertMemoryFact(category, summary)
            _uiState.update { it.copy(snackbarMessage = "Saved fact to ZYRAX memory graph.") }
        }
    }

    fun deleteMemoryFact(id: Long) {
        viewModelScope.launch {
            localRepo.deleteMemory(id)
            _uiState.update { it.copy(snackbarMessage = "Removed fact from memory.") }
        }
    }

    fun createScheduledMission(title: String, commandPrompt: String, delayMinutes: Int, repeatDaily: Boolean) {
        viewModelScope.launch {
            val triggerAt = System.currentTimeMillis() + (delayMinutes.coerceAtLeast(1) * 60_000L)
            val entity = ScheduledAutomationEntity(
                title = title,
                commandPrompt = commandPrompt,
                triggerAtMs = triggerAt,
                repeatDaily = repeatDaily,
                isEnabled = true
            )
            val id = localRepo.upsertScheduledAutomation(entity)
            ScheduledAutomationEngine.scheduleAlarm(app, entity.copy(id = id))
            localRepo.logAiActivity("SCHEDULE_TASK", "Scheduled '$title' in ${delayMinutes}m")
            _uiState.update { it.copy(snackbarMessage = "Scheduled mission '$title' in ${delayMinutes}m.") }
        }
    }

    fun toggleScheduledMission(id: Long, enabled: Boolean) {
        viewModelScope.launch {
            localRepo.setScheduledAutomationEnabled(id, enabled)
            val task = localRepo.getScheduledAutomationById(id)
            if (task != null) {
                if (enabled) ScheduledAutomationEngine.scheduleAlarm(app, task.copy(isEnabled = true))
                else ScheduledAutomationEngine.cancelAlarm(app, id)
            }
        }
    }

    fun deleteScheduledMission(id: Long) {
        viewModelScope.launch {
            ScheduledAutomationEngine.cancelAlarm(app, id)
            localRepo.deleteScheduledAutomation(id)
            _uiState.update { it.copy(snackbarMessage = "Deleted scheduled mission.") }
        }
    }

    fun openOmniCore(tabIndex: Int = 0) {
        _uiState.update { it.copy(omniCoreInitialTab = tabIndex.coerceIn(0, 4)) }
        navigateTo(JarvisSection.OMNI_CORE)
    }

    fun showToastMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    private data class Tuple5<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
}
