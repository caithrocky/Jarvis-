package com.example.voice

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.JarvisApplication
import com.example.MainActivity
import com.example.assistant.AccessibilityDiagnostics
import com.example.assistant.JarvisAccessibilityClient
import com.example.assistant.MiniOrbStateMapper
import com.example.domain.model.MiniOrbVisualState
import com.example.domain.model.TaskExecutionProgress
import com.example.domain.model.TaskStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Translucent midnight-blue Glass Core Orb floating over Android screens.
 * Purely voice-first oral companion sharing conversation context, voice engine,
 * and central task execution with the full JARVIS application.
 */
class JarvisFloatingOrbService : Service() {

    private var windowManager: WindowManager? = null
    private val serviceScope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.Main.immediate +
            AccessibilityDiagnostics.coroutineExceptionHandler("JarvisFloatingOrbService", affectsAccessibilityHealth = false)
    )

    private var rootContainer: LinearLayout? = null
    private var orbView: GlassCoreOrbView? = null
    private var bubbleCard: LinearLayout? = null
    private var statusTitleView: TextView? = null
    private var speakerPillView: TextView? = null
    private var userPromptView: TextView? = null
    private var replyBodyView: TextView? = null
    private var confirmRowView: LinearLayout? = null
    private var micActionBtn: Button? = null
    private var muteActionBtn: Button? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var isExpanded = false

    private var overlayContext: Context? = null

    override fun onCreate() {
        super.onCreate()
        activeServiceRef = java.lang.ref.WeakReference(this)
        AccessibilityDiagnostics.installUncaughtExceptionReporter(applicationContext ?: this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            (application as? JarvisApplication)?.commandCoordinator?.orbLifecycle?.setExpanded(false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val app = application as? JarvisApplication
        if (app == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val expandOnStart = intent?.getBooleanExtra(EXTRA_EXPAND, false) == true
        if (rootContainer == null) {
            val created = runCatching { createOverlayViews() }
                .onFailure { AccessibilityDiagnostics.recordNonFatalError("FloatingOrb.createOverlayViews", it, this, affectsAccessibilityHealth = false) }
                .getOrDefault(false)
            if (!created) {
                stopSelf()
                return START_NOT_STICKY
            }
        }
        setExpanded(expandOnStart)
        app.commandCoordinator.orbLifecycle.setOnAutoSleep {
            setExpanded(false)
        }
        if (app.voiceEngine.hasMicPermission() && !app.voiceEngine.isMuted.value) {
            app.voiceEngine.ensureAlwaysListeningStandby()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (activeServiceRef?.get() === this) activeServiceRef = null
        serviceScope.cancel()
        orbView?.stopAnim()
        rootContainer?.let { view ->
            runCatching { windowManager?.removeViewImmediate(view) }
                .onFailure { runCatching { windowManager?.removeView(view) } }
        }
        rootContainer = null
        overlayContext = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayViews(): Boolean {
        val app = application as? JarvisApplication ?: return false
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val uiCtx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                val defaultDisplay = dm?.getDisplay(Display.DEFAULT_DISPLAY)
                val displayCtx = if (defaultDisplay != null) createDisplayContext(defaultDisplay) else this
                displayCtx.createWindowContext(overlayType, null)
            }.getOrDefault(this)
        } else {
            this
        }
        overlayContext = uiCtx
        val wm = (uiCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
            ?: windowManager
            ?: return false
        windowManager = wm

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(20)
            y = dp(148)
        }
        layoutParams = params

        val container = LinearLayout(uiCtx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
        }

        val orbSize = dp(GlassOrbVisualSpec.CONTAINER_SIZE_DP.toInt())
        val orb = GlassCoreOrbView(uiCtx).apply {
            layoutParams = LinearLayout.LayoutParams(orbSize, orbSize)
            contentDescription = "ZYRAX Glass Core Orb"
        }

        // Drag + oral tap gesture handler
        var initialX = 0
        var initialY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var moved = false
        orb.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) {
                        moved = true
                        params.x = initialX + dx
                        params.y = initialY + dy
                        runCatching { wm.updateViewLayout(container, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        val nextExpand = !isExpanded
                        setExpanded(nextExpand)
                        app.commandCoordinator.orbLifecycle.touchActivity()
                        if (app.voiceEngine.phase.value == VoicePipelinePhase.SPEAKING_RESPONSE) {
                            app.voiceEngine.interruptSpeech()
                        } else if (!app.voiceEngine.isMuted.value && app.voiceEngine.hasMicPermission()) {
                            app.voiceEngine.ensureAlwaysListeningStandby()
                        }
                    }
                    true
                }
                else -> false
            }
        }

        // Translucent Midnight-Glass Companion Card (100% oral, zero typing UI)
        val cardBg = GradientDrawable().apply {
            setColor(Color.argb(232, 8, 15, 34))
            cornerRadius = dp(20).toFloat()
            setStroke(dp(1), Color.argb(140, 108, 200, 255))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBg
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(308), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
            visibility = View.GONE
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(this).apply {
            text = "Z.Y.R.A.X • Companion"
            setTextColor(Color.rgb(96, 214, 255))
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val openAppBtn = createMiniButton("Full App", bgColor = Color.argb(190, 22, 68, 138)) {
            app.commandCoordinator.sessionManager.onExplicitSwitchToFullApp()
            val launch = Intent(this@JarvisFloatingOrbService, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            runCatching { startActivity(launch) }
                .onFailure { AccessibilityDiagnostics.recordNonFatalError("FloatingOrb.openApp", it, this@JarvisFloatingOrbService, affectsAccessibilityHealth = false) }
            app.commandCoordinator.manualOrbPinned = false
            setExpanded(false)
            stopSelf()
        }
        val closeOrbBtn = createMiniButton("Sleep", bgColor = Color.argb(180, 30, 41, 68)) {
            app.commandCoordinator.manualOrbPinned = false
            app.commandCoordinator.orbLifecycle.setStayAwakePinned(false)
            app.commandCoordinator.sessionManager.setStayAwakePinned(false)
            setExpanded(false)
            stopSelf()
        }
        headerRow.addView(titleTv)
        headerRow.addView(openAppBtn)
        headerRow.addView(closeOrbBtn)

        val speakerTv = TextView(this).apply {
            text = "Companion Orb • Ready"
            setTextColor(Color.rgb(45, 212, 191))
            textSize = 11f
            setPadding(dp(2), dp(3), dp(2), dp(2))
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(96)
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(6)
            }
        }
        val transcriptStack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val userTv = TextView(this).apply {
            text = ""
            setTextColor(Color.rgb(125, 211, 252))
            textSize = 11.5f
            setPadding(0, 0, 0, dp(3))
            visibility = View.GONE
        }
        val bodyTv = TextView(this).apply {
            text = "Listening for you, Sir — speak naturally anytime."
            setTextColor(Color.rgb(238, 244, 255))
            textSize = 13f
        }
        transcriptStack.addView(userTv)
        transcriptStack.addView(bodyTv)
        scroll.addView(transcriptStack)

        val confirmRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
            visibility = View.GONE
        }
        val confirmSendBtn = createMiniButton("Send", bgColor = Color.argb(225, 16, 185, 129)) {
            app.commandCoordinator.orbLifecycle.touchActivity()
            app.commandCoordinator.submitQuery("Yes, send it", fromVoice = false)
        }
        val confirmCancelBtn = createMiniButton("Cancel", bgColor = Color.argb(215, 190, 38, 56)) {
            app.commandCoordinator.orbLifecycle.touchActivity()
            app.commandCoordinator.submitQuery("Cancel", fromVoice = false)
        }
        confirmRow.addView(confirmSendBtn)
        confirmRow.addView(confirmCancelBtn)

        val actionsRowPrimary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val speakBtn = createMiniButton("Voice Ready") {
            app.commandCoordinator.orbLifecycle.touchActivity()
            when {
                app.voiceEngine.phase.value == VoicePipelinePhase.SPEAKING_RESPONSE -> {
                    app.voiceEngine.interruptSpeech()
                    app.voiceEngine.ensureAlwaysListeningStandby()
                }
                app.voiceEngine.isMuted.value -> {
                    app.voiceEngine.setMuted(false)
                    app.voiceEngine.ensureAlwaysListeningStandby()
                }
                else -> app.voiceEngine.ensureAlwaysListeningStandby()
            }
        }
        val muteBtn = createMiniButton("Mute", bgColor = Color.argb(190, 68, 56, 128)) {
            app.commandCoordinator.orbLifecycle.touchActivity()
            app.voiceEngine.toggleMute()
        }
        val abortBtn = createMiniButton("Abort", bgColor = Color.argb(205, 190, 38, 56)) {
            app.commandCoordinator.abortAllPendingActions()
        }
        val guideBtn = createMiniButton("Guide") {
            app.commandCoordinator.orbLifecycle.touchActivity()
            app.commandCoordinator.submitQuery("Guide me on this screen", fromVoice = false)
        }
        actionsRowPrimary.addView(speakBtn)
        actionsRowPrimary.addView(muteBtn)
        actionsRowPrimary.addView(abortBtn)
        actionsRowPrimary.addView(guideBtn)

        val actionsRowSecondary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(5)
            }
        }
        val likeBtn = createMiniButton("Like") {
            app.commandCoordinator.orbLifecycle.touchActivity()
            app.commandCoordinator.submitQuery("Like this post", fromVoice = false)
        }
        val backBtn = createMiniButton("Back") {
            app.commandCoordinator.orbLifecycle.touchActivity()
            serviceScope.launch {
                val nav = JarvisAccessibilityClient.performGlobalNavigation(this@JarvisFloatingOrbService, "back")
                if (!nav.success) {
                    app.commandCoordinator.submitQuery("Go back", fromVoice = false)
                }
            }
        }
        val stayBtn = createMiniButton("Stay") {
            app.commandCoordinator.orbLifecycle.touchActivity()
            app.commandCoordinator.submitQuery("Stay here", fromVoice = false)
        }
        val minBtn = createMiniButton("Hide") {
            setExpanded(false)
        }
        actionsRowSecondary.addView(likeBtn)
        actionsRowSecondary.addView(backBtn)
        actionsRowSecondary.addView(stayBtn)
        actionsRowSecondary.addView(minBtn)

        card.addView(headerRow)
        card.addView(speakerTv)
        card.addView(scroll)
        card.addView(confirmRow)
        card.addView(actionsRowPrimary)
        card.addView(actionsRowSecondary)

        container.addView(orb)
        container.addView(card)

        rootContainer = container
        orbView = orb
        bubbleCard = card
        statusTitleView = titleTv
        speakerPillView = speakerTv
        userPromptView = userTv
        replyBodyView = bodyTv
        confirmRowView = confirmRow
        micActionBtn = speakBtn
        muteActionBtn = muteBtn

        val added = runCatching {
            wm.addView(container, params)
            true
        }.onFailure { err ->
            AccessibilityDiagnostics.recordNonFatalError("FloatingOrb.addView", err, this, affectsAccessibilityHealth = false)
        }.getOrDefault(false)
        if (!added) {
            rootContainer = null
            orbView = null
            bubbleCard = null
            return false
        }
        orb.startAnim()

        serviceScope.launch {
            combine(
                app.preferencesRepository.settingsFlow,
                app.voiceEngine.isMuted,
                app.commandCoordinator.suppressScreenAwakeTemporarily
            ) { settings, muted, suppressed ->
                settings.keepScreenAwakeWhileActive && (settings.wakeWordEnabled || !muted) && !suppressed
            }.collectLatest { keepAwake ->
                val p = layoutParams ?: return@collectLatest
                val hasFlag = (p.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
                if (keepAwake != hasFlag) {
                    p.flags = if (keepAwake) {
                        p.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                    } else {
                        p.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
                    }
                    runCatching {
                        rootContainer?.let { wm.updateViewLayout(it, p) }
                    }
                }
            }
        }

        serviceScope.launch {
            val voiceBundle = combine(
                app.voiceEngine.phase,
                app.voiceEngine.rmsLevel,
                app.voiceEngine.partialTranscript,
                app.voiceEngine.isMuted,
                app.voiceEngine.lastSpeakerState
            ) { phase, rms, partial, muted, speakerState ->
                VoiceSnapshot(phase, rms, partial, muted, speakerState, app.voiceEngine.speakerConfidence.value)
            }

            val coordinatorBundle = combine(
                app.commandCoordinator.isProcessing,
                app.commandCoordinator.streamingReply,
                app.commandCoordinator.lastAssistantReply,
                app.commandCoordinator.taskProgress,
                app.commandCoordinator.pendingConfirmationSummary
            ) { processing, streaming, lastReply, taskProg, pendingConfirm ->
                CoordinatorSnapshot(processing, streaming, lastReply, taskProg, pendingConfirm)
            }

            val lifecycleBundle = combine(
                app.commandCoordinator.orbLifecycle.wakeFlashActive,
                app.commandCoordinator.orbLifecycle.terminalFlash,
                app.commandCoordinator.orbLifecycle.isOrbExpanded
            ) { wakeFlash, termFlash, expanded ->
                LifecycleSnapshot(wakeFlash, termFlash, expanded)
            }

            combine(
                voiceBundle,
                coordinatorBundle,
                lifecycleBundle,
                app.commandCoordinator.lastUserPrompt
            ) { v, c, l, lastPrompt ->
                OverlayStateSnapshot(v, c.copy(lastUserPrompt = lastPrompt), l)
            }.collectLatest { snap ->
                val v = snap.voice
                val c = snap.coordinator
                val l = snap.lifecycle

                val visualState = MiniOrbStateMapper.resolve(
                    isMuted = v.isMuted,
                    voicePhase = v.phase,
                    isAiProcessing = c.processing,
                    taskProgress = c.taskProgress,
                    wakeFlashActive = l.wakeFlash,
                    terminalFlash = l.terminalFlash
                )

                val busy = c.processing ||
                    v.phase == VoicePipelinePhase.SPEAKING_RESPONSE ||
                    v.phase == VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE ||
                    c.taskProgress.isBusy
                app.commandCoordinator.orbLifecycle.onInteractionBusy(busy)

                orb.updateCompanionVisuals(
                    visualState = visualState,
                    rmsLevel = v.rms,
                    taskFraction = c.taskProgress.fraction
                )

                titleTv.text = when (visualState) {
                    MiniOrbVisualState.MUTED -> "Z.Y.R.A.X • Muted"
                    MiniOrbVisualState.WAKE_DETECTED -> "Z.Y.R.A.X • Awake"
                    MiniOrbVisualState.LISTENING -> "Z.Y.R.A.X • Listening"
                    MiniOrbVisualState.UNDERSTANDING -> "Z.Y.R.A.X • Understanding"
                    MiniOrbVisualState.SPEAKING -> "Z.Y.R.A.X • Speaking"
                    MiniOrbVisualState.EXECUTING -> "Z.Y.R.A.X • Executing"
                    MiniOrbVisualState.SUCCESS -> "Z.Y.R.A.X • Complete"
                    MiniOrbVisualState.ERROR -> "Z.Y.R.A.X • Warning"
                    MiniOrbVisualState.STANDBY -> {
                        val focus = app.commandCoordinator.aiHudHeadline.value
                        if (!focus.isNullOrBlank()) "Z.Y.R.A.X • ${focus.take(26)}" else "Z.Y.R.A.X • Standby"
                    }
                }

                val confPct = (v.speakerConfidence * 100f).toInt().coerceIn(0, 100)
                speakerTv.text = when {
                    v.isMuted -> "Microphone muted • Tap Unmute anytime"
                    !c.pendingConfirmationSummary.isNullOrBlank() ->
                        "Confirm: ${c.pendingConfirmationSummary}"
                    c.taskProgress.stage != TaskStage.IDLE && c.taskProgress.detail.isNotBlank() ->
                        "${c.taskProgress.stage.label}: ${c.taskProgress.detail}"
                    v.speakerState == SpeakerMatchState.VERIFIED_OWNER ->
                        "Owner Verified ($confPct%) • Oral Conversation"
                    v.speakerState == SpeakerMatchState.VERIFIED_VOCAL_SHIFT ->
                        "Vocal Shift Adapted ($confPct%) • Verified Sir"
                    v.speakerState == SpeakerMatchState.UNRECOGNIZED_SPEAKER ->
                        "Unrecognized Speaker ($confPct%) • Locked"
                    else ->
                        "Companion Mode • Say \"Open full app\" anytime"
                }
                speakerTv.setTextColor(
                    when {
                        v.isMuted -> Color.rgb(148, 163, 184)
                        visualState == MiniOrbVisualState.ERROR || v.speakerState == SpeakerMatchState.UNRECOGNIZED_SPEAKER ->
                            Color.rgb(248, 113, 113)
                        !c.pendingConfirmationSummary.isNullOrBlank() -> Color.rgb(251, 191, 36)
                        visualState == MiniOrbVisualState.SUCCESS ||
                            v.speakerState == SpeakerMatchState.VERIFIED_OWNER ||
                            v.speakerState == SpeakerMatchState.VERIFIED_VOCAL_SHIFT ->
                            Color.rgb(45, 212, 191)
                        else -> Color.rgb(125, 211, 252)
                    }
                )

                speakBtn.text = when (v.phase) {
                    VoicePipelinePhase.SPEAKING_RESPONSE -> "Interrupt"
                    VoicePipelinePhase.ACTIVE_COMMAND_CAPTURE -> "Listening"
                    else -> if (v.isMuted) "Resume" else "Auto Mic"
                }
                muteBtn.text = if (v.isMuted) "Unmute" else "Mute"

                val showConfirmPills = !c.pendingConfirmationSummary.isNullOrBlank() &&
                    c.pendingConfirmationSummary.startsWith("Send ", ignoreCase = true)
                confirmRow.visibility = if (showConfirmPills) View.VISIBLE else View.GONE

                val userLine = when {
                    v.partial.isNotBlank() -> "You: \"${v.partial}\""
                    c.lastUserPrompt.isNotBlank() -> "You: \"${c.lastUserPrompt}\""
                    else -> ""
                }
                if (userLine.isNotBlank()) {
                    userTv.visibility = View.VISIBLE
                    userTv.text = userLine
                } else {
                    userTv.visibility = View.GONE
                }

                bodyTv.text = if (c.processing && c.streaming.isNotBlank()) {
                    c.streaming
                } else {
                    c.lastReply
                }
            }
        }
        return true
    }

    private fun createMiniButton(
        label: String,
        bgColor: Int = Color.argb(195, 22, 86, 178),
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 11f
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            minHeight = dp(34)
            minimumHeight = dp(34)
            minWidth = dp(44)
            minimumWidth = dp(44)
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun setExpanded(expand: Boolean) {
        isExpanded = expand
        val app = application as? JarvisApplication
        app?.commandCoordinator?.orbLifecycle?.setExpanded(expand)
        app?.voiceEngine?.setUserFacingActive(
            expand || (app.commandCoordinator.isAppInForeground)
        )
        bubbleCard?.visibility = if (expand) View.VISIBLE else View.GONE
    }

    private data class VoiceSnapshot(
        val phase: VoicePipelinePhase,
        val rms: Float,
        val partial: String,
        val isMuted: Boolean,
        val speakerState: SpeakerMatchState?,
        val speakerConfidence: Float
    )

    private data class CoordinatorSnapshot(
        val processing: Boolean,
        val streaming: String,
        val lastReply: String,
        val taskProgress: TaskExecutionProgress,
        val pendingConfirmationSummary: String?,
        val lastUserPrompt: String = ""
    )

    private data class LifecycleSnapshot(
        val wakeFlash: Boolean,
        val terminalFlash: MiniOrbVisualState?,
        val expanded: Boolean
    )

    private data class OverlayStateSnapshot(
        val voice: VoiceSnapshot,
        val coordinator: CoordinatorSnapshot,
        val lifecycle: LifecycleSnapshot
    )

    companion object {
        const val ACTION_SHOW = "com.example.voice.FLOATING_ORB_SHOW"
        const val ACTION_STOP = "com.example.voice.FLOATING_ORB_STOP"
        const val EXTRA_EXPAND = "extra_expand"
        const val EXTRA_START_LISTEN = "extra_start_listen"

        @Volatile
        private var activeServiceRef: java.lang.ref.WeakReference<JarvisFloatingOrbService>? = null

        fun temporarilyHideForCapture(hide: Boolean) {
            val svc = activeServiceRef?.get() ?: return
            svc.rootContainer?.post {
                svc.rootContainer?.visibility = if (hide) View.INVISIBLE else View.VISIBLE
            }
        }

        fun start(context: Context, expandBubble: Boolean = false, startListening: Boolean = false) {
            if (!Settings.canDrawOverlays(context)) return
            val intent = Intent(context, JarvisFloatingOrbService::class.java).apply {
                action = ACTION_SHOW
                putExtra(EXTRA_EXPAND, expandBubble)
                putExtra(EXTRA_START_LISTEN, startListening)
            }
            runCatching { context.startService(intent) }
                .onFailure { err ->
                    AccessibilityDiagnostics.recordNonFatalError("FloatingOrb.start", err, context, affectsAccessibilityHealth = false)
                }
        }

        fun stop(context: Context) {
            val intent = Intent(context, JarvisFloatingOrbService::class.java)
            runCatching { context.stopService(intent) }
                .onFailure { err ->
                    AccessibilityDiagnostics.recordNonFatalError("FloatingOrb.stop", err, context, affectsAccessibilityHealth = false)
                }
        }
    }
}
