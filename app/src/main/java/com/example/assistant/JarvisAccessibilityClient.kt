package com.example.assistant

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import com.example.security.SecureCredentialStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Main-process (`:main`) client communicating with `:a11y` via [JarvisAccessibilityBridgeProvider].
 * Falls back cleanly to in-process [JarvisAccessibilityService.activeInstance] if running in a single
 * process during unit/instrumentation environments.
 */
object JarvisAccessibilityClient {

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val bgScope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.IO +
            AccessibilityDiagnostics.coroutineExceptionHandler("JarvisAccessibilityClient", affectsAccessibilityHealth = false)
    )
    private val syncIpcExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var cachedIsRemoteProcess: Boolean? = null

    private fun isRemoteProcessService(context: Context): Boolean {
        cachedIsRemoteProcess?.let { return it }
        val appCtx = context.applicationContext ?: context
        val remote = runCatching {
            val cn = android.content.ComponentName(appCtx, JarvisAccessibilityService::class.java)
            val si = appCtx.packageManager.getServiceInfo(cn, 0)
            !si.processName.isNullOrBlank() && si.processName != appCtx.packageName
        }.getOrDefault(false)
        cachedIsRemoteProcess = remote
        return remote
    }

    private fun callIpcBlocking(context: Context, method: String, extras: Bundle? = null): Bundle? {
        val appCtx = context.applicationContext ?: context
        return runCatching {
            appCtx.contentResolver.call(
                JarvisA11yBridgeContract.uri(appCtx),
                method,
                null,
                extras
            )
        }.getOrNull()
    }

    private suspend fun callIpc(context: Context, method: String, extras: Bundle? = null): Bundle? =
        withContext(Dispatchers.IO) {
            callIpcBlocking(context, method, extras)
        }

    private fun runShortBlockingIpc(context: Context, method: String, extras: Bundle? = null): Bundle? {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            return callIpcBlocking(context, method, extras)
        }
        return runCatching {
            syncIpcExecutor.submit(Callable {
                callIpcBlocking(context, method, extras)
            }).get(650L, TimeUnit.MILLISECONDS)
        }.getOrNull()
    }

    fun isConnectedFast(context: Context): Boolean {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null && JarvisAccessibilityService.isConnected.value) {
            _isConnected.value = true
            return true
        }
        if (!isRemoteProcessService(context)) {
            _isConnected.value = false
            return false
        }
        if (!AccessibilityDiagnostics.isServiceEnabledInSettings(context)) {
            _isConnected.value = false
            return false
        }
        val sysBound = AccessibilityDiagnostics.isBoundInSystemServiceList(context)
        if (_isConnected.value && sysBound != false) return true
        val res = runShortBlockingIpc(context, JarvisA11yBridgeContract.METHOD_GET_HEALTH)
        val connected = res?.getBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, false) == true
        if (res != null) {
            applyHealthBundle(res)
        } else if (sysBound == false) {
            _isConnected.value = false
            bgScope.launch { syncDiagnostics(context) }
        }
        return connected
    }

    /**
     * Authoritative suspend connection check used by assistant command execution.
     * Avoids false "Screen Helper Needed" prompts when the service is enabled in Settings
     * and the `:a11y` process responds on IO even if OEM AccessibilityManager lists lag.
     */
    suspend fun ensureConnected(context: Context): Boolean {
        if (isConnectedFast(context)) return true
        if (!AccessibilityDiagnostics.isServiceEnabledInSettings(context)) {
            _isConnected.value = false
            return false
        }
        syncDiagnostics(context)
        if (_isConnected.value) return true
        kotlinx.coroutines.delay(220L)
        syncDiagnostics(context)
        return _isConnected.value
    }

    suspend fun syncDiagnostics(context: Context): AccessibilityHealthSnapshot {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) {
            val snap = AccessibilityDiagnostics.refreshAndEvaluate(context, local)
            _isConnected.value = JarvisAccessibilityService.isConnected.value
            return snap
        }
        if (!isRemoteProcessService(context)) {
            val snap = AccessibilityDiagnostics.refreshAndEvaluate(context, null)
            _isConnected.value = false
            return snap
        }
        val bundle = callIpc(context, JarvisA11yBridgeContract.METHOD_GET_HEALTH)
        return if (bundle != null) {
            applyHealthBundle(bundle)
        } else {
            val fallback = AccessibilityDiagnostics.refreshAndEvaluate(context, null)
            _isConnected.value = false
            fallback
        }
    }

    fun syncDiagnosticsBlocking(context: Context): AccessibilityHealthSnapshot {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) {
            val snap = AccessibilityDiagnostics.refreshAndEvaluate(context, local)
            _isConnected.value = JarvisAccessibilityService.isConnected.value
            return snap
        }
        if (!isRemoteProcessService(context)) {
            val snap = AccessibilityDiagnostics.refreshAndEvaluate(context, null)
            _isConnected.value = false
            return snap
        }
        val bundle = runShortBlockingIpc(context, JarvisA11yBridgeContract.METHOD_GET_HEALTH)
        return if (bundle != null) {
            applyHealthBundle(bundle)
        } else {
            AccessibilityDiagnostics.refreshAndEvaluate(context, null)
        }
    }

    suspend fun runHealthProbe(context: Context): Boolean {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.runHealthProbe()
        if (!isRemoteProcessService(context)) return false
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_RUN_HEALTH_PROBE)
        if (res != null) applyHealthBundle(res)
        return res?.getBoolean(JarvisA11yBridgeContract.KEY_OK, false) == true
    }

    private fun applyHealthBundle(bundle: Bundle): AccessibilityHealthSnapshot {
        val connected = bundle.getBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, false)
        _isConnected.value = connected
        val stateName = bundle.getString(JarvisA11yBridgeContract.KEY_STATE_NAME).orEmpty()
        val detail = bundle.getString(JarvisA11yBridgeContract.KEY_DETAIL).orEmpty()
        val lastFail = bundle.getString(JarvisA11yBridgeContract.KEY_LAST_FAILURE)
        val activePkg = bundle.getString(JarvisA11yBridgeContract.KEY_ACTIVE_PKG)
        val recent = bundle.getStringArrayList(JarvisA11yBridgeContract.KEY_RECENT_EVENTS)?.toList().orEmpty()
        AccessibilityDiagnostics.applyRemoteSnapshot(
            stateName = stateName,
            detail = detail,
            lastFailure = lastFail,
            activePackage = activePkg,
            recentEventsList = recent
        )
        return AccessibilityHealthSnapshot(
            state = AccessibilityDiagnostics.healthState.value,
            detail = AccessibilityDiagnostics.statusDetail.value,
            lastFailure = AccessibilityDiagnostics.lastFailureReason.value,
            activePackage = AccessibilityDiagnostics.activePackage.value
        )
    }

    fun applyVisualFeedbackSettingsAsync(
        context: Context,
        showTap: Boolean,
        showHighlight: Boolean,
        showScroll: Boolean
    ) {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) {
            local.applyVisualFeedbackSettings(showTap, showHighlight, showScroll)
            return
        }
        if (!AccessibilityDiagnostics.isServiceEnabledInSettings(context)) {
            return
        }
        val args = Bundle().apply {
            putBoolean(JarvisA11yBridgeContract.KEY_SHOW_TAP, showTap)
            putBoolean(JarvisA11yBridgeContract.KEY_SHOW_HIGHLIGHT, showHighlight)
            putBoolean(JarvisA11yBridgeContract.KEY_SHOW_SCROLL, showScroll)
        }
        bgScope.launch {
            callIpc(context, JarvisA11yBridgeContract.METHOD_APPLY_VISUAL_SETTINGS, args)
        }
    }

    suspend fun applyVisualFeedbackSettings(
        context: Context,
        showTap: Boolean,
        showHighlight: Boolean,
        showScroll: Boolean
    ) {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) {
            local.applyVisualFeedbackSettings(showTap, showHighlight, showScroll)
            return
        }
        val args = Bundle().apply {
            putBoolean(JarvisA11yBridgeContract.KEY_SHOW_TAP, showTap)
            putBoolean(JarvisA11yBridgeContract.KEY_SHOW_HIGHLIGHT, showHighlight)
            putBoolean(JarvisA11yBridgeContract.KEY_SHOW_SCROLL, showScroll)
        }
        callIpc(context, JarvisA11yBridgeContract.METHOD_APPLY_VISUAL_SETTINGS, args)
    }

    suspend fun showHighlightsOnScreen(
        context: Context,
        targets: List<HighlightTarget>,
        durationMs: Long = 4000L
    ) {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) {
            local.showHighlightsOnScreen(targets, durationMs)
            return
        }
        val args = Bundle().apply {
            putParcelableArrayList(JarvisA11yBridgeContract.KEY_RECTS, ArrayList(targets.map { it.rect }))
            putStringArrayList(JarvisA11yBridgeContract.KEY_BADGES, ArrayList(targets.map { it.badge }))
            putStringArrayList(JarvisA11yBridgeContract.KEY_LABELS, ArrayList(targets.map { it.label }))
            putIntArray(JarvisA11yBridgeContract.KEY_COLORS, targets.map { it.accentColor }.toIntArray())
            putLong(JarvisA11yBridgeContract.KEY_DURATION_MS, durationMs)
        }
        callIpc(context, JarvisA11yBridgeContract.METHOD_SHOW_HIGHLIGHTS, args)
    }

    fun clearVisualOverlaysAsync(context: Context) {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) {
            local.clearVisualOverlays()
            return
        }
        bgScope.launch {
            callIpc(context, JarvisA11yBridgeContract.METHOD_CLEAR_OVERLAYS)
        }
    }

    suspend fun clearVisualOverlays(context: Context) {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) {
            local.clearVisualOverlays()
            return
        }
        callIpc(context, JarvisA11yBridgeContract.METHOD_CLEAR_OVERLAYS)
    }

    suspend fun activeForegroundPackage(context: Context): String? {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.activeForegroundPackage()
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_ACTIVE_FG_PKG) ?: return null
        _isConnected.value = res.getBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, _isConnected.value)
        return res.getString(JarvisA11yBridgeContract.KEY_VALUE)
    }

    suspend fun hasFormFieldsOnScreen(context: Context): Boolean {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.hasFormFieldsOnScreen()
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_HAS_FORM_FIELDS) ?: return false
        _isConnected.value = res.getBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, _isConnected.value)
        return res.getBoolean(JarvisA11yBridgeContract.KEY_OK, false)
    }

    suspend fun hasMessageComposeBox(context: Context): Boolean {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.hasMessageComposeBox()
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_HAS_COMPOSE_BOX) ?: return false
        _isConnected.value = res.getBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, _isConnected.value)
        return res.getBoolean(JarvisA11yBridgeContract.KEY_OK, false)
    }

    suspend fun detectForegroundMessagingPlatform(context: Context): String? {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.detectForegroundMessagingPlatform()
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_DETECT_MSG_PLATFORM) ?: return null
        _isConnected.value = res.getBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, _isConnected.value)
        return res.getString(JarvisA11yBridgeContract.KEY_VALUE)
    }

    suspend fun readScreenSummary(context: Context): String? {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.readScreenSummary()
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_READ_SCREEN_SUMMARY) ?: return null
        val connected = res.getBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, false)
        _isConnected.value = connected
        return if (connected) res.getString(JarvisA11yBridgeContract.KEY_VALUE) else null
    }

    suspend fun readRichScreenMap(context: Context, maxNodes: Int = 96): String {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.readRichScreenMap(maxNodes).first
        val args = Bundle().apply { putInt(JarvisA11yBridgeContract.KEY_MAX_NODES, maxNodes) }
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_READ_RICH_SCREEN_MAP, args) ?: return ""
        _isConnected.value = res.getBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, false)
        return res.getString(JarvisA11yBridgeContract.KEY_VALUE).orEmpty()
    }

    suspend fun clickIndexedNode(context: Context, index: Int): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.clickIndexedNode(index)
        val args = Bundle().apply { putInt(JarvisA11yBridgeContract.KEY_INDEX, index) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_CLICK_INDEXED_NODE, args).toScreenActionResult()
        }
    }

    suspend fun tapBoundsCenter(context: Context, rect: Rect, label: String = ""): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.tapBoundsCenter(rect, label)
        val args = Bundle().apply {
            putParcelable(JarvisA11yBridgeContract.KEY_RECT, rect)
            putString(JarvisA11yBridgeContract.KEY_LABEL, label)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_TAP_BOUNDS, args).toScreenActionResult()
        }
    }

    suspend fun navigateMessagingAppToSearchArea(context: Context, platform: String): Boolean {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.navigateMessagingAppToSearchArea(platform)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_PLATFORM, platform) }
        return callIpc(context, JarvisA11yBridgeContract.METHOD_NAV_MSG_SEARCH, args)
            ?.getBoolean(JarvisA11yBridgeContract.KEY_OK, false) == true
    }

    suspend fun findAndTapSearchAndType(context: Context, queryText: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.findAndTapSearchAndType(queryText)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_QUERY, queryText) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_FIND_SEARCH_TYPE, args).toScreenActionResult()
        }
    }

    suspend fun findContactCandidates(context: Context, query: String): List<ContactCandidateMatch> {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.findContactCandidates(query)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_QUERY, query) }
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_FIND_CONTACTS, args) ?: return emptyList()
        val indices = res.getIntArray(JarvisA11yBridgeContract.KEY_INDICES) ?: return emptyList()
        val names = res.getStringArrayList(JarvisA11yBridgeContract.KEY_NAMES).orEmpty()
        val subs = res.getStringArrayList(JarvisA11yBridgeContract.KEY_SUBS).orEmpty()
        val rects = with(JarvisA11yBridgeContract) { res.readParcelableList<Rect>(KEY_RECTS) }.orEmpty()
        return indices.indices.mapNotNull { i ->
            val rect = rects.getOrNull(i) ?: return@mapNotNull null
            ContactCandidateMatch(
                index = indices[i],
                displayName = names.getOrElse(i) { "" },
                subText = subs.getOrElse(i) { "" },
                bounds = rect
            )
        }
    }

    suspend fun findPersonCarefully(
        context: Context,
        query: String,
        allowTabSwipes: Boolean = true
    ): List<ContactCandidateMatch> {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.findPersonCarefully(query, allowTabSwipes)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_QUERY, query)
            putBoolean(JarvisA11yBridgeContract.KEY_ALLOW_TAB_SWIPES, allowTabSwipes)
        }
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_FIND_PERSON_CAREFULLY, args) ?: return emptyList()
        val indices = res.getIntArray(JarvisA11yBridgeContract.KEY_INDICES) ?: return emptyList()
        val names = res.getStringArrayList(JarvisA11yBridgeContract.KEY_NAMES).orEmpty()
        val subs = res.getStringArrayList(JarvisA11yBridgeContract.KEY_SUBS).orEmpty()
        val rects = with(JarvisA11yBridgeContract) { res.readParcelableList<Rect>(KEY_RECTS) }.orEmpty()
        return indices.indices.mapNotNull { i ->
            val rect = rects.getOrNull(i) ?: return@mapNotNull null
            ContactCandidateMatch(
                index = indices[i],
                displayName = names.getOrElse(i) { "" },
                subText = subs.getOrElse(i) { "" },
                bounds = rect
            )
        }
    }

    suspend fun findMessageComposeAndType(context: Context, messageText: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.findMessageComposeAndType(messageText)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_MESSAGE, messageText) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_COMPOSE_AND_TYPE, args).toScreenActionResult()
        }
    }

    suspend fun findSendButtonBounds(context: Context): Rect? {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.findSendButtonBounds()
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_FIND_SEND_BOUNDS) ?: return null
        return with(JarvisA11yBridgeContract) { res.readParcelable<Rect>(KEY_RECT) }
    }

    suspend fun highlightSendButton(context: Context): Rect? {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.highlightSendButton()
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_HIGHLIGHT_SEND) ?: return null
        return with(JarvisA11yBridgeContract) { res.readParcelable<Rect>(KEY_RECT) }
    }

    suspend fun tapSendButton(context: Context): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.tapSendButton()
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_TAP_SEND).toScreenActionResult()
        }
    }

    suspend fun performSocialAction(context: Context, action: String, targetArg: String = ""): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performSocialAction(action, targetArg)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_ACTION, action)
            putString(JarvisA11yBridgeContract.KEY_TARGET, targetArg)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_SOCIAL_ACTION, args).toScreenActionResult()
        }
    }

    suspend fun analyzeCurrentFlowStep(context: Context): ScreenFlowGuidance? {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.analyzeCurrentFlowStep()
        val res = callIpc(context, JarvisA11yBridgeContract.METHOD_ANALYZE_FLOW_STEP) ?: return null
        val connected = res.getBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, false)
        _isConnected.value = connected
        if (!connected) return null
        return ScreenFlowGuidance(
            stepKind = res.getString(JarvisA11yBridgeContract.KEY_STEP_KIND).orEmpty().ifBlank { "GENERAL_SCREEN" },
            summary = res.getString(JarvisA11yBridgeContract.KEY_SUMMARY).orEmpty(),
            spokenGuidance = res.getString(JarvisA11yBridgeContract.KEY_SPOKEN).orEmpty()
        )
    }

    suspend fun typeIntoActiveOrMatchingField(
        context: Context,
        text: String,
        fieldHint: String? = null
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.typeIntoActiveOrMatchingField(text, fieldHint)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_TEXT, text)
            putString(JarvisA11yBridgeContract.KEY_FIELD_HINT, fieldHint)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_TYPE_INTO_FIELD, args).toScreenActionResult()
        }
    }

    suspend fun fillFormFromVault(
        context: Context,
        profile: SecureCredentialStore.SignupProfile,
        savedCredential: SecureCredentialStore.SavedCredentialEntry?,
        generatedPassword: String?,
        isSignInHint: Boolean
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) {
            return local.fillFormFromVault(profile, savedCredential, generatedPassword, isSignInHint)
        }
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_PROF_FULL_NAME, profile.fullName)
            putString(JarvisA11yBridgeContract.KEY_PROF_USERNAME, profile.username)
            putString(JarvisA11yBridgeContract.KEY_PROF_EMAIL, profile.email)
            putString(JarvisA11yBridgeContract.KEY_PROF_PHONE, profile.phoneNumber)
            putString(JarvisA11yBridgeContract.KEY_PROF_DOB, profile.dateOfBirth)
            putString(JarvisA11yBridgeContract.KEY_PROF_COUNTRY, profile.country)
            putString(JarvisA11yBridgeContract.KEY_PROF_ADDRESS, profile.addressLine)
            putString(JarvisA11yBridgeContract.KEY_PROF_CITY, profile.city)
            putString(JarvisA11yBridgeContract.KEY_PROF_POSTAL, profile.postalCode)
            putString(JarvisA11yBridgeContract.KEY_PROF_PASS, profile.defaultPassword)
            putBoolean(JarvisA11yBridgeContract.KEY_PROF_ALLOW, profile.allowAssistedFill)
            putBoolean(JarvisA11yBridgeContract.KEY_HAS_CRED, savedCredential != null)
            if (savedCredential != null) {
                putString(JarvisA11yBridgeContract.KEY_CRED_ID, savedCredential.id)
                putString(JarvisA11yBridgeContract.KEY_CRED_SERVICE, savedCredential.serviceName)
                putString(JarvisA11yBridgeContract.KEY_CRED_SITE, savedCredential.websiteOrApp)
                putString(JarvisA11yBridgeContract.KEY_CRED_USER, savedCredential.usernameOrEmail)
                putString(JarvisA11yBridgeContract.KEY_CRED_PASS, savedCredential.password)
                putString(JarvisA11yBridgeContract.KEY_CRED_NOTES, savedCredential.notes)
            }
            putString(JarvisA11yBridgeContract.KEY_GEN_PASS, generatedPassword)
            putBoolean(JarvisA11yBridgeContract.KEY_IS_SIGN_IN, isSignInHint)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_FILL_FORM_VAULT, args).toScreenActionResult()
        }
    }

    suspend fun pasteClipboardText(
        context: Context,
        fieldHint: String = "",
        replaceExisting: Boolean = false
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.pasteClipboardText(fieldHint, replaceExisting)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_FIELD_HINT, fieldHint)
            putBoolean(JarvisA11yBridgeContract.KEY_REPLACE, replaceExisting)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_PASTE_CLIPBOARD, args).toScreenActionResult()
        }
    }

    suspend fun copyTextFromScreen(context: Context, targetHint: String = ""): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.copyTextFromScreen(targetHint)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_TARGET, targetHint) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_COPY_TEXT, args).toScreenActionResult()
        }
    }

    suspend fun performTextEditing(
        context: Context,
        operation: String,
        fieldHint: String = ""
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performTextEditing(operation, fieldHint)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_OP, operation)
            putString(JarvisA11yBridgeContract.KEY_FIELD_HINT, fieldHint)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_EDIT_TEXT, args).toScreenActionResult()
        }
    }

    suspend fun hasVisibleMatchingNode(context: Context, targetText: String): Boolean {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.hasVisibleMatchingNode(targetText)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_TARGET, targetText) }
        return callIpc(context, JarvisA11yBridgeContract.METHOD_HAS_VISIBLE_NODE, args)
            ?.getBoolean(JarvisA11yBridgeContract.KEY_OK, false) == true
    }

    suspend fun clickNodeByText(context: Context, targetText: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.clickNodeByText(targetText)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_TARGET, targetText) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_CLICK_TEXT, args).toScreenActionResult()
        }
    }

    suspend fun clickNodeByTextSmart(
        context: Context,
        targetText: String,
        allowAutoScroll: Boolean = true
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.clickNodeByTextSmart(targetText, allowAutoScroll)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_TARGET, targetText)
            putBoolean(JarvisA11yBridgeContract.KEY_ALLOW_AUTO_SCROLL, allowAutoScroll)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_CLICK_TEXT_SMART, args).toScreenActionResult()
        }
    }

    suspend fun scrollAndFindText(
        context: Context,
        targetText: String,
        maxScrolls: Int = 3
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.scrollAndFindText(targetText, maxScrolls)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_TARGET, targetText)
            putInt(JarvisA11yBridgeContract.KEY_MAX_SCROLLS, maxScrolls)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_SCROLL_FIND_TEXT, args).toScreenActionResult()
        }
    }

    suspend fun longPressNodeByTextSmart(
        context: Context,
        targetText: String,
        allowAutoScroll: Boolean = true
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.longPressNodeByTextSmart(targetText, allowAutoScroll)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_TARGET, targetText)
            putBoolean(JarvisA11yBridgeContract.KEY_ALLOW_AUTO_SCROLL, allowAutoScroll)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_LONG_PRESS, args).toScreenActionResult()
        }
    }

    suspend fun doubleTapNodeByText(context: Context, targetText: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.doubleTapNodeByText(targetText)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_TARGET, targetText) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_DOUBLE_TAP, args).toScreenActionResult()
        }
    }

    suspend fun pressKeyboardKey(context: Context, keyQuery: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.pressKeyboardKey(keyQuery)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_KEY, keyQuery) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_PRESS_KEY, args).toScreenActionResult()
        }
    }

    suspend fun scrollScreen(context: Context, forward: Boolean): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.scrollScreen(forward)
        val args = Bundle().apply { putBoolean(JarvisA11yBridgeContract.KEY_FORWARD, forward) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_SCROLL_SCREEN, args).toScreenActionResult()
        }
    }

    suspend fun scrollFreeRoam(
        context: Context,
        direction: String,
        distanceFraction: Float = 0.55f,
        durationMs: Long = 320L,
        continuous: Boolean = false
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.scrollFreeRoam(direction, distanceFraction, durationMs, continuous)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_DIRECTION, direction)
            putFloat(JarvisA11yBridgeContract.KEY_DISTANCE, distanceFraction)
            putLong(JarvisA11yBridgeContract.KEY_DURATION_MS, durationMs)
            putBoolean(JarvisA11yBridgeContract.KEY_CONTINUOUS, continuous)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_SCROLL_FREE_ROAM, args).toScreenActionResult()
        }
    }

    suspend fun scrollRegionOrContainer(
        context: Context,
        targetSpec: String,
        direction: String,
        distanceFraction: Float = 0.36f
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.scrollRegionOrContainer(targetSpec, direction, distanceFraction)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_TARGET, targetSpec)
            putString(JarvisA11yBridgeContract.KEY_DIRECTION, direction)
            putFloat(JarvisA11yBridgeContract.KEY_DISTANCE, distanceFraction)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_SCROLL_REGION, args).toScreenActionResult()
        }
    }

    suspend fun performPinchZoom(
        context: Context,
        zoomIn: Boolean,
        intensity: Float = 1.0f
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performPinchZoom(zoomIn, intensity)
        val args = Bundle().apply {
            putBoolean(JarvisA11yBridgeContract.KEY_ZOOM_IN, zoomIn)
            putFloat(JarvisA11yBridgeContract.KEY_INTENSITY, intensity)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_PINCH_ZOOM, args).toScreenActionResult()
        }
    }

    suspend fun performTwoFingerScroll(
        context: Context,
        direction: String,
        distanceFraction: Float = 0.50f
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performTwoFingerScroll(direction, distanceFraction)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_DIRECTION, direction)
            putFloat(JarvisA11yBridgeContract.KEY_DISTANCE, distanceFraction)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_TWO_FINGER_SCROLL, args).toScreenActionResult()
        }
    }

    suspend fun performMultiFingerTap(context: Context, fingerCount: Int = 2): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performMultiFingerTap(fingerCount)
        val args = Bundle().apply { putInt(JarvisA11yBridgeContract.KEY_FINGER_COUNT, fingerCount) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_MULTI_FINGER_TAP, args).toScreenActionResult()
        }
    }

    suspend fun tripleTapNodeOrRegion(context: Context, targetSpec: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.tripleTapNodeOrRegion(targetSpec)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_TARGET, targetSpec) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_TRIPLE_TAP, args).toScreenActionResult()
        }
    }

    suspend fun performFlingGesture(context: Context, direction: String, regionSpec: String = ""): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performFlingGesture(direction, regionSpec)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_DIRECTION, direction)
            putString(JarvisA11yBridgeContract.KEY_TARGET, regionSpec)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_FLING, args).toScreenActionResult()
        }
    }

    suspend fun performDragDrop(context: Context, fromSpec: String, toSpec: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performDragDrop(fromSpec, toSpec)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_FROM_SPEC, fromSpec)
            putString(JarvisA11yBridgeContract.KEY_TO_SPEC, toSpec)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_DRAG_DROP, args).toScreenActionResult()
        }
    }

    suspend fun performPullToRefresh(context: Context): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performPullToRefresh()
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_PULL_REFRESH).toScreenActionResult()
        }
    }

    suspend fun performSliderScrub(context: Context, targetSpec: String, percentOrDir: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performSliderScrub(targetSpec, percentOrDir)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_TARGET, targetSpec)
            putString(JarvisA11yBridgeContract.KEY_VALUE, percentOrDir)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_SLIDER_SCRUB, args).toScreenActionResult()
        }
    }

    suspend fun performTwoFingerRotate(context: Context, clockwise: Boolean = true, angleDegrees: Float = 90f): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performTwoFingerRotate(clockwise, angleDegrees)
        val args = Bundle().apply {
            putBoolean(JarvisA11yBridgeContract.KEY_CLOCKWISE, clockwise)
            putFloat(JarvisA11yBridgeContract.KEY_ANGLE, angleDegrees)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_TWO_FINGER_ROTATE, args).toScreenActionResult()
        }
    }

    suspend fun performThreeFingerSwipe(context: Context, direction: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performThreeFingerSwipe(direction)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_DIRECTION, direction) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_THREE_FINGER_SWIPE, args).toScreenActionResult()
        }
    }

    suspend fun performFourFingerPinch(context: Context, spread: Boolean): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performFourFingerPinch(spread)
        val args = Bundle().apply { putBoolean(JarvisA11yBridgeContract.KEY_SPREAD, spread) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_FOUR_FINGER_PINCH, args).toScreenActionResult()
        }
    }

    suspend fun performEdgeSwipe(context: Context, edge: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performEdgeSwipe(edge)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_DIRECTION, edge) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_EDGE_SWIPE, args).toScreenActionResult()
        }
    }

    suspend fun performHoldAndDragSweep(context: Context, targetSpec: String, direction: String = "down"): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performHoldAndDragSweep(targetSpec, direction)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_TARGET, targetSpec)
            putString(JarvisA11yBridgeContract.KEY_DIRECTION, direction)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_HOLD_AND_DRAG, args).toScreenActionResult()
        }
    }

    suspend fun performShapeGesture(context: Context, shapeName: String, regionSpec: String = ""): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performShapeGesture(shapeName, regionSpec)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_SHAPE, shapeName)
            putString(JarvisA11yBridgeContract.KEY_TARGET, regionSpec)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_SHAPE_GESTURE, args).toScreenActionResult()
        }
    }

    suspend fun tapAtPercent(
        context: Context,
        xPercent: Float,
        yPercent: Float,
        tapCount: Int = 1,
        holdMs: Long = 55L
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.tapAtPercent(xPercent, yPercent, tapCount, holdMs)
        val args = Bundle().apply {
            putFloat(JarvisA11yBridgeContract.KEY_X_PCT, xPercent)
            putFloat(JarvisA11yBridgeContract.KEY_Y_PCT, yPercent)
            putInt(JarvisA11yBridgeContract.KEY_TAP_COUNT, tapCount)
            putLong(JarvisA11yBridgeContract.KEY_DURATION_MS, holdMs)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_TAP_AT_PERCENT, args).toScreenActionResult()
        }
    }

    suspend fun swipePercent(
        context: Context,
        startXPercent: Float,
        startYPercent: Float,
        endXPercent: Float,
        endYPercent: Float,
        durationMs: Long = 280L
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.swipePercent(startXPercent, startYPercent, endXPercent, endYPercent, durationMs)
        val args = Bundle().apply {
            putFloat(JarvisA11yBridgeContract.KEY_X_PCT, startXPercent)
            putFloat(JarvisA11yBridgeContract.KEY_Y_PCT, startYPercent)
            putFloat(JarvisA11yBridgeContract.KEY_END_X_PCT, endXPercent)
            putFloat(JarvisA11yBridgeContract.KEY_END_Y_PCT, endYPercent)
            putLong(JarvisA11yBridgeContract.KEY_DURATION_MS, durationMs)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_SWIPE_PERCENT, args).toScreenActionResult()
        }
    }

    suspend fun performArcSwipe(context: Context, direction: String, regionSpec: String = ""): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performArcSwipe(direction, regionSpec)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_DIRECTION, direction)
            putString(JarvisA11yBridgeContract.KEY_TARGET, regionSpec)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_ARC_SWIPE, args).toScreenActionResult()
        }
    }

    suspend fun performLongPressCustom(context: Context, targetSpec: String, durationMs: Long = 800L): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performLongPressCustom(targetSpec, durationMs)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_TARGET, targetSpec)
            putLong(JarvisA11yBridgeContract.KEY_DURATION_MS, durationMs)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_LONG_PRESS_CUSTOM, args).toScreenActionResult()
        }
    }

    suspend fun performOneFingerZoom(context: Context, zoomIn: Boolean, intensity: Float = 1.0f): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performOneFingerZoom(zoomIn, intensity)
        val args = Bundle().apply {
            putBoolean(JarvisA11yBridgeContract.KEY_ZOOM_IN, zoomIn)
            putFloat(JarvisA11yBridgeContract.KEY_INTENSITY, intensity)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_ONE_FINGER_ZOOM, args).toScreenActionResult()
        }
    }

    suspend fun performMultiFingerDoubleTap(context: Context, fingerCount: Int = 2): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performMultiFingerDoubleTap(fingerCount)
        val args = Bundle().apply { putInt(JarvisA11yBridgeContract.KEY_FINGER_COUNT, fingerCount) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_MULTI_FINGER_DOUBLE_TAP, args).toScreenActionResult()
        }
    }

    suspend fun performMultiFingerLongPress(context: Context, fingerCount: Int = 2, durationMs: Long = 700L): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performMultiFingerLongPress(fingerCount, durationMs)
        val args = Bundle().apply {
            putInt(JarvisA11yBridgeContract.KEY_FINGER_COUNT, fingerCount)
            putLong(JarvisA11yBridgeContract.KEY_DURATION_MS, durationMs)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_MULTI_FINGER_LONG_PRESS, args).toScreenActionResult()
        }
    }

    suspend fun performMultiPointChordTap(context: Context, targets: List<String>): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performMultiPointChordTap(targets)
        val args = Bundle().apply {
            putStringArrayList(JarvisA11yBridgeContract.KEY_TARGETS, ArrayList(targets))
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_MULTI_POINT_CHORD_TAP, args).toScreenActionResult()
        }
    }

    suspend fun performMultiFingerSwipe(context: Context, fingerCount: Int = 3, direction: String = "down"): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performMultiFingerSwipe(fingerCount, direction)
        val args = Bundle().apply {
            putInt(JarvisA11yBridgeContract.KEY_FINGER_COUNT, fingerCount)
            putString(JarvisA11yBridgeContract.KEY_DIRECTION, direction)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_MULTI_FINGER_SWIPE, args).toScreenActionResult()
        }
    }

    suspend fun performMultiFingerPinch(
        context: Context,
        fingerCount: Int = 4,
        spread: Boolean = false,
        intensity: Float = 1.0f
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performMultiFingerPinch(fingerCount, spread, intensity)
        val args = Bundle().apply {
            putInt(JarvisA11yBridgeContract.KEY_FINGER_COUNT, fingerCount)
            putBoolean(JarvisA11yBridgeContract.KEY_SPREAD, spread)
            putFloat(JarvisA11yBridgeContract.KEY_INTENSITY, intensity)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_MULTI_FINGER_PINCH, args).toScreenActionResult()
        }
    }

    suspend fun toggleQuickSettingsTile(
        context: Context,
        keywords: List<String>,
        desiredOn: Boolean? = null,
        longPress: Boolean = false
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.toggleQuickSettingsTile(keywords, desiredOn, longPress)
        val args = Bundle().apply {
            putStringArrayList(JarvisA11yBridgeContract.KEY_KEYWORDS, ArrayList(keywords))
            putInt(JarvisA11yBridgeContract.KEY_DESIRED_ON_MODE, when (desiredOn) { true -> 1; false -> 0; null -> -1 })
            putBoolean(JarvisA11yBridgeContract.KEY_LONG_PRESS, longPress)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_QS_TILE, args).toScreenActionResult()
        }
    }

    suspend fun closeCurrentSettingsScreen(context: Context, settingLabel: String = ""): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.closeCurrentSettingsScreen(settingLabel)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_TARGET, settingLabel) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_CLOSE_SETTINGS, args).toScreenActionResult()
        }
    }

    suspend fun toggleOnScreenSettingSwitch(
        context: Context,
        keywords: List<String>,
        desiredOn: Boolean?
    ): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.toggleOnScreenSettingSwitch(keywords, desiredOn)
        val args = Bundle().apply {
            putStringArrayList(JarvisA11yBridgeContract.KEY_KEYWORDS, ArrayList(keywords))
            putInt(JarvisA11yBridgeContract.KEY_DESIRED_ON_MODE, when (desiredOn) { true -> 1; false -> 0; null -> -1 })
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_TOGGLE_SETTING_SWITCH, args).toScreenActionResult()
        }
    }

    suspend fun takeScreenshotSmart(context: Context): ScreenActionResult {
        com.example.voice.JarvisFloatingOrbService.temporarilyHideForCapture(true)
        return try {
            kotlinx.coroutines.delay(90L)
            val local = JarvisAccessibilityService.activeInstance()
            if (local != null) {
                local.takeScreenshotSmart()
            } else {
                with(JarvisA11yBridgeContract) {
                    callIpc(context, METHOD_TAKE_SCREENSHOT).toScreenActionResult()
                }
            }
        } finally {
            com.example.voice.JarvisFloatingOrbService.temporarilyHideForCapture(false)
        }
    }

    suspend fun performGlobalNavigation(context: Context, actionName: String): ScreenActionResult {
        if (actionName.equals("screenshot", ignoreCase = true)) {
            return takeScreenshotSmart(context)
        }
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performGlobalNavigation(actionName)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_ACTION, actionName) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_GLOBAL_NAV, args).toScreenActionResult()
        }
    }

    fun performGlobalNavigationSync(context: Context, actionName: String): Boolean {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performGlobalNavigation(actionName).success
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_ACTION, actionName) }
        return runShortBlockingIpc(context, JarvisA11yBridgeContract.METHOD_GLOBAL_NAV, args)
            ?.getBoolean(JarvisA11yBridgeContract.KEY_OK, false) == true
    }

    suspend fun wakeScreenBriefly(context: Context, timeoutMs: Long = 15_000L): Boolean {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) {
            local.wakeScreenBriefly(timeoutMs)
            return true
        }
        val args = Bundle().apply { putLong(JarvisA11yBridgeContract.KEY_TIMEOUT_MS, timeoutMs) }
        return callIpc(context, JarvisA11yBridgeContract.METHOD_WAKE_SCREEN, args)
            ?.getBoolean(JarvisA11yBridgeContract.KEY_OK, false) == true
    }

    suspend fun performPowerAction(context: Context, action: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performPowerAction(action)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_ACTION, action) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_POWER_ACTION, args).toScreenActionResult()
        }
    }

    suspend fun performPatternUnlock(context: Context, patternDots: List<Int>): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performPatternUnlock(patternDots)
        val args = Bundle().apply { putIntArray(JarvisA11yBridgeContract.KEY_DOTS, patternDots.toIntArray()) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_PATTERN_UNLOCK, args).toScreenActionResult()
        }
    }

    suspend fun performPinUnlock(context: Context, pin: String): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.performPinUnlock(pin)
        val args = Bundle().apply { putString(JarvisA11yBridgeContract.KEY_PIN, pin) }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_PIN_UNLOCK, args).toScreenActionResult()
        }
    }

    suspend fun enterPinOrKeypad(context: Context, pin: String, submit: Boolean = true): ScreenActionResult {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) return local.enterPinOrKeypad(pin, submit)
        val args = Bundle().apply {
            putString(JarvisA11yBridgeContract.KEY_PIN, pin)
            putBoolean(JarvisA11yBridgeContract.KEY_SUBMIT, submit)
        }
        return with(JarvisA11yBridgeContract) {
            callIpc(context, METHOD_ENTER_PIN, args).toScreenActionResult()
        }
    }

    fun launchIntentViaServiceSync(context: Context, intent: Intent): Boolean {
        val local = JarvisAccessibilityService.activeInstance()
        if (local != null) {
            return runCatching {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                local.startActivity(intent)
                true
            }.getOrDefault(false)
        }
        val args = Bundle().apply { putParcelable(JarvisA11yBridgeContract.KEY_INTENT, intent) }
        return runShortBlockingIpc(context, JarvisA11yBridgeContract.METHOD_LAUNCH_INTENT, args)
            ?.getBoolean(JarvisA11yBridgeContract.KEY_OK, false) == true
    }
}
