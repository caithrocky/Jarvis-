package com.example.voice

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.View
import com.example.JarvisApplication
import com.example.MainActivity
import com.example.assistant.AccessibilityDiagnostics
import com.example.assistant.JarvisAccessibilityClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Android OS VoiceInteractionService registration for Z.Y.R.A.X.
 *
 * When Rocky sets ZYRAX as the system's Default Digital Assistant:
 * 1. Android binds this service persistently across app closes & device reboots.
 * 2. ZYRAX holds an official Android 14+ foreground-service microphone exemption,
 *    keeping "Hey ZYRAX" wake-word detection active even when the app is swiped away.
 * 3. Hardware assist triggers (power-button hold / corner swipe) capture OS screen
 *    context and summon ZYRAX immediately.
 */
class ZyraxVoiceInteractionService : VoiceInteractionService() {

    private val serviceScope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.Main.immediate +
            AccessibilityDiagnostics.coroutineExceptionHandler("ZyraxVoiceInteractionService", affectsAccessibilityHealth = false)
    )

    override fun onReady() {
        super.onReady()
        isBound = true
        val app = application as? JarvisApplication ?: return
        app.commandCoordinator.attachVoiceEngineCallbacks()
        serviceScope.launch {
            val settings = runCatching { app.preferencesRepository.settingsFlow.first() }.getOrNull()
            if (settings?.wakeWordEnabled == true && app.voiceEngine.hasMicPermission() && !app.voiceEngine.isMuted.value) {
                JarvisVoiceService.start(this@ZyraxVoiceInteractionService, allowFromResumedActivity = true)
            }
            JarvisQuickListenTileService.syncTileState(this@ZyraxVoiceInteractionService)
        }
    }

    override fun onShutdown() {
        isBound = false
        serviceScope.cancel()
        super.onShutdown()
    }

    companion object {
        @Volatile
        var isBound: Boolean = false
            private set

        fun isAssistantDefault(context: Context): Boolean {
            if (isBound) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = context.getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                    return runCatching { rm.isRoleHeld(RoleManager.ROLE_ASSISTANT) }.getOrDefault(false)
                }
            }
            val configured = runCatching {
                Settings.Secure.getString(context.contentResolver, "voice_interaction_service").orEmpty() +
                    " " +
                    Settings.Secure.getString(context.contentResolver, "assistant").orEmpty()
            }.getOrDefault("")
            return configured.contains(context.packageName, ignoreCase = true)
        }

        fun buildRequestDefaultAssistantIntent(context: Context): Intent {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val rm = context.getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && !rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                    return rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
                }
            }
            return Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
        }
    }
}

class ZyraxVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = ZyraxVoiceInteractionSession(this)
}

class ZyraxVoiceInteractionSession(private val hostContext: Context) : VoiceInteractionSession(hostContext) {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreateContentView(): View {
        // Keep session window lightweight & invisible so Mini Orb or MainActivity takes visual focus cleanly
        return View(hostContext)
    }

    @Suppress("DEPRECATION")
    override fun onHandleAssist(data: Bundle?, structure: AssistStructure?, content: AssistContent?) {
        super.onHandleAssist(data, structure, content)
        val app = hostContext.applicationContext as? JarvisApplication ?: return
        val webUrl = content?.webUri?.toString()?.takeIf { it.isNotBlank() }
        val extractedText = extractAssistStructureText(structure)
        app.commandCoordinator.updateOsAssistContext(webUrl, extractedText)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val app = hostContext.applicationContext as? JarvisApplication ?: run {
            finish()
            return
        }
        wakeScreenBriefly()
        app.commandCoordinator.attachVoiceEngineCallbacks()

        if (!app.voiceEngine.hasMicPermission()) {
            val mainIntent = Intent(hostContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                action = Intent.ACTION_ASSIST
                putExtra(MainActivity.EXTRA_REQUEST_MIC_FROM_TILE, true)
            }
            runCatching { hostContext.startActivity(mainIntent) }
            mainHandler.postDelayed({ runCatching { finish() } }, 250L)
            return
        }

        if (app.voiceEngine.isMuted.value) {
            app.voiceEngine.setMuted(false)
        }
        JarvisVoiceService.start(hostContext, allowFromResumedActivity = true)

        if (!app.commandCoordinator.isAppInForeground && Settings.canDrawOverlays(hostContext)) {
            JarvisFloatingOrbService.start(hostContext, expandBubble = true, startListening = false)
            app.voiceEngine.startSingleCommandCapture(keepConversationLoop = true, playChime = false)
        } else {
            val mainIntent = Intent(hostContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                action = Intent.ACTION_ASSIST
            }
            runCatching { hostContext.startActivity(mainIntent) }
            app.voiceEngine.startSingleCommandCapture(keepConversationLoop = true, playChime = false)
        }

        // Allow onHandleAssist to finish delivering screen structure before closing the transparent system window
        mainHandler.postDelayed({
            runCatching {
                hide()
                finish()
            }
        }, 350L)
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenBriefly() {
        val pm = hostContext.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (!pm.isInteractive) {
            runCatching {
                pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "JarvisAI::AssistSessionWake"
                ).acquire(15_000L)
            }
        }
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { JarvisAccessibilityClient.wakeScreenBriefly(hostContext, 15_000L) }
        }
    }

    private fun extractAssistStructureText(structure: AssistStructure?): String? {
        if (structure == null || structure.windowNodeCount <= 0) return null
        val sb = StringBuilder()
        val seen = LinkedHashSet<String>()

        fun visitNode(node: AssistStructure.ViewNode?) {
            if (node == null || sb.length >= 1600) return
            val label = sequenceOf(
                node.text?.toString(),
                node.contentDescription?.toString(),
                node.hint
            )
                .mapNotNull { it?.trim() }
                .firstOrNull { it.isNotBlank() && it.length in 2..220 }
            if (label != null && seen.add(label)) {
                if (sb.isNotEmpty()) sb.append(" | ")
                sb.append(label)
            }
            for (i in 0 until node.childCount) {
                if (sb.length >= 1600) break
                visitNode(node.getChildAt(i))
            }
        }

        for (w in 0 until structure.windowNodeCount) {
            val window = structure.getWindowNodeAt(w)
            val title = window.title?.toString()?.trim()
            if (!title.isNullOrBlank() && seen.add(title)) {
                sb.append("Window: ").append(title)
            }
            visitNode(window.rootViewNode)
            if (sb.length >= 1600) break
        }
        return sb.toString().trim().takeIf { it.isNotBlank() }
    }
}

/**
 * Compliant Android RecognitionService bound by VoiceInteractionService.
 * Delegates to the device's system speech recognizer (excluding ZYRAX itself to avoid recursion).
 */
class ZyraxRecognitionService : RecognitionService() {

    private var delegateRecognizer: SpeechRecognizer? = null

    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        if (listener == null) return
        val targetComponent = findExternalRecognizerComponent()
        val recognizer = runCatching {
            if (targetComponent != null) {
                SpeechRecognizer.createSpeechRecognizer(this, targetComponent)
            } else {
                null
            }
        }.getOrNull()

        if (recognizer == null) {
            runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) }
            return
        }

        runCatching { delegateRecognizer?.destroy() }
        delegateRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                runCatching { listener.readyForSpeech(params ?: Bundle()) }
            }

            override fun onBeginningOfSpeech() {
                runCatching { listener.beginningOfSpeech() }
            }

            override fun onRmsChanged(rmsdB: Float) {
                runCatching { listener.rmsChanged(rmsdB) }
            }

            override fun onBufferReceived(buffer: ByteArray?) {
                if (buffer != null) runCatching { listener.bufferReceived(buffer) }
            }

            override fun onEndOfSpeech() {
                runCatching { listener.endOfSpeech() }
            }

            override fun onError(error: Int) {
                runCatching { listener.error(error) }
            }

            override fun onResults(results: Bundle?) {
                runCatching { listener.results(results ?: Bundle()) }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                runCatching { listener.partialResults(partialResults ?: Bundle()) }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val forwardIntent = recognizerIntent ?: Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        runCatching { recognizer.startListening(forwardIntent) }
            .onFailure { runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) } }
    }

    override fun onCancel(listener: Callback?) {
        runCatching { delegateRecognizer?.cancel() }
    }

    override fun onStopListening(listener: Callback?) {
        runCatching { delegateRecognizer?.stopListening() }
    }

    override fun onDestroy() {
        runCatching { delegateRecognizer?.destroy() }
        delegateRecognizer = null
        super.onDestroy()
    }

    private fun findExternalRecognizerComponent(): ComponentName? {
        val matches = runCatching {
            packageManager.queryIntentServices(Intent(SERVICE_INTERFACE), 0)
        }.getOrDefault(emptyList())
        val external = matches.firstOrNull {
            it.serviceInfo != null && it.serviceInfo.packageName != packageName
        } ?: return null
        return ComponentName(external.serviceInfo.packageName, external.serviceInfo.name)
    }
}
