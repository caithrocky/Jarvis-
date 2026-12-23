package com.example.voice

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.example.assistant.OfflineAssistantEngine
import com.example.assistant.OfflineModelManager
import com.example.data.remote.NvidiaMagpieTtsClient
import com.example.data.remote.SynthesizedAudio
import com.example.domain.model.OrbState
import com.example.domain.model.TaskStage
import com.example.domain.model.VoicePersonality
import com.example.security.SecretsConfig
import com.example.security.SecureCredentialStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.sqrt

enum class VoicePipelinePhase {
    STOPPED,
    WAKE_WORD_STANDBY,
    ACTIVE_COMMAND_CAPTURE,
    SPEAKING_RESPONSE
}

class JarvisVoiceEngine(
    private val context: Context,
    private val magpieTtsClient: NvidiaMagpieTtsClient? = null,
    private val credentialStore: SecureCredentialStore? = null,
    private val offlineModelManager: OfflineModelManager? = null
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var speechRecognizer: SpeechRecognizer? = null
    @Volatile
    private var forceStandardRecognizer = false
    @Volatile
    private var installedAppVocabulary: Set<String> = emptySet()
    @Volatile
    private var selectedLocalVoiceId: String = ""
    @Volatile
    private var voiceTonePreset: VoiceTonePreset = VoiceTonePreset.NATURAL
    @Volatile
    private var preferLocalNeuralVoice: Boolean = false
    private val _availableLocalVoices = MutableStateFlow(NeuralVoiceCatalog.toInstalledVoiceOptions())
    val availableLocalVoices: StateFlow<List<InstalledVoiceOption>> = _availableLocalVoices.asStateFlow()
    private val neuralMp3 = NeuralMp3Synthesizer(
        context = context.applicationContext,
        httpClient = okhttp3.OkHttpClient.Builder()
            .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    )
    @Volatile
    private var earconMutedSystem = false
    @Volatile
    private var earconMutedNotif = false
    private var earconUnmuteRunnable: Runnable? = null

    private data class StreamingChunk(
        val text: String,
        val isFinal: Boolean,
        val followUpListen: Boolean,
        val synthDeferred: Deferred<SynthesizedAudio?>? = null
    )

    private var pendingListenRunnable: Runnable? = null

    @Volatile
    private var isRecognizerListening = false
    @Volatile
    private var lastRecognizerActivityMs = 0L
    private var watchdogJob: Job? = null
    private var standbyMonitorJob: Job? = null
    private var voskDirectJob: Job? = null
    private val voskOfflineStt = VoskOfflineSpeechRecognizer()
    @Volatile
    private var activeStandbyAudioRecord: AudioRecord? = null
    @Volatile
    private var isPipeSessionActive = false
    @Volatile
    private var pipeAudioSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    @Volatile
    private var pipeSessionReceivedCallbacks = false
    @Volatile
    private var currentRecognizerIsPipe = false
    @Volatile
    private var activePipeReadFd: ParcelFileDescriptor? = null
    @Volatile
    private var lastSessionPartialTranscript = ""
    @Volatile
    private var lastActiveCommandEnteredAtMs = 0L
    @Volatile
    private var userFacingActive = false
    @Volatile
    private var followUpDirectTryActive = false

    @Volatile
    private var activeAudioTrack: AudioTrack? = null
    private var activeNeuralJob: Job? = null
    private var streamingSpeechChannel: Channel<StreamingChunk>? = null
    private var streamingSpeechToken: Int = -1
    private val speechGeneration = AtomicInteger(0)
    private val vad = VoiceActivityDetector()

    private var onCommandCaptured: ((String) -> Unit)? = null
    private var onWakeDetected: ((String) -> Unit)? = null
    private var onBargeInTriggered: (() -> Unit)? = null
    private var onProvideWakeGreeting: (() -> String)? = null

    private var alwaysOnEnabled = false
    private var continuousSession = false
    @Volatile
    private var followUpExpiresAtMs = 0L
    private var useNeuralNimTts = true
    @Volatile
    private var allowRoboticLocalFallback = false
    @Volatile
    private var magpieBlockedUntilMs = 0L
    @Volatile
    private var consecutiveMagpieFailures = 0
    private var currentPersonality = VoicePersonality.JARVIS_CLASSIC
    private var currentSpeed = VoicePersonality.JARVIS_CLASSIC.rate
    private var audioFocusRequest: AudioFocusRequest? = null
    @Volatile
    private var sessionChimePlayed = false

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _phase = MutableStateFlow(VoicePipelinePhase.STOPPED)
    val phase: StateFlow<VoicePipelinePhase> = _phase.asStateFlow()

    private val _rmsLevel = MutableStateFlow(0f)
    val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _bluetoothConnected = MutableStateFlow(false)
    val bluetoothConnected: StateFlow<Boolean> = _bluetoothConnected.asStateFlow()

    private val _statusDetail = MutableStateFlow("Always listening for \"Hey ZYRAX\"")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val _voicePlaybackError = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val voicePlaybackError: SharedFlow<String> = _voicePlaybackError.asSharedFlow()

    @Volatile
    private var fluToleranceEnabled = true
    @Volatile
    private var lastVerifiedOwnerAtMs = 0L

    private val _lastSpeakerState = MutableStateFlow<SpeakerMatchState?>(null)
    val lastSpeakerState: StateFlow<SpeakerMatchState?> = _lastSpeakerState.asStateFlow()

    private val _speakerConfidence = MutableStateFlow(0f)
    val speakerConfidence: StateFlow<Float> = _speakerConfidence.asStateFlow()

    private val _speakerStatusSummary = MutableStateFlow("Owner Voice ID: Not enrolled")
    val speakerStatusSummary: StateFlow<String> = _speakerStatusSummary.asStateFlow()

    @Volatile
    private var lastTtsWarmupAtMs = 0L

    init {
        engineScope.launch(Dispatchers.IO) {
            runCatching { refreshBluetoothState() }
            runCatching { refreshSpeakerEnrollmentLabel() }
            warmUpTtsConnectionAsync()
        }
    }

    fun warmUpTtsConnectionAsync() {
        if (!useNeuralNimTts || magpieTtsClient == null || !SecretsConfig.hasNvidiaNim) return
        val now = System.currentTimeMillis()
        if (now - lastTtsWarmupAtMs < 20_000L) return
        lastTtsWarmupAtMs = now
        engineScope.launch(Dispatchers.IO) {
            if (isNetworkConnected()) {
                magpieTtsClient.warmUpConnection()
            }
        }
    }

    fun refreshSpeakerEnrollmentLabel() {
        val profile = credentialStore?.getOwnerVoiceProfile()
        _speakerStatusSummary.value = when {
            profile == null -> "Owner Voice ID: Not enrolled"
            profile.fluAdaptedCount > 0 ->
                "Enrolled (${profile.sampleCount} samples • ${profile.fluAdaptedCount} flu shifts learned)"
            else ->
                "Enrolled (${profile.sampleCount} samples • Baseline ${profile.baselinePitchHz.toInt()}Hz)"
        }
    }

    fun isOwnerVoiceEnrolled(): Boolean = credentialStore?.getOwnerVoiceProfile() != null

    fun isOwnerRecentlyVerified(maxAgeMs: Long = 180_000L): Boolean {
        if (!isOwnerVoiceEnrolled()) return true
        return System.currentTimeMillis() - lastVerifiedOwnerAtMs <= maxAgeMs
    }

    fun markOwnerVerifiedManually() {
        lastVerifiedOwnerAtMs = System.currentTimeMillis()
        _lastSpeakerState.value = SpeakerMatchState.VERIFIED_OWNER
        _speakerConfidence.value = 0.99f
    }

    fun clearOwnerVoiceProfile() {
        credentialStore?.clearOwnerVoiceProfile()
        lastVerifiedOwnerAtMs = 0L
        _lastSpeakerState.value = null
        _speakerConfidence.value = 0f
        refreshSpeakerEnrollmentLabel()
    }

    fun setFluToleranceEnabled(enabled: Boolean) {
        fluToleranceEnabled = enabled
    }

    fun setCallbacks(
        onWake: (String) -> Unit,
        onCommand: (String) -> Unit,
        onBargeIn: (() -> Unit)? = null,
        onProvideWakeGreeting: (() -> String)? = null
    ) {
        onWakeDetected = onWake
        onCommandCaptured = onCommand
        onBargeInTriggered = onBargeIn
        this.onProvideWakeGreeting = onProvideWakeGreeting
    }

    fun setUserFacingActive(active: Boolean) {
        userFacingActive = active
    }

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        if (muted) {
            vad.stopBargeInMonitor()
            stopContinuousStandbyMonitor()
            stopVoskDirectCapture()
            interruptSpeech()
            watchdogJob?.cancel()
            watchdogJob = null
            pendingListenRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingListenRunnable = null
            isRecognizerListening = false
            _phase.value = VoicePipelinePhase.STOPPED
            _rmsLevel.value = 0f
            _partialTranscript.value = ""
            _statusDetail.value = "Microphone muted"
            mainHandler.post {
                closeActivePipeReadFd()
                runCatching { speechRecognizer?.cancel() }
                runCatching { speechRecognizer?.destroy() }
                speechRecognizer = null
            }
        } else {
            _statusDetail.value = if (alwaysOnEnabled) "Always listening for \"Hey ZYRAX\"" else "Voice standby"
            if (alwaysOnEnabled && hasMicPermission()) {
                startAlwaysOnWakeWordLoop()
            }
        }
        JarvisQuickListenTileService.syncTileState(context)
    }

    fun toggleMute(): Boolean {
        val next = !_isMuted.value
        setMuted(next)
        return next
    }

    fun setInstalledAppVocabulary(appNames: Collection<String>) {
        installedAppVocabulary = appNames
            .map { it.trim() }
            .filter { it.length >= 2 }
            .take(120)
            .toSet()
    }

    fun configureVoice(
        personality: VoicePersonality,
        speed: Float,
        useNvidiaMagpie: Boolean = true,
        @Suppress("UNUSED_PARAMETER") allowRoboticFallback: Boolean = false,
        localVoiceId: String = selectedLocalVoiceId,
        tonePreset: VoiceTonePreset = voiceTonePreset,
        preferLocalVoice: Boolean = preferLocalNeuralVoice,
        kokoroServerUrl: String = neuralMp3.kokoroEndpointUrl
    ) {
        if (currentPersonality != personality || (useNvidiaMagpie && !useNeuralNimTts)) {
            magpieBlockedUntilMs = 0L
            consecutiveMagpieFailures = 0
        }
        currentPersonality = personality
        currentSpeed = speed
        useNeuralNimTts = useNvidiaMagpie
        // Robotic Android device TTS is completely disabled — only human neural engines are allowed
        allowRoboticLocalFallback = false
        selectedLocalVoiceId = localVoiceId
        voiceTonePreset = tonePreset
        preferLocalNeuralVoice = preferLocalVoice
        neuralMp3.kokoroEndpointUrl = kokoroServerUrl.trim().trimEnd('/')
        if (_availableLocalVoices.value.isEmpty()) {
            _availableLocalVoices.value = NeuralVoiceCatalog.toInstalledVoiceOptions()
        }
    }

    suspend fun testKokoroEndpoint(url: String): Pair<Boolean, String> =
        neuralMp3.testKokoroServer(url)

    fun refreshLocalVoices() {
        _availableLocalVoices.value = NeuralVoiceCatalog.toInstalledVoiceOptions()
    }

    fun previewSpecificLocalVoice(
        voiceId: String,
        sampleText: String = "Hey Rocky, I'm Zyrax. Your free human neural voice is online and ready."
    ) {
        val token = speechGeneration.incrementAndGet()
        activeNeuralJob?.cancel()
        stopAudioTrack()
        _phase.value = VoicePipelinePhase.SPEAKING_RESPONSE
        val profile = NeuralVoiceCatalog.findProfile(voiceId)
        _statusDetail.value = "Previewing ${profile?.displayName ?: voiceId}..."
        activeNeuralJob = engineScope.launch {
            var previewSucceeded = false
            var previewError: String? = null
            try {
                val (spoke, errMsg) = speakWithNeuralMp3ChunksSuspend(sampleText, token, overrideVoiceId = voiceId)
                previewSucceeded = spoke
                if (!spoke && speechGeneration.get() == token) {
                    val msg = errMsg ?: if (!isNetworkConnected()) {
                        "Offline — preview not cached yet."
                    } else {
                        "Voice preview failed — check connection or pick another voice."
                    }
                    previewError = msg
                    _voicePlaybackError.tryEmit(msg)
                }
            } finally {
                if (speechGeneration.get() == token) {
                    _rmsLevel.value = 0f
                    _phase.value = if (alwaysOnEnabled && !_isMuted.value) {
                        VoicePipelinePhase.WAKE_WORD_STANDBY
                    } else {
                        VoicePipelinePhase.STOPPED
                    }
                    _statusDetail.value = if (previewSucceeded) {
                        "Voice preview finished"
                    } else {
                        previewError ?: "Voice preview failed"
                    }
                }
            }
        }
    }

    fun speakInterpreterNeuralPhrase(text: String, localeTag: String) {
        val clean = sanitizeSpeechInput(text)
        if (clean.isBlank()) return
        val token = speechGeneration.incrementAndGet()
        activeNeuralJob?.cancel()
        stopAudioTrack()
        _phase.value = VoicePipelinePhase.SPEAKING_RESPONSE
        _statusDetail.value = "Speaking translation ($localeTag)..."
        activeNeuralJob = engineScope.launch {
            var speechError: String? = null
            try {
                val (spoke, errMsg) = speakWithNeuralMp3ChunksSuspend(
                    cleanText = clean,
                    token = token,
                    overrideVoiceId = "edge:${NeuralVoiceCatalog.edgeShortName(null, localeTag)}",
                    overrideLangTag = localeTag
                )
                if (!spoke && speechGeneration.get() == token) {
                    val msg = errMsg ?: "Voice unavailable — translation shown on screen."
                    speechError = msg
                    _statusDetail.value = msg
                    _voicePlaybackError.tryEmit(msg)
                }
            } finally {
                withContext(NonCancellable) {
                    if (speechGeneration.get() == token) {
                        onSpeechCompleted(followUpListen = false, errorMessage = speechError)
                    }
                }
            }
        }
    }

    fun ensureAlwaysListeningStandby() {
        if (_isMuted.value || !hasMicPermission()) return
        if (_phase.value == VoicePipelinePhase.SPEAKING_RESPONSE) return
        if (_phase.value == VoicePipelinePhase.STOPPED || standbyMonitorJob?.isActive != true && !isRecognizerListening) {
            startAlwaysOnWakeWordLoop()
        }
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun isMediaVolumeZero(): Boolean {
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return current <= 0
    }

    fun refreshBluetoothState() {
        val btActive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.availableCommunicationDevices.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        } else {
            @Suppress("DEPRECATION")
            audioManager.isBluetoothScoAvailableOffCall
        }
        _bluetoothConnected.value = btActive
    }

    private fun isExternalAudioOutputConnected(): Boolean {
        val outputs = runCatching {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        }.getOrNull() ?: return _bluetoothConnected.value
        return outputs.any { dev ->
            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
    }

    fun startAlwaysOnWakeWordLoop() {
        if (_isMuted.value) {
            _statusDetail.value = "Microphone muted"
            _phase.value = VoicePipelinePhase.STOPPED
            return
        }
        if (!hasMicPermission()) {
            _statusDetail.value = "Microphone permission required for wake-word detection"
            _phase.value = VoicePipelinePhase.STOPPED
            return
        }
        val alreadyWarm = alwaysOnEnabled &&
            _phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY &&
            (standbyMonitorJob?.isActive == true || isRecognizerListening)
        alwaysOnEnabled = true
        continuousSession = false
        followUpExpiresAtMs = 0L
        sessionChimePlayed = false
        _phase.value = VoicePipelinePhase.WAKE_WORD_STANDBY
        _statusDetail.value = standbyStatusLabel()
        startAlwaysOnWatchdog()
        if (!alreadyWarm) {
            mainHandler.post { ensureSpeechRecognizer() }
            startContinuousStandbyMonitor()
        }
        JarvisQuickListenTileService.syncTileState(context)
    }

    private fun standbyStatusLabel(): String {
        if (shouldUseVoskOfflineStt()) {
            return "Offline Voice (Vosk) • Listening for \"Hey ZYRAX\""
        }
        val bgReady = JarvisVoiceService.hasBackgroundMicFgsExemption(context)
        return if (bgReady) {
            "Closed-app wake ready • Say \"Hey ZYRAX\""
        } else {
            "Listening • Set Default Assistant for closed-app wake"
        }
    }

    fun startSingleCommandCapture(keepConversationLoop: Boolean = true, playChime: Boolean = false) {
        if (_isMuted.value) {
            _isMuted.value = false
        }
        if (!hasMicPermission()) {
            _statusDetail.value = "Microphone permission required"
            return
        }
        @Suppress("UNUSED_VARIABLE")
        val unusedPlayChime = playChime
        interruptSpeech()
        stopContinuousStandbyMonitor()
        continuousSession = keepConversationLoop
        followUpExpiresAtMs = if (keepConversationLoop) System.currentTimeMillis() + 20_000L else 0L
        followUpDirectTryActive = false
        _phase.value = VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE
        lastActiveCommandEnteredAtMs = System.currentTimeMillis()
        _statusDetail.value = "Listening, Sir..."
        warmUpTtsConnectionAsync()
        mainHandler.post { startDirectRecognizerSession() }
    }

    fun onCommandHandlingFinished(expectFollowUp: Boolean) {
        if (_phase.value == VoicePipelinePhase.SPEAKING_RESPONSE) return
        if (_isMuted.value) {
            _phase.value = VoicePipelinePhase.STOPPED
            return
        }
        followUpDirectTryActive = false
        if (alwaysOnEnabled) {
            _phase.value = VoicePipelinePhase.WAKE_WORD_STANDBY
            continuousSession = expectFollowUp
            followUpExpiresAtMs = if (expectFollowUp) System.currentTimeMillis() + 20_000L else 0L
            _statusDetail.value = if (expectFollowUp) {
                "Listening for follow-up, Sir..."
            } else {
                "Always listening for \"Hey ZYRAX\""
            }
            startContinuousStandbyMonitor()
        } else {
            _phase.value = VoicePipelinePhase.STOPPED
            _statusDetail.value = "Voice standby"
        }
    }

    suspend fun enrollOwnerVoiceProfile(
        onPromptStep: (step: Int, phrase: String) -> Unit
    ): Result<SecureCredentialStore.OwnerVoiceProfile> = withContext(Dispatchers.IO) {
        if (!hasMicPermission()) {
            return@withContext Result.failure(IllegalStateException("Microphone permission required"))
        }
        val store = credentialStore
            ?: return@withContext Result.failure(IllegalStateException("Secure credential vault unavailable"))

        val phrases = listOf(
            "Hey ZYRAX, recognize my voice under any condition.",
            "Open my screen controls and check today's schedule, Sir.",
            "Confirm owner identity lock and adapt smoothly to my voice."
        )

        val wasAlwaysOn = alwaysOnEnabled
        withContext(Dispatchers.Main) {
            stopAllListening()
            interruptSpeech()
        }
        Thread.sleep(220L)

        val captured = mutableListOf<VoiceSampleFeatures>()
        for ((index, phrase) in phrases.withIndex()) {
            withContext(Dispatchers.Main) {
                _statusDetail.value = "Voice ID sample ${index + 1}/3 — speak clearly..."
                onPromptStep(index + 1, phrase)
            }
            val features = capturePcmFeaturesBlocking(durationMs = 2400L)
            if (features != null) {
                captured.add(features)
            }
        }

        val profile = VoiceBiometricAnalyzer.buildInitialProfile(captured)
        return@withContext if (profile != null && captured.size >= 2) {
            store.saveOwnerVoiceProfile(profile)
            lastVerifiedOwnerAtMs = System.currentTimeMillis()
            _lastSpeakerState.value = SpeakerMatchState.VERIFIED_OWNER
            _speakerConfidence.value = 0.96f
            refreshSpeakerEnrollmentLabel()
            if (wasAlwaysOn) {
                withContext(Dispatchers.Main) { startAlwaysOnWakeWordLoop() }
            }
            Result.success(profile)
        } else {
            if (wasAlwaysOn) {
                withContext(Dispatchers.Main) { startAlwaysOnWakeWordLoop() }
            }
            Result.failure(IllegalStateException("Not enough clear speech captured (${captured.size}/3). Speak clearly in a quiet space and try again, Sir."))
        }
    }

    suspend fun verifyOwnerVoiceBurst(
        durationMs: Long = 2000L
    ): SpeakerVerificationResult = withContext(Dispatchers.IO) {
        val store = credentialStore
        val profile = store?.getOwnerVoiceProfile()
            ?: return@withContext SpeakerVerificationResult(
                state = SpeakerMatchState.VERIFIED_OWNER,
                confidence = 1f,
                formantSimilarity = 1f,
                pitchDeviationRatio = 0f,
                detailMessage = "No Voice ID enrolled yet — proceeding for Sir."
            )
        if (!hasMicPermission()) {
            return@withContext SpeakerVerificationResult(
                state = SpeakerMatchState.INSUFFICIENT_AUDIO,
                confidence = 0f,
                formantSimilarity = 0f,
                pitchDeviationRatio = 1f,
                detailMessage = "Microphone permission needed for Voice ID check, Sir."
            )
        }

        val resumeStandby = alwaysOnEnabled
        withContext(Dispatchers.Main) {
            pendingListenRunnable?.let { mainHandler.removeCallbacks(it) }
            runCatching { speechRecognizer?.cancel() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
            _statusDetail.value = "Verifying Sir's voiceprint..."
        }
        Thread.sleep(180L)

        val features = capturePcmFeaturesBlocking(durationMs)
        val result = VoiceBiometricAnalyzer.verifySpeaker(
            sample = features,
            profile = profile,
            fluToleranceEnabled = fluToleranceEnabled
        )

        if (features != null && (result.state == SpeakerMatchState.VERIFIED_OWNER || result.state == SpeakerMatchState.VERIFIED_VOCAL_SHIFT)) {
            val adapted = VoiceBiometricAnalyzer.adaptProfile(profile, features, result.state)
            store.saveOwnerVoiceProfile(adapted)
            lastVerifiedOwnerAtMs = System.currentTimeMillis()
            refreshSpeakerEnrollmentLabel()
        }

        _lastSpeakerState.value = result.state
        _speakerConfidence.value = result.confidence
        _statusDetail.value = result.detailMessage

        if (resumeStandby) {
            withContext(Dispatchers.Main) {
                _phase.value = VoicePipelinePhase.WAKE_WORD_STANDBY
                scheduleNextListen(260L)
            }
        } else {
            withContext(Dispatchers.Main) {
                if (_phase.value == VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE) {
                    scheduleNextListen(220L)
                }
            }
        }
        result
    }

    private fun capturePcmFeaturesBlocking(durationMs: Long): VoiceSampleFeatures? {
        val sampleRate = VoiceBiometricAnalyzer.SAMPLE_RATE_HZ
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val targetSamples = ((sampleRate * durationMs) / 1000L).toInt().coerceAtLeast(sampleRate)
        val pcmBuffer = ShortArray(targetSamples)

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }.getOrNull() ?: return null

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return null
        }

        return try {
            recorder.startRecording()
            var offset = 0
            val chunk = ShortArray(1024)
            val deadline = System.currentTimeMillis() + durationMs + 500L
            while (offset < targetSamples && System.currentTimeMillis() < deadline) {
                val read = recorder.read(chunk, 0, minOf(chunk.size, targetSamples - offset))
                if (read > 0) {
                    chunk.copyInto(pcmBuffer, offset, 0, read)
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = chunk[i] / 32768.0
                        sumSq += s * s
                    }
                    _rmsLevel.value = (sqrt(sumSq / read).toFloat() * 4.2f).coerceIn(0.05f, 1.0f)
                    offset += read
                } else {
                    break
                }
            }
            _rmsLevel.value = 0f
            val actual = if (offset < targetSamples) pcmBuffer.copyOf(offset) else pcmBuffer
            VoiceBiometricAnalyzer.extractFeatures(actual, sampleRate)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
    }

    fun stopAllListening() {
        alwaysOnEnabled = false
        continuousSession = false
        followUpExpiresAtMs = 0L
        followUpDirectTryActive = false
        watchdogJob?.cancel()
        watchdogJob = null
        stopContinuousStandbyMonitor()
        stopVoskDirectCapture()
        pendingListenRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingListenRunnable = null
        isRecognizerListening = false
        _phase.value = VoicePipelinePhase.STOPPED
        _rmsLevel.value = 0f
        _partialTranscript.value = ""
        _statusDetail.value = "Voice standby"
        mainHandler.post {
            closeActivePipeReadFd()
            runCatching { speechRecognizer?.cancel() }
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        JarvisQuickListenTileService.syncTileState(context)
    }

    private fun closeAndCancelStreamingChannel() {
        val old = streamingSpeechChannel
        streamingSpeechChannel = null
        streamingSpeechToken = -1
        if (old != null) {
            old.close()
            while (true) {
                val leftover = old.tryReceive().getOrNull() ?: break
                leftover.synthDeferred?.cancel()
            }
        }
    }

    fun beginStreamingSpeechSession(waitBeforeSpeakJob: Job? = null): Int {
        val token = speechGeneration.incrementAndGet()
        activeNeuralJob?.cancel()
        closeAndCancelStreamingChannel()
        stopAudioTrack()
        stopContinuousStandbyMonitor()
        stopVoskDirectCapture()
        pendingListenRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingListenRunnable = null
        isRecognizerListening = false
        mainHandler.post {
            closeActivePipeReadFd()
            runCatching { speechRecognizer?.cancel() }
        }

        val ch = Channel<StreamingChunk>(Channel.UNLIMITED)
        streamingSpeechChannel = ch
        streamingSpeechToken = token
        val canUseMagpie = !preferLocalNeuralVoice &&
            useNeuralNimTts &&
            magpieTtsClient != null &&
            SecretsConfig.hasNvidiaNim &&
            isNetworkConnected()
        _phase.value = VoicePipelinePhase.SPEAKING_RESPONSE
        _statusDetail.value = when {
            canUseMagpie -> "Preparing voice (${currentPersonality.label})..."
            !isNetworkConnected() -> "Offline — checking neural voice cache..."
            else -> "Preparing free neural voice..."
        }
        startBargeInWatch(token)

        activeNeuralJob = engineScope.launch {
            var followUpAfterStream = false
            var speechError: String? = null
            val sessionPlayer = SessionAudioPlayer(token)
            try {
                // Allow any short pre-search effect ("Let me check that...") to finish while chunks prefetch in parallel
                if (waitBeforeSpeakJob != null) {
                    withTimeoutOrNull(700L) { waitBeforeSpeakJob.join() }
                }
                withTimeoutOrNull(180_000L) {
                    var chunkIdx = 0
                    for (chunk in ch) {
                        if (!isActive || speechGeneration.get() != token) {
                            chunk.synthDeferred?.cancel()
                            break
                        }
                        if (chunk.isFinal) {
                            followUpAfterStream = chunk.followUpListen
                            break
                        }
                        val cleanSentence = sanitizeSpeechInput(chunk.text)
                        if (cleanSentence.isBlank()) {
                            chunk.synthDeferred?.cancel()
                            continue
                        }
                        val isFirst = (chunkIdx == 0)
                        chunkIdx += 1

                        if (canUseMagpie) {
                            val synth = chunk.synthDeferred?.await()
                                ?: synthesizeWithMagpieRetry(cleanSentence, token, isFirstChunk = isFirst)
                            if (!isActive || speechGeneration.get() != token) break
                            if (synth != null && synth.pcmBytes.isNotEmpty()) {
                                sessionPlayer.writeChunk(synth)
                            } else {
                                // Seamless backup to Edge Neural / Kokoro-82M Studio (ZERO robotic TTS)
                                sessionPlayer.drainAndClose()
                                val (spokeBackup, errMsg) = speakWithNeuralMp3ChunksSuspend(cleanSentence, token)
                                if (!spokeBackup && speechGeneration.get() == token) {
                                    val msg = errMsg ?: "Neural voice unavailable — reply shown on screen."
                                    if (speechError == null) {
                                        speechError = msg
                                        _voicePlaybackError.tryEmit(msg)
                                    }
                                    _statusDetail.value = msg
                                }
                            }
                        } else {
                            chunk.synthDeferred?.cancel()
                            val (spoke, errMsg) = speakWithNeuralMp3ChunksSuspend(cleanSentence, token)
                            if (!spoke && speechGeneration.get() == token) {
                                val msg = errMsg ?: "Neural voice unavailable — reply shown on screen."
                                if (speechError == null) {
                                    speechError = msg
                                    _voicePlaybackError.tryEmit(msg)
                                }
                                _statusDetail.value = msg
                            }
                        }
                    }
                }
                if (speechGeneration.get() == token) {
                    sessionPlayer.drainAndClose()
                } else {
                    sessionPlayer.forceRelease()
                }
            } finally {
                sessionPlayer.forceRelease()
                while (true) {
                    val leftover = ch.tryReceive().getOrNull() ?: break
                    leftover.synthDeferred?.cancel()
                }
                withContext(NonCancellable) {
                    if (speechGeneration.get() == token) {
                        onSpeechCompleted(followUpAfterStream, errorMessage = speechError)
                    }
                }
            }
        }
        return token
    }

    fun enqueueStreamingSpeechSentence(sessionToken: Int, sentence: String) {
        if (speechGeneration.get() != sessionToken || streamingSpeechToken != sessionToken) return
        val clean = sanitizeSpeechInput(sentence)
        if (clean.isBlank()) return
        val canUseMagpie = !preferLocalNeuralVoice &&
            useNeuralNimTts &&
            magpieTtsClient != null &&
            SecretsConfig.hasNvidiaNim &&
            isNetworkConnected()
        val deferred = if (canUseMagpie) {
            engineScope.async(Dispatchers.IO) { synthesizeWithMagpieRetry(clean, sessionToken, isFirstChunk = true) }
        } else {
            null
        }
        val sent = streamingSpeechChannel?.trySend(
            StreamingChunk(clean, isFinal = false, followUpListen = false, synthDeferred = deferred)
        )?.isSuccess == true
        if (!sent) {
            deferred?.cancel()
        }
    }

    fun finishStreamingSpeechSession(sessionToken: Int, followUpListen: Boolean) {
        if (speechGeneration.get() != sessionToken || streamingSpeechToken != sessionToken) return
        streamingSpeechChannel?.trySend(StreamingChunk("", isFinal = true, followUpListen = followUpListen))
        streamingSpeechChannel?.close()
    }

    fun speak(text: String, followUpListen: Boolean = true) {
        val clean = sanitizeSpeechInput(text)
        if (clean.isBlank()) {
            onSpeechCompleted(followUpListen)
            return
        }

        val token = speechGeneration.incrementAndGet()
        activeNeuralJob?.cancel()
        closeAndCancelStreamingChannel()
        stopAudioTrack()
        stopContinuousStandbyMonitor()
        stopVoskDirectCapture()

        pendingListenRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingListenRunnable = null
        isRecognizerListening = false
        mainHandler.post {
            closeActivePipeReadFd()
            runCatching { speechRecognizer?.cancel() }
        }

        val canUseMagpie = !preferLocalNeuralVoice &&
            useNeuralNimTts &&
            magpieTtsClient != null &&
            SecretsConfig.hasNvidiaNim &&
            isNetworkConnected()

        _phase.value = VoicePipelinePhase.SPEAKING_RESPONSE
        _statusDetail.value = when {
            canUseMagpie -> "Preparing voice (${currentPersonality.label})..."
            !isNetworkConnected() -> "Offline — checking neural voice cache..."
            else -> "Preparing free neural voice..."
        }
        startBargeInWatch(token)

        if (!canUseMagpie) {
            activeNeuralJob = engineScope.launch {
                var speechError: String? = null
                try {
                    val (spoke, errMsg) = speakWithNeuralMp3ChunksSuspend(clean, token)
                    if (!spoke && speechGeneration.get() == token) {
                        val msg = errMsg ?: if (!isNetworkConnected()) {
                            "Offline (uncached phrase) — reply shown on screen"
                        } else {
                            "Neural voice unavailable — reply shown on screen"
                        }
                        speechError = msg
                        _statusDetail.value = msg
                        _voicePlaybackError.tryEmit(msg)
                    }
                } finally {
                    withContext(NonCancellable) {
                        if (speechGeneration.get() == token) {
                            onSpeechCompleted(followUpListen, errorMessage = speechError)
                        }
                    }
                }
            }
            return
        }

        val chunks = splitIntoSpeechSentences(clean)
        activeNeuralJob = engineScope.launch {
            var speechError: String? = null
            // Sliding 4-ahead prefetch window so chunks synthesize concurrently with zero inter-sentence stall
            val prefetchQueue = ArrayDeque<Deferred<SynthesizedAudio?>?>()
            val preloadCount = minOf(chunks.size, 4)
            for (pIdx in 0 until preloadCount) {
                val sentence = chunks[pIdx]
                prefetchQueue.addLast(
                    engineScope.async(Dispatchers.IO) {
                        synthesizeWithMagpieRetry(sentence, token, isFirstChunk = (pIdx == 0))
                    }
                )
            }
            val sessionPlayer = SessionAudioPlayer(token)
            val totalSpeakBudgetMs = maxOf(180_000L, chunks.size * 30_000L)
            try {
                withTimeoutOrNull(totalSpeakBudgetMs) {
                    for (idx in chunks.indices) {
                        if (!isActive || speechGeneration.get() != token) break
                        val audio = prefetchQueue.removeFirstOrNull()?.await()
                        if (!isActive || speechGeneration.get() != token) break

                        val nextToQueue = idx + preloadCount
                        if (nextToQueue < chunks.size) {
                            val nextSentence = chunks[nextToQueue]
                            prefetchQueue.addLast(
                                engineScope.async(Dispatchers.IO) { synthesizeWithMagpieRetry(nextSentence, token) }
                            )
                        }

                        if (audio != null && audio.pcmBytes.isNotEmpty()) {
                            sessionPlayer.writeChunk(audio)
                        } else {
                            // Seamless fallback to Edge Neural / Kokoro-82M Studio (ZERO robotic TTS)
                            sessionPlayer.drainAndClose()
                            val remaining = chunks.drop(idx).joinToString(" ")
                            val (spokeBackup, errMsg) = speakWithNeuralMp3ChunksSuspend(remaining, token)
                            if (!spokeBackup && speechGeneration.get() == token) {
                                val msg = errMsg ?: "Neural voices unreachable — reply shown on screen"
                                speechError = msg
                                _statusDetail.value = msg
                                _voicePlaybackError.tryEmit(msg)
                            }
                            break
                        }
                    }
                }
                if (speechGeneration.get() == token) {
                    sessionPlayer.drainAndClose()
                } else {
                    sessionPlayer.forceRelease()
                }
            } finally {
                sessionPlayer.forceRelease()
                prefetchQueue.forEach { it?.cancel() }
                prefetchQueue.clear()
                withContext(NonCancellable) {
                    if (speechGeneration.get() == token) {
                        onSpeechCompleted(followUpListen, errorMessage = speechError)
                    }
                }
            }
        }
    }

    /**
     * Speaks a short, natural pre-search effect ("Let me check that one for you.") while the
     * caller fetches live Wikipedia/News/Web data in parallel, without tearing down to idle before
     * the actual answer begins speaking.
     */
    suspend fun speakPreSearchCueAndAwait(cueText: String, maxWaitMs: Long = 3_000L) {
        val clean = sanitizeSpeechInput(cueText)
        if (clean.isBlank()) return
        val canUseMagpie = useNeuralNimTts &&
            magpieTtsClient != null &&
            SecretsConfig.hasNvidiaNim &&
            isNetworkConnected()
        if (!canUseMagpie) return

        val token = speechGeneration.incrementAndGet()
        activeNeuralJob?.cancel()
        closeAndCancelStreamingChannel()
        stopAudioTrack()
        stopContinuousStandbyMonitor()
        stopVoskDirectCapture()
        pendingListenRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingListenRunnable = null
        isRecognizerListening = false
        mainHandler.post {
            closeActivePipeReadFd()
            runCatching { speechRecognizer?.cancel() }
        }

        _phase.value = VoicePipelinePhase.SPEAKING_RESPONSE
        _statusDetail.value = "Checking sources (${currentPersonality.label})..."

        withTimeoutOrNull(maxWaitMs) {
            val audio = withContext(Dispatchers.IO) { synthesizeWithMagpieRetry(clean, token) }
            if (audio != null && audio.pcmBytes.isNotEmpty() && speechGeneration.get() == token) {
                withContext(Dispatchers.IO) {
                    playPcmAudio(audio, token, followUpListen = false, completePipelineOnEnd = false)
                }
            }
        }
        if (speechGeneration.get() == token) {
            _rmsLevel.value = 0f
            _phase.value = VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE
            _statusDetail.value = "Reviewing results..."
        }
    }

    /**
     * Plays genuine human neural audio via Kokoro-82M Studio (if selected & server URL configured)
     * or free Microsoft Edge Neural TTS using automated sentence chunking + 3-ahead parallel prefetch
     * + local LRU disk cache for offline replay. NEVER uses robotic Android TextToSpeech or translate_tts.
     */
    private suspend fun speakWithNeuralMp3ChunksSuspend(
        cleanText: String,
        token: Int,
        overrideVoiceId: String? = null,
        overrideLangTag: String? = null
    ): Pair<Boolean, String?> {
        val chunks = NeuralVoiceCatalog.chunkTextForNeuralMp3(cleanText, maxChars = 185, firstChunkMaxChars = 90)
        if (chunks.isEmpty() || speechGeneration.get() != token) return false to null

        val voiceId = overrideVoiceId?.takeIf { it.isNotBlank() }
            ?: selectedLocalVoiceId.takeIf { it.isNotBlank() }
            ?: NeuralVoiceCatalog.DEFAULT_FREE_VOICE_ID
        val profile = NeuralVoiceCatalog.findProfile(voiceId)
        val langTag = overrideLangTag?.takeIf { it.isNotBlank() }
            ?: profile?.languageTag
            ?: "en-GB"
        val engineLabel = profile?.displayName ?: "Edge Neural"
        val online = isNetworkConnected()
        val pitchPercent = when (voiceTonePreset) {
            VoiceTonePreset.DEEP_CINEMA -> -14
            VoiceTonePreset.JARVIS_CALM -> -8
            VoiceTonePreset.CRISP_EXEC -> -3
            VoiceTonePreset.NATURAL -> 0
            VoiceTonePreset.WARM_FRIEND -> 3
            VoiceTonePreset.RAPID_BRIEF -> 0
        }

        val prefetch = ArrayDeque<Deferred<NeuralSynthOutcome>>()
        val preload = minOf(chunks.size, 3)
        for (i in 0 until preload) {
            val part = chunks[i]
            prefetch.addLast(
                engineScope.async(Dispatchers.IO) {
                    neuralMp3.fetchChunkMp3Outcome(part, voiceId, langTag, isOnline = online, speed = currentSpeed, pitchPercent = pitchPercent)
                }
            )
        }

        var playedAny = false
        var lastError: String? = null
        try {
            requestAudioFocus()
            val effectiveSpeed = (currentSpeed * voiceTonePreset.rateMultiplier).coerceIn(0.82f, 1.35f)
            for (idx in chunks.indices) {
                if (speechGeneration.get() != token) break
                val outcome = prefetch.removeFirstOrNull()?.await()
                val nextIdx = idx + preload
                if (nextIdx < chunks.size && speechGeneration.get() == token) {
                    val nextPart = chunks[nextIdx]
                    prefetch.addLast(
                        engineScope.async(Dispatchers.IO) {
                            neuralMp3.fetchChunkMp3Outcome(nextPart, voiceId, langTag, isOnline = online, speed = currentSpeed, pitchPercent = pitchPercent)
                        }
                    )
                }
                if (speechGeneration.get() != token) break
                val mp3File = when (outcome) {
                    is NeuralSynthOutcome.Success -> outcome.mp3File
                    is NeuralSynthOutcome.Error -> {
                        lastError = outcome.message
                        null
                    }
                    null -> null
                }
                if (mp3File == null) break
                _statusDetail.value = "Speaking ($engineLabel)"
                val ok = neuralMp3.playMp3FileSuspend(
                    file = mp3File,
                    playbackRate = effectiveSpeed,
                    onStart = { _rmsLevel.value = 0.56f },
                    isStillValid = { speechGeneration.get() == token }
                )
                if (ok) {
                    playedAny = true
                } else {
                    if (speechGeneration.get() == token && lastError == null) {
                        lastError = "Audio playback failed on device (MP3 decoder error)."
                    }
                    break
                }
            }
        } finally {
            _rmsLevel.value = 0f
            prefetch.forEach { it.cancel() }
            prefetch.clear()
        }
        return playedAny to lastError
    }

    private suspend fun synthesizeWithMagpieRetry(
        sentence: String,
        token: Int,
        isFirstChunk: Boolean = false
    ): SynthesizedAudio? {
        val client = magpieTtsClient ?: return null
        if (speechGeneration.get() != token) return null
        val now = System.currentTimeMillis()
        if (now < magpieBlockedUntilMs) return null

        val maxAttempts = if (isFirstChunk && allowRoboticLocalFallback) 1 else 2
        val attemptTimeoutMs = when {
            isFirstChunk && allowRoboticLocalFallback -> 2_200L
            isFirstChunk -> 4_500L
            else -> 6_500L
        }
        for (attempt in 0 until maxAttempts) {
            if (speechGeneration.get() != token) return null
            val audio = withTimeoutOrNull(attemptTimeoutMs) {
                client.synthesize(sentence, currentPersonality).getOrNull()
            }
            val valid = audio?.takeIf { it.pcmBytes.isNotEmpty() && speechGeneration.get() == token }
            if (valid != null) {
                consecutiveMagpieFailures = 0
                magpieBlockedUntilMs = 0L
                return valid
            }
            if (attempt + 1 < maxAttempts && speechGeneration.get() == token) {
                delay(90L)
            }
        }
        if (speechGeneration.get() == token) {
            consecutiveMagpieFailures += 1
            if (consecutiveMagpieFailures >= 3) {
                magpieBlockedUntilMs = System.currentTimeMillis() + 15_000L
            }
        }
        return null
    }



    private fun startBargeInWatch(token: Int) {
        vad.startBargeInMonitor(
            scope = engineScope,
            hasMicPermission = hasMicPermission() && !_isMuted.value,
            isStillSpeaking = {
                speechGeneration.get() == token && _phase.value == VoicePipelinePhase.SPEAKING_RESPONSE
            },
            isExternalAudioConnected = { isExternalAudioOutputConnected() },
            playbackRmsProvider = { _rmsLevel.value },
            onSpeechBargeIn = {
                mainHandler.post {
                    if (speechGeneration.get() == token) {
                        onBargeInTriggered?.invoke()
                        interruptSpeech()
                        ensureAlwaysListeningStandby()
                    }
                }
            }
        )
    }

    /**
     * Streams multiple synthesized chunks through one continuous MODE_STREAM AudioTrack so there
     * are zero AudioHAL open/close gaps between sentences and zero clipped trailing syllables.
     */
    private inner class SessionAudioPlayer(private val token: Int) {
        private var track: AudioTrack? = null
        private var sampleRateHz: Int = 0
        private var channels: Int = 0
        private var bitsPerSample: Int = 0
        private var frameBytes: Int = 2
        private var writtenFrames: Long = 0L

        fun writeChunk(audio: SynthesizedAudio) {
            if (speechGeneration.get() != token || audio.pcmBytes.isEmpty()) return
            if (track == null ||
                sampleRateHz != audio.sampleRateHz ||
                channels != audio.channels ||
                bitsPerSample != audio.bitsPerSample
            ) {
                drainAndClose()
                if (!openTrack(audio)) return
            }
            val t = track ?: return
            _statusDetail.value = "Speaking (${currentPersonality.label})"
            val writeStep = 4096
            var offset = 0
            while (offset < audio.pcmBytes.size && speechGeneration.get() == token) {
                val len = minOf(writeStep, audio.pcmBytes.size - offset)
                val written = runCatching { t.write(audio.pcmBytes, offset, len) }.getOrDefault(-1)
                if (written <= 0) break
                _rmsLevel.value = computePcmRms(audio.pcmBytes, offset, written)
                writtenFrames += (written / frameBytes)
                offset += written
            }
        }

        private fun openTrack(audio: SynthesizedAudio): Boolean {
            requestAudioFocus()
            val channelMask = if (audio.channels >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
            val encoding = if (audio.bitsPerSample == 8) AudioFormat.ENCODING_PCM_8BIT else AudioFormat.ENCODING_PCM_16BIT
            val bytesPerSample = (audio.bitsPerSample / 8).coerceAtLeast(1)
            val fBytes = (audio.channels.coerceAtLeast(1) * bytesPerSample).coerceAtLeast(1)
            val minBuf = AudioTrack.getMinBufferSize(audio.sampleRateHz, channelMask, encoding).coerceAtLeast(4096)
            // ~165ms smooth stream ring buffer starts playback quickly without underruns
            val streamBuf = maxOf(minBuf * 2, (audio.sampleRateHz * fBytes) / 6)

            val created = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(encoding)
                            .setSampleRate(audio.sampleRateHz)
                            .setChannelMask(channelMask)
                            .build()
                    )
                    .setBufferSizeInBytes(streamBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull()

            if (created == null || created.state != AudioTrack.STATE_INITIALIZED) {
                runCatching { created?.release() }
                _statusDetail.value = "Audio output busy — text shown on screen"
                return false
            }
            track = created
            activeAudioTrack = created
            sampleRateHz = audio.sampleRateHz
            channels = audio.channels
            bitsPerSample = audio.bitsPerSample
            frameBytes = fBytes
            writtenFrames = 0L
            runCatching { created.play() }
            return true
        }

        fun drainAndClose() {
            val t = track ?: return
            if (speechGeneration.get() == token && writtenFrames > 0L) {
                // Flush DSP/AudioHAL hardware buffer with 80ms of clean silence so last words never clip
                val silenceFrames = (sampleRateHz.coerceAtLeast(8000) * 80L / 1000L).toInt()
                val silenceBytes = ByteArray(silenceFrames * frameBytes)
                var sOff = 0
                while (sOff < silenceBytes.size && speechGeneration.get() == token) {
                    val w = runCatching { t.write(silenceBytes, sOff, silenceBytes.size - sOff) }.getOrDefault(0)
                    if (w <= 0) break
                    writtenFrames += (w / frameBytes)
                    sOff += w
                }
                val startDrain = System.currentTimeMillis()
                while (speechGeneration.get() == token) {
                    val head = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(writtenFrames)
                    if (head >= writtenFrames - 48L) break
                    if (System.currentTimeMillis() - startDrain > 2_000L) break
                    Thread.sleep(16L)
                }
                if (speechGeneration.get() == token) {
                    Thread.sleep(20L)
                }
            }
            forceRelease()
        }

        fun forceRelease() {
            val t = track ?: return
            track = null
            if (activeAudioTrack === t) activeAudioTrack = null
            runCatching {
                if (speechGeneration.get() != token) {
                    t.pause()
                    t.flush()
                }
                t.stop()
            }
            runCatching { t.release() }
            writtenFrames = 0L
        }
    }

    private fun playPcmAudio(
        audio: SynthesizedAudio,
        token: Int,
        followUpListen: Boolean,
        completePipelineOnEnd: Boolean = true
    ) {
        val player = SessionAudioPlayer(token)
        try {
            player.writeChunk(audio)
            if (speechGeneration.get() == token) {
                player.drainAndClose()
            } else {
                player.forceRelease()
            }
        } finally {
            player.forceRelease()
        }

        if (completePipelineOnEnd && speechGeneration.get() == token) {
            onSpeechCompleted(followUpListen)
        }
    }

    private fun computePcmRms(bytes: ByteArray, offset: Int, length: Int): Float {
        if (length < 2) return 0.2f
        val samples = length / 2
        var sumSq = 0.0
        val bb = ByteBuffer.wrap(bytes, offset, samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until samples) {
            val s = bb.short / 32768.0
            sumSq += s * s
        }
        val rms = sqrt(sumSq / samples.coerceAtLeast(1)).toFloat()
        return (rms * 3.4f).coerceIn(0.14f, 1.0f)
    }

    private fun onSpeechCompleted(followUpListen: Boolean, errorMessage: String? = null) {
        vad.stopBargeInMonitor()
        _rmsLevel.value = 0f
        mainHandler.post {
            abandonAudioFocus()
            followUpDirectTryActive = false
            val preservedError = errorMessage?.takeIf { it.isNotBlank() }
            if (_isMuted.value) {
                _phase.value = VoicePipelinePhase.STOPPED
                _statusDetail.value = preservedError ?: "Microphone muted"
            } else if (alwaysOnEnabled) {
                // Always stay inside silent AudioRecord standby with zero mic chime
                continuousSession = followUpListen
                followUpExpiresAtMs = if (followUpListen) System.currentTimeMillis() + 20_000L else 0L
                _phase.value = VoicePipelinePhase.WAKE_WORD_STANDBY
                _statusDetail.value = preservedError ?: if (followUpListen) {
                    "Listening for follow-up, Sir..."
                } else {
                    "Always listening for \"Hey ZYRAX\""
                }
                startContinuousStandbyMonitor()
            } else {
                continuousSession = false
                followUpExpiresAtMs = 0L
                _phase.value = VoicePipelinePhase.STOPPED
                _statusDetail.value = preservedError ?: "Voice standby"
            }
        }
    }

    fun interruptSpeech() {
        speechGeneration.incrementAndGet()
        vad.stopBargeInMonitor()
        closeAndCancelStreamingChannel()
        activeNeuralJob?.cancel()
        stopAudioTrack()
        mainHandler.post {
            _rmsLevel.value = 0f
            abandonAudioFocus()
            if (_phase.value == VoicePipelinePhase.SPEAKING_RESPONSE) {
                _phase.value = when {
                    _isMuted.value -> VoicePipelinePhase.STOPPED
                    alwaysOnEnabled -> VoicePipelinePhase.WAKE_WORD_STANDBY
                    else -> VoicePipelinePhase.STOPPED
                }
                _statusDetail.value = when {
                    _isMuted.value -> "Microphone muted"
                    alwaysOnEnabled -> "Always listening for \"Hey ZYRAX\""
                    else -> "Ready"
                }
                if (alwaysOnEnabled && !_isMuted.value) {
                    startContinuousStandbyMonitor()
                }
            }
        }
    }

    private fun stopAudioTrack() {
        val track = activeAudioTrack
        activeAudioTrack = null
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
        neuralMp3.stopPlayback()
    }

    fun suggestedOrbState(
        isAiProcessing: Boolean,
        hasCriticalAlert: Boolean,
        taskStage: TaskStage = TaskStage.IDLE
    ): OrbState {
        return when {
            hasCriticalAlert -> OrbState.ALERT
            taskStage == TaskStage.UNDERSTANDING || taskStage == TaskStage.PLANNING -> OrbState.UNDERSTANDING
            taskStage == TaskStage.EXECUTING || taskStage == TaskStage.PERMISSION_CHECK || taskStage == TaskStage.VERIFYING -> OrbState.EXECUTING
            taskStage == TaskStage.COMPLETED -> OrbState.SUCCESS
            taskStage == TaskStage.FAILED -> OrbState.ERROR
            isAiProcessing -> OrbState.PROCESSING
            _phase.value == VoicePipelinePhase.SPEAKING_RESPONSE -> OrbState.SPEAKING
            _phase.value == VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE ||
                _phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY -> OrbState.LISTENING
            else -> OrbState.IDLE
        }
    }

    private fun ensureSpeechRecognizer(): SpeechRecognizer? {
        val existing = speechRecognizer
        if (existing != null) return existing
        return runCatching {
            createBestSpeechRecognizer().apply {
                setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isRecognizerListening = true
                    if (currentRecognizerIsPipe) pipeSessionReceivedCallbacks = true
                    lastRecognizerActivityMs = System.currentTimeMillis()
                    lastSessionPartialTranscript = ""
                    _partialTranscript.value = ""
                }

                override fun onBeginningOfSpeech() {
                    if (currentRecognizerIsPipe) pipeSessionReceivedCallbacks = true
                    lastRecognizerActivityMs = System.currentTimeMillis()
                }

                override fun onRmsChanged(rmsdB: Float) {
                    lastRecognizerActivityMs = System.currentTimeMillis()
                    if (!currentRecognizerIsPipe && standbyMonitorJob?.isActive != true) {
                        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.05f, 1f)
                        _rmsLevel.value = normalized
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    if (!currentRecognizerIsPipe) {
                        _rmsLevel.value = 0.08f
                    }
                }

                override fun onError(error: Int) {
                    val wasPipe = currentRecognizerIsPipe
                    val hadPipeCallbacks = pipeSessionReceivedCallbacks
                    val partialCandidate = lastSessionPartialTranscript.trim()

                    isRecognizerListening = false
                    currentRecognizerIsPipe = false
                    isPipeSessionActive = false
                    closeActivePipeReadFd()
                    if (!wasPipe) _rmsLevel.value = 0f
                    lastSessionPartialTranscript = ""

                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        alwaysOnEnabled = false
                        continuousSession = false
                        stopContinuousStandbyMonitor()
                        _phase.value = VoicePipelinePhase.STOPPED
                        _statusDetail.value = mapRecognizerError(error)
                        return
                    }

                    // If this phone's SpeechRecognizer rejected external audio pipe, permanently switch to direct mic handoff cleanly
                    if (wasPipe && !hadPipeCallbacks &&
                        error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        pipeAudioSupported = false
                        stopContinuousStandbyMonitor()
                        recreateRecognizerAndRestartDirect(70L)
                        return
                    }

                    // Only recover a partial transcript on explicit speech timeout during active command capture.
                    // Never promote unstable partial guesses on NO_MATCH / AUDIO / CLIENT errors (causes phantom words).
                    if (_phase.value == VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE &&
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT &&
                        partialCandidate.length >= 3
                    ) {
                        handleRecognizedText(partialCandidate, isFinal = true)
                        return
                    }

                    val onDeviceError = error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                        error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
                        error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                    if (!forceStandardRecognizer && onDeviceError) {
                        forceStandardRecognizer = true
                        recreateRecognizerAndRestartDirect(80L)
                        return
                    }

                    if (alwaysOnEnabled && !_isMuted.value && _phase.value != VoicePipelinePhase.SPEAKING_RESPONSE) {
                        val wasFollowUpSilence = followUpDirectTryActive &&
                            (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                        followUpDirectTryActive = false
                        if (wasFollowUpSilence) {
                            continuousSession = false
                        }
                        val needsHalCooldown = error == SpeechRecognizer.ERROR_CLIENT ||
                            error == SpeechRecognizer.ERROR_AUDIO ||
                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                        if (needsHalCooldown) {
                            runCatching { speechRecognizer?.cancel() }
                            runCatching { speechRecognizer?.destroy() }
                            speechRecognizer = null
                        }
                        // Return to continuous silent AudioRecord standby with a brief HAL cooldown after audio/busy errors
                        _phase.value = VoicePipelinePhase.WAKE_WORD_STANDBY
                        _statusDetail.value = standbyStatusLabel()
                        if (needsHalCooldown) {
                            mainHandler.postDelayed({
                                if (alwaysOnEnabled && !_isMuted.value && _phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY) {
                                    startContinuousStandbyMonitor()
                                }
                            }, 320L)
                        } else {
                            startContinuousStandbyMonitor()
                        }
                    } else if (!alwaysOnEnabled) {
                        followUpDirectTryActive = false
                        continuousSession = false
                        _phase.value = VoicePipelinePhase.STOPPED
                        _statusDetail.value = mapRecognizerError(error)
                    }
                }

                override fun onResults(results: Bundle?) {
                    followUpDirectTryActive = false
                    isRecognizerListening = false
                    currentRecognizerIsPipe = false
                    isPipeSessionActive = false
                    closeActivePipeReadFd()
                    lastRecognizerActivityMs = System.currentTimeMillis()
                    if (standbyMonitorJob?.isActive != true) _rmsLevel.value = 0f

                    val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val confidences = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                    val inStandby = _phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY
                    val text = SpeechHypothesisRanker.pickBestCandidate(
                        candidates = candidates,
                        confidenceScores = confidences,
                        installedAppNames = installedAppVocabulary,
                        inStandby = inStandby
                    )
                    lastSessionPartialTranscript = ""
                    handleRecognizedText(text, isFinal = true)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (currentRecognizerIsPipe) pipeSessionReceivedCallbacks = true
                    lastRecognizerActivityMs = System.currentTimeMillis()
                    val candidates = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val confidences = partialResults?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                    val (bestText, eval) = if (_phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY && candidates.isNotEmpty()) {
                        ContextualWakeDetector.evaluateCandidates(candidates, inActiveConversation = false)
                    } else {
                        val picked = SpeechHypothesisRanker.pickBestCandidate(
                            candidates = candidates,
                            confidenceScores = confidences,
                            installedAppNames = installedAppVocabulary,
                            inStandby = false
                        )
                        picked to WakeEvalResult(WakeIntent.NONE, "")
                    }
                    if (bestText.isNotBlank()) {
                        lastSessionPartialTranscript = bestText
                        _partialTranscript.value = bestText
                        if (_phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY && eval.intent == WakeIntent.DIRECT_WAKE) {
                            _statusDetail.value = "Yes, Rocky..."
                        }
                    }
                }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }.also { speechRecognizer = it }
        }.getOrNull()
    }

    private fun closeActivePipeReadFd() {
        val fd = activePipeReadFd
        activePipeReadFd = null
        if (fd != null) {
            runCatching { fd.close() }
        }
    }

    private fun stopVoskDirectCapture() {
        voskDirectJob?.cancel()
        voskDirectJob = null
    }

    private fun stopContinuousStandbyMonitor() {
        isPipeSessionActive = false
        standbyMonitorJob?.cancel()
        standbyMonitorJob = null
        activeStandbyAudioRecord?.let { rec ->
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        activeStandbyAudioRecord = null
    }

    private fun startContinuousStandbyMonitor() {
        if (!alwaysOnEnabled || _isMuted.value || !hasMicPermission()) return
        if (_phase.value == VoicePipelinePhase.SPEAKING_RESPONSE) return
        if (standbyMonitorJob?.isActive == true) return
        if (isRecognizerListening || voskDirectJob?.isActive == true) return

        standbyMonitorJob = engineScope.launch(Dispatchers.IO) {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                kotlinx.coroutines.delay(450L)
                mainHandler.post { startDirectRecognizerSession() }
                return@launch
            }

            val bufSize = maxOf(minBuf * 2, 16000)
            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder?.release() }
                kotlinx.coroutines.delay(450L)
                mainHandler.post { startDirectRecognizerSession() }
                return@launch
            }

            activeStandbyAudioRecord = recorder
            // Attach hardware noise suppression & echo cancellation when supported for cleaner wake/pipe SNR
            val ns = runCatching {
                if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true } else null
            }.getOrNull()
            val aec = runCatching {
                if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true } else null
            }.getOrNull()
            // Trim pre-roll to 320ms (16000 Hz * 2 bytes * 0.32s = 10240 bytes) so stale ambient noise doesn't confuse STT
            val preRollCapacity = 10_240
            val ringBuffer = ByteArray(preRollCapacity)
            var ringWritePos = 0
            var ringFilled = 0

            val chunkShorts = 512 // 32ms per frame
            val shortBuf = ShortArray(chunkShorts)
            val byteBuf = ByteArray(chunkShorts * 2)

            var hotFrames = 0
            var pipeStream: ParcelFileDescriptor.AutoCloseOutputStream? = null
            var pipeUtteranceStartedAtMs = 0L
            var pipeLastVoiceMs = 0L
            var switchToDirectRecognizer = false

            var voskStandbyPrepared = false
            var voskSawSpeech = false
            var voskLastSpeechMs = 0L

            try {
                recorder.startRecording()
                while (isActive &&
                    alwaysOnEnabled &&
                    !_isMuted.value &&
                    _phase.value != VoicePipelinePhase.SPEAKING_RESPONSE
                ) {
                    val read = recorder.read(shortBuf, 0, chunkShorts)
                    if (read <= 0) {
                        if (isPipeSessionActive) {
                            runCatching { pipeStream?.close() }
                            pipeStream = null
                            isPipeSessionActive = false
                            pipeAudioSupported = false
                        }
                        // Brief backoff prevents tight spin-loop when a call or OS policy briefly holds the mic
                        kotlinx.coroutines.delay(350L)
                        break
                    }

                    var sumSq = 0.0
                    var peak = 0
                    val byteLen = read * 2
                    for (i in 0 until read) {
                        val sVal = shortBuf[i].toInt()
                        val absV = if (sVal < 0) -sVal else sVal
                        if (absV > peak) peak = absV
                        val norm = sVal / 32768.0
                        sumSq += norm * norm
                        byteBuf[i * 2] = (sVal and 0xFF).toByte()
                        byteBuf[i * 2 + 1] = ((sVal ushr 8) and 0xFF).toByte()
                    }
                    val rawRms = sqrt(sumSq / read).toFloat()
                    val displayRms = (rawRms * 4.2f).coerceIn(0.04f, 1.0f)

                    if (_phase.value != VoicePipelinePhase.SPEAKING_RESPONSE) {
                        _rmsLevel.value = displayRms
                    }

                    for (bIdx in 0 until byteLen) {
                        ringBuffer[ringWritePos] = byteBuf[bIdx]
                        ringWritePos = (ringWritePos + 1) % preRollCapacity
                        if (ringFilled < preRollCapacity) ringFilled++
                    }

                    val activePipe = pipeStream
                    if (isPipeSessionActive && activePipe != null) {
                        val writtenOk = runCatching {
                            activePipe.write(byteBuf, 0, byteLen)
                            true
                        }.getOrDefault(false)

                        val now = System.currentTimeMillis()
                        if (vad.isStandbyWakeOverThreshold(rawRms, peak) || peak >= 400) {
                            pipeLastVoiceMs = now
                        }
                        val elapsed = now - pipeUtteranceStartedAtMs
                        val silenceGap = now - pipeLastVoiceMs
                        val shouldFinishUtterance = !writtenOk ||
                            !isPipeSessionActive ||
                            (elapsed >= 900L && silenceGap >= 2200L) ||
                            elapsed >= 25_000L

                        if (shouldFinishUtterance) {
                            runCatching { activePipe.flush() }
                            runCatching { activePipe.close() }
                            pipeStream = null
                            isPipeSessionActive = false
                            hotFrames = 0
                        }
                        continue
                    }

                    if (isRecognizerListening) {
                        break
                    }

                    vad.updateAmbientRms(rawRms)

                    // Only use small offline Vosk for full transcription when genuinely offline,
                    // or strictly for closed-app/background hotword standby — NEVER hijack active online commands!
                    val nowLoopMs = System.currentTimeMillis()
                    val activeOnlineConversation = hasInternetTransport() && (
                        _phase.value == VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE ||
                            userFacingActive ||
                            (continuousSession && nowLoopMs <= followUpExpiresAtMs)
                        )
                    val voskDir = if (activeOnlineConversation) null else offlineModelManager?.getVoskModelDirIfReady()
                    if (voskDir != null) {
                        if (!voskStandbyPrepared) {
                            voskStandbyPrepared = voskOfflineStt.prepareSession(voskDir)
                            if (voskStandbyPrepared && _phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY) {
                                _statusDetail.value = if (hasInternetTransport()) {
                                    "Local Hotword (Vosk) • Listening for \"Hey ZYRAX\""
                                } else {
                                    "Offline Voice (Vosk) • Listening for \"Hey ZYRAX\""
                                }
                            }
                        }
                        if (voskStandbyPrepared) {
                            val nowMs = System.currentTimeMillis()
                            if (vad.isSpeechOverThreshold(rawRms, peak)) {
                                voskSawSpeech = true
                                voskLastSpeechMs = nowMs
                            }
                            val step = voskOfflineStt.acceptPcmSamples(shortBuf, read)
                            if (step.partialText.isNotBlank()) {
                                _partialTranscript.value = step.partialText
                                if (_phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY) {
                                    val wakePreview = ContextualWakeDetector.evaluate(step.partialText, inActiveConversation = false)
                                    if (wakePreview.intent == WakeIntent.DIRECT_WAKE) {
                                        _statusDetail.value = "Yes, Sir..."
                                    }
                                }
                            }
                            var finalUtterance = if (step.didFinalize) step.finalizedText else ""
                            if (finalUtterance.isBlank() && voskSawSpeech && (nowMs - voskLastSpeechMs > 1_500L)) {
                                finalUtterance = voskOfflineStt.flushFinalResult()
                                voskSawSpeech = false
                            }
                            if (finalUtterance.isNotBlank()) {
                                voskSawSpeech = false
                                _partialTranscript.value = ""
                                voskOfflineStt.resetSession()
                                val eval = ContextualWakeDetector.evaluate(
                                    finalUtterance,
                                    inActiveConversation = !hasInternetTransport() && _phase.value == VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE
                                )
                                val isOnlineNow = hasInternetTransport()
                                if (isOnlineNow) {
                                    // Online standby Vosk is strictly for wake-word spotting — ignore non-wake chatter
                                    if (eval.intent == WakeIntent.DIRECT_WAKE) {
                                        val captured = finalUtterance
                                        mainHandler.post { handleRecognizedText(captured, isFinal = true) }
                                        break
                                    }
                                } else {
                                    val activeFollowUp = continuousSession && nowMs <= followUpExpiresAtMs
                                    val shouldExitStandbyLoop = eval.intent == WakeIntent.DIRECT_WAKE ||
                                        _phase.value == VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE ||
                                        userFacingActive ||
                                        activeFollowUp
                                    val captured = finalUtterance
                                    mainHandler.post { handleRecognizedText(captured, isFinal = true) }
                                    if (shouldExitStandbyLoop) {
                                        break
                                    }
                                }
                            }
                            continue
                        }
                    } else if (voskStandbyPrepared) {
                        voskStandbyPrepared = false
                        voskSawSpeech = false
                        voskOfflineStt.resetSession()
                        if (_phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY) {
                            _statusDetail.value = "Always listening for \"Hey ZYRAX\""
                        }
                    }

                    val triggered = if (_phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY) {
                        vad.isStandbyWakeOverThreshold(rawRms, peak)
                    } else {
                        vad.isSpeechOverThreshold(rawRms, peak)
                    }
                    if (triggered) {
                        hotFrames++
                        if (hotFrames >= 2) {
                            hotFrames = 0
                            // For active in-app listening or follow-up, always give the recognizer direct mic access
                            // for hardware AEC/NS/AGC and full acoustic fidelity.
                            val preferDirectMic = _phase.value == VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE ||
                                userFacingActive ||
                                (continuousSession && System.currentTimeMillis() <= followUpExpiresAtMs)
                            if (!preferDirectMic && pipeAudioSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                val pipeStarted = runCatching {
                                    val pipe = ParcelFileDescriptor.createPipe()
                                    val readFd = pipe[0]
                                    val out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
                                    if (ringFilled > 0) {
                                        if (ringFilled < preRollCapacity) {
                                            out.write(ringBuffer, 0, ringFilled)
                                        } else {
                                            val firstPart = preRollCapacity - ringWritePos
                                            if (firstPart > 0) out.write(ringBuffer, ringWritePos, firstPart)
                                            if (ringWritePos > 0) out.write(ringBuffer, 0, ringWritePos)
                                        }
                                    }
                                    out.flush()
                                    pipeStream = out
                                    isPipeSessionActive = true
                                    pipeSessionReceivedCallbacks = false
                                    pipeUtteranceStartedAtMs = System.currentTimeMillis()
                                    pipeLastVoiceMs = pipeUtteranceStartedAtMs
                                    mainHandler.post { startPipeRecognizerSession(readFd) }
                                    true
                                }.getOrDefault(false)

                                if (!pipeStarted) {
                                    pipeAudioSupported = false
                                    switchToDirectRecognizer = true
                                    break
                                }
                            } else {
                                switchToDirectRecognizer = true
                                break
                            }
                        }
                    } else {
                        hotFrames = 0
                    }
                }
            } catch (_: Throwable) {
                // Recover cleanly via watchdog/handoff with brief backoff
                kotlinx.coroutines.delay(350L)
            } finally {
                runCatching { pipeStream?.close() }
                isPipeSessionActive = false
                if (activeStandbyAudioRecord === recorder) {
                    activeStandbyAudioRecord = null
                }
                runCatching { ns?.release() }
                runCatching { aec?.release() }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }

            if (switchToDirectRecognizer &&
                alwaysOnEnabled &&
                !_isMuted.value &&
                _phase.value != VoicePipelinePhase.SPEAKING_RESPONSE
            ) {
                mainHandler.post { startDirectRecognizerSession() }
            }
        }
    }

    private fun shouldUseVoskOfflineStt(): Boolean =
        !hasInternetTransport() && offlineModelManager?.isVoskModelInstalled() == true

    private fun isNetworkConnected(): Boolean = OfflineAssistantEngine.isNetworkConnected(context)

    private fun hasInternetTransport(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun buildRecognizerIntent(readFd: ParcelFileDescriptor? = null): Intent {
        val useOfflineOnly = !hasInternetTransport()
        // Respect an English device locale (including en-KE / en-GB where supported).
        // If the provider previously rejected that locale, fall back to US English.
        val speechLocale = if (!forceStandardRecognizer) {
            Locale.getDefault().takeIf { it.language.equals("en", ignoreCase = true) } ?: Locale.US
        } else {
            Locale.US
        }
        return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLocale.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, speechLocale.toLanguageTag())
            if (useOfflineOnly) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            // Give natural pauses room so sentences aren't truncated mid-thought
            val inStandby = _phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, if (inStandby) 1400L else 2000L)
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                if (inStandby) 1200L else 1800L
            )
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                if (inStandby) 1600L else 2200L
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
                putExtra(RecognizerIntent.EXTRA_MASK_OFFENSIVE_WORDS, false)
                val biasList = ArrayList<String>(
                    (listOf("ZYRAX", "Hey ZYRAX", "Rocky", "WhatsApp", "YouTube", "TradingView") +
                        installedAppVocabulary.take(24))
                        .distinct()
                        .take(32)
                )
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, biasList)
            }
            if (readFd != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
            }
        }
    }

    private fun startPipeRecognizerSession(readFd: ParcelFileDescriptor) {
        if (!hasMicPermission() || _isMuted.value || _phase.value == VoicePipelinePhase.SPEAKING_RESPONSE) {
            runCatching { readFd.close() }
            isPipeSessionActive = false
            return
        }
        if (isRecognizerListening) {
            runCatching { readFd.close() }
            isPipeSessionActive = false
            return
        }
        closeActivePipeReadFd()
        activePipeReadFd = readFd
        currentRecognizerIsPipe = true
        pipeSessionReceivedCallbacks = false
        lastSessionPartialTranscript = ""

        val recognizer = ensureSpeechRecognizer()
        if (recognizer == null) {
            isRecognizerListening = false
            currentRecognizerIsPipe = false
            isPipeSessionActive = false
            closeActivePipeReadFd()
            pipeAudioSupported = false
            stopContinuousStandbyMonitor()
            return
        }
        val intent = buildRecognizerIntent(readFd)
        isRecognizerListening = true
        lastRecognizerActivityMs = System.currentTimeMillis()
        runCatching {
            recognizer.startListening(intent)
        }.onFailure {
            isRecognizerListening = false
            currentRecognizerIsPipe = false
            isPipeSessionActive = false
            closeActivePipeReadFd()
            pipeAudioSupported = false
            stopContinuousStandbyMonitor()
            recreateRecognizerAndRestartDirect(70L)
        }
    }

    private fun recreateRecognizerAndRestartDirect(delayMs: Long) {
        isRecognizerListening = false
        currentRecognizerIsPipe = false
        closeActivePipeReadFd()
        runCatching { speechRecognizer?.cancel() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        scheduleNextListen(delayMs)
    }

    private fun muteSystemEarconBriefly() {
        earconUnmuteRunnable?.let { mainHandler.removeCallbacks(it) }
        if (!earconMutedSystem && !audioManager.isStreamMute(AudioManager.STREAM_SYSTEM)) {
            runCatching {
                audioManager.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE, 0)
                earconMutedSystem = true
            }
        }
        if (!earconMutedNotif && !audioManager.isStreamMute(AudioManager.STREAM_NOTIFICATION)) {
            runCatching {
                audioManager.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE, 0)
                earconMutedNotif = true
            }
        }
        val restore = Runnable { restoreSystemEarconIfMuted() }
        earconUnmuteRunnable = restore
        mainHandler.postDelayed(restore, 380L)
    }

    private fun restoreSystemEarconIfMuted() {
        earconUnmuteRunnable?.let { mainHandler.removeCallbacks(it) }
        earconUnmuteRunnable = null
        if (earconMutedSystem) {
            runCatching { audioManager.adjustStreamVolume(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE, 0) }
            earconMutedSystem = false
        }
        if (earconMutedNotif) {
            runCatching { audioManager.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE, 0) }
            earconMutedNotif = false
        }
    }

    private fun startDirectRecognizerSession() {
        if (!hasMicPermission() || _isMuted.value) return
        if (_phase.value == VoicePipelinePhase.STOPPED || _phase.value == VoicePipelinePhase.SPEAKING_RESPONSE) return
        if (isRecognizerListening || voskDirectJob?.isActive == true) return

        stopContinuousStandbyMonitor()
        currentRecognizerIsPipe = false
        lastSessionPartialTranscript = ""

        val voskDir = if (!hasInternetTransport()) offlineModelManager?.getVoskModelDirIfReady() else null
        if (voskDir != null) {
            startVoskDirectCommandSession(voskDir)
            return
        }

        val recognizer = ensureSpeechRecognizer()
        if (recognizer == null) {
            isRecognizerListening = false
            val voskFallbackDir = offlineModelManager?.getVoskModelDirIfReady()
            if (voskFallbackDir != null) {
                startVoskDirectCommandSession(voskFallbackDir)
            } else if (alwaysOnEnabled && !_isMuted.value) {
                _phase.value = VoicePipelinePhase.WAKE_WORD_STANDBY
                startContinuousStandbyMonitor()
            } else {
                _statusDetail.value = "Speech recognizer unavailable on device"
                _phase.value = VoicePipelinePhase.STOPPED
            }
            return
        }
        val intent = buildRecognizerIntent(readFd = null)
        isRecognizerListening = true
        lastRecognizerActivityMs = System.currentTimeMillis()
        muteSystemEarconBriefly()
        runCatching {
            recognizer.startListening(intent)
        }.onFailure {
            isRecognizerListening = false
            restoreSystemEarconIfMuted()
            if (alwaysOnEnabled && !_isMuted.value) {
                _phase.value = VoicePipelinePhase.WAKE_WORD_STANDBY
                startContinuousStandbyMonitor()
            } else {
                _statusDetail.value = "Speech recognizer unavailable on device"
                _phase.value = VoicePipelinePhase.STOPPED
            }
        }
    }

    private fun startVoskDirectCommandSession(modelDir: java.io.File) {
        stopVoskDirectCapture()
        voskDirectJob = engineScope.launch(Dispatchers.IO) {
            if (!voskOfflineStt.prepareSession(modelDir)) {
                return@launch
            }
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            }.getOrNull() ?: return@launch

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder.release() }
                return@launch
            }

            _statusDetail.value = "Offline Voice (Vosk) • Listening, Sir..."
            val chunk = ShortArray(512)
            var sawSpeech = false
            var lastSpeechMs = System.currentTimeMillis()
            val startedMs = lastSpeechMs
            var capturedText = ""

            try {
                recorder.startRecording()
                while (isActive &&
                    !_isMuted.value &&
                    _phase.value != VoicePipelinePhase.SPEAKING_RESPONSE &&
                    _phase.value != VoicePipelinePhase.STOPPED
                ) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read <= 0) break

                    var sumSq = 0.0
                    var peak = 0
                    for (i in 0 until read) {
                        val sVal = chunk[i].toInt()
                        val absV = if (sVal < 0) -sVal else sVal
                        if (absV > peak) peak = absV
                        val norm = sVal / 32768.0
                        sumSq += norm * norm
                    }
                    val rms = sqrt(sumSq / read).toFloat()
                    _rmsLevel.value = (rms * 4.2f).coerceIn(0.05f, 1.0f)

                    val now = System.currentTimeMillis()
                    if (vad.isSpeechOverThreshold(rms, peak)) {
                        sawSpeech = true
                        lastSpeechMs = now
                    }
                    val step = voskOfflineStt.acceptPcmSamples(chunk, read)
                    if (step.partialText.isNotBlank()) {
                        _partialTranscript.value = step.partialText
                    }
                    if (step.didFinalize && step.finalizedText.isNotBlank()) {
                        capturedText = step.finalizedText
                        break
                    }
                    if (sawSpeech && now - lastSpeechMs > 1_000L) {
                        capturedText = voskOfflineStt.flushFinalResult()
                        break
                    }
                    if (!sawSpeech && now - startedMs > 9000L) {
                        break
                    }
                    if (now - startedMs > 15_000L) {
                        capturedText = voskOfflineStt.flushFinalResult()
                        break
                    }
                }
            } catch (_: Throwable) {
                // Handled below
            } finally {
                _rmsLevel.value = 0f
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                voskOfflineStt.resetSession()
            }

            if (isActive && !_isMuted.value && _phase.value != VoicePipelinePhase.STOPPED) {
                val finalOut = capturedText.trim()
                mainHandler.post { handleRecognizedText(finalOut, isFinal = true) }
            }
        }
    }

    private fun createBestSpeechRecognizer(): SpeechRecognizer {
        // Explicitly bind to Google's full Speech Services when installed (avoiding our own
        // ZyraxRecognitionService hop or weaker OEM recognizers), and only use on-device mode when truly offline.
        if (!forceStandardRecognizer &&
            !hasInternetTransport() &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        ) {
            return SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        }
        val preferred = findBestExternalRecognizerComponent()
        if (preferred != null) {
            val bound = runCatching { SpeechRecognizer.createSpeechRecognizer(context, preferred) }.getOrNull()
            if (bound != null) return bound
        }
        return SpeechRecognizer.createSpeechRecognizer(context)
    }

    private fun findBestExternalRecognizerComponent(): ComponentName? {
        val matches = runCatching {
            context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
        }.getOrNull().orEmpty()
            .mapNotNull { it.serviceInfo }
            .filter { it.packageName != context.packageName }
        if (matches.isEmpty()) return null
        val preferredPackages = listOf(
            "com.google.android.tts",
            "com.google.android.googlequicksearchbox",
            "com.google.android.as"
        )
        for (pkg in preferredPackages) {
            val hit = matches.firstOrNull { it.packageName == pkg }
            if (hit != null) return ComponentName(hit.packageName, hit.name)
        }
        return matches.first().let { ComponentName(it.packageName, it.name) }
    }

    private fun mapRecognizerError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Always listening — ready when you speak"
        SpeechRecognizer.ERROR_AUDIO -> "Microphone busy — retrying..."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice recognition offline — retrying..."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission needed"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Voice service busy — retrying..."
        else -> "Voice standby"
    }

    private fun handleRecognizedText(text: String, isFinal: Boolean) {
        if (!isFinal || _isMuted.value) return
        followUpDirectTryActive = false
        _partialTranscript.value = ""

        if (text.isBlank()) {
            if (alwaysOnEnabled) {
                _phase.value = VoicePipelinePhase.WAKE_WORD_STANDBY
                _statusDetail.value = "Always listening — \"Hey ZYRAX\", \"Yo Zy\", or \"Rax\""
                startContinuousStandbyMonitor()
            } else {
                continuousSession = false
                sessionChimePlayed = false
                _phase.value = VoicePipelinePhase.STOPPED
                _statusDetail.value = "Voice standby"
            }
            return
        }

        if (ContextualWakeDetector.isBargeInCommand(text) && _phase.value == VoicePipelinePhase.SPEAKING_RESPONSE) {
            interruptSpeech()
            onBargeInTriggered?.invoke()
            startSingleCommandCapture(keepConversationLoop = true, playChime = false)
            return
        }

        if (_phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY) {
            val wakeEval = ContextualWakeDetector.evaluate(text, inActiveConversation = false)
            when (wakeEval.intent) {
                WakeIntent.CASUAL_MENTION -> {
                    if (alwaysOnEnabled) startContinuousStandbyMonitor()
                }
                WakeIntent.DIRECT_WAKE -> {
                    val remainder = wakeEval.remainder
                    onWakeDetected?.invoke(remainder)
                    if (remainder.isNotBlank()) {
                        _phase.value = VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE
                        lastActiveCommandEnteredAtMs = System.currentTimeMillis()
                        continuousSession = true
                        _statusDetail.value = "On it, Sir..."
                        onCommandCaptured?.invoke(remainder)
                    } else {
                        _phase.value = VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE
                        lastActiveCommandEnteredAtMs = System.currentTimeMillis()
                        continuousSession = true
                        val reply = onProvideWakeGreeting?.invoke()?.takeIf { it.isNotBlank() }
                            ?: WakeGreetingCatalog.nextFallbackGreeting()
                        _statusDetail.value = reply.take(64)
                        speak(reply, followUpListen = true)
                    }
                }
                WakeIntent.NONE -> {
                    val activeFollowUp = continuousSession && System.currentTimeMillis() <= followUpExpiresAtMs
                    if (!activeFollowUp) {
                        continuousSession = false
                        followUpExpiresAtMs = 0L
                    }
                    if (userFacingActive || activeFollowUp) {
                        _phase.value = VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE
                        lastActiveCommandEnteredAtMs = System.currentTimeMillis()
                        continuousSession = true
                        followUpExpiresAtMs = System.currentTimeMillis() + 20_000L
                        _statusDetail.value = "On it, Sir..."
                        onCommandCaptured?.invoke(text)
                    } else if (alwaysOnEnabled) {
                        startContinuousStandbyMonitor()
                    }
                }
            }
            return
        }

        if (_phase.value == VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE) {
            val eval = ContextualWakeDetector.evaluate(text, inActiveConversation = true)
            if (eval.intent == WakeIntent.CASUAL_MENTION && !userFacingActive) {
                onCommandHandlingFinished(expectFollowUp = true)
                return
            }
            val cleanedCommand = if (eval.intent == WakeIntent.DIRECT_WAKE && eval.remainder.isNotBlank()) {
                eval.remainder
            } else {
                text
            }
            lastActiveCommandEnteredAtMs = System.currentTimeMillis()
            _statusDetail.value = "On it, Sir..."
            warmUpTtsConnectionAsync()
            onCommandCaptured?.invoke(cleanedCommand)
        }
    }

    internal fun matchesWakePhrase(text: String): Boolean =
        ContextualWakeDetector.evaluate(text, inActiveConversation = false).intent == WakeIntent.DIRECT_WAKE

    internal fun stripWakePhrase(text: String): String {
        val eval = ContextualWakeDetector.evaluate(text, inActiveConversation = true)
        return if (eval.intent != WakeIntent.NONE) eval.remainder else text.trim()
    }

    internal fun sanitizeSpeechInput(raw: String): String {
        val preCleaned = magpieTtsClient?.sanitizeForSpeech(raw) ?: raw
        return VoiceNaturalnessSanitizer.cleanForVoice(preCleaned)
    }

    private fun scheduleNextListen(delayMs: Long) {
        pendingListenRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            pendingListenRunnable = null
            if ((alwaysOnEnabled || continuousSession) &&
                !_isMuted.value &&
                _phase.value != VoicePipelinePhase.SPEAKING_RESPONSE
            ) {
                startDirectRecognizerSession()
            }
        }
        pendingListenRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun startAlwaysOnWatchdog() {
        if (watchdogJob?.isActive == true) return
        watchdogJob = engineScope.launch {
            while (isActive && alwaysOnEnabled) {
                kotlinx.coroutines.delay(1500L)
                if (!alwaysOnEnabled || _isMuted.value || !hasMicPermission()) continue
                if (_phase.value == VoicePipelinePhase.SPEAKING_RESPONSE) continue

                val now = System.currentTimeMillis()
                if (continuousSession && followUpExpiresAtMs > 0L && now > followUpExpiresAtMs) {
                    continuousSession = false
                    followUpExpiresAtMs = 0L
                    if (_phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY) {
                        _statusDetail.value = if (shouldUseVoskOfflineStt()) {
                            "Offline Voice (Vosk) • Listening for \"Hey ZYRAX\""
                        } else {
                            "Always listening for \"Hey ZYRAX\""
                        }
                    }
                }
                val stalledRecognizer = isRecognizerListening &&
                    (now - lastRecognizerActivityMs > 16_000L)
                val stuckActivePhase = _phase.value == VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE &&
                    !isRecognizerListening &&
                    !isPipeSessionActive &&
                    voskDirectJob?.isActive != true &&
                    (now - lastActiveCommandEnteredAtMs > 15_000L)

                when {
                    stalledRecognizer -> mainHandler.post {
                        isRecognizerListening = false
                        currentRecognizerIsPipe = false
                        closeActivePipeReadFd()
                        runCatching { speechRecognizer?.cancel() }
                        runCatching { speechRecognizer?.destroy() }
                        speechRecognizer = null
                        _phase.value = VoicePipelinePhase.WAKE_WORD_STANDBY
                        _statusDetail.value = standbyStatusLabel()
                        mainHandler.postDelayed({
                            if (alwaysOnEnabled && !_isMuted.value && _phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY) {
                                startContinuousStandbyMonitor()
                            }
                        }, 280L)
                    }
                    stuckActivePhase -> {
                        _phase.value = VoicePipelinePhase.WAKE_WORD_STANDBY
                        _statusDetail.value = standbyStatusLabel()
                        startContinuousStandbyMonitor()
                    }
                    _phase.value == VoicePipelinePhase.WAKE_WORD_STANDBY &&
                        standbyMonitorJob?.isActive != true &&
                        !isRecognizerListening &&
                        voskDirectJob?.isActive != true &&
                        pendingListenRunnable == null -> {
                        startContinuousStandbyMonitor()
                    }
                }
            }
        }
    }

    private fun requestAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req)
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        }
    }

    fun release() {
        stopAllListening()
        interruptSpeech()
        restoreSystemEarconIfMuted()
        voskOfflineStt.release()
        engineScope.cancel()
    }

    companion object {
        internal fun splitIntoSpeechSentences(text: String): List<String> {
            val clean = text.trim()
            if (clean.length <= 52) return listOf(clean)

            val rawParts = clean.split(Regex("(?<=[.!?])\\s+"))
                .map { it.trim() }
                .filter { it.isNotBlank() }
            if (rawParts.isEmpty()) return listOf(clean)

            val expanded = mutableListOf<String>()
            rawParts.forEachIndexed { idx, part ->
                // Split opening sentence early (~22..52 chars) so first speech starts almost instantly
                if (idx == 0 && part.length > 52) {
                    val clauseSplit = findNaturalClauseBreak(part, minPos = 20, maxPos = 52)
                        .takeIf { it > 0 }
                        ?: findWordBreakNear(part, minPos = 22, targetPos = 48)
                    if (clauseSplit > 0) {
                        expanded.add(part.substring(0, clauseSplit).trim())
                        val tail = part.substring(clauseSplit).trim()
                        if (tail.isNotBlank()) expanded.add(tail)
                        return@forEachIndexed
                    }
                }
                expanded.add(part)
            }

            val merged = mutableListOf<String>()
            var idx = 0
            // Keep opening chunk crisp and responsive (<= 56 chars) so Magpie returns first audio rapidly
            val first = expanded[0]
            if (expanded.size > 1 && first.length <= 18 && first.length + 1 + expanded[1].length <= 56) {
                merged.add("$first ${expanded[1]}")
                idx = 2
            } else {
                merged.add(first)
                idx = 1
            }

            val current = StringBuilder()
            while (idx < expanded.size) {
                val part = expanded[idx]
                if (current.isNotEmpty() && current.length + 1 + part.length > 175) {
                    merged.add(current.toString().trim())
                    current.setLength(0)
                }
                if (current.isNotEmpty()) current.append(' ')
                current.append(part)
                idx++
            }
            if (current.isNotEmpty()) merged.add(current.toString().trim())
            return merged.ifEmpty { listOf(clean) }
        }

        private fun findNaturalClauseBreak(sentence: String, minPos: Int, maxPos: Int): Int {
            val upper = minOf(maxPos, sentence.length - 12)
            if (upper <= minPos) return -1
            for (i in upper downTo minPos) {
                val ch = sentence[i]
                val next = sentence.getOrNull(i + 1)
                if ((ch == ',' || ch == ';' || ch == '—' || ch == ':') && next == ' ') {
                    return i + 2
                }
            }
            return -1
        }

        private fun findWordBreakNear(sentence: String, minPos: Int, targetPos: Int): Int {
            val upper = minOf(targetPos, sentence.length - 12)
            if (upper <= minPos) return -1
            for (i in upper downTo minPos) {
                if (sentence[i] == ' ') return i + 1
            }
            return -1
        }
    }
}
