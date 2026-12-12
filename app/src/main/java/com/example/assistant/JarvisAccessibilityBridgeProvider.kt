package com.example.assistant

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.example.security.SecureCredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

internal object JarvisA11yBridgeContract {
    fun uri(context: Context): Uri = Uri.parse("content://${context.packageName}.a11ybridge")

    const val METHOD_GET_HEALTH = "get_health"
    const val METHOD_RUN_HEALTH_PROBE = "run_health_probe"
    const val METHOD_APPLY_VISUAL_SETTINGS = "apply_visual_settings"
    const val METHOD_SHOW_HIGHLIGHTS = "show_highlights"
    const val METHOD_CLEAR_OVERLAYS = "clear_overlays"
    const val METHOD_ACTIVE_FG_PKG = "active_fg_pkg"
    const val METHOD_HAS_FORM_FIELDS = "has_form_fields"
    const val METHOD_HAS_COMPOSE_BOX = "has_compose_box"
    const val METHOD_DETECT_MSG_PLATFORM = "detect_msg_platform"
    const val METHOD_READ_SCREEN_SUMMARY = "read_screen_summary"
    const val METHOD_READ_RICH_SCREEN_MAP = "read_rich_screen_map"
    const val METHOD_CLICK_INDEXED_NODE = "click_indexed_node"
    const val METHOD_TAP_BOUNDS = "tap_bounds"
    const val METHOD_NAV_MSG_SEARCH = "nav_msg_search"
    const val METHOD_FIND_SEARCH_TYPE = "find_search_type"
    const val METHOD_FIND_CONTACTS = "find_contacts"
    const val METHOD_FIND_PERSON_CAREFULLY = "find_person_carefully"
    const val METHOD_COMPOSE_AND_TYPE = "compose_and_type"
    const val METHOD_FIND_SEND_BOUNDS = "find_send_bounds"
    const val METHOD_HIGHLIGHT_SEND = "highlight_send"
    const val METHOD_TAP_SEND = "tap_send"
    const val METHOD_SOCIAL_ACTION = "social_action"
    const val METHOD_ANALYZE_FLOW_STEP = "analyze_flow_step"
    const val METHOD_TYPE_INTO_FIELD = "type_into_field"
    const val METHOD_FILL_FORM_VAULT = "fill_form_vault"
    const val METHOD_PASTE_CLIPBOARD = "paste_clipboard"
    const val METHOD_COPY_TEXT = "copy_text"
    const val METHOD_EDIT_TEXT = "edit_text"
    const val METHOD_HAS_VISIBLE_NODE = "has_visible_node"
    const val METHOD_CLICK_TEXT = "click_text"
    const val METHOD_CLICK_TEXT_SMART = "click_text_smart"
    const val METHOD_SCROLL_FIND_TEXT = "scroll_find_text"
    const val METHOD_LONG_PRESS = "long_press"
    const val METHOD_DOUBLE_TAP = "double_tap"
    const val METHOD_PRESS_KEY = "press_key"
    const val METHOD_SCROLL_SCREEN = "scroll_screen"
    const val METHOD_SCROLL_FREE_ROAM = "scroll_free_roam"
    const val METHOD_SCROLL_REGION = "scroll_region"
    const val METHOD_PINCH_ZOOM = "pinch_zoom"
    const val METHOD_TWO_FINGER_SCROLL = "two_finger_scroll"
    const val METHOD_MULTI_FINGER_TAP = "multi_finger_tap"
    const val METHOD_TRIPLE_TAP = "triple_tap"
    const val METHOD_FLING = "fling_gesture"
    const val METHOD_DRAG_DROP = "drag_drop"
    const val METHOD_PULL_REFRESH = "pull_refresh"
    const val METHOD_SLIDER_SCRUB = "slider_scrub"
    const val METHOD_TWO_FINGER_ROTATE = "two_finger_rotate"
    const val METHOD_THREE_FINGER_SWIPE = "three_finger_swipe"
    const val METHOD_FOUR_FINGER_PINCH = "four_finger_pinch"
    const val METHOD_EDGE_SWIPE = "edge_swipe"
    const val METHOD_HOLD_AND_DRAG = "hold_and_drag"
    const val METHOD_SHAPE_GESTURE = "shape_gesture"
    const val METHOD_TAP_AT_PERCENT = "tap_at_percent"
    const val METHOD_SWIPE_PERCENT = "swipe_percent"
    const val METHOD_ARC_SWIPE = "arc_swipe"
    const val METHOD_LONG_PRESS_CUSTOM = "long_press_custom"
    const val METHOD_ONE_FINGER_ZOOM = "one_finger_zoom"
    const val METHOD_MULTI_FINGER_DOUBLE_TAP = "multi_finger_double_tap"
    const val METHOD_MULTI_FINGER_LONG_PRESS = "multi_finger_long_press"
    const val METHOD_MULTI_POINT_CHORD_TAP = "multi_point_chord_tap"
    const val METHOD_MULTI_FINGER_SWIPE = "multi_finger_swipe"
    const val METHOD_MULTI_FINGER_PINCH = "multi_finger_pinch"
    const val METHOD_QS_TILE = "qs_tile"
    const val METHOD_CLOSE_SETTINGS = "close_settings"
    const val METHOD_TOGGLE_SETTING_SWITCH = "toggle_setting_switch"
    const val METHOD_GLOBAL_NAV = "global_nav"
    const val METHOD_TAKE_SCREENSHOT = "take_screenshot"
    const val METHOD_WAKE_SCREEN = "wake_screen"
    const val METHOD_POWER_ACTION = "power_action"
    const val METHOD_PATTERN_UNLOCK = "pattern_unlock"
    const val METHOD_PIN_UNLOCK = "pin_unlock"
    const val METHOD_ENTER_PIN = "enter_pin"
    const val METHOD_LAUNCH_INTENT = "launch_intent"

    const val KEY_OK = "ok"
    const val KEY_PIN = "pin"
    const val KEY_SUBMIT = "submit"
    const val KEY_MSG = "msg"
    const val KEY_RECT = "rect"
    const val KEY_VALUE = "value"
    const val KEY_CONNECTED = "connected"
    const val KEY_STATE_NAME = "state_name"
    const val KEY_DETAIL = "detail"
    const val KEY_LAST_FAILURE = "last_failure"
    const val KEY_ACTIVE_PKG = "active_pkg"
    const val KEY_RECENT_EVENTS = "recent_events"

    const val KEY_SHOW_TAP = "show_tap"
    const val KEY_SHOW_HIGHLIGHT = "show_highlight"
    const val KEY_SHOW_SCROLL = "show_scroll"
    const val KEY_RECTS = "rects"
    const val KEY_BADGES = "badges"
    const val KEY_LABELS = "labels"
    const val KEY_COLORS = "colors"
    const val KEY_DURATION_MS = "duration_ms"
    const val KEY_MAX_NODES = "max_nodes"
    const val KEY_INDEX = "index"
    const val KEY_LABEL = "label"
    const val KEY_PLATFORM = "platform"
    const val KEY_QUERY = "query"
    const val KEY_MESSAGE = "message"
    const val KEY_INDICES = "indices"
    const val KEY_NAMES = "names"
    const val KEY_SUBS = "subs"
    const val KEY_ACTION = "action"
    const val KEY_TARGET = "target"
    const val KEY_STEP_KIND = "step_kind"
    const val KEY_SUMMARY = "summary"
    const val KEY_SPOKEN = "spoken"
    const val KEY_TEXT = "text"
    const val KEY_FIELD_HINT = "field_hint"
    const val KEY_REPLACE = "replace"
    const val KEY_OP = "op"
    const val KEY_ALLOW_AUTO_SCROLL = "allow_auto_scroll"
    const val KEY_ALLOW_TAB_SWIPES = "allow_tab_swipes"
    const val KEY_MAX_SCROLLS = "max_scrolls"
    const val KEY_KEY = "key"
    const val KEY_FORWARD = "forward"
    const val KEY_DIRECTION = "direction"
    const val KEY_DISTANCE = "distance"
    const val KEY_CONTINUOUS = "continuous"
    const val KEY_ZOOM_IN = "zoom_in"
    const val KEY_INTENSITY = "intensity"
    const val KEY_FINGER_COUNT = "finger_count"
    const val KEY_FROM_SPEC = "from_spec"
    const val KEY_TO_SPEC = "to_spec"
    const val KEY_CLOCKWISE = "clockwise"
    const val KEY_ANGLE = "angle"
    const val KEY_SPREAD = "spread"
    const val KEY_SHAPE = "shape"
    const val KEY_LONG_PRESS = "long_press"
    const val KEY_KEYWORDS = "keywords"
    const val KEY_DESIRED_ON_MODE = "desired_on_mode"
    const val KEY_TIMEOUT_MS = "timeout_ms"
    const val KEY_DOTS = "dots"
    const val KEY_INTENT = "intent"
    const val KEY_X_PCT = "x_pct"
    const val KEY_Y_PCT = "y_pct"
    const val KEY_END_X_PCT = "end_x_pct"
    const val KEY_END_Y_PCT = "end_y_pct"
    const val KEY_TAP_COUNT = "tap_count"
    const val KEY_TARGETS = "targets"

    // Form vault fields
    const val KEY_PROF_FULL_NAME = "prof_full_name"
    const val KEY_PROF_USERNAME = "prof_username"
    const val KEY_PROF_EMAIL = "prof_email"
    const val KEY_PROF_PHONE = "prof_phone"
    const val KEY_PROF_DOB = "prof_dob"
    const val KEY_PROF_COUNTRY = "prof_country"
    const val KEY_PROF_ADDRESS = "prof_address"
    const val KEY_PROF_CITY = "prof_city"
    const val KEY_PROF_POSTAL = "prof_postal"
    const val KEY_PROF_PASS = "prof_pass"
    const val KEY_PROF_ALLOW = "prof_allow"
    const val KEY_HAS_CRED = "has_cred"
    const val KEY_CRED_ID = "cred_id"
    const val KEY_CRED_SERVICE = "cred_service"
    const val KEY_CRED_SITE = "cred_site"
    const val KEY_CRED_USER = "cred_user"
    const val KEY_CRED_PASS = "cred_pass"
    const val KEY_CRED_NOTES = "cred_notes"
    const val KEY_GEN_PASS = "gen_pass"
    const val KEY_IS_SIGN_IN = "is_sign_in"

    fun ScreenActionResult.toBundle(): Bundle = Bundle().apply {
        putBoolean(KEY_OK, success)
        putString(KEY_MSG, message)
        targetRect?.let { putParcelable(KEY_RECT, it) }
    }

    fun Bundle?.toScreenActionResult(
        defaultFailureMsg: String = "Screen Helper is temporarily unavailable, Sir."
    ): ScreenActionResult {
        if (this == null) return ScreenActionResult(false, defaultFailureMsg)
        val ok = getBoolean(KEY_OK, false)
        val msg = getString(KEY_MSG).orEmpty().ifBlank {
            if (ok) "Done, Sir." else defaultFailureMsg
        }
        val rect = readParcelable<Rect>(KEY_RECT)
        return ScreenActionResult(ok, msg, rect)
    }

    inline fun <reified T : android.os.Parcelable> Bundle.readParcelable(key: String): T? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelable(key, T::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelable(key) as? T
        }
    }

    inline fun <reified T : android.os.Parcelable> Bundle.readParcelableList(key: String): ArrayList<T>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableArrayList(key, T::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableArrayList(key)
        }
    }
}

/**
 * Process-private Binder bridge hosted inside `:a11y` so `:main` (UI, Voice, NIM, Coordinator)
 * communicates with [JarvisAccessibilityService] cleanly without sharing Room/DataStore locks or
 * risking UI/Voice lifecycle teardown affecting Android's accessibility binder.
 */
class JarvisAccessibilityBridgeProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return Bundle().apply { putBoolean(JarvisA11yBridgeContract.KEY_OK, false) }
        val caller = callingPackage
        if (caller != null && caller != ctx.packageName) {
            throw SecurityException("Unauthorized bridge caller: $caller")
        }

        val appCtx = ctx.applicationContext ?: ctx
        val params = extras ?: Bundle.EMPTY
        val svc = JarvisAccessibilityService.activeInstance()

        return try {
            when (method) {
            JarvisA11yBridgeContract.METHOD_GET_HEALTH -> buildHealthBundle(appCtx, svc)

            JarvisA11yBridgeContract.METHOD_RUN_HEALTH_PROBE -> {
                val ok = svc?.runHealthProbe() == true
                buildHealthBundle(appCtx, svc).apply {
                    putBoolean(JarvisA11yBridgeContract.KEY_OK, ok)
                }
            }

            JarvisA11yBridgeContract.METHOD_APPLY_VISUAL_SETTINGS -> {
                val showTap = params.getBoolean(JarvisA11yBridgeContract.KEY_SHOW_TAP, true)
                val showHighlight = params.getBoolean(JarvisA11yBridgeContract.KEY_SHOW_HIGHLIGHT, true)
                val showScroll = params.getBoolean(JarvisA11yBridgeContract.KEY_SHOW_SCROLL, true)
                if (svc != null) {
                    svc.applyVisualFeedbackSettings(showTap, showHighlight, showScroll)
                } else {
                    runCatching {
                        appCtx.getSharedPreferences("zyrax_a11y_visual_prefs", Context.MODE_PRIVATE).edit()
                            .putBoolean("show_tap", showTap)
                            .putBoolean("show_highlight", showHighlight)
                            .putBoolean("show_scroll", showScroll)
                            .apply()
                    }
                }
                Bundle().apply { putBoolean(JarvisA11yBridgeContract.KEY_OK, true) }
            }

            JarvisA11yBridgeContract.METHOD_SHOW_HIGHLIGHTS -> {
                if (svc != null) {
                    val rects = with(JarvisA11yBridgeContract) { params.readParcelableList<Rect>(KEY_RECTS) }.orEmpty()
                    val badges = params.getStringArrayList(JarvisA11yBridgeContract.KEY_BADGES).orEmpty()
                    val labels = params.getStringArrayList(JarvisA11yBridgeContract.KEY_LABELS).orEmpty()
                    val colors = params.getIntArray(JarvisA11yBridgeContract.KEY_COLORS) ?: IntArray(0)
                    val durationMs = params.getLong(JarvisA11yBridgeContract.KEY_DURATION_MS, 4000L)
                    val targets = rects.mapIndexed { idx, rect ->
                        HighlightTarget(
                            rect = rect,
                            badge = badges.getOrElse(idx) { "" },
                            label = labels.getOrElse(idx) { "" },
                            accentColor = colors.getOrElse(idx) { Color.rgb(0, 229, 255) }
                        )
                    }
                    svc.showHighlightsOnScreen(targets, durationMs)
                }
                Bundle().apply { putBoolean(JarvisA11yBridgeContract.KEY_OK, svc != null) }
            }

            JarvisA11yBridgeContract.METHOD_CLEAR_OVERLAYS -> {
                svc?.clearVisualOverlays()
                Bundle().apply { putBoolean(JarvisA11yBridgeContract.KEY_OK, svc != null) }
            }

            JarvisA11yBridgeContract.METHOD_ACTIVE_FG_PKG -> Bundle().apply {
                putBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, svc != null)
                putString(JarvisA11yBridgeContract.KEY_VALUE, svc?.activeForegroundPackage())
            }

            JarvisA11yBridgeContract.METHOD_HAS_FORM_FIELDS -> Bundle().apply {
                putBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, svc != null)
                putBoolean(JarvisA11yBridgeContract.KEY_OK, svc?.hasFormFieldsOnScreen() == true)
            }

            JarvisA11yBridgeContract.METHOD_HAS_COMPOSE_BOX -> Bundle().apply {
                putBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, svc != null)
                putBoolean(JarvisA11yBridgeContract.KEY_OK, svc?.hasMessageComposeBox() == true)
            }

            JarvisA11yBridgeContract.METHOD_DETECT_MSG_PLATFORM -> Bundle().apply {
                putBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, svc != null)
                putString(JarvisA11yBridgeContract.KEY_VALUE, svc?.detectForegroundMessagingPlatform())
            }

            JarvisA11yBridgeContract.METHOD_READ_SCREEN_SUMMARY -> Bundle().apply {
                putBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, svc != null)
                putString(JarvisA11yBridgeContract.KEY_VALUE, svc?.readScreenSummary().orEmpty())
            }

            JarvisA11yBridgeContract.METHOD_READ_RICH_SCREEN_MAP -> {
                val maxNodes = params.getInt(JarvisA11yBridgeContract.KEY_MAX_NODES, 96)
                val mapText = svc?.readRichScreenMap(maxNodes)?.first.orEmpty()
                Bundle().apply {
                    putBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, svc != null)
                    putString(JarvisA11yBridgeContract.KEY_VALUE, mapText)
                }
            }

            JarvisA11yBridgeContract.METHOD_CLICK_INDEXED_NODE -> {
                val idx = params.getInt(JarvisA11yBridgeContract.KEY_INDEX, -1)
                with(JarvisA11yBridgeContract) {
                    (svc?.clickIndexedNode(idx) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_TAP_BOUNDS -> {
                val rect = with(JarvisA11yBridgeContract) { params.readParcelable<Rect>(KEY_RECT) }
                val label = params.getString(JarvisA11yBridgeContract.KEY_LABEL).orEmpty()
                with(JarvisA11yBridgeContract) {
                    val res = if (svc == null) {
                        disconnectedResult()
                    } else if (rect == null) {
                        ScreenActionResult(false, "Target bounds are missing, Sir.")
                    } else {
                        svc.tapBoundsCenter(rect, label)
                    }
                    res.toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_NAV_MSG_SEARCH -> {
                val platform = params.getString(JarvisA11yBridgeContract.KEY_PLATFORM).orEmpty()
                Bundle().apply {
                    putBoolean(JarvisA11yBridgeContract.KEY_OK, svc?.navigateMessagingAppToSearchArea(platform) == true)
                }
            }

            JarvisA11yBridgeContract.METHOD_FIND_SEARCH_TYPE -> {
                val query = params.getString(JarvisA11yBridgeContract.KEY_QUERY).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.findAndTapSearchAndType(query) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_FIND_CONTACTS -> {
                val query = params.getString(JarvisA11yBridgeContract.KEY_QUERY).orEmpty()
                val matches = svc?.findContactCandidates(query).orEmpty()
                Bundle().apply {
                    putIntArray(JarvisA11yBridgeContract.KEY_INDICES, matches.map { it.index }.toIntArray())
                    putStringArrayList(JarvisA11yBridgeContract.KEY_NAMES, ArrayList(matches.map { it.displayName }))
                    putStringArrayList(JarvisA11yBridgeContract.KEY_SUBS, ArrayList(matches.map { it.subText }))
                    putParcelableArrayList(JarvisA11yBridgeContract.KEY_RECTS, ArrayList(matches.map { it.bounds }))
                }
            }

            JarvisA11yBridgeContract.METHOD_FIND_PERSON_CAREFULLY -> {
                val query = params.getString(JarvisA11yBridgeContract.KEY_QUERY).orEmpty()
                val allowTabSwipes = params.getBoolean(JarvisA11yBridgeContract.KEY_ALLOW_TAB_SWIPES, true)
                val matches = if (svc == null) {
                    emptyList()
                } else {
                    runCatching {
                        runBlocking(Dispatchers.Default) {
                            withTimeoutOrNull(15_000L) {
                                svc.findPersonCarefully(query, allowTabSwipes)
                            }
                        }
                    }.onFailure { err ->
                        AccessibilityDiagnostics.recordNonFatalError("Bridge[$method]", err, appCtx)
                    }.getOrNull().orEmpty()
                }
                Bundle().apply {
                    putIntArray(JarvisA11yBridgeContract.KEY_INDICES, matches.map { it.index }.toIntArray())
                    putStringArrayList(JarvisA11yBridgeContract.KEY_NAMES, ArrayList(matches.map { it.displayName }))
                    putStringArrayList(JarvisA11yBridgeContract.KEY_SUBS, ArrayList(matches.map { it.subText }))
                    putParcelableArrayList(JarvisA11yBridgeContract.KEY_RECTS, ArrayList(matches.map { it.bounds }))
                }
            }

            JarvisA11yBridgeContract.METHOD_COMPOSE_AND_TYPE -> {
                val msg = params.getString(JarvisA11yBridgeContract.KEY_MESSAGE).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.findMessageComposeAndType(msg) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_FIND_SEND_BOUNDS -> Bundle().apply {
                svc?.findSendButtonBounds()?.let { putParcelable(JarvisA11yBridgeContract.KEY_RECT, it) }
            }

            JarvisA11yBridgeContract.METHOD_HIGHLIGHT_SEND -> Bundle().apply {
                svc?.highlightSendButton()?.let { putParcelable(JarvisA11yBridgeContract.KEY_RECT, it) }
            }

            JarvisA11yBridgeContract.METHOD_TAP_SEND -> {
                with(JarvisA11yBridgeContract) {
                    (svc?.tapSendButton() ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_SOCIAL_ACTION -> {
                val action = params.getString(JarvisA11yBridgeContract.KEY_ACTION).orEmpty()
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performSocialAction(action, target) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_ANALYZE_FLOW_STEP -> {
                val guide = svc?.analyzeCurrentFlowStep() ?: ScreenFlowGuidance(
                    stepKind = "GENERAL_SCREEN",
                    summary = "",
                    spokenGuidance = "Turn on ZYRAX Screen Helper on Home or Settings first, Sir."
                )
                Bundle().apply {
                    putBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, svc != null)
                    putString(JarvisA11yBridgeContract.KEY_STEP_KIND, guide.stepKind)
                    putString(JarvisA11yBridgeContract.KEY_SUMMARY, guide.summary)
                    putString(JarvisA11yBridgeContract.KEY_SPOKEN, guide.spokenGuidance)
                }
            }

            JarvisA11yBridgeContract.METHOD_TYPE_INTO_FIELD -> {
                val text = params.getString(JarvisA11yBridgeContract.KEY_TEXT).orEmpty()
                val hint = params.getString(JarvisA11yBridgeContract.KEY_FIELD_HINT)
                with(JarvisA11yBridgeContract) {
                    (svc?.typeIntoActiveOrMatchingField(text, hint) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_FILL_FORM_VAULT -> {
                val profile = SecureCredentialStore.SignupProfile(
                    fullName = params.getString(JarvisA11yBridgeContract.KEY_PROF_FULL_NAME).orEmpty(),
                    username = params.getString(JarvisA11yBridgeContract.KEY_PROF_USERNAME).orEmpty(),
                    email = params.getString(JarvisA11yBridgeContract.KEY_PROF_EMAIL).orEmpty(),
                    phoneNumber = params.getString(JarvisA11yBridgeContract.KEY_PROF_PHONE).orEmpty(),
                    dateOfBirth = params.getString(JarvisA11yBridgeContract.KEY_PROF_DOB).orEmpty(),
                    country = params.getString(JarvisA11yBridgeContract.KEY_PROF_COUNTRY).orEmpty(),
                    addressLine = params.getString(JarvisA11yBridgeContract.KEY_PROF_ADDRESS).orEmpty(),
                    city = params.getString(JarvisA11yBridgeContract.KEY_PROF_CITY).orEmpty(),
                    postalCode = params.getString(JarvisA11yBridgeContract.KEY_PROF_POSTAL).orEmpty(),
                    defaultPassword = params.getString(JarvisA11yBridgeContract.KEY_PROF_PASS).orEmpty(),
                    allowAssistedFill = params.getBoolean(JarvisA11yBridgeContract.KEY_PROF_ALLOW, false)
                )
                val cred = if (params.getBoolean(JarvisA11yBridgeContract.KEY_HAS_CRED, false)) {
                    SecureCredentialStore.SavedCredentialEntry(
                        id = params.getString(JarvisA11yBridgeContract.KEY_CRED_ID).orEmpty(),
                        serviceName = params.getString(JarvisA11yBridgeContract.KEY_CRED_SERVICE).orEmpty(),
                        websiteOrApp = params.getString(JarvisA11yBridgeContract.KEY_CRED_SITE).orEmpty(),
                        usernameOrEmail = params.getString(JarvisA11yBridgeContract.KEY_CRED_USER).orEmpty(),
                        password = params.getString(JarvisA11yBridgeContract.KEY_CRED_PASS).orEmpty(),
                        notes = params.getString(JarvisA11yBridgeContract.KEY_CRED_NOTES).orEmpty()
                    )
                } else null
                val genPass = params.getString(JarvisA11yBridgeContract.KEY_GEN_PASS)
                val isSignIn = params.getBoolean(JarvisA11yBridgeContract.KEY_IS_SIGN_IN, true)
                with(JarvisA11yBridgeContract) {
                    (svc?.fillFormFromVault(profile, cred, genPass, isSignIn) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_PASTE_CLIPBOARD -> {
                val hint = params.getString(JarvisA11yBridgeContract.KEY_FIELD_HINT).orEmpty()
                val replace = params.getBoolean(JarvisA11yBridgeContract.KEY_REPLACE, false)
                with(JarvisA11yBridgeContract) {
                    (svc?.pasteClipboardText(hint, replace) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_COPY_TEXT -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.copyTextFromScreen(target) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_EDIT_TEXT -> {
                val op = params.getString(JarvisA11yBridgeContract.KEY_OP).orEmpty()
                val hint = params.getString(JarvisA11yBridgeContract.KEY_FIELD_HINT).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performTextEditing(op, hint) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_HAS_VISIBLE_NODE -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                Bundle().apply {
                    putBoolean(JarvisA11yBridgeContract.KEY_OK, svc?.hasVisibleMatchingNode(target) == true)
                }
            }

            JarvisA11yBridgeContract.METHOD_CLICK_TEXT -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.clickNodeByText(target) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_CLICK_TEXT_SMART -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                val autoScroll = params.getBoolean(JarvisA11yBridgeContract.KEY_ALLOW_AUTO_SCROLL, true)
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx) { svc.clickNodeByTextSmart(target, autoScroll) }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_SCROLL_FIND_TEXT -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                val maxScrolls = params.getInt(JarvisA11yBridgeContract.KEY_MAX_SCROLLS, 3)
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx) { svc.scrollAndFindText(target, maxScrolls) }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_LONG_PRESS -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                val autoScroll = params.getBoolean(JarvisA11yBridgeContract.KEY_ALLOW_AUTO_SCROLL, true)
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx) { svc.longPressNodeByTextSmart(target, autoScroll) }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_DOUBLE_TAP -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.doubleTapNodeByText(target) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_PRESS_KEY -> {
                val key = params.getString(JarvisA11yBridgeContract.KEY_KEY).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.pressKeyboardKey(key) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_SCROLL_SCREEN -> {
                val forward = params.getBoolean(JarvisA11yBridgeContract.KEY_FORWARD, true)
                with(JarvisA11yBridgeContract) {
                    (svc?.scrollScreen(forward) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_SCROLL_FREE_ROAM -> {
                val dir = params.getString(JarvisA11yBridgeContract.KEY_DIRECTION).orEmpty()
                val dist = params.getFloat(JarvisA11yBridgeContract.KEY_DISTANCE, 0.55f)
                val dur = params.getLong(JarvisA11yBridgeContract.KEY_DURATION_MS, 320L)
                val cont = params.getBoolean(JarvisA11yBridgeContract.KEY_CONTINUOUS, false)
                with(JarvisA11yBridgeContract) {
                    (svc?.scrollFreeRoam(dir, dist, dur, cont) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_SCROLL_REGION -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                val dir = params.getString(JarvisA11yBridgeContract.KEY_DIRECTION).orEmpty()
                val dist = params.getFloat(JarvisA11yBridgeContract.KEY_DISTANCE, 0.36f)
                with(JarvisA11yBridgeContract) {
                    (svc?.scrollRegionOrContainer(target, dir, dist) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_PINCH_ZOOM -> {
                val zoomIn = params.getBoolean(JarvisA11yBridgeContract.KEY_ZOOM_IN, true)
                val intensity = params.getFloat(JarvisA11yBridgeContract.KEY_INTENSITY, 1.0f)
                with(JarvisA11yBridgeContract) {
                    (svc?.performPinchZoom(zoomIn, intensity) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_TWO_FINGER_SCROLL -> {
                val dir = params.getString(JarvisA11yBridgeContract.KEY_DIRECTION).orEmpty()
                val dist = params.getFloat(JarvisA11yBridgeContract.KEY_DISTANCE, 0.50f)
                with(JarvisA11yBridgeContract) {
                    (svc?.performTwoFingerScroll(dir, dist) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_MULTI_FINGER_TAP -> {
                val count = params.getInt(JarvisA11yBridgeContract.KEY_FINGER_COUNT, 2)
                with(JarvisA11yBridgeContract) {
                    (svc?.performMultiFingerTap(count) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_TRIPLE_TAP -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.tripleTapNodeOrRegion(target) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_FLING -> {
                val dir = params.getString(JarvisA11yBridgeContract.KEY_DIRECTION).orEmpty()
                val region = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performFlingGesture(dir, region) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_DRAG_DROP -> {
                val fromSpec = params.getString(JarvisA11yBridgeContract.KEY_FROM_SPEC).orEmpty()
                val toSpec = params.getString(JarvisA11yBridgeContract.KEY_TO_SPEC).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performDragDrop(fromSpec, toSpec) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_PULL_REFRESH -> {
                with(JarvisA11yBridgeContract) {
                    (svc?.performPullToRefresh() ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_SLIDER_SCRUB -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                val valSpec = params.getString(JarvisA11yBridgeContract.KEY_VALUE).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performSliderScrub(target, valSpec) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_TWO_FINGER_ROTATE -> {
                val cw = params.getBoolean(JarvisA11yBridgeContract.KEY_CLOCKWISE, true)
                val angle = params.getFloat(JarvisA11yBridgeContract.KEY_ANGLE, 90f)
                with(JarvisA11yBridgeContract) {
                    (svc?.performTwoFingerRotate(cw, angle) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_THREE_FINGER_SWIPE -> {
                val dir = params.getString(JarvisA11yBridgeContract.KEY_DIRECTION).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performThreeFingerSwipe(dir) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_FOUR_FINGER_PINCH -> {
                val spread = params.getBoolean(JarvisA11yBridgeContract.KEY_SPREAD, false)
                with(JarvisA11yBridgeContract) {
                    (svc?.performFourFingerPinch(spread) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_EDGE_SWIPE -> {
                val edge = params.getString(JarvisA11yBridgeContract.KEY_DIRECTION).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performEdgeSwipe(edge) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_HOLD_AND_DRAG -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                val dir = params.getString(JarvisA11yBridgeContract.KEY_DIRECTION).orEmpty()
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx) { svc.performHoldAndDragSweep(target, dir) }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_SHAPE_GESTURE -> {
                val shape = params.getString(JarvisA11yBridgeContract.KEY_SHAPE).orEmpty()
                val region = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performShapeGesture(shape, region) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_TAP_AT_PERCENT -> {
                val x = params.getFloat(JarvisA11yBridgeContract.KEY_X_PCT, 50f)
                val y = params.getFloat(JarvisA11yBridgeContract.KEY_Y_PCT, 50f)
                val count = params.getInt(JarvisA11yBridgeContract.KEY_TAP_COUNT, 1)
                val holdMs = params.getLong(JarvisA11yBridgeContract.KEY_DURATION_MS, 55L)
                with(JarvisA11yBridgeContract) {
                    (svc?.tapAtPercent(x, y, count, holdMs) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_SWIPE_PERCENT -> {
                val sx = params.getFloat(JarvisA11yBridgeContract.KEY_X_PCT, 50f)
                val sy = params.getFloat(JarvisA11yBridgeContract.KEY_Y_PCT, 60f)
                val ex = params.getFloat(JarvisA11yBridgeContract.KEY_END_X_PCT, 50f)
                val ey = params.getFloat(JarvisA11yBridgeContract.KEY_END_Y_PCT, 25f)
                val dur = params.getLong(JarvisA11yBridgeContract.KEY_DURATION_MS, 280L)
                with(JarvisA11yBridgeContract) {
                    (svc?.swipePercent(sx, sy, ex, ey, dur) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_ARC_SWIPE -> {
                val dir = params.getString(JarvisA11yBridgeContract.KEY_DIRECTION).orEmpty()
                val region = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performArcSwipe(dir, region) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_LONG_PRESS_CUSTOM -> {
                val target = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                val dur = params.getLong(JarvisA11yBridgeContract.KEY_DURATION_MS, 800L)
                with(JarvisA11yBridgeContract) {
                    (svc?.performLongPressCustom(target, dur) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_ONE_FINGER_ZOOM -> {
                val zoomIn = params.getBoolean(JarvisA11yBridgeContract.KEY_ZOOM_IN, true)
                val intensity = params.getFloat(JarvisA11yBridgeContract.KEY_INTENSITY, 1.0f)
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx) { svc.performOneFingerZoom(zoomIn, intensity) }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_MULTI_FINGER_DOUBLE_TAP -> {
                val count = params.getInt(JarvisA11yBridgeContract.KEY_FINGER_COUNT, 2)
                with(JarvisA11yBridgeContract) {
                    (svc?.performMultiFingerDoubleTap(count) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_MULTI_FINGER_LONG_PRESS -> {
                val count = params.getInt(JarvisA11yBridgeContract.KEY_FINGER_COUNT, 2)
                val dur = params.getLong(JarvisA11yBridgeContract.KEY_DURATION_MS, 700L)
                with(JarvisA11yBridgeContract) {
                    (svc?.performMultiFingerLongPress(count, dur) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_MULTI_POINT_CHORD_TAP -> {
                val targets = params.getStringArrayList(JarvisA11yBridgeContract.KEY_TARGETS).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performMultiPointChordTap(targets) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_MULTI_FINGER_SWIPE -> {
                val count = params.getInt(JarvisA11yBridgeContract.KEY_FINGER_COUNT, 3)
                val dir = params.getString(JarvisA11yBridgeContract.KEY_DIRECTION).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performMultiFingerSwipe(count, dir) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_MULTI_FINGER_PINCH -> {
                val count = params.getInt(JarvisA11yBridgeContract.KEY_FINGER_COUNT, 4)
                val spread = params.getBoolean(JarvisA11yBridgeContract.KEY_SPREAD, false)
                val intensity = params.getFloat(JarvisA11yBridgeContract.KEY_INTENSITY, 1.0f)
                with(JarvisA11yBridgeContract) {
                    (svc?.performMultiFingerPinch(count, spread, intensity) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_QS_TILE -> {
                val keywords = params.getStringArrayList(JarvisA11yBridgeContract.KEY_KEYWORDS).orEmpty()
                val modeInt = params.getInt(JarvisA11yBridgeContract.KEY_DESIRED_ON_MODE, -1)
                val desiredOn: Boolean? = when (modeInt) { 1 -> true; 0 -> false; else -> null }
                val lp = params.getBoolean(JarvisA11yBridgeContract.KEY_LONG_PRESS, false)
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx, timeoutMs = 11_000L) {
                        svc.toggleQuickSettingsTile(keywords, desiredOn, lp)
                    }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_CLOSE_SETTINGS -> {
                val setting = params.getString(JarvisA11yBridgeContract.KEY_TARGET).orEmpty()
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx) { svc.closeCurrentSettingsScreen(setting) }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_TOGGLE_SETTING_SWITCH -> {
                val keywords = params.getStringArrayList(JarvisA11yBridgeContract.KEY_KEYWORDS).orEmpty()
                val modeInt = params.getInt(JarvisA11yBridgeContract.KEY_DESIRED_ON_MODE, -1)
                val desiredOn: Boolean? = when (modeInt) {
                    1 -> true
                    0 -> false
                    else -> null
                }
                with(JarvisA11yBridgeContract) {
                    (svc?.toggleOnScreenSettingSwitch(keywords, desiredOn) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_GLOBAL_NAV -> {
                val action = params.getString(JarvisA11yBridgeContract.KEY_ACTION).orEmpty()
                with(JarvisA11yBridgeContract) {
                    (svc?.performGlobalNavigation(action) ?: disconnectedResult()).toBundle()
                }
            }

            JarvisA11yBridgeContract.METHOD_TAKE_SCREENSHOT -> {
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx, timeoutMs = 12_000L) { svc.takeScreenshotSmart() }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_WAKE_SCREEN -> {
                val timeoutMs = params.getLong(JarvisA11yBridgeContract.KEY_TIMEOUT_MS, 15_000L)
                svc?.wakeScreenBriefly(timeoutMs)
                Bundle().apply { putBoolean(JarvisA11yBridgeContract.KEY_OK, svc != null) }
            }

            JarvisA11yBridgeContract.METHOD_POWER_ACTION -> {
                val mode = params.getString(JarvisA11yBridgeContract.KEY_ACTION).orEmpty()
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx) { svc.performPowerAction(mode) }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_PATTERN_UNLOCK -> {
                val dots = params.getIntArray(JarvisA11yBridgeContract.KEY_DOTS)?.toList().orEmpty()
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx) { svc.performPatternUnlock(dots) }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_PIN_UNLOCK -> {
                val pin = params.getString(JarvisA11yBridgeContract.KEY_PIN).orEmpty()
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx) { svc.performPinUnlock(pin) }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_ENTER_PIN -> {
                val pin = params.getString(JarvisA11yBridgeContract.KEY_PIN).orEmpty()
                val submit = params.getBoolean(JarvisA11yBridgeContract.KEY_SUBMIT, true)
                val res = if (svc == null) {
                    disconnectedResult()
                } else {
                    runSuspendBridgeAction(method, appCtx) { svc.enterPinOrKeypad(pin, submit) }
                }
                with(JarvisA11yBridgeContract) { res.toBundle() }
            }

            JarvisA11yBridgeContract.METHOD_LAUNCH_INTENT -> {
                val targetIntent = with(JarvisA11yBridgeContract) {
                    params.readParcelable<Intent>(KEY_INTENT)
                }
                val ok = if (svc != null && targetIntent != null) {
                    runCatching {
                        targetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        svc.startActivity(targetIntent)
                        true
                    }.getOrDefault(false)
                } else {
                    false
                }
                Bundle().apply { putBoolean(JarvisA11yBridgeContract.KEY_OK, ok) }
            }

            else -> Bundle().apply { putBoolean(JarvisA11yBridgeContract.KEY_OK, false) }
            }
        } catch (t: Throwable) {
            AccessibilityDiagnostics.recordNonFatalError("Bridge.call[$method]", t, appCtx)
            Bundle().apply {
                putBoolean(JarvisA11yBridgeContract.KEY_OK, false)
                putString(
                    JarvisA11yBridgeContract.KEY_MSG,
                    "ZYRAX recovered from a temporary Screen Helper hitch, Sir."
                )
            }
        }
    }

    private fun runSuspendBridgeAction(
        methodName: String,
        appCtx: Context,
        timeoutMs: Long = 10_000L,
        block: suspend () -> ScreenActionResult
    ): ScreenActionResult {
        return runCatching {
            runBlocking(Dispatchers.Default) {
                withTimeoutOrNull(timeoutMs) {
                    block()
                } ?: ScreenActionResult(
                    false,
                    "That screen step timed out safely so ZYRAX Screen Helper stays responsive, Sir."
                )
            }
        }.getOrElse { err ->
            AccessibilityDiagnostics.recordNonFatalError("Bridge[$methodName]", err, appCtx)
            ScreenActionResult(false, "ZYRAX recovered from a temporary Screen Helper hitch, Sir.")
        }
    }

    private fun buildHealthBundle(appCtx: Context, svc: JarvisAccessibilityService?): Bundle {
        val snap = AccessibilityDiagnostics.refreshAndEvaluate(appCtx, svc)
        val connected = svc != null && JarvisAccessibilityService.isConnected.value
        val events = ArrayList(AccessibilityDiagnostics.recentEvents.value)
        return Bundle().apply {
            putBoolean(JarvisA11yBridgeContract.KEY_CONNECTED, connected)
            putString(JarvisA11yBridgeContract.KEY_STATE_NAME, snap.state.name)
            putString(JarvisA11yBridgeContract.KEY_DETAIL, snap.detail)
            putString(JarvisA11yBridgeContract.KEY_LAST_FAILURE, snap.lastFailure)
            putString(JarvisA11yBridgeContract.KEY_ACTIVE_PKG, snap.activePackage)
            putStringArrayList(JarvisA11yBridgeContract.KEY_RECENT_EVENTS, events)
        }
    }

    private fun disconnectedResult(): ScreenActionResult =
        ScreenActionResult(false, "ZYRAX Screen Helper isn't connected right now, Sir.")
}
