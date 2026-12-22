package com.example.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.DeadObjectException
import android.os.Environment
import android.os.PowerManager
import android.provider.MediaStore
import android.text.InputType
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.security.SecureCredentialStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal object ScrollOrientationClassifier {
    private val horizontalClassTokens = listOf(
        "horizontalscrollview", "viewpager", "tablayout", "horizontallistview", "carousel"
    )

    fun isLikelyHorizontalClassName(classNameLower: String): Boolean =
        horizontalClassTokens.any { classNameLower.contains(it) }

    fun isLikelyHorizontalScrollable(
        classNameLower: String,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        screenHeight: Int
    ): Boolean {
        if (isLikelyHorizontalClassName(classNameLower)) return true
        val width = (right - left).coerceAtLeast(0)
        val height = (bottom - top).coerceAtLeast(0)
        if (width <= 0 || height <= 0 || screenHeight <= 0) return false
        return width > height * 1.35f && height < screenHeight * 0.28f
    }
}

internal object ScreenNodeMatcher {
    private val diacriticsRegex = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val nonAlnumRegex = Regex("[^a-z0-9\\s+@._'-]")
    private val leadingAsrVerbs = listOf(
        "please ", "can you ", "could you ", "zyrax ", "zyrex ",
        "top on ", "top ", "tap on ", "tapp on ", "tapp ", "tap ", "tab ",
        "touch ", "hit ", "push ", "click on ", "click ", "press on ", "press ",
        "select ", "choose ", "pick ", "open up ", "open ", "go to ", "switch to ",
        "the "
    )
    private val trailingNoise = listOf(" button", " tab", " key", " chat", " icon", " row", " option")
    private val fillerTokens = setOf("the", "a", "an", "on", "to", "in", "at", "of", "for", "my", "this", "that", "please")
    private val pureNoiseRegex = Regex(
        "^(?:\\d{1,2}:\\d{2}(?:\\s?[ap]m)?|\\d+\\+?|✓+|read|unread|yesterday|today|typing\\.{0,3}|no dp)$",
        RegexOption.IGNORE_CASE
    )
    private val kinshipGroups = listOf(
        listOf("mom", "mummy", "mum", "mommy", "mama", "mother", "ma"),
        listOf("dad", "daddy", "papa", "father", "pops"),
        listOf("bro", "brother"),
        listOf("sis", "sister"),
        listOf("grandma", "granny", "nana", "grandmother"),
        listOf("grandpa", "gramps", "grandfather")
    )

    fun normalizeForMatch(raw: String): String {
        if (raw.isBlank()) return ""
        val decomposed = Normalizer.normalize(raw, Normalizer.Form.NFD)
        val noDiacritics = diacriticsRegex.replace(decomposed, "")
        return noDiacritics
            .lowercase(Locale.US)
            .replace(nonAlnumRegex, " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun isPureBadgeOrTimestampNoise(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return true
        return pureNoiseRegex.matches(trimmed)
    }

    /**
     * Expands kinship/short contact nicknames (e.g. "mom" -> "mummy", "mum", "mommy", "mama", "mother")
     * while preserving exact query ordering first.
     */
    fun expandContactAliases(rawQuery: String): List<String> {
        val norm = normalizeForMatch(rawQuery)
        if (norm.isBlank()) return emptyList()
        val aliases = linkedSetOf(rawQuery.trim(), norm)
        val strippedMy = norm.removePrefix("my ").trim()
        if (strippedMy.isNotBlank() && strippedMy != norm) {
            aliases.add(strippedMy)
        }
        val tokens = strippedMy.split(' ').filter { it.isNotBlank() }
        for (token in tokens) {
            for (group in kinshipGroups) {
                if (token in group) {
                    for (syn in group) {
                        aliases.add(syn)
                        if (tokens.size > 1) {
                            aliases.add(tokens.joinToString(" ") { if (it == token) syn else it })
                        }
                    }
                }
            }
        }
        return aliases.filter { it.length >= 2 }
    }

    fun scoreContactMatch(
        candidateLabel: String,
        rawQuery: String,
        extraAliases: List<String> = emptyList()
    ): Int {
        var best = scoreTextMatch(candidateLabel, rawQuery)
        if (best <= 2) return best
        val aliasCandidates = (expandContactAliases(rawQuery) + extraAliases)
            .map { it.trim() }
            .filter { it.length >= 2 }
            .distinctBy { normalizeForMatch(it) }
        for ((idx, alias) in aliasCandidates.withIndex()) {
            val s = scoreTextMatch(candidateLabel, alias)
            if (s != Int.MAX_VALUE) {
                val penalty = if (idx == 0) 0 else 1
                best = minOf(best, s + penalty)
            }
        }
        return best
    }

    fun expandQueryVariants(rawQuery: String): List<String> {
        val norm = normalizeForMatch(rawQuery)
        if (norm.isBlank()) return emptyList()
        val variants = linkedSetOf(norm)

        var stripped = norm
        var changed = true
        while (changed) {
            changed = false
            for (prefix in leadingAsrVerbs) {
                if (stripped.startsWith(prefix) && stripped.length > prefix.length) {
                    stripped = stripped.removePrefix(prefix).trim()
                    changed = true
                    break
                }
            }
        }
        for (suffix in trailingNoise) {
            if (stripped.endsWith(suffix) && stripped.length > suffix.length + 1) {
                stripped = stripped.removeSuffix(suffix).trim()
            }
            if (norm.endsWith(suffix) && norm.length > suffix.length + 1) {
                variants.add(norm.removeSuffix(suffix).trim())
            }
        }
        if (stripped.isNotBlank()) variants.add(stripped)
        return variants.toList()
    }

    /**
     * Scores how well [candidateLabel] matches [rawQuery]. Lower is better; [Int.MAX_VALUE] means no match.
     */
    fun scoreTextMatch(
        candidateLabel: String,
        rawQuery: String,
        allowFuzzyEditDistance: Boolean = true
    ): Int {
        val candNorm = normalizeForMatch(candidateLabel)
        if (candNorm.isBlank()) return Int.MAX_VALUE
        val candTokens = candNorm.split(' ').filter { it.isNotBlank() }

        var best = Int.MAX_VALUE
        for ((vIdx, qNorm) in expandQueryVariants(rawQuery).withIndex()) {
            val variantPenalty = if (vIdx == 0) 0 else 1
            val isPureNumericQuery = qNorm.all(Char::isDigit)
            val s = if (isPureNumericQuery) {
                when {
                    candNorm == qNorm -> 0
                    candTokens.contains(qNorm) -> 3
                    else -> Int.MAX_VALUE
                }
            } else {
                when {
                    candNorm == qNorm -> 0
                    candNorm.startsWith("$qNorm ") || candNorm.startsWith(qNorm) -> 2
                    Regex("\\b${Regex.escape(qNorm)}\\b").containsMatchIn(candNorm) -> 3
                    qNorm.length >= 4 && candNorm.contains(qNorm) -> 4
                    else -> {
                        val qTokens = qNorm.split(' ').filter { it.isNotBlank() && it !in fillerTokens }
                        val effectiveQTokens = qTokens.ifEmpty { qNorm.split(' ').filter { it.isNotBlank() } }
                        if (effectiveQTokens.isEmpty()) {
                            Int.MAX_VALUE
                        } else {
                            val matchedCount = effectiveQTokens.count { qt ->
                                val qtIsNumeric = qt.all(Char::isDigit)
                                candTokens.any { ct ->
                                    if (qtIsNumeric) {
                                        ct == qt
                                    } else {
                                        ct == qt ||
                                            (qt.length >= 4 && (ct.startsWith(qt) || ct.contains(qt))) ||
                                            (allowFuzzyEditDistance && ct.length >= 5 && qt.length >= 5 && isEditDistanceAtMostOne(ct, qt))
                                    }
                                }
                            }
                            when {
                                matchedCount == effectiveQTokens.size && effectiveQTokens.isNotEmpty() -> 5
                                effectiveQTokens.size >= 2 && matchedCount * 100 / effectiveQTokens.size >= 60 -> 8
                                allowFuzzyEditDistance &&
                                    effectiveQTokens.size == 1 &&
                                    effectiveQTokens.first().length >= 5 &&
                                    !effectiveQTokens.first().all(Char::isDigit) &&
                                    candTokens.any { ct -> ct.length >= 5 && isEditDistanceAtMostOne(ct, effectiveQTokens.first()) } -> 10
                                else -> Int.MAX_VALUE
                            }
                        }
                    }
                }
            }
            if (s != Int.MAX_VALUE) {
                best = minOf(best, s + variantPenalty)
            }
        }
        return best
    }

    private fun isEditDistanceAtMostOne(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0
        var j = 0
        var edits = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) {
                i++
                j++
            } else {
                edits++
                if (edits > 1) return false
                if (a.length > b.length) i++
                else if (b.length > a.length) j++
                else {
                    i++
                    j++
                }
            }
        }
        if (i < a.length || j < b.length) edits++
        return edits <= 1
    }
}

data class ScreenActionResult(
    val success: Boolean,
    val message: String,
    val targetRect: Rect? = null
)

data class ScreenFlowGuidance(
    val stepKind: String,
    val summary: String,
    val spokenGuidance: String
)

data class IndexedUiNode(
    val index: Int,
    val label: String,
    val role: String,
    val resourceId: String,
    val bounds: Rect,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val isCheckable: Boolean = false,
    val isChecked: Boolean = false,
    val isSelected: Boolean = false,
    val containerId: Int = -1,
    val scrollAxis: String = "",
    val zone: String = ""
)

data class ContactCandidateMatch(
    val index: Int,
    val displayName: String,
    val subText: String,
    val bounds: Rect
)

class JarvisAccessibilityService : AccessibilityService() {

    private var overlayManager: JarvisVisualOverlayManager? = null
    private val serviceScope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.Main.immediate +
            AccessibilityDiagnostics.coroutineExceptionHandler("JarvisAccessibilityService")
    )

    @Volatile
    private var lastIndexedNodes: List<IndexedUiNode> = emptyList()

    @Volatile
    private var lastEventProbeMs: Long = 0L

    @Volatile
    private var continuousScrollJob: Job? = null

    override fun onCreate() {
        try {
            super.onCreate()
            AccessibilityDiagnostics.installUncaughtExceptionReporter(applicationContext ?: this)
            AccessibilityDiagnostics.onServiceCreate(applicationContext ?: this)
        } catch (t: Throwable) {
            AccessibilityDiagnostics.markMalfunction(applicationContext ?: this, "onCreate", t)
        }
    }

    override fun onServiceConnected() {
        try {
            super.onServiceConnected()
            val appCtx = applicationContext ?: this
            AccessibilityDiagnostics.installUncaughtExceptionReporter(appCtx)
            AccessibilityDiagnostics.onServiceConnecting(appCtx)

            instance = this
            _isConnected.value = true

            // Load visual indicator preferences from local SharedPreferences
            runCatching {
                val prefs = appCtx.getSharedPreferences(PREFS_VISUAL_FEEDBACK, Context.MODE_PRIVATE)
                desiredShowTap = prefs.getBoolean(KEY_SHOW_TAP, true)
                desiredShowHighlight = prefs.getBoolean(KEY_SHOW_HIGHLIGHT, true)
                desiredShowScroll = prefs.getBoolean(KEY_SHOW_SCROLL, true)
            }

            runCatching {
                overlayManager?.detach()
                overlayManager = JarvisVisualOverlayManager(this).apply {
                    showTapEnabled = desiredShowTap
                    showHighlightEnabled = desiredShowHighlight
                    showScrollEnabled = desiredShowScroll
                }
            }.onFailure { err ->
                AccessibilityDiagnostics.recordNonFatalError("overlayManager.init", err, appCtx)
            }

            // Ensure declared retrieval/gesture flags stay applied safely on all OEM builds
            val info = runCatching { serviceInfo }.onFailure { err ->
                AccessibilityDiagnostics.recordNonFatalError("readServiceInfo", err, appCtx)
            }.getOrNull()

            AccessibilityDiagnostics.onServiceConnected(appCtx, info)
            // Return from onServiceConnected() immediately; probe live windows cleanly right after system bind completes.
            serviceScope.launch {
                delay(280L)
                if (instance === this@JarvisAccessibilityService && _isConnected.value) {
                    val ok = runHealthProbe()
                    if (!ok) {
                        delay(850L)
                        if (instance === this@JarvisAccessibilityService && _isConnected.value) {
                            runHealthProbe()
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            AccessibilityDiagnostics.markMalfunction(applicationContext ?: this, "onServiceConnected", t)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        try {
            val eventPkg = runCatching { event.packageName?.toString()?.trim().orEmpty() }.getOrDefault("")
            if (eventPkg.isNotBlank() && eventPkg != packageName) {
                _activePackageName.value = eventPkg
            }
            AccessibilityDiagnostics.onAccessibilityEvent(event.eventType, eventPkg)

            val health = AccessibilityDiagnostics.healthState.value
            if (health != AccessibilityHealthState.OPERATIONAL) {
                val now = System.currentTimeMillis()
                if (now - lastEventProbeMs >= 1500L) {
                    lastEventProbeMs = now
                    val hasWindow = runCatching { rootInActiveWindow != null || !windows.isNullOrEmpty() }
                        .getOrDefault(false)
                    if (hasWindow) {
                        AccessibilityDiagnostics.onWindowCheckResult(
                            applicationContext ?: this,
                            success = true,
                            detail = "Active event window verified (${eventPkg.ifBlank { "system" }})"
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError(
                "onAccessibilityEvent",
                t,
                applicationContext ?: this
            )
        }
    }

    override fun onInterrupt() {
        try {
            stopFreeRoamScroll()
            AccessibilityDiagnostics.onServiceInterrupt()
            runCatching { overlayManager?.clearOverlays() }
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("onInterrupt", t, applicationContext ?: this)
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        try {
            stopFreeRoamScroll()
            runCatching {
                overlayManager?.detach()
                overlayManager = null
            }.onFailure { err ->
                AccessibilityDiagnostics.recordNonFatalError("onUnbind.detachOverlay", err)
            }
            lastIndexedNodes = emptyList()
            if (instance === this) {
                instance = null
            }
            _isConnected.value = false
            AccessibilityDiagnostics.onServiceUnbind(applicationContext ?: this)
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("onUnbind", t, applicationContext ?: this)
        }
        return super.onUnbind(intent)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep AccessibilityService running alongside JarvisVoiceService when tasks are swiped away.
        runCatching { super.onTaskRemoved(rootIntent) }
    }

    override fun onLowMemory() {
        lastIndexedNodes = emptyList()
        super.onLowMemory()
    }

    override fun onDestroy() {
        try {
            stopFreeRoamScroll()
            runCatching {
                overlayManager?.detach()
                overlayManager = null
            }.onFailure { err ->
                AccessibilityDiagnostics.recordNonFatalError("onDestroy.detachOverlay", err)
            }
            lastIndexedNodes = emptyList()
            runCatching { serviceScope.cancel() }
            if (instance === this) {
                instance = null
            }
            _isConnected.value = false
            AccessibilityDiagnostics.onServiceDestroy(applicationContext ?: this)
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("onDestroy", t)
        }
        super.onDestroy()
    }

    /**
     * Verifies real accessibility capability by probing serviceInfo flags and non-throwing
     * window content availability, updating [AccessibilityDiagnostics] to OPERATIONAL only
     * when live window access succeeds.
     */
    fun runHealthProbe(): Boolean {
        val appCtx = applicationContext ?: this
        return try {
            val info = runCatching { serviceInfo }.getOrNull()
            val caps = info?.capabilities ?: 0
            val canRetrieve = (caps and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0
            val rootAvailable = runCatching { rootInActiveWindow != null }.getOrDefault(false)
            val winCount = runCatching { windows?.size ?: 0 }.getOrDefault(0)
            if (canRetrieve && (rootAvailable || winCount > 0)) {
                AccessibilityDiagnostics.onWindowCheckResult(
                    appCtx,
                    success = true,
                    detail = "Probe OK (root=$rootAvailable, windows=$winCount)"
                )
                true
            } else {
                AccessibilityDiagnostics.onWindowCheckResult(
                    appCtx,
                    success = false,
                    detail = "Probe awaiting active window (canRetrieve=$canRetrieve, root=$rootAvailable, windows=$winCount)"
                )
                false
            }
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("runHealthProbe", t, appCtx)
            false
        }
    }

    fun applyVisualFeedbackSettings(showTap: Boolean, showHighlight: Boolean, showScroll: Boolean) {
        desiredShowTap = showTap
        desiredShowHighlight = showHighlight
        desiredShowScroll = showScroll
        val appCtx = applicationContext ?: this
        runCatching {
            appCtx.getSharedPreferences(PREFS_VISUAL_FEEDBACK, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_SHOW_TAP, showTap)
                .putBoolean(KEY_SHOW_HIGHLIGHT, showHighlight)
                .putBoolean(KEY_SHOW_SCROLL, showScroll)
                .apply()
        }
        runCatching {
            overlayManager?.apply {
                showTapEnabled = showTap
                showHighlightEnabled = showHighlight
                showScrollEnabled = showScroll
                if (!showTap && !showHighlight && !showScroll) {
                    clearOverlays()
                }
            }
        }.onFailure { err ->
            AccessibilityDiagnostics.recordNonFatalError("applyVisualFeedbackSettings", err, appCtx)
        }
    }

    fun showHighlightsOnScreen(targets: List<HighlightTarget>, durationMs: Long = 4000L) {
        runCatching {
            overlayManager?.showHighlightBoxes(targets, durationMs)
        }.onFailure { err ->
            AccessibilityDiagnostics.recordNonFatalError("showHighlightsOnScreen", err)
        }
    }

    fun clearVisualOverlays() {
        stopFreeRoamScroll()
        runCatching {
            overlayManager?.clearOverlays()
        }.onFailure { err ->
            AccessibilityDiagnostics.recordNonFatalError("clearVisualOverlays", err)
        }
    }

    fun stopFreeRoamScroll() {
        continuousScrollJob?.cancel()
        continuousScrollJob = null
    }

    private fun activeAppRootWindow(): AccessibilityNodeInfo? {
        val appCtx = applicationContext ?: this
        val currentRoot = try {
            rootInActiveWindow
        } catch (e: DeadObjectException) {
            AccessibilityDiagnostics.recordNonFatalError("rootInActiveWindow", e, appCtx)
            null
        } catch (e: IllegalStateException) {
            AccessibilityDiagnostics.recordNonFatalError("rootInActiveWindow", e, appCtx)
            null
        } catch (e: SecurityException) {
            AccessibilityDiagnostics.recordNonFatalError("rootInActiveWindow", e, appCtx)
            null
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("rootInActiveWindow", t, appCtx)
            null
        }

        val currentPkg = runCatching { currentRoot?.packageName?.toString() }.getOrNull()
        if (currentRoot != null && currentPkg != packageName) {
            AccessibilityDiagnostics.onWindowCheckResult(
                appCtx,
                success = true,
                detail = "rootInActiveWindow (${currentPkg ?: "unknown"})"
            )
            return currentRoot
        }

        val appWindowRoot = try {
            windows
                ?.filter {
                    it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                        runCatching { it.root?.packageName?.toString() }.getOrNull() != packageName
                }
                ?.maxByOrNull { it.layer }
                ?.root
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("windows.activeApp", t, appCtx)
            null
        }

        val chosen = appWindowRoot ?: currentRoot
        if (chosen != null) {
            val pkg = runCatching { chosen.packageName?.toString() }.getOrNull() ?: "unknown"
            AccessibilityDiagnostics.onWindowCheckResult(appCtx, success = true, detail = "window ($pkg)")
        } else {
            AccessibilityDiagnostics.onWindowCheckResult(
                appCtx,
                success = false,
                detail = "Both rootInActiveWindow and TYPE_APPLICATION windows returned null"
            )
        }
        return chosen
    }

    private fun allInteractiveRoots(
        includeInputMethod: Boolean = false,
        includeSystem: Boolean = false
    ): List<AccessibilityNodeInfo> {
        val appCtx = applicationContext ?: this
        val roots = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows
                ?.sortedByDescending { it.layer }
                ?.forEach { win ->
                    val root = runCatching { win.root }.getOrNull() ?: return@forEach
                    val pkg = runCatching { root.packageName?.toString().orEmpty() }.getOrDefault("")
                    if (pkg == packageName) return@forEach
                    val allowedType = when (win.type) {
                        AccessibilityWindowInfo.TYPE_APPLICATION -> true
                        AccessibilityWindowInfo.TYPE_INPUT_METHOD -> includeInputMethod
                        AccessibilityWindowInfo.TYPE_SYSTEM -> includeSystem
                        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> false
                        else -> false
                    }
                    if (allowedType) roots.add(root)
                }
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("allInteractiveRoots", t, appCtx)
        }
        if (roots.isEmpty()) {
            activeAppRootWindow()?.let { roots.add(it) }
        }
        return roots
    }

    private fun inputMethodWindowRoot(): AccessibilityNodeInfo? {
        return try {
            windows
                ?.filter { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                ?.maxByOrNull { it.layer }
                ?.root
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("inputMethodWindowRoot", t, applicationContext ?: this)
            null
        }
    }

    fun activeForegroundPackage(): String? =
        runCatching { activeAppRootWindow()?.packageName?.toString() }.getOrNull() ?: _activePackageName.value

    fun hasFormFieldsOnScreen(): Boolean {
        return runSafeOp("hasFormFieldsOnScreen", default = false) {
            val root = activeAppRootWindow() ?: return@runSafeOp false
            if (safePackageName(root) == packageName) return@runSafeOp false
            var found = false
            traverseNodes(root) { node ->
                if (!found && safeIsEditable(node) && safeIsVisible(node) && !isBrowserAddressBar(node)) {
                    found = true
                }
            }
            found
        }
    }

    fun readScreenSummary(): String {
        return runSafeOp("readScreenSummary", default = "Unable to inspect the active screen safely right now, Sir.") {
            val root = activeAppRootWindow()
                ?: return@runSafeOp "No active screen window is currently readable, Sir."
            val pkg = safePackageName(root)
            val appLabel = pkg.takeIf { it.isNotBlank() }?.let {
                runCatching {
                    val info = packageManager.getApplicationInfo(it, 0)
                    packageManager.getApplicationLabel(info).toString()
                }.getOrDefault(it)
            } ?: "Current screen"

            val visibleTexts = mutableListOf<String>()
            val clickableLabels = mutableListOf<String>()
            val editableHints = mutableListOf<String>()

            traverseNodes(root) { node ->
                val rawText = safeText(node)
                val desc = safeContentDesc(node)
                val hint = safeHintText(node)

                if (safeIsEditable(node)) {
                    val fieldLabel = hint.ifBlank { desc }.ifBlank {
                        safeResName(node).replace('_', ' ')
                    }.ifBlank { "text input" }
                    editableHints.add(fieldLabel)
                } else {
                    val label = if (safeIsPassword(node)) "" else rawText.ifBlank { desc }
                    if (label.isNotBlank()) {
                        if (safeIsClickable(node) && clickableLabels.size < 14 && label.length <= 50) {
                            clickableLabels.add(label)
                        } else if (visibleTexts.size < 18 && label.length in 2..110) {
                            visibleTexts.add(label)
                        }
                    }
                }
            }

            val sb = StringBuilder("Active screen: $appLabel ($pkg).")
            if (editableHints.isNotEmpty()) {
                sb.append(" Input fields: ${editableHints.distinct().take(6).joinToString(", ")}.")
            }
            if (clickableLabels.isNotEmpty()) {
                sb.append(" Buttons/links: ${clickableLabels.distinct().take(12).joinToString(", ")}.")
            }
            if (visibleTexts.isNotEmpty()) {
                sb.append(" Visible text: ${visibleTexts.distinct().take(12).joinToString(" | ")}.")
            }
            sb.toString()
        }
    }

    fun detectForegroundMessagingPlatform(): String? {
        val fg = activeForegroundPackage().orEmpty().lowercase(Locale.US)
        return when {
            fg.contains("whatsapp") -> "WhatsApp"
            fg.contains("instagram") -> "Instagram"
            fg.contains("snapchat") -> "Snapchat"
            fg.contains("telegram") -> "Telegram"
            fg.contains("orca") || fg.contains("messenger") -> "Messenger"
            fg.contains("discord") -> "Discord"
            fg.contains("securesms") || fg.contains("signal") -> "Signal"
            fg.contains("messaging") || fg.contains("mms") -> "Messages"
            else -> null
        }
    }

    /**
     * Reads a layout-aware numbered UI element map with bounds, container hierarchy, scroll orientation,
     * and selection states so autonomous reasoning distinguishes taps, region/wheel scrolls, and full-screen scrolls.
     */
    fun readRichScreenMap(maxNodes: Int = 96): Pair<String, List<IndexedUiNode>> {
        return runSafeOp("readRichScreenMap", default = "Screen read unavailable." to emptyList()) {
            val root = activeAppRootWindow()
                ?: return@runSafeOp "No active screen window." to emptyList()
            val pkg = safePackageName(root)
            val appLabel = pkg.takeIf { it.isNotBlank() }?.let {
                runCatching {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(it, 0)).toString()
                }.getOrDefault(it)
            } ?: "Current App"

            val dm = resources.displayMetrics
            val screenW = dm.widthPixels.coerceAtLeast(1)
            val screenH = dm.heightPixels.coerceAtLeast(1)

            data class RawNodeEntry(
                val label: String,
                val role: String,
                val resourceId: String,
                val bounds: Rect,
                val isClickable: Boolean,
                val isEditable: Boolean,
                val isScrollable: Boolean,
                val isCheckable: Boolean,
                val isChecked: Boolean,
                val isSelected: Boolean,
                val scrollAxis: String,
                val zone: String,
                val isInteractivePriority: Boolean
            )

            val interactiveEntries = mutableListOf<RawNodeEntry>()
            val passiveEntries = mutableListOf<RawNodeEntry>()
            val seenKeys = mutableSetOf<String>()

            traverseNodes(root) { node ->
                if (interactiveEntries.size + passiveEntries.size >= maxNodes * 2 || !safeIsVisible(node)) return@traverseNodes
                val clickable = safeIsClickable(node)
                val editable = safeIsEditable(node)
                val scrollable = safeIsScrollable(node)
                val checkable = safeIsCheckable(node)
                val checked = safeIsChecked(node)
                val selected = safeIsSelected(node)
                val cls = safeClassName(node).lowercase(Locale.US)
                val rawText = if (safeIsPassword(node)) "" else safeText(node)
                val desc = safeContentDesc(node)
                val hint = safeHintText(node)
                val tooltip = safeTooltipText(node)
                val stateDesc = safeStateDesc(node)
                val resId = safeResName(node)
                val isPicker = cls.contains("picker") || cls.contains("wheel")
                val isWebInteractive = cls.contains("webkit") || cls.contains("webview")
                val interesting = clickable || editable || scrollable || checkable || isPicker || isWebInteractive || rawText.isNotBlank() || desc.isNotBlank() || tooltip.isNotBlank()
                if (!interesting) return@traverseNodes

                val rect = safeBounds(node)
                if (rect.width() <= 6 || rect.height() <= 6) return@traverseNodes

                val siblingHint = if ((clickable || editable) && rawText.isBlank() && desc.isBlank() && hint.isBlank() && tooltip.isBlank()) {
                    adjacentLabelSignature(node).trim().take(48)
                } else ""
                val baseLabel = rawText.ifBlank { desc }.ifBlank { tooltip }.ifBlank { hint }.ifBlank { siblingHint }.ifBlank { resId.replace('_', ' ') }.trim()
                val label = if (stateDesc.isNotBlank() && !baseLabel.contains(stateDesc, ignoreCase = true)) {
                    "$baseLabel [$stateDesc]".trim()
                } else {
                    baseLabel
                }
                if (label.isBlank() && !editable && !clickable && !scrollable && !isPicker) return@traverseNodes
                if (!editable && !clickable && !scrollable && !isPicker && ScreenNodeMatcher.isPureBadgeOrTimestampNoise(label)) {
                    return@traverseNodes
                }

                val dedupKey = "${label.lowercase(Locale.US)}|${rect.centerX() / 24}|${rect.centerY() / 24}|$editable|$scrollable"
                if (!seenKeys.add(dedupKey)) return@traverseNodes

                val scrollAxis = if (scrollable || isPicker) {
                    val wideShort = rect.width() > rect.height() * 1.35f && rect.height() < (screenH * 0.28f)
                    if (cls.contains("horizontal") || cls.contains("viewpager") || wideShort || cls.contains("tablayout")) {
                        "h"
                    } else {
                        "v"
                    }
                } else ""

                val cxFrac = rect.centerX().toFloat() / screenW
                val cyFrac = rect.centerY().toFloat() / screenH
                val vZone = when {
                    cyFrac < 0.20f -> "top"
                    cyFrac > 0.80f -> "bottom"
                    else -> ""
                }
                val hZone = when {
                    cxFrac < 0.36f -> "left"
                    cxFrac > 0.64f -> "right"
                    else -> ""
                }
                val zone = listOf(vZone, hZone).filter { it.isNotBlank() }.joinToString("-").ifBlank { "center" }

                val role = when {
                    editable -> "input"
                    isPicker -> "picker"
                    checkable -> "toggle"
                    clickable -> "button"
                    scrollable -> "scroll-$scrollAxis"
                    else -> "text"
                }

                val priority = editable || clickable || scrollable || checkable || isPicker
                val entry = RawNodeEntry(
                    label = label.ifBlank { role },
                    role = role,
                    resourceId = resId,
                    bounds = rect,
                    isClickable = clickable,
                    isEditable = editable,
                    isScrollable = scrollable || isPicker,
                    isCheckable = checkable,
                    isChecked = checked,
                    isSelected = selected,
                    scrollAxis = scrollAxis,
                    zone = zone,
                    isInteractivePriority = priority
                )
                if (priority) {
                    interactiveEntries.add(entry)
                } else {
                    passiveEntries.add(entry)
                }
            }

            // Preserve all interactive & scrollable containers first, then add passive text context up to maxNodes
            val selectedEntries = (interactiveEntries + passiveEntries).take(maxNodes)

            // Assign each node to its tightest geometrically enclosing scrollable container index (1-based)
            val scrollableIndices = selectedEntries.mapIndexedNotNull { idx, entry ->
                if (entry.isScrollable) (idx + 1) to entry.bounds else null
            }

            val nodes = selectedEntries.mapIndexed { idx, entry ->
                val nodeIndex = idx + 1
                var bestContainer = -1
                var bestArea = Long.MAX_VALUE
                val r = entry.bounds
                val cx = r.centerX()
                val cy = r.centerY()
                for ((cIdx, cRect) in scrollableIndices) {
                    if (cIdx == nodeIndex) continue
                    if (cRect.contains(cx, cy) && cRect.width() >= r.width() && cRect.height() >= r.height()) {
                        val area = cRect.width().toLong() * cRect.height().toLong()
                        if (area < bestArea) {
                            bestArea = area
                            bestContainer = cIdx
                        }
                    }
                }
                IndexedUiNode(
                    index = nodeIndex,
                    label = entry.label,
                    role = entry.role,
                    resourceId = entry.resourceId,
                    bounds = entry.bounds,
                    isClickable = entry.isClickable,
                    isEditable = entry.isEditable,
                    isScrollable = entry.isScrollable,
                    isCheckable = entry.isCheckable,
                    isChecked = entry.isChecked,
                    isSelected = entry.isSelected,
                    containerId = bestContainer,
                    scrollAxis = entry.scrollAxis,
                    zone = entry.zone
                )
            }

            lastIndexedNodes = nodes
            val formatted = buildString {
                appendLine("Active App: $appLabel ($pkg) screen=${screenW}x${screenH}")
                nodes.forEach { n ->
                    val flags = buildList {
                        if (n.isEditable) add("editable")
                        if (n.isClickable) add("clickable")
                        if (n.isCheckable) add(if (n.isChecked) "checked=on" else "checked=off")
                        if (n.isSelected) add("selected")
                        if (n.isScrollable) add("scrollable-${n.scrollAxis.ifBlank { "v" }}")
                        if (n.containerId > 0) add("in=#${n.containerId}")
                        if (n.zone.isNotBlank()) add(n.zone)
                    }.joinToString(",")
                    val b = n.bounds
                    val cxPct = ((b.centerX() * 100f) / screenW).toInt().coerceIn(0, 100)
                    val cyPct = ((b.centerY() * 100f) / screenH).toInt().coerceIn(0, 100)
                    appendLine("[#${n.index}] ${n.role}: \"${n.label.take(64)}\" ($flags) pos=[$cxPct%,$cyPct%] @[${b.left},${b.top},${b.right},${b.bottom}] id=${n.resourceId}")
                }
            }
            formatted to nodes
        }
    }

    fun clickIndexedNode(index: Int): ScreenActionResult {
        return runSafeAction("clickIndexedNode") {
            val node = lastIndexedNodes.firstOrNull { it.index == index }
                ?: return@runSafeAction ScreenActionResult(false, "Control #$index is no longer visible, Sir.")
            tapBoundsCenter(node.bounds, node.label)
        }
    }

    fun tapBoundsCenter(rect: Rect, label: String = ""): ScreenActionResult {
        return runSafeAction("tapBoundsCenter") {
            if (rect.width() <= 0 || rect.height() <= 0) {
                return@runSafeAction ScreenActionResult(false, "Target bounds are invalid, Sir.")
            }
            val cx = rect.centerX().toFloat().coerceAtLeast(1f)
            val cy = rect.centerY().toFloat().coerceAtLeast(1f)

            runCatching {
                overlayManager?.showHighlightBoxes(
                    listOf(HighlightTarget(rect = rect, label = label, accentColor = Color.rgb(0, 229, 255))),
                    durationMs = 1500L
                )
                overlayManager?.showTapRipple(cx, cy, label)
            }

            // First prefer semantic accessibility node click if a matching clickable node is current
            val root = activeAppRootWindow()
            if (root != null) {
                var clickedNode = false
                traverseNodes(root) { node ->
                    if (!clickedNode && safeIsClickable(node) && safeIsVisible(node)) {
                        val nr = safeBounds(node)
                        if (absDiff(nr.centerX(), rect.centerX()) <= 24 && absDiff(nr.centerY(), rect.centerY()) <= 24) {
                            clickedNode = safePerformAction(node, AccessibilityNodeInfo.ACTION_CLICK)
                        }
                    }
                }
                if (clickedNode) {
                    AccessibilityDiagnostics.onWindowCheckResult(
                        applicationContext ?: this,
                        success = true,
                        detail = "Semantic ACTION_CLICK succeeded"
                    )
                    return@runSafeAction ScreenActionResult(true, "Tapped \"${label.ifBlank { "item" }}\", Sir.", rect)
                }
            }

            val path = Path().apply { moveTo(cx, cy) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 65L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val ok = safeDispatchGesture(gesture, "tapBoundsCenter")
            if (ok) {
                ScreenActionResult(true, "Tapped \"${label.ifBlank { "item" }}\", Sir.", rect)
            } else {
                ScreenActionResult(false, "Unable to tap \"${label.ifBlank { "item" }}\" at ($cx, $cy), Sir.")
            }
        }
    }

    fun hasMessageComposeBox(): Boolean {
        return runSafeOp("hasMessageComposeBox", default = false) {
            val root = activeAppRootWindow() ?: return@runSafeOp false
            val dm = resources.displayMetrics
            var found = false
            traverseNodes(root) { node ->
                if (!found && safeIsEditable(node) && safeIsVisible(node) && !isBrowserAddressBar(node)) {
                    val sig = nodeSignature(node)
                    val r = safeBounds(node)
                    val looksLikeSearch = sig.contains("search") || sig.contains("find") || sig.contains("meta ai")
                    val looksLikeCompose = sig.contains("message") || sig.contains("chat") || sig.contains("entry") ||
                        sig.contains("reply") || r.top > dm.heightPixels * 0.45f
                    if (!looksLikeSearch && looksLikeCompose) {
                        found = true
                    }
                }
            }
            found
        }
    }

    /**
     * Prepares messaging/social apps before searching for a contact (e.g., opens Instagram DMs,
     * switches Snapchat to Chat tab, or exits a previously open chat on WhatsApp/Telegram).
     */
    fun navigateMessagingAppToSearchArea(platform: String): Boolean {
        return runSafeOp("navigateMessagingAppToSearchArea", default = false) {
            val root = activeAppRootWindow() ?: return@runSafeOp false
            val pkgLower = safePackageName(root).lowercase(Locale.US)
            val platLower = platform.lowercase(Locale.US)

            val composeOpen = hasMessageComposeBox()
            val hasOpenSearchEdit = run {
                var found = false
                traverseNodes(root) { n ->
                    if (!found && safeIsEditable(n) && safeIsVisible(n) && nodeSignature(n).contains("search")) {
                        found = true
                    }
                }
                found
            }
            if (hasOpenSearchEdit) return@runSafeOp false

            if (platLower.contains("instagram") || pkgLower.contains("instagram")) {
                val dmIcon = findClickableNodeByKeywords(
                    root,
                    listOf("action_bar_inbox_button", "direct_tab", "direct", "messenger", "messages", "inbox")
                )
                if (dmIcon != null && !composeOpen) {
                    val r = safeBounds(dmIcon)
                    if (r.top < resources.displayMetrics.heightPixels * 0.22f) {
                        tapBoundsCenter(r, "Instagram DMs")
                        return@runSafeOp true
                    }
                }
            }

            if (platLower.contains("snapchat") || pkgLower.contains("snapchat")) {
                val chatTab = findClickableNodeByKeywords(
                    root,
                    listOf("chat_tab", "chat", "messages", "friends")
                )
                if (chatTab != null && !composeOpen) {
                    val r = safeBounds(chatTab)
                    if (r.bottom > resources.displayMetrics.heightPixels * 0.78f) {
                        tapBoundsCenter(r, "Snapchat Chat")
                        return@runSafeOp true
                    }
                }
            }

            if (composeOpen) {
                runCatching { performGlobalAction(GLOBAL_ACTION_BACK) }
                return@runSafeOp true
            }
            false
        }
    }

    /**
     * Locates an in-app Search bar or Search icon button, opens it if needed, and enters the query.
     * Strictly avoids tapping Meta AI / AI Assistant buttons on WhatsApp/Instagram.
     */
    fun findAndTapSearchAndType(queryText: String): ScreenActionResult {
        return runSafeAction("findAndTapSearchAndType") {
            val root = activeAppRootWindow()
                ?: return@runSafeAction ScreenActionResult(false, "I cannot see the active app window right now, Sir.")

            val editables = mutableListOf<AccessibilityNodeInfo>()
            val dedicatedSearchTriggers = mutableListOf<AccessibilityNodeInfo>()
            val newChatTriggers = mutableListOf<AccessibilityNodeInfo>()
            val fallbackSearchTriggers = mutableListOf<AccessibilityNodeInfo>()

            traverseNodes(root) { node ->
                if (!safeIsVisible(node)) return@traverseNodes
                val sig = nodeSignature(node)
                val isMetaAiOnly = (sig.contains("meta ai") || sig.contains("meta_ai") || sig.contains("ai studio") || sig.contains("ask meta")) &&
                    !sig.contains("search")
                if (isMetaAiOnly) return@traverseNodes

                if (safeIsEditable(node) && !isBrowserAddressBar(node)) {
                    editables.add(node)
                } else if (safeIsClickable(node) || safeText(node).isNotBlank() || safeContentDesc(node).isNotBlank()) {
                    when {
                        sig.contains("menuitem_search") ||
                            sig.contains("search_button") ||
                            sig.contains("search_btn") ||
                            sig.contains("chat_search") ||
                            sig.contains("search_bar") ||
                            sig.contains("action_search") ||
                            sig.contains("search_src_text") -> dedicatedSearchTriggers.add(node)
                        sig.contains("new chat") || sig.contains("new_chat") || sig.contains("start chat") || sig.contains("fab") ->
                            newChatTriggers.add(node)
                        sig.contains("search") && !sig.contains("meta ai") && !sig.contains("ask meta") ->
                            dedicatedSearchTriggers.add(node)
                        sig.contains("search") ->
                            fallbackSearchTriggers.add(node)
                    }
                }
            }

            val activeSearchEdit = editables.firstOrNull {
                val s = nodeSignature(it)
                (s.contains("search") || s.contains("filter") || s.contains("find") || s.contains("to")) &&
                    (!s.contains("meta ai") || s.contains("search"))
            }
            if (activeSearchEdit != null) {
                val rect = safeBounds(activeSearchEdit)
                runCatching {
                    overlayManager?.showHighlightBoxes(listOf(HighlightTarget(rect, label = "Search")), 2000L)
                    overlayManager?.showTapRipple(rect.centerX().toFloat(), rect.centerY().toFloat(), "Search")
                }
                val ok = writeTextIntoNode(activeSearchEdit, queryText)
                return@runSafeAction ScreenActionResult(
                    ok,
                    if (ok) "Searching for $queryText, Sir." else "Could not type into search box.",
                    rect
                )
            }

            val pureTrigger = dedicatedSearchTriggers.firstOrNull { findClickableAncestorBounds(it) != null || safeIsClickable(it) }
            if (pureTrigger != null) {
                val rect = findClickableAncestorBounds(pureTrigger) ?: safeBounds(pureTrigger)
                tapBoundsCenter(rect, "Search")
                return@runSafeAction ScreenActionResult(false, "Opened search bar, waiting to type query.", rect)
            }

            val newChatTrigger = newChatTriggers.firstOrNull { findClickableAncestorBounds(it) != null || safeIsClickable(it) }
            if (newChatTrigger != null) {
                val rect = findClickableAncestorBounds(newChatTrigger) ?: safeBounds(newChatTrigger)
                tapBoundsCenter(rect, "New Chat")
                return@runSafeAction ScreenActionResult(false, "Opened New Chat contact picker, waiting for search.", rect)
            }

            val compoundBar = fallbackSearchTriggers.firstOrNull { findClickableAncestorBounds(it) != null || safeIsClickable(it) }
            if (compoundBar != null) {
                val fullRect = findClickableAncestorBounds(compoundBar) ?: safeBounds(compoundBar)
                val searchTapRect = Rect(
                    (fullRect.left + fullRect.width() * 0.35f).toInt(),
                    fullRect.top,
                    (fullRect.left + fullRect.width() * 0.65f).toInt(),
                    fullRect.bottom
                )
                tapBoundsCenter(searchTapRect, "Search")
                return@runSafeAction ScreenActionResult(false, "Opened search bar, waiting to type query.", searchTapRect)
            }

            val topEdit = editables.firstOrNull { node ->
                val r = safeBounds(node)
                r.top < resources.displayMetrics.heightPixels * 0.45f
            }
            if (topEdit != null) {
                val rect = safeBounds(topEdit)
                val ok = writeTextIntoNode(topEdit, queryText)
                return@runSafeAction ScreenActionResult(
                    ok,
                    if (ok) "Entered $queryText into search field, Sir." else "Failed typing $queryText.",
                    rect
                )
            }

            ScreenActionResult(false, "No search bar visible on this screen yet, Sir.")
        }
    }

    /**
     * Scans active screen rows matching the requested contact/user name for cross-platform messaging.
     */
    fun findContactCandidates(contactQuery: String): List<ContactCandidateMatch> {
        return runSafeOp("findContactCandidates", default = emptyList()) {
            val roots = allInteractiveRoots(includeInputMethod = false, includeSystem = false)
            if (roots.isEmpty()) return@runSafeOp emptyList()
            val normQuery = ScreenNodeMatcher.normalizeForMatch(contactQuery)
            if (normQuery.length < 2) return@runSafeOp emptyList()

            val scoredMatches = mutableListOf<Pair<Int, ContactCandidateMatch>>()
            val seenRows = mutableSetOf<Int>()
            val dm = resources.displayMetrics
            val topHeaderCutoff = (dm.heightPixels * 0.14f).toInt()
            val ignoredLabels = setOf(
                "search", "new chat", "chats", "contacts", "updates", "status", "calls",
                "communities", "archived", "favorites", "unread", "groups",
                "ask meta ai", "ask meta ai or search"
            )

            for (root in roots) {
                traverseNodes(root) { node ->
                    if (!safeIsVisible(node) || safeIsEditable(node)) return@traverseNodes
                    val rawText = safeText(node)
                    val desc = safeContentDesc(node)
                    val candidateLabel = rawText.ifBlank { desc }
                    if (candidateLabel.isBlank() || candidateLabel.length > 90) return@traverseNodes

                    val candNorm = ScreenNodeMatcher.normalizeForMatch(candidateLabel)
                    val focused = runCatching { node.isFocused }.getOrDefault(false)
                    if (candNorm.isBlank() ||
                        candNorm in ignoredLabels ||
                        candNorm.contains("ask meta ai") ||
                        (candNorm == normQuery && focused)
                    ) {
                        return@traverseNodes
                    }

                    val matchScore = ScreenNodeMatcher.scoreContactMatch(candidateLabel, contactQuery)
                    if (matchScore == Int.MAX_VALUE) return@traverseNodes

                    val rect = safeBounds(node)
                    if (rect.top < topHeaderCutoff && isInsideSearchArea(node)) return@traverseNodes
                    if (rect.width() <= 10 || rect.height() <= 10) return@traverseNodes

                    val clickableRow = findClickableAncestorBounds(node, maxDepth = 8)
                        ?: if (safeIsClickable(node)) rect else return@traverseNodes
                    val rowBucket = clickableRow.centerY() / 42
                    if (!seenRows.add(rowBucket)) return@traverseNodes

                    scoredMatches.add(
                        matchScore to ContactCandidateMatch(
                            index = 0,
                            displayName = candidateLabel,
                            subText = "",
                            bounds = clickableRow
                        )
                    )
                }
            }

            scoredMatches
                .sortedWith(compareBy<Pair<Int, ContactCandidateMatch>> { it.first }.thenBy { it.second.bounds.top })
                .take(6)
                .mapIndexed { idx, (_, m) -> m.copy(index = idx + 1) }
        }
    }

    /**
     * Searches carefully for a person across:
     * 1) Currently visible screen rows
     * 2) Calculated vertical scrolls (down up to 4 steps, then back up up to 6 steps)
     * 3) Horizontal tab/pager swipes & common people/chat tab clicks
     * 4) In-app Search bar tap + type fallback
     */
    suspend fun findPersonCarefully(
        contactQuery: String,
        allowTabSwipes: Boolean = true
    ): List<ContactCandidateMatch> {
        val cleanQuery = contactQuery.trim()
        if (cleanQuery.length < 2) return emptyList()

        // 1. Visible screen first
        findContactCandidates(cleanQuery).takeIf { it.isNotEmpty() }?.let { return it }

        // 2. Calculated vertical scroll exploration
        if (hasScrollableContainer()) {
            var downSteps = 0
            for (step in 1..4) {
                val prevSig = captureScrollPositionSignature()
                val stroked = dispatchFreeRoamStroke("down", 0.56f, 230L)
                if (!stroked) performVerticalContainerScroll(forward = true)
                delay(270L)
                findContactCandidates(cleanQuery).takeIf { it.isNotEmpty() }?.let { return it }
                val curSig = captureScrollPositionSignature()
                if (curSig.isNotBlank() && curSig == prevSig) break
                downSteps++
            }

            // Scan upward past starting position in case the list was already scrolled past the person
            val upLimit = (downSteps + 2).coerceIn(2, 6)
            for (step in 1..upLimit) {
                val prevSig = captureScrollPositionSignature()
                val stroked = dispatchFreeRoamStroke("up", 0.58f, 220L)
                if (!stroked) performVerticalContainerScroll(forward = false)
                delay(260L)
                findContactCandidates(cleanQuery).takeIf { it.isNotEmpty() }?.let { return it }
                val curSig = captureScrollPositionSignature()
                if (curSig.isNotBlank() && curSig == prevSig) break
            }
        }

        // 3. Horizontal swipes / common people & inbox tab clicks
        if (allowTabSwipes) {
            for (swipeStep in 1..2) {
                val prevSig = captureScrollPositionSignature()
                swipeHorizontal(toLeft = true)
                delay(340L)
                val curSig = captureScrollPositionSignature()
                if (curSig.isNotBlank() && curSig == prevSig) break
                findContactCandidates(cleanQuery).takeIf { it.isNotEmpty() }?.let { return it }
                if (hasScrollableContainer()) {
                    dispatchFreeRoamStroke("down", 0.56f, 230L)
                    delay(260L)
                    findContactCandidates(cleanQuery).takeIf { it.isNotEmpty() }?.let { return it }
                }
            }

            val tabRects = runSafeOp("findPeopleTabs", default = emptyList<Pair<Rect, String>>()) {
                val root = activeAppRootWindow() ?: return@runSafeOp emptyList()
                val dm = resources.displayMetrics
                val keywords = setOf(
                    "chats", "all", "contacts", "friends", "messages", "requests",
                    "primary", "general", "recents", "people", "followers", "following"
                )
                val found = mutableListOf<Pair<Rect, String>>()
                val seen = mutableSetOf<String>()
                traverseNodes(root) { node ->
                    if (!safeIsVisible(node) || safeIsEditable(node)) return@traverseNodes
                    val isSel = runCatching { node.isSelected }.getOrDefault(false)
                    if (isSel) return@traverseNodes
                    val raw = safeText(node).ifBlank { safeContentDesc(node) }.trim()
                    val rLower = raw.lowercase(Locale.US)
                    if (rLower in keywords && seen.add(rLower)) {
                        val rect = findClickableAncestorBounds(node, maxDepth = 4)
                            ?: if (safeIsClickable(node)) safeBounds(node) else null
                        if (rect != null && rect.height() > 10 && rect.height() < dm.heightPixels * 0.16f) {
                            found.add(rect to raw)
                        }
                    }
                }
                found.take(3)
            }
            for ((tabRect, tabLabel) in tabRects) {
                tapBoundsCenter(tabRect, tabLabel)
                delay(320L)
                findContactCandidates(cleanQuery).takeIf { it.isNotEmpty() }?.let { return it }
            }
        }

        // 4. In-app Search bar fallback
        val firstSearchTry = findAndTapSearchAndType(cleanQuery)
        var searchTyped = firstSearchTry.success
        if (!searchTyped && firstSearchTry.message.contains("waiting", ignoreCase = true)) {
            delay(320L)
            searchTyped = findAndTapSearchAndType(cleanQuery).success
        }
        if (searchTyped) {
            for (poll in 1..4) {
                delay(250L)
                findContactCandidates(cleanQuery).takeIf { it.isNotEmpty() }?.let { return it }
            }
        }
        return emptyList()
    }

    fun findMessageComposeAndType(messageText: String): ScreenActionResult {
        return runSafeAction("findMessageComposeAndType") {
            val root = activeAppRootWindow()
                ?: return@runSafeAction ScreenActionResult(false, "No active chat window visible, Sir.")

            val dm = resources.displayMetrics
            val editables = mutableListOf<AccessibilityNodeInfo>()
            traverseNodes(root) { node ->
                if (safeIsEditable(node) && safeIsVisible(node) && !isBrowserAddressBar(node)) {
                    editables.add(node)
                }
            }

            val composeNode = editables.firstOrNull { node ->
                val sig = nodeSignature(node)
                !sig.contains("search") && (
                    sig.contains("message") || sig.contains("chat") || sig.contains("reply") ||
                        sig.contains("write") || sig.contains("entry") || sig.contains("caption")
                    )
            } ?: editables.lastOrNull { node ->
                val r = safeBounds(node)
                r.top > dm.heightPixels * 0.42f && !nodeSignature(node).contains("search")
            } ?: editables.lastOrNull()
                ?: return@runSafeAction ScreenActionResult(false, "No message box is open on this screen yet, Sir.")

            val rect = safeBounds(composeNode)
            runCatching {
                overlayManager?.showHighlightBoxes(listOf(HighlightTarget(rect, label = "Message")), 2500L)
                overlayManager?.showTapRipple(rect.centerX().toFloat(), rect.centerY().toFloat(), "Compose")
            }
            val ok = writeTextIntoNode(composeNode, messageText)
            if (ok) {
                ScreenActionResult(true, "Typed message into chat box, Sir.", rect)
            } else {
                ScreenActionResult(false, "Couldn't write directly into this chat box, Sir.", rect)
            }
        }
    }

    fun findSendButtonBounds(): Rect? {
        return runSafeOp("findSendButtonBounds", default = null) {
            val root = activeAppRootWindow() ?: return@runSafeOp null
            val dm = resources.displayMetrics
            var bestRect: Rect? = null
            traverseNodes(root) { node ->
                if (safeIsClickable(node) && safeIsVisible(node)) {
                    val sig = nodeSignature(node)
                    val isSendSig = (sig.contains("send") || sig.contains("send_btn") || sig.contains("send_button")) &&
                        !sig.contains("send a chat") &&
                        !sig.contains("send photo") &&
                        !sig.contains("send video")
                    if (isSendSig) {
                        val r = safeBounds(node)
                        if (r.width() > 8 && r.height() > 8 && r.top > dm.heightPixels * 0.35f) {
                            if (bestRect == null || r.right > bestRect!!.right) {
                                bestRect = r
                            }
                        }
                    }
                }
            }
            bestRect
        }
    }

    fun highlightSendButton(): Rect? {
        val rect = findSendButtonBounds() ?: return null
        runCatching {
            overlayManager?.showHighlightBoxes(
                listOf(HighlightTarget(rect, badge = "CONFIRM", label = "Send", accentColor = Color.rgb(16, 185, 129))),
                durationMs = 8000L
            )
        }
        return rect
    }

    fun tapSendButton(): ScreenActionResult {
        val rect = findSendButtonBounds()
            ?: return clickNodeByText("Send")
        return tapBoundsCenter(rect, "Send")
    }

    /**
     * Universal social media navigation & engagement across TikTok, Instagram, X, Reddit, YouTube, Snapchat, Facebook, LinkedIn.
     */
    fun performSocialAction(action: String, targetArg: String = ""): ScreenActionResult {
        return runSafeAction("performSocialAction") {
            val lower = action.lowercase(Locale.US).trim()
            val root = activeAppRootWindow()
                ?: return@runSafeAction ScreenActionResult(false, "Open a social app screen first, Sir.")

            when (lower) {
                "like", "upvote", "love" -> {
                    val keywords = listOf("like", "heart", "love", "upvote", "thumbs up")
                    val nodeRect = findClickableByKeywords(root, keywords)
                    if (nodeRect != null) {
                        tapBoundsCenter(nodeRect, "Like")
                    } else {
                        val dm = resources.displayMetrics
                        val cx = dm.widthPixels * 0.50f
                        val cy = dm.heightPixels * 0.48f
                        runCatching { overlayManager?.showTapRipple(cx, cy, "Double-Tap Like") }
                        val p1 = Path().apply { moveTo(cx, cy) }
                        val p2 = Path().apply { moveTo(cx + 4f, cy - 2f) }
                        val gesture = GestureDescription.Builder()
                            .addStroke(GestureDescription.StrokeDescription(p1, 0L, 45L))
                            .addStroke(GestureDescription.StrokeDescription(p2, 110L, 45L))
                            .build()
                        val ok = safeDispatchGesture(gesture, "social_double_tap_like")
                        ScreenActionResult(ok, if (ok) "Liked the current post with a double-tap, Sir." else "Unable to like this post, Sir.")
                    }
                }
                "repost", "retweet", "boost" -> {
                    val rect = findClickableByKeywords(root, listOf("repost", "retweet", "echo", "remix", "reshare"))
                    if (rect != null) tapBoundsCenter(rect, "Repost")
                    else ScreenActionResult(false, "I couldn't spot a Repost button on this screen, Sir. Ask me to read screen or share instead.")
                }
                "share" -> {
                    val rect = findClickableByKeywords(root, listOf("share", "send to", "forward"))
                    if (rect != null) tapBoundsCenter(rect, "Share")
                    else ScreenActionResult(false, "No Share button is visible right now, Sir.")
                }
                "save", "bookmark" -> {
                    val rect = findClickableByKeywords(root, listOf("save", "bookmark", "favorite", "add to favorites"))
                    if (rect != null) tapBoundsCenter(rect, "Save")
                    else ScreenActionResult(false, "No Save or Bookmark button is visible right now, Sir.")
                }
                "follow", "subscribe" -> {
                    val rect = findClickableByKeywords(root, listOf("follow", "subscribe"))
                    if (rect != null) tapBoundsCenter(rect, "Follow")
                    else ScreenActionResult(false, "No Follow or Subscribe button is visible right now, Sir.")
                }
                "comment", "comments" -> {
                    val rect = findClickableByKeywords(root, listOf("comment", "comments", "reply", "add a comment"))
                    if (rect != null) tapBoundsCenter(rect, "Comments")
                    else ScreenActionResult(false, "I couldn't find the Comments button on this screen, Sir.")
                }
                "next", "scroll_down", "scroll_next" -> scrollScreen(forward = true)
                "previous", "scroll_up" -> scrollScreen(forward = false)
                "swipe_left" -> swipeHorizontal(toLeft = true)
                "swipe_right" -> swipeHorizontal(toLeft = false)
                "dms", "messages", "inbox" -> {
                    val rect = findClickableByKeywords(root, listOf("messages", "direct", "chat", "chats", "inbox", "messenger"))
                    if (rect != null) tapBoundsCenter(rect, "Messages")
                    else ScreenActionResult(false, "I couldn't see a Direct Messages icon on this screen, Sir.")
                }
                "profile" -> {
                    val rect = findClickableByKeywords(root, listOf("profile", "account", "me"))
                    if (rect != null) tapBoundsCenter(rect, "Profile")
                    else ScreenActionResult(false, "No Profile tab found on this screen, Sir.")
                }
                "home_feed", "feed" -> {
                    val rect = findClickableByKeywords(root, listOf("home", "for you", "feed"))
                    if (rect != null) tapBoundsCenter(rect, "Home")
                    else ScreenActionResult(false, "No Home feed tab found on this screen, Sir.")
                }
                "reels" -> {
                    val rect = findClickableByKeywords(root, listOf("reels", "shorts", "video"))
                    if (rect != null) tapBoundsCenter(rect, "Reels")
                    else ScreenActionResult(false, "No Reels tab found on this screen, Sir.")
                }
                else -> {
                    if (targetArg.isNotBlank()) clickNodeByText(targetArg) else clickNodeByText(action)
                }
            }
        }
    }

    private fun findClickableNodeByKeywords(root: AccessibilityNodeInfo, keywords: List<String>): AccessibilityNodeInfo? {
        return runSafeOp("findClickableNodeByKeywords", default = null) {
            val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
            traverseNodes(root) { node ->
                if (!safeIsVisible(node)) return@traverseNodes
                val sig = nodeSignature(node)
                val matchedIndex = keywords.indexOfFirst { kw -> sig.contains(kw) }
                if (matchedIndex >= 0) {
                    candidates.add(node to matchedIndex)
                }
            }
            val best = candidates.minByOrNull { it.second }?.first ?: return@runSafeOp null
            var cur: AccessibilityNodeInfo? = best
            var depth = 0
            while (cur != null && depth < 6) {
                if (safeIsClickable(cur)) return@runSafeOp cur
                cur = safeParent(cur)
                depth++
            }
            best
        }
    }

    private fun findClickableByKeywords(root: AccessibilityNodeInfo, keywords: List<String>): Rect? {
        val best = findClickableNodeByKeywords(root, keywords) ?: return null
        return findClickableAncestorBounds(best) ?: safeBounds(best)
    }

    private fun findClickableAncestorBounds(node: AccessibilityNodeInfo, maxDepth: Int = 5): Rect? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < maxDepth) {
            if (safeIsClickable(cur)) {
                val r = safeBounds(cur)
                if (r.width() > 8 && r.height() > 8) return r
            }
            cur = safeParent(cur)
            depth++
        }
        return null
    }

    private fun isInsideSearchArea(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 4) {
            if (nodeSignature(cur).contains("search")) return true
            cur = safeParent(cur)
            depth++
        }
        return false
    }

    fun analyzeCurrentFlowStep(): ScreenFlowGuidance {
        val summary = readScreenSummary()
        val lower = summary.lowercase(Locale.US)

        return when {
            lower.contains("passport") || lower.contains("national id") || lower.contains("driver") ||
                lower.contains("front of id") || lower.contains("back of id") || lower.contains("selfie") ||
                lower.contains("verify identity") || lower.contains("kyc") ||
                (lower.contains("upload") && (lower.contains("id") || lower.contains("document") || lower.contains("photo"))) ||
                lower.contains("take photo") || lower.contains("take a photo") -> {
                ScreenFlowGuidance(
                    stepKind = "ID_UPLOAD",
                    summary = summary,
                    spokenGuidance = "Step guidance, Sir: This screen is asking for identity verification or a document photo upload. Place your ID on a flat, well-lit surface with zero glare and keep all four corners inside the frame—or position your face in bright light for a selfie. Tap the Upload or Take Photo button (or tell me \"Open camera\" or \"Tap upload\"), review the preview clearly, and tell me when you are ready for the next step."
                )
            }
            lower.contains("verification code") || lower.contains("otp") || lower.contains("2fa") ||
                lower.contains("authenticator") || lower.contains("enter code") || lower.contains("check your email") -> {
                ScreenFlowGuidance(
                    stepKind = "OTP_VERIFICATION",
                    summary = summary,
                    spokenGuidance = "Step guidance, Sir: This page is asking for a verification code or two-factor confirmation. Check your email or SMS inbox for the latest code, or tell me the code and I can type it into the verification box for you."
                )
            }
            lower.contains("captcha") || lower.contains("not a robot") || lower.contains("human verification") -> {
                ScreenFlowGuidance(
                    stepKind = "CAPTCHA",
                    summary = summary,
                    spokenGuidance = "Step guidance, Sir: There is a human verification or CAPTCHA challenge on screen. Please complete that check manually, then tap Continue or tell me to proceed."
                )
            }
            lower.contains("input fields:") && (
                lower.contains("password") || lower.contains("email") || lower.contains("sign in") ||
                    lower.contains("log in") || lower.contains("sign up") || lower.contains("register") ||
                    lower.contains("create account")
                ) -> {
                val isSignUp = lower.contains("sign up") || lower.contains("register") || lower.contains("create account")
                val modeWord = if (isSignUp) "sign-up" else "sign-in"
                ScreenFlowGuidance(
                    stepKind = if (isSignUp) "SIGNUP_FORM" else "SIGNIN_FORM",
                    summary = summary,
                    spokenGuidance = "Step guidance, Sir: I see a $modeWord form on this page. Say \"Fill my credentials\" and I will populate the matching fields from your encrypted vault, then pause so you can verify everything before submitting."
                )
            }
            else -> {
                ScreenFlowGuidance(
                    stepKind = "GENERAL_SCREEN",
                    summary = summary,
                    spokenGuidance = summary
                )
            }
        }
    }

    fun typeIntoActiveOrMatchingField(text: String, fieldHint: String? = null): ScreenActionResult {
        return runSafeAction("typeIntoActiveOrMatchingField") {
            val root = activeAppRootWindow()
                ?: return@runSafeAction ScreenActionResult(false, "I cannot read the active screen right now, Sir.")

            val editables = mutableListOf<AccessibilityNodeInfo>()
            traverseNodes(root) { node ->
                if (safeIsEditable(node) && safeIsVisible(node)) {
                    editables.add(node)
                }
            }

            val hintLower = fieldHint?.trim()?.lowercase(Locale.US).orEmpty()
            val focusedInput = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }
                .getOrNull()?.takeIf { safeIsEditable(it) }

            val targetNode = when {
                hintLower.isNotBlank() -> {
                    editables.firstOrNull { nodeMatchesHint(it, hintLower) }
                        ?: focusedInput
                        ?: editables.firstOrNull()
                }
                else -> {
                    focusedInput
                        ?: editables.firstOrNull { runCatching { it.isFocused }.getOrDefault(false) }
                        ?: editables.firstOrNull()
                }
            } ?: return@runSafeAction ScreenActionResult(
                false,
                "No editable text box is currently open on screen, Sir. Tap a text field first or open a search bar."
            )

            val rect = safeBounds(targetNode)
            runCatching {
                overlayManager?.showHighlightBoxes(listOf(HighlightTarget(rect, label = "Input")), 1800L)
                overlayManager?.showTapRipple(rect.centerX().toFloat(), rect.centerY().toFloat(), "Type")
            }

            val setOk = writeTextIntoNode(targetNode, text)
            if (setOk) {
                ScreenActionResult(true, "Entered the requested text into the active field, Sir.", rect)
            } else {
                ScreenActionResult(
                    false,
                    "I copied the text to your clipboard, Sir, as this input box restricts direct filling.",
                    rect
                )
            }
        }
    }

    fun fillFormFromVault(
        profile: SecureCredentialStore.SignupProfile,
        savedCredential: SecureCredentialStore.SavedCredentialEntry?,
        generatedPassword: String?,
        isSignInHint: Boolean
    ): ScreenActionResult {
        return runSafeAction("fillFormFromVault") {
            val root = activeAppRootWindow()
                ?: return@runSafeAction ScreenActionResult(false, "Open the website or app login/signup page first, Sir.")
            if (safePackageName(root) == packageName) {
                return@runSafeAction ScreenActionResult(
                    false,
                    "Open the website or app login page first, Sir, so I don't fill ZYRAX's own screen."
                )
            }

            val editables = mutableListOf<AccessibilityNodeInfo>()
            traverseNodes(root) { node ->
                if (safeIsEditable(node) && safeIsVisible(node) && !isBrowserAddressBar(node)) {
                    editables.add(node)
                }
            }
            if (editables.isEmpty()) {
                return@runSafeAction ScreenActionResult(
                    false,
                    "I don't see any login or signup input boxes on this screen yet, Sir. Open a sign-in page (not just a new tab) or tap into the form and ask me again."
                )
            }

            val effectiveEmail = savedCredential?.usernameOrEmail?.takeIf { it.contains("@") }
                ?: profile.email.ifBlank { savedCredential?.usernameOrEmail.orEmpty() }
            val effectiveUser = savedCredential?.usernameOrEmail?.takeIf { !it.contains("@") }
                ?: profile.username.ifBlank { savedCredential?.usernameOrEmail.orEmpty() }
            val effectivePassword = savedCredential?.password?.takeIf { it.isNotEmpty() }
                ?: profile.defaultPassword.takeIf { it.isNotEmpty() }
                ?: if (!isSignInHint) generatedPassword else null

            val nameParts = profile.fullName.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            val firstName = nameParts.firstOrNull().orEmpty()
            val lastName = if (nameParts.size > 1) nameParts.drop(1).joinToString(" ") else ""

            val filled = mutableListOf<String>()
            val highlightedTargets = mutableListOf<HighlightTarget>()

            for (node in editables) {
                val sig = nodeSignature(node)
                val adjSig = if (sig.isBlank()) adjacentLabelSignature(node) else "$sig ${adjacentLabelSignature(node)}"
                val inputType = runCatching { node.inputType }.getOrDefault(0)
                val variation = inputType and InputType.TYPE_MASK_VARIATION
                val inputClass = inputType and InputType.TYPE_MASK_CLASS
                val isPasswordByType = safeIsPassword(node) ||
                    (inputClass == InputType.TYPE_CLASS_TEXT && (
                        variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                        ))
                val isEmailByType = inputClass == InputType.TYPE_CLASS_TEXT && (
                    variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                        variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                    )
                val isPhoneByType = inputClass == InputType.TYPE_CLASS_PHONE

                val pair: Pair<String, String>? = when {
                    (isEmailByType || adjSig.contains("email") || adjSig.contains("e-mail")) && effectiveEmail.isNotBlank() ->
                        "Email" to effectiveEmail
                    isPasswordByType || adjSig.contains("password") || adjSig.contains("passcode") ->
                        if (!effectivePassword.isNullOrBlank()) "Password" to effectivePassword else null
                    (adjSig.contains("user") || adjSig.contains("handle") || adjSig.contains("nick") || adjSig.contains("login")) && effectiveUser.isNotBlank() ->
                        "Username/Login" to effectiveUser
                    (adjSig.contains("first") && adjSig.contains("name")) && firstName.isNotBlank() ->
                        "First Name" to firstName
                    ((adjSig.contains("last") && adjSig.contains("name")) || adjSig.contains("surname")) && lastName.isNotBlank() ->
                        "Last Name" to lastName
                    (adjSig.contains("name") && !adjSig.contains("user")) && profile.fullName.isNotBlank() ->
                        "Full Name" to profile.fullName
                    (isPhoneByType || adjSig.contains("phone") || adjSig.contains("mobile") || adjSig.contains("tel")) && profile.phoneNumber.isNotBlank() ->
                        "Phone Number" to profile.phoneNumber
                    (adjSig.contains("birth") || adjSig.contains("dob")) && profile.dateOfBirth.isNotBlank() ->
                        "Date of Birth" to profile.dateOfBirth
                    adjSig.contains("country") && profile.country.isNotBlank() ->
                        "Country" to profile.country
                    (adjSig.contains("address") || adjSig.contains("street")) && profile.addressLine.isNotBlank() ->
                        "Address" to profile.addressLine
                    adjSig.contains("city") && profile.city.isNotBlank() ->
                        "City" to profile.city
                    (adjSig.contains("postal") || adjSig.contains("zip")) && profile.postalCode.isNotBlank() ->
                        "Postal Code" to profile.postalCode
                    editables.size <= 2 && !isPasswordByType && (effectiveEmail.isNotBlank() || effectiveUser.isNotBlank()) ->
                        "Login" to (savedCredential?.usernameOrEmail?.ifBlank { effectiveEmail } ?: effectiveEmail.ifBlank { effectiveUser })
                    else -> null
                }

                if (pair != null && writeTextIntoNode(node, pair.second)) {
                    filled.add(pair.first)
                    val rect = safeBounds(node)
                    highlightedTargets.add(HighlightTarget(rect, label = pair.first, accentColor = Color.rgb(16, 185, 129)))
                }
            }

            if (highlightedTargets.isNotEmpty()) {
                runCatching { overlayManager?.showHighlightBoxes(highlightedTargets, 2600L) }
            }

            val flowCheck = analyzeCurrentFlowStep()
            val extraStepTip = if (flowCheck.stepKind == "ID_UPLOAD" || flowCheck.stepKind == "CAPTCHA") {
                " Note: ${flowCheck.spokenGuidance}"
            } else {
                ""
            }

            if (filled.isNotEmpty()) {
                val credSource = savedCredential?.let { " for ${it.serviceName}" }.orEmpty()
                ScreenActionResult(
                    true,
                    "With your permission, I filled ${filled.distinct().joinToString(", ")}$credSource on this page, Sir. Please review, complete any CAPTCHA or verification, and tap Submit when ready.$extraStepTip"
                )
            } else {
                ScreenActionResult(
                    false,
                    "I found ${editables.size} field(s), but none matched your saved details yet, Sir. Add your info under the Credentials tab or tell me specifically what to enter."
                )
            }
        }
    }

    private fun writeTextIntoNode(targetNode: AccessibilityNodeInfo, text: String): Boolean {
        return runSafeOp("writeTextIntoNode", default = false) {
            safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_FOCUS)
            safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_CLICK)

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            if (safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                return@runSafeOp true
            }

            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("ZYRAX Input", text))
            safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_PASTE)
        }
    }

    private fun readClipboardPlainText(): String {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        return runCatching {
            val clip = cm.primaryClip ?: return@runCatching ""
            if (clip.itemCount <= 0) return@runCatching ""
            clip.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        }.getOrDefault("")
    }

    private fun resolveTargetEditableNode(fieldHint: String = ""): AccessibilityNodeInfo? {
        val roots = allInteractiveRoots(includeInputMethod = false, includeSystem = false)
        val editables = mutableListOf<AccessibilityNodeInfo>()
        var focusedInput: AccessibilityNodeInfo? = null
        for (root in roots) {
            if (focusedInput == null) {
                focusedInput = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }
                    .getOrNull()?.takeIf { safeIsEditable(it) && safeIsVisible(it) }
            }
            traverseNodes(root) { node ->
                if (safeIsEditable(node) && safeIsVisible(node)) {
                    editables.add(node)
                }
            }
        }
        val hintLower = fieldHint.trim().lowercase(Locale.US)
        return when {
            hintLower.isNotBlank() -> {
                editables.firstOrNull { nodeMatchesHint(it, hintLower) }
                    ?: focusedInput
                    ?: editables.firstOrNull { !isBrowserAddressBar(it) }
                    ?: editables.firstOrNull()
            }
            else -> {
                focusedInput
                    ?: editables.firstOrNull { runCatching { it.isFocused }.getOrDefault(false) }
                    ?: editables.firstOrNull { !isBrowserAddressBar(it) && nodeSignature(it).let { s -> s.contains("message") || s.contains("chat") || s.contains("reply") || s.contains("search") } }
                    ?: editables.firstOrNull { !isBrowserAddressBar(it) }
                    ?: editables.firstOrNull()
            }
        }
    }

    fun pasteClipboardText(fieldHint: String = "", replaceExisting: Boolean = false): ScreenActionResult {
        return runSafeAction("pasteClipboardText") {
            val clipText = readClipboardPlainText()
            if (clipText.isBlank()) {
                return@runSafeAction ScreenActionResult(false, "Your clipboard is empty right now, Sir.")
            }
            val targetNode = resolveTargetEditableNode(fieldHint)
            if (targetNode == null) {
                if (fieldHint.contains("search", ignoreCase = true)) {
                    return@runSafeAction findAndTapSearchAndType(clipText)
                }
                return@runSafeAction ScreenActionResult(
                    false,
                    "No text input box is open on this screen yet, Sir. Tap a field first or say what to paste into."
                )
            }

            val rect = safeBounds(targetNode)
            runCatching {
                overlayManager?.showHighlightBoxes(listOf(HighlightTarget(rect, label = "Paste")), 1800L)
                overlayManager?.showTapRipple(rect.centerX().toFloat(), rect.centerY().toFloat(), "Paste")
            }

            safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_FOCUS)
            safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_CLICK)

            val ok = if (replaceExisting) {
                writeTextIntoNode(targetNode, clipText)
            } else {
                val existing = if (safeIsPassword(targetNode)) "" else safeText(targetNode)
                if (existing.isNotEmpty()) {
                    val selArgs = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, existing.length)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, existing.length)
                    }
                    safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
                }
                safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_PASTE) ||
                    writeTextIntoNode(targetNode, clipText)
            }

            if (ok) {
                ScreenActionResult(true, "Pasted from your clipboard, Sir.", rect)
            } else {
                ScreenActionResult(false, "I focused the box, Sir, but Android restricted pasting directly into it.", rect)
            }
        }
    }

    fun copyTextFromScreen(targetHint: String = ""): ScreenActionResult {
        return runSafeAction("copyTextFromScreen") {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return@runSafeAction ScreenActionResult(false, "Clipboard service is unavailable, Sir.")

            val cleanHint = targetHint.trim()
            if (cleanHint.isBlank()) {
                val editable = resolveTargetEditableNode("")
                if (editable != null && !safeIsPassword(editable)) {
                    val txt = safeText(editable)
                    if (txt.isNotBlank()) {
                        if (!safePerformAction(editable, AccessibilityNodeInfo.ACTION_COPY)) {
                            clipboard.setPrimaryClip(ClipData.newPlainText("ZYRAX Copy", txt))
                        }
                        val rect = safeBounds(editable)
                        runCatching { overlayManager?.showHighlightBoxes(listOf(HighlightTarget(rect, label = "Copied")), 1600L) }
                        return@runSafeAction ScreenActionResult(true, "Copied \"${txt.take(48)}\" to clipboard, Sir.", rect)
                    }
                }
            }

            val roots = allInteractiveRoots(includeInputMethod = false, includeSystem = true)
            if (cleanHint.isNotBlank() && !cleanHint.equals("this", ignoreCase = true) && !cleanHint.equals("text", ignoreCase = true)) {
                var bestNode: AccessibilityNodeInfo? = null
                var bestScore = Int.MAX_VALUE
                var bestText = ""
                for (root in roots) {
                    traverseNodes(root) { node ->
                        if (!safeIsVisible(node) || safeIsPassword(node)) return@traverseNodes
                        val rawText = safeText(node).ifBlank { safeContentDesc(node) }
                        if (rawText.isBlank()) return@traverseNodes
                        val score = ScreenNodeMatcher.scoreTextMatch(rawText, cleanHint)
                        if (score < bestScore) {
                            bestScore = score
                            bestNode = node
                            bestText = rawText
                        }
                    }
                }
                if (bestNode != null && bestText.isNotBlank()) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("ZYRAX Copy", bestText))
                    val rect = safeBounds(bestNode!!)
                    runCatching { overlayManager?.showHighlightBoxes(listOf(HighlightTarget(rect, label = "Copied")), 1600L) }
                    return@runSafeAction ScreenActionResult(true, "Copied \"${bestText.take(48)}\" to clipboard, Sir.", rect)
                }
            }

            // Fallback: copy first substantial visible non-noise text on screen
            for (root in roots) {
                var fallbackNode: AccessibilityNodeInfo? = null
                var fallbackText = ""
                traverseNodes(root) { node ->
                    if (fallbackNode != null || !safeIsVisible(node) || safeIsPassword(node)) return@traverseNodes
                    val t = safeText(node).trim()
                    if (t.length >= 6 && !ScreenNodeMatcher.isPureBadgeOrTimestampNoise(t)) {
                        fallbackNode = node
                        fallbackText = t
                    }
                }
                if (fallbackNode != null && fallbackText.isNotBlank()) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("ZYRAX Copy", fallbackText))
                    val rect = safeBounds(fallbackNode!!)
                    runCatching { overlayManager?.showHighlightBoxes(listOf(HighlightTarget(rect, label = "Copied")), 1600L) }
                    return@runSafeAction ScreenActionResult(true, "Copied \"${fallbackText.take(48)}\" to clipboard, Sir.", rect)
                }
            }
            ScreenActionResult(false, "I couldn't find copyable text matching \"${cleanHint.ifBlank { "that" }}\", Sir.")
        }
    }

    fun performTextEditing(operation: String, fieldHint: String = ""): ScreenActionResult {
        return runSafeAction("performTextEditing") {
            val targetNode = resolveTargetEditableNode(fieldHint)
                ?: return@runSafeAction ScreenActionResult(false, "No editable text box is open on screen right now, Sir.")
            val rect = safeBounds(targetNode)
            val opLower = operation.lowercase(Locale.US).trim()
            val currentText = if (safeIsPassword(targetNode)) "" else safeText(targetNode)

            safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_FOCUS)
            safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_CLICK)

            return@runSafeAction when (opLower) {
                "select_all", "select all" -> {
                    val args = Bundle().apply {
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, currentText.length)
                    }
                    val ok = safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
                    ScreenActionResult(ok, if (ok) "Selected all text in the box, Sir." else "Could not select text in this box, Sir.", rect)
                }
                "cut" -> {
                    if (currentText.isNotBlank() && !safeIsPassword(targetNode)) {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("ZYRAX Cut", currentText))
                    }
                    val clearArgs = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                    }
                    val ok = safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
                    ScreenActionResult(ok, if (ok) "Cut text to clipboard, Sir." else "Could not cut text in this box, Sir.", rect)
                }
                else -> {
                    val clearArgs = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                    }
                    val ok = safePerformAction(targetNode, AccessibilityNodeInfo.ACTION_SET_TEXT, clearArgs)
                    ScreenActionResult(ok, if (ok) "Cleared the text box, Sir." else "Could not clear this text box, Sir.", rect)
                }
            }
        }
    }

    fun hasVisibleMatchingNode(targetText: String): Boolean {
        return runSafeOp("hasVisibleMatchingNode", default = false) {
            findBestMatchingNode(targetText, includeKeyboard = false) != null
        }
    }

    private fun hasScrollableContainer(): Boolean {
        val root = activeAppRootWindow() ?: return false
        var found = false
        traverseNodes(root) { node ->
            if (!found && safeIsScrollable(node) && safeIsVisible(node)) {
                found = true
            }
        }
        return found
    }

    private fun findBestMatchingNode(
        targetText: String,
        includeKeyboard: Boolean = true,
        allowPassiveFallback: Boolean = false
    ): Pair<AccessibilityNodeInfo, String>? {
        val roots = allInteractiveRoots(includeInputMethod = includeKeyboard, includeSystem = true)
        if (roots.isEmpty()) return null
        val clean = targetText.trim()
        if (clean.isBlank()) return null
        val qLower = clean.lowercase(Locale.US)
        val allowResNameMatch = qLower in setOf(
            "search", "add", "plus", "fab", "close", "back", "more", "menu", "settings",
            "send", "delete", "edit", "share", "save", "done", "ok", "alarm", "clock",
            "timer", "next", "previous", "play", "pause", "favorite", "like", "bookmark"
        )

        data class ScoredCandidate(val score: Int, val node: AccessibilityNodeInfo, val displayLabel: String)
        val scored = mutableListOf<ScoredCandidate>()

        for (root in roots) {
            traverseNodes(root) { node ->
                if (!safeIsVisible(node)) return@traverseNodes
                val rawText = if (safeIsPassword(node)) "" else safeText(node)
                val desc = safeContentDesc(node)
                val hint = safeHintText(node)
                val resName = if (allowResNameMatch) safeResName(node).replace('_', ' ').trim() else ""

                val visibleFields = listOf(rawText, desc, hint)
                var bestMatchScore = Int.MAX_VALUE
                var matchedField = rawText.ifBlank { desc }.ifBlank { clean }
                for (f in visibleFields) {
                    if (f.isBlank()) continue
                    val s = ScreenNodeMatcher.scoreTextMatch(f, clean, allowFuzzyEditDistance = true)
                    if (s < bestMatchScore) {
                        bestMatchScore = s
                        matchedField = f
                    }
                }
                if (allowResNameMatch && resName.isNotBlank()) {
                    val sRes = ScreenNodeMatcher.scoreTextMatch(resName, clean, allowFuzzyEditDistance = false)
                    if (sRes != Int.MAX_VALUE && sRes + 8 < bestMatchScore) {
                        bestMatchScore = sRes + 8
                        matchedField = rawText.ifBlank { desc }.ifBlank { resName }
                    }
                }
                if (bestMatchScore != Int.MAX_VALUE) {
                    val hasClickable = safeIsClickable(node) || findClickableAncestorBounds(node, maxDepth = 6) != null
                    val clickPenalty = when {
                        hasClickable -> 0
                        allowPassiveFallback -> 4
                        else -> 12
                    }
                    val totalScore = bestMatchScore + clickPenalty
                    // Confidence floor: reject weak non-clickable fuzzy hits rather than tapping a random element
                    if (totalScore <= 11) {
                        scored.add(ScoredCandidate(totalScore, node, matchedField))
                    }
                }
            }
        }
        val best = scored.minByOrNull { it.score } ?: return null
        return best.node to best.displayLabel
    }

    fun clickNodeByText(targetText: String): ScreenActionResult {
        return runSafeAction("clickNodeByText") {
            val clean = targetText.trim()
            if (clean.isBlank()) return@runSafeAction ScreenActionResult(false, "Tell me which button, tab, or key to tap, Sir.")

            val match = findBestMatchingNode(clean, includeKeyboard = true)
                ?: return@runSafeAction ScreenActionResult(false, "I could not find \"$clean\" on this screen, Sir.")

            tapMatchedNode(match.first, match.second)
        }
    }

    suspend fun clickNodeByTextSmart(targetText: String, allowAutoScroll: Boolean = true): ScreenActionResult {
        val immediate = clickNodeByText(targetText)
        if (immediate.success || !allowAutoScroll) return immediate

        if (!hasScrollableContainer()) return immediate

        // Scroll forward cleanly to check items just below the current fold
        val scroll1 = scrollScreen(forward = true)
        if (scroll1.success) {
            delay(340L)
            val after1 = clickNodeByText(targetText)
            if (after1.success) return after1
        }
        return immediate
    }

    suspend fun scrollAndFindText(targetText: String, maxScrolls: Int = 3): ScreenActionResult {
        val clean = targetText.trim()
        if (clean.isBlank()) return ScreenActionResult(false, "Tell me what to scroll to on this screen, Sir.")
        val immediate = clickNodeByText(clean)
        if (immediate.success) return immediate

        if (!hasScrollableContainer()) {
            return ScreenActionResult(false, "I couldn't find \"$clean\" and this screen doesn't scroll further, Sir.")
        }
        repeat(maxScrolls.coerceIn(1, 5)) {
            val scrolled = scrollScreen(forward = true)
            if (!scrolled.success) return@repeat
            delay(360L)
            val found = clickNodeByText(clean)
            if (found.success) return found
        }
        return ScreenActionResult(false, "I scrolled down looking for \"$clean\" but couldn't spot it yet, Sir.")
    }

    fun longPressNodeByText(targetText: String): ScreenActionResult {
        return runSafeAction("longPressNodeByText") {
            val clean = targetText.trim()
            if (clean.isBlank()) return@runSafeAction ScreenActionResult(false, "Tell me what item or area to press and hold, Sir.")

            // 1. Direct #index targeting (refresh rich map on demand)
            val idxNum = Regex("^#?(\\d+)$").find(clean)?.groupValues?.get(1)?.toIntOrNull()
            if (idxNum != null) {
                if (lastIndexedNodes.isEmpty()) {
                    readRichScreenMap(maxNodes = 96)
                }
                val indexed = lastIndexedNodes.firstOrNull { it.index == idxNum }
                if (indexed != null && indexed.bounds.width() > 4 && indexed.bounds.height() > 4) {
                    return@runSafeAction longPressBoundsCenter(indexed.bounds, indexed.label)
                }
            }

            // 2. Semantic message / photo / last-item targeting (ideal for highlighting chat messages)
            val qLower = clean.lowercase(Locale.US)
            if (qLower in setOf(
                    "message", "the message", "this message", "last message", "latest message",
                    "recent message", "photo", "image", "picture"
                )
            ) {
                findMessageOrMediaLongPressTarget(preferBottom = !qLower.contains("first"))?.let { (rect, lbl) ->
                    return@runSafeAction longPressBoundsCenter(rect, lbl)
                }
            }

            // 3. Explicit screen-part / region / coordinate targeting (e.g., center, top left, 40%, 60%)
            resolveScreenPartRect(clean)?.let { (regionRect, regionLabel) ->
                return@runSafeAction longPressBoundsCenter(regionRect, regionLabel)
            }

            // 4. Match text/content (including non-clickable message bubbles & passive cards)
            val match = findBestMatchingNode(clean, includeKeyboard = false, allowPassiveFallback = true)
                ?: return@runSafeAction ScreenActionResult(false, "I couldn't find \"$clean\" on this screen, Sir.")
            val node = match.first
            val nodeRect = safeBounds(node)
            val clickableRect = findClickableAncestorBounds(node, maxDepth = 4)
            // Keep message-row bounds reasonable; avoid accidentally stretching to a huge full-screen wrapper
            val dm = resources.displayMetrics
            val rect = if (clickableRect != null && clickableRect.height() < dm.heightPixels * 0.45f) {
                clickableRect
            } else {
                nodeRect
            }
            if (rect.width() <= 4 || rect.height() <= 4) {
                return@runSafeAction ScreenActionResult(false, "Bounds for \"$clean\" are unavailable, Sir.")
            }
            longPressBoundsCenter(rect, match.second, node)
        }
    }

    suspend fun longPressNodeByTextSmart(targetText: String, allowAutoScroll: Boolean = true): ScreenActionResult {
        val immediate = longPressNodeByText(targetText)
        if (immediate.success || !allowAutoScroll) return immediate

        val clean = targetText.trim()
        if (clean.startsWith("#") || resolveScreenPartRect(clean) != null) return immediate
        if (!hasScrollableContainer()) return immediate

        val scroll1 = scrollScreen(forward = true)
        if (scroll1.success) {
            delay(340L)
            val after1 = longPressNodeByText(clean)
            if (after1.success) return after1
        }
        return immediate
    }

    private fun resolveScreenPartRect(spec: String): Pair<Rect, String>? {
        val lower = spec.lowercase(Locale.US)
            .replace("of the screen", "")
            .replace("of screen", "")
            .replace("on screen", "")
            .replace("the screen", "center")
            .replace("screen", "")
            .replace(Regex("\\s+"), " ")
            .trim()
        val dm = resources.displayMetrics
        val w = dm.widthPixels.coerceAtLeast(100)
        val h = dm.heightPixels.coerceAtLeast(100)

        fun boxAt(fx: Float, fy: Float, bw: Int = 96, bh: Int = 96): Rect {
            val cx = (w * fx).toInt().coerceIn(bw / 2 + 8, w - bw / 2 - 8)
            val cy = (h * fy).toInt().coerceIn(bh / 2 + 8, h - bh / 2 - 8)
            return Rect(cx - bw / 2, cy - bh / 2, cx + bw / 2, cy + bh / 2)
        }

        // Percentage pair: "35%, 60%" or "35% 60%"
        val pctMatch = Regex("^(\\d{1,3})\\s*%[,\\s]+(\\d{1,3})\\s*%$").find(lower)
        if (pctMatch != null) {
            val px = (pctMatch.groupValues[1].toFloat() / 100f).coerceIn(0.08f, 0.92f)
            val py = (pctMatch.groupValues[2].toFloat() / 100f).coerceIn(0.08f, 0.92f)
            return boxAt(px, py) to "screen (${pctMatch.groupValues[1]}%, ${pctMatch.groupValues[2]}%)"
        }

        val normRegion = lower
            .replace("upper", "top")
            .replace("lower", "bottom")
            .replace("-", " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        return when (normRegion) {
            "center", "middle", "here" -> boxAt(0.50f, 0.50f) to "screen center"
            "top", "top center", "top middle" -> boxAt(0.50f, 0.22f) to "top area"
            "bottom", "bottom center", "bottom middle" -> boxAt(0.50f, 0.80f) to "bottom area"
            "left", "left side", "middle left" -> boxAt(0.20f, 0.50f) to "left side"
            "right", "right side", "middle right" -> boxAt(0.80f, 0.50f) to "right side"
            "top left", "top left corner" -> boxAt(0.22f, 0.22f) to "top-left area"
            "top right", "top right corner" -> boxAt(0.78f, 0.22f) to "top-right area"
            "bottom left", "bottom left corner" -> boxAt(0.22f, 0.78f) to "bottom-left area"
            "bottom right", "bottom right corner" -> boxAt(0.78f, 0.78f) to "bottom-right area"
            else -> null
        }
    }

    private fun findMessageOrMediaLongPressTarget(preferBottom: Boolean = true): Pair<Rect, String>? {
        val root = activeAppRootWindow() ?: return null
        val dm = resources.displayMetrics
        val minY = (dm.heightPixels * 0.14f).toInt()
        val maxY = (dm.heightPixels * 0.86f).toInt()
        val candidates = mutableListOf<Pair<Rect, String>>()
        traverseNodes(root) { node ->
            if (!safeIsVisible(node) || safeIsEditable(node)) return@traverseNodes
            val rect = safeBounds(node)
            if (rect.width() < 40 || rect.height() < 26) return@traverseNodes
            if (rect.centerY() !in minY..maxY) return@traverseNodes
            if (rect.height() > dm.heightPixels * 0.45f) return@traverseNodes
            val rawText = if (safeIsPassword(node)) "" else safeText(node).ifBlank { safeContentDesc(node) }
            if (rawText.isNotBlank() && !ScreenNodeMatcher.isPureBadgeOrTimestampNoise(rawText) && rawText.length >= 2) {
                candidates.add(rect to rawText.take(36))
            }
        }
        if (candidates.isEmpty()) return null
        return if (preferBottom) {
            candidates.maxByOrNull { it.first.centerY() }
        } else {
            candidates.minByOrNull { it.first.centerY() }
        }
    }

    fun doubleTapNodeByText(targetText: String): ScreenActionResult {
        return runSafeAction("doubleTapNodeByText") {
            val clean = targetText.trim()
            if (clean.isBlank()) return@runSafeAction ScreenActionResult(false, "Tell me what item to double-tap, Sir.")
            val match = findBestMatchingNode(clean, includeKeyboard = false)
                ?: return@runSafeAction ScreenActionResult(false, "I couldn't find \"$clean\" on this screen, Sir.")
            val rect = findClickableAncestorBounds(match.first, maxDepth = 5) ?: safeBounds(match.first)
            if (rect.width() <= 4 || rect.height() <= 4) {
                return@runSafeAction ScreenActionResult(false, "Bounds for \"$clean\" are unavailable, Sir.")
            }
            doubleTapBoundsCenter(rect, match.second)
        }
    }

    private fun tapMatchedNode(candidate: AccessibilityNodeInfo, displayLabel: String): ScreenActionResult {
        val cleanLabel = displayLabel.take(36).ifBlank { "item" }
        var current: AccessibilityNodeInfo? = candidate
        var depth = 0
        while (current != null && depth < 6) {
            if (safeIsClickable(current)) {
                val rect = safeBounds(current)
                if (rect.width() > 4 && rect.height() > 4) {
                    runCatching {
                        overlayManager?.showHighlightBoxes(listOf(HighlightTarget(rect, label = cleanLabel)), 1500L)
                        overlayManager?.showTapRipple(rect.centerX().toFloat(), rect.centerY().toFloat(), cleanLabel)
                    }
                    if (safePerformAction(current, AccessibilityNodeInfo.ACTION_CLICK)) {
                        return ScreenActionResult(true, "Tapped \"$cleanLabel\", Sir.", rect)
                    }
                    return tapBoundsCenter(rect, cleanLabel)
                }
            }
            current = safeParent(current)
            depth++
        }
        val bounds = safeBounds(candidate)
        return if (bounds.width() > 6 && bounds.height() > 6) {
            tapBoundsCenter(bounds, cleanLabel)
        } else {
            ScreenActionResult(false, "I found \"$cleanLabel\", but it had no tappable bounds, Sir.")
        }
    }

    fun pressKeyboardKey(keyQuery: String): ScreenActionResult {
        return runSafeAction("pressKeyboardKey") {
            val clean = keyQuery.trim()
            val lower = clean.lowercase(Locale.US)
            if (lower.isBlank()) return@runSafeAction ScreenActionResult(false, "Tell me which key to press, Sir.")

            val isImeActionKey = lower in setOf("enter", "return", "go", "search", "send", "next", "done", "submit")
            val imeRoot = inputMethodWindowRoot()

            val aliases: List<String> = when (lower) {
                "enter", "return" -> listOf("enter", "done", "go", "search", "send", "next", "return")
                "backspace", "delete", "del", "erase" -> listOf("delete", "backspace", "del", "erase")
                "space", "spacebar", "space bar" -> listOf("space", "spacebar", "english")
                "shift", "caps", "caps lock" -> listOf("shift", "caps")
                else -> listOf(lower)
            }

            if (imeRoot != null) {
                var matchedNode: AccessibilityNodeInfo? = null
                var bestScore = Int.MAX_VALUE
                traverseNodes(imeRoot) { node ->
                    if (!safeIsVisible(node)) return@traverseNodes
                    val sig = nodeSignature(node)
                    val t = safeText(node).lowercase(Locale.US)
                    val d = safeContentDesc(node).lowercase(Locale.US)
                    aliases.forEachIndexed { idx, alias ->
                        val score = when {
                            t == alias || d == alias -> idx * 10
                            t.startsWith(alias) || d.startsWith(alias) -> idx * 10 + 2
                            sig.contains(alias) -> idx * 10 + 5
                            else -> Int.MAX_VALUE
                        }
                        if (score < bestScore) {
                            val rect = safeBounds(node)
                            if (rect.width() > 4 && rect.height() > 4) {
                                bestScore = score
                                matchedNode = node
                            }
                        }
                    }
                }
                val found = matchedNode
                if (found != null) {
                    val rect = safeBounds(found)
                    return@runSafeAction tapBoundsCenter(rect, "$clean key")
                }
            }

            if (isImeActionKey && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val appRoot = activeAppRootWindow()
                val focused = runCatching { appRoot?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
                if (focused != null && safePerformAction(focused, AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                    return@runSafeAction ScreenActionResult(true, "Pressed $clean, Sir.")
                }
            }

            if (imeRoot == null) {
                ScreenActionResult(false, "No on-screen keyboard is currently open to press \"$clean\", Sir.")
            } else {
                ScreenActionResult(false, "I couldn't find the \"$clean\" key on the visible keyboard, Sir.")
            }
        }
    }

    fun scrollScreen(forward: Boolean): ScreenActionResult {
        return runSafeAction("scrollScreen") {
            val root = activeAppRootWindow()
                ?: return@runSafeAction ScreenActionResult(false, "No screen is active to scroll, Sir.")

            runCatching {
                overlayManager?.showScrollChevron(
                    if (forward) ScrollOverlayDirection.DOWN else ScrollOverlayDirection.UP
                )
            }

            val dm = resources.displayMetrics
            val screenH = dm.heightPixels.coerceAtLeast(100)
            val verticalScrollables = mutableListOf<Pair<AccessibilityNodeInfo, Rect>>()
            traverseNodes(root) { node ->
                if (safeIsScrollable(node) && safeIsVisible(node)) {
                    val b = safeBounds(node)
                    val cls = safeClassName(node).lowercase(Locale.US)
                    if (!ScrollOrientationClassifier.isLikelyHorizontalScrollable(
                            classNameLower = cls,
                            left = b.left,
                            top = b.top,
                            right = b.right,
                            bottom = b.bottom,
                            screenHeight = screenH
                        )
                    ) {
                        verticalScrollables.add(node to b)
                    }
                }
            }
            // Prefer the largest vertical scrollable container rather than nested small headers/pickers
            verticalScrollables.sortByDescending { (_, b) ->
                b.height().toLong() * b.width().toLong()
            }

            val action = if (forward) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            for ((node, _) in verticalScrollables) {
                if (safePerformAction(node, action)) {
                    AccessibilityDiagnostics.onWindowCheckResult(
                        applicationContext ?: this,
                        success = true,
                        detail = "Vertical semantic scroll succeeded"
                    )
                    return@runSafeAction ScreenActionResult(true, "Scrolled ${if (forward) "down" else "up"}, Sir.")
                }
            }

            val cx = dm.widthPixels / 2f
            val startY = if (forward) dm.heightPixels * 0.74f else dm.heightPixels * 0.28f
            val endY = if (forward) dm.heightPixels * 0.24f else dm.heightPixels * 0.76f
            val path = Path().apply {
                moveTo(cx, startY)
                lineTo(cx, endY)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
            val dispatched = safeDispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                if (forward) "scroll_down" else "scroll_up"
            )
            if (dispatched) {
                ScreenActionResult(true, "Swiped ${if (forward) "down" else "up"}, Sir.")
            } else {
                ScreenActionResult(false, "Unable to scroll this screen, Sir.")
            }
        }
    }

    fun swipeHorizontal(toLeft: Boolean): ScreenActionResult {
        return runSafeAction("swipeHorizontal") {
            runCatching {
                overlayManager?.showScrollChevron(
                    if (toLeft) ScrollOverlayDirection.LEFT else ScrollOverlayDirection.RIGHT
                )
            }
            val dm = resources.displayMetrics
            val cy = dm.heightPixels * 0.50f
            val startX = if (toLeft) dm.widthPixels * 0.82f else dm.widthPixels * 0.18f
            val endX = if (toLeft) dm.widthPixels * 0.18f else dm.widthPixels * 0.82f
            val path = Path().apply {
                moveTo(startX, cy)
                lineTo(endX, cy)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
            val ok = safeDispatchGesture(
                GestureDescription.Builder().addStroke(stroke).build(),
                if (toLeft) "swipe_left" else "swipe_right"
            )
            ScreenActionResult(ok, if (ok) "Swiped ${if (toLeft) "left" else "right"}, Sir." else "Unable to swipe horizontally, Sir.")
        }
    }

    /**
     * Free-roam vertical, horizontal, and diagonal scrolling with adjustable distance, speed,
     * jump-to-top/bottom, and optional continuous auto-scroll loop until "stop scrolling".
     */
    fun scrollFreeRoam(
        direction: String,
        distanceFraction: Float = 0.55f,
        durationMs: Long = 320L,
        continuous: Boolean = false
    ): ScreenActionResult {
        val dir = direction.lowercase(Locale.US).trim().replace('-', '_').replace(' ', '_')
        if (dir == "stop" || dir == "pause" || dir == "halt") {
            val wasRunning = continuousScrollJob?.isActive == true
            stopFreeRoamScroll()
            return ScreenActionResult(
                true,
                if (wasRunning) "Stopped free-roam scrolling, Sir." else "Scrolling is already stopped, Sir."
            )
        }

        if (dir == "top" || dir == "bottom") {
            stopFreeRoamScroll()
            val forward = dir == "bottom"
            continuousScrollJob = serviceScope.launch {
                var prevSig = captureScrollPositionSignature()
                var unchangedCount = 0
                for (step in 1..28) {
                    if (!isActive) break
                    val stroked = dispatchFreeRoamStroke(if (forward) "down" else "up", 0.76f, 185L)
                    if (!stroked || unchangedCount == 1) {
                        performVerticalContainerScroll(forward = forward)
                    }
                    delay(250L)
                    val curSig = captureScrollPositionSignature()
                    if (curSig.isNotBlank() && curSig == prevSig) {
                        unchangedCount++
                        if (unchangedCount >= 2) break
                    } else {
                        unchangedCount = 0
                        prevSig = curSig
                    }
                }
            }
            return ScreenActionResult(true, "Scrolling to the $dir of this page, Sir.")
        }

        if (continuous) {
            stopFreeRoamScroll()
            val firstOk = dispatchFreeRoamStroke(dir, distanceFraction, durationMs)
            if (!firstOk) {
                return ScreenActionResult(false, "Unable to start free-roam $dir scroll here, Sir.")
            }
            continuousScrollJob = serviceScope.launch {
                var steps = 0
                while (isActive && steps < 24) {
                    delay((durationMs + 420L).coerceIn(520L, 1400L))
                    if (!isActive) break
                    val ok = dispatchFreeRoamStroke(dir, distanceFraction, durationMs)
                    if (!ok) break
                    steps++
                }
            }
            return ScreenActionResult(
                true,
                "Continuously scrolling ${dir.replace('_', ' ')}, Sir. Say \"stop scrolling\" anytime."
            )
        }

        val ok = dispatchFreeRoamStroke(dir, distanceFraction, durationMs)
        return if (ok) {
            ScreenActionResult(true, "Scrolled ${dir.replace('_', ' ')}, Sir.")
        } else {
            ScreenActionResult(false, "Unable to scroll ${dir.replace('_', ' ')} on this screen, Sir.")
        }
    }

    private fun captureScrollPositionSignature(): String {
        return runSafeOp("captureScrollPositionSignature", default = "") {
            val root = activeAppRootWindow() ?: return@runSafeOp ""
            val items = mutableListOf<String>()
            traverseNodes(root) { node ->
                if (items.size >= 16 || !safeIsVisible(node)) return@traverseNodes
                val text = (if (safeIsPassword(node)) "" else safeText(node)).ifBlank { safeContentDesc(node) }.trim()
                if (text.length >= 2 && !ScreenNodeMatcher.isPureBadgeOrTimestampNoise(text)) {
                    val b = safeBounds(node)
                    items.add("${text.take(24)}@${b.top}")
                }
            }
            items.joinToString("|")
        }
    }

    private fun performVerticalContainerScroll(forward: Boolean): Boolean {
        return runSafeOp("performVerticalContainerScroll", default = false) {
            val root = activeAppRootWindow() ?: return@runSafeOp false
            val dm = resources.displayMetrics
            val screenH = dm.heightPixels.coerceAtLeast(100)
            val verticalScrollables = mutableListOf<Pair<AccessibilityNodeInfo, Rect>>()
            traverseNodes(root) { node ->
                if (safeIsScrollable(node) && safeIsVisible(node)) {
                    val b = safeBounds(node)
                    val cls = safeClassName(node).lowercase(Locale.US)
                    if (!ScrollOrientationClassifier.isLikelyHorizontalScrollable(
                            classNameLower = cls,
                            left = b.left,
                            top = b.top,
                            right = b.right,
                            bottom = b.bottom,
                            screenHeight = screenH
                        )
                    ) {
                        verticalScrollables.add(node to b)
                    }
                }
            }
            verticalScrollables.sortByDescending { (_, b) -> b.height().toLong() * b.width().toLong() }
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            verticalScrollables.any { (node, _) -> safePerformAction(node, action) }
        }
    }

    private fun dispatchFreeRoamStroke(
        dir: String,
        distanceFraction: Float,
        durationMs: Long
    ): Boolean {
        return runSafeOp("dispatchFreeRoamStroke", default = false) {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val cx = w * 0.50f
            val cy = h * 0.50f
            val frac = distanceFraction.coerceIn(0.18f, 0.78f)
            // Finger drag vector: to view further down -> drag finger up; to view right -> drag finger left.
            val (dxNorm, dyNorm, overlayDir) = when (dir) {
                "down" -> Triple(0f, -1f, ScrollOverlayDirection.DOWN)
                "up" -> Triple(0f, 1f, ScrollOverlayDirection.UP)
                "right" -> Triple(-1f, 0f, ScrollOverlayDirection.RIGHT)
                "left" -> Triple(1f, 0f, ScrollOverlayDirection.LEFT)
                "down_right" -> Triple(-0.75f, -0.75f, ScrollOverlayDirection.DOWN_RIGHT)
                "down_left" -> Triple(0.75f, -0.75f, ScrollOverlayDirection.DOWN_LEFT)
                "up_right" -> Triple(-0.75f, 0.75f, ScrollOverlayDirection.UP_RIGHT)
                "up_left" -> Triple(0.75f, 0.75f, ScrollOverlayDirection.UP_LEFT)
                else -> Triple(0f, -1f, ScrollOverlayDirection.DOWN)
            }

            // Keep horizontal start/end inside [0.14w .. 0.86w] so Android edge-back gesture never triggers
            val halfSpanX = (w * 0.36f * (frac / 0.55f)).coerceAtMost(w * 0.36f)
            val maxSpanRatioY = if (frac >= 0.70f) 0.36f else 0.32f
            val halfSpanY = (h * 0.28f * (frac / 0.55f)).coerceAtMost(h * maxSpanRatioY)

            val startX = (cx - dxNorm * halfSpanX).coerceIn(w * 0.14f, w * 0.86f)
            val endX = (cx + dxNorm * halfSpanX).coerceIn(w * 0.14f, w * 0.86f)
            val startY = (cy - dyNorm * halfSpanY).coerceIn(h * 0.18f, h * 0.84f)
            val endY = (cy + dyNorm * halfSpanY).coerceAtMost(h * 0.84f).coerceAtLeast(h * 0.18f)

            runCatching { overlayManager?.showScrollChevron(overlayDir) }

            val path = Path().apply {
                moveTo(startX, startY)
                lineTo(endX, endY)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(140L, 1200L))
            safeDispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), "free_roam_$dir")
        }
    }

    /**
     * Scrolls strictly inside a targeted container node (#index), label-enclosed scrollable,
     * wheel/picker (e.g., hour/minute/am/pm), or screen region (left/right/top/bottom/center)
     * rather than swiping the whole screen indiscriminately.
     */
    fun scrollRegionOrContainer(
        targetSpec: String,
        direction: String,
        distanceFraction: Float = 0.36f
    ): ScreenActionResult {
        return runSafeAction("scrollRegionOrContainer") {
            val dm = resources.displayMetrics
            val screenW = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val screenH = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val spec = targetSpec.trim()
            val specLower = spec.lowercase(Locale.US)
            val dir = direction.lowercase(Locale.US).trim().replace('-', '_').replace(' ', '_')

            // 1. Refresh rich map if needed when addressing #index
            if (lastIndexedNodes.isEmpty()) {
                readRichScreenMap(maxNodes = 96)
            }

            var chosenRect: Rect? = null
            var chosenLabel = spec.ifBlank { "region" }
            var enclosingScrollNode: AccessibilityNodeInfo? = null

            // Match explicit #index (preferring scrollable node if node itself is scrollable, or its enclosing container)
            val idxNum = spec.removePrefix("#").toIntOrNull()
            if (idxNum != null) {
                val indexed = lastIndexedNodes.firstOrNull { it.index == idxNum }
                if (indexed != null) {
                    val container = if (!indexed.isScrollable && indexed.containerId > 0) {
                        lastIndexedNodes.firstOrNull { it.index == indexed.containerId } ?: indexed
                    } else indexed
                    chosenRect = container.bounds
                    chosenLabel = "#${container.index} ${container.label}".trim()
                }
            }

            // Match scrollable container or node-inside-scrollable in active accessibility tree
            val root = activeAppRootWindow()
            if (chosenRect == null && root != null) {
                val scrollables = mutableListOf<Triple<AccessibilityNodeInfo, Rect, String>>()
                traverseNodes(root) { node ->
                    if (!safeIsVisible(node)) return@traverseNodes
                    val cls = safeClassName(node).lowercase(Locale.US)
                    val isPicker = cls.contains("picker") || cls.contains("wheel")
                    if (safeIsScrollable(node) || isPicker) {
                        val r = safeBounds(node)
                        if (r.width() > 24 && r.height() > 24) {
                            val lbl = "${safeText(node)} ${safeContentDesc(node)} ${safeHintText(node)} ${safeResName(node).replace('_', ' ')}".trim()
                            scrollables.add(Triple(node, r, lbl))
                        }
                    }
                }

                // Region heuristics on available scrollables: "hour", "minute", "left", "right", "top", "bottom"
                val regionMatch = when {
                    specLower.contains("hour") -> scrollables.filter {
                        it.third.lowercase(Locale.US).contains("hour") || it.second.centerX() < screenW * 0.45f
                    }.minByOrNull { it.second.centerX() }
                    specLower.contains("minute") || specLower.contains("min") -> scrollables.filter {
                        it.third.lowercase(Locale.US).contains("minute") || it.second.centerX().toFloat() in (screenW * 0.30f)..(screenW * 0.78f)
                    }.minByOrNull { kotlin.math.abs(it.second.centerX() - screenW * 0.55f) }
                    specLower == "am" || specLower == "pm" || specLower.contains("ampm") -> scrollables.filter {
                        it.third.lowercase(Locale.US).let { l -> l.contains("am") || l.contains("pm") || l.contains("period") } ||
                            it.second.centerX() > screenW * 0.60f
                    }.maxByOrNull { it.second.centerX() }
                    specLower.contains("left") -> scrollables.minByOrNull { it.second.centerX() }
                    specLower.contains("right") -> scrollables.maxByOrNull { it.second.centerX() }
                    specLower.contains("top") || specLower.contains("upper") || specLower.contains("carousel") || specLower.contains("tab") ->
                        scrollables.minByOrNull { it.second.centerY() }
                    specLower.contains("bottom") || specLower.contains("lower") ->
                        scrollables.maxByOrNull { it.second.centerY() }
                    specLower.isNotBlank() && specLower !in setOf("center", "middle", "picker", "wheel") -> {
                        scrollables.minByOrNull { (_, _, lbl) ->
                            ScreenNodeMatcher.scoreTextMatch(lbl, spec, allowFuzzyEditDistance = false)
                        }?.takeIf { (_, _, lbl) ->
                            ScreenNodeMatcher.scoreTextMatch(lbl, spec, allowFuzzyEditDistance = false) != Int.MAX_VALUE
                        }
                    }
                    else -> null
                }

                if (regionMatch != null) {
                    enclosingScrollNode = regionMatch.first
                    chosenRect = regionMatch.second
                    chosenLabel = regionMatch.third.ifBlank { spec }
                } else if (specLower.isNotBlank()) {
                    // Find a node matching label and climb up to its scrollable parent
                    val matched = findBestMatchingNode(spec, includeKeyboard = false)
                    if (matched != null) {
                        var cur: AccessibilityNodeInfo? = matched.first
                        var depth = 0
                        while (cur != null && depth < 8) {
                            val c = cur
                            if (safeIsScrollable(c)) {
                                val r = safeBounds(c)
                                if (r.width() > 24 && r.height() > 24) {
                                    enclosingScrollNode = c
                                    chosenRect = r
                                    chosenLabel = matched.second
                                    break
                                }
                            }
                            cur = safeParent(c)
                            depth++
                        }
                    }
                }
            }

            // Geometric screen fallback slice if no explicit scrollable container reported bounds
            val targetRect = chosenRect ?: when {
                specLower.contains("hour") || specLower.contains("left") ->
                    Rect((screenW * 0.14f).toInt(), (screenH * 0.25f).toInt(), (screenW * 0.44f).toInt(), (screenH * 0.78f).toInt())
                specLower.contains("minute") ->
                    Rect((screenW * 0.40f).toInt(), (screenH * 0.25f).toInt(), (screenW * 0.66f).toInt(), (screenH * 0.78f).toInt())
                specLower.contains("right") ->
                    Rect((screenW * 0.56f).toInt(), (screenH * 0.25f).toInt(), (screenW * 0.86f).toInt(), (screenH * 0.78f).toInt())
                specLower.contains("top") || specLower.contains("upper") ->
                    Rect((screenW * 0.14f).toInt(), (screenH * 0.14f).toInt(), (screenW * 0.86f).toInt(), (screenH * 0.44f).toInt())
                specLower.contains("bottom") || specLower.contains("lower") ->
                    Rect((screenW * 0.14f).toInt(), (screenH * 0.56f).toInt(), (screenW * 0.86f).toInt(), (screenH * 0.86f).toInt())
                else ->
                    Rect((screenW * 0.16f).toInt(), (screenH * 0.24f).toInt(), (screenW * 0.84f).toInt(), (screenH * 0.78f).toInt())
            }

            // Try semantic container scroll first only when container orientation matches requested axis
            val containerNode = enclosingScrollNode
            if (containerNode != null && (dir == "up" || dir == "down")) {
                val b = safeBounds(containerNode)
                val cls = safeClassName(containerNode).lowercase(Locale.US)
                val isHoriz = ScrollOrientationClassifier.isLikelyHorizontalScrollable(
                    cls, b.left, b.top, b.right, b.bottom, dm.heightPixels
                )
                if (!isHoriz) {
                    val action = if (dir == "down") {
                        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    } else {
                        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    }
                    if (safePerformAction(containerNode, action)) {
                        runCatching {
                            overlayManager?.showHighlightBoxes(listOf(HighlightTarget(targetRect, label = "Scroll $dir")), 900L)
                        }
                        return@runSafeAction ScreenActionResult(true, "Scrolled $chosenLabel $dir, Sir.", targetRect)
                    }
                }
            }

            // Clamp swipe strictly inside targetRect and away from Android system edge-back zones
            val safeLeft = targetRect.left.toFloat().coerceIn(screenW * 0.10f, screenW * 0.88f)
            val safeRight = targetRect.right.toFloat().coerceIn(safeLeft + 24f, screenW * 0.90f)
            val safeTop = targetRect.top.toFloat().coerceIn(screenH * 0.10f, screenH * 0.88f)
            val safeBottom = targetRect.bottom.toFloat().coerceIn(safeTop + 24f, screenH * 0.90f)

            val cx = (safeLeft + safeRight) / 2f
            val cy = (safeTop + safeBottom) / 2f
            val rw = (safeRight - safeLeft).coerceAtLeast(32f)
            val rh = (safeBottom - safeTop).coerceAtLeast(32f)
            val frac = distanceFraction.coerceIn(0.20f, 0.75f)
            val halfSpanX = (rw * 0.38f * (frac / 0.36f)).coerceAtMost(rw * 0.40f)
            val halfSpanY = (rh * 0.34f * (frac / 0.36f)).coerceAtMost(rh * 0.38f)

            val (dxNorm, dyNorm, overlayDir) = when (dir) {
                "down" -> Triple(0f, -1f, ScrollOverlayDirection.DOWN)
                "up" -> Triple(0f, 1f, ScrollOverlayDirection.UP)
                "right" -> Triple(-1f, 0f, ScrollOverlayDirection.RIGHT)
                "left" -> Triple(1f, 0f, ScrollOverlayDirection.LEFT)
                else -> Triple(0f, -1f, ScrollOverlayDirection.DOWN)
            }

            val startX = (cx - dxNorm * halfSpanX).coerceIn(safeLeft + 4f, safeRight - 4f)
            val endX = (cx + dxNorm * halfSpanX).coerceIn(safeLeft + 4f, safeRight - 4f)
            val startY = (cy - dyNorm * halfSpanY).coerceIn(safeTop + 4f, safeBottom - 4f)
            val endY = (cy + dyNorm * halfSpanY).coerceIn(safeTop + 4f, safeBottom - 4f)

            runCatching {
                overlayManager?.showHighlightBoxes(listOf(HighlightTarget(targetRect, label = chosenLabel)), 900L)
                overlayManager?.showScrollChevron(overlayDir)
            }

            val path = Path().apply {
                moveTo(startX, startY)
                lineTo(endX, endY)
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 260L)
            val ok = safeDispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), "scroll_region_$dir")
            ScreenActionResult(
                ok,
                if (ok) "Scrolled $chosenLabel $dir, Sir." else "Could not scroll $chosenLabel $dir on this screen, Sir.",
                targetRect
            )
        }
    }

    /**
     * Calibrated multi-touch pinch-to-zoom (2 simultaneous fingers moving apart or together).
     * Supports fine increments (e.g. 0.3f / 30%, 0.5f / 50%) up to multi-stroke large magnification (2.0f / 200%).
     */
    fun performPinchZoom(zoomIn: Boolean, intensity: Float = 1.0f): ScreenActionResult {
        return runSafeAction("performPinchZoom") {
            val calibrated = intensity.coerceIn(0.25f, 2.5f)
            val strokes = if (calibrated > 1.35f) 2 else 1
            val perStrokeIntensity = if (strokes == 2) {
                (calibrated / 2f).coerceIn(0.65f, 1.25f)
            } else {
                calibrated.coerceIn(0.25f, 1.35f)
            }

            fun buildPinchGesture(): GestureDescription {
                val dm = resources.displayMetrics
                val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
                val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
                val cx = w * 0.50f
                val cy = h * 0.50f
                val nearX = w * 0.08f
                val nearY = h * 0.06f
                val spanX = (w * 0.24f * perStrokeIntensity).coerceIn(w * 0.05f, w * 0.34f)
                val spanY = (h * 0.16f * perStrokeIntensity).coerceIn(h * 0.035f, h * 0.24f)
                val farX = (nearX + spanX).coerceAtMost(w * 0.40f)
                val farY = (nearY + spanY).coerceAtMost(h * 0.30f)

                val f1StartX = if (zoomIn) cx - nearX else cx - farX
                val f1StartY = if (zoomIn) cy - nearY else cy - farY
                val f1EndX = if (zoomIn) cx - farX else cx - nearX
                val f1EndY = if (zoomIn) cy - farY else cy - nearY

                val f2StartX = if (zoomIn) cx + nearX else cx + farX
                val f2StartY = if (zoomIn) cy + nearY else cy + farY
                val f2EndX = if (zoomIn) cx + farX else cx + nearX
                val f2EndY = if (zoomIn) cy + farY else cy + nearY

                val pctDisplay = (calibrated * 100f).toInt()
                runCatching {
                    overlayManager?.showMultiTouchRipples(
                        listOf(f1StartX to f1StartY, f2StartX to f2StartY),
                        if (zoomIn) "Zoom In (~$pctDisplay%)" else "Zoom Out (~$pctDisplay%)"
                    )
                }

                val durationMs = (250L + (perStrokeIntensity * 110L).toLong()).coerceIn(220L, 460L)
                val p1 = Path().apply {
                    moveTo(f1StartX, f1StartY)
                    lineTo(f1EndX, f1EndY)
                }
                val p2 = Path().apply {
                    moveTo(f2StartX, f2StartY)
                    lineTo(f2EndX, f2EndY)
                }
                return GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(p1, 0L, durationMs))
                    .addStroke(GestureDescription.StrokeDescription(p2, 0L, durationMs))
                    .build()
            }

            val pctLabel = (calibrated * 100f).toInt()
            val actionName = if (zoomIn) "pinch_zoom_in" else "pinch_zoom_out"
            val appCtx = applicationContext ?: this
            val firstGesture = buildPinchGesture()
            val ok = if (strokes == 2) {
                runCatching {
                    dispatchGesture(
                        firstGesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                AccessibilityDiagnostics.onGestureResult(appCtx, actionName, accepted = true, completed = true)
                                serviceScope.launch {
                                    delay(90L)
                                    if (instance === this@JarvisAccessibilityService && _isConnected.value) {
                                        safeDispatchGesture(buildPinchGesture(), "${actionName}_step2")
                                    }
                                }
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                AccessibilityDiagnostics.onGestureResult(
                                    appCtx,
                                    actionName,
                                    accepted = true,
                                    completed = false,
                                    reason = "cancelled by system"
                                )
                            }
                        },
                        null
                    )
                }.getOrDefault(false)
            } else {
                safeDispatchGesture(firstGesture, actionName)
            }

            ScreenActionResult(
                ok,
                if (ok) {
                    val dirWord = if (zoomIn) "in" else "out"
                    if (pctLabel != 100) {
                        "Zoomed $dirWord about $pctLabel%, Sir."
                    } else {
                        "Zoomed $dirWord with multi-touch ${if (zoomIn) "spread" else "pinch"}, Sir."
                    }
                } else {
                    "Android could not dispatch the multi-touch zoom gesture here, Sir."
                }
            )
        }
    }

    /**
     * Two-finger parallel scroll in any vertical or horizontal direction.
     */
    fun performTwoFingerScroll(direction: String, distanceFraction: Float = 0.50f): ScreenActionResult {
        return runSafeAction("performTwoFingerScroll") {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val maxW = (w - 1f).coerceAtLeast(2f)
            val maxH = (h - 1f).coerceAtLeast(2f)
            val cx = w * 0.50f
            val cy = h * 0.50f
            val sep = (minOf(w, h) * 0.08f).coerceIn(36f, 72f)
            val dir = direction.lowercase(Locale.US).trim()
            val (dx, dy) = when (dir) {
                "up" -> 0f to h * 0.26f * distanceFraction.coerceIn(0.3f, 1.2f)
                "left" -> w * 0.30f * distanceFraction.coerceIn(0.3f, 1.2f) to 0f
                "right" -> -w * 0.30f * distanceFraction.coerceIn(0.3f, 1.2f) to 0f
                else -> 0f to -h * 0.26f * distanceFraction.coerceIn(0.3f, 1.2f)
            }
            val horizontal = dir == "left" || dir == "right"
            val p1Start = (if (horizontal) (cx - dx) else (cx - sep)).coerceIn(1f, maxW) to
                (if (horizontal) (cy - sep) else (cy - dy)).coerceIn(1f, maxH)
            val p1End = (if (horizontal) (cx + dx) else (cx - sep)).coerceIn(1f, maxW) to
                (if (horizontal) (cy - sep) else (cy + dy)).coerceIn(1f, maxH)
            val p2Start = (if (horizontal) (cx - dx) else (cx + sep)).coerceIn(1f, maxW) to
                (if (horizontal) (cy + sep) else (cy - dy)).coerceIn(1f, maxH)
            val p2End = (if (horizontal) (cx + dx) else (cx + sep)).coerceIn(1f, maxW) to
                (if (horizontal) (cy + sep) else (cy + dy)).coerceIn(1f, maxH)

            runCatching {
                overlayManager?.showMultiTouchRipples(
                    listOf(p1Start, p2Start),
                    "2-Finger Scroll ${dir.replaceFirstChar { it.uppercase() }}"
                )
            }

            val path1 = Path().apply { moveTo(p1Start.first, p1Start.second); lineTo(p1End.first, p1End.second) }
            val path2 = Path().apply { moveTo(p2Start.first, p2Start.second); lineTo(p2End.first, p2End.second) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path1, 0L, 340L))
                .addStroke(GestureDescription.StrokeDescription(path2, 0L, 340L))
                .build()
            val ok = safeDispatchGesture(gesture, "two_finger_scroll_$dir")
            ScreenActionResult(
                ok,
                if (ok) "Executed two-finger $dir scroll, Sir." else "Could not perform two-finger $dir scroll, Sir."
            )
        }
    }

    /**
     * Precise coordinate tap by screen percentages (0-100%), with optional multi-tap or hold duration.
     */
    fun tapAtPercent(
        xPercent: Float,
        yPercent: Float,
        tapCount: Int = 1,
        holdMs: Long = 55L
    ): ScreenActionResult {
        return runSafeAction("tapAtPercent") {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val px = (w * (xPercent.coerceIn(1f, 99f) / 100f)).coerceIn(2f, w - 2f)
            val py = (h * (yPercent.coerceIn(1f, 99f) / 100f)).coerceIn(2f, h - 2f)
            val taps = tapCount.coerceIn(1, 5)
            val hold = holdMs.coerceIn(40L, 5_000L)
            val xLabel = xPercent.toInt().coerceIn(0, 100)
            val yLabel = yPercent.toInt().coerceIn(0, 100)
            runCatching {
                overlayManager?.showTapRipple(px, py, "Tap ($xLabel%, $yLabel%)")
            }
            val builder = GestureDescription.Builder()
            var startMs = 0L
            repeat(taps) { i ->
                val p = Path().apply { moveTo(px + i * 1f, py + i * 1f) }
                builder.addStroke(GestureDescription.StrokeDescription(p, startMs, hold))
                startMs += hold + 85L
            }
            val ok = safeDispatchGesture(builder.build(), "tap_at_${xLabel}_${yLabel}")
            ScreenActionResult(
                ok,
                if (ok) {
                    val desc = when {
                        hold >= 450L -> "Pressed and held at $xLabel%, $yLabel%"
                        taps > 1 -> "Tapped ${taps}x at $xLabel%, $yLabel%"
                        else -> "Tapped screen at $xLabel%, $yLabel%"
                    }
                    "$desc, Rocky."
                } else {
                    "Could not tap screen at $xLabel%, $yLabel%, Rocky."
                }
            )
        }
    }

    /**
     * Precise coordinate swipe between start (x1%, y1%) and end (x2%, y2%) screen percentages.
     */
    fun swipePercent(
        startXPercent: Float,
        startYPercent: Float,
        endXPercent: Float,
        endYPercent: Float,
        durationMs: Long = 280L
    ): ScreenActionResult {
        return runSafeAction("swipePercent") {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val sx = (w * (startXPercent.coerceIn(1f, 99f) / 100f)).coerceIn(2f, w - 2f)
            val sy = (h * (startYPercent.coerceIn(1f, 99f) / 100f)).coerceIn(2f, h - 2f)
            val ex = (w * (endXPercent.coerceIn(1f, 99f) / 100f)).coerceIn(2f, w - 2f)
            val ey = (h * (endYPercent.coerceIn(1f, 99f) / 100f)).coerceIn(2f, h - 2f)
            val dur = durationMs.coerceIn(80L, 2_500L)
            runCatching {
                overlayManager?.showMultiTouchRipples(listOf(sx to sy, ex to ey), "Swipe")
            }
            val path = Path().apply {
                moveTo(sx, sy)
                lineTo(ex, ey)
            }
            val ok = safeDispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, dur)).build(),
                "swipe_percent"
            )
            ScreenActionResult(
                ok,
                if (ok) "Swiped from (${startXPercent.toInt()}%, ${startYPercent.toInt()}%) to (${endXPercent.toInt()}%, ${endYPercent.toInt()}%), Rocky."
                else "Could not perform coordinate swipe here, Rocky."
            )
        }
    }

    /**
     * Curved Bezier arc swipe ("left", "right", "up", "down") either full-screen or inside a target region.
     */
    fun performArcSwipe(directionOrCurve: String, regionSpec: String = ""): ScreenActionResult {
        return runSafeAction("performArcSwipe") {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val regionRect = if (regionSpec.isNotBlank()) resolveAnyTargetRect(regionSpec)?.first else null
            val box = regionRect ?: Rect((w * 0.14f).toInt(), (h * 0.20f).toInt(), (w * 0.86f).toInt(), (h * 0.80f).toInt())
            val cx = box.centerX().toFloat().coerceIn(24f, w - 24f)
            val cy = box.centerY().toFloat().coerceIn(24f, h - 24f)
            val rx = (box.width() * 0.38f).coerceAtLeast(60f)
            val ry = (box.height() * 0.34f).coerceAtLeast(60f)
            val dir = directionOrCurve.lowercase(Locale.US).trim()
            val path = Path()
            when (dir) {
                "left" -> {
                    path.moveTo((cx + rx).coerceIn(4f, w - 4f), (cy + ry * 0.25f).coerceIn(4f, h - 4f))
                    path.quadTo(cx, (cy - ry * 0.65f).coerceIn(4f, h - 4f), (cx - rx).coerceIn(4f, w - 4f), (cy + ry * 0.25f).coerceIn(4f, h - 4f))
                }
                "right" -> {
                    path.moveTo((cx - rx).coerceIn(4f, w - 4f), (cy + ry * 0.25f).coerceIn(4f, h - 4f))
                    path.quadTo(cx, (cy - ry * 0.65f).coerceIn(4f, h - 4f), (cx + rx).coerceIn(4f, w - 4f), (cy + ry * 0.25f).coerceIn(4f, h - 4f))
                }
                "up" -> {
                    path.moveTo((cx - rx * 0.25f).coerceIn(4f, w - 4f), (cy + ry).coerceIn(4f, h - 4f))
                    path.quadTo((cx + rx * 0.55f).coerceIn(4f, w - 4f), cy, (cx - rx * 0.25f).coerceIn(4f, w - 4f), (cy - ry).coerceIn(4f, h - 4f))
                }
                else -> {
                    path.moveTo((cx - rx * 0.25f).coerceIn(4f, w - 4f), (cy - ry).coerceIn(4f, h - 4f))
                    path.quadTo((cx + rx * 0.55f).coerceIn(4f, w - 4f), cy, (cx - rx * 0.25f).coerceIn(4f, w - 4f), (cy + ry).coerceIn(4f, h - 4f))
                }
            }
            runCatching { overlayManager?.showTapRipple(cx, cy, "Arc Swipe $dir") }
            val ok = safeDispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 380L)).build(),
                "arc_swipe_$dir"
            )
            ScreenActionResult(
                ok,
                if (ok) "Performed $dir arc swipe${if (regionSpec.isNotBlank()) " in $regionSpec" else ""}, Rocky." else "Arc swipe failed here, Rocky."
            )
        }
    }

    /**
     * Long press on any target, #index, or screen region with customizable hold duration (up to 5s).
     */
    fun performLongPressCustom(targetSpec: String, durationMs: Long = 800L): ScreenActionResult {
        return runSafeAction("performLongPressCustom") {
            val clean = targetSpec.trim()
            val dm = resources.displayMetrics
            val defaultRect = Rect(
                (dm.widthPixels * 0.45f).toInt(),
                (dm.heightPixels * 0.45f).toInt(),
                (dm.widthPixels * 0.55f).toInt(),
                (dm.heightPixels * 0.55f).toInt()
            )
            val resolved = if (clean.isBlank() || clean.equals("screen", ignoreCase = true) || clean.equals("center", ignoreCase = true)) {
                defaultRect to "screen center"
            } else {
                resolveAnyTargetRect(clean)
                    ?: return@runSafeAction ScreenActionResult(false, "I couldn't find \"$clean\" to press and hold, Rocky.")
            }
            val (rect, label) = resolved
            val cx = rect.centerX().toFloat().coerceAtLeast(1f)
            val cy = rect.centerY().toFloat().coerceAtLeast(1f)
            val hold = durationMs.coerceIn(450L, 5_000L)
            runCatching { overlayManager?.showTapRipple(cx, cy, "Hold ${hold / 1000f}s") }
            val p = Path().apply { moveTo(cx, cy) }
            val ok = safeDispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0L, hold)).build(),
                "long_press_custom"
            )
            ScreenActionResult(
                ok,
                if (ok) "Held $label for ${"%.1f".format(Locale.US, hold / 1000f)} seconds, Rocky." else "Could not hold $label here, Rocky.",
                rect
            )
        }
    }

    /**
     * Google Maps / Photo style single-finger zoom: quick double-tap & hold followed by smooth vertical slide.
     */
    suspend fun performOneFingerZoom(zoomIn: Boolean, intensity: Float = 1.0f): ScreenActionResult {
        return try {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val cx = w * 0.50f
            val cy = h * 0.50f
            val spanY = (h * 0.20f * intensity.coerceIn(0.4f, 1.8f)).coerceIn(h * 0.08f, h * 0.36f)
            val endY = if (zoomIn) (cy + spanY).coerceAtMost(h * 0.88f) else (cy - spanY).coerceAtLeast(h * 0.14f)

            runCatching { overlayManager?.showTapRipple(cx, cy, if (zoomIn) "1-Finger Zoom In" else "1-Finger Zoom Out") }

            val tap1 = Path().apply { moveTo(cx, cy) }
            dispatchGestureSuspend(GestureDescription.StrokeDescription(tap1, 0L, 45L), "one_finger_zoom_tap1")
            delay(55L)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val holdPath = Path().apply { moveTo(cx, cy) }
                val holdStroke = GestureDescription.StrokeDescription(holdPath, 0L, 110L, true)
                val heldOk = dispatchGestureSuspend(holdStroke, "one_finger_zoom_hold")
                if (!heldOk) return ScreenActionResult(false, "One-finger zoom was interrupted, Rocky.")
                val slidePath = Path().apply { moveTo(cx, cy); lineTo(cx, endY) }
                val continueStroke = holdStroke.continueStroke(slidePath, 0L, 340L, false)
                val slideOk = dispatchGestureSuspend(continueStroke, "one_finger_zoom_slide")
                ScreenActionResult(
                    slideOk,
                    if (slideOk) "One-finger zoomed ${if (zoomIn) "in" else "out"}, Rocky." else "One-finger zoom did not complete, Rocky."
                )
            } else {
                val slidePath = Path().apply { moveTo(cx, cy); lineTo(cx, endY) }
                val ok = dispatchGestureSuspend(
                    GestureDescription.StrokeDescription(slidePath, 0L, 380L),
                    "one_finger_zoom_fallback"
                )
                ScreenActionResult(
                    ok,
                    if (ok) "One-finger zoomed ${if (zoomIn) "in" else "out"}, Rocky." else "One-finger zoom failed, Rocky."
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("performOneFingerZoom", t, applicationContext ?: this)
            ScreenActionResult(false, "One-finger zoom failed cleanly, Rocky.")
        }
    }

    /**
     * Multi-finger simultaneous tap (2 to 5 fingers) around screen center.
     */
    fun performMultiFingerTap(fingerCount: Int = 2): ScreenActionResult {
        return runSafeAction("performMultiFingerTap") {
            val count = fingerCount.coerceIn(2, 5)
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val points = computeMultiFingerContactPoints(w, h, count)

            runCatching { overlayManager?.showMultiTouchRipples(points, "$count-Finger Tap") }

            val builder = GestureDescription.Builder()
            points.forEach { (px, py) ->
                val p = Path().apply { moveTo(px, py) }
                builder.addStroke(GestureDescription.StrokeDescription(p, 0L, 65L))
            }
            val ok = safeDispatchGesture(builder.build(), "multi_finger_tap_$count")
            ScreenActionResult(
                ok,
                if (ok) "Performed $count-finger multi-touch tap, Rocky." else "$count-finger tap failed on this screen, Rocky."
            )
        }
    }

    /**
     * Multi-finger simultaneous double-tap (2 to 5 fingers).
     */
    fun performMultiFingerDoubleTap(fingerCount: Int = 2): ScreenActionResult {
        return runSafeAction("performMultiFingerDoubleTap") {
            val count = fingerCount.coerceIn(2, 5)
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val points = computeMultiFingerContactPoints(w, h, count)

            runCatching { overlayManager?.showMultiTouchRipples(points, "$count-Finger Double Tap") }

            val builder = GestureDescription.Builder()
            points.forEach { (px, py) ->
                val p1 = Path().apply { moveTo(px, py) }
                val p2 = Path().apply { moveTo(px + 1.5f, py + 1.5f) }
                builder.addStroke(GestureDescription.StrokeDescription(p1, 0L, 50L))
                builder.addStroke(GestureDescription.StrokeDescription(p2, 130L, 50L))
            }
            val ok = safeDispatchGesture(builder.build(), "multi_finger_double_tap_$count")
            ScreenActionResult(
                ok,
                if (ok) "Double-tapped with $count fingers simultaneously, Rocky." else "$count-finger double-tap failed, Rocky."
            )
        }
    }

    /**
     * Multi-finger simultaneous press-and-hold (2 to 5 fingers).
     */
    fun performMultiFingerLongPress(fingerCount: Int = 2, durationMs: Long = 700L): ScreenActionResult {
        return runSafeAction("performMultiFingerLongPress") {
            val count = fingerCount.coerceIn(2, 5)
            val hold = durationMs.coerceIn(450L, 4_000L)
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val points = computeMultiFingerContactPoints(w, h, count)

            runCatching { overlayManager?.showMultiTouchRipples(points, "$count-Finger Hold") }

            val builder = GestureDescription.Builder()
            points.forEach { (px, py) ->
                val p = Path().apply { moveTo(px, py) }
                builder.addStroke(GestureDescription.StrokeDescription(p, 0L, hold))
            }
            val ok = safeDispatchGesture(builder.build(), "multi_finger_long_press_$count")
            ScreenActionResult(
                ok,
                if (ok) "Pressed and held with $count fingers, Rocky." else "$count-finger long-press failed, Rocky."
            )
        }
    }

    /**
     * Simultaneous chord tap across up to 5 distinct targets (labels, #indices, or x%,y% coordinates).
     */
    fun performMultiPointChordTap(targets: List<String>): ScreenActionResult {
        return runSafeAction("performMultiPointChordTap") {
            val cleanTargets = targets.map { it.trim() }.filter { it.isNotBlank() }.take(5)
            if (cleanTargets.size < 2) {
                return@runSafeAction ScreenActionResult(false, "Need at least 2 distinct points for a multi-point chord tap, Rocky.")
            }
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val points = mutableListOf<Pair<Float, Float>>()
            val resolvedNames = mutableListOf<String>()
            val pctRegex = Regex("^(\\d{1,3}(?:\\.\\d+)?)%?\\s*[,x ]\\s*(\\d{1,3}(?:\\.\\d+)?)%?$")
            for (spec in cleanTargets) {
                val pctMatch = pctRegex.find(spec)
                if (pctMatch != null) {
                    val x = (w * (pctMatch.groupValues[1].toFloat().coerceIn(1f, 99f) / 100f)).coerceIn(2f, w - 2f)
                    val y = (h * (pctMatch.groupValues[2].toFloat().coerceIn(1f, 99f) / 100f)).coerceIn(2f, h - 2f)
                    points.add(x to y)
                    resolvedNames.add(spec)
                } else {
                    val found = resolveAnyTargetRect(spec)
                        ?: return@runSafeAction ScreenActionResult(false, "I couldn't locate \"$spec\" on screen for multi-point tap, Rocky.")
                    points.add(found.first.centerX().toFloat().coerceIn(2f, w - 2f) to found.first.centerY().toFloat().coerceIn(2f, h - 2f))
                    resolvedNames.add(found.second)
                }
            }
            runCatching { overlayManager?.showMultiTouchRipples(points, "${points.size}-Point Chord Tap") }
            val builder = GestureDescription.Builder()
            points.forEach { (px, py) ->
                builder.addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(px, py) }, 0L, 80L))
            }
            val ok = safeDispatchGesture(builder.build(), "multi_point_chord_tap")
            ScreenActionResult(
                ok,
                if (ok) "Tapped ${resolvedNames.joinToString(" + ")} simultaneously, Rocky." else "Multi-point tap failed here, Rocky."
            )
        }
    }

    private fun computeMultiFingerContactPoints(w: Float, h: Float, count: Int): List<Pair<Float, Float>> {
        val cx = w * 0.50f
        val cy = h * 0.50f
        return if (count <= 4) {
            val spacing = (minOf(w, h) * 0.11f).coerceIn(58f, 96f)
            val totalWidth = (count - 1) * spacing
            val startX = (cx - totalWidth / 2f).coerceAtLeast(w * 0.12f)
            (0 until count).map { idx -> (startX + idx * spacing).coerceAtMost(w * 0.88f) to cy }
        } else {
            val radiusX = (w * 0.24f).coerceAtLeast(90f)
            val radiusY = (h * 0.14f).coerceAtLeast(90f)
            (0 until count).map { idx ->
                val a = -PI / 2.0 + (2.0 * PI * idx / count)
                (cx + radiusX * cos(a).toFloat()).coerceIn(w * 0.10f, w * 0.90f) to
                    (cy + radiusY * sin(a).toFloat()).coerceIn(h * 0.14f, h * 0.86f)
            }
        }
    }

    private fun resolveAnyTargetRect(spec: String): Pair<Rect, String>? {
        val clean = spec.trim()
        if (clean.isBlank()) return null

        val idxNum = Regex("^#?(\\d+)$").find(clean)?.groupValues?.get(1)?.toIntOrNull()
        if (idxNum != null) {
            if (lastIndexedNodes.isEmpty()) readRichScreenMap(maxNodes = 96)
            val indexed = lastIndexedNodes.firstOrNull { it.index == idxNum }
            if (indexed != null && indexed.bounds.width() > 4 && indexed.bounds.height() > 4) {
                return indexed.bounds to indexed.label.ifBlank { "#$idxNum" }
            }
        }

        resolveScreenPartRect(clean)?.let { return it }

        val match = findBestMatchingNode(clean, includeKeyboard = false, allowPassiveFallback = true)
        if (match != null) {
            val rect = findClickableAncestorBounds(match.first, maxDepth = 4)?.takeIf {
                it.height() < resources.displayMetrics.heightPixels * 0.45f
            } ?: safeBounds(match.first)
            if (rect.width() > 4 && rect.height() > 4) {
                return rect to match.second
            }
        }
        return null
    }

    /**
     * Triple-tap gesture on a named element, #index, or screen region (e.g., paragraph selection or Magnification).
     */
    fun tripleTapNodeOrRegion(targetSpec: String): ScreenActionResult {
        return runSafeAction("tripleTapNodeOrRegion") {
            val clean = targetSpec.trim()
            val dm = resources.displayMetrics
            val defaultRect = Rect(
                (dm.widthPixels * 0.45f).toInt(),
                (dm.heightPixels * 0.45f).toInt(),
                (dm.widthPixels * 0.55f).toInt(),
                (dm.heightPixels * 0.55f).toInt()
            )
            val resolved = if (clean.isBlank() || clean.equals("screen", ignoreCase = true)) {
                defaultRect to "screen center"
            } else {
                resolveAnyTargetRect(clean)
                    ?: return@runSafeAction ScreenActionResult(false, "I couldn't find \"$clean\" to triple-tap, Sir.")
            }
            val (rect, label) = resolved
            val cx = rect.centerX().toFloat().coerceAtLeast(1f)
            val cy = rect.centerY().toFloat().coerceAtLeast(1f)
            runCatching { overlayManager?.showTapRipple(cx, cy, "Triple-Tap $label") }
            val builder = GestureDescription.Builder()
            repeat(3) { i ->
                val p = Path().apply { moveTo(cx + i * 1.5f, cy + i * 1.5f) }
                builder.addStroke(GestureDescription.StrokeDescription(p, i * 105L, 42L))
            }
            val ok = safeDispatchGesture(builder.build(), "triple_tap")
            ScreenActionResult(
                ok,
                if (ok) "Triple-tapped $label, Sir." else "Triple-tap failed on this screen, Sir.",
                rect
            )
        }
    }

    /**
     * High-velocity ballistic flick / fling gesture (full screen or inside a partial region/container).
     */
    fun performFlingGesture(direction: String, regionSpec: String = ""): ScreenActionResult {
        return runSafeAction("performFlingGesture") {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val dir = direction.lowercase(Locale.US).trim()
            val regionRect = if (regionSpec.isNotBlank()) resolveAnyTargetRect(regionSpec)?.first else null
            val bounds = regionRect ?: Rect((w * 0.12f).toInt(), (h * 0.16f).toInt(), (w * 0.88f).toInt(), (h * 0.84f).toInt())

            val cx = bounds.centerX().toFloat().coerceIn(w * 0.14f, w * 0.86f)
            val cy = bounds.centerY().toFloat().coerceIn(h * 0.18f, h * 0.82f)
            val spanX = (bounds.width() * 0.38f).coerceIn(w * 0.18f, w * 0.36f)
            val spanY = (bounds.height() * 0.38f).coerceIn(h * 0.16f, h * 0.33f)

            val startX: Float
            val startY: Float
            val endX: Float
            val endY: Float
            val oDir: ScrollOverlayDirection
            when (dir) {
                "up" -> {
                    startX = cx
                    startY = (cy - spanY).coerceAtLeast(h * 0.16f)
                    endX = cx
                    endY = (cy + spanY).coerceAtMost(h * 0.86f)
                    oDir = ScrollOverlayDirection.UP
                }
                "left" -> {
                    startX = (cx - spanX).coerceAtLeast(w * 0.14f)
                    startY = cy
                    endX = (cx + spanX).coerceAtMost(w * 0.86f)
                    endY = cy
                    oDir = ScrollOverlayDirection.LEFT
                }
                "right" -> {
                    startX = (cx + spanX).coerceAtMost(w * 0.86f)
                    startY = cy
                    endX = (cx - spanX).coerceAtLeast(w * 0.14f)
                    endY = cy
                    oDir = ScrollOverlayDirection.RIGHT
                }
                else -> {
                    startX = cx
                    startY = (cy + spanY).coerceAtMost(h * 0.86f)
                    endX = cx
                    endY = (cy - spanY).coerceAtLeast(h * 0.16f)
                    oDir = ScrollOverlayDirection.DOWN
                }
            }

            runCatching { overlayManager?.showScrollChevron(oDir) }
            val path = Path().apply { moveTo(startX, startY); lineTo(endX, endY) }
            val ok = safeDispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 105L)).build(),
                "fling_$dir"
            )
            ScreenActionResult(
                ok,
                if (ok) "Flicked $dir quickly${if (regionSpec.isNotBlank()) " in $regionSpec" else ""}, Sir." else "Could not fling $dir here, Sir."
            )
        }
    }

    /**
     * Drag-and-drop from source label/#index/region to destination label/#index/region.
     */
    fun performDragDrop(fromSpec: String, toSpec: String): ScreenActionResult {
        return runSafeAction("performDragDrop") {
            val fromRes = resolveAnyTargetRect(fromSpec)
                ?: return@runSafeAction ScreenActionResult(false, "I couldn't find drag source \"$fromSpec\", Sir.")
            val toRes = resolveAnyTargetRect(toSpec)
                ?: return@runSafeAction ScreenActionResult(false, "I couldn't find drop destination \"$toSpec\", Sir.")

            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val fx = fromRes.first.centerX().toFloat().coerceIn(w * 0.05f, w * 0.95f)
            val fy = fromRes.first.centerY().toFloat().coerceIn(h * 0.08f, h * 0.94f)
            val tx = toRes.first.centerX().toFloat().coerceIn(w * 0.05f, w * 0.95f)
            val ty = toRes.first.centerY().toFloat().coerceIn(h * 0.08f, h * 0.94f)

            runCatching {
                overlayManager?.showMultiTouchRipples(listOf(fx to fy, tx to ty), "Drag -> Drop")
            }
            val path = Path().apply {
                moveTo(fx, fy)
                lineTo(tx, ty)
            }
            val ok = safeDispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 680L)).build(),
                "drag_drop"
            )
            ScreenActionResult(
                ok,
                if (ok) "Dragged ${fromRes.second} to ${toRes.second}, Sir." else "Could not drag ${fromRes.second} here, Sir.",
                toRes.first
            )
        }
    }

    /**
     * Pull-to-refresh gesture safely below the status bar so Android notification shade is never pulled down.
     */
    fun performPullToRefresh(): ScreenActionResult {
        return runSafeAction("performPullToRefresh") {
            val dm = resources.displayMetrics
            val cx = dm.widthPixels * 0.50f
            val startY = dm.heightPixels * 0.25f
            val endY = dm.heightPixels * 0.68f
            runCatching { overlayManager?.showScrollChevron(ScrollOverlayDirection.UP) }
            val path = Path().apply {
                moveTo(cx, startY)
                lineTo(cx, endY)
            }
            val ok = safeDispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 380L)).build(),
                "pull_to_refresh"
            )
            ScreenActionResult(
                ok,
                if (ok) "Pulled down to refresh, Sir." else "Could not pull to refresh on this screen, Sir."
            )
        }
    }

    /**
     * Slider / SeekBar scrub to exact percentage (0-100%) or relative direction (left/right/up/down).
     */
    fun performSliderScrub(targetSpec: String, percentOrDir: String): ScreenActionResult {
        return runSafeAction("performSliderScrub") {
            val root = activeAppRootWindow()
            val candidates = mutableListOf<Pair<AccessibilityNodeInfo, String>>()
            val want = targetSpec.lowercase(Locale.US).trim()
            if (root != null) {
                traverseNodes(root) { node ->
                    if (!safeIsVisible(node)) return@traverseNodes
                    val cls = safeClassName(node).lowercase(Locale.US)
                    val hasRange = runCatching { node.rangeInfo != null }.getOrDefault(false)
                    if (cls.contains("seekbar") || cls.contains("slider") || hasRange) {
                        candidates.add(node to nodeSignature(node))
                    }
                }
            }
            val chosen = when {
                want.isNotBlank() -> candidates.firstOrNull { (_, sig) -> sig.contains(want) }?.first ?: candidates.firstOrNull()?.first
                else -> candidates.firstOrNull()?.first
            } ?: return@runSafeAction ScreenActionResult(
                false,
                "I couldn't find a slider or seekbar${if (targetSpec.isNotBlank()) " for \"$targetSpec\"" else ""} on screen, Sir."
            )

            val rawArg = percentOrDir.lowercase(Locale.US).trim().removeSuffix("%").trim()
            val explicitPct = rawArg.toFloatOrNull()?.let { (it / 100f).coerceIn(0f, 1f) }
            val range = runCatching { chosen.rangeInfo }.getOrNull()
            val rect = safeBounds(chosen)

            val targetFraction = when {
                explicitPct != null -> explicitPct
                range != null && range.max > range.min -> {
                    val curFrac = ((range.current - range.min) / (range.max - range.min)).coerceIn(0f, 1f)
                    if (rawArg in setOf("up", "right", "increase", "forward", "higher")) {
                        (curFrac + 0.20f).coerceIn(0f, 1f)
                    } else {
                        (curFrac - 0.20f).coerceIn(0f, 1f)
                    }
                }
                rawArg in setOf("up", "right", "increase", "forward", "higher") -> 0.78f
                rawArg in setOf("down", "left", "decrease", "back", "lower") -> 0.22f
                else -> 0.50f
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && range != null && range.max > range.min) {
                val targetValue = range.min + (range.max - range.min) * targetFraction
                val args = Bundle().apply {
                    putFloat(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,
                        targetValue
                    )
                }
                if (safePerformAction(chosen, AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)) {
                    val pct = (targetFraction * 100f).toInt()
                    runCatching {
                        overlayManager?.showHighlightBoxes(listOf(HighlightTarget(rect, label = "$pct%")), 1400L)
                    }
                    return@runSafeAction ScreenActionResult(true, "Set slider to $pct%, Sir.", rect)
                }
            }

            if (rect.width() <= 16 || rect.height() <= 6) {
                return@runSafeAction ScreenActionResult(false, "Slider bounds were unavailable, Sir.")
            }
            val pad = (rect.width() * 0.04f).coerceAtLeast(8f)
            val usableW = (rect.width() - pad * 2).coerceAtLeast(16f)
            val startX = (rect.left + pad + usableW * 0.5f)
            val endX = (rect.left + pad + usableW * targetFraction).coerceIn(rect.left + 4f, rect.right - 4f)
            val cy = rect.centerY().toFloat()
            val pct = (targetFraction * 100f).toInt()

            runCatching { overlayManager?.showTapRipple(endX, cy, "$pct%") }
            val path = Path().apply {
                moveTo(startX, cy)
                lineTo(endX, cy)
            }
            val ok = safeDispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 280L)).build(),
                "slider_scrub"
            )
            ScreenActionResult(
                ok,
                if (ok) "Adjusted slider to ~$pct%, Sir." else "Could not move slider on this screen, Sir.",
                rect
            )
        }
    }

    /**
     * Two-finger rotational arc gesture around screen center (clockwise or counter-clockwise).
     */
    fun performTwoFingerRotate(clockwise: Boolean = true, angleDegrees: Float = 90f): ScreenActionResult {
        return runSafeAction("performTwoFingerRotate") {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val cx = w * 0.50f
            val cy = h * 0.50f
            val radius = (minOf(w, h) * 0.24f).coerceAtLeast(72f)
            val sweepRad = (angleDegrees.coerceIn(30f, 180f) * PI / 180.0) * if (clockwise) 1.0 else -1.0
            val steps = 14

            val p1 = Path()
            val p2 = Path()
            for (i in 0..steps) {
                val theta1 = -PI / 2.0 + sweepRad * (i.toDouble() / steps)
                val theta2 = theta1 + PI
                val x1 = (cx + radius * cos(theta1)).toFloat().coerceIn(w * 0.08f, w * 0.92f)
                val y1 = (cy + radius * sin(theta1)).toFloat().coerceIn(h * 0.12f, h * 0.88f)
                val x2 = (cx + radius * cos(theta2)).toFloat().coerceIn(w * 0.08f, w * 0.92f)
                val y2 = (cy + radius * sin(theta2)).toFloat().coerceIn(h * 0.12f, h * 0.88f)
                if (i == 0) {
                    p1.moveTo(x1, y1)
                    p2.moveTo(x2, y2)
                    runCatching {
                        overlayManager?.showMultiTouchRipples(
                            listOf(x1 to y1, x2 to y2),
                            if (clockwise) "Rotate CW" else "Rotate CCW"
                        )
                    }
                } else {
                    p1.lineTo(x1, y1)
                    p2.lineTo(x2, y2)
                }
            }

            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p1, 0L, 460L))
                .addStroke(GestureDescription.StrokeDescription(p2, 0L, 460L))
                .build()
            val ok = safeDispatchGesture(gesture, if (clockwise) "rotate_cw" else "rotate_ccw")
            ScreenActionResult(
                ok,
                if (ok) "Rotated two fingers ${if (clockwise) "clockwise" else "counter-clockwise"}, Sir." else "Could not perform rotation gesture, Sir."
            )
        }
    }

    /**
     * Simultaneous N-finger parallel swipe (2 to 5 fingers) in up/down/left/right directions.
     */
    fun performMultiFingerSwipe(fingerCount: Int = 3, direction: String = "down"): ScreenActionResult {
        return runSafeAction("performMultiFingerSwipe") {
            val count = fingerCount.coerceIn(2, 5)
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val cx = w * 0.50f
            val cy = h * 0.50f
            val spacing = (minOf(w, h) * 0.095f).coerceIn(52f, 82f)
            val dir = direction.lowercase(Locale.US).trim()
            val maxW = (w - 1f).coerceAtLeast(2f)
            val maxH = (h - 1f).coerceAtLeast(2f)

            val builder = GestureDescription.Builder()
            val starts = mutableListOf<Pair<Float, Float>>()
            val halfSpan = (count - 1) / 2f
            for (i in 0 until count) {
                val offset = (i - halfSpan) * spacing
                val (sx, sy, ex, ey) = when (dir) {
                    "up" -> listOf(cx + offset, cy - h * 0.18f, cx + offset, cy + h * 0.20f)
                    "left" -> listOf(cx - w * 0.24f, cy + offset, cx + w * 0.24f, cy + offset)
                    "right" -> listOf(cx + w * 0.24f, cy + offset, cx - w * 0.24f, cy + offset)
                    else -> listOf(cx + offset, cy + h * 0.20f, cx + offset, cy - h * 0.18f)
                }
                val csx = sx.coerceIn(1f, maxW)
                val csy = sy.coerceIn(1f, maxH)
                val cex = ex.coerceIn(1f, maxW)
                val cey = ey.coerceIn(1f, maxH)
                starts.add(csx to csy)
                val p = Path().apply { moveTo(csx, csy); lineTo(cex, cey) }
                builder.addStroke(GestureDescription.StrokeDescription(p, 0L, 280L))
            }
            runCatching { overlayManager?.showMultiTouchRipples(starts, "$count-Finger Swipe $dir") }
            val ok = safeDispatchGesture(builder.build(), "${count}_finger_swipe_$dir")
            ScreenActionResult(
                ok,
                if (ok) "Performed $count-finger $dir swipe, Rocky." else "$count-finger swipe failed here, Rocky."
            )
        }
    }

    /**
     * Three-finger simultaneous parallel swipe gesture.
     */
    fun performThreeFingerSwipe(direction: String): ScreenActionResult =
        performMultiFingerSwipe(fingerCount = 3, direction = direction)

    /**
     * Simultaneous N-finger radial spread or pinch gesture (2 to 5 fingers).
     */
    fun performMultiFingerPinch(
        fingerCount: Int = 4,
        spread: Boolean = false,
        intensity: Float = 1.0f
    ): ScreenActionResult {
        return runSafeAction("performMultiFingerPinch") {
            val count = fingerCount.coerceIn(2, 5)
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val cx = w * 0.50f
            val cy = h * 0.50f
            val cal = intensity.coerceIn(0.4f, 1.8f)
            val nearR = minOf(w, h) * 0.08f
            val farR = (minOf(w, h) * 0.30f * cal).coerceIn(minOf(w, h) * 0.16f, minOf(w, h) * 0.42f)

            val builder = GestureDescription.Builder()
            val starts = mutableListOf<Pair<Float, Float>>()
            for (i in 0 until count) {
                val angle = (2.0 * PI * i / count) + (PI / 4.0)
                val dx = cos(angle).toFloat()
                val dy = sin(angle).toFloat()
                val sx = (cx + dx * (if (spread) nearR else farR)).coerceIn(w * 0.06f, w * 0.94f)
                val sy = (cy + dy * (if (spread) nearR else farR) * 1.15f).coerceIn(h * 0.10f, h * 0.90f)
                val ex = (cx + dx * (if (spread) farR else nearR)).coerceIn(w * 0.06f, w * 0.94f)
                val ey = (cy + dy * (if (spread) farR else nearR) * 1.15f).coerceIn(h * 0.10f, h * 0.90f)
                starts.add(sx to sy)
                val p = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
                builder.addStroke(GestureDescription.StrokeDescription(p, 0L, 320L))
            }
            val label = "$count-Finger ${if (spread) "Spread" else "Pinch"}"
            runCatching { overlayManager?.showMultiTouchRipples(starts, label) }
            val ok = safeDispatchGesture(builder.build(), "${count}_finger_${if (spread) "spread" else "pinch"}")
            ScreenActionResult(
                ok,
                if (ok) "Performed $count-finger ${if (spread) "spread" else "pinch"}, Rocky." else "$count-finger gesture failed here, Rocky."
            )
        }
    }

    /**
     * Four-finger simultaneous spread or pinch gesture (overview / desktop / multi-window trigger).
     */
    fun performFourFingerPinch(spread: Boolean): ScreenActionResult =
        performMultiFingerPinch(fingerCount = 4, spread = spread, intensity = 1.0f)

    /**
     * Edge swipe gesture starting from any screen border or corner
     * (left, right, top_left, top_right, top, bottom, bottom_left, bottom_right).
     */
    fun performEdgeSwipe(edge: String): ScreenActionResult {
        return runSafeAction("performEdgeSwipe") {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val norm = edge.lowercase(Locale.US).trim().replace('-', '_').replace(' ', '_')
            val (sx, sy, ex, ey) = when (norm) {
                "right" -> listOf(w * 0.97f, h * 0.50f, w * 0.52f, h * 0.50f)
                "top_left", "top_left_corner" -> listOf(w * 0.22f, h * 0.02f, w * 0.22f, h * 0.36f)
                "top_right", "top_right_corner", "top" -> listOf(w * 0.78f, h * 0.02f, w * 0.78f, h * 0.36f)
                "bottom_left", "bottom_left_corner" -> listOf(w * 0.06f, h * 0.97f, w * 0.42f, h * 0.62f)
                "bottom_right", "bottom_right_corner" -> listOf(w * 0.94f, h * 0.97f, w * 0.58f, h * 0.62f)
                "bottom" -> listOf(w * 0.50f, h * 0.96f, w * 0.50f, h * 0.60f)
                else -> listOf(w * 0.03f, h * 0.50f, w * 0.48f, h * 0.50f)
            }
            runCatching { overlayManager?.showTapRipple(sx, sy, "Edge Swipe $norm") }
            val path = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
            val ok = safeDispatchGesture(
                GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 260L)).build(),
                "edge_swipe_$norm"
            )
            ScreenActionResult(
                ok,
                if (ok) "Swiped from the ${norm.replace('_', ' ')} edge, Rocky." else "Edge swipe failed, Rocky."
            )
        }
    }

    /**
     * Hold-and-drag sweep: presses and holds first (520ms) then continuously drags without lifting
     * (enables one-finger map zoom, continuous handle drag selection, and item reorder).
     */
    suspend fun performHoldAndDragSweep(targetSpec: String, direction: String = "down"): ScreenActionResult {
        return try {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val anchor = if (targetSpec.isNotBlank()) resolveAnyTargetRect(targetSpec)?.first else null
            val sx = (anchor?.centerX()?.toFloat() ?: w * 0.50f).coerceIn(w * 0.10f, w * 0.90f)
            val sy = (anchor?.centerY()?.toFloat() ?: h * 0.50f).coerceIn(h * 0.14f, h * 0.86f)
            val dir = direction.lowercase(Locale.US).trim()
            val (ex, ey) = when (dir) {
                "up" -> sx to (sy - h * 0.24f).coerceAtLeast(h * 0.12f)
                "left" -> (sx - w * 0.28f).coerceAtLeast(w * 0.08f) to sy
                "right" -> (sx + w * 0.28f).coerceAtMost(w * 0.92f) to sy
                else -> sx to (sy + h * 0.24f).coerceAtMost(h * 0.88f)
            }

            runCatching { overlayManager?.showTapRipple(sx, sy, "Hold & Drag $dir") }

            val holdPath = Path().apply { moveTo(sx, sy) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val holdStroke = GestureDescription.StrokeDescription(holdPath, 0L, 520L, true)
                val firstOk = dispatchGestureSuspend(holdStroke, "hold_and_drag_hold")
                if (!firstOk) {
                    return ScreenActionResult(false, "Hold-and-drag gesture was interrupted, Sir.")
                }
                val dragPath = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
                val continueStroke = holdStroke.continueStroke(dragPath, 0L, 380L, false)
                val dragOk = dispatchGestureSuspend(continueStroke, "hold_and_drag_sweep")
                ScreenActionResult(
                    dragOk,
                    if (dragOk) "Pressed, held, and dragged $dir, Sir." else "Could not finish hold-and-drag sweep, Sir.",
                    anchor
                )
            } else {
                val combined = Path().apply { moveTo(sx, sy); lineTo(ex, ey) }
                val ok = dispatchGestureSuspend(
                    GestureDescription.StrokeDescription(combined, 0L, 760L),
                    "hold_and_drag_fallback"
                )
                ScreenActionResult(
                    ok,
                    if (ok) "Held and dragged $dir, Sir." else "Could not perform hold-and-drag gesture, Sir.",
                    anchor
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("performHoldAndDragSweep", t, applicationContext ?: this)
            ScreenActionResult(false, "Hold-and-drag gesture failed cleanly, Sir.")
        }
    }

    /**
     * Curved and geometric path gestures (circle CW/CCW, arcs, zigzag, checkmark, L-swipe,
     * square, triangle, heart, X-mark, infinity, star, straight line) either full-screen or inside a region.
     */
    fun performShapeGesture(shapeName: String, regionSpec: String = ""): ScreenActionResult {
        return runSafeAction("performShapeGesture") {
            val dm = resources.displayMetrics
            val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
            val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
            val maxW = (w - 1f).coerceAtLeast(2f)
            val maxH = (h - 1f).coerceAtLeast(2f)
            val regionRect = if (regionSpec.isNotBlank()) resolveAnyTargetRect(regionSpec)?.first else null
            val box = regionRect ?: Rect((w * 0.20f).toInt(), (h * 0.25f).toInt(), (w * 0.80f).toInt(), (h * 0.75f).toInt())
            val cx = box.centerX().toFloat().coerceIn(24f, (maxW - 24f).coerceAtLeast(24f))
            val cy = box.centerY().toFloat().coerceIn(24f, (maxH - 24f).coerceAtLeast(24f))
            val rx = (box.width() * 0.36f).coerceIn(36f, w * 0.34f)
            val ry = (box.height() * 0.34f).coerceIn(36f, h * 0.24f)

            val shape = shapeName.lowercase(Locale.US).trim().replace('-', '_').replace(' ', '_')
            val path = Path()
            var secondPath: Path? = null
            val label: String
            when (shape) {
                "circle_ccw", "counter_clockwise_circle" -> {
                    label = "Counter-Clockwise Circle"
                    val steps = 20
                    for (i in 0..steps) {
                        val a = -PI / 2.0 - 2.0 * PI * (i.toDouble() / steps)
                        val px = (cx + (rx * cos(a)).toFloat()).coerceIn(1f, maxW)
                        val py = (cy + (ry * sin(a)).toFloat()).coerceIn(1f, maxH)
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                }
                "circle", "circle_cw", "clockwise_circle" -> {
                    label = "Clockwise Circle"
                    val steps = 20
                    for (i in 0..steps) {
                        val a = -PI / 2.0 + 2.0 * PI * (i.toDouble() / steps)
                        val px = (cx + (rx * cos(a)).toFloat()).coerceIn(1f, maxW)
                        val py = (cy + (ry * sin(a)).toFloat()).coerceIn(1f, maxH)
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                }
                "square", "box", "rectangle" -> {
                    label = "Square"
                    val l = (cx - rx * 0.8f).coerceIn(1f, maxW)
                    val r = (cx + rx * 0.8f).coerceIn(1f, maxW)
                    val t = (cy - ry * 0.8f).coerceIn(1f, maxH)
                    val b = (cy + ry * 0.8f).coerceIn(1f, maxH)
                    path.moveTo(l, t)
                    path.lineTo(r, t)
                    path.lineTo(r, b)
                    path.lineTo(l, b)
                    path.lineTo(l, t)
                }
                "triangle" -> {
                    label = "Triangle"
                    val topX = cx.coerceIn(1f, maxW)
                    val topY = (cy - ry * 0.85f).coerceIn(1f, maxH)
                    val rightX = (cx + rx * 0.85f).coerceIn(1f, maxW)
                    val botY = (cy + ry * 0.75f).coerceIn(1f, maxH)
                    val leftX = (cx - rx * 0.85f).coerceIn(1f, maxW)
                    path.moveTo(topX, topY)
                    path.lineTo(rightX, botY)
                    path.lineTo(leftX, botY)
                    path.lineTo(topX, topY)
                }
                "heart" -> {
                    label = "Heart"
                    val steps = 24
                    for (i in 0..steps) {
                        val t = 2.0 * PI * (i.toDouble() / steps)
                        val hx = 16.0 * sin(t) * sin(t) * sin(t)
                        val hy = -(13.0 * cos(t) - 5.0 * cos(2.0 * t) - 2.0 * cos(3.0 * t) - cos(4.0 * t))
                        val px = (cx + (hx / 17.0).toFloat() * rx).coerceIn(1f, maxW)
                        val py = (cy + (hy / 16.0).toFloat() * ry).coerceIn(1f, maxH)
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                }
                "x_mark", "cross", "x" -> {
                    label = "X-Mark"
                    path.moveTo((cx - rx * 0.75f).coerceIn(1f, maxW), (cy - ry * 0.75f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.75f).coerceIn(1f, maxW), (cy + ry * 0.75f).coerceIn(1f, maxH))
                    secondPath = Path().apply {
                        moveTo((cx + rx * 0.75f).coerceIn(1f, maxW), (cy - ry * 0.75f).coerceIn(1f, maxH))
                        lineTo((cx - rx * 0.75f).coerceIn(1f, maxW), (cy + ry * 0.75f).coerceIn(1f, maxH))
                    }
                }
                "infinity", "figure_8", "figure_eight" -> {
                    label = "Infinity Loop"
                    val steps = 26
                    for (i in 0..steps) {
                        val t = 2.0 * PI * (i.toDouble() / steps)
                        val px = (cx + (rx * 0.9f * sin(t)).toFloat()).coerceIn(1f, maxW)
                        val py = (cy + (ry * 0.55f * sin(2.0 * t)).toFloat()).coerceIn(1f, maxH)
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                }
                "star" -> {
                    label = "5-Point Star"
                    val verts = listOf(0, 2, 4, 1, 3, 0)
                    verts.forEachIndexed { idx, v ->
                        val a = -PI / 2.0 + (2.0 * PI * v / 5.0)
                        val px = (cx + (rx * 0.85f * cos(a)).toFloat()).coerceIn(1f, maxW)
                        val py = (cy + (ry * 0.85f * sin(a)).toFloat()).coerceIn(1f, maxH)
                        if (idx == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                }
                "line", "straight_line" -> {
                    label = "Straight Line"
                    path.moveTo((cx - rx * 0.9f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.9f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                }
                "arc_up", "smile_arc" -> {
                    label = "Upward Arc"
                    val steps = 14
                    for (i in 0..steps) {
                        val t = i.toFloat() / steps
                        val px = ((cx - rx) + 2f * rx * t).coerceIn(1f, maxW)
                        val py = (cy + ry * 0.5f * (1f - (2f * t - 1f) * (2f * t - 1f))).coerceIn(1f, maxH)
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                }
                "arc_down", "rainbow_arc" -> {
                    label = "Downward Arc"
                    val steps = 14
                    for (i in 0..steps) {
                        val t = i.toFloat() / steps
                        val px = ((cx - rx) + 2f * rx * t).coerceIn(1f, maxW)
                        val py = (cy - ry * 0.5f * (1f - (2f * t - 1f) * (2f * t - 1f))).coerceIn(1f, maxH)
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                }
                "zigzag", "wave" -> {
                    label = "Zigzag"
                    path.moveTo((cx - rx).coerceIn(1f, maxW), (cy - ry * 0.6f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.4f).coerceIn(1f, maxW), (cy - ry * 0.1f).coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.4f).coerceIn(1f, maxW), (cy + ry * 0.3f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx).coerceIn(1f, maxW), (cy + ry * 0.7f).coerceIn(1f, maxH))
                }
                "checkmark", "check" -> {
                    label = "Checkmark"
                    path.moveTo((cx - rx * 0.7f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.15f).coerceIn(1f, maxW), (cy + ry * 0.55f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.8f).coerceIn(1f, maxW), (cy - ry * 0.65f).coerceIn(1f, maxH))
                }
                "spiral" -> {
                    label = "Spiral"
                    val steps = 36
                    for (i in 0..steps) {
                        val t = i.toDouble() / steps
                        val a = t * 5.0 * PI
                        val rScale = (0.12 + 0.88 * t).toFloat()
                        val px = (cx + rx * rScale * cos(a).toFloat()).coerceIn(1f, maxW)
                        val py = (cy + ry * rScale * sin(a).toFloat()).coerceIn(1f, maxH)
                        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                }
                "s_curve", "s" -> {
                    label = "S-Curve"
                    path.moveTo((cx + rx * 0.6f).coerceIn(1f, maxW), (cy - ry * 0.8f).coerceIn(1f, maxH))
                    path.cubicTo(
                        (cx - rx * 0.9f).coerceIn(1f, maxW), (cy - ry * 0.7f).coerceIn(1f, maxH),
                        (cx + rx * 0.9f).coerceIn(1f, maxW), (cy + ry * 0.7f).coerceIn(1f, maxH),
                        (cx - rx * 0.6f).coerceIn(1f, maxW), (cy + ry * 0.8f).coerceIn(1f, maxH)
                    )
                }
                "w_wave", "w" -> {
                    label = "W-Wave"
                    path.moveTo((cx - rx * 0.85f).coerceIn(1f, maxW), (cy - ry * 0.5f).coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.42f).coerceIn(1f, maxW), (cy + ry * 0.6f).coerceIn(1f, maxH))
                    path.lineTo(cx.coerceIn(1f, maxW), (cy - ry * 0.15f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.42f).coerceIn(1f, maxW), (cy + ry * 0.6f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.85f).coerceIn(1f, maxW), (cy - ry * 0.5f).coerceIn(1f, maxH))
                }
                "u_scoop", "u" -> {
                    label = "U-Scoop"
                    path.moveTo((cx - rx * 0.65f).coerceIn(1f, maxW), (cy - ry * 0.6f).coerceIn(1f, maxH))
                    path.quadTo(cx.coerceIn(1f, maxW), (cy + ry * 1.1f).coerceIn(1f, maxH), (cx + rx * 0.65f).coerceIn(1f, maxW), (cy - ry * 0.6f).coerceIn(1f, maxH))
                }
                "z_gesture", "z" -> {
                    label = "Z-Gesture"
                    path.moveTo((cx - rx * 0.7f).coerceIn(1f, maxW), (cy - ry * 0.6f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.7f).coerceIn(1f, maxW), (cy - ry * 0.6f).coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.7f).coerceIn(1f, maxW), (cy + ry * 0.6f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.7f).coerceIn(1f, maxW), (cy + ry * 0.6f).coerceIn(1f, maxH))
                }
                "diamond" -> {
                    label = "Diamond"
                    path.moveTo(cx.coerceIn(1f, maxW), (cy - ry * 0.8f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.8f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    path.lineTo(cx.coerceIn(1f, maxW), (cy + ry * 0.8f).coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.8f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    path.lineTo(cx.coerceIn(1f, maxW), (cy - ry * 0.8f).coerceIn(1f, maxH))
                }
                "bracket_left", "left_bracket" -> {
                    label = "Left Bracket"
                    path.moveTo((cx + rx * 0.35f).coerceIn(1f, maxW), (cy - ry * 0.75f).coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.45f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.35f).coerceIn(1f, maxW), (cy + ry * 0.75f).coerceIn(1f, maxH))
                }
                "bracket_right", "right_bracket" -> {
                    label = "Right Bracket"
                    path.moveTo((cx - rx * 0.35f).coerceIn(1f, maxW), (cy - ry * 0.75f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.45f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.35f).coerceIn(1f, maxW), (cy + ry * 0.75f).coerceIn(1f, maxH))
                }
                "arrow_up" -> {
                    label = "Arrow Up"
                    path.moveTo(cx.coerceIn(1f, maxW), (cy + ry * 0.75f).coerceIn(1f, maxH))
                    path.lineTo(cx.coerceIn(1f, maxW), (cy - ry * 0.75f).coerceIn(1f, maxH))
                    secondPath = Path().apply {
                        moveTo((cx - rx * 0.4f).coerceIn(1f, maxW), (cy - ry * 0.3f).coerceIn(1f, maxH))
                        lineTo(cx.coerceIn(1f, maxW), (cy - ry * 0.75f).coerceIn(1f, maxH))
                        lineTo((cx + rx * 0.4f).coerceIn(1f, maxW), (cy - ry * 0.3f).coerceIn(1f, maxH))
                    }
                }
                "arrow_down" -> {
                    label = "Arrow Down"
                    path.moveTo(cx.coerceIn(1f, maxW), (cy - ry * 0.75f).coerceIn(1f, maxH))
                    path.lineTo(cx.coerceIn(1f, maxW), (cy + ry * 0.75f).coerceIn(1f, maxH))
                    secondPath = Path().apply {
                        moveTo((cx - rx * 0.4f).coerceIn(1f, maxW), (cy + ry * 0.3f).coerceIn(1f, maxH))
                        lineTo(cx.coerceIn(1f, maxW), (cy + ry * 0.75f).coerceIn(1f, maxH))
                        lineTo((cx + rx * 0.4f).coerceIn(1f, maxW), (cy + ry * 0.3f).coerceIn(1f, maxH))
                    }
                }
                "arrow_left" -> {
                    label = "Arrow Left"
                    path.moveTo((cx + rx * 0.75f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.75f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    secondPath = Path().apply {
                        moveTo((cx - rx * 0.3f).coerceIn(1f, maxW), (cy - ry * 0.4f).coerceIn(1f, maxH))
                        lineTo((cx - rx * 0.75f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                        lineTo((cx - rx * 0.3f).coerceIn(1f, maxW), (cy + ry * 0.4f).coerceIn(1f, maxH))
                    }
                }
                "arrow_right" -> {
                    label = "Arrow Right"
                    path.moveTo((cx - rx * 0.75f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.75f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    secondPath = Path().apply {
                        moveTo((cx + rx * 0.3f).coerceIn(1f, maxW), (cy - ry * 0.4f).coerceIn(1f, maxH))
                        lineTo((cx + rx * 0.75f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                        lineTo((cx + rx * 0.3f).coerceIn(1f, maxW), (cy + ry * 0.4f).coerceIn(1f, maxH))
                    }
                }
                "caret" -> {
                    label = "Caret"
                    path.moveTo((cx - rx * 0.65f).coerceIn(1f, maxW), (cy + ry * 0.4f).coerceIn(1f, maxH))
                    path.lineTo(cx.coerceIn(1f, maxW), (cy - ry * 0.6f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.65f).coerceIn(1f, maxW), (cy + ry * 0.4f).coerceIn(1f, maxH))
                }
                "plus_cross", "plus" -> {
                    label = "Plus Cross"
                    path.moveTo((cx - rx * 0.7f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.7f).coerceIn(1f, maxW), cy.coerceIn(1f, maxH))
                    secondPath = Path().apply {
                        moveTo(cx.coerceIn(1f, maxW), (cy - ry * 0.7f).coerceIn(1f, maxH))
                        lineTo(cx.coerceIn(1f, maxW), (cy + ry * 0.7f).coerceIn(1f, maxH))
                    }
                }
                "lightning", "bolt" -> {
                    label = "Lightning Bolt"
                    path.moveTo((cx + rx * 0.25f).coerceIn(1f, maxW), (cy - ry * 0.85f).coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.35f).coerceIn(1f, maxW), (cy - ry * 0.05f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.25f).coerceIn(1f, maxW), (cy + ry * 0.05f).coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.3f).coerceIn(1f, maxW), (cy + ry * 0.85f).coerceIn(1f, maxH))
                }
                else -> {
                    label = "L-Swipe"
                    path.moveTo((cx - rx * 0.4f).coerceIn(1f, maxW), (cy - ry * 0.7f).coerceIn(1f, maxH))
                    path.lineTo((cx - rx * 0.4f).coerceIn(1f, maxW), (cy + ry * 0.6f).coerceIn(1f, maxH))
                    path.lineTo((cx + rx * 0.7f).coerceIn(1f, maxW), (cy + ry * 0.6f).coerceIn(1f, maxH))
                }
            }

            runCatching { overlayManager?.showTapRipple(cx, cy, label) }
            val builder = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 480L))
            secondPath?.let { p2 ->
                builder.addStroke(GestureDescription.StrokeDescription(p2, 260L, 320L))
            }
            val ok = safeDispatchGesture(builder.build(), "shape_$shape")
            ScreenActionResult(
                ok,
                if (ok) "Executed $label gesture${if (regionSpec.isNotBlank()) " in $regionSpec" else ""}, Rocky." else "Could not perform $label gesture, Rocky."
            )
        }
    }

    /**
     * Smooth organic cubic Bezier swipe using normalized percentages (0..100).
     */
    fun performBezierCurveSwipe(
        startXPct: Float,
        startYPct: Float,
        ctrl1XPct: Float,
        ctrl1YPct: Float,
        ctrl2XPct: Float,
        ctrl2YPct: Float,
        endXPct: Float,
        endYPct: Float,
        durationMs: Long = 460L
    ): ScreenActionResult = runSafeAction("performBezierCurveSwipe") {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat().coerceAtLeast(100f)
        val h = dm.heightPixels.toFloat().coerceAtLeast(100f)
        fun px(pct: Float) = (w * (pct.coerceIn(1f, 99f) / 100f))
        fun py(pct: Float) = (h * (pct.coerceIn(1f, 99f) / 100f))
        val path = Path().apply {
            moveTo(px(startXPct), py(startYPct))
            cubicTo(px(ctrl1XPct), py(ctrl1YPct), px(ctrl2XPct), py(ctrl2YPct), px(endXPct), py(endYPct))
        }
        val gd = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(120L, 2500L)))
            .build()
        val ok = safeDispatchGesture(gd, "bezier_swipe")
        ScreenActionResult(ok, if (ok) "Executed smooth Bezier curve swipe, Rocky." else "Bezier curve swipe failed, Rocky.")
    }

    /**
     * Rapid multi-tap burst on a target element or screen center (useful for games, likes, counters).
     */
    suspend fun performRapidTapSequence(
        targetSpec: String,
        count: Int = 5,
        intervalMs: Long = 85L
    ): ScreenActionResult {
        val dm = resources.displayMetrics
        val rect = if (targetSpec.isNotBlank()) resolveAnyTargetRect(targetSpec)?.first else null
        val tx = (rect?.centerX()?.toFloat() ?: dm.widthPixels * 0.5f).coerceIn(10f, (dm.widthPixels - 10).toFloat())
        val ty = (rect?.centerY()?.toFloat() ?: dm.heightPixels * 0.5f).coerceIn(10f, (dm.heightPixels - 10).toFloat())
        val safeCount = count.coerceIn(2, 20)
        val safeInterval = intervalMs.coerceIn(45L, 600L)
        var okCount = 0
        repeat(safeCount) {
            val p = Path().apply { moveTo(tx, ty) }
            val gd = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0L, 38L))
                .build()
            if (safeDispatchGesture(gd, "rapid_tap_$it")) okCount++
            if (it + 1 < safeCount) delay(safeInterval)
        }
        return ScreenActionResult(
            okCount > 0,
            "Completed $okCount/$safeCount rapid taps${if (targetSpec.isNotBlank()) " on \"$targetSpec\"" else ""}, Rocky."
        )
    }

    /**
     * Chains multiple gestures in sequence from a comma-separated macro (e.g. "circle,heart,arrow_up").
     */
    suspend fun performGestureSequence(stepsCsv: String): ScreenActionResult {
        val tokens = stepsCsv.split(",", ";", "->").map { it.trim() }.filter { it.isNotBlank() }.take(8)
        if (tokens.isEmpty()) return ScreenActionResult(false, "No gesture steps provided, Rocky.")
        var passed = 0
        for (step in tokens) {
            val res = performShapeGesture(step)
            if (res.success) passed++
            delay(280L)
        }
        return ScreenActionResult(
            passed > 0,
            "Executed $passed/${tokens.size} chained gestures (${tokens.joinToString(" → ")}), Rocky."
        )
    }

    /**
     * Multi-strategy screenshot capture across all OEM Android ROMs:
     * 1) Clear overlays + GLOBAL_ACTION_TAKE_SCREENSHOT (API 28+)
     * 2) Open Quick Settings / OEM Control Center & tap Screenshot / S-capture tile
     * 3) Android 11+ AccessibilityService.takeScreenshot(Display.DEFAULT_DISPLAY) -> MediaStore Screenshots PNG
     * 4) Pre-Android 11 fallback: 3-finger downward swipe
     */
    suspend fun takeScreenshotSmart(): ScreenActionResult {
        return try {
            runCatching { overlayManager?.clearOverlays() }
            delay(60L)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                if (performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)) {
                    return ScreenActionResult(true, "Screenshot saved, Sir.")
                }
                delay(150L)
                if (performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)) {
                    return ScreenActionResult(true, "Screenshot saved, Sir.")
                }
            }

            // Fallback 1: Open Quick Settings / Control Center & tap Screenshot / S-capture tile
            val qsKeywords = listOf(
                "screenshot",
                "screen shot",
                "screen capture",
                "capture screen",
                "take screenshot",
                "s-capture",
                "partial screenshot",
                "snip"
            )
            val qsResult = toggleQuickSettingsTile(
                keywords = qsKeywords,
                desiredOn = null,
                longPress = false
            )
            if (qsResult.success) {
                return ScreenActionResult(true, "Screenshot captured via Quick Settings, Sir.")
            }

            // Close shade cleanly before direct pixel capture or 3-finger fallback
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            } else {
                performGlobalAction(GLOBAL_ACTION_BACK)
                delay(180L)
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
            delay(420L)

            // Fallback 2 (Android 11+ / API 30+): Native Accessibility pixel capture -> MediaStore Screenshots
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val directSave = captureAndSaveScreenshotViaAccessibilityApi()
                if (directSave.success) {
                    return directSave
                }
            }

            // Fallback 3 (Android 9-10 only, where API 30 pixel capture is unavailable)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                val threeFingerOk = performThreeFingerSwipe("down")
                if (threeFingerOk.success) {
                    return ScreenActionResult(true, "Triggered screenshot with a three-finger swipe, Sir.")
                }
            }

            ScreenActionResult(
                false,
                "I tried the screenshot shortcut, Quick Settings, and direct capture, but this screen restricts screenshots right now."
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("takeScreenshotSmart", t, applicationContext ?: this)
            ScreenActionResult(false, "I ran into an issue trying to capture the screenshot, Sir.")
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private suspend fun captureAndSaveScreenshotViaAccessibilityApi(): ScreenActionResult {
        val appCtx = applicationContext ?: this
        val capturedBitmap: Bitmap? = withTimeoutOrNull(4_000L) {
            suspendCancellableCoroutine { cont ->
                try {
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        mainExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                val bmp = runCatching {
                                    val hw = screenshot.hardwareBuffer
                                    try {
                                        val wrapped = Bitmap.wrapHardwareBuffer(hw, screenshot.colorSpace)
                                        val soft = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                                        wrapped?.recycle()
                                        soft
                                    } finally {
                                        hw.close()
                                    }
                                }.getOrNull()
                                if (cont.isActive) cont.resume(bmp) else bmp?.recycle()
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    )
                } catch (_: Throwable) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
        val bmp = capturedBitmap ?: return ScreenActionResult(false, "Hardware screen capture unavailable here.")
        val savedOk = kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                val fileName = "ZYRAX_Screenshot_${System.currentTimeMillis()}.png"
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Screenshots")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = appCtx.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
                resolver.openOutputStream(uri)?.use { out ->
                    if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) return@runCatching false
                } ?: return@runCatching false
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            }.getOrDefault(false)
        }
        bmp.recycle()
        return if (savedOk) {
            ScreenActionResult(true, "Screenshot captured and saved to Screenshots, Sir.")
        } else {
            ScreenActionResult(false, "Couldn't write the screenshot to Gallery right now.")
        }
    }

    /**
     * Opens Android Quick Settings / OEM Control Center, expands split shades & flips across QS pages if needed,
     * and taps or long-presses any Quick Settings tile.
     */
    suspend fun toggleQuickSettingsTile(
        keywords: List<String>,
        desiredOn: Boolean? = null,
        longPress: Boolean = false
    ): ScreenActionResult {
        return try {
            val cleanKeywords = keywords.map { it.lowercase(Locale.US).trim() }.filter { it.isNotBlank() }
            if (cleanKeywords.isEmpty()) {
                return ScreenActionResult(false, "Tell me which Quick Settings tile you want to tap.")
            }
            val tileLabel = cleanKeywords.first().replaceFirstChar { it.uppercase() }

            var opened = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            if (!opened) {
                val edgeTry = performEdgeSwipe("top_right")
                if (!edgeTry.success) {
                    return ScreenActionResult(false, "Android blocked opening Quick Settings right now.")
                }
                opened = true
            }
            delay(420L)

            suspend fun findTileInSystemUi(): AccessibilityNodeInfo? {
                val roots = allInteractiveRoots(includeInputMethod = false, includeSystem = true)
                for (root in roots) {
                    var bestNode: AccessibilityNodeInfo? = null
                    traverseNodes(root) { node ->
                        if (bestNode != null || !safeIsVisible(node)) return@traverseNodes
                        val pkg = safePackageName(node).lowercase(Locale.US)
                        if (pkg == packageName.lowercase(Locale.US)) return@traverseNodes
                        val text = safeText(node).lowercase(Locale.US)
                        val desc = safeContentDesc(node).lowercase(Locale.US)
                        val res = safeResName(node).lowercase(Locale.US)
                        val combined = "$text $desc $res"
                        val matched = cleanKeywords.any { kw -> combined.contains(kw) }
                        if (matched) {
                            val hasBounds = findClickableAncestorBounds(node, 6) != null ||
                                safeIsClickable(node) ||
                                safeIsCheckable(node) ||
                                (safeBounds(node).let { it.width() > 16 && it.height() > 16 })
                            if (hasBounds) {
                                bestNode = node
                            }
                        }
                    }
                    if (bestNode != null) return bestNode
                }
                return null
            }

            var matchedTile = findTileInSystemUi()
            if (matchedTile == null) {
                // On two-stage notification shades, a second downward pull expands the full Quick Settings grid
                val dm = resources.displayMetrics
                val expandPath = Path().apply {
                    moveTo(dm.widthPixels * 0.50f, dm.heightPixels * 0.16f)
                    lineTo(dm.widthPixels * 0.50f, dm.heightPixels * 0.66f)
                }
                dispatchGestureSuspend(GestureDescription.StrokeDescription(expandPath, 0L, 220L), "qs_expand_panel")
                delay(320L)
                matchedTile = findTileInSystemUi()
            }

            if (matchedTile == null) {
                // On split-shade OEM ROMs (HiOS/XOS/HyperOS), swipe from top-right corner to reveal Control Center tiles
                performEdgeSwipe("top_right")
                delay(360L)
                matchedTile = findTileInSystemUi()
            }

            var pageAttempt = 0
            while (matchedTile == null && pageAttempt < 3) {
                pageAttempt++
                val dm = resources.displayMetrics
                val cy = dm.heightPixels * 0.28f
                val p = Path().apply {
                    moveTo(dm.widthPixels * 0.84f, cy)
                    lineTo(dm.widthPixels * 0.16f, cy)
                }
                dispatchGestureSuspend(GestureDescription.StrokeDescription(p, 0L, 240L), "qs_page_swipe")
                delay(340L)
                matchedTile = findTileInSystemUi()
            }

            val tileNode = matchedTile ?: return ScreenActionResult(
                false,
                "I opened Quick Settings, but couldn't find a \"$tileLabel\" tile there."
            )

            if (!longPress && desiredOn != null) {
                val stateText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching { tileNode.stateDescription?.toString()?.lowercase(Locale.US).orEmpty() }.getOrDefault("")
                } else ""
                val sig = "${safeText(tileNode)} ${safeContentDesc(tileNode)} $stateText".lowercase(Locale.US)
                val currentlyOn: Boolean? = when {
                    safeIsCheckable(tileNode) -> safeIsChecked(tileNode)
                    sig.contains(", on") || sig.endsWith(" on") || stateText == "on" -> true
                    sig.contains(", off") || sig.endsWith(" off") || stateText == "off" -> false
                    else -> null
                }
                if (currentlyOn != null && currentlyOn == desiredOn) {
                    return ScreenActionResult(
                        true,
                        "$tileLabel is already ${if (desiredOn) "on" else "off"} in Quick Settings, Sir."
                    )
                }
            }

            val rect = findClickableAncestorBounds(tileNode, maxDepth = 6) ?: safeBounds(tileNode)
            if (longPress) {
                return if (rect.width() > 6 && rect.height() > 6) {
                    longPressBoundsCenter(rect, tileLabel, tileNode)
                } else {
                    val ok = safePerformAction(tileNode, AccessibilityNodeInfo.ACTION_LONG_CLICK)
                    ScreenActionResult(ok, if (ok) "Long-pressed $tileLabel in Quick Settings, Sir." else "Could not open $tileLabel details, Sir.")
                }
            }

            if (rect.width() > 6 && rect.height() > 6) {
                val tapRes = tapBoundsCenter(rect, tileLabel)
                if (tapRes.success) {
                    return ScreenActionResult(
                        true,
                        "${if (desiredOn == true) "Turned on" else if (desiredOn == false) "Turned off" else "Toggled"} $tileLabel in Quick Settings, Sir.",
                        rect
                    )
                }
            }
            val clicked = safePerformAction(tileNode, AccessibilityNodeInfo.ACTION_CLICK)
            ScreenActionResult(
                clicked,
                if (clicked) "Toggled $tileLabel in Quick Settings, Sir." else "Android blocked tapping $tileLabel in Quick Settings, Sir."
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("toggleQuickSettingsTile", t, applicationContext ?: this)
            ScreenActionResult(false, "Unable to toggle Quick Settings tile cleanly, Sir.")
        }
    }

    /**
     * Closes an open Android Settings screen or Quick Panel cleanly.
     */
    suspend fun closeCurrentSettingsScreen(settingLabel: String = ""): ScreenActionResult {
        return try {
            val activePkg = activeForegroundPackage().orEmpty().lowercase(Locale.US)
            val summaryLower = readScreenSummary().lowercase(Locale.US)
            val isSettingsVisible = activePkg.contains("settings") ||
                activePkg.contains("systemui") ||
                summaryLower.contains("wi-fi") ||
                summaryLower.contains("bluetooth") ||
                summaryLower.contains("settings")

            if (!isSettingsVisible) {
                performGlobalAction(GLOBAL_ACTION_BACK)
                return ScreenActionResult(
                    true,
                    "Navigated back to close ${settingLabel.ifBlank { "that" }} screen, Sir."
                )
            }

            // Try explicit Done / Close / Cancel button if this is a floating Android Settings Panel
            val dismissBtn = allInteractiveRoots(includeInputMethod = false, includeSystem = true)
                .firstNotNullOfOrNull { root ->
                    findClickableNodeByKeywords(root, listOf("done", "close", "dismiss", "navigate up"))
                }
            if (dismissBtn != null) {
                val rect = findClickableAncestorBounds(dismissBtn) ?: safeBounds(dismissBtn)
                if (rect.width() > 6 && rect.height() > 6) {
                    tapBoundsCenter(rect, "Close Settings")
                    delay(260L)
                }
            }

            performGlobalAction(GLOBAL_ACTION_BACK)
            delay(280L)
            val afterPkg = activeForegroundPackage().orEmpty().lowercase(Locale.US)
            if (afterPkg.contains("settings")) {
                performGlobalAction(GLOBAL_ACTION_HOME)
            }
            val labelText = if (settingLabel.isNotBlank() && settingLabel != "general") "$settingLabel settings" else "settings"
            ScreenActionResult(true, "Closed $labelText, Sir.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("closeCurrentSettingsScreen", t, applicationContext ?: this)
            ScreenActionResult(false, "Unable to close settings cleanly right now, Sir.")
        }
    }

    /**
     * Finds and sets a matching Settings toggle / Switch / CheckBox on the visible Settings or Quick Settings screen.
     */
    fun toggleOnScreenSettingSwitch(keywords: List<String>, desiredOn: Boolean?): ScreenActionResult {
        return runSafeAction("toggleOnScreenSettingSwitch") {
            val roots = allInteractiveRoots(includeInputMethod = false, includeSystem = true)
            for (root in roots) {
                var matchedNode: AccessibilityNodeInfo? = null
                traverseNodes(root) { node ->
                    if (matchedNode != null || !safeIsVisible(node)) return@traverseNodes
                    val sig = nodeSignature(node)
                    val isCheckable = runCatching { node.isCheckable }.getOrDefault(false)
                    if (isCheckable && keywords.any { sig.contains(it) }) {
                        matchedNode = node
                        return@traverseNodes
                    }
                    // Also check a clickable row containing the keyword plus a checkable switch child
                    if (safeIsClickable(node) && keywords.any { sig.contains(it) }) {
                        val childSwitch = findCheckableChild(node)
                        if (childSwitch != null) {
                            matchedNode = childSwitch
                        } else if (sig.contains("tile") || sig.contains("wi-fi") || sig.contains("bluetooth")) {
                            matchedNode = node
                        }
                    }
                }
                val target = matchedNode
                if (target != null) {
                    val isCheckable = runCatching { target.isCheckable }.getOrDefault(false)
                    val currentlyChecked = runCatching { target.isChecked }.getOrDefault(false)
                    if (isCheckable && desiredOn != null && currentlyChecked == desiredOn) {
                        return@runSafeAction ScreenActionResult(
                            true,
                            "${keywords.first().replaceFirstChar { it.uppercase() }} is already ${if (desiredOn) "enabled" else "disabled"}, Sir."
                        )
                    }
                    val rect = findClickableAncestorBounds(target) ?: safeBounds(target)
                    if (rect.width() > 6 && rect.height() > 6) {
                        return@runSafeAction tapBoundsCenter(rect, keywords.first())
                    }
                    if (safePerformAction(target, AccessibilityNodeInfo.ACTION_CLICK)) {
                        return@runSafeAction ScreenActionResult(true, "Updated ${keywords.first()} setting, Sir.")
                    }
                }
            }
            ScreenActionResult(false, "Could not locate the ${keywords.first()} switch on screen yet, Sir.")
        }
    }

    private fun findCheckableChild(parent: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 3) return null
        val count = runCatching { parent.childCount.coerceIn(0, 12) }.getOrDefault(0)
        for (i in 0 until count) {
            val child = runCatching { parent.getChild(i) }.getOrNull() ?: continue
            if (runCatching { child.isCheckable && child.isVisibleToUser }.getOrDefault(false)) {
                return child
            }
            findCheckableChild(child, depth + 1)?.let { return it }
        }
        return null
    }

    fun doubleTapBoundsCenter(rect: Rect, label: String = ""): ScreenActionResult {
        return runSafeAction("doubleTapBoundsCenter") {
            val cx = rect.centerX().toFloat().coerceAtLeast(1f)
            val cy = rect.centerY().toFloat().coerceAtLeast(1f)
            runCatching { overlayManager?.showTapRipple(cx, cy, label.ifBlank { "Double-Tap" }) }
            val p1 = Path().apply { moveTo(cx, cy) }
            val p2 = Path().apply { moveTo(cx + 2f, cy + 2f) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p1, 0L, 45L))
                .addStroke(GestureDescription.StrokeDescription(p2, 110L, 45L))
                .build()
            val ok = safeDispatchGesture(gesture, "double_tap")
            ScreenActionResult(ok, if (ok) "Double-tapped ${label.ifBlank { "target" }}, Sir." else "Could not double-tap target, Sir.", rect)
        }
    }

    fun longPressBoundsCenter(
        rect: Rect,
        label: String = "",
        nodeHint: AccessibilityNodeInfo? = null
    ): ScreenActionResult {
        return runSafeAction("longPressBoundsCenter") {
            val cx = rect.centerX().toFloat().coerceAtLeast(1f)
            val cy = rect.centerY().toFloat().coerceAtLeast(1f)
            val cleanLabel = label.take(32).ifBlank { "Hold" }
            runCatching {
                overlayManager?.showHighlightBoxes(
                    listOf(HighlightTarget(rect, badge = "HOLD", label = cleanLabel, accentColor = Color.rgb(245, 158, 11))),
                    durationMs = 1700L
                )
                overlayManager?.showTapRipple(cx, cy, cleanLabel)
            }
            val path = Path().apply { moveTo(cx, cy) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 780L)
            var ok = safeDispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), "long_press")
            if (!ok && nodeHint != null) {
                ok = safePerformAction(nodeHint, AccessibilityNodeInfo.ACTION_LONG_CLICK)
                if (!ok) {
                    val parentNode = safeParent(nodeHint)
                    if (parentNode != null) {
                        ok = safePerformAction(parentNode, AccessibilityNodeInfo.ACTION_LONG_CLICK)
                    }
                }
            }
            val msgLabel = label.take(36).ifBlank { "item" }
            ScreenActionResult(
                ok,
                if (ok) "Pressed and held \"$msgLabel\", Sir." else "Could not long-press \"$msgLabel\", Sir.",
                rect
            )
        }
    }

    fun verifyScreenChanged(previousSummary: String, expectedKeywords: List<String> = emptyList()): Boolean {
        return runSafeOp("verifyScreenChanged", default = false) {
            val current = readScreenSummary()
            val lower = current.lowercase(Locale.US)
            if (expectedKeywords.isNotEmpty() && expectedKeywords.any { lower.contains(it.lowercase(Locale.US)) }) {
                return@runSafeOp true
            }
            current != previousSummary
        }
    }

    fun performGlobalNavigation(actionName: String): ScreenActionResult {
        return runSafeAction("performGlobalNavigation") {
            val (globalCode, label) = when (actionName.lowercase(Locale.US)) {
                "back" -> GLOBAL_ACTION_BACK to "Navigating back"
                "home" -> GLOBAL_ACTION_HOME to "Returning to Home screen"
                "recents", "recent_apps" -> GLOBAL_ACTION_RECENTS to "Opening Recent Apps"
                "notifications" -> GLOBAL_ACTION_NOTIFICATIONS to "Opening Notifications shade"
                "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS to "Opening Quick Settings"
                "power_menu" -> GLOBAL_ACTION_POWER_DIALOG to "Opening Power Menu"
                "split_screen" -> GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN to "Toggling Split Screen"
                "all_apps", "app_drawer" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS to "Opening App Drawer"
                    } else {
                        return@runSafeAction ScreenActionResult(false, "App drawer global action requires Android 12 or higher, Sir.")
                    }
                }
                "dismiss_notifications" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE to "Closing Notifications shade"
                    } else {
                        GLOBAL_ACTION_BACK to "Closing shade"
                    }
                }
                "lock", "lock_screen" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        GLOBAL_ACTION_LOCK_SCREEN to "Locking screen"
                    } else {
                        return@runSafeAction ScreenActionResult(false, "Screen lock requires Android 9 or higher, Sir.")
                    }
                }
                "screenshot" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        GLOBAL_ACTION_TAKE_SCREENSHOT to "Taking a screenshot"
                    } else {
                        return@runSafeAction ScreenActionResult(false, "Screenshot command requires Android 9 or higher, Sir.")
                    }
                }
                else -> return@runSafeAction ScreenActionResult(false, "Unknown navigation command: $actionName")
            }

            val ok = performGlobalAction(globalCode)
            if (ok) {
                ScreenActionResult(true, "$label, Sir.")
            } else {
                ScreenActionResult(false, "Android blocked the $actionName action on this screen, Sir.")
            }
        }
    }

    @Suppress("DEPRECATION")
    fun wakeScreenBriefly(timeoutMs: Long = 15_000L) {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        runCatching {
            val wakeLock = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "JarvisAI::WakeScreenUnlock"
            )
            wakeLock.acquire(timeoutMs)
        }.onFailure { err ->
            AccessibilityDiagnostics.recordNonFatalError("wakeScreenBriefly", err, applicationContext ?: this)
        }
    }

    suspend fun performPowerAction(action: String): ScreenActionResult {
        return try {
            val normalized = action.lowercase(Locale.US).trim()
            if (normalized == "sleep" || normalized == "lock" || normalized == "lock_screen" || normalized == "screen_off") {
                return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val ok = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                    if (ok) {
                        ScreenActionResult(true, "Putting your device to sleep now, Sir.")
                    } else {
                        ScreenActionResult(false, "Android blocked locking the screen from here, Sir.")
                    }
                } else {
                    ScreenActionResult(false, "Locking/sleeping the screen programmatically requires Android 9 or higher, Sir.")
                }
            }

            val isRestart = normalized == "restart" || normalized == "reboot"
            val isShutdown = normalized == "shutdown" || normalized == "power_off" || normalized == "shut_down"
            if (!isRestart && !isShutdown) {
                return ScreenActionResult(false, "Unknown power command: $action")
            }

            val menuOpened = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
            if (!menuOpened) {
                return ScreenActionResult(false, "Android blocked opening the Power Menu on this screen, Sir.")
            }

            delay(800L)
            val keywords = if (isRestart) {
                listOf("restart", "reboot")
            } else {
                listOf("power off", "shut down", "shutdown", "turn off")
            }
            val actionLabel = if (isRestart) "Restart" else "Power off"
            val firstTap = findAndClickSystemDialogButton(keywords)
            if (firstTap) {
                delay(450L)
                findAndClickSystemDialogButton(keywords)
                return ScreenActionResult(
                    true,
                    "Opened the power menu and selected $actionLabel, Sir — confirm on screen if your device prompts once more."
                )
            }

            ScreenActionResult(
                true,
                "I opened Android's Power Menu, Sir — tap $actionLabel on screen since Android doesn't allow apps to trigger silent kernel $normalized without tapping."
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("performPowerAction", t, applicationContext ?: this)
            ScreenActionResult(false, "Unable to complete power action cleanly, Sir.")
        }
    }

    private fun findAndClickSystemDialogButton(keywords: List<String>): Boolean {
        val roots = allInteractiveRoots(includeInputMethod = false, includeSystem = true)
        for (root in roots) {
            val match = findClickableNodeByKeywords(root, keywords)
            if (match != null) {
                val rect = findClickableAncestorBounds(match) ?: safeBounds(match)
                if (rect.width() > 6 && rect.height() > 6) {
                    val res = tapBoundsCenter(rect, keywords.first())
                    if (res.success) return true
                }
            }
        }
        return false
    }

    suspend fun performPatternUnlock(patternDots: List<Int>): ScreenActionResult {
        return try {
            if (patternDots.size < 4 || patternDots.any { it !in 1..9 }) {
                return ScreenActionResult(false, "Saved unlock pattern is invalid (needs at least 4 dots), Sir.")
            }

            wakeScreenBriefly(16_000L)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                ?: return ScreenActionResult(false, "Cannot access system lock state on this device, Sir.")

            if (!km.isKeyguardLocked) {
                return ScreenActionResult(true, "Your device is already unlocked, Sir.")
            }

            if (findLockPatternBoundsInWindows() == null) {
                val dm = resources.displayMetrics
                val cx = dm.widthPixels * 0.50f
                val swipePath = Path().apply {
                    moveTo(cx, dm.heightPixels * 0.84f)
                    lineTo(cx, dm.heightPixels * 0.24f)
                }
                dispatchGestureSuspend(
                    GestureDescription.StrokeDescription(swipePath, 0L, 260L),
                    "keyguard_swipe_up"
                )
                delay(700L)
                if (!km.isKeyguardLocked) {
                    return ScreenActionResult(true, "Device unlocked, Sir.")
                }
            }

            val gridBounds = findLockPatternBoundsInWindows() ?: estimateStandardPatternGridBounds()
            val cellWidth = gridBounds.width() / 3f
            val cellHeight = gridBounds.height() / 3f

            fun centerForDot(dot: Int): Pair<Float, Float> {
                val idx = dot - 1
                val col = idx % 3
                val row = idx / 3
                val x = (gridBounds.left + (col + 0.5f) * cellWidth).coerceAtLeast(1f)
                val y = (gridBounds.top + (row + 0.5f) * cellHeight).coerceAtLeast(1f)
                return x to y
            }

            val path = Path()
            val firstPoint = centerForDot(patternDots.first())
            path.moveTo(firstPoint.first, firstPoint.second)
            for (i in 1 until patternDots.size) {
                val pt = centerForDot(patternDots[i])
                path.lineTo(pt.first, pt.second)
            }

            val durationMs = (patternDots.size * 155L).coerceIn(550L, 1400L)
            val dispatched = dispatchGestureSuspend(
                GestureDescription.StrokeDescription(path, 0L, durationMs),
                "pattern_unlock"
            )
            if (!dispatched) {
                return ScreenActionResult(
                    false,
                    "Android rejected the unlock gesture on the secure lock screen, Sir."
                )
            }

            delay(800L)
            if (!km.isKeyguardLocked) {
                ScreenActionResult(true, "Device unlocked, Sir. Welcome back.")
            } else {
                ScreenActionResult(
                    false,
                    "I drew your pattern across the lock grid, Sir, but Android still reports the screen locked (either your device hides lock-screen pattern coordinates from accessibility services or it requires manual entry)."
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("performPatternUnlock", t, applicationContext ?: this)
            ScreenActionResult(false, "Unable to complete pattern unlock safely on this lock screen, Sir.")
        }
    }

    /**
     * Enters a numeric PIN / passcode / OTP across either:
     * 1) Multi-box digit slots (one EditText per digit),
     * 2) A single password/number/PIN EditText (optionally tapping OK/Done/Submit), OR
     * 3) An on-screen 0-9 numeric PIN keypad (lock screen, app lock, banking/wallet dialogs).
     */
    suspend fun enterPinOrKeypad(pinDigits: String, submit: Boolean = true): ScreenActionResult {
        return try {
            val cleanPin = pinDigits.filter { it.isDigit() }
            if (cleanPin.isEmpty()) {
                return ScreenActionResult(false, "Tell me the numbers for your PIN or passcode, Sir.")
            }

            val roots = allInteractiveRoots(includeInputMethod = false, includeSystem = true)
            if (roots.isEmpty()) {
                return ScreenActionResult(false, "I cannot see a PIN box or keypad right now, Sir.")
            }

            val editables = mutableListOf<AccessibilityNodeInfo>()
            val keypadButtons = mutableMapOf<Char, AccessibilityNodeInfo>()
            var submitButton: AccessibilityNodeInfo? = null

            for (root in roots) {
                traverseNodes(root) { node ->
                    if (!safeIsVisible(node)) return@traverseNodes
                    if (safeIsEditable(node) && !isBrowserAddressBar(node)) {
                        editables.add(node)
                        return@traverseNodes
                    }

                    val rawText = safeText(node).trim()
                    val desc = safeContentDesc(node).trim()
                    val resId = runCatching { node.viewIdResourceName?.lowercase(Locale.US) }.getOrNull().orEmpty()
                    val combinedLower = "$rawText $desc $resId".lowercase(Locale.US)

                    val digitMatch = extractSingleKeypadDigit(rawText, desc, resId)
                    if (digitMatch != null && (safeIsClickable(node) || findClickableAncestorBounds(node, 4) != null)) {
                        keypadButtons.putIfAbsent(digitMatch, node)
                        return@traverseNodes
                    }

                    if (submitButton == null && (safeIsClickable(node) || findClickableAncestorBounds(node, 4) != null)) {
                        val isSubmitBtn = rawText in setOf("✓", "✔", "→", "OK", "Ok", "ok") ||
                            resId.endsWith("key_enter") || resId.endsWith("enter") || resId.endsWith("ok") ||
                            resId.contains("confirm") || resId.contains("done") ||
                            Regex("\\b(ok|done|enter|confirm|verify|submit|unlock|next|continue)\\b").containsMatchIn(combinedLower)
                        if (isSubmitBtn && digitMatch == null) {
                            submitButton = node
                        }
                    }
                }
            }

            // Case A: Numeric 0-9 keypad visible (prefer keypad when digits >= 4 are present on screen or multi-digit boxes absent)
            if (keypadButtons.size >= 4 && cleanPin.all { it in keypadButtons }) {
                for (ch in cleanPin) {
                    val keyNode = keypadButtons[ch]!!
                    val keyRect = findClickableAncestorBounds(keyNode, 4) ?: safeBounds(keyNode)
                    tapBoundsCenter(keyRect, ch.toString())
                    delay(120L)
                }
                if (submit && submitButton != null) {
                    delay(140L)
                    val sRect = findClickableAncestorBounds(submitButton!!, 4) ?: safeBounds(submitButton!!)
                    tapBoundsCenter(sRect, "Enter")
                }
                return ScreenActionResult(true, "Entered the ${cleanPin.length}-digit PIN on the keypad, Sir.")
            }

            // Case B: Multi-cell OTP / PIN boxes (e.g. 4-6 single-digit EditTexts)
            if (cleanPin.length in 3..8 && editables.size >= cleanPin.length) {
                val orderedBoxes = editables.sortedWith(compareBy<AccessibilityNodeInfo> { safeBounds(it).top / 40 }.thenBy { safeBounds(it).left })
                var filled = 0
                for (i in cleanPin.indices) {
                    if (writeTextIntoNode(orderedBoxes[i], cleanPin[i].toString())) {
                        filled++
                        delay(70L)
                    }
                }
                if (filled == cleanPin.length) {
                    if (submit && submitButton != null) {
                        delay(150L)
                        val sRect = findClickableAncestorBounds(submitButton!!, 4) ?: safeBounds(submitButton!!)
                        tapBoundsCenter(sRect, "Confirm")
                    }
                    return ScreenActionResult(true, "Entered your ${cleanPin.length}-digit code across the PIN boxes, Sir.")
                }
            }

            // Case C: Single PIN / password / number EditText
            val targetField = editables.firstOrNull {
                safeIsPassword(it) || nodeSignature(it).let { sig ->
                    sig.contains("pin") || sig.contains("passcode") || sig.contains("otp") || sig.contains("code") || sig.contains("password")
                }
            } ?: editables.firstOrNull { runCatching { it.isFocused }.getOrDefault(false) } ?: editables.firstOrNull()

            if (targetField != null) {
                val rect = safeBounds(targetField)
                val wrote = writeTextIntoNode(targetField, cleanPin)
                if (wrote) {
                    if (submit) {
                        delay(150L)
                        if (submitButton != null) {
                            val sRect = findClickableAncestorBounds(submitButton!!, 4) ?: safeBounds(submitButton!!)
                            tapBoundsCenter(sRect, "Submit")
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            if (!safePerformAction(targetField, AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                                pressKeyboardKey("enter")
                            }
                        } else {
                            pressKeyboardKey("enter")
                        }
                    }
                    return ScreenActionResult(true, "Entered your ${cleanPin.length}-digit PIN, Sir.", rect)
                }
            }

            ScreenActionResult(
                false,
                "I looked for a PIN input box or 0–9 keypad on screen, Sir, but couldn't find an accessible PIN entry control here."
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("enterPinOrKeypad", t, applicationContext ?: this)
            ScreenActionResult(false, "I ran into a problem entering that PIN on screen, Sir.")
        }
    }

    private fun extractSingleKeypadDigit(rawText: String, desc: String, resId: String): Char? {
        val textFirstLine = rawText.lines().firstOrNull()?.trim().orEmpty()
        if (textFirstLine.length == 1 && textFirstLine[0].isDigit()) {
            return textFirstLine[0]
        }
        val descClean = desc.lowercase(Locale.US).trim()
        if (descClean.length == 1 && descClean[0].isDigit()) {
            return descClean[0]
        }
        Regex("^(?:key|digit|number|num|pin)?\\s*([0-9])(?:\\s|$)").find(descClean)?.let { m ->
            return m.groupValues[1].firstOrNull()
        }
        Regex("(?:key|digit|num|pin|btn)_?([0-9])$").find(resId)?.let { m ->
            return m.groupValues[1].firstOrNull()
        }
        return null
    }

    suspend fun performPinUnlock(pinDigits: String): ScreenActionResult {
        return try {
            val cleanPin = pinDigits.filter { it.isDigit() }
            if (cleanPin.length < 4) {
                return ScreenActionResult(false, "Saved unlock PIN needs at least 4 digits, Sir.")
            }
            wakeScreenBriefly(16_000L)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                ?: return ScreenActionResult(false, "Cannot access system lock state on this device, Sir.")
            if (!km.isKeyguardLocked) {
                return ScreenActionResult(true, "Your device is already unlocked, Sir.")
            }

            // Swipe up once to reveal the keyguard PIN keypad if on ambient/cover clock
            val initialAttempt = enterPinOrKeypad(cleanPin, submit = true)
            if (!initialAttempt.success) {
                val dm = resources.displayMetrics
                val cx = dm.widthPixels * 0.50f
                val swipePath = Path().apply {
                    moveTo(cx, dm.heightPixels * 0.84f)
                    lineTo(cx, dm.heightPixels * 0.24f)
                }
                dispatchGestureSuspend(
                    GestureDescription.StrokeDescription(swipePath, 0L, 260L),
                    "keyguard_pin_swipe_up"
                )
                delay(700L)
                if (!km.isKeyguardLocked) {
                    return ScreenActionResult(true, "Device unlocked, Sir.")
                }
                val retryAttempt = enterPinOrKeypad(cleanPin, submit = true)
                if (!retryAttempt.success) {
                    return retryAttempt
                }
            }

            delay(750L)
            if (!km.isKeyguardLocked) {
                ScreenActionResult(true, "Device unlocked with your PIN, Sir. Welcome back.")
            } else {
                ScreenActionResult(
                    false,
                    "I entered your PIN on the lock keypad, Sir, but Android still reports the screen locked (verify your saved PIN in Settings or confirm OEM lockscreen accessibility access)."
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("performPinUnlock", t, applicationContext ?: this)
            ScreenActionResult(false, "Unable to complete PIN unlock safely on this lock screen, Sir.")
        }
    }

    private fun findLockPatternBoundsInWindows(): Rect? {
        val sysRoots = allInteractiveRoots(includeInputMethod = false, includeSystem = true)
        val dm = resources.displayMetrics
        for (root in sysRoots) {
            var foundRect: Rect? = null
            traverseNodes(root) { node ->
                if (foundRect != null || !safeIsVisible(node)) return@traverseNodes
                val resId = runCatching { node.viewIdResourceName?.lowercase(Locale.US) }.getOrNull().orEmpty()
                val cls = runCatching { node.className?.toString()?.lowercase(Locale.US) }.getOrNull().orEmpty()
                if (resId.contains("lockpattern") || resId.contains("lock_pattern") || cls.contains("lockpatternview")) {
                    val r = safeBounds(node)
                    if (r.width() >= dm.widthPixels * 0.35f && r.height() >= dm.widthPixels * 0.35f) {
                        foundRect = r
                    }
                }
            }
            if (foundRect != null) return foundRect
        }
        return null
    }

    private fun estimateStandardPatternGridBounds(): Rect {
        val dm = resources.displayMetrics
        val side = minOf(dm.widthPixels * 0.66f, dm.heightPixels * 0.34f).toInt()
        val left = (dm.widthPixels - side) / 2
        val centerY = (dm.heightPixels * 0.64f).toInt()
        val top = (centerY - side / 2).coerceIn(0, (dm.heightPixels - side).coerceAtLeast(0))
        return Rect(left, top, left + side, top + side)
    }

    private fun safeDispatchGesture(gesture: GestureDescription, actionName: String): Boolean {
        val appCtx = applicationContext ?: this
        return try {
            val accepted = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        AccessibilityDiagnostics.onGestureResult(
                            appCtx,
                            actionName = actionName,
                            accepted = true,
                            completed = true
                        )
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        AccessibilityDiagnostics.onGestureResult(
                            appCtx,
                            actionName = actionName,
                            accepted = true,
                            completed = false,
                            reason = "cancelled by system"
                        )
                    }
                },
                null
            )
            if (!accepted) {
                AccessibilityDiagnostics.onGestureResult(
                    appCtx,
                    actionName = actionName,
                    accepted = false,
                    completed = false,
                    reason = "dispatchGesture returned false"
                )
            }
            accepted
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("dispatchGesture[$actionName]", t, appCtx)
            false
        }
    }

    private suspend fun dispatchGestureSuspend(
        stroke: GestureDescription.StrokeDescription,
        actionName: String = "suspend_gesture"
    ): Boolean {
        val appCtx = applicationContext ?: this
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val timeoutMs = (stroke.duration + 3_500L).coerceIn(4_000L, 6_500L)
        val completedResult = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                try {
                    val accepted = dispatchGesture(
                        gesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                AccessibilityDiagnostics.onGestureResult(appCtx, actionName, accepted = true, completed = true)
                                if (cont.isActive) cont.resume(true)
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                AccessibilityDiagnostics.onGestureResult(
                                    appCtx,
                                    actionName,
                                    accepted = true,
                                    completed = false,
                                    reason = "cancelled"
                                )
                                if (cont.isActive) cont.resume(false)
                            }
                        },
                        null
                    )
                    if (!accepted && cont.isActive) {
                        AccessibilityDiagnostics.onGestureResult(
                            appCtx,
                            actionName,
                            accepted = false,
                            completed = false,
                            reason = "rejected synchronously"
                        )
                        cont.resume(false)
                    }
                } catch (t: Throwable) {
                    AccessibilityDiagnostics.recordNonFatalError("dispatchGestureSuspend[$actionName]", t, appCtx)
                    if (cont.isActive) cont.resume(false)
                }
            }
        }
        if (completedResult == null) {
            AccessibilityDiagnostics.onGestureResult(
                appCtx,
                actionName,
                accepted = true,
                completed = false,
                reason = "timed out after ${timeoutMs}ms"
            )
            return false
        }
        return completedResult
    }

    /**
     * Bounded iterative tree traversal with per-node exception isolation so stale nodes,
     * recycled nodes, Deep WebViews/Compose trees, or DeadObjectException can never crash the service.
     */
    private fun traverseNodes(root: AccessibilityNodeInfo?, visitor: (AccessibilityNodeInfo) -> Unit) {
        if (root == null) return
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.addLast(root to 0)
        var visited = 0

        while (queue.isNotEmpty() && visited < MAX_TRAVERSAL_NODES) {
            val (node, depth) = queue.removeFirst()
            visited++
            try {
                visitor(node)
            } catch (t: Throwable) {
                AccessibilityDiagnostics.recordNonFatalError("traverseVisitor", t)
            }

            if (depth >= MAX_TRAVERSAL_DEPTH) continue
            val count = try {
                node.childCount.coerceIn(0, MAX_CHILDREN_PER_NODE)
            } catch (_: Throwable) {
                0
            }
            for (i in 0 until count) {
                val child = try {
                    node.getChild(i)
                } catch (_: Throwable) {
                    null
                }
                if (child != null) {
                    queue.addLast(child to (depth + 1))
                }
            }
        }
    }

    private inline fun <T> runSafeOp(opName: String, default: T, block: () -> T): T {
        return try {
            block()
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError(opName, t, applicationContext ?: this)
            default
        }
    }

    private inline fun runSafeAction(opName: String, block: () -> ScreenActionResult): ScreenActionResult {
        return try {
            block()
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError(opName, t, applicationContext ?: this)
            ScreenActionResult(false, "Android screen hierarchy changed during $opName, Sir — please try again.")
        }
    }

    private fun safePackageName(node: AccessibilityNodeInfo): String =
        runCatching { node.packageName?.toString().orEmpty() }.getOrDefault("")

    private fun safeText(node: AccessibilityNodeInfo): String =
        runCatching { node.text?.toString()?.trim().orEmpty() }.getOrDefault("")

    private fun safeContentDesc(node: AccessibilityNodeInfo): String =
        runCatching { node.contentDescription?.toString()?.trim().orEmpty() }.getOrDefault("")

    private fun safeHintText(node: AccessibilityNodeInfo): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { node.hintText?.toString()?.trim().orEmpty() }.getOrDefault("")
        } else ""

    private fun safeTooltipText(node: AccessibilityNodeInfo): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { node.tooltipText?.toString()?.trim().orEmpty() }.getOrDefault("")
        } else ""

    private fun safeStateDesc(node: AccessibilityNodeInfo): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { node.stateDescription?.toString()?.trim().orEmpty() }.getOrDefault("")
        } else ""

    private fun safeResName(node: AccessibilityNodeInfo): String =
        runCatching { node.viewIdResourceName?.substringAfterLast("/").orEmpty() }.getOrDefault("")

    private fun safeIsClickable(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isClickable }.getOrDefault(false)

    private fun safeIsEditable(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isEditable }.getOrDefault(false)

    private fun safeIsScrollable(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isScrollable }.getOrDefault(false)

    private fun safeIsCheckable(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isCheckable }.getOrDefault(false)

    private fun safeIsChecked(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isChecked }.getOrDefault(false)

    private fun safeIsSelected(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isSelected }.getOrDefault(false)

    private fun safeClassName(node: AccessibilityNodeInfo): String =
        runCatching { node.className?.toString().orEmpty() }.getOrDefault("")

    private fun safeIsVisible(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isVisibleToUser }.getOrDefault(false)

    private fun safeIsPassword(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.isPassword }.getOrDefault(false)

    private fun safeParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? =
        runCatching { node.parent }.getOrNull()

    private fun safeBounds(node: AccessibilityNodeInfo): Rect {
        val rect = Rect()
        runCatching { node.getBoundsInScreen(rect) }
        return rect
    }

    private fun safePerformAction(
        node: AccessibilityNodeInfo,
        action: Int,
        args: Bundle? = null
    ): Boolean {
        return runCatching {
            if (args != null) node.performAction(action, args) else node.performAction(action)
        }.onFailure { err ->
            AccessibilityDiagnostics.recordNonFatalError("performAction($action)", err)
        }.getOrDefault(false)
    }

    private fun isBrowserAddressBar(node: AccessibilityNodeInfo): Boolean {
        val resId = safeResName(node).lowercase(Locale.US)
        val hint = safeHintText(node).lowercase(Locale.US)
        return resId.contains("url_bar") ||
            resId.contains("omnibox") ||
            resId.contains("location_bar") ||
            resId.contains("search_box_text") ||
            resId.contains("toolbar_search") ||
            hint.contains("search or type web address") ||
            hint.contains("search or type url")
    }

    private fun adjacentLabelSignature(node: AccessibilityNodeInfo): String {
        val parent = safeParent(node) ?: return ""
        val sb = StringBuilder()
        val count = runCatching { minOf(parent.childCount, 8) }.getOrDefault(0)
        for (i in 0 until count) {
            val child = runCatching { parent.getChild(i) }.getOrNull() ?: continue
            if (!safeIsPassword(child) && child != node) {
                safeText(child).takeIf { it.isNotBlank() && it.length <= 40 }?.let { sb.append(it).append(' ') }
                safeContentDesc(child).takeIf { it.isNotBlank() && it.length <= 40 }?.let { sb.append(it).append(' ') }
            }
        }
        return sb.toString().lowercase(Locale.US)
    }

    private fun nodeMatchesHint(node: AccessibilityNodeInfo, hintLower: String): Boolean {
        return nodeSignature(node).contains(hintLower)
    }

    private fun nodeSignature(node: AccessibilityNodeInfo): String {
        val hint = safeHintText(node)
        val text = if (safeIsPassword(node)) "" else safeText(node)
        val desc = safeContentDesc(node)
        val tooltip = safeTooltipText(node)
        val resId = safeResName(node)
        return "$hint $text $desc $tooltip $resId".lowercase(Locale.US)
    }

    private fun absDiff(a: Int, b: Int): Int = if (a >= b) a - b else b - a

    companion object {
        private const val MAX_TRAVERSAL_DEPTH = 40
        private const val MAX_TRAVERSAL_NODES = 1200
        private const val MAX_CHILDREN_PER_NODE = 96

        private const val PREFS_VISUAL_FEEDBACK = "zyrax_a11y_visual_prefs"
        private const val KEY_SHOW_TAP = "show_tap"
        private const val KEY_SHOW_HIGHLIGHT = "show_highlight"
        private const val KEY_SHOW_SCROLL = "show_scroll"

        @Volatile
        private var instance: JarvisAccessibilityService? = null

        @Volatile
        private var desiredShowTap: Boolean = true
        @Volatile
        private var desiredShowHighlight: Boolean = true
        @Volatile
        private var desiredShowScroll: Boolean = true

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _activePackageName = MutableStateFlow<String?>(null)
        val activePackageName: StateFlow<String?> = _activePackageName.asStateFlow()

        fun activeInstance(): JarvisAccessibilityService? = instance
    }
}
