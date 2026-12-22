package com.example.assistant

import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import com.example.data.remote.WebKnowledgeClient
import com.example.security.SecureCredentialStore
import com.example.voice.JarvisFloatingOrbService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SystemIntentKind {
    OPEN_APP,
    CALL_DIAL,
    SEND_SMS,
    SEND_EMAIL,
    SET_ALARM,
    SET_TIMER,
    ADD_CALENDAR_EVENT,
    WEB_SEARCH,
    WEB_LOOKUP,
    PLATFORM_SEARCH,
    OPEN_URL,
    OPEN_UNKNOWN_WEBSITE,
    OPEN_MAPS,
    PLAY_YOUTUBE,
    OPEN_CAMERA,
    OPEN_VIDEO_CAMERA,
    MEDIA_CONTROL,
    OPEN_SETTINGS,
    APP_SETTINGS,
    TYPE_TEXT,
    TAP_TEXT,
    SCROLL_SCREEN,
    GLOBAL_NAV,
    READ_SCREEN,
    GUIDE_SCREEN,
    SIGNUP_ASSIST,
    SIGNIN_ASSIST,
    FLOATING_ORB,
    DEVICE_STATUS,
    TIME_DATE,
    SWITCH_ACTIVITY_MARKETING,
    SWITCH_ACTIVITY_ASSISTANT,
    ENABLE_ALL_MODES,
    NAVIGATE_SECTION,
    TEXT_CONTACT,
    SOCIAL_ACTION,
    STUDY_DEVICE,
    VISUAL_FEEDBACK_TOGGLE,
    CLICK_NODE_INDEX,
    SEARCH_IN_APP,
    VERIFY_VOICE,
    DAILY_BRIEFING,
    AUTONOMOUS_TASK,
    SWITCH_TO_MINI_ORB,
    OPEN_FULL_APP,
    ORB_CONTROL,
    MUTE_MIC,
    INSTALL_APP,
    READ_NOTIFICATIONS,
    MEDIA_PLAY_SEARCH,
    NEWS_RESEARCH,
    PRESS_KEY,
    DEVICE_POWER,
    UNLOCK_DEVICE,
    SCHEDULE_TASK,
    LIST_AUTOMATIONS,
    CANCEL_AUTOMATION,
    DEVICE_SETTING_CONTROL,
    MULTI_TOUCH,
    FREE_ROAM_SCROLL,
    DELEGATE_CAPABILITY,
    PASTE_TEXT,
    COPY_TEXT,
    EDIT_TEXT_ACTION,
    LONG_PRESS_TEXT,
    DOUBLE_TAP_TEXT,
    SCROLL_TO_TEXT,
    SCROLL_REGION,
    PERFORM_GESTURE,
    DRAG_DROP,
    SLIDER_SCRUB,
    TRIPLE_TAP_TEXT,
    QUICK_SETTINGS_TILE,
    FIND_PERSON,
    MUSIC_RECOMMEND,
    MUSIC_CHANGE_SOURCE,
    SHARE_TO_APP,
    PRIVATE_API,
    ENTER_PIN,
    TAP_AT,
    SWIPE_COORDS,
    UI_WAIT,
    SCREEN_INTEL,
    CLIPBOARD_ACTION,
    SAVE_MACRO,
    RUN_MACRO,
    LIST_MACROS,
    VISION_SCAN,
    FLASHLIGHT_CONTROL,
    COGNITIVE_MODE,
    SYSTEM_DIAGNOSTICS,
    COUNCIL_DEBATE,
    DEEP_RESEARCH,
    BINAURAL_SYNTH,
    INTERPRETER,
    GENERATE_QR,
    GPS_LOCATION,
    CALL_CONTROL,
    HISTORY_RECALL,
    SCAN_MODELS,
    OMNI_CORE,
    DELETE_MESSAGE,
    REPLY_NOTIFICATION
}

data class ParsedSystemCommand(
    val kind: SystemIntentKind,
    val primaryArg: String = "",
    val secondaryArg: String = "",
    val hour: Int? = null,
    val minute: Int? = null,
    val durationSeconds: Int? = null
)

data class InstalledAppSummary(
    val appName: String,
    val packageName: String
)

data class SystemExecutionResult(
    val handled: Boolean,
    val replyText: String,
    val actionLabel: String,
    val launchedTarget: Boolean = false
)

object JarvisSystemAssistant {

    private val actionTagRegex = Regex(
        "\\[\\s*ACTION\\s*:\\s*([A-Za-z_]+)(?:\\s*\\|\\s*([^\\]]*))?\\s*\\]",
        RegexOption.IGNORE_CASE
    )

    private val hudTitleTagRegex = Regex(
        "\\[\\s*HUD_TITLE\\s*:\\s*([^\\]]+)\\s*\\]",
        RegexOption.IGNORE_CASE
    )

    fun extractHudTitleAndClean(rawReply: String): Pair<String, String?> {
        val lastMatch = hudTitleTagRegex.findAll(rawReply).lastOrNull()
        val hudTitle = lastMatch?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        val stripped = rawReply.replace(hudTitleTagRegex, "").replace(Regex("\\n{3,}"), "\n\n").trim()
        return stripped to hudTitle
    }

    private val deviceSettingKeywords = setOf(
        "wifi", "wi-fi", "bluetooth", "display", "brightness", "sound", "volume",
        "battery", "battery saver", "location", "gps", "assistant", "security", "privacy",
        "accessibility", "overlay", "storage", "apps", "all apps", "notifications",
        "date", "time", "language", "developer", "network", "mobile data", "internet",
        "general", "system", "device", "nfc", "vpn", "cast", "hotspot", "tethering",
        "accounts", "keyboard", "about", "about phone", "dark theme", "dark mode",
        "night display", "airplane", "airplane mode", "flight mode", "auto rotate",
        "auto-rotate", "do not disturb", "dnd", "flashlight", "torch",
        "mobile hotspot", "battery saver", "ringer", "vibrate"
    )

    private val platformKeys = setOf(
        "youtube", "yt", "google", "reddit", "x", "twitter", "tiktok", "instagram",
        "github", "wikipedia", "wiki", "amazon", "play store", "google play",
        "binance", "tradingview", "duckduckgo", "facebook", "linkedin", "snapchat", "threads"
    )

    private val messagingPlatformNames = mapOf(
        "whatsapp" to "WhatsApp",
        "whats app" to "WhatsApp",
        "snapchat" to "Snapchat",
        "snap" to "Snapchat",
        "instagram" to "Instagram",
        "insta" to "Instagram",
        "ig" to "Instagram",
        "telegram" to "Telegram",
        "messenger" to "Messenger",
        "facebook messenger" to "Messenger",
        "signal" to "Signal",
        "discord" to "Discord",
        "sms" to "Messages",
        "messages" to "Messages"
    )

    private val socialPlatformNames = setOf(
        "instagram", "insta", "ig", "tiktok", "tik tok", "x", "twitter", "reddit",
        "youtube", "yt", "facebook", "fb", "linkedin", "snapchat", "snap", "threads"
    )

    val websiteDirectory = mapOf(
        "google" to "https://www.google.com",
        "youtube" to "https://www.youtube.com",
        "gmail" to "https://mail.google.com",
        "reddit" to "https://www.reddit.com",
        "github" to "https://github.com",
        "instagram" to "https://www.instagram.com",
        "x" to "https://x.com",
        "twitter" to "https://x.com",
        "tiktok" to "https://www.tiktok.com",
        "facebook" to "https://www.facebook.com",
        "linkedin" to "https://www.linkedin.com",
        "wikipedia" to "https://www.wikipedia.org",
        "amazon" to "https://www.amazon.com",
        "chatgpt" to "https://chatgpt.com",
        "openai" to "https://platform.openai.com",
        "claude" to "https://claude.ai",
        "perplexity" to "https://www.perplexity.ai",
        "tradingview" to "https://www.tradingview.com",
        "deriv" to "https://app.deriv.com",
        "binance" to "https://www.binance.com",
        "coinbase" to "https://www.coinbase.com",
        "bybit" to "https://www.bybit.com",
        "exness" to "https://www.exness.com",
        "xm" to "https://www.xm.com",
        "pocket option" to "https://pocketoption.com",
        "quotex" to "https://qxbroker.com",
        "olymp trade" to "https://olymptrade.com",
        "investing" to "https://www.investing.com",
        "yahoo finance" to "https://finance.yahoo.com",
        "netflix" to "https://www.netflix.com",
        "spotify" to "https://open.spotify.com",
        "canva" to "https://www.canva.com"
    )

    private val signupUrls = mapOf(
        "reddit" to "https://www.reddit.com/register/",
        "github" to "https://github.com/signup",
        "instagram" to "https://www.instagram.com/accounts/emailsignup/",
        "x" to "https://x.com/i/flow/signup",
        "twitter" to "https://x.com/i/flow/signup",
        "tiktok" to "https://www.tiktok.com/signup",
        "facebook" to "https://www.facebook.com/r.php",
        "linkedin" to "https://www.linkedin.com/signup",
        "tradingview" to "https://www.tradingview.com/accounts/signin/#signup",
        "binance" to "https://accounts.binance.com/en/register",
        "deriv" to "https://deriv.com/signup/",
        "exness" to "https://my.exness.com/accounts/sign-up",
        "amazon" to "https://www.amazon.com/ap/register",
        "google" to "https://accounts.google.com/signup"
    )

    private val signinUrls = mapOf(
        "reddit" to "https://www.reddit.com/login/",
        "github" to "https://github.com/login",
        "instagram" to "https://www.instagram.com/accounts/login/",
        "x" to "https://x.com/i/flow/login",
        "twitter" to "https://x.com/i/flow/login",
        "facebook" to "https://www.facebook.com/login/",
        "linkedin" to "https://www.linkedin.com/login",
        "tradingview" to "https://www.tradingview.com/accounts/signin/",
        "binance" to "https://accounts.binance.com/en/login",
        "deriv" to "https://oauth.deriv.com/oauth2/authorize?app_id=16929",
        "exness" to "https://my.exness.com/accounts/sign-in",
        "google" to "https://accounts.google.com/"
    )

    private val knownAppAliases: Map<String, List<String>> = mapOf(
        "youtube" to listOf("com.google.android.youtube"),
        "yt" to listOf("com.google.android.youtube"),
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "chrome" to listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "org.chromium.chrome"),
        "google chrome" to listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "org.chromium.chrome"),
        "browser" to listOf("com.android.chrome", "org.mozilla.firefox", "com.sec.android.app.sbrowser", "com.android.browser"),
        "gmail" to listOf("com.google.android.gm"),
        "mail" to listOf("com.google.android.gm"),
        "email" to listOf("com.google.android.gm"),
        "maps" to listOf("com.google.android.apps.maps"),
        "google maps" to listOf("com.google.android.apps.maps"),
        "spotify" to listOf("com.spotify.music"),
        "telegram" to listOf("org.telegram.messenger"),
        "instagram" to listOf("com.instagram.android"),
        "insta" to listOf("com.instagram.android"),
        "ig" to listOf("com.instagram.android"),
        "snapchat" to listOf("com.snapchat.android"),
        "snap" to listOf("com.snapchat.android"),
        "messenger" to listOf("com.facebook.orca"),
        "discord" to listOf("com.discord"),
        "signal" to listOf("org.thoughtcrime.securesms"),
        "threads" to listOf("com.instagram.barcelona"),
        "pinterest" to listOf("com.pinterest"),
        "twitch" to listOf("tv.twitch.android.app"),
        "netflix" to listOf("com.netflix.mediaclient"),
        "facebook" to listOf("com.facebook.katana"),
        "x" to listOf("com.twitter.android"),
        "twitter" to listOf("com.twitter.android"),
        "tiktok" to listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill"),
        "reddit" to listOf("com.reddit.frontpage"),
        "binance" to listOf("com.binance.dev"),
        "deriv" to listOf("com.deriv.app", "com.deriv.trader"),
        "metatrader 5" to listOf("net.metaquotes.metatrader5"),
        "mt5" to listOf("net.metaquotes.metatrader5"),
        "metatrader 4" to listOf("net.metaquotes.metatrader4"),
        "mt4" to listOf("net.metaquotes.metatrader4"),
        "metatrader" to listOf("net.metaquotes.metatrader5", "net.metaquotes.metatrader4"),
        "tradingview" to listOf("com.tradingview.tradingviewapp"),
        "play store" to listOf("com.android.vending"),
        "google play" to listOf("com.android.vending"),
        "calculator" to listOf("com.google.android.calculator", "com.android.calculator2", "com.sec.android.app.popupcalculator"),
        "calendar" to listOf("com.google.android.calendar", "com.android.calendar"),
        "clock" to listOf("com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage"),
        "contacts" to listOf("com.google.android.contacts", "com.android.contacts"),
        "messages" to listOf("com.google.android.apps.messaging", "com.android.messaging"),
        "phone" to listOf("com.google.android.dialer", "com.android.dialer"),
        "dialer" to listOf("com.google.android.dialer", "com.android.dialer"),
        "photos" to listOf("com.google.android.apps.photos"),
        "gallery" to listOf("com.google.android.apps.photos", "com.sec.android.gallery3d"),
        "files" to listOf("com.google.android.documentsui", "com.google.android.apps.nbu.files"),
        "notes" to listOf("com.google.android.keep"),
        "keep" to listOf("com.google.android.keep"),
        "drive" to listOf("com.google.android.apps.docs"),
        "settings" to listOf("com.android.settings")
    )

    private val internalSectionKeywords = setOf(
        "home", "dashboard", "zyrax", "chat", "credentials", "vault", "plugin", "history", "activity",
        "vision", "vision eyes", "ar vision", "scanner", "neural hub", "command center",
        "hyper lab", "hyper_lab", "quant", "crypto", "binaural", "memory graph", "memory_graph", "constellation", "memories",
        "omni core", "omni_core", "omnicore", "108", "trade journal", "app firewall", "phishing scanner", "pkce"
    )

    fun extractDirectUrlOrDomain(raw: String): String? {
        val urlRegex = Regex(
            "(https?://[^\\s]+|(?:www\\.)?[a-zA-Z0-9-]+(?:\\.[a-zA-Z0-9-]+)*\\.(?:com|org|net|io|ai|co|dev|app|xyz|me|uk|us|ca|eu|ng|za|ke|info|biz|tv|gg)(?:/[^\\s]*)?)",
            RegexOption.IGNORE_CASE
        )
        val found = urlRegex.find(raw.trim())?.value?.trim()?.trimEnd('.', ',', ';', ')', ']') ?: return null
        val candidate = if (found.startsWith("http://", ignoreCase = true) || found.startsWith("https://", ignoreCase = true)) {
            found
        } else {
            "https://$found"
        }
        return WebKnowledgeClient.sanitizePublicHttpUrl(candidate)
    }

    private val compoundActionLeadRegex = Regex(
        "^(?:please\\s+|can\\s+you\\s+|could\\s+you\\s+|would\\s+you\\s+|finally\\s+|next\\s+|also\\s+)?(?:open|launch|start|run|go\\s+to|go\\s+back|go\\s+home|visit|sign|log|fill|autofill|auto-fill|enter|use|type|write|paste|copy|clear|erase|cut|select|search|find|look\\s+(?:up|for)|locate|tap|tapp|tab|top|touch|hit|push|choose|pick|click|press|long\\s+press|double\\s+tap|triple\\s+tap|triple\\s+click|hold|drag|fling|flick|pull|scrub|slide|rotate|two[- ]?finger|three[- ]?finger|four[- ]?finger|five[- ]?finger|multi[- ]?finger|multi[- ]?point|chord|one[- ]?finger|arc\\s+swipe|edge\\s+swipe|swipe\\s+from|draw|scroll|pan|swipe|zoom|pinch|wait|pause|guide|read|set|adjust|enable|disable|toggle|turn|show|close|shut|exit|hide|minimize|like|love|repost|retweet|share|save|bookmark|follow|subscribe|next|text|message|dm|reply|call|dial|ring|answer|pick\\s+up|accept|decline|reject|hang\\s+up|end\\s+(?:the\\s+)?call|speakerphone|mute|unmute|video\\s+call|voice\\s+call|send\\s+(?:a\\s+)?(?:text|message|dm)|send|post|forward|study|check|verify|scan|track|repeat|remind|schedule|translate|research|generate|create|screenshot|screen\\s+shot|screen\\s+capture|take\\s+(?:a\\s+)?screenshot|capture\\s+(?:the\\s+)?(?:screen|screenshot)|snap\\s+(?:a\\s+)?(?:screen|screenshot)|grab\\s+(?:a\\s+)?screenshot|rapid\\s+tap)\\b",
        RegexOption.IGNORE_CASE
    )

    private val conversationalLeadRegex = Regex(
        "^(?:hey\\s+can\\s+you|yo\\s+can\\s+you|can\\s+you\\s+please|can\\s+you|could\\s+you\\s+kindly|could\\s+you\\s+please|could\\s+you|would\\s+you\\s+mind|would\\s+you\\s+please|would\\s+you|will\\s+you\\s+please|will\\s+you|please\\s+go\\s+ahead\\s+and|go\\s+ahead\\s+and|help\\s+me\\s+to|help\\s+me|i\\s+need\\s+you\\s+to|i\\s+want\\s+you\\s+to|kindly|please\\s+just|quickly|just)\\s+",
        RegexOption.IGNORE_CASE
    )

    private val conversationalTailRegex = Regex(
        "\\s+(?:for\\s+me(?:\\s+right\\s+now|\\s+now|\\s+please)?|right\\s+now|right\\s+away|please|quickly|asap)$",
        RegexOption.IGNORE_CASE
    )

    internal fun normalizeConversationalCommand(input: String): String {
        var cur = input.trim()
        // Peel up to 2 conversational request wrappers (e.g. "could you please take a screenshot for me")
        repeat(2) {
            val m = conversationalLeadRegex.find(cur) ?: return@repeat
            val candidate = cur.substring(m.range.last + 1).trim()
            if (candidate.isNotBlank()) cur = candidate
        }
        val tailMatch = conversationalTailRegex.find(cur)
        if (tailMatch != null) {
            val trimmedTail = cur.substring(0, tailMatch.range.first).trim()
            if (trimmedTail.isNotBlank()) cur = trimmedTail
        }
        return cur
    }

    private val browserTargetNames = setOf("chrome", "google chrome", "browser", "internet")

    fun parseCommands(rawPrompt: String): List<ParsedSystemCommand> {
        val rawTrimmed = rawPrompt.trim()
        if (rawTrimmed.isBlank()) return emptyList()
        val wakeEval = com.example.voice.ContextualWakeDetector.evaluate(rawTrimmed, inActiveConversation = true)
        val afterWake = if (wakeEval.intent == com.example.voice.WakeIntent.DIRECT_WAKE && wakeEval.remainder.isNotBlank()) {
            wakeEval.remainder
        } else {
            rawTrimmed
        }
        val rawNormalized = normalizeConversationalCommand(afterWake)
        val repaired = ZyraxReliabilityCore.repairVoiceCommand(rawNormalized).repaired.ifBlank { rawNormalized }
        val trimmed = ZyraxConversationBrain.expandCommandHeadOnly(repaired).ifBlank { repaired }
        if (trimmed.isBlank()) return emptyList()
        val trimmedLower = trimmed.lowercase(Locale.US).replace(Regex("[!?.,]+$"), "").trim()

        // Preserve compound phrases inside routine definitions & scheduled automations before splitting on "and"
        parseFuturisticMacroOrIntelCommand(trimmed, trimmedLower)?.takeIf {
            it.kind == SystemIntentKind.SAVE_MACRO
        }?.let { return listOf(it) }
        ScheduledAutomationEngine.parseScheduleCommand(trimmed)?.let { spec ->
            return listOf(
                ParsedSystemCommand(
                    kind = SystemIntentKind.SCHEDULE_TASK,
                    primaryArg = "${spec.triggerAtMs}|${spec.repeatDaily}|${spec.title}",
                    secondaryArg = spec.commandPrompt
                )
            )
        }

        val separatorRegex = Regex(
            "(?:\\s*,\\s*(?:and\\s+)?then\\s+|\\s*,\\s*(?:after\\s+that|next|finally|also)\\s+|\\s+(?:after\\s+that|and\\s+then|before\\s+that|then|next|finally)\\s+|\\s*;\\s*|\\s*,\\s+and\\s+|\\s+and\\s+|\\s+also\\s+(?=(?:open|launch|check|tap|click|send|text|call|answer|decline|hang|set|turn|enable|disable|swipe|pinch|zoom|rotate|draw|search|scan|repeat|track|save|translate|research|generate)\\b)|\\s+(?:ant|end)\\s+(?=(?:please\\s+|then\\s+)?(?:open|launch|start|check|view|show|inspect|search|look|go|tap|tapp|tab|click|press|type|write|enter|input|paste|copy|screenshot|screen\\s+shot|capture|take|snap|share|send|post|scroll|read|guide|fill|sign|close|back|home|ask|call|answer|decline|hang|verify|text|message|dm|reply|unlock|set|turn|toggle|enable|disable|mute|unmute|swipe|pinch|zoom|rotate|drag|draw|scan|repeat|track|save)\\b)|\\s*&\\s*|\\s*,\\s+(?=(?:please\\s+|then\\s+)?(?:open|launch|start|check|view|show|inspect|search|look|go|tap|tapp|tab|click|press|type|write|enter|input|paste|copy|screenshot|screen\\s+shot|capture|take\\s+(?:a\\s+)?screenshot|snap|share|send|post|scroll|read|guide|fill|sign|close|back|home|ask|call|answer|decline|hang|verify|text|message|dm|reply|unlock|set|turn|toggle|enable|disable|mute|unmute|swipe|pinch|zoom|rotate|drag|draw|scan|repeat|track|save|remind|schedule|translate|research|generate)\\b))",
            RegexOption.IGNORE_CASE
        )
        val rawSegments = trimmed.split(separatorRegex).map { it.trim() }.filter { it.isNotBlank() }
        if (rawSegments.size in 2..12 && rawSegments.all { compoundActionLeadRegex.containsMatchIn(it) }) {
            var activeMessagingPlatform: String? = null
            var activeSocialPlatform: String? = null
            var activeBrowser = false
            var activeOpenedApp: String? = null
            var hasScreenshotStep = false
            val parsedList = mutableListOf<ParsedSystemCommand>()
            var consumedAllSegments = false

            for ((idx, seg) in rawSegments.withIndex()) {
                val prevParsed = parsedList.lastOrNull()
                if (prevParsed?.kind == SystemIntentKind.FIND_PERSON && prevParsed.secondaryArg.isBlank()) {
                    val tailFollowUp = rawSegments.subList(idx, rawSegments.size).joinToString(" and ").trim()
                    parsedList[parsedList.lastIndex] = prevParsed.copy(secondaryArg = tailFollowUp)
                    consumedAllSegments = true
                    break
                }

                val segLower = seg.lowercase(Locale.US)
                val parsed = parseCommandWithContext(
                    seg = seg,
                    segLower = segLower,
                    inheritedMessagingPlatform = activeMessagingPlatform,
                    inheritedSocialPlatform = activeSocialPlatform,
                    inheritedBrowser = activeBrowser,
                    inheritedApp = activeOpenedApp,
                    hasPriorScreenshot = hasScreenshotStep
                ) ?: break

                when (parsed.kind) {
                    SystemIntentKind.OPEN_APP -> {
                        val appLower = parsed.primaryArg.lowercase(Locale.US).trim()
                        activeOpenedApp = parsed.primaryArg
                        if (appLower in browserTargetNames) {
                            activeBrowser = true
                        }
                        messagingPlatformNames[appLower]?.let { activeMessagingPlatform = it }
                        if (appLower in socialPlatformNames) {
                            activeSocialPlatform = canonicalSocialPlatformName(appLower)
                        }
                    }
                    SystemIntentKind.GLOBAL_NAV -> {
                        if (parsed.primaryArg == "screenshot") {
                            hasScreenshotStep = true
                        }
                    }
                    else -> Unit
                }
                parsedList.add(parsed)
            }

            if (consumedAllSegments || parsedList.size == rawSegments.size) {
                // Propagate context & collapse redundant prefix OPEN_APP steps when the next action opens the target directly
                val refined = mutableListOf<ParsedSystemCommand>()
                var pendingSiteTarget: String? = null
                for (cmd in parsedList) {
                    when (cmd.kind) {
                        SystemIntentKind.OPEN_APP -> {
                            val argLower = cmd.primaryArg.lowercase(Locale.US)
                            if (argLower !in browserTargetNames) {
                                pendingSiteTarget = cmd.primaryArg
                            }
                            refined.add(cmd)
                        }
                        SystemIntentKind.SIGNIN_ASSIST, SystemIntentKind.SIGNUP_ASSIST -> {
                            val targetArg = cmd.primaryArg.lowercase(Locale.US)
                            val carried = if ((targetArg.isBlank() || targetArg == "autofill") && pendingSiteTarget != null) {
                                pendingSiteTarget
                            } else cmd.primaryArg
                            refined.add(cmd.copy(primaryArg = carried))
                        }
                        SystemIntentKind.TEXT_CONTACT -> {
                            val prev = refined.lastOrNull()
                            if (prev?.kind == SystemIntentKind.OPEN_APP) {
                                val prevPlat = messagingPlatformNames[prev.primaryArg.lowercase(Locale.US)]
                                    ?: prev.primaryArg
                                if (prevPlat.equals(cmd.primaryArg, ignoreCase = true)) {
                                    refined.removeAt(refined.lastIndex)
                                }
                            }
                            refined.add(cmd)
                        }
                        SystemIntentKind.FIND_PERSON -> {
                            val targetPlat = cmd.primaryArg.substringBefore('|', "").trim()
                            val prev = refined.lastOrNull()
                            if (targetPlat.isNotBlank() && prev?.kind == SystemIntentKind.OPEN_APP) {
                                val prevPlat = messagingPlatformNames[prev.primaryArg.lowercase(Locale.US)]
                                    ?: prev.primaryArg
                                if (prevPlat.equals(targetPlat, ignoreCase = true)) {
                                    refined.removeAt(refined.lastIndex)
                                }
                            }
                            refined.add(cmd)
                        }
                        SystemIntentKind.OPEN_URL, SystemIntentKind.OPEN_UNKNOWN_WEBSITE, SystemIntentKind.WEB_SEARCH -> {
                            val prev = refined.lastOrNull()
                            if (prev?.kind == SystemIntentKind.OPEN_APP &&
                                prev.primaryArg.lowercase(Locale.US) in browserTargetNames
                            ) {
                                refined.removeAt(refined.lastIndex)
                            }
                            refined.add(cmd)
                        }
                        SystemIntentKind.SOCIAL_ACTION -> {
                            val prev = refined.lastOrNull()
                            if (prev?.kind == SystemIntentKind.OPEN_APP) {
                                val socialName = canonicalSocialPlatformName(prev.primaryArg.lowercase(Locale.US))
                                if (cmd.secondaryArg.isBlank() || socialName.equals(cmd.secondaryArg, ignoreCase = true)) {
                                    refined.removeAt(refined.lastIndex)
                                    refined.add(cmd.copy(secondaryArg = socialName))
                                } else {
                                    refined.add(cmd)
                                }
                            } else {
                                refined.add(cmd)
                            }
                        }
                        SystemIntentKind.GLOBAL_NAV -> {
                            val prev = refined.lastOrNull()
                            if (cmd.primaryArg == "screenshot" &&
                                prev?.kind == SystemIntentKind.GLOBAL_NAV &&
                                prev.primaryArg == "quick_settings"
                            ) {
                                refined.removeAt(refined.lastIndex)
                            }
                            refined.add(cmd)
                        }
                        else -> refined.add(cmd)
                    }
                }
                return refined
            }
        }

        return listOfNotNull(parseCommand(trimmed))
    }

    private fun parseCommandWithContext(
        seg: String,
        segLower: String,
        inheritedMessagingPlatform: String?,
        inheritedSocialPlatform: String?,
        inheritedBrowser: Boolean,
        inheritedApp: String?,
        hasPriorScreenshot: Boolean = false
    ): ParsedSystemCommand? {
        val shareToAppMatch = Regex(
            "^(?:please\\s+)?(?:send|share|post|forward)(?:\\s+(?:it|this|that|screenshot|image))?\\s+(?:to|on|via|in)\\s+(telegram|whatsapp|whats\\s+app|discord|slack|instagram|snapchat|gmail|messages|sms)(?:\\s+(?:saying|with\\s+caption|:)\\s+(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(seg)
        if (shareToAppMatch != null && (hasPriorScreenshot || segLower.contains("share ") || segLower.contains("send to ") || segLower.contains("send it to "))) {
            val rawPlat = shareToAppMatch.groupValues[1].trim().lowercase(Locale.US)
            val canonical = messagingPlatformNames[rawPlat] ?: rawPlat.replaceFirstChar { it.uppercase() }
            return ParsedSystemCommand(
                SystemIntentKind.SHARE_TO_APP,
                canonical,
                shareToAppMatch.groupValues[2].trim()
            )
        }

        parseCommand(seg)?.let { direct ->
            if (direct.kind == SystemIntentKind.SOCIAL_ACTION && direct.secondaryArg.isBlank() && !inheritedSocialPlatform.isNullOrBlank()) {
                return direct.copy(secondaryArg = inheritedSocialPlatform)
            }
            if (direct.kind == SystemIntentKind.TEXT_CONTACT && !inheritedMessagingPlatform.isNullOrBlank() &&
                (direct.primaryArg.isBlank() || direct.primaryArg == "Messages") &&
                !segLower.contains("sms") && !segLower.contains("messages")
            ) {
                return direct.copy(primaryArg = inheritedMessagingPlatform)
            }
            if (direct.kind == SystemIntentKind.FIND_PERSON) {
                val existingPlat = direct.primaryArg.substringBefore('|', "").trim()
                val personName = direct.primaryArg.substringAfter('|', "").trim()
                val inheritedPlatform = inheritedMessagingPlatform ?: inheritedSocialPlatform ?: inheritedApp
                if (existingPlat.isBlank() && !inheritedPlatform.isNullOrBlank() && !inheritedBrowser) {
                    return direct.copy(primaryArg = "${inheritedPlatform.trim()}|$personName")
                }
            }
            return direct
        }

        if (inheritedMessagingPlatform != null) {
            parseTextContactCommand(seg, defaultPlatform = inheritedMessagingPlatform)?.let { return it }
        }

        val inheritedPlatform = inheritedMessagingPlatform ?: inheritedSocialPlatform ?: inheritedApp
        if (!inheritedBrowser) {
            parseFindPersonCommand(seg, segLower, defaultPlatform = inheritedPlatform)?.let { return it }
        }

        // Handle "search [for] <query>" right after "open <app/chrome>"
        val genericSearch = Regex(
            "^(?:please\\s+)?(?:search(?:\\s+for)?|look\\s+up|find)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).find(seg)?.groupValues?.get(1)?.trim()
        if (!genericSearch.isNullOrBlank()) {
            val appLower = inheritedApp?.lowercase(Locale.US).orEmpty()
            return when {
                inheritedBrowser -> ParsedSystemCommand(SystemIntentKind.WEB_SEARCH, genericSearch)
                appLower in platformKeys -> ParsedSystemCommand(SystemIntentKind.PLATFORM_SEARCH, appLower, genericSearch)
                !inheritedApp.isNullOrBlank() -> ParsedSystemCommand(SystemIntentKind.SEARCH_IN_APP, genericSearch)
                else -> ParsedSystemCommand(SystemIntentKind.WEB_SEARCH, genericSearch)
            }
        }

        // Handle "scroll <app>" right after "open <app>"
        if (segLower.startsWith("scroll ") && inheritedSocialPlatform != null) {
            val dir = if (segLower.contains("up")) "scroll_up" else "scroll_down"
            return ParsedSystemCommand(SystemIntentKind.SOCIAL_ACTION, dir, inheritedSocialPlatform)
        }

        return null
    }

    private fun canonicalSocialPlatformName(lowerName: String): String = when (lowerName.trim()) {
        "insta", "ig", "instagram" -> "Instagram"
        "tiktok", "tik tok" -> "TikTok"
        "youtube", "yt" -> "YouTube"
        "snap", "snapchat" -> "Snapchat"
        "fb", "facebook" -> "Facebook"
        "twitter", "x" -> "X"
        "linkedin" -> "LinkedIn"
        else -> lowerName.trim().replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
    }

    fun parseCommand(rawPrompt: String): ParsedSystemCommand? {
        val rawTrimmed = rawPrompt.trim()
        if (rawTrimmed.isBlank()) return null
        val wakeEval = com.example.voice.ContextualWakeDetector.evaluate(rawTrimmed, inActiveConversation = true)
        val afterWake = if (wakeEval.intent == com.example.voice.WakeIntent.DIRECT_WAKE && wakeEval.remainder.isNotBlank()) {
            wakeEval.remainder
        } else {
            rawTrimmed
        }
        val rawNormalized = normalizeConversationalCommand(afterWake)
        val repaired = ZyraxReliabilityCore.repairVoiceCommand(rawNormalized).repaired.ifBlank { rawNormalized }
        val trimmed = ZyraxConversationBrain.expandCommandHeadOnly(repaired).ifBlank { repaired }
        val lower = trimmed.lowercase(Locale.US)
            .replace(Regex("[!?.,]+$"), "")
            .trim()

        // 1. Choice activity switching & legacy mode phrase compatibility
        if (
            lower.contains("focus on market") ||
            lower.contains("focus on marketing") ||
            lower.contains("marketing as your choice") ||
            lower.contains("marketing your choice") ||
            lower.contains("marketing mode") ||
            lower.contains("market focus") ||
            lower.contains("markets focus") ||
            lower.contains("prioritize market") ||
            lower.contains("prioritize marketing") ||
            lower.contains("switch to marketing") ||
            lower.contains("switch to market mode")
        ) {
            return ParsedSystemCommand(SystemIntentKind.SWITCH_ACTIVITY_MARKETING)
        }

        if (
            lower.contains("be an assistant") ||
            lower.contains("be a system assistant") ||
            lower.contains("switch to assistant") ||
            lower.contains("system assistant mode") ||
            lower.contains("general assistant") ||
            lower.contains("stop market focus") ||
            lower.contains("stop marketing focus")
        ) {
            return ParsedSystemCommand(SystemIntentKind.SWITCH_ACTIVITY_ASSISTANT)
        }

        if (
            lower.contains("run all modes") ||
            lower.contains("enable all modes") ||
            lower.contains("all modes at the same time") ||
            lower.contains("all modes simultaneously") ||
            lower.contains("activate all modes")
        ) {
            return ParsedSystemCommand(SystemIntentKind.ENABLE_ALL_MODES)
        }

        // 1b. Device Power & Lock/Unlock Voice Controls (explicit + conversational phrasing)
        if (
            lower == "make the device sleep" || lower == "make device sleep" ||
            lower == "make phone sleep" || lower == "make the phone sleep" ||
            lower == "put phone to sleep" || lower == "put the phone to sleep" ||
            lower == "put device to sleep" || lower == "put the device to sleep" ||
            lower == "sleep device" || lower == "sleep the device" ||
            lower == "sleep phone" || lower == "sleep my phone" || lower == "sleep the phone" ||
            lower == "turn off screen" || lower == "turn off the screen" ||
            lower == "lock screen" || lower == "lock my screen" || lower == "lock the screen" ||
            lower == "lock phone" || lower == "lock my phone" || lower == "lock the phone" ||
            lower == "lock device" || lower == "lock the device" || lower == "lock it" ||
            lower == "lock it up" || lower == "secure the phone" ||
            lower.contains("i'm done using my phone") || lower.contains("done with my phone") ||
            lower.contains("put this phone to sleep") || lower.contains("can you lock the") ||
            lower.contains("can you lock my")
        ) {
            return ParsedSystemCommand(SystemIntentKind.DEVICE_POWER, "sleep")
        }
        if (
            lower == "shut down" || lower == "shutdown" ||
            lower == "shut down phone" || lower == "shut down my phone" || lower == "shut down the phone" ||
            lower == "shut down device" || lower == "shut down the device" || lower == "shutdown device" ||
            lower == "shutdown phone" || lower == "power off" || lower == "power off phone" ||
            lower == "power off the phone" || lower == "power off device" || lower == "power off the device" ||
            lower == "turn off phone" || lower == "turn off my phone" || lower == "turn off the phone" ||
            lower == "turn off device" || lower == "turn off the device"
        ) {
            return ParsedSystemCommand(SystemIntentKind.DEVICE_POWER, "shutdown")
        }
        if (
            lower == "restart" || lower == "reboot" ||
            lower == "restart phone" || lower == "restart my phone" || lower == "restart the phone" ||
            lower == "restart device" || lower == "restart the device" || lower == "restart my device" ||
            lower == "reboot phone" || lower == "reboot my phone" || lower == "reboot the phone" ||
            lower == "reboot device" || lower == "reboot the device"
        ) {
            return ParsedSystemCommand(SystemIntentKind.DEVICE_POWER, "restart")
        }
        if (
            lower == "unlock" || lower == "unlock device" || lower == "unlock the device" ||
            lower == "unlock my device" || lower == "unlock phone" || lower == "unlock my phone" ||
            lower == "unlock the phone" || lower == "unlock screen" || lower == "unlock my screen" ||
            lower == "open the device" || lower == "open my device" || lower == "open device" ||
            lower == "open the phone" || lower == "open my phone"
        ) {
            return ParsedSystemCommand(SystemIntentKind.UNLOCK_DEVICE, trimmed)
        }

        // 1b. Scheduled Automations & Timed Voice Tasks
        if (
            lower.contains("list automations") || lower.contains("list my automations") ||
            lower.contains("show automations") || lower.contains("show my automations") ||
            lower.contains("what automations") || lower.contains("what tasks are scheduled") ||
            lower.contains("scheduled tasks") || lower.contains("list scheduled") ||
            lower.contains("upcoming tasks") || lower.contains("my schedule")
        ) {
            return ParsedSystemCommand(SystemIntentKind.LIST_AUTOMATIONS, trimmed)
        }
        val cancelAutoMatch = Regex(
            "^(?:please\\s+)?(?:cancel|delete|remove|stop|clear)\\s+(?:my\\s+|the\\s+)?(?:scheduled\\s+)?(?:automation|automations|scheduled task|task)\\s*(.*)$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (cancelAutoMatch != null) {
            return ParsedSystemCommand(
                SystemIntentKind.CANCEL_AUTOMATION,
                cancelAutoMatch.groupValues[1].trim()
            )
        }
        val scheduledSpec = ScheduledAutomationEngine.parseScheduleCommand(trimmed)
        if (scheduledSpec != null) {
            return ParsedSystemCommand(
                kind = SystemIntentKind.SCHEDULE_TASK,
                primaryArg = "${scheduledSpec.triggerAtMs}|${scheduledSpec.repeatDaily}|${scheduledSpec.title}",
                secondaryArg = scheduledSpec.commandPrompt
            )
        }

        // 2. Mode Switching (Full App <-> Mini Orb) & Orb Lifecycle Commands
        if (
            lower.contains("close the orb") || lower.contains("close orb") ||
            lower == "go to sleep" || lower.contains("put orb to sleep") ||
            lower.contains("put the orb to sleep") || lower.contains("orb go to sleep") ||
            lower.contains("close floating orb") ||
            lower.contains("hide floating orb") || lower.contains("turn off floating orb") ||
            lower.contains("close mini orb") || lower.contains("dismiss orb")
        ) {
            return ParsedSystemCommand(SystemIntentKind.ORB_CONTROL, "sleep")
        }
        if (lower == "stay here" || lower == "keep listening" || lower == "stay awake" || lower == "stay open") {
            return ParsedSystemCommand(SystemIntentKind.ORB_CONTROL, "stay_here")
        }
        if (AssistantModePolicy.isOpenFullAppPhrase(lower)) {
            return ParsedSystemCommand(SystemIntentKind.OPEN_FULL_APP)
        }
        if (AssistantModePolicy.isSwitchToMiniOrbPhrase(lower) || lower.contains("floating orb") || lower.contains("mini orb")) {
            return ParsedSystemCommand(SystemIntentKind.SWITCH_TO_MINI_ORB)
        }

        // Mute / Unmute microphone
        if (lower == "mute" || lower == "mute mic" || lower == "mute microphone" || lower == "mute yourself") {
            return ParsedSystemCommand(SystemIntentKind.MUTE_MIC, "mute")
        }
        if (lower == "unmute" || lower == "unmute mic" || lower == "unmute microphone" || lower == "listen again") {
            return ParsedSystemCommand(SystemIntentKind.MUTE_MIC, "unmute")
        }

        // Notifications / Missed calls / "Who texted me?"
        if (
            lower.contains("read my notifications") || lower.contains("check notifications") ||
            lower.contains("check my notifications") ||
            lower.contains("any notifications") || lower.contains("what notifications") ||
            lower.contains("missed call") || lower.contains("who texted me") ||
            lower.contains("who messaged me") || lower.contains("unread messages")
        ) {
            return ParsedSystemCommand(SystemIntentKind.READ_NOTIFICATIONS, trimmed)
        }

        // App Discovery & Install: "download Spotify", "install TradingView", "find ... on Play Store"
        val installMatch = Regex(
            "^(?:please\\s+)?(?:download|install|get)\\s+(?:the\\s+)?(.+?)(?:\\s+app|\\s+on\\s+play\\s+store|\\s+from\\s+play\\s+store)?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (installMatch != null && !lower.contains("update")) {
            val targetApp = installMatch.groupValues[1].trim()
            if (targetApp.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.INSTALL_APP, targetApp)
            }
        }

        // Kenyan, Custom-Timeframe & Global News / Weather / Traffic / Market Research
        parseNewsResearchCommand(trimmed, lower)?.let { return it }

        // 3. Step-by-step screen guidance, futuristic Screen Intelligence, Voice Macros & Clipboard Intelligence
        parseFuturisticMacroOrIntelCommand(trimmed, lower)?.let { return it }

        if (
            lower.contains("guide me") ||
            lower.contains("what should i do on this screen") ||
            lower.contains("what should i do here") ||
            lower.contains("help with this step") ||
            lower.contains("next step on screen") ||
            lower == "next step"
        ) {
            return ParsedSystemCommand(SystemIntentKind.GUIDE_SCREEN, trimmed)
        }

        when {
            lower == "go back" ||
                lower == "go back a page" ||
                lower == "go back one page" ||
                lower == "back one page" ||
                lower == "navigate back" ||
                lower == "press back" ||
                lower == "back a page" ->
                return ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "back")
            lower == "go home" || lower == "go to phone home" || lower == "home screen" || lower == "exit to home" ->
                return ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "home")
            lower == "open recents" || lower == "recent apps" || lower == "show recent apps" || lower == "switch apps" ->
                return ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "recents")
            lower == "open notifications" || lower == "show notifications" || lower == "pull down notifications" ->
                return ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "notifications")
            lower == "close notifications" || lower == "dismiss notifications" || lower == "hide notifications" ->
                return ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "dismiss_notifications")
            lower == "open quick settings" || lower == "show quick settings" || lower == "control center" ||
                lower == "pull down quick settings" || lower == "swipe down quick settings" ->
                return ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "quick_settings")
            lower == "split screen" || lower == "toggle split screen" || lower == "open split screen" || lower == "enter split screen" ->
                return ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "split_screen")
            lower == "lock screen" || lower == "lock my screen" || lower == "lock phone" ->
                return ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "lock_screen")
            isScreenshotPhrase(lower) ->
                return ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "screenshot")
            lower == "open app drawer" || lower == "show all apps" || lower == "all apps" ->
                return ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "all_apps")
            lower.contains("read my screen") || lower.contains("what's on my screen") ||
                lower.contains("what is on my screen") || lower.contains("scan this screen") ->
                return ParsedSystemCommand(SystemIntentKind.READ_SCREEN)
            lower == "scroll down" || lower == "swipe down" || lower == "page down" ->
                return ParsedSystemCommand(SystemIntentKind.SCROLL_SCREEN, "down")
            lower == "scroll up" || lower == "swipe up" || lower == "page up" ->
                return ParsedSystemCommand(SystemIntentKind.SCROLL_SCREEN, "up")
            lower == "swipe left" -> return ParsedSystemCommand(SystemIntentKind.SOCIAL_ACTION, "swipe_left")
            lower == "swipe right" -> return ParsedSystemCommand(SystemIntentKind.SOCIAL_ACTION, "swipe_right")
        }

        // 3a. Multi-Touch, Extended Gestures, Hardware/Quick Settings & Free-Roam Directional Scrolling
        parseMultiTouchCommand(lower)?.let { return it }
        parseExtendedGestureCommand(trimmed, lower)?.let { return it }
        parseHardwareAndQuickSettingsCommand(trimmed, lower)?.let { return it }
        parseScrollRegionCommand(lower)?.let { return it }
        parseFreeRoamScrollCommand(lower)?.let { return it }

        // 3b. Self-Learning, Voice Check, Daily Briefing & Visual Feedback Controls
        if (
            lower.contains("study my device") || lower.contains("study this device") ||
            lower.contains("learn my device") || lower.contains("learn my apps") ||
            lower.contains("scan my device") || lower.contains("scan my phone") ||
            lower.contains("study this app")
        ) {
            return ParsedSystemCommand(SystemIntentKind.STUDY_DEVICE, trimmed)
        }

        if (
            lower.contains("check my voice") || lower.contains("verify my voice") ||
            lower.contains("test my voice") || lower.contains("who is speaking") ||
            lower.contains("voice id check") || lower.contains("i have a flu") ||
            lower.contains("i have the flu") || lower.contains("my voice sounds sick")
        ) {
            return ParsedSystemCommand(SystemIntentKind.VERIFY_VOICE, trimmed)
        }

        if (
            lower.contains("daily briefing") || lower.contains("morning briefing") ||
            lower == "brief me" || lower.contains("what have you learned today")
        ) {
            return ParsedSystemCommand(SystemIntentKind.DAILY_BRIEFING)
        }

        parseVisualFeedbackToggleCommand(lower)?.let { return it }

        // 3c. Cross-Platform Targeted Messaging: "Text Alex hey on WhatsApp" / "Message Sarah on Snapchat saying ..."
        parseTextContactCommand(trimmed)?.let { return it }

        // 3d. Universal Social Media Navigation & Actions: "like", "repost", "scroll TikTok", "open comments", etc.
        parseSocialActionCommand(trimmed, lower)?.let { return it }

        // 3e. Clipboard Paste / Copy / Text Field Editing (Clear, Select All, Cut)
        val pasteMatch = Regex(
            "^(?:please\\s+)?(?:paste(?:\\s+it|\\s+that|\\s+here|\\s+clipboard|\\s+from\\s+clipboard|\\s+text)?|replace\\s+with\\s+clipboard)(?:\\s+(?:in|into|inside|to)\\s+(?:the\\s+)?(.+?)(?:\\s+(?:box|field|bar|area|input))?)?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (pasteMatch != null) {
            val fieldHint = pasteMatch.groupValues[1].trim()
            val mode = if (lower.contains("replace")) "replace" else ""
            return ParsedSystemCommand(SystemIntentKind.PASTE_TEXT, fieldHint, mode)
        }

        val copyExactMatch = Regex(
            "^(?:please\\s+)?copy(?:\\s+(?:this|that|it|the\\s+text|text))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (copyExactMatch != null) {
            return ParsedSystemCommand(SystemIntentKind.COPY_TEXT, "")
        }
        val copyTargetMatch = Regex(
            "^(?:please\\s+)?copy\\s+(?:the\\s+)?(.+)$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (copyTargetMatch != null) {
            val target = copyTargetMatch.groupValues[1].trim()
            val tLower = target.lowercase(Locale.US)
            if (target.isNotBlank() && !tLower.startsWith("trade") && !tLower.startsWith("trading")) {
                return ParsedSystemCommand(SystemIntentKind.COPY_TEXT, target)
            }
        }

        val clearFieldMatch = Regex(
            "^(?:please\\s+)?(?:clear|erase|empty)(?:\\s+(?:the\\s+)?(.+?))?(?:\\s+(?:box|field|bar|input|text))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (clearFieldMatch != null) {
            val rawTarget = clearFieldMatch.groupValues[1].trim()
            val rawLower = rawTarget.lowercase(Locale.US)
            val isSystemClear = rawLower in setOf(
                "cache", "history", "data", "cookies", "storage", "notifications", "notification", "memory", "all"
            ) || rawLower.contains("notification") || rawLower.contains("automation") || rawLower.contains("scheduled")
            if (!isSystemClear && (rawTarget.isBlank() || lower.contains("text") || lower.contains("box") || lower.contains("field") || lower.contains("input") || lower.contains("search") || lower.contains("message"))) {
                return ParsedSystemCommand(SystemIntentKind.EDIT_TEXT_ACTION, "clear", rawTarget)
            }
        }
        val selectAllMatch = Regex(
            "^(?:please\\s+)?select\\s+all(?:\\s+text)?(?:\\s+(?:in|inside)\\s+(?:the\\s+)?(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (selectAllMatch != null) {
            return ParsedSystemCommand(SystemIntentKind.EDIT_TEXT_ACTION, "select_all", selectAllMatch.groupValues[1].trim())
        }
        if (lower == "cut" || lower == "cut text" || lower == "cut this" || lower == "cut that") {
            return ParsedSystemCommand(SystemIntentKind.EDIT_TEXT_ACTION, "cut", "")
        }

        // 3f. Scroll-to-find target & Long-Press / Double-Tap gestures
        val scrollToFindMatch = Regex(
            "^(?:please\\s+)?scroll(?:\\s+down|\\s+up)?\\s+(?:to\\s+find|and\\s+(?:tap|click|open|select)|to)\\s+(?:the\\s+)?[\"']?(.+?)[\"']?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
            ?: Regex(
                "^(?:please\\s+)?(?:find|locate|look\\s+for)\\s+[\"']?(.+?)[\"']?\\s+on\\s+(?:this\\s+|the\\s+)?screen$",
                RegexOption.IGNORE_CASE
            ).find(trimmed)
        if (scrollToFindMatch != null) {
            val target = scrollToFindMatch.groupValues[1].trim()
            if (target.isNotBlank() && target.lowercase(Locale.US) !in setOf("top", "the top", "bottom", "the bottom")) {
                return ParsedSystemCommand(SystemIntentKind.SCROLL_TO_TEXT, target)
            }
        }

        val doubleTapMatch = Regex(
            "^(?:please\\s+)?(?:double[- ]?tap|double[- ]?click)\\s+(?:on\\s+)?(?:the\\s+)?[\"']?(.+?)[\"']?(?:\\s+(?:button|icon|item))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (doubleTapMatch != null) {
            val target = doubleTapMatch.groupValues[1].trim()
            if (target.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.DOUBLE_TAP_TEXT, target)
            }
        }

        val longPressMatch = Regex(
            "^(?:please\\s+)?(?:long[- ]?press|press\\s+and\\s+hold|tap\\s+and\\s+hold|hold|highlight)\\s+(?:on\\s+)?(?:the\\s+)?[\"']?(.+?)[\"']?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (longPressMatch != null) {
            var target = longPressMatch.groupValues[1].trim().trim('"', '\'')
            val rawLower = target.lowercase(Locale.US)
            if (rawLower !in setOf(
                    "message", "the message", "this message", "last message",
                    "latest message", "recent message", "first message"
                )
            ) {
                target = target.replace(Regex("\\s+(?:button|icon|row|item)$", RegexOption.IGNORE_CASE), "").trim()
            }
            val tLower = target.lowercase(Locale.US)
            if (target.isNotBlank() &&
                tLower !in setOf(
                    "on", "up", "my calls", "the phone", "everything",
                    "a second", "second", "a sec", "sec",
                    "a minute", "minute", "a min", "min",
                    "a moment", "a bit", "please", "there",
                    "on a second", "on a minute", "on please", "it"
                ) &&
                !tLower.startsWith("position") &&
                !tLower.startsWith("indicators")
            ) {
                return ParsedSystemCommand(SystemIntentKind.LONG_PRESS_TEXT, target)
            }
        }

        // 4a. Numeric PIN / Passcode / OTP entry on keypads or input boxes
        parseEnterPinCommand(trimmed)?.let { return it }

        // 4. Type / Write text inside active app
        val writeMatch = Regex(
            "^(?:please\\s+)?(?:type|write|enter|input)\\s+[\"']?(.+?)[\"']?(?:\\s+(?:in|into|inside)\\s+(?:the\\s+)?(.+?)(?:\\s+(?:box|field|app))?)?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (writeMatch != null) {
            val payloadText = writeMatch.groupValues[1].trim().trim('"', '\'')
            val targetField = writeMatch.groupValues[2].trim()
            if (payloadText.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.TYPE_TEXT, payloadText, targetField)
            }
        }

        // 5. Press keyboard key OR Tap / Click button / tab on screen (including common ASR homophones: top/tab/tapp/touch/hit)
        val namedKeyMatch = Regex(
            "^(?:please\\s+)?(?:(?:press|hit|tap)\\s+(?:the\\s+)?(enter|return|space|spacebar|backspace|delete|shift)(?:\\s+key)?|(?:press|hit|tap)\\s+(?:the\\s+)?(go|search|send|next|done)\\s+key)$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (namedKeyMatch != null) {
            val matchedKey = (namedKeyMatch.groupValues[1].ifBlank { namedKeyMatch.groupValues[2] }).trim()
            return ParsedSystemCommand(SystemIntentKind.PRESS_KEY, matchedKey)
        }
        val explicitKeyMatch = Regex(
            "^(?:please\\s+)?(?:press|hit|tap)\\s+(?:the\\s+)?[\"']?(.+?)[\"']?\\s+key$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (explicitKeyMatch != null) {
            val keyTarget = explicitKeyMatch.groupValues[1].trim()
            if (keyTarget.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.PRESS_KEY, keyTarget)
            }
        }

        val switchTabMatch = Regex(
            "^(?:please\\s+)?(?:switch\\s+to|select|open|go\\s+to)\\s+(?:the\\s+)?[\"']?(.+?)[\"']?\\s+tab$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (switchTabMatch != null) {
            val tabTarget = switchTabMatch.groupValues[1].trim()
            if (tabTarget.isNotBlank() && tabTarget.lowercase(Locale.US) !in internalSectionKeywords) {
                return ParsedSystemCommand(SystemIntentKind.TAP_TEXT, tabTarget)
            }
        }

        val tapMatch = Regex(
            "^(?:please\\s+)?(?:tap|tapp|tab|click|press|select|touch|hit|push|choose|pick)\\s+(?:on\\s+)?(?:the\\s+)?[\"']?(.+?)[\"']?(?:\\s+(?:button|tab|icon|chat|row|option))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (tapMatch != null) {
            val target = tapMatch.groupValues[1].trim()
            if (target.isNotBlank() && !target.equals("orb", ignoreCase = true)) {
                return ParsedSystemCommand(SystemIntentKind.TAP_TEXT, target)
            }
        }

        val asrTopTapMatch = Regex(
            "^(?:please\\s+)?top\\s+(?:on\\s+)?(?:the\\s+)?[\"']?(.+?)[\"']?(?:\\s+(?:button|tab|icon|chat|row))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (asrTopTapMatch != null) {
            val target = asrTopTapMatch.groupValues[1].trim()
            val targetWords = target.lowercase(Locale.US).split(Regex("\\s+")).filter { it.isNotBlank() }
            val informationalTopWords = setOf(
                "news", "stories", "headlines", "gainers", "losers", "coins", "stocks", "crypto",
                "tokens", "movies", "songs", "tracks", "apps", "results", "tips", "trades",
                "traders", "best", "most", "rated", "picks", "priority", "priorities",
                "speed", "speeds", "gear", "notch", "shelf", "bar", "page", "10", "5", "five", "three", "ten"
            )
            if (targetWords.size in 1..3 &&
                !target.lowercase(Locale.US).startsWith("of ") &&
                targetWords.none { it in informationalTopWords || it.all(Char::isDigit) } &&
                !target.equals("orb", ignoreCase = true)
            ) {
                return ParsedSystemCommand(SystemIntentKind.TAP_TEXT, target)
            }
        }

        // 6. Assisted Account Creation / Sign-In / Credential Filling
        val hasPermPhrase = lower.contains("with my permission") ||
            lower.contains("i give permission") ||
            lower.contains("you have permission") ||
            lower.contains("permission granted")

        val signinMatch = Regex(
            "^(?:please\\s+)?(?:help\\s+(?:me\\s+)?)?(?:sign\\s+me\\s+in|log\\s+me\\s+in|sign\\s+in|log\\s+in|login)(?:\\s+(?:to|into|on|at)\\s+(.+?))?(?:\\s+(?:with my permission|please))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (signinMatch != null) {
            val targetSite = signinMatch.groupValues[1].trim().ifBlank { "autofill" }
            return ParsedSystemCommand(
                SystemIntentKind.SIGNIN_ASSIST,
                targetSite,
                if (hasPermPhrase) "permitted" else ""
            )
        }

        val fillCredsMatch = Regex(
            "^(?:please\\s+)?(?:fill|autofill|auto-fill|enter|use)\\s+(?:my\\s+)?(?:saved\\s+)?(?:login\\s+credentials|login\\s+details|login\\s+info|account\\s+details|credentials|login|password|details|info)(?:\\s+(?:for|on|in)\\s+(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (fillCredsMatch != null) {
            val targetSite = fillCredsMatch.groupValues[1].trim().ifBlank { "autofill" }
            return ParsedSystemCommand(
                SystemIntentKind.SIGNIN_ASSIST,
                targetSite,
                if (hasPermPhrase) "permitted" else ""
            )
        }

        val fillMatch = Regex(
            "^(?:please\\s+)?(?:fill|autofill|auto-fill|complete)\\s+(?:my\\s+)?(?:signup|sign up|registration|account|form)(?:\\s+details|\\s+fields)?(?:\\s+on\\s+(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (fillMatch != null) {
            val site = fillMatch.groupValues[1].trim().ifBlank { "autofill" }
            return ParsedSystemCommand(
                SystemIntentKind.SIGNUP_ASSIST,
                site,
                if (hasPermPhrase) "permitted" else ""
            )
        }

        val signupMatch = Regex(
            "(?:help\\s+(?:me\\s+)?)?(?:create|make|register|open|sign\\s+(?:me\\s+)?up)\\s+(?:for\\s+|an?\\s+|my\\s+)?(?:new\\s+)?(?:account\\s+)?(?:(?:on|for|at|inside)\\s+)?([A-Za-z0-9._-]+)?",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (signupMatch != null && (lower.contains("account") || lower.contains("sign up") || lower.contains("sign me up") || lower.contains("register"))) {
            val extracted = Regex(
                "(?:on|for|at|inside)\\s+([A-Za-z0-9._-]+)",
                RegexOption.IGNORE_CASE
            ).find(trimmed)?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "autofill" }
            return ParsedSystemCommand(
                SystemIntentKind.SIGNUP_ASSIST,
                extracted,
                if (hasPermPhrase) "permitted" else ""
            )
        }

        // 7. Time & Date / Device Status
        if (
            lower == "what time is it" || lower == "what's the time" || lower == "tell me the time" ||
            lower == "current time" || lower == "what's the date" || lower == "what day is it" || lower == "today's date"
        ) {
            return ParsedSystemCommand(SystemIntentKind.TIME_DATE)
        }
        if (
            lower.contains("battery level") || lower.contains("check battery") ||
            lower.contains("device status") || lower.contains("system status") ||
            lower.contains("phone status") || lower == "device & battery"
        ) {
            return ParsedSystemCommand(SystemIntentKind.DEVICE_STATUS)
        }

        // 8. Device Settings Manipulation (Open, Close, Turn On/Off, Toggle) & Specific App Settings
        parseDeviceSettingControl(lower)?.let { return it }

        val specificAppSettingsMatch = Regex(
            "^(?:please\\s+)?(?:open|go\\s+to|show|manage)\\s+(?:the\\s+)?(?:app\\s+)?settings\\s+(?:for|of)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (specificAppSettingsMatch != null) {
            val rawTarget = specificAppSettingsMatch.groupValues[1].trim()
            val normalizedTarget = normalizeSettingName(rawTarget)
            return if (rawTarget in deviceSettingKeywords) {
                ParsedSystemCommand(SystemIntentKind.OPEN_SETTINGS, normalizedTarget)
            } else {
                ParsedSystemCommand(SystemIntentKind.APP_SETTINGS, rawTarget)
            }
        }

        val namedSettingsMatch = Regex(
            "^(?:please\\s+)?(?:open|go\\s+to|show)\\s+(?:the\\s+)?(.+?)\\s+(?:app\\s+)?settings$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (namedSettingsMatch != null) {
            val target = namedSettingsMatch.groupValues[1].trim()
            val normalizedTarget = normalizeSettingName(target)
            return when {
                target == "zyrax" || target == "this app" -> ParsedSystemCommand(SystemIntentKind.NAVIGATE_SECTION, "settings")
                target in deviceSettingKeywords -> ParsedSystemCommand(SystemIntentKind.OPEN_SETTINGS, normalizedTarget)
                else -> ParsedSystemCommand(SystemIntentKind.APP_SETTINGS, target)
            }
        }

        when {
            lower == "open wifi" || lower == "wifi" -> return ParsedSystemCommand(SystemIntentKind.OPEN_SETTINGS, "wifi")
            lower == "open bluetooth" || lower == "bluetooth" -> return ParsedSystemCommand(SystemIntentKind.OPEN_SETTINGS, "bluetooth")
            lower.contains("default assistant") -> return ParsedSystemCommand(SystemIntentKind.OPEN_SETTINGS, "assistant")
            lower.contains("accessibility settings") -> return ParsedSystemCommand(SystemIntentKind.OPEN_SETTINGS, "accessibility")
            lower.contains("overlay permission") -> return ParsedSystemCommand(SystemIntentKind.OPEN_SETTINGS, "overlay")
        }

        // 9. Camera / Media / Alarm / Timer / Calendar / Call / SMS / Email
        if (lower.contains("selfie") || lower.contains("front camera")) {
            return ParsedSystemCommand(SystemIntentKind.OPEN_CAMERA, "selfie")
        }
        if (lower == "take a photo" || lower == "take a picture" || lower == "open camera" || lower == "launch camera") {
            return ParsedSystemCommand(SystemIntentKind.OPEN_CAMERA, "rear")
        }
        if (lower == "record a video" || lower == "open video camera" || lower == "take a video") {
            return ParsedSystemCommand(SystemIntentKind.OPEN_VIDEO_CAMERA)
        }
        when {
            lower == "play music" || lower == "pause music" || lower == "play pause" || lower == "resume music" || lower == "pause media" ->
                return ParsedSystemCommand(SystemIntentKind.MEDIA_CONTROL, if (lower.contains("pause")) "pause" else "play_pause")
            lower == "next song" || lower == "next track" || lower == "skip track" || lower == "skip song" ->
                return ParsedSystemCommand(SystemIntentKind.MEDIA_CONTROL, "next")
            lower == "previous song" || lower == "previous track" ->
                return ParsedSystemCommand(SystemIntentKind.MEDIA_CONTROL, "previous")
            lower == "stop music" || lower == "stop media" ->
                return ParsedSystemCommand(SystemIntentKind.MEDIA_CONTROL, "stop")
            lower == "volume up" || lower == "turn up the volume" || lower == "louder" ->
                return ParsedSystemCommand(SystemIntentKind.MEDIA_CONTROL, "volume_up")
            lower == "volume down" || lower == "turn down the volume" || lower == "quieter" ->
                return ParsedSystemCommand(SystemIntentKind.MEDIA_CONTROL, "volume_down")
            lower == "mute volume" || lower == "mute media" ->
                return ParsedSystemCommand(SystemIntentKind.MEDIA_CONTROL, "mute_media")
        }

        // Music source preference switch ("change music app", "use local music player", "switch music source to Spotify")
        val musicSourceMatch = Regex(
            "^(?:please\\s+)?(?:change|switch|reset|set|use)\\s+(?:my\\s+|default\\s+)?(?:music|song|audio)\\s+(?:app|player|source)(?:\\s+to\\s+(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (musicSourceMatch != null) {
            return ParsedSystemCommand(
                SystemIntentKind.MUSIC_CHANGE_SOURCE,
                musicSourceMatch.groupValues[1].trim()
            )
        }

        // Unspecified music request or explicit recommendation ("play a song", "recommend a song", "play something chill")
        val recommendMusicMatch = Regex(
            "^(?:please\\s+)?(?:(?:recommend|suggest)\\s+(?:me\\s+)?(?:a\\s+|some\\s+)?(?:(?:good|nice|random|afrobeats?|amapiano|gospel|worship|chill|relaxing|workout|lofi|lo-fi|jazz|hip\\s*hop|r&b|pop|rock|kenyan|bongo|morning|evening|focus)\\s+)?(?:song|songs|music|track|playlist)(?:\\s+(?:for|about|like|in|to)\\s+(.+?))?(?:\\s+and\\s+play(?:\\s+it)?)?|play\\s+(?:me\\s+)?(?:a\\s+(?:good\\s+|nice\\s+|random\\s+)?song|some\\s+(?:good\\s+|nice\\s+)?music|songs|something\\s+.+|(?:afrobeats?|amapiano|gospel|worship|chill|relaxing|workout|lofi|lo-fi|jazz|hip\\s*hop|r&b|pop|rock|kenyan|bongo)\\s+(?:music|songs?|tracks?|beats?)))$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (recommendMusicMatch != null && !lower.contains(" on ")) {
            val hint = recommendMusicMatch.groupValues.getOrNull(1)?.trim().orEmpty().ifBlank { trimmed }
            return ParsedSystemCommand(SystemIntentKind.MUSIC_RECOMMEND, hint)
        }

        val playMediaMatch = Regex(
            "^(?:please\\s+)?play\\s+(.+?)(?:\\s+on\\s+(spotify|youtube\\s+music|youtube|boomplay|audiomack|soundcloud|apple\\s+music|vlc|musicolet|music\\s+player|local\\s+music|netflix))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (playMediaMatch != null) {
            val mediaQuery = playMediaMatch.groupValues[1].trim()
            val mediaApp = playMediaMatch.groupValues[2].trim()
            if (mediaQuery.isNotBlank()) {
                return if (MusicAssistantEngine.isGenericOrRecommendationMusicRequest(mediaQuery) && mediaApp.isBlank()) {
                    ParsedSystemCommand(SystemIntentKind.MUSIC_RECOMMEND, mediaQuery)
                } else if (MusicAssistantEngine.isGenericOrRecommendationMusicRequest(mediaQuery) && mediaApp.isNotBlank()) {
                    ParsedSystemCommand(SystemIntentKind.MUSIC_RECOMMEND, mediaQuery, mediaApp)
                } else {
                    ParsedSystemCommand(SystemIntentKind.MEDIA_PLAY_SEARCH, mediaQuery, mediaApp)
                }
            }
        }

        val relAlarmMatch = Regex(
            "(?:set\\s+(?:an\\s+)?alarm|create\\s+(?:a\\s+)?(?:new\\s+)?alarm|make\\s+(?:an?\\s+)?alarm|add\\s+(?:an?\\s+)?alarm|wake\\s+me\\s+(?:up)?|alarm)\\s+(?:for\\s+|in\\s+)(\\d+)\\s*(minute|minutes|min|mins|hour|hours|hr|hrs)(?:\\s+from\\s+now)?(?:\\s+(?:called|labeled|for)\\s+(.+))?"
        ).find(lower)
        if (relAlarmMatch != null) {
            val amount = (relAlarmMatch.groupValues[1].toIntOrNull() ?: 5).coerceIn(1, 1440)
            val unit = relAlarmMatch.groupValues[2]
            val deltaMins = if (unit.startsWith("h")) amount * 60 else amount
            val targetCal = java.util.Calendar.getInstance().apply {
                add(java.util.Calendar.MINUTE, deltaMins)
            }
            val label = relAlarmMatch.groupValues[3].trim().ifBlank { "ZYRAX Alarm" }
            return ParsedSystemCommand(
                SystemIntentKind.SET_ALARM,
                label,
                hour = targetCal.get(java.util.Calendar.HOUR_OF_DAY),
                minute = targetCal.get(java.util.Calendar.MINUTE)
            )
        }

        val alarmMatch = Regex(
            "(?:(?:please\\s+)?(?:set|create|make|add|put|change|edit|schedule)\\s+(?:a\\s+|an\\s+)?(?:new\\s+)?alarm(?:\\s+(?:for|at|to))?|wake\\s+me\\s+(?:up\\s+)?at|alarm\\s+(?:for|at))\\s+(noon|midnight|midday|half\\s+past\\s+\\d{1,2}|quarter\\s+(?:past|to)\\s+\\d{1,2}|\\d{1,2}(?::\\d{2})?)\\s*(am|pm|a\\.m\\.|p\\.m\\.)?(?:\\s+(?:tonight|this\\s+evening|in\\s+the\\s+evening|this\\s+morning|in\\s+the\\s+morning|afternoon))?(?:\\s+(?:called|labeled|for|named)\\s+(.+))?"
        ).find(lower)
        if (alarmMatch != null) {
            val timeToken = alarmMatch.groupValues[1].trim()
            val amPmRaw = alarmMatch.groupValues[2].replace(".", "")
            val fullSlice = alarmMatch.value
            val eveningHint = fullSlice.contains("tonight") || fullSlice.contains("evening") || fullSlice.contains("afternoon")
            val morningHint = fullSlice.contains("morning")
            var hour = 7
            var minute = 0
            when {
                timeToken == "noon" || timeToken == "midday" -> { hour = 12; minute = 0 }
                timeToken == "midnight" -> { hour = 0; minute = 0 }
                timeToken.startsWith("half past") -> {
                    hour = timeToken.removePrefix("half past").trim().toIntOrNull() ?: 7
                    minute = 30
                }
                timeToken.startsWith("quarter past") -> {
                    hour = timeToken.removePrefix("quarter past").trim().toIntOrNull() ?: 7
                    minute = 15
                }
                timeToken.startsWith("quarter to") -> {
                    val base = timeToken.removePrefix("quarter to").trim().toIntOrNull() ?: 7
                    hour = if (base <= 1) 12 else base - 1
                    minute = 45
                }
                else -> {
                    val parts = timeToken.split(":")
                    hour = parts.getOrNull(0)?.toIntOrNull() ?: 7
                    minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
                }
            }
            when {
                amPmRaw == "pm" && hour in 1..11 -> hour += 12
                amPmRaw == "am" && hour == 12 -> hour = 0
                amPmRaw.isBlank() && eveningHint && hour in 1..11 -> hour += 12
                amPmRaw.isBlank() && morningHint && hour == 12 -> hour = 0
            }
            val label = alarmMatch.groupValues[3].trim().ifBlank { "ZYRAX Alarm" }
            return ParsedSystemCommand(SystemIntentKind.SET_ALARM, label, hour = hour.coerceIn(0, 23), minute = minute.coerceIn(0, 59))
        }
        if (
            Regex("\\b(?:set|create|make|add|need|put|open|show)\\b.*\\balarms?\\b", RegexOption.IGNORE_CASE).containsMatchIn(lower) ||
            lower == "set alarm" || lower == "alarm please" || lower == "wake me up"
        ) {
            return ParsedSystemCommand(SystemIntentKind.DELEGATE_CAPABILITY, "alarm", trimmed)
        }

        val timerMatch = Regex(
            "(?:(?:set|start|create|make|add|put)\\s+(?:a\\s+)?(?:new\\s+)?timer(?:\\s+(?:for))?|timer(?:\\s+(?:for))?|count\\s*down(?:\\s+(?:from|for))?)\\s*(\\d+)\\s*(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs)(?:\\s+(?:for|called|named)\\s+(.+))?"
        ).find(lower)
            ?: Regex(
                "(\\d+)\\s*(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs)\\s+(?:timer|countdown)(?:\\s+(?:for|called|named)\\s+(.+))?"
            ).find(lower)
        if (timerMatch != null) {
            val amount = timerMatch.groupValues[1].toIntOrNull() ?: 1
            val unit = timerMatch.groupValues[2]
            val seconds = when {
                unit.startsWith("h") -> amount * 3600
                unit.startsWith("m") -> amount * 60
                else -> amount
            }.coerceAtLeast(1)
            val label = timerMatch.groupValues[3].trim().ifBlank { "ZYRAX Timer" }
            return ParsedSystemCommand(SystemIntentKind.SET_TIMER, label, durationSeconds = seconds)
        }
        if (Regex("\\b(?:set|start|create|make|add|open|show)\\b.*\\btimer\\b", RegexOption.IGNORE_CASE).containsMatchIn(lower)) {
            return ParsedSystemCommand(SystemIntentKind.DELEGATE_CAPABILITY, "timer", trimmed)
        }

        val calMatch = Regex("(?:add|create|schedule)\\s+(?:a\\s+)?(?:calendar\\s+)?(?:event|meeting|reminder)\\s+(?:called\\s+|titled\\s+)?(.+)").find(trimmed)
        if (calMatch != null) {
            return ParsedSystemCommand(SystemIntentKind.ADD_CALENDAR_EVENT, calMatch.groupValues[1].trim())
        }

        val callMatch = Regex("(?:call|dial|phone)\\s+([+\\d][\\d\\s()-]{2,})").find(trimmed)
        if (callMatch != null) {
            return ParsedSystemCommand(SystemIntentKind.CALL_DIAL, callMatch.groupValues[1].trim())
        }

        val smsMatch = Regex("(?:send\\s+(?:an?\\s+)?(?:sms|text)|text|message)\\s+([+\\d][\\d\\s()-]{2,})(?:\\s+(?:saying|that|:)\\s+(.+))?", RegexOption.IGNORE_CASE).find(trimmed)
        if (smsMatch != null) {
            return ParsedSystemCommand(SystemIntentKind.SEND_SMS, smsMatch.groupValues[1].trim(), smsMatch.groupValues[2].trim())
        }

        val emailMatch = Regex("(?:send\\s+(?:an?\\s+)?email\\s+to|email)\\s+([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})(?:\\s+(?:about|subject)\\s+(.+))?", RegexOption.IGNORE_CASE).find(trimmed)
        if (emailMatch != null) {
            return ParsedSystemCommand(SystemIntentKind.SEND_EMAIL, emailMatch.groupValues[1].trim(), emailMatch.groupValues[2].trim())
        }

        // 9b. Careful Find-Person / Lookup-Contact inside current screen or target social/messaging app
        parseFindPersonCommand(trimmed, lower)?.let { return it }

        // 10. Platform-Targeted Search: "search YouTube for ...", "look up ... on Reddit"
        val platformFirstMatch = Regex(
            "(?:search|look\\s+up|find)\\s+(?:on\\s+)?(youtube|yt|google|reddit|x|twitter|tiktok|instagram|github|wikipedia|wiki|amazon|play\\s+store|google\\s+play|binance|tradingview|duckduckgo|facebook|linkedin)\\s+(?:for\\s+|about\\s+)?(.+)",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (platformFirstMatch != null) {
            val platform = platformFirstMatch.groupValues[1].trim().lowercase(Locale.US)
            val query = platformFirstMatch.groupValues[2].trim()
            if (query.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.PLATFORM_SEARCH, platform, query)
            }
        }

        val topicFirstPlatformMatch = Regex(
            "(?:search|look\\s+up|find|play|check|view|show|inspect|pull\\s+up)\\s+(.+?)\\s+(?:on|in)\\s+(youtube|yt|google|reddit|x|twitter|tiktok|instagram|github|wikipedia|wiki|amazon|play\\s+store|google\\s+play|binance|tradingview|duckduckgo|facebook|linkedin)$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (topicFirstPlatformMatch != null) {
            val query = topicFirstPlatformMatch.groupValues[1].trim()
            val platform = topicFirstPlatformMatch.groupValues[2].trim().lowercase(Locale.US)
            if (query.isNotBlank() && query.lowercase(Locale.US) !in platformKeys) {
                return ParsedSystemCommand(SystemIntentKind.PLATFORM_SEARCH, platform, query)
            }
        }

        // 11. Play on YouTube fallback & Maps
        val ytMatch = Regex("(?:play|find\\s+on\\s+youtube)\\s+(.+?)(?:\\s+on\\s+youtube)?$", RegexOption.IGNORE_CASE).find(trimmed)
        if (ytMatch != null && lower.contains("youtube")) {
            val q = ytMatch.groupValues[1].trim()
            if (q.isNotBlank() && !q.equals("youtube", ignoreCase = true)) {
                return ParsedSystemCommand(SystemIntentKind.PLATFORM_SEARCH, "youtube", q)
            }
        }

        val mapsMatch = Regex("(?:navigate\\s+to|directions\\s+to|open\\s+maps\\s+for|find\\s+on\\s+maps)\\s+(.+)", RegexOption.IGNORE_CASE).find(trimmed)
        if (mapsMatch != null) {
            return ParsedSystemCommand(SystemIntentKind.OPEN_MAPS, mapsMatch.groupValues[1].trim())
        }

        // 12. Chrome / Website Opening (explicit domain, "in Chrome", "open website X", or known site directory)
        val directUrl = extractDirectUrlOrDomain(trimmed)
        if (directUrl != null && (
                lower.startsWith("http") ||
                    lower.startsWith("www.") ||
                    lower.contains("open ") ||
                    lower.contains("go to ") ||
                    lower.contains("visit ") ||
                    lower.contains("chrome") ||
                    lower.contains("website") ||
                    !trimmed.contains(' ')
                )
        ) {
            return ParsedSystemCommand(SystemIntentKind.OPEN_URL, directUrl)
        }

        val chromeSiteMatch = Regex(
            "^(?:please\\s+)?(?:open|go\\s+to|visit|launch)\\s+(?:the\\s+)?(?:website\\s+|site\\s+|chrome\\s+(?:to|at|for)\\s+)?(.+?)(?:\\s+(?:in|on)\\s+chrome|\\s+website|\\s+site)?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        val explicitChromeOrWeb = lower.contains("chrome") || lower.contains("website") || lower.contains("web page") || lower.startsWith("visit ") || lower.startsWith("go to ")
        val looksCompound = Regex("\\s+(?:and|then)\\s+(?:sign|log|fill|autofill|search|find|guide|type|write|tap|click|set|open|go)\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(lower)
        if (chromeSiteMatch != null && explicitChromeOrWeb && !looksCompound) {
            val siteName = chromeSiteMatch.groupValues[1].trim()
            val siteLower = siteName.lowercase(Locale.US)
            if (siteLower == "chrome" || siteLower == "google chrome") {
                return ParsedSystemCommand(SystemIntentKind.OPEN_APP, "Chrome")
            }
            val knownUrl = websiteDirectory[siteLower]
            return if (knownUrl != null) {
                ParsedSystemCommand(SystemIntentKind.OPEN_URL, knownUrl)
            } else {
                ParsedSystemCommand(SystemIntentKind.OPEN_UNKNOWN_WEBSITE, siteName)
            }
        }

        val searchMatch = Regex("(?:search\\s+(?:the\\s+web|online)\\s+for|look\\s+up)\\s+(.+)", RegexOption.IGNORE_CASE).find(trimmed)
        if (searchMatch != null) {
            return ParsedSystemCommand(SystemIntentKind.WEB_SEARCH, searchMatch.groupValues[1].trim())
        }

        // 13. Capability Delegation ("open my trading app", "I want to trade", "open a marketing app")
        parseCapabilityDelegationCommand(lower, trimmed)?.let { return it }

        // 14. Open / Launch installed app OR navigate internal ZYRAX tab
        val openMatch = Regex("^(?:please\\s+|hey\\s+(?:zyrax|zyrex|zirax)[,\\s]+)?(?:open|launch|start|run)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?$", RegexOption.IGNORE_CASE).find(trimmed)
        val hasTrailingActionClause = Regex(
            "\\s+(?:and|ant|end|then)\\s+(?:text|message|dm|reply|search|find|look|sign|log|fill|scroll|like|repost|share|tap|tapp|tab|top|touch|choose|pick|click|type|write|enter|input|paste|copy|clear|erase|cut|double\\s+tap|long\\s+press|unlock)\\b",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(lower)
        if (openMatch != null && !hasTrailingActionClause) {
            val target = openMatch.groupValues[1].trim()
            val targetLower = target.lowercase(Locale.US)
            if (targetLower in internalSectionKeywords) {
                return ParsedSystemCommand(SystemIntentKind.NAVIGATE_SECTION, targetLower)
            }
            if (targetLower == "settings" || targetLower == "zyrax settings") {
                return if (targetLower.contains("zyrax")) {
                    ParsedSystemCommand(SystemIntentKind.NAVIGATE_SECTION, "settings")
                } else {
                    ParsedSystemCommand(SystemIntentKind.OPEN_SETTINGS, "general")
                }
            }
            if (targetLower in deviceSettingKeywords) {
                return ParsedSystemCommand(SystemIntentKind.OPEN_SETTINGS, normalizeSettingName(targetLower))
            }
            return ParsedSystemCommand(SystemIntentKind.OPEN_APP, target)
        }

        val navMatch = Regex("^(?:go\\s+to|show|switch\\s+to)\\s+(?:the\\s+)?(home|dashboard|zyrax|chat|credentials|vault|plugin|history|activity|settings|vision(?:\\s+eyes)?|ar\\s+vision|scanner|neural\\s+hub|command\\s+center)(?:\\s+screen|\\s+tab)?$", RegexOption.IGNORE_CASE).find(trimmed)
        if (navMatch != null) {
            return ParsedSystemCommand(SystemIntentKind.NAVIGATE_SECTION, navMatch.groupValues[1].lowercase(Locale.US))
        }

        return null
    }

    internal fun normalizeSettingName(raw: String): String {
        return when (raw.lowercase(Locale.US).trim()) {
            "wi-fi", "wifi", "wlan" -> "wifi"
            "bt", "bluetooth" -> "bluetooth"
            "mobile data", "cellular data", "data", "internet", "network" -> "mobile data"
            "hotspot", "tethering", "mobile hotspot" -> "hotspot"
            "dark mode", "dark theme", "night mode", "night display" -> "dark theme"
            "airplane", "airplane mode", "flight mode" -> "airplane mode"
            "battery saver", "power saving", "battery" -> "battery"
            "gps", "location" -> "location"
            "auto rotate", "auto-rotate", "rotation", "screen rotation" -> "auto rotate"
            "dnd", "do not disturb" -> "do not disturb"
            "nfc" -> "nfc"
            "flashlight", "torch" -> "flashlight"
            "sound", "volume", "audio", "ringer" -> "sound"
            "display", "brightness", "screen brightness" -> "brightness"
            "all apps", "apps" -> "apps"
            else -> raw.lowercase(Locale.US).trim()
        }
    }

    internal fun parseIntensityArg(raw: String): Float? {
        val clean = raw.lowercase(Locale.US).trim()
        if (clean.isBlank()) return null

        Regex("^(\\d+(?:\\.\\d+)?)\\s*(?:%|percent)$").find(clean)?.let { m ->
            val pct = m.groupValues[1].toFloatOrNull() ?: return null
            return (pct / 100f).coerceIn(0.25f, 2.5f)
        }
        Regex("^(\\d+(?:\\.\\d+)?)\\s*x$").find(clean)?.let { m ->
            val factor = m.groupValues[1].toFloatOrNull() ?: return null
            return factor.coerceIn(0.25f, 2.5f)
        }
        clean.toFloatOrNull()?.let { num ->
            return num.coerceIn(0.25f, 2.5f)
        }
        return when (clean) {
            "slightly", "a little", "little", "little bit", "a bit", "bit" -> 0.45f
            "half", "halfway" -> 0.50f
            "a lot", "more", "deeply", "full", "max" -> 1.50f
            "double", "twice" -> 2.0f
            else -> null
        }
    }

    internal fun parseMultiTouchCommand(lower: String): ParsedSystemCommand? {
        val zoomInMatch = Regex(
            "^(?:please\\s+)?(?:zoom\\s+in|pinch\\s+out|spread\\s+fingers|magnify(?:\\s+screen)?)(?:\\s+(?:by|to)?\\s*(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (zoomInMatch != null) {
            val argRaw = zoomInMatch.groupValues[1].trim()
            val parsedIntensity = if (argRaw.isBlank()) 1.0f else parseIntensityArg(argRaw)
            if (parsedIntensity != null) {
                return ParsedSystemCommand(SystemIntentKind.MULTI_TOUCH, "pinch_out", parsedIntensity.toString())
            }
        }

        val zoomOutMatch = Regex(
            "^(?:please\\s+)?(?:zoom\\s+out|pinch\\s+in|pinch\\s+zoom\\s+out)(?:\\s+(?:by|to)?\\s*(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (zoomOutMatch != null) {
            val argRaw = zoomOutMatch.groupValues[1].trim()
            val parsedIntensity = if (argRaw.isBlank()) 1.0f else parseIntensityArg(argRaw)
            if (parsedIntensity != null) {
                return ParsedSystemCommand(SystemIntentKind.MULTI_TOUCH, "pinch_in", parsedIntensity.toString())
            }
        }

        val directZoomLevel = Regex(
            "^(?:please\\s+)?zoom(?:\\s+to|\\s+at)?\\s+(\\d+(?:\\.\\d+)?\\s*(?:%|percent|x))$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (directZoomLevel != null) {
            val level = parseIntensityArg(directZoomLevel.groupValues[1])
            if (level != null) {
                val mode = if (level < 1.0f) "pinch_in" else "pinch_out"
                return ParsedSystemCommand(SystemIntentKind.MULTI_TOUCH, mode, level.toString())
            }
        }

        val twoFingerScrollMatch = Regex(
            "^(?:please\\s+)?two[- ]finger\\s+(?:scroll|swipe|pan)\\s+(up|down|left|right)$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (twoFingerScrollMatch != null) {
            return ParsedSystemCommand(
                SystemIntentKind.MULTI_TOUCH,
                "two_finger_scroll_${twoFingerScrollMatch.groupValues[1].lowercase(Locale.US)}"
            )
        }
        val multiDoubleTapMatch = Regex(
            "^(?:please\\s+)?(two|2|three|3|four|4|five|5)[- ]?finger\\s+(?:double[- ]?tap|double[- ]?click)$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (multiDoubleTapMatch != null) {
            return ParsedSystemCommand(
                SystemIntentKind.MULTI_TOUCH,
                "multi_finger_double_tap",
                parseFingerCountWord(multiDoubleTapMatch.groupValues[1])
            )
        }
        val multiHoldMatch = Regex(
            "^(?:please\\s+)?(two|2|three|3|four|4|five|5)[- ]?finger\\s+(?:long[- ]?press|press\\s+and\\s+hold|hold)(?:\\s+(?:for\\s+)?(\\d+(?:\\.\\d+)?)\\s*(seconds?|secs?|s|ms|milliseconds?))?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (multiHoldMatch != null) {
            val count = parseFingerCountWord(multiHoldMatch.groupValues[1])
            val durMs = parseDurationMs(multiHoldMatch.groupValues[2], multiHoldMatch.groupValues[3], 750L)
            return ParsedSystemCommand(SystemIntentKind.MULTI_TOUCH, "multi_finger_long_press", "$count|$durMs")
        }
        val multiTapMatch = Regex(
            "^(?:please\\s+)?(two|2|three|3|four|4|five|5)[- ]?finger\\s+(?:tap|touch|press)$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (multiTapMatch != null) {
            return ParsedSystemCommand(
                SystemIntentKind.MULTI_TOUCH,
                "multi_finger_tap",
                parseFingerCountWord(multiTapMatch.groupValues[1])
            )
        }
        val nFingerPinchMatch = Regex(
            "^(?:please\\s+)?(two|2|three|3|five|5)[- ]?finger\\s+(spread|pinch\\s+out|open|pinch\\s+in|pinch|close)(?:\\s+(?:by|to)?\\s*(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (nFingerPinchMatch != null) {
            val count = parseFingerCountWord(nFingerPinchMatch.groupValues[1])
            val act = nFingerPinchMatch.groupValues[2].lowercase(Locale.US)
            val spread = act.contains("spread") || act.contains("out") || act == "open"
            val intensity = parseIntensityArg(nFingerPinchMatch.groupValues[3]) ?: 1.0f
            return ParsedSystemCommand(SystemIntentKind.MULTI_TOUCH, "multi_finger_pinch", "$count|$spread|$intensity")
        }
        val chordTapMatch = Regex(
            "^(?:please\\s+)?(?:(?:multi[- ]?point|chord|simultaneously)\\s+(?:tap|touch|press)|(?:tap|touch|press|hold)\\s+(.+?)\\s+(?:together|simultaneously|at\\s+the\\s+same\\s+time))$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (chordTapMatch != null) {
            val rawTargets = chordTapMatch.groupValues[1].trim()
            val parts = rawTargets.split(Regex("\\s*(?:,|\\band\\b|\\+)\\s*", RegexOption.IGNORE_CASE))
                .map { it.trim().trim('"', '\'') }
                .filter { it.isNotBlank() }
            if (parts.size >= 2) {
                return ParsedSystemCommand(SystemIntentKind.MULTI_TOUCH, "multi_point_tap", parts.joinToString("|"))
            }
        }
        return null
    }

    private fun parseFingerCountWord(raw: String): String = when (raw.lowercase(Locale.US).trim()) {
        "3", "three" -> "3"
        "4", "four" -> "4"
        "5", "five" -> "5"
        else -> "2"
    }

    private fun parseDurationMs(amountRaw: String, unitRaw: String, defaultMs: Long): Long {
        val amount = amountRaw.toFloatOrNull() ?: return defaultMs
        val unit = unitRaw.lowercase(Locale.US).trim()
        val ms = if (unit.startsWith("ms") || unit.startsWith("millisecond")) {
            amount.toLong()
        } else {
            (amount * 1000f).toLong()
        }
        return ms.coerceIn(100L, 10_000L)
    }

    internal fun parseExtendedGestureCommand(trimmed: String, lower: String): ParsedSystemCommand? {
        // 0. Exact coordinate tap ("tap at 50%, 72%" / "touch 30%, 40%") & coordinate swipe
        val coordTapMatch = Regex(
            "^(?:please\\s+)?(?:tap|touch|click|press)(?:\\s+at)?\\s+(\\d{1,3}(?:\\.\\d+)?)%?\\s*[,x ]\\s*(\\d{1,3}(?:\\.\\d+)?)%?(?:\\s+(\\d+)\\s*times)?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (coordTapMatch != null) {
            val x = coordTapMatch.groupValues[1]
            val y = coordTapMatch.groupValues[2]
            val count = coordTapMatch.groupValues[3].ifBlank { "1" }
            return ParsedSystemCommand(SystemIntentKind.TAP_AT, "$x|$y", count)
        }
        val coordSwipeMatch = Regex(
            "^(?:please\\s+)?(?:swipe|drag|slide)\\s+(?:from\\s+)?(\\d{1,3}(?:\\.\\d+)?)%?\\s*[,x ]\\s*(\\d{1,3}(?:\\.\\d+)?)%?\\s+to\\s+(\\d{1,3}(?:\\.\\d+)?)%?\\s*[,x ]\\s*(\\d{1,3}(?:\\.\\d+)?)%?(?:\\s+(?:in|over)\\s+(\\d+)\\s*ms)?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (coordSwipeMatch != null) {
            val sx = coordSwipeMatch.groupValues[1]
            val sy = coordSwipeMatch.groupValues[2]
            val ex = coordSwipeMatch.groupValues[3]
            val ey = coordSwipeMatch.groupValues[4]
            val dur = coordSwipeMatch.groupValues[5].ifBlank { "280" }
            return ParsedSystemCommand(SystemIntentKind.SWIPE_COORDS, "$sx|$sy|$ex|$ey", dur)
        }

        // 0b. Explicit UI wait/pause for animations or loading ("wait 2 seconds", "pause 500ms")
        val waitMatch = Regex(
            "^(?:please\\s+)?(?:wait|pause|sleep)\\s+(?:for\\s+)?(\\d+(?:\\.\\d+)?)\\s*(seconds?|secs?|s|ms|milliseconds?)$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (waitMatch != null) {
            val durMs = parseDurationMs(waitMatch.groupValues[1], waitMatch.groupValues[2], 1_000L)
            return ParsedSystemCommand(SystemIntentKind.UI_WAIT, durMs.toString())
        }

        // 0c. Custom duration long press ("hold Play for 3 seconds", "press and hold for 2 seconds")
        val customHoldMatch = Regex(
            "^(?:please\\s+)?(?:long[- ]?press|press\\s+and\\s+hold|tap\\s+and\\s+hold|hold)(?:\\s+(?:on\\s+)?(?:the\\s+)?(.+?))?\\s+for\\s+(\\d+(?:\\.\\d+)?)\\s*(seconds?|secs?|s|ms|milliseconds?)$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (customHoldMatch != null) {
            val rawTarget = customHoldMatch.groupValues[1].trim().ifBlank { "center" }
            val durMs = parseDurationMs(customHoldMatch.groupValues[2], customHoldMatch.groupValues[3], 800L)
            return ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "long_press_custom", "$rawTarget|$durMs")
        }

        // 1. Triple-tap target or region
        val tripleTapMatch = Regex(
            "^(?:please\\s+)?(?:triple[- ]?tap|triple[- ]?click)\\s+(?:on\\s+)?(?:the\\s+)?[\"']?(.+?)[\"']?(?:\\s+(?:button|icon|item|word|paragraph))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (tripleTapMatch != null) {
            val target = tripleTapMatch.groupValues[1].trim()
            if (target.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.TRIPLE_TAP_TEXT, target)
            }
        }

        // 2. Drag-and-drop: "drag X to Y"
        val dragDropMatch = Regex(
            "^(?:please\\s+)?drag\\s+(?:from\\s+)?(?:the\\s+)?[\"']?(.+?)[\"']?\\s+(?:to|onto|into)\\s+(?:the\\s+)?[\"']?(.+?)[\"']?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (dragDropMatch != null) {
            val fromSpec = dragDropMatch.groupValues[1].trim()
            val toSpec = dragDropMatch.groupValues[2].trim()
            if (fromSpec.isNotBlank() && toSpec.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.DRAG_DROP, fromSpec, toSpec)
            }
        }

        // 3. Slider / SeekBar scrub: "scrub brightness slider to 40%", "set slider to 75%"
        val sliderMatch = Regex(
            "^(?:please\\s+)?(?:scrub|slide|move|adjust|set)\\s+(?:the\\s+)?(?:(.+?)\\s+)?(?:slider|seekbar|seek\\s+bar|progress\\s+bar)(?:\\s+(?:to|at))?\\s+(\\d{1,3}%?|up|down|left|right|half|increase|decrease)$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (sliderMatch != null) {
            val targetSpec = sliderMatch.groupValues[1].trim()
            val valueSpec = sliderMatch.groupValues[2].lowercase(Locale.US).trim().let {
                if (it == "half") "50%" else it
            }
            return ParsedSystemCommand(SystemIntentKind.SLIDER_SCRUB, targetSpec, valueSpec)
        }

        // 4. Pull-to-refresh
        if (
            lower == "pull to refresh" || lower == "pull down to refresh" ||
            lower == "swipe down to refresh" || lower == "refresh screen"
        ) {
            return ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "pull_refresh", "")
        }

        // 4b. Curved Bezier arc swipe
        val arcSwipeMatch = Regex(
            "^(?:please\\s+)?(?:arc\\s+swipe|curved\\s+swipe|curve\\s+swipe|swipe\\s+in\\s+an?\\s+arc)\\s+(up|down|left|right)(?:\\s+(?:in|inside|on)\\s+(?:the\\s+)?(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (arcSwipeMatch != null) {
            val dir = arcSwipeMatch.groupValues[1].lowercase(Locale.US)
            val region = arcSwipeMatch.groupValues[2].trim()
            return ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "arc_swipe", "$dir|$region")
        }

        // 5. High-velocity Fling / Flick (full screen or inside region)
        val flingMatch = Regex(
            "^(?:please\\s+)?(?:fling|flick|quick\\s+flick|fast\\s+swipe)\\s+(up|down|left|right)(?:\\s+(?:in|inside|on)\\s+(?:the\\s+)?(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (flingMatch != null) {
            val dir = flingMatch.groupValues[1].lowercase(Locale.US)
            val region = flingMatch.groupValues[2].trim()
            return ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "fling", "$dir|$region")
        }

        // 6. Two-finger rotate clockwise / counter-clockwise
        val rotateMatch = Regex(
            "^(?:please\\s+)?(?:two[- ]?finger\\s+)?rotate\\s+(?:the\\s+)?(?:(?:screen|map|photo|image|canvas)\\s+)?(clockwise|counter[- ]?clockwise|anticlockwise|left|right)(?:\\s+(?:by\\s+)?(\\d{1,3})\\s*(?:deg|degrees)?)?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (rotateMatch != null) {
            val dirRaw = rotateMatch.groupValues[1].lowercase(Locale.US)
            val mode = if (dirRaw == "clockwise" || dirRaw == "right") "rotate_cw" else "rotate_ccw"
            val deg = rotateMatch.groupValues[2].ifBlank { "90" }
            return ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, mode, deg)
        }

        // 7. Parallel multi-finger swipes (3-finger preserves legacy mode name; 4 or 5-finger routes to multi_finger_swipe)
        val multiSwipeMatch = Regex(
            "^(?:please\\s+)?(three|3|four|4|five|5)[- ]?finger\\s+(?:swipe|scroll|flick)\\s+(up|down|left|right)$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (multiSwipeMatch != null) {
            val countStr = parseFingerCountWord(multiSwipeMatch.groupValues[1])
            val dir = multiSwipeMatch.groupValues[2].lowercase(Locale.US)
            return if (countStr == "3") {
                ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "three_finger_swipe", dir)
            } else {
                ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "multi_finger_swipe", "$countStr|$dir")
            }
        }

        // 8. Four-finger spread / pinch
        val fourPinchMatch = Regex(
            "^(?:please\\s+)?(?:four|4)[- ]?finger\\s+(spread|pinch\\s+out|open|pinch\\s+in|pinch|close)$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (fourPinchMatch != null) {
            val act = fourPinchMatch.groupValues[1].lowercase(Locale.US)
            val mode = if (act.contains("spread") || act.contains("out") || act == "open") {
                "four_finger_spread"
            } else {
                "four_finger_pinch"
            }
            return ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, mode, "")
        }

        // 9. Edge swipe (left, right, top_left, top_right, bottom_left, bottom_right, top, bottom)
        val edgeMatch = Regex(
            "^(?:please\\s+)?(?:edge\\s+swipe(?:\\s+from)?\\s+(?:the\\s+)?(top[- ]?left|top[- ]?right|bottom[- ]?left|bottom[- ]?right|left|right|top|bottom)|swipe\\s+from\\s+(?:the\\s+)?(top[- ]?left|top[- ]?right|bottom[- ]?left|bottom[- ]?right|left|right|top|bottom)\\s+(?:edge|corner))$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (edgeMatch != null) {
            val rawEdge = (edgeMatch.groupValues[1].ifBlank { edgeMatch.groupValues[2] })
                .lowercase(Locale.US)
                .replace('-', '_')
                .replace(' ', '_')
            return ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "edge_swipe", rawEdge)
        }

        // 10. Hold-and-drag continuous sweep / one-finger zoom
        val holdDragMatch = Regex(
            "^(?:please\\s+)?(?:press,?\\s+)?hold\\s+and\\s+drag(?:\\s+(?:on\\s+)?(?:the\\s+)?(.+?))?\\s+(up|down|left|right)$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (holdDragMatch != null) {
            val target = holdDragMatch.groupValues[1].trim()
            val dir = holdDragMatch.groupValues[2].lowercase(Locale.US)
            return ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "hold_and_drag", "$dir|$target")
        }
        val oneFingerZoomMatch = Regex(
            "^(?:please\\s+)?one[- ]?finger\\s+zoom\\s+(in|out|up|down)(?:\\s+(?:by|to)?\\s*(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (oneFingerZoomMatch != null) {
            val arg = oneFingerZoomMatch.groupValues[1].lowercase(Locale.US)
            val zoomIn = arg == "in" || arg == "down"
            val intensity = parseIntensityArg(oneFingerZoomMatch.groupValues[2]) ?: 1.0f
            return ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "one_finger_zoom", "${if (zoomIn) "in" else "out"}|$intensity")
        }

        // 11. Geometric / curved path gestures (full-screen or inside a partial region)
        val shapeMatch = Regex(
            "^(?:please\\s+)?(?:draw|swipe|do|perform)\\s+(?:a\\s+|an\\s+)?(clockwise\\s+circle|counter[- ]?clockwise\\s+circle|anticlockwise\\s+circle|circle|upward\\s+arc|downward\\s+arc|smile\\s+arc|rainbow\\s+arc|zigzag|wave|checkmark|check\\s+mark|l[- ]?swipe|square|box|rectangle|triangle|heart|x[- ]?mark|cross|infinity|figure[- ]?8|figure\\s+eight|star|straight\\s+line|line)(?:\\s+(?:gesture|shape|path))?(?:\\s+(?:in|inside|on)\\s+(?:the\\s+)?(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (shapeMatch != null) {
            val rawShape = shapeMatch.groupValues[1].lowercase(Locale.US).trim()
            val region = shapeMatch.groupValues[2].trim()
            val normShape = when {
                rawShape.contains("counter") || rawShape.contains("anti") -> "circle_ccw"
                rawShape.contains("circle") -> "circle_cw"
                rawShape.contains("upward") || rawShape.contains("smile") -> "arc_up"
                rawShape.contains("downward") || rawShape.contains("rainbow") -> "arc_down"
                rawShape.contains("zigzag") || rawShape.contains("wave") -> "zigzag"
                rawShape.contains("check") -> "checkmark"
                rawShape == "square" || rawShape == "box" || rawShape == "rectangle" -> "square"
                rawShape == "triangle" -> "triangle"
                rawShape == "heart" -> "heart"
                rawShape.contains("x") || rawShape == "cross" -> "x_mark"
                rawShape == "infinity" || rawShape.contains("figure") -> "infinity"
                rawShape == "star" -> "star"
                rawShape.contains("line") -> "line"
                else -> "l_swipe"
            }
            return ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "shape", "$normShape|$region")
        }

        return null
    }

    internal fun parseHardwareAndQuickSettingsCommand(trimmed: String, lower: String): ParsedSystemCommand? {
        // 1. Flashlight / Torch
        val torchVerbMatch = Regex(
            "^(?:please\\s+)?(turn\\s+on|turn\\s+off|switch\\s+on|switch\\s+off|enable|disable|toggle)\\s+(?:the\\s+|my\\s+)?(flashlight|torch)$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (torchVerbMatch != null) {
            val verb = torchVerbMatch.groupValues[1].lowercase(Locale.US)
            val mode = when {
                verb.contains("on") || verb == "enable" -> "on"
                verb.contains("off") || verb == "disable" -> "off"
                else -> "toggle"
            }
            return ParsedSystemCommand(SystemIntentKind.DEVICE_SETTING_CONTROL, "flashlight", mode)
        }
        val torchStateMatch = Regex("^(?:please\\s+)?(?:flashlight|torch)\\s+(on|off)$", RegexOption.IGNORE_CASE).find(lower)
        if (torchStateMatch != null) {
            return ParsedSystemCommand(
                SystemIntentKind.DEVICE_SETTING_CONTROL,
                "flashlight",
                torchStateMatch.groupValues[1].lowercase(Locale.US)
            )
        }

        // 2. Exact Volume Percentage ("set media volume to 70%", "set alarm volume to 100%")
        val volumePctMatch = Regex(
            "^(?:please\\s+)?(?:set|change|put|adjust)\\s+(?:the\\s+)?(?:(media|music|ring|ringer|alarm|call|voice|notification|system)\\s+)?volume\\s+(?:level\\s+)?(?:to|at)\\s+(\\d{1,3})\\s*(?:%|percent)?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (volumePctMatch != null) {
            val stream = volumePctMatch.groupValues[1].lowercase(Locale.US).ifBlank { "media" }
            val pct = (volumePctMatch.groupValues[2].toIntOrNull() ?: 50).coerceIn(0, 100)
            return ParsedSystemCommand(SystemIntentKind.DEVICE_SETTING_CONTROL, "volume_pct", "$stream|$pct")
        }

        // 3. Ringer Modes (vibrate, silent, ring/normal)
        val ringerMatch = Regex(
            "^(?:please\\s+)?(?:switch\\s+to|set|turn\\s+on|enable|put\\s+(?:the\\s+)?phone\\s+(?:on|to)|put\\s+on)\\s+(vibrate|silent|mute|ring|normal)(?:\\s+mode)?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (ringerMatch != null) {
            val rawMode = ringerMatch.groupValues[1].lowercase(Locale.US)
            val normalized = when (rawMode) {
                "mute", "silent" -> "silent"
                "vibrate" -> "vibrate"
                else -> "normal"
            }
            return ParsedSystemCommand(SystemIntentKind.DEVICE_SETTING_CONTROL, "ringer_mode", normalized)
        }

        // 4. Quick Settings Tiles (with tap, on/off, toggle, long-press)
        val qsInPanelMatch = Regex(
            "^(?:please\\s+)?(?:in\\s+quick\\s+settings\\s+)?(turn\\s+on|turn\\s+off|switch\\s+on|switch\\s+off|enable|disable|toggle|tap|click|long[- ]?press|hold)\\s+(?:the\\s+)?(.+?)(?:\\s+tile)?\\s+(?:in|on|from)\\s+(?:the\\s+)?quick\\s+settings$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (qsInPanelMatch != null) {
            val verb = qsInPanelMatch.groupValues[1].lowercase(Locale.US)
            val tile = qsInPanelMatch.groupValues[2].trim()
            if (tile.isNotBlank()) {
                val mode = mapQuickSettingsVerb(verb)
                return ParsedSystemCommand(SystemIntentKind.QUICK_SETTINGS_TILE, tile, mode)
            }
        }
        val qsLeadMatch = Regex(
            "^(?:please\\s+)?quick\\s+settings\\s+(turn\\s+on|turn\\s+off|enable|disable|toggle|tap|click|long[- ]?press|hold)\\s+(?:the\\s+)?(.+?)(?:\\s+tile)?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (qsLeadMatch != null) {
            val verb = qsLeadMatch.groupValues[1].lowercase(Locale.US)
            val tile = qsLeadMatch.groupValues[2].trim()
            if (tile.isNotBlank()) {
                val mode = mapQuickSettingsVerb(verb)
                return ParsedSystemCommand(SystemIntentKind.QUICK_SETTINGS_TILE, tile, mode)
            }
        }

        val qsTileExplicit = Regex(
            "^(?:please\\s+)?(turn\\s+on|turn\\s+off|switch\\s+on|switch\\s+off|enable|disable|toggle|tap|click|long[- ]?press|hold)\\s+(?:the\\s+)?(.+?)\\s+tile$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (qsTileExplicit != null) {
            val verb = qsTileExplicit.groupValues[1].lowercase(Locale.US)
            val tile = qsTileExplicit.groupValues[2].trim()
            if (tile.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.QUICK_SETTINGS_TILE, tile, mapQuickSettingsVerb(verb))
            }
        }
        val qsKnownExtraTiles = Regex(
            "^(?:please\\s+)?(turn\\s+on|turn\\s+off|switch\\s+on|switch\\s+off|enable|disable|toggle)\\s+(?:the\\s+)?(eye\\s+care|eye\\s+comfort|blue\\s+light(?:\\s+filter)?|extra\\s+dim|screen\\s+record(?:er|ing)?|bedtime(?:\\s+mode)?|reading\\s+mode|focus\\s+mode|zen\\s+mode|ultra\\s+power\\s+saving|power\\s+saving|game\\s+mode|one[- ]handed\\s+mode|nearby\\s+share|quick\\s+share|data\\s+saver|always[- ]?on\\s+display|aod|screen\\s+cast|cast|auto[- ]?sync|sync|color\\s+inversion|invert\\s+colors|grayscale|screenshot)$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (qsKnownExtraTiles != null) {
            val verb = qsKnownExtraTiles.groupValues[1].lowercase(Locale.US)
            val tile = qsKnownExtraTiles.groupValues[2].trim()
            return ParsedSystemCommand(SystemIntentKind.QUICK_SETTINGS_TILE, tile, mapQuickSettingsVerb(verb))
        }

        return null
    }

    private fun isScreenshotPhrase(lower: String): Boolean {
        if (lower in setOf(
                "ss", "take ss", "take a ss", "shoot screen", "shoot the screen",
                "screenshot", "screen shot", "screenshot it", "screen shot it",
                "screenshot that", "screen shot that", "screenshot this", "screenshot now",
                "screenshot the screen", "screenshot my screen", "screenshot this screen",
                "take a screenshot", "take screenshot", "take a screen shot", "take screen shot",
                "take a picture of my screen", "take picture of screen", "take photo of screen",
                "capture screen", "capture the screen", "capture my screen", "capture a screenshot", "capture screenshot",
                "screen capture", "grab a screenshot", "grab screenshot",
                "snap a screenshot", "snap screenshot", "snap the screen",
                "save a screenshot", "save screenshot", "save this screen",
                "i need a screenshot", "i want a screenshot", "can you screenshot",
                "screenshot via quick settings", "screenshot using quick settings",
                "use quick settings to take a screenshot", "open quick settings to take a screenshot"
            )
        ) {
            return true
        }
        val looksLikeQuestion = lower.startsWith("what ") || lower.startsWith("why ") ||
            lower.startsWith("how ") || lower.startsWith("where ") || lower.startsWith("when ")
        if (looksLikeQuestion) return false
        return lower.contains("take a screenshot") ||
            lower.contains("take screenshot") ||
            lower.contains("capture a screenshot") ||
            lower.contains("capture screenshot") ||
            lower.contains("grab a screenshot") ||
            lower.contains("screenshot of this") ||
            lower.contains("screenshot this screen") ||
            lower.contains("screenshot via quick settings") ||
            lower.contains("screenshot using quick settings")
    }

    private fun mapQuickSettingsVerb(verb: String): String = when {
        verb.contains("long") || verb == "hold" -> "long_press"
        verb.contains("on") || verb == "enable" -> "on"
        verb.contains("off") || verb == "disable" -> "off"
        else -> "toggle"
    }

    internal fun parseScrollRegionCommand(lower: String): ParsedSystemCommand? {
        val m = Regex(
            "^(?:please\\s+)?(?:scroll|swipe|move|turn|spin)\\s+(?:inside\\s+|on\\s+)?(?:the\\s+)?(left(?:\\s+side|\\s+column|\\s+panel)?|right(?:\\s+side|\\s+column|\\s+panel)?|top(?:\\s+bar|\\s+row|\\s+carousel)?|bottom(?:\\s+bar|\\s+row)?|hour(?:\\s+wheel|\\s+picker)?|minute(?:\\s+wheel|\\s+picker)?|am\\s*pm|picker|wheel|carousel|list|panel|#\\d+)(?:\\s+(?:region|section|part|area|container|list))?\\s+(up|down|left|right)$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (m != null) {
            return ParsedSystemCommand(
                SystemIntentKind.SCROLL_REGION,
                m.groupValues[1].trim(),
                m.groupValues[2].lowercase(Locale.US)
            )
        }
        val insideLabelMatch = Regex(
            "^(?:please\\s+)?(?:scroll|swipe)\\s+inside\\s+(?:the\\s+)?(.+?)\\s+(up|down|left|right)$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (insideLabelMatch != null) {
            return ParsedSystemCommand(
                SystemIntentKind.SCROLL_REGION,
                insideLabelMatch.groupValues[1].trim(),
                insideLabelMatch.groupValues[2].lowercase(Locale.US)
            )
        }
        return null
    }

    internal fun parseFreeRoamScrollCommand(lower: String): ParsedSystemCommand? {
        if (
            lower == "stop scrolling" || lower == "stop scroll" || lower == "halt scrolling" ||
            lower == "pause scrolling" || lower == "stop panning"
        ) {
            return ParsedSystemCommand(SystemIntentKind.FREE_ROAM_SCROLL, "stop", "single")
        }
        if (
            lower == "scroll to top" || lower == "scroll to the top" ||
            lower == "scroll to very top" || lower == "scroll to the very top" ||
            lower == "scroll all the way up" || lower == "scroll up all the way" ||
            lower == "scroll up fully" || lower == "scroll fully up" ||
            lower == "go to top" || lower == "go to the top" || lower == "jump to top"
        ) {
            return ParsedSystemCommand(SystemIntentKind.FREE_ROAM_SCROLL, "top", "fast")
        }
        if (
            lower == "scroll to bottom" || lower == "scroll to the bottom" ||
            lower == "scroll to very bottom" || lower == "scroll to the very bottom" ||
            lower == "scroll all the way down" || lower == "scroll down all the way" ||
            lower == "scroll down fully" || lower == "scroll fully down" ||
            lower == "scroll fully" || lower == "scroll all the way" ||
            lower == "go to bottom" || lower == "go to the bottom" || lower == "jump to bottom"
        ) {
            return ParsedSystemCommand(SystemIntentKind.FREE_ROAM_SCROLL, "bottom", "fast")
        }
        if (
            lower == "scroll" || lower == "just scroll" || lower == "scroll a bit" ||
            lower == "scroll just a bit" || lower == "scroll a little" || lower == "scroll a little bit" ||
            lower == "scroll slightly" || lower == "scroll gently" || lower == "scroll slowly"
        ) {
            return ParsedSystemCommand(SystemIntentKind.FREE_ROAM_SCROLL, "down", "slow")
        }

        val continuous = lower.contains("keep scrolling") || lower.contains("continuously") ||
            lower.contains("continuous scroll") || lower.contains("auto scroll") || lower.contains("autoscroll")
        val modifier = when {
            continuous -> "continuous"
            lower.contains("fast") || lower.contains("far") || lower.contains("a lot") ||
                lower.contains("more") || lower.contains("fully") || lower.contains("all the way") -> "fast"
            lower.contains("slow") || lower.contains("gently") || lower.contains("slightly") ||
                lower.contains("little") || lower.contains("a bit") -> "slow"
            else -> "single"
        }

        val dirMatch = Regex(
            "^(?:please\\s+)?(?:keep\\s+scrolling|continuously\\s+scroll|continuous\\s+scroll|auto[- ]?scroll|free[- ]?roam\\s+scroll|scroll|pan)(?:\\s+diagonally)?\\s+(up[- ]?left|up\\s+and\\s+left|up[- ]?right|up\\s+and\\s+right|down[- ]?left|down\\s+and\\s+left|down[- ]?right|down\\s+and\\s+right|left|right|up|down)(?:\\s+(?:just\\s+)?(?:slowly|gently|slightly|a\\s+little(?:\\s+bit)?|a\\s+bit|fast|fully|all\\s+the\\s+way|a\\s+lot|far|more|continuously))?$",
            RegexOption.IGNORE_CASE
        ).find(lower) ?: return null

        val rawDir = dirMatch.groupValues[1].lowercase(Locale.US)
            .replace(" and ", "_")
            .replace('-', '_')
            .replace(' ', '_')
        return ParsedSystemCommand(SystemIntentKind.FREE_ROAM_SCROLL, rawDir, modifier)
    }

    internal fun parseFindPersonCommand(
        trimmed: String,
        lower: String,
        defaultPlatform: String? = null
    ): ParsedSystemCommand? {
        if (
            lower.contains("on screen") ||
            lower.contains("on this screen") ||
            lower.contains("on the screen") ||
            lower.contains("on maps") ||
            lower.contains("for me a ") ||
            trimmed.contains("?")
        ) {
            return null
        }

        val peoplePlatforms = mapOf(
            "whatsapp" to "WhatsApp",
            "whats app" to "WhatsApp",
            "snapchat" to "Snapchat",
            "snap" to "Snapchat",
            "instagram" to "Instagram",
            "insta" to "Instagram",
            "ig" to "Instagram",
            "telegram" to "Telegram",
            "messenger" to "Messenger",
            "facebook messenger" to "Messenger",
            "signal" to "Signal",
            "discord" to "Discord",
            "sms" to "Messages",
            "messages" to "Messages",
            "contacts" to "Contacts",
            "phone" to "Phone",
            "dialer" to "Phone",
            "facebook" to "Facebook",
            "fb" to "Facebook",
            "linkedin" to "LinkedIn",
            "x" to "X",
            "twitter" to "X",
            "tiktok" to "TikTok",
            "threads" to "Threads"
        )
        val nonPeoplePlatforms = setOf(
            "youtube", "yt", "google", "reddit", "github", "wikipedia", "wiki",
            "amazon", "play store", "google play", "binance", "tradingview", "duckduckgo", "maps", "chrome"
        )

        var leadPlatform = ""
        val rawBody = run {
            val leadPlatMatch = Regex(
                "^(?:please\\s+)?(?:on|in|inside)\\s+([A-Za-z][A-Za-z ]{1,20})\\s+(?:find|locate|look\\s+for|search\\s+for)\\s+(.+)$",
                RegexOption.IGNORE_CASE
            ).find(trimmed)
            if (leadPlatMatch != null) {
                val pKey = leadPlatMatch.groupValues[1].trim().lowercase(Locale.US)
                if (pKey in peoplePlatforms) {
                    leadPlatform = peoplePlatforms[pKey].orEmpty()
                    leadPlatMatch.groupValues[2].trim()
                } else {
                    return null
                }
            } else {
                Regex(
                    "^(?:please\\s+)?(?:find\\s+me|find|locate|look\\s+for|search\\s+for)\\s+(.+)$",
                    RegexOption.IGNORE_CASE
                ).find(trimmed)?.groupValues?.get(1)?.trim() ?: return null
            }
        }

        val personPrefixRegex = Regex(
            "^(?:someone\\s+(?:named|called)\\s+|a\\s+(?:person|contact|friend|user|guy|girl)\\s+(?:named|called)\\s+|my\\s+(?:contact|friend)\\s+|contact\\s+)",
            RegexOption.IGNORE_CASE
        )
        val explicitPersonHint = personPrefixRegex.containsMatchIn(rawBody)
        var working = rawBody.replace(personPrefixRegex, "").trim()
        if (working.isBlank()) return null

        // Split inline compound follow-up ("find Alex on WhatsApp and then message him hey")
        var followUpTask = ""
        val followUpSplit = Regex(
            "\\s+(?:,?\\s*and\\s+then|,\\s*then|then|and)\\s+(?=(?:text|message|dm|reply|call|dial|ring|video\\s+call|voice\\s+call|send|open|tap|click|follow|subscribe|add|check|read|tell|ask|block|remove|chat|view|highlight)\\b)",
            RegexOption.IGNORE_CASE
        ).split(working, limit = 2)
        if (followUpSplit.size == 2) {
            working = followUpSplit[0].trim()
            followUpTask = followUpSplit[1].trim()
        }

        // Extract trailing platform ("... on WhatsApp", "... in Contacts")
        var resolvedPlatform = leadPlatform.ifBlank { defaultPlatform.orEmpty() }
        val trailingPlatformRegex = Regex(
            "^(.*?)\\s+(?:on|in|inside|via)\\s+(whatsapp|whats\\s+app|snapchat|snap|instagram|insta|ig|telegram|messenger|facebook\\s+messenger|signal|discord|sms|messages|contacts|phone|dialer|facebook|fb|linkedin|x|twitter|tiktok|threads|youtube|yt|google|reddit|github|wikipedia|wiki|amazon|play\\s+store|google\\s+play|binance|tradingview|duckduckgo|maps|chrome)\\s*$",
            RegexOption.IGNORE_CASE
        )
        trailingPlatformRegex.find(working)?.let { m ->
            val candidatePerson = m.groupValues[1].trim()
            val platKey = m.groupValues[2].trim().lowercase(Locale.US)
            if (platKey in nonPeoplePlatforms) return null
            if (candidatePerson.isNotBlank()) {
                working = candidatePerson
                resolvedPlatform = peoplePlatforms[platKey] ?: platKey
            }
        }

        val cleanPerson = working.trim('"', '\'', '.', '!', '?', ' ')
        if (cleanPerson.length < 2) return null

        val pLower = cleanPerson.lowercase(Locale.US)
        if (pLower.contains("http") || pLower.contains(".com") || pLower.contains("@")) return null

        val nonPersonStarts = listOf(
            "out ", "how ", "why ", "what ", "when ", "where ", "which ", "who ",
            "if ", "whether ", "a ", "an ", "the ", "my ", "some ", "any ", "new ", "best ", "top "
        )
        if (!explicitPersonHint && nonPersonStarts.any { pLower.startsWith(it) }) return null

        val nonPersonTokens = setOf(
            "setting", "settings", "wifi", "wi-fi", "bluetooth", "flashlight", "torch",
            "brightness", "volume", "battery", "notification", "notifications", "app", "apps",
            "software", "file", "files", "folder", "document", "documents", "photo", "photos",
            "picture", "pictures", "video", "videos", "song", "songs", "music", "movie",
            "movies", "podcast", "book", "article", "recipe", "news", "weather", "price",
            "stock", "stocks", "crypto", "bitcoin", "btc", "eth", "chart", "route",
            "direction", "directions", "restaurant", "coffee", "hotel", "store", "shop",
            "product", "item", "error", "bug", "meaning", "definition", "answer", "solution",
            "way", "time", "date", "device", "phone", "screen", "button", "tab", "link",
            "url", "website", "page", "account", "password", "code", "otp", "alarm",
            "timer", "calendar", "event", "reminder", "trading", "marketing", "entertainment",
            "scroll", "top", "bottom", "out", "tutorial", "guide", "review", "reviews"
        )
        val words = pLower.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (!explicitPersonHint && (words.size > 4 || words.any { it in nonPersonTokens })) {
            return null
        }

        return ParsedSystemCommand(
            kind = SystemIntentKind.FIND_PERSON,
            primaryArg = "${resolvedPlatform.trim()}|$cleanPerson",
            secondaryArg = followUpTask
        )
    }

    internal fun parseVisualFeedbackToggleCommand(lower: String): ParsedSystemCommand? {
        val showTap = lower == "show taps" || lower == "show tap" || lower == "show tap ripples" ||
            lower == "enable show tap" || lower == "turn on show tap" || lower == "turn on taps" ||
            lower == "enable tap indicators"
        if (showTap) return ParsedSystemCommand(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, "tap", "true")

        val hideTap = lower == "hide taps" || lower == "hide tap" || lower == "disable show tap" ||
            lower == "turn off show tap" || lower == "turn off taps" || lower == "disable tap indicators"
        if (hideTap) return ParsedSystemCommand(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, "tap", "false")

        val showHighlight = lower == "show highlights" || lower == "highlight targets" ||
            lower == "enable highlight indicators" || lower == "turn on highlights"
        if (showHighlight) return ParsedSystemCommand(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, "highlight", "true")

        val hideHighlight = lower == "hide highlights" || lower == "disable highlight indicators" ||
            lower == "turn off highlights"
        if (hideHighlight) return ParsedSystemCommand(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, "highlight", "false")

        val showScroll = lower == "show scroll" || lower == "show scrolling" ||
            lower == "show scroll indicators" || lower == "enable show scrolling" ||
            lower == "turn on show scrolling" || lower == "turn on scroll indicators"
        if (showScroll) return ParsedSystemCommand(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, "scroll", "true")

        val hideScroll = lower == "hide scroll" || lower == "hide scrolling" ||
            lower == "hide scroll indicators" || lower == "disable show scrolling" ||
            lower == "turn off show scrolling" || lower == "turn off scroll indicators"
        if (hideScroll) return ParsedSystemCommand(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, "scroll", "false")

        return null
    }

    internal fun parseDeviceSettingControl(lower: String): ParsedSystemCommand? {
        // 1. Close settings / specific setting screen: "close wifi settings", "exit settings", "shut bluetooth settings"
        val closeMatch = Regex(
            "^(?:please\\s+)?(?:close|shut|exit|dismiss|leave)\\s+(?:the\\s+)?(?:(.+?)\\s+)?settings(?:\\s+(?:screen|panel|page|app))?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (closeMatch != null) {
            val rawSetting = closeMatch.groupValues[1].trim()
            if (rawSetting == "zyrax") return null
            val norm = if (rawSetting.isBlank()) "general" else normalizeSettingName(rawSetting)
            return ParsedSystemCommand(SystemIntentKind.DEVICE_SETTING_CONTROL, norm, "close")
        }

        // 2. Toggle / Enable / Disable / Turn On / Turn Off device settings (wifi, bluetooth, hotspot, dark mode, etc.)
        val toggleMatch = Regex(
            "^(?:please\\s+)?(turn\\s+on|turn\\s+off|switch\\s+on|switch\\s+off|enable|disable|toggle)\\s+(?:the\\s+)?(wi-fi|wifi|wlan|bluetooth|mobile\\s+data|cellular\\s+data|data|hotspot|mobile\\s+hotspot|tethering|dark\\s+mode|dark\\s+theme|night\\s+display|battery\\s+saver|power\\s+saving|airplane\\s+mode|flight\\s+mode|location|gps|nfc|auto[- ]?rotate|screen\\s+rotation|do\\s+not\\s+disturb|dnd)(?:\\s+settings?)?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (toggleMatch != null) {
            val verb = toggleMatch.groupValues[1].lowercase(Locale.US)
            val norm = normalizeSettingName(toggleMatch.groupValues[2])
            val action = when {
                verb.contains("on") || verb == "enable" -> "on"
                verb.contains("off") || verb == "disable" -> "off"
                else -> "toggle"
            }
            return ParsedSystemCommand(SystemIntentKind.DEVICE_SETTING_CONTROL, norm, action)
        }

        // 3. Conversational screen brightness / sound cues
        if (lower.contains("too bright") || lower.contains("lower brightness") || lower.contains("dim the screen")) {
            return ParsedSystemCommand(SystemIntentKind.DEVICE_SETTING_CONTROL, "brightness", "open")
        }
        if (lower.contains("too dark") || lower.contains("increase brightness") || lower.contains("make screen brighter")) {
            return ParsedSystemCommand(SystemIntentKind.DEVICE_SETTING_CONTROL, "brightness", "open")
        }
        return null
    }

    internal fun parseCapabilityDelegationCommand(lower: String, original: String): ParsedSystemCommand? {
        val categoryOpenMatch = Regex(
            "^(?:please\\s+)?(?:open|launch|start|use|find)\\s+(?:a|an|my|the|some)?\\s*(trading|forex|crypto|marketing|advertisement|ad|entertainment|streaming|movie|movies|music|conversation|chat|messaging|social|finance|clock|alarm|timer|calendar|notes|document)\\s+(?:app|apps|software|tool|platform)s?$",
            RegexOption.IGNORE_CASE
        ).find(lower)
        if (categoryOpenMatch != null) {
            val rawCat = categoryOpenMatch.groupValues[1].lowercase(Locale.US)
            val normalizedCat = when (rawCat) {
                "forex", "crypto" -> "trading"
                "advertisement", "ad" -> "marketing"
                "streaming", "movie", "movies", "music" -> "entertainment"
                "conversation", "chat" -> "messaging"
                "clock" -> "alarm"
                "document" -> "productivity"
                else -> rawCat
            }
            return ParsedSystemCommand(SystemIntentKind.DELEGATE_CAPABILITY, normalizedCat, original)
        }

        return when {
            Regex("\\b(?:i\\s+want\\s+to\\s+trade|open\\s+my\\s+chart|start\\s+trading)\\b", RegexOption.IGNORE_CASE).containsMatchIn(lower) ->
                ParsedSystemCommand(SystemIntentKind.DELEGATE_CAPABILITY, "trading", original)
            Regex("\\b(?:i\\s+want\\s+to\\s+watch\\s+a\\s+movie|watch\\s+movies|stream\\s+something)\\b", RegexOption.IGNORE_CASE).containsMatchIn(lower) ->
                ParsedSystemCommand(SystemIntentKind.DELEGATE_CAPABILITY, "entertainment", original)
            Regex("\\b(?:design\\s+a\\s+(?:marketing|poster|flyer|banner)|run\\s+a\\s+marketing\\s+campaign|edit\\s+a\\s+promo)\\b", RegexOption.IGNORE_CASE).containsMatchIn(lower) ->
                ParsedSystemCommand(SystemIntentKind.DELEGATE_CAPABILITY, "marketing", original)
            else -> null
        }
    }

    internal fun parseTextContactCommand(
        trimmed: String,
        defaultPlatform: String? = null
    ): ParsedSystemCommand? {
        val platformPattern = "(whatsapp|whats\\s+app|snapchat|snap|instagram|insta|ig|telegram|messenger|facebook\\s+messenger|signal|discord|sms|messages)"
        // Pattern A: "text Alex hey how are you on WhatsApp" or "text Alex on WhatsApp saying hey"
        val afterPlatformRegex = Regex(
            "^(?:please\\s+)?(?:text|message|dm|send\\s+(?:a\\s+)?(?:message|text|dm)\\s+to)\\s+(.+?)\\s+(?:on|via|using|in)\\s+$platformPattern(?:\\s+(?:saying|that|with\\s+message|:)\\s+(.+))?$",
            RegexOption.IGNORE_CASE
        )
        afterPlatformRegex.find(trimmed)?.let { m ->
            val targetAndMaybeMsg = m.groupValues[1].trim()
            val rawPlatform = m.groupValues[2].trim().lowercase(Locale.US)
            val trailingMsg = m.groupValues[3].trim().trim('"', '\'')
            val platform = messagingPlatformNames[rawPlatform] ?: rawPlatform
            val (contact, msg) = splitContactAndInlineMessage(targetAndMaybeMsg, trailingMsg)
            if (contact.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.TEXT_CONTACT, platform, "$contact|$msg")
            }
        }

        // Pattern B: "on WhatsApp text Alex saying hey"
        val leadPlatformRegex = Regex(
            "^(?:please\\s+)?(?:on|via|in)\\s+$platformPattern\\s+(?:text|message|dm|send\\s+(?:a\\s+)?(?:message|text|dm)\\s+to)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        )
        leadPlatformRegex.find(trimmed)?.let { m ->
            val rawPlatform = m.groupValues[1].trim().lowercase(Locale.US)
            val rest = m.groupValues[2].trim()
            val platform = messagingPlatformNames[rawPlatform] ?: rawPlatform
            val (contact, msg) = splitContactAndInlineMessage(rest, "")
            if (contact.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.TEXT_CONTACT, platform, "$contact|$msg")
            }
        }

        // Pattern C: "text <Name> saying <Message>" (explicit message without platform)
        val genericContactSaying = Regex(
            "^(?:please\\s+)?(?:text|message|dm|send\\s+(?:a\\s+)?(?:message|text|dm)\\s+to)\\s+([A-Za-z][A-Za-z0-9._' -]{1,35})\\s+(?:saying|that)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        )
        genericContactSaying.find(trimmed)?.let { m ->
            val contact = cleanContactLead(m.groupValues[1])
            val msg = m.groupValues[2].trim().trim('"', '\'')
            if (contact.isNotBlank() && msg.isNotBlank()) {
                return ParsedSystemCommand(
                    SystemIntentKind.TEXT_CONTACT,
                    defaultPlatform ?: "Messages",
                    "$contact|$msg"
                )
            }
        }

        // Pattern D: Context-inherited messaging segment (e.g., second half of "open WhatsApp and text Alex [hey]")
        if (!defaultPlatform.isNullOrBlank()) {
            val bareTextMatch = Regex(
                "^(?:please\\s+)?(?:text|message|dm|chat\\s+with|send\\s+(?:a\\s+)?(?:message|text|dm)\\s+to)\\s+(.+)$",
                RegexOption.IGNORE_CASE
            ).find(trimmed)
            if (bareTextMatch != null) {
                val (contact, msg) = splitContactAndInlineMessage(bareTextMatch.groupValues[1].trim(), "")
                if (contact.isNotBlank()) {
                    return ParsedSystemCommand(SystemIntentKind.TEXT_CONTACT, defaultPlatform, "$contact|$msg")
                }
            }
        }

        // Pattern E: Standalone bare "text Habibi" / "message Alex hey" / "dm Sarah" without naming the app
        // primaryArg="" lets the coordinator auto-detect the foreground messaging app (or default to WhatsApp)
        if (!trimmed.contains("@")) {
            val standaloneContactMatch = Regex(
                "^(?:please\\s+)?(?:text|message|dm|chat\\s+with|send\\s+(?:a\\s+)?(?:message|text|dm)\\s+to)\\s+([A-Za-z][A-Za-z0-9._'\\s-]{1,45})$",
                RegexOption.IGNORE_CASE
            ).find(trimmed)
            if (standaloneContactMatch != null) {
                val (contact, msg) = splitContactAndInlineMessage(standaloneContactMatch.groupValues[1].trim(), "")
                val contactLower = contact.lowercase(Locale.US)
                val nonContactWords = setOf(
                    "me", "back", "it", "this", "that", "him", "her", "them",
                    "someone", "anyone", "nobody", "screen", "notifications", "box", "field", "now", "please"
                )
                if (contact.isNotBlank() && contactLower !in nonContactWords) {
                    return ParsedSystemCommand(SystemIntentKind.TEXT_CONTACT, "", "$contact|$msg")
                }
            }
        }

        return null
    }

    private fun cleanContactLead(raw: String): String {
        return raw.trim()
            .replace(Regex("^(?:someone\\s+(?:named|called)\\s+|a\\s+(?:person|contact|friend)\\s+(?:named|called)\\s+|contact\\s+)", RegexOption.IGNORE_CASE), "")
            .trim('"', '\'', ' ')
    }

    private val messageStarterHints = setOf(
        "hey", "hi", "hello", "yo", "sup", "good", "how", "what", "where", "when", "why",
        "please", "call", "come", "ok", "okay", "thanks", "sorry", "meet", "bro", "i'm", "im"
    )

    private fun splitContactAndInlineMessage(targetAndMaybeMsg: String, trailingMsg: String): Pair<String, String> {
        val cleanedTarget = cleanContactLead(targetAndMaybeMsg)
        if (trailingMsg.isNotBlank()) {
            return cleanedTarget to trailingMsg
        }
        val explicitSaying = cleanedTarget.split(Regex("\\s+(?:saying|that|:)\\s+", RegexOption.IGNORE_CASE), limit = 2)
        if (explicitSaying.size == 2) {
            return cleanContactLead(explicitSaying[0]) to explicitSaying[1].trim().trim('"', '\'')
        }
        val quoteIdx = cleanedTarget.indexOfAny(charArrayOf('"', '\''))
        if (quoteIdx > 0) {
            return cleanContactLead(cleanedTarget.substring(0, quoteIdx)) to
                cleanedTarget.substring(quoteIdx).trim().trim('"', '\'')
        }
        val words = cleanedTarget.split(Regex("\\s+")).filter { it.isNotBlank() }
        return when {
            words.size >= 3 -> words.first() to words.drop(1).joinToString(" ")
            words.size == 2 && words[1].lowercase(Locale.US) in messageStarterHints -> words[0] to words[1]
            else -> cleanedTarget to ""
        }
    }

    internal fun parseSocialActionCommand(trimmed: String, lower: String): ParsedSystemCommand? {
        val detectedPlatform = socialPlatformNames.firstOrNull { p ->
            Regex("\\b(?:on|in)\\s+$p\\b|\\b$p\\b", RegexOption.IGNORE_CASE).containsMatchIn(lower)
        }.orEmpty()

        val canonicalPlatform = when (detectedPlatform) {
            "insta", "ig", "instagram" -> "Instagram"
            "tiktok", "tik tok" -> "TikTok"
            "youtube", "yt" -> "YouTube"
            "snap", "snapchat" -> "Snapchat"
            "fb", "facebook" -> "Facebook"
            "twitter" -> "X"
            "linkedin" -> "LinkedIn"
            else -> detectedPlatform.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
        }

        val action = when {
            Regex("^(?:please\\s+)?(?:like|love|upvote|double[- ]tap\\s+like)(?:\\s+(?:this|the)\\s+(?:post|video|reel|photo|tweet|clip))?(?:\\s+(?:on|in)\\s+.+)?$", RegexOption.IGNORE_CASE).matches(lower) -> "like"
            Regex("^(?:please\\s+)?(?:repost|retweet|reshare|boost)(?:\\s+(?:this|the)?\\s*(?:post|tweet|video|reel)?)?(?:\\s+(?:on|in)\\s+.+)?$", RegexOption.IGNORE_CASE).matches(lower) -> "repost"
            Regex("^(?:please\\s+)?(?:share)(?:\\s+(?:this|the)\\s+(?:post|video|reel|tweet|photo))?(?:\\s+(?:on|in)\\s+.+)?$", RegexOption.IGNORE_CASE).matches(lower) -> "share"
            Regex("^(?:please\\s+)?(?:save|bookmark)(?:\\s+(?:this|the)\\s+(?:post|video|reel|photo))?(?:\\s+(?:on|in)\\s+.+)?$", RegexOption.IGNORE_CASE).matches(lower) -> "save"
            Regex("^(?:please\\s+)?(?:follow|subscribe)(?:\\s+(?:this\\s+(?:creator|user|channel|page)|them|back))?(?:\\s+(?:on|in)\\s+.+)?$", RegexOption.IGNORE_CASE).matches(lower) -> "follow"
            Regex("^(?:please\\s+)?(?:open\\s+(?:the\\s+)?comments?|show\\s+comments?|view\\s+comments?)(?:\\s+(?:on|in)\\s+.+)?$", RegexOption.IGNORE_CASE).matches(lower) -> "comment"
            Regex("^(?:please\\s+)?(?:next\\s+(?:post|video|reel|short|clip|tiktok|snap)|scroll\\s+(?:tiktok|instagram|reels|shorts|x|twitter|reddit|feed|down))?$", RegexOption.IGNORE_CASE).matches(lower) &&
                (lower.contains("next ") || lower.startsWith("scroll ")) -> "scroll_down"
            Regex("^(?:please\\s+)?(?:previous\\s+(?:post|video|reel)|scroll\\s+up)$", RegexOption.IGNORE_CASE).matches(lower) -> "scroll_up"
            Regex("^(?:please\\s+)?(?:open\\s+(?:my\\s+)?(?:dms|direct\\s+messages|inbox))(?:\\s+(?:on|in)\\s+.+)?$", RegexOption.IGNORE_CASE).matches(lower) -> "dms"
            Regex("^(?:please\\s+)?open\\s+(?:my\\s+)?profile(?:\\s+(?:on|in)\\s+.+)?$", RegexOption.IGNORE_CASE).matches(lower) -> "profile"
            Regex("^(?:please\\s+)?(?:open|show|watch)\\s+(?:instagram\\s+)?reels$", RegexOption.IGNORE_CASE).matches(lower) -> "reels"
            else -> null
        } ?: return null

        val effectivePlatform = if (action == "reels" && canonicalPlatform.isBlank()) "Instagram" else canonicalPlatform
        return ParsedSystemCommand(SystemIntentKind.SOCIAL_ACTION, action, effectivePlatform)
    }

    fun extractAndStripAiActions(rawReply: String): Pair<String, List<ParsedSystemCommand>> {
        val commands = mutableListOf<ParsedSystemCommand>()
        actionTagRegex.findAll(rawReply).forEach { match ->
            val name = match.groupValues[1].trim().uppercase(Locale.US)
            val argRaw = match.groupValues[2]
            val parts = if (argRaw.isEmpty()) emptyList() else argRaw.split("|").map { it.trim() }
            when (name) {
                "OPEN_APP" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.OPEN_APP, it))
                }
                "APP_SETTINGS" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.APP_SETTINGS, it))
                }
                "PLATFORM_SEARCH" -> {
                    val platform = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "google"
                    val query = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                    if (query != null) {
                        commands.add(ParsedSystemCommand(SystemIntentKind.PLATFORM_SEARCH, platform, query))
                    }
                }
                "TYPE_TEXT" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.TYPE_TEXT, it, parts.getOrElse(1) { "" }))
                }
                "TAP_TEXT" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.TAP_TEXT, it))
                }
                "SCROLL" -> commands.add(
                    ParsedSystemCommand(SystemIntentKind.SCROLL_SCREEN, parts.firstOrNull()?.ifBlank { "down" } ?: "down")
                )
                "GLOBAL_NAV" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, it))
                }
                "READ_SCREEN" -> commands.add(ParsedSystemCommand(SystemIntentKind.READ_SCREEN))
                "GUIDE_SCREEN" -> commands.add(ParsedSystemCommand(SystemIntentKind.GUIDE_SCREEN, parts.firstOrNull().orEmpty()))
                "SIGNUP_ASSIST" -> commands.add(
                    ParsedSystemCommand(
                        SystemIntentKind.SIGNUP_ASSIST,
                        parts.firstOrNull().orEmpty(),
                        parts.getOrElse(1) { "" }
                    )
                )
                "SIGNIN_ASSIST", "FILL_CREDENTIALS" -> commands.add(
                    ParsedSystemCommand(
                        SystemIntentKind.SIGNIN_ASSIST,
                        parts.firstOrNull().orEmpty(),
                        parts.getOrElse(1) { "" }
                    )
                )
                "FLOATING_ORB" -> commands.add(
                    ParsedSystemCommand(SystemIntentKind.FLOATING_ORB, parts.firstOrNull()?.ifBlank { "open" } ?: "open")
                )
                "CALL" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.CALL_DIAL, it))
                }
                "SMS" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.SEND_SMS, it, parts.getOrElse(1) { "" }))
                }
                "EMAIL" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.SEND_EMAIL, it, parts.getOrElse(1) { "" }))
                }
                "SET_ALARM" -> {
                    val hm = parts.firstOrNull().orEmpty().split(":")
                    val h = hm.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 7
                    val m = hm.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
                    commands.add(ParsedSystemCommand(SystemIntentKind.SET_ALARM, parts.getOrElse(1) { "ZYRAX Alarm" }, hour = h, minute = m))
                }
                "SET_TIMER" -> {
                    val secs = parts.firstOrNull()?.toIntOrNull()?.coerceAtLeast(1) ?: 60
                    commands.add(ParsedSystemCommand(SystemIntentKind.SET_TIMER, parts.getOrElse(1) { "ZYRAX Timer" }, durationSeconds = secs))
                }
                "WEB_SEARCH" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.WEB_SEARCH, it))
                }
                "WEB_LOOKUP" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.WEB_LOOKUP, it))
                }
                "OPEN_URL", "OPEN_CHROME" -> {
                    val rawTarget = parts.firstOrNull()?.takeIf { it.isNotBlank() }
                    if (rawTarget == null) {
                        commands.add(ParsedSystemCommand(SystemIntentKind.OPEN_URL, DEFAULT_BROWSER_URL))
                    } else {
                        val targetLower = rawTarget.lowercase(Locale.US)
                        if (targetLower == "chrome" || targetLower == "google chrome") {
                            commands.add(ParsedSystemCommand(SystemIntentKind.OPEN_APP, "Chrome"))
                        } else if (targetLower in setOf("default", "home", "homepage", "newtab", "new tab")) {
                            commands.add(ParsedSystemCommand(SystemIntentKind.OPEN_URL, DEFAULT_BROWSER_URL))
                        } else {
                            val resolved = extractDirectUrlOrDomain(rawTarget) ?: websiteDirectory[targetLower]
                            if (resolved != null) {
                                commands.add(ParsedSystemCommand(SystemIntentKind.OPEN_URL, resolved))
                            } else {
                                commands.add(ParsedSystemCommand(SystemIntentKind.OPEN_UNKNOWN_WEBSITE, rawTarget))
                            }
                        }
                    }
                }
                "MAPS" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.OPEN_MAPS, it))
                }
                "YOUTUBE" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                    commands.add(ParsedSystemCommand(SystemIntentKind.PLATFORM_SEARCH, "youtube", it))
                }
                "OPEN_SETTINGS" -> commands.add(ParsedSystemCommand(SystemIntentKind.OPEN_SETTINGS, parts.firstOrNull().orEmpty()))
                "CAMERA" -> commands.add(
                    ParsedSystemCommand(SystemIntentKind.OPEN_CAMERA, parts.firstOrNull()?.ifBlank { "rear" } ?: "rear")
                )
                "MEDIA_CONTROL" -> commands.add(
                    ParsedSystemCommand(SystemIntentKind.MEDIA_CONTROL, parts.firstOrNull()?.ifBlank { "play_pause" } ?: "play_pause")
                )
                "MEDIA_PLAY" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { query ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.MEDIA_PLAY_SEARCH, query, parts.getOrElse(1) { "" }))
                }
                "TEXT_CONTACT" -> {
                    val platform = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "WhatsApp"
                    val contact = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: ""
                    val msg = parts.getOrElse(2) { "" }
                    if (contact.isNotBlank()) {
                        commands.add(ParsedSystemCommand(SystemIntentKind.TEXT_CONTACT, platform, "$contact|$msg"))
                    }
                }
                "SOCIAL_ACTION" -> {
                    val action = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "like"
                    val platform = parts.getOrElse(1) { "" }
                    commands.add(ParsedSystemCommand(SystemIntentKind.SOCIAL_ACTION, action, platform))
                }
                "CLICK_INDEX" -> parts.firstOrNull()?.toIntOrNull()?.let { idx ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.CLICK_NODE_INDEX, idx.toString()))
                }
                "SEARCH_IN_APP" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { q ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.SEARCH_IN_APP, q))
                }
                "STUDY_DEVICE" -> commands.add(ParsedSystemCommand(SystemIntentKind.STUDY_DEVICE))
                "VERIFY_VOICE" -> commands.add(ParsedSystemCommand(SystemIntentKind.VERIFY_VOICE))
                "AUTONOMOUS_TASK" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { goal ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.AUTONOMOUS_TASK, goal))
                }
                "MINI_ORB", "SWITCH_TO_MINI_ORB" -> {
                    val modeArg = parts.firstOrNull()?.lowercase(Locale.US).orEmpty()
                    if (modeArg == "close" || modeArg == "sleep") {
                        commands.add(ParsedSystemCommand(SystemIntentKind.ORB_CONTROL, "sleep"))
                    } else {
                        commands.add(ParsedSystemCommand(SystemIntentKind.SWITCH_TO_MINI_ORB))
                    }
                }
                "OPEN_FULL_APP", "FULL_APP" -> commands.add(ParsedSystemCommand(SystemIntentKind.OPEN_FULL_APP))
                "INSTALL_APP" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { app ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.INSTALL_APP, app))
                }
                "READ_NOTIFICATIONS" -> commands.add(ParsedSystemCommand(SystemIntentKind.READ_NOTIFICATIONS))
                "NEWS_RESEARCH" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { topic ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.NEWS_RESEARCH, topic))
                }
                "PRESS_KEY" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { key ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.PRESS_KEY, key))
                }
                "DEVICE_POWER" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { mode ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.DEVICE_POWER, mode))
                }
                "UNLOCK_DEVICE" -> commands.add(ParsedSystemCommand(SystemIntentKind.UNLOCK_DEVICE))
                "ENTER_PIN", "PIN" -> parts.firstOrNull()
                    ?.filter { it.isDigit() }
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { digits ->
                        val submit = parts.getOrNull(1)?.lowercase(Locale.US) !in setOf("false", "no", "0")
                        commands.add(ParsedSystemCommand(SystemIntentKind.ENTER_PIN, digits, submit.toString()))
                    }
                "SCHEDULE_TASK" -> {
                    val whenSpec = parts.getOrNull(0).orEmpty()
                    val repeatArg = parts.getOrNull(1).orEmpty()
                    val titleArg = parts.getOrNull(2).orEmpty()
                    val cmdArg = parts.getOrNull(3).orEmpty()
                    val spec = ScheduledAutomationEngine.parseAiScheduleTag(whenSpec, repeatArg, titleArg, cmdArg)
                    if (spec != null) {
                        commands.add(
                            ParsedSystemCommand(
                                kind = SystemIntentKind.SCHEDULE_TASK,
                                primaryArg = "${spec.triggerAtMs}|${spec.repeatDaily}|${spec.title}",
                                secondaryArg = spec.commandPrompt
                            )
                        )
                    }
                }
                "LIST_AUTOMATIONS" -> commands.add(ParsedSystemCommand(SystemIntentKind.LIST_AUTOMATIONS))
                "CANCEL_AUTOMATION" -> commands.add(ParsedSystemCommand(SystemIntentKind.CANCEL_AUTOMATION, parts.firstOrNull().orEmpty()))
                "DEVICE_SETTING" -> {
                    val setting = normalizeSettingName(parts.getOrNull(0).orEmpty().ifBlank { "general" })
                    val mode = parts.getOrNull(1)?.lowercase(Locale.US)?.ifBlank { "open" } ?: "open"
                    commands.add(ParsedSystemCommand(SystemIntentKind.DEVICE_SETTING_CONTROL, setting, mode))
                }
                "MULTI_TOUCH" -> {
                    val mode = parts.getOrNull(0)?.lowercase(Locale.US)?.ifBlank { "pinch_out" } ?: "pinch_out"
                    val rest = parts.drop(1).map { it.trim() }.filter { it.isNotBlank() }
                    val arg = if (mode in setOf("pinch_in", "pinch_out", "zoom_in", "zoom_out")) {
                        (parseIntensityArg(rest.firstOrNull().orEmpty()) ?: 1.0f).toString()
                    } else if (rest.isNotEmpty()) {
                        rest.joinToString("|")
                    } else {
                        "1.0"
                    }
                    commands.add(ParsedSystemCommand(SystemIntentKind.MULTI_TOUCH, mode, arg))
                }
                "TAP_AT" -> {
                    val x = parts.getOrNull(0)?.removeSuffix("%")?.toFloatOrNull()
                    val y = parts.getOrNull(1)?.removeSuffix("%")?.toFloatOrNull()
                    val count = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(1, 5) ?: 1
                    val holdMs = parts.getOrNull(3)?.toLongOrNull()?.coerceIn(40L, 5_000L) ?: 55L
                    if (x != null && y != null) {
                        commands.add(ParsedSystemCommand(SystemIntentKind.TAP_AT, "$x|$y", "$count|$holdMs"))
                    }
                }
                "SWIPE" -> {
                    val sx = parts.getOrNull(0)?.removeSuffix("%")?.toFloatOrNull()
                    val sy = parts.getOrNull(1)?.removeSuffix("%")?.toFloatOrNull()
                    val ex = parts.getOrNull(2)?.removeSuffix("%")?.toFloatOrNull()
                    val ey = parts.getOrNull(3)?.removeSuffix("%")?.toFloatOrNull()
                    val durMs = parts.getOrNull(4)?.toLongOrNull()?.coerceIn(80L, 2_500L) ?: 280L
                    if (sx != null && sy != null && ex != null && ey != null) {
                        commands.add(ParsedSystemCommand(SystemIntentKind.SWIPE_COORDS, "$sx|$sy|$ex|$ey", durMs.toString()))
                    }
                }
                "WAIT" -> {
                    val ms = parts.firstOrNull()?.toLongOrNull()?.coerceIn(100L, 10_000L) ?: 1_000L
                    commands.add(ParsedSystemCommand(SystemIntentKind.UI_WAIT, ms.toString()))
                }
                "FREE_SCROLL" -> {
                    val dir = parts.getOrNull(0)?.lowercase(Locale.US)?.ifBlank { "down" } ?: "down"
                    val mode = parts.getOrElse(1) { "single" }.lowercase(Locale.US)
                    commands.add(ParsedSystemCommand(SystemIntentKind.FREE_ROAM_SCROLL, dir, mode))
                }
                "VISUAL_FEEDBACK" -> {
                    val target = parts.getOrNull(0)?.lowercase(Locale.US)?.ifBlank { "tap" } ?: "tap"
                    val rawState = parts.getOrElse(1) { "on" }.lowercase(Locale.US)
                    val enabled = rawState in setOf("on", "true", "enable", "enabled", "show", "yes")
                    commands.add(ParsedSystemCommand(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, target, enabled.toString()))
                }
                "DELEGATE_CAPABILITY" -> {
                    val cap = parts.getOrNull(0)?.lowercase(Locale.US)?.ifBlank { "general" } ?: "general"
                    val goal = parts.getOrElse(1) { cap }
                    commands.add(ParsedSystemCommand(SystemIntentKind.DELEGATE_CAPABILITY, cap, goal))
                }
                "PASTE" -> {
                    commands.add(ParsedSystemCommand(SystemIntentKind.PASTE_TEXT, parts.getOrNull(0).orEmpty(), parts.getOrElse(1) { "" }))
                }
                "COPY" -> {
                    commands.add(ParsedSystemCommand(SystemIntentKind.COPY_TEXT, parts.getOrNull(0).orEmpty()))
                }
                "EDIT_TEXT" -> {
                    val op = parts.getOrNull(0)?.lowercase(Locale.US)?.ifBlank { "clear" } ?: "clear"
                    val field = parts.getOrElse(1) { "" }
                    commands.add(ParsedSystemCommand(SystemIntentKind.EDIT_TEXT_ACTION, op, field))
                }
                "LONG_PRESS" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { target ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.LONG_PRESS_TEXT, target))
                }
                "DOUBLE_TAP" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { target ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.DOUBLE_TAP_TEXT, target))
                }
                "SCROLL_TO" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { target ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.SCROLL_TO_TEXT, target))
                }
                "SCROLL_REGION" -> {
                    val target = parts.getOrNull(0)?.trim().orEmpty().ifBlank { "center" }
                    val dir = parts.getOrNull(1)?.lowercase(Locale.US)?.trim().orEmpty().ifBlank { "down" }
                    commands.add(ParsedSystemCommand(SystemIntentKind.SCROLL_REGION, target, dir))
                }
                "TRIPLE_TAP" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { target ->
                    commands.add(ParsedSystemCommand(SystemIntentKind.TRIPLE_TAP_TEXT, target))
                }
                "DRAG_DROP" -> {
                    val fromSpec = parts.getOrNull(0)?.trim().orEmpty()
                    val toSpec = parts.getOrNull(1)?.trim().orEmpty()
                    if (fromSpec.isNotBlank() && toSpec.isNotBlank()) {
                        commands.add(ParsedSystemCommand(SystemIntentKind.DRAG_DROP, fromSpec, toSpec))
                    }
                }
                "SLIDER_SCRUB" -> {
                    val targetSpec = parts.getOrNull(0)?.trim().orEmpty()
                    val valSpec = parts.getOrElse(1) { "50%" }.trim().ifBlank { "50%" }
                    commands.add(ParsedSystemCommand(SystemIntentKind.SLIDER_SCRUB, targetSpec, valSpec))
                }
                "GESTURE" -> {
                    val mode = parts.getOrNull(0)?.lowercase(Locale.US)?.trim().orEmpty()
                    if (mode.isNotBlank()) {
                        val arg = parts.drop(1).map { it.trim() }.filter { it.isNotBlank() }.joinToString("|")
                        commands.add(ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, mode, arg))
                    }
                }
                "QUICK_SETTINGS" -> parts.firstOrNull()?.takeIf { it.isNotBlank() }?.let { tile ->
                    val actionMode = parts.getOrElse(1) { "toggle" }.lowercase(Locale.US).ifBlank { "toggle" }
                    commands.add(ParsedSystemCommand(SystemIntentKind.QUICK_SETTINGS_TILE, tile, actionMode))
                }
                "FIND_PERSON" -> {
                    when {
                        parts.size >= 2 -> {
                            val first = parts[0].trim()
                            val second = parts[1].trim()
                            val followUp = parts.getOrElse(2) { "" }.trim()
                            if (second.isNotBlank()) {
                                commands.add(ParsedSystemCommand(SystemIntentKind.FIND_PERSON, "$first|$second", followUp))
                            } else if (first.isNotBlank()) {
                                commands.add(ParsedSystemCommand(SystemIntentKind.FIND_PERSON, "|$first", followUp))
                            }
                        }
                        parts.size == 1 && parts[0].isNotBlank() -> {
                            commands.add(ParsedSystemCommand(SystemIntentKind.FIND_PERSON, "|${parts[0].trim()}"))
                        }
                    }
                }
                "MUSIC_RECOMMEND" -> {
                    commands.add(
                        ParsedSystemCommand(
                            SystemIntentKind.MUSIC_RECOMMEND,
                            parts.getOrNull(0)?.trim().orEmpty(),
                            parts.getOrElse(1) { "" }.trim()
                        )
                    )
                }
                "MUSIC_CHANGE_SOURCE" -> {
                    commands.add(
                        ParsedSystemCommand(
                            SystemIntentKind.MUSIC_CHANGE_SOURCE,
                            parts.firstOrNull()?.trim().orEmpty()
                        )
                    )
                }
                "SHARE_TO_APP" -> {
                    val plat = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: "Telegram"
                    val note = parts.getOrElse(1) { "" }
                    commands.add(ParsedSystemCommand(SystemIntentKind.SHARE_TO_APP, plat, note))
                }
                "PRIVATE_API" -> {
                    val pluginTarget = parts.getOrNull(0)?.trim().orEmpty()
                    val payload = parts.getOrElse(1) { "" }.trim()
                    if (pluginTarget.isNotBlank()) {
                        commands.add(ParsedSystemCommand(SystemIntentKind.PRIVATE_API, pluginTarget, payload))
                    }
                }
                "SCREEN_INTEL" -> {
                    val mode = parts.getOrNull(0)?.lowercase(Locale.US)?.trim().orEmpty().ifBlank { "summarize" }
                    val detail = parts.getOrElse(1) { "" }.trim()
                    commands.add(ParsedSystemCommand(SystemIntentKind.SCREEN_INTEL, mode, detail))
                }
                "CLIPBOARD_ACTION" -> {
                    val mode = parts.getOrNull(0)?.lowercase(Locale.US)?.trim().orEmpty().ifBlank { "read" }
                    val detail = parts.getOrElse(1) { "" }.trim()
                    commands.add(ParsedSystemCommand(SystemIntentKind.CLIPBOARD_ACTION, mode, detail))
                }
                "SAVE_MACRO" -> {
                    val trigger = parts.getOrNull(0)?.trim().orEmpty()
                    val steps = parts.getOrElse(1) { "" }.trim()
                    if (trigger.isNotBlank() && steps.isNotBlank()) {
                        commands.add(ParsedSystemCommand(SystemIntentKind.SAVE_MACRO, trigger, steps))
                    }
                }
                "RUN_MACRO" -> {
                    val trigger = parts.getOrNull(0)?.trim().orEmpty()
                    if (trigger.isNotBlank()) {
                        commands.add(ParsedSystemCommand(SystemIntentKind.RUN_MACRO, trigger))
                    }
                }
                "LIST_MACROS" -> commands.add(ParsedSystemCommand(SystemIntentKind.LIST_MACROS))
                "VISION_SCAN" -> {
                    val promptOrMode = parts.firstOrNull()?.trim().orEmpty().ifBlank { "Identify what you see in front of me." }
                    commands.add(ParsedSystemCommand(SystemIntentKind.VISION_SCAN, promptOrMode))
                }
                "FLASHLIGHT", "TORCH" -> {
                    val mode = parts.firstOrNull()?.lowercase(Locale.US)?.trim().orEmpty().ifBlank { "toggle" }
                    commands.add(ParsedSystemCommand(SystemIntentKind.FLASHLIGHT_CONTROL, mode))
                }
                "COGNITIVE_MODE", "COPILOT_MODE" -> {
                    val mode = parts.firstOrNull()?.uppercase(Locale.US)?.trim().orEmpty().ifBlank { "AUTONOMOUS" }
                    commands.add(ParsedSystemCommand(SystemIntentKind.COGNITIVE_MODE, mode))
                }
                "SYSTEM_DIAGNOSTICS", "DIAGNOSTICS" -> {
                    commands.add(ParsedSystemCommand(SystemIntentKind.SYSTEM_DIAGNOSTICS, parts.firstOrNull()?.trim().orEmpty()))
                }
                "COUNCIL_DEBATE", "MULTI_AGENT" -> {
                    val q = parts.firstOrNull()?.trim().orEmpty()
                    if (q.isNotBlank()) commands.add(ParsedSystemCommand(SystemIntentKind.COUNCIL_DEBATE, q))
                }
                "DEEP_RESEARCH", "DOSSIER" -> {
                    val topic = parts.firstOrNull()?.trim().orEmpty()
                    if (topic.isNotBlank()) commands.add(ParsedSystemCommand(SystemIntentKind.DEEP_RESEARCH, topic))
                }
                "BINAURAL_SYNTH", "FOCUS_AUDIO" -> {
                    val presetOrStop = parts.firstOrNull()?.trim().orEmpty().ifBlank { "gamma" }
                    val mins = parts.getOrNull(1)?.toIntOrNull()
                    commands.add(ParsedSystemCommand(SystemIntentKind.BINAURAL_SYNTH, presetOrStop, "", durationSeconds = mins))
                }
                "INTERPRETER", "TRANSLATE_VOICE" -> {
                    val lang = parts.firstOrNull()?.trim().orEmpty().ifBlank { "Spanish" }
                    val txt = parts.getOrNull(1)?.trim().orEmpty()
                    if (txt.isNotBlank()) commands.add(ParsedSystemCommand(SystemIntentKind.INTERPRETER, lang, txt))
                }
                "GENERATE_QR", "QR_CODE" -> {
                    val payload = parts.firstOrNull()?.trim().orEmpty()
                    if (payload.isNotBlank()) commands.add(ParsedSystemCommand(SystemIntentKind.GENERATE_QR, payload))
                }
                "GPS_LOCATION", "SOLAR_HUD" -> {
                    commands.add(ParsedSystemCommand(SystemIntentKind.GPS_LOCATION, parts.firstOrNull()?.trim().orEmpty()))
                }
                "OPEN_LAB" -> {
                    val tab = parts.firstOrNull()?.lowercase(Locale.US)?.trim().orEmpty().ifBlank { "hyper lab" }
                    commands.add(ParsedSystemCommand(SystemIntentKind.NAVIGATE_SECTION, tab))
                }
                "CALL_CONTROL" -> {
                    val sub = parts.firstOrNull()?.lowercase(Locale.US)?.trim().orEmpty().ifBlank { "answer" }
                    commands.add(ParsedSystemCommand(SystemIntentKind.CALL_CONTROL, sub))
                }
                "HISTORY_RECALL" -> {
                    val mode = parts.firstOrNull()?.lowercase(Locale.US)?.trim().orEmpty().ifBlank { "recent" }
                    val query = parts.getOrNull(1)?.trim().orEmpty()
                    commands.add(ParsedSystemCommand(SystemIntentKind.HISTORY_RECALL, mode, query))
                }
                "SCAN_MODELS" -> {
                    commands.add(ParsedSystemCommand(SystemIntentKind.SCAN_MODELS, parts.firstOrNull()?.trim().orEmpty()))
                }
                "OMNI_CORE" -> {
                    val subAction = parts.firstOrNull()?.lowercase(Locale.US)?.trim().orEmpty().ifBlank { "open" }
                    val payload = parts.drop(1).joinToString("|").trim()
                    commands.add(ParsedSystemCommand(SystemIntentKind.OMNI_CORE, subAction, payload))
                }
                "DELETE_MESSAGE" -> {
                    val mode = parts.firstOrNull()?.lowercase(Locale.US)?.trim().orEmpty().ifBlank { "sent" }
                    val target = parts.getOrNull(1)?.trim().orEmpty()
                    commands.add(ParsedSystemCommand(SystemIntentKind.DELETE_MESSAGE, mode, target))
                }
                "REPLY_NOTIFICATION" -> {
                    val replyText = parts.joinToString("|").trim()
                    commands.add(ParsedSystemCommand(SystemIntentKind.REPLY_NOTIFICATION, replyText))
                }
            }
        }
        val cleaned = MemoryConsolidator.extractAndStripMemoryTags(
            rawReply
                .replace(actionTagRegex, "")
                .replace(hudTitleTagRegex, "")
        ).cleanText
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
        return cleaned to commands
    }

    fun listInstalledLauncherApps(context: Context): List<InstalledAppSummary> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }
        return resolved
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm).toString().trim()
                if (label.isBlank()) return@mapNotNull null
                InstalledAppSummary(appName = label, packageName = pkg)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.appName.lowercase(Locale.US) }
    }

    fun buildPlatformSearchUrl(platform: String, query: String): Pair<String, String> {
        val encoded = Uri.encode(query)
        return when (platform.lowercase(Locale.US).trim()) {
            "youtube", "yt" -> "YouTube" to "https://www.youtube.com/results?search_query=$encoded"
            "reddit" -> "Reddit" to "https://www.reddit.com/search/?q=$encoded"
            "x", "twitter" -> "X" to "https://x.com/search?q=$encoded"
            "tiktok" -> "TikTok" to "https://www.tiktok.com/search?q=$encoded"
            "instagram" -> "Instagram" to "https://www.instagram.com/explore/search/keyword/?q=$encoded"
            "github" -> "GitHub" to "https://github.com/search?q=$encoded"
            "wikipedia", "wiki" -> "Wikipedia" to "https://en.wikipedia.org/wiki/Special:Search?search=$encoded"
            "amazon" -> "Amazon" to "https://www.amazon.com/s?k=$encoded"
            "play store", "google play" -> "Play Store" to "https://play.google.com/store/search?q=$encoded&c=apps"
            "binance" -> "Binance" to "https://www.binance.com/en/markets/overview?q=$encoded"
            "tradingview" -> {
                val compactTicker = query.trim().uppercase(Locale.US).replace(Regex("[/\\s-]"), "")
                val looksLikeTicker = compactTicker.matches(Regex("^[A-Z0-9]{2,12}$")) && !query.trim().contains(' ')
                val tvUrl = if (looksLikeTicker) {
                    "https://www.tradingview.com/chart/?symbol=${Uri.encode(compactTicker)}"
                } else {
                    "https://www.tradingview.com/search/?query=$encoded"
                }
                "TradingView" to tvUrl
            }
            "duckduckgo" -> "DuckDuckGo" to "https://duckduckgo.com/?q=$encoded"
            "facebook" -> "Facebook" to "https://www.facebook.com/search/top/?q=$encoded"
            "linkedin" -> "LinkedIn" to "https://www.linkedin.com/search/results/all/?keywords=$encoded"
            else -> "Google" to "https://www.google.com/search?q=$encoded"
        }
    }

    private const val DEFAULT_BROWSER_URL = "https://www.google.com"

    fun openWebsiteInChrome(context: Context, rawUrl: String, showFloatingOrb: Boolean = true): SystemExecutionResult {
        val safeUrl = WebKnowledgeClient.sanitizePublicHttpUrl(rawUrl)
            ?: return SystemExecutionResult(
                handled = true,
                replyText = "That web link wasn't a valid public http/https URL, Sir. Please share the exact website link (for example example.com).",
                actionLabel = "Link Needed",
                launchedTarget = false
            )

        if (showFloatingOrb && Settings.canDrawOverlays(context)) {
            JarvisFloatingOrbService.start(context, expandBubble = false)
        }

        val chromeIntent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
            setPackage("com.android.chrome")
        }
        val chromeTry = launchIntent(
            context = context,
            intent = chromeIntent,
            successReply = "Opening $safeUrl in Google Chrome, Sir. Ask me anytime if you'd like me to read, analyze, or fill details on the page.",
            failureReply = "",
            actionLabel = "Chrome Browser"
        )
        if (chromeTry.launchedTarget) return chromeTry

        return launchIntent(
            context = context,
            intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)),
            successReply = "Opening $safeUrl in your browser, Sir.",
            failureReply = "No web browser was found on this device to open $safeUrl, Sir.",
            actionLabel = "Open URL"
        )
    }

    internal fun parseNewsResearchCommand(trimmed: String, lower: String): ParsedSystemCommand? {
        if (lower.startsWith("open ") && lower.contains("news app")) return null
        if (lower == "news tab" || lower == "open news") return null
        val explicitNewsTrigger =
            lower.contains("kenyan news") || lower.contains("kenya news") || lower.contains("news in kenya") ||
                lower.contains("daily nation") || lower.contains("citizen tv") || lower.contains("citizen digital") ||
                lower.contains("latest news") || lower.contains("world news") || lower.contains("tech news") ||
                lower.contains("technology news") || lower.contains("business news") || lower.contains("sports news") ||
                lower.contains("football news") || lower.contains("crypto news") || lower.contains("market news") ||
                lower.contains("breaking news") || lower.contains("today's news") || lower.contains("todays news") ||
                lower.contains("yesterday's news") || lower.contains("yesterdays news") ||
                lower.contains("weather today") || lower.contains("weather in ") || lower.contains("what's the weather") ||
                lower.contains("traffic update") || lower.contains("traffic in ") ||
                Regex("^(?:give\\s+me|tell\\s+me|what(?:'s|\\s+is)|check|read|get|fetch|any|top)?\\s*(?:the\\s+)?(?:latest\\s+|top\\s+|recent\\s+)?news\\b").containsMatchIn(lower) ||
                Regex("\\bnews\\s+(?:about|on|for|from|of|in)\\b").containsMatchIn(lower) ||
                Regex("\\bwhat\\s+happened\\s+(?:in|on|yesterday|last\\s+week|last\\s+month|(?:19|20)\\d{2})\\b").containsMatchIn(lower)
        return if (explicitNewsTrigger) ParsedSystemCommand(SystemIntentKind.NEWS_RESEARCH, trimmed) else null
    }

    suspend fun execute(context: Context, command: ParsedSystemCommand): SystemExecutionResult {
        return when (command.kind) {
            SystemIntentKind.OPEN_APP -> launchInstalledApp(context, command.primaryArg)
            SystemIntentKind.APP_SETTINGS -> openSpecificAppSettings(context, command.primaryArg)
            SystemIntentKind.CALL_DIAL -> launchIntent(
                context = context,
                intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(command.primaryArg)}")),
                successReply = "Opening your dialer with ${command.primaryArg}, Sir.",
                failureReply = "I could not open a phone dialer on this device, Sir.",
                actionLabel = "System Dialer"
            )
            SystemIntentKind.SEND_SMS -> {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(command.primaryArg)}")).apply {
                    if (command.secondaryArg.isNotBlank()) putExtra("sms_body", command.secondaryArg)
                }
                launchIntent(
                    context = context,
                    intent = intent,
                    successReply = "Opening your messaging app for ${command.primaryArg}, Sir.",
                    failureReply = "No SMS messaging app was found on this device, Sir.",
                    actionLabel = "System SMS"
                )
            }
            SystemIntentKind.SEND_EMAIL -> {
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(command.primaryArg)}")).apply {
                    if (command.secondaryArg.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, command.secondaryArg)
                }
                launchIntent(
                    context = context,
                    intent = intent,
                    successReply = "Composing an email to ${command.primaryArg}, Sir.",
                    failureReply = "No email app was found on this device, Sir.",
                    actionLabel = "System Email"
                )
            }
            SystemIntentKind.SET_ALARM -> {
                val h = (command.hour ?: 7).coerceIn(0, 23)
                val m = (command.minute ?: 0).coerceIn(0, 59)
                val label = command.primaryArg.ifBlank { "ZYRAX Alarm" }
                val timeText = ZyraxReliabilityCore.format12Hour(h, m)
                // Always schedule a guaranteed Doze-exempt AlarmManager.setAlarmClock backup first
                val (backupOk, _) = ZyraxReliabilityCore.scheduleGuaranteedBackupAlarm(context, h, m, label)
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, h)
                    putExtra(AlarmClock.EXTRA_MINUTES, m)
                    putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    // Keep Clock UI visible so OEM Clock apps actually persist the alarm instead of silently dropping it
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                }
                val clockRes = launchIntent(
                    context = context,
                    intent = intent,
                    successReply = "Alarm scheduled for $timeText ($label), Rocky.",
                    failureReply = "No Clock app handler was found on this device.",
                    actionLabel = "System Alarm"
                )
                when {
                    backupOk && clockRes.launchedTarget -> SystemExecutionResult(
                        handled = true,
                        replyText = "Alarm set for $timeText ($label). I also armed a Doze-exempt ZYRAX backup alarm — confirm the Clock screen if prompted.",
                        actionLabel = "Guaranteed Alarm",
                        launchedTarget = true
                    )
                    backupOk && !clockRes.launchedTarget -> SystemExecutionResult(
                        handled = true,
                        replyText = "Your Clock app wasn't reachable, so I armed a guaranteed ZYRAX backup alarm for $timeText ($label). Make sure notifications are allowed.",
                        actionLabel = "Backup Alarm Armed",
                        launchedTarget = true
                    )
                    !backupOk && clockRes.launchedTarget -> SystemExecutionResult(
                        handled = true,
                        replyText = "Opened your Clock app for $timeText ($label) — please tap Save to lock it in (exact backup alarm permission wasn't available).",
                        actionLabel = "Clock Alarm Opened",
                        launchedTarget = true
                    )
                    else -> SystemExecutionResult(
                        handled = true,
                        replyText = "I couldn't schedule the alarm for $timeText (${ZyraxFailureCode.UNSUPPORTED_BY_APP.code}). No Clock handler responded and exact alarm scheduling was blocked.",
                        actionLabel = "Alarm Failed",
                        launchedTarget = false
                    )
                }
            }
            SystemIntentKind.SET_TIMER -> {
                val secs = command.durationSeconds ?: 60
                val spokenDuration = when {
                    secs >= 3600 && secs % 3600 == 0 -> "${secs / 3600} hour${if (secs == 3600) "" else "s"}"
                    secs >= 60 && secs % 60 == 0 -> "${secs / 60} minute${if (secs == 60) "" else "s"}"
                    else -> "$secs seconds"
                }
                val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, secs)
                    putExtra(AlarmClock.EXTRA_MESSAGE, command.primaryArg.ifBlank { "ZYRAX Timer" })
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
                launchIntent(
                    context = context,
                    intent = intent,
                    successReply = "Timer started for $spokenDuration, Rocky.",
                    failureReply = "No Clock timer handler is available on this device, Sir.",
                    actionLabel = "System Timer"
                )
            }
            SystemIntentKind.ADD_CALENDAR_EVENT -> {
                val intent = Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    putExtra(CalendarContract.Events.TITLE, command.primaryArg)
                }
                launchIntent(
                    context = context,
                    intent = intent,
                    successReply = "Opening your calendar to schedule \"${command.primaryArg}\", Sir.",
                    failureReply = "No Calendar app was found on this device, Sir.",
                    actionLabel = "System Calendar"
                )
            }
            SystemIntentKind.WEB_SEARCH -> {
                val query = command.primaryArg
                val url = "https://www.google.com/search?q=${Uri.encode(query)}"
                val chromeResult = openWebsiteInChrome(context, url)
                if (chromeResult.launchedTarget) {
                    chromeResult.copy(replyText = "Searching online in Chrome for \"$query\", Sir.", actionLabel = "Chrome Search")
                } else {
                    val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply { putExtra(SearchManager.QUERY, query) }
                    launchIntent(
                        context = context,
                        intent = searchIntent,
                        successReply = "Searching the web for \"$query\", Sir.",
                        failureReply = "No web browser is available to search \"$query\", Sir.",
                        actionLabel = "Web Search"
                    )
                }
            }
            SystemIntentKind.PLATFORM_SEARCH -> {
                val (label, url) = buildPlatformSearchUrl(command.primaryArg, command.secondaryArg)
                val res = openWebsiteInChrome(context, url)
                if (res.launchedTarget) {
                    res.copy(
                        replyText = "Searching $label in Chrome for \"${command.secondaryArg}\", Sir.",
                        actionLabel = "$label Search"
                    )
                } else res
            }
            SystemIntentKind.OPEN_URL -> openWebsiteInChrome(context, command.primaryArg)
            SystemIntentKind.OPEN_MAPS -> launchIntent(
                context = context,
                intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(command.primaryArg)}")),
                successReply = "Launching Maps for \"${command.primaryArg}\", Sir.",
                failureReply = "No navigation or maps app was found on this device, Sir.",
                actionLabel = "Maps Navigation"
            )
            SystemIntentKind.PLAY_YOUTUBE -> openWebsiteInChrome(
                context,
                "https://www.youtube.com/results?search_query=${Uri.encode(command.primaryArg)}"
            )
            SystemIntentKind.OPEN_CAMERA -> MediaAndCameraController.launchCamera(context, command.primaryArg.ifBlank { "rear" })
            SystemIntentKind.OPEN_VIDEO_CAMERA -> MediaAndCameraController.launchCamera(context, "video")
            SystemIntentKind.MEDIA_CONTROL -> MediaAndCameraController.controlPlayback(context, command.primaryArg)
            SystemIntentKind.MEDIA_PLAY_SEARCH -> MediaAndCameraController.playMediaSearch(context, command.primaryArg, command.secondaryArg)
            SystemIntentKind.OPEN_SETTINGS -> openSystemSettings(context, command.primaryArg)
            SystemIntentKind.TYPE_TEXT -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(
                        handled = true,
                        replyText = "Screen Helper isn't turned on yet, Sir. Enable Screen Helper on Home or Settings so I can write directly inside other apps.",
                        actionLabel = "Screen Helper Needed"
                    )
                } else {
                    val outcome = JarvisAccessibilityClient.typeIntoActiveOrMatchingField(
                        context,
                        command.primaryArg,
                        command.secondaryArg
                    )
                    SystemExecutionResult(true, outcome.message, "App Typing", outcome.success)
                }
            }
            SystemIntentKind.TAP_TEXT -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(
                        handled = true,
                        replyText = "Turn on Screen Helper in Home or Settings first, Sir, so I can tap buttons and tabs for you.",
                        actionLabel = "Screen Helper Needed"
                    )
                } else {
                    val tapOutcome = JarvisAccessibilityClient.clickNodeByText(context, command.primaryArg)
                    val finalOutcome = if (!tapOutcome.success &&
                        command.primaryArg.trim().lowercase(Locale.US) in setOf("send", "search", "next", "done", "go", "submit")
                    ) {
                        val keyFallback = JarvisAccessibilityClient.pressKeyboardKey(context, command.primaryArg)
                        if (keyFallback.success) keyFallback else tapOutcome
                    } else {
                        tapOutcome
                    }
                    SystemExecutionResult(true, finalOutcome.message, "Screen Tap", finalOutcome.success)
                }
            }
            SystemIntentKind.PRESS_KEY -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(
                        handled = true,
                        replyText = "Turn on Screen Helper in Home or Settings first, Sir, so I can press keyboard keys for you.",
                        actionLabel = "Screen Helper Needed"
                    )
                } else {
                    val outcome = JarvisAccessibilityClient.pressKeyboardKey(context, command.primaryArg)
                    SystemExecutionResult(true, outcome.message, "Key Press", outcome.success)
                }
            }
            SystemIntentKind.SCROLL_SCREEN -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(
                        handled = true,
                        replyText = "Enable Screen Helper on Home or Settings first, Sir, so I can scroll your screen.",
                        actionLabel = "Screen Helper Needed"
                    )
                } else {
                    val forward = !command.primaryArg.equals("up", ignoreCase = true)
                    val outcome = JarvisAccessibilityClient.scrollScreen(context, forward)
                    SystemExecutionResult(true, outcome.message, "Screen Scroll", outcome.success)
                }
            }
            SystemIntentKind.CLICK_NODE_INDEX -> {
                val idx = command.primaryArg.toIntOrNull() ?: -1
                if (!JarvisAccessibilityClient.ensureConnected(context) || idx <= 0) {
                    SystemExecutionResult(true, "Turn on Screen Helper first to click element #$idx, Sir.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.clickIndexedNode(context, idx)
                    SystemExecutionResult(true, outcome.message, "Smart Tap", outcome.success)
                }
            }
            SystemIntentKind.SEARCH_IN_APP -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper first so I can search inside this app, Sir.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.findAndTapSearchAndType(context, command.primaryArg)
                    SystemExecutionResult(true, outcome.message, "In-App Search", outcome.success)
                }
            }
            SystemIntentKind.SOCIAL_ACTION -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(
                        handled = true,
                        replyText = "Turn on Screen Helper on Home or Settings first, Sir, so I can control social apps for you.",
                        actionLabel = "Screen Helper Needed"
                    )
                } else {
                    val outcome = JarvisAccessibilityClient.performSocialAction(context, command.primaryArg, command.secondaryArg)
                    SystemExecutionResult(true, outcome.message, "Social Navigation", outcome.success)
                }
            }
            SystemIntentKind.GLOBAL_NAV -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(
                        handled = true,
                        replyText = "Enable Screen Helper on Home or Settings first, Sir, so I can navigate system screens like Back, Home, and Notifications.",
                        actionLabel = "Screen Helper Needed"
                    )
                } else {
                    val outcome = JarvisAccessibilityClient.performGlobalNavigation(context, command.primaryArg)
                    SystemExecutionResult(true, outcome.message, "System Navigation", outcome.success)
                }
            }
            SystemIntentKind.READ_SCREEN -> {
                val summary = JarvisAccessibilityClient.readScreenSummary(context)
                if (summary == null) {
                    SystemExecutionResult(
                        handled = true,
                        replyText = "Turn on Screen Helper in Home or Settings first, Sir, so I can read what's on your screen.",
                        actionLabel = "Screen Helper Needed"
                    )
                } else {
                    SystemExecutionResult(
                        true,
                        summary.ifBlank { "No visible screen text was exposed by the active window, Sir." },
                        "Screen Reader",
                        true
                    )
                }
            }
            SystemIntentKind.GUIDE_SCREEN -> {
                val guide = JarvisAccessibilityClient.analyzeCurrentFlowStep(context)
                val playbook = AppUiFlowGuide.formatGuidedVoiceSummary(
                    listOfNotNull(command.primaryArg, guide?.spokenGuidance).joinToString(" ")
                )
                when {
                    guide != null && playbook != null -> SystemExecutionResult(
                        handled = true,
                        replyText = "$playbook Current screen check: ${guide.spokenGuidance}",
                        actionLabel = "Guided Playbook",
                        launchedTarget = true
                    )
                    guide != null -> SystemExecutionResult(true, guide.spokenGuidance, "Step Guidance", true)
                    playbook != null -> SystemExecutionResult(true, playbook, "App Flow Guide", true)
                    else -> SystemExecutionResult(
                        handled = true,
                        replyText = "Turn on Screen Helper in Home or Settings first, Sir, or tell me the app screen name (like Thinkorswim order ticket or IBKR TWS) so I can walk you through step by step.",
                        actionLabel = "Screen Helper Needed"
                    )
                }
            }
            SystemIntentKind.SHARE_TO_APP -> {
                val targetApp = command.primaryArg.ifBlank { "Telegram" }
                val launched = launchInstalledApp(context, targetApp)
                if (launched.launchedTarget) {
                    SystemExecutionResult(
                        handled = true,
                        replyText = "Opened $targetApp so you can select the chat and send your screenshot or update, Sir.",
                        actionLabel = "$targetApp Share",
                        launchedTarget = true
                    )
                } else {
                    launched
                }
            }
            SystemIntentKind.SIGNUP_ASSIST -> handleCredentialAssist(context, command.primaryArg, command.secondaryArg, isSignIn = false)
            SystemIntentKind.SIGNIN_ASSIST -> handleCredentialAssist(context, command.primaryArg, command.secondaryArg, isSignIn = true)
            SystemIntentKind.FLOATING_ORB -> handleFloatingOrbCommand(context, command.primaryArg)
            SystemIntentKind.DEVICE_STATUS -> SystemExecutionResult(
                handled = true,
                replyText = buildSystemTelemetryReport(context),
                actionLabel = "Device Telemetry"
            )
            SystemIntentKind.TIME_DATE -> {
                val formatted = SimpleDateFormat("EEEE, MMMM d, yyyy 'at' h:mm a", Locale.getDefault()).format(Date())
                SystemExecutionResult(
                    handled = true,
                    replyText = "It is currently $formatted, Sir.",
                    actionLabel = "Clock"
                )
            }
            SystemIntentKind.MULTI_TOUCH -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(
                        handled = true,
                        replyText = "Turn on Screen Helper in Home or Settings first, Sir, so I can perform multi-touch gestures.",
                        actionLabel = "Screen Helper Needed"
                    )
                } else {
                    val mode = command.primaryArg.lowercase(Locale.US).trim()
                    val subParts = command.secondaryArg.split("|").map { it.trim() }
                    val parsedLevel = parseIntensityArg(subParts.firstOrNull().orEmpty()) ?: 1.0f
                    val outcome = when {
                        mode == "pinch_out" || mode == "zoom_in" ->
                            JarvisAccessibilityClient.performPinchZoom(context, zoomIn = true, intensity = parsedLevel)
                        mode == "pinch_in" || mode == "zoom_out" ->
                            JarvisAccessibilityClient.performPinchZoom(context, zoomIn = false, intensity = parsedLevel)
                        mode.startsWith("two_finger_scroll_") ->
                            JarvisAccessibilityClient.performTwoFingerScroll(context, mode.removePrefix("two_finger_scroll_"))
                        mode == "multi_finger_double_tap" ->
                            JarvisAccessibilityClient.performMultiFingerDoubleTap(context, subParts.firstOrNull()?.toIntOrNull() ?: 2)
                        mode == "multi_finger_long_press" -> {
                            val count = subParts.getOrNull(0)?.toIntOrNull() ?: 2
                            val durMs = subParts.getOrNull(1)?.toLongOrNull() ?: 750L
                            JarvisAccessibilityClient.performMultiFingerLongPress(context, count, durMs)
                        }
                        mode == "multi_finger_pinch" -> {
                            val count = subParts.getOrNull(0)?.toIntOrNull() ?: 4
                            val spread = subParts.getOrNull(1)?.toBooleanStrictOrNull() ?: false
                            val intensity = subParts.getOrNull(2)?.toFloatOrNull() ?: 1.0f
                            JarvisAccessibilityClient.performMultiFingerPinch(context, count, spread, intensity)
                        }
                        mode == "multi_point_tap" || mode == "chord_tap" ->
                            JarvisAccessibilityClient.performMultiPointChordTap(context, subParts.filter { it.isNotBlank() })
                        mode == "multi_finger_tap" ->
                            JarvisAccessibilityClient.performMultiFingerTap(context, subParts.firstOrNull()?.toIntOrNull() ?: 2)
                        else -> JarvisAccessibilityClient.performMultiFingerTap(context, 2)
                    }
                    SystemExecutionResult(true, outcome.message, "Multi-Touch", outcome.success)
                }
            }
            SystemIntentKind.TAP_AT -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, screenHelperStatusMessage(context, "tap that coordinate on screen"), "Screen Helper Needed")
                } else {
                    val xy = command.primaryArg.split("|")
                    val x = xy.getOrNull(0)?.toFloatOrNull() ?: 50f
                    val y = xy.getOrNull(1)?.toFloatOrNull() ?: 50f
                    val extras = command.secondaryArg.split("|")
                    val count = extras.getOrNull(0)?.toIntOrNull() ?: 1
                    val holdMs = extras.getOrNull(1)?.toLongOrNull() ?: 55L
                    val outcome = JarvisAccessibilityClient.tapAtPercent(context, x, y, count, holdMs)
                    SystemExecutionResult(true, outcome.message, "Coordinate Tap", outcome.success)
                }
            }
            SystemIntentKind.SWIPE_COORDS -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, screenHelperStatusMessage(context, "swipe on screen"), "Screen Helper Needed")
                } else {
                    val coords = command.primaryArg.split("|")
                    val sx = coords.getOrNull(0)?.toFloatOrNull() ?: 50f
                    val sy = coords.getOrNull(1)?.toFloatOrNull() ?: 60f
                    val ex = coords.getOrNull(2)?.toFloatOrNull() ?: 50f
                    val ey = coords.getOrNull(3)?.toFloatOrNull() ?: 25f
                    val durMs = command.secondaryArg.toLongOrNull() ?: 280L
                    val outcome = JarvisAccessibilityClient.swipePercent(context, sx, sy, ex, ey, durMs)
                    SystemExecutionResult(true, outcome.message, "Coordinate Swipe", outcome.success)
                }
            }
            SystemIntentKind.UI_WAIT -> {
                val ms = (command.primaryArg.toLongOrNull() ?: 1_000L).coerceIn(100L, 10_000L)
                kotlinx.coroutines.delay(ms)
                SystemExecutionResult(true, "Paused ${ms}ms.", "UI Wait", true)
            }
            SystemIntentKind.FREE_ROAM_SCROLL -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(
                        handled = true,
                        replyText = "Turn on Screen Helper in Home or Settings first, Sir, so I can free-roam scroll.",
                        actionLabel = "Screen Helper Needed"
                    )
                } else {
                    val mode = command.secondaryArg.lowercase(Locale.US)
                    val continuous = mode == "continuous"
                    val distance = when (mode) {
                        "fast" -> 0.74f
                        "slow" -> 0.25f
                        else -> 0.55f
                    }
                    val duration = when (mode) {
                        "fast" -> 200L
                        "slow" -> 320L
                        else -> 320L
                    }
                    val outcome = JarvisAccessibilityClient.scrollFreeRoam(
                        context = context,
                        direction = command.primaryArg,
                        distanceFraction = distance,
                        durationMs = duration,
                        continuous = continuous
                    )
                    SystemExecutionResult(true, outcome.message, "Free-Roam Scroll", outcome.success)
                }
            }
            SystemIntentKind.PASTE_TEXT -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can paste from your clipboard.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.pasteClipboardText(
                        context = context,
                        fieldHint = command.primaryArg,
                        replaceExisting = command.secondaryArg == "replace"
                    )
                    SystemExecutionResult(true, outcome.message, "Paste Clipboard", outcome.success)
                }
            }
            SystemIntentKind.COPY_TEXT -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can copy text from screen.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.copyTextFromScreen(context, command.primaryArg)
                    SystemExecutionResult(true, outcome.message, "Copy Text", outcome.success)
                }
            }
            SystemIntentKind.EDIT_TEXT_ACTION -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can edit text boxes.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.performTextEditing(context, command.primaryArg, command.secondaryArg)
                    SystemExecutionResult(true, outcome.message, "Edit Text", outcome.success)
                }
            }
            SystemIntentKind.LONG_PRESS_TEXT -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can long-press items.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.longPressNodeByTextSmart(context, command.primaryArg, allowAutoScroll = true)
                    SystemExecutionResult(true, outcome.message, "Long Press", outcome.success)
                }
            }
            SystemIntentKind.DOUBLE_TAP_TEXT -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can double-tap items.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.doubleTapNodeByText(context, command.primaryArg)
                    SystemExecutionResult(true, outcome.message, "Double Tap", outcome.success)
                }
            }
            SystemIntentKind.SCROLL_TO_TEXT -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can scroll to items on screen.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.scrollAndFindText(context, command.primaryArg)
                    SystemExecutionResult(true, outcome.message, "Scroll & Find", outcome.success)
                }
            }
            SystemIntentKind.SCROLL_REGION -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can scroll specific panels and pickers.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.scrollRegionOrContainer(context, command.primaryArg, command.secondaryArg)
                    SystemExecutionResult(true, outcome.message, "Region Scroll", outcome.success)
                }
            }
            SystemIntentKind.TRIPLE_TAP_TEXT -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can triple-tap items.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.tripleTapNodeOrRegion(context, command.primaryArg)
                    SystemExecutionResult(true, outcome.message, "Triple Tap", outcome.success)
                }
            }
            SystemIntentKind.DRAG_DROP -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can drag and drop items.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.performDragDrop(context, command.primaryArg, command.secondaryArg)
                    SystemExecutionResult(true, outcome.message, "Drag & Drop", outcome.success)
                }
            }
            SystemIntentKind.SLIDER_SCRUB -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can adjust sliders.", "Screen Helper Needed")
                } else {
                    val outcome = JarvisAccessibilityClient.performSliderScrub(context, command.primaryArg, command.secondaryArg)
                    SystemExecutionResult(true, outcome.message, "Slider Control", outcome.success)
                }
            }
            SystemIntentKind.PERFORM_GESTURE -> executeExtendedGesture(context, command.primaryArg, command.secondaryArg)
            SystemIntentKind.QUICK_SETTINGS_TILE -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can toggle Quick Settings tiles.", "Screen Helper Needed")
                } else {
                    val desiredOn = when (command.secondaryArg.lowercase(Locale.US)) {
                        "on" -> true
                        "off" -> false
                        else -> null
                    }
                    val longPress = command.secondaryArg.equals("long_press", ignoreCase = true)
                    val kws = resolveSettingKeywords(command.primaryArg)
                    val outcome = JarvisAccessibilityClient.toggleQuickSettingsTile(context, kws, desiredOn, longPress)
                    SystemExecutionResult(true, outcome.message, "Quick Settings", outcome.success)
                }
            }
            SystemIntentKind.ENTER_PIN -> {
                if (!JarvisAccessibilityClient.ensureConnected(context)) {
                    SystemExecutionResult(true, screenHelperStatusMessage(context, "enter that PIN or passcode"), "Screen Helper Needed")
                } else {
                    val submit = command.secondaryArg.lowercase(Locale.US) !in setOf("false", "no", "0")
                    val outcome = JarvisAccessibilityClient.enterPinOrKeypad(context, command.primaryArg, submit)
                    SystemExecutionResult(true, outcome.message, "PIN Entry", outcome.success)
                }
            }
            else -> SystemExecutionResult(handled = false, replyText = "", actionLabel = "")
        }
    }

    private fun screenHelperStatusMessage(context: Context, actionDesc: String): String {
        return if (AccessibilityDiagnostics.isServiceEnabledInSettings(context)) {
            "Screen Helper is enabled in Android Settings, Sir, but Android paused the background bridge right now — toggle Use ZYRAX off and back on or run Health Check so I can $actionDesc."
        } else {
            "Turn on ZYRAX Screen Helper on Home or Settings first, Sir, so I can $actionDesc."
        }
    }

    private suspend fun executeExtendedGesture(
        context: Context,
        mode: String,
        arg: String
    ): SystemExecutionResult {
        if (!JarvisAccessibilityClient.ensureConnected(context)) {
            return SystemExecutionResult(true, "Turn on Screen Helper in Home or Settings first, Sir, so I can execute that gesture.", "Screen Helper Needed")
        }
        val parts = arg.split("|")
        val p1 = parts.getOrElse(0) { "" }.trim()
        val p2 = parts.getOrElse(1) { "" }.trim()
        val p3 = parts.getOrElse(2) { "" }.trim()
        val outcome = when (mode.lowercase(Locale.US).trim()) {
            "pull_refresh" -> JarvisAccessibilityClient.performPullToRefresh(context)
            "fling" -> JarvisAccessibilityClient.performFlingGesture(context, p1.ifBlank { "down" }, p2)
            "arc_swipe" -> JarvisAccessibilityClient.performArcSwipe(context, p1.ifBlank { "right" }, p2)
            "long_press_custom" -> JarvisAccessibilityClient.performLongPressCustom(context, p1, p2.toLongOrNull() ?: 800L)
            "one_finger_zoom" -> {
                val zoomIn = !p1.equals("out", ignoreCase = true) && !p1.equals("up", ignoreCase = true)
                val intensity = p2.toFloatOrNull() ?: 1.0f
                JarvisAccessibilityClient.performOneFingerZoom(context, zoomIn, intensity)
            }
            "rotate_cw" -> JarvisAccessibilityClient.performTwoFingerRotate(context, clockwise = true, angleDegrees = p1.toFloatOrNull() ?: 90f)
            "rotate_ccw" -> JarvisAccessibilityClient.performTwoFingerRotate(context, clockwise = false, angleDegrees = p1.toFloatOrNull() ?: 90f)
            "three_finger_swipe" -> JarvisAccessibilityClient.performThreeFingerSwipe(context, p1.ifBlank { "down" })
            "multi_finger_swipe" -> JarvisAccessibilityClient.performMultiFingerSwipe(context, p1.toIntOrNull() ?: 3, p2.ifBlank { "down" })
            "multi_finger_pinch" -> JarvisAccessibilityClient.performMultiFingerPinch(
                context,
                p1.toIntOrNull() ?: 4,
                p2.toBooleanStrictOrNull() ?: false,
                p3.toFloatOrNull() ?: 1.0f
            )
            "four_finger_spread" -> JarvisAccessibilityClient.performFourFingerPinch(context, spread = true)
            "four_finger_pinch" -> JarvisAccessibilityClient.performFourFingerPinch(context, spread = false)
            "edge_swipe" -> JarvisAccessibilityClient.performEdgeSwipe(context, p1.ifBlank { "left" })
            "hold_and_drag" -> JarvisAccessibilityClient.performHoldAndDragSweep(context, p2, p1.ifBlank { "down" })
            "shape" -> JarvisAccessibilityClient.performShapeGesture(context, p1.ifBlank { "circle_cw" }, p2)
            else -> ScreenActionResult(false, "Unknown gesture mode \"$mode\", Sir.")
        }
        return SystemExecutionResult(true, outcome.message, "Gesture Control", outcome.success)
    }

    private suspend fun handleCredentialAssist(
        context: Context,
        target: String,
        permissionArg: String,
        isSignIn: Boolean
    ): SystemExecutionResult {
        val store = SecureCredentialStore(context)
        val profile = store.getSignupProfile()
        val helperConnected = JarvisAccessibilityClient.ensureConnected(context)
        val activeScreenHint = if (helperConnected) JarvisAccessibilityClient.readScreenSummary(context).orEmpty() else ""
        val hasRealFormOnScreen = if (helperConnected) JarvisAccessibilityClient.hasFormFieldsOnScreen(context) else false
        val savedList = store.getSavedCredentials()
        val matchedCred = store.findCredentialForTarget(target, activeScreenHint)
            ?: if (!hasRealFormOnScreen && (target.isBlank() || target.equals("autofill", ignoreCase = true)) && savedList.size == 1) {
                savedList.first()
            } else null

        val permitted = profile.allowAssistedFill || permissionArg == "permitted" || matchedCred != null || savedList.isNotEmpty()

        if (!permitted) {
            if (Settings.canDrawOverlays(context)) {
                JarvisFloatingOrbService.start(context, expandBubble = true)
            }
            return SystemExecutionResult(
                handled = true,
                replyText = "Before I fill an account form, please save your info or login under the Credentials tab and turn on Assisted Form Fill, or say \"with my permission\", Sir.",
                actionLabel = "Permission Needed"
            )
        }

        val targetLower = target.lowercase(Locale.US).trim()
        val explicitTargetName = if (targetLower.isNotBlank() && targetLower != "autofill") targetLower else null
        val urlToOpen = when {
            explicitTargetName != null -> {
                matchedCred?.websiteOrApp?.let { extractDirectUrlOrDomain(it) }
                    ?: if (isSignIn) signinUrls[explicitTargetName] else signupUrls[explicitTargetName]
                    ?: websiteDirectory[explicitTargetName]
                    ?: extractDirectUrlOrDomain(target)
            }
            !hasRealFormOnScreen && matchedCred != null -> {
                val siteKey = matchedCred.serviceName.lowercase(Locale.US).trim()
                extractDirectUrlOrDomain(matchedCred.websiteOrApp)
                    ?: if (isSignIn) signinUrls[siteKey] else signupUrls[siteKey]
                    ?: websiteDirectory[siteKey]
            }
            else -> null
        }

        // Open the target site in Chrome when no login/signup input form is on screen yet
        if (urlToOpen != null && !hasRealFormOnScreen) {
            if (Settings.canDrawOverlays(context)) {
                JarvisFloatingOrbService.start(context, expandBubble = true)
            }
            val verb = if (isSignIn) "sign-in" else "sign-up"
            val labelTarget = matchedCred?.serviceName ?: target.ifBlank { "account" }
            return openWebsiteInChrome(context, urlToOpen).copy(
                replyText = "Opening $labelTarget $verb page in Chrome, Sir. Once the form loads, tap Fill Login on my floating orb (or say \"Guide me\") and I will enter your saved credentials and walk you through each step.",
                actionLabel = if (isSignIn) "Sign-In Assist" else "Sign-Up Assist"
            )
        }

        if (!helperConnected) {
            if (Settings.canDrawOverlays(context)) {
                JarvisFloatingOrbService.start(context, expandBubble = true)
            }
            return SystemExecutionResult(
                handled = true,
                replyText = "Turn on ZYRAX Screen Helper in Home or Android Accessibility Settings so I can detect and fill login fields directly on screen, Sir.",
                actionLabel = "Screen Helper Needed"
            )
        }

        if (!hasRealFormOnScreen) {
            if (Settings.canDrawOverlays(context)) {
                JarvisFloatingOrbService.start(context, expandBubble = true)
            }
            val savedNames = savedList.take(4).joinToString(", ") { it.serviceName }
            val msg = if (savedList.isNotEmpty()) {
                "Which website should I sign you in to, Sir? Your saved logins: $savedNames. Tell me the site name, or open the sign-in page and tap Fill Login on my floating orb."
            } else {
                "Navigate to a website's sign-in page in Chrome (and make sure your login is saved under ZYRAX's Credentials tab), then tap Fill Login on my floating orb or tell me which website to open, Sir."
            }
            return SystemExecutionResult(
                handled = true,
                replyText = msg,
                actionLabel = if (isSignIn) "Sign-In Ready" else "Sign-Up Ready"
            )
        }

        val generatedPass = if (!isSignIn) store.generateStrongPassword() else null
        val outcome = JarvisAccessibilityClient.fillFormFromVault(
            context = context,
            profile = profile,
            savedCredential = matchedCred,
            generatedPassword = generatedPass,
            isSignInHint = isSignIn
        )
        return SystemExecutionResult(true, outcome.message, if (isSignIn) "Sign-In Fill" else "Sign-Up Fill", outcome.success)
    }

    private fun handleFloatingOrbCommand(context: Context, mode: String): SystemExecutionResult {
        if (mode == "close") {
            JarvisFloatingOrbService.stop(context)
            return SystemExecutionResult(true, "Minimizing the floating mini-orb, Sir.", "Floating Orb", true)
        }
        return if (!Settings.canDrawOverlays(context)) {
            SystemExecutionResult(
                handled = true,
                replyText = "To show the glowing mini-orb over other apps, allow 'Display over other apps' on the Home screen or in Settings, Sir.",
                actionLabel = "Overlay Permission Needed",
                launchedTarget = false
            )
        } else {
            JarvisFloatingOrbService.start(context, expandBubble = true)
            SystemExecutionResult(true, "Floating mini-orb is now active over your screen, Sir.", "Floating Orb", true)
        }
    }

    private fun openSpecificAppSettings(context: Context, appQuery: String): SystemExecutionResult {
        val clean = appQuery.trim()
        val queryLower = clean.lowercase(Locale.US)
        val installed = listInstalledLauncherApps(context)

        val matchedPkg = installed.firstOrNull { it.appName.equals(clean, ignoreCase = true) }?.packageName
            ?: installed.firstOrNull { it.appName.lowercase(Locale.US).contains(queryLower) }?.packageName
            ?: knownAppAliases[queryLower]?.firstOrNull()

        if (matchedPkg != null) {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", matchedPkg, null)
            )
            return launchIntent(
                context = context,
                intent = intent,
                successReply = "Opening Android app settings for $clean, Sir.",
                failureReply = "Unable to open app settings for $clean, Sir.",
                actionLabel = "App Settings"
            )
        }

        return launchIntent(
            context = context,
            intent = Intent(Settings.ACTION_APPLICATION_SETTINGS),
            successReply = "I couldn't pinpoint \"$clean\", so I opened the Apps Settings list for you, Sir.",
            failureReply = "Unable to open Android Apps Settings, Sir.",
            actionLabel = "Apps Settings"
        )
    }

    internal fun parseEnterPinCommand(trimmed: String): ParsedSystemCommand? {
        val pinMatch = Regex(
            "^(?:please\\s+)?(?:(?:enter|input|type|put\\s+in|use|unlock\\s+with)\\s+(?:my\\s+|the\\s+)?(?:pin(?:\\s+code)?|passcode|otp|verification\\s+code|code)|pin(?:\\s+is)?)\\s+[:#-]?\\s*([0-9][0-9\\s-]{1,14})$",
            RegexOption.IGNORE_CASE
        ).find(trimmed) ?: return null
        val digits = pinMatch.groupValues[1].filter { it.isDigit() }
        if (digits.length < 2) return null
        return ParsedSystemCommand(SystemIntentKind.ENTER_PIN, digits, "true")
    }

    private fun compactAppKey(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")

    internal fun parseFuturisticMacroOrIntelCommand(trimmed: String, lower: String): ParsedSystemCommand? {
        if (
            lower in setOf("list routines", "list my routines", "list macros", "list my macros", "show routines", "show my routines", "show macros", "what routines do i have") ||
            lower.contains("saved routines") || lower.contains("saved macros")
        ) {
            return ParsedSystemCommand(SystemIntentKind.LIST_MACROS)
        }
        val saveMacroMatch = Regex(
            "^(?:please\\s+)?(?:(?:save|create|add|make)\\s+(?:a\\s+)?(?:voice\\s+)?(?:routine|macro|shortcut)\\s+[\"']?(.+?)[\"']?\\s+(?:to|that\\s+will|that|->|:)\\s+(.+)|when(?:ever)?\\s+i\\s+say\\s+[\"']?(.+?)[\"']?(?:,|\\s+then|\\s+do|\\s+run|\\s+execute)\\s+(.+))$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (saveMacroMatch != null) {
            val trigger = (saveMacroMatch.groupValues[1].ifBlank { saveMacroMatch.groupValues[3] }).trim()
            val steps = (saveMacroMatch.groupValues[2].ifBlank { saveMacroMatch.groupValues[4] }).trim()
            if (trigger.isNotBlank() && steps.isNotBlank()) {
                return ParsedSystemCommand(SystemIntentKind.SAVE_MACRO, trigger, steps)
            }
        }

        // Screen Intelligence: summarize / translate / extract / draft reply for live screen
        val screenTranslateMatch = Regex(
            "^(?:please\\s+)?translate\\s+(?:what'?s\\s+on\\s+|what\\s+is\\s+on\\s+|this\\s+|the\\s+)?screen(?:\\s+(?:in)?to\\s+(.+))?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (screenTranslateMatch != null) {
            val lang = screenTranslateMatch.groupValues[1].trim().ifBlank { "English" }
            return ParsedSystemCommand(SystemIntentKind.SCREEN_INTEL, "translate", lang)
        }
        if (Regex(
                "^(?:please\\s+)?(?:summarize|sum\\s+up|explain|analyze|tldr)\\s+(?:what'?s\\s+on\\s+|what\\s+is\\s+on\\s+)?(?:my\\s+|this\\s+|the\\s+)?screen$",
                RegexOption.IGNORE_CASE
            ).matches(lower)
        ) {
            return ParsedSystemCommand(SystemIntentKind.SCREEN_INTEL, "summarize", trimmed)
        }
        if (Regex(
                "^(?:please\\s+)?(?:extract|pull|get)\\s+(?:key\\s+info|details|links|numbers|facts|text)\\s+from\\s+(?:my\\s+|this\\s+|the\\s+)?screen$",
                RegexOption.IGNORE_CASE
            ).matches(lower)
        ) {
            return ParsedSystemCommand(SystemIntentKind.SCREEN_INTEL, "extract", trimmed)
        }
        if (Regex(
                "^(?:please\\s+)?(?:draft|write|suggest)\\s+(?:a\\s+)?reply\\s+(?:to\\s+)?(?:this|this\\s+message|what'?s\\s+on\\s+(?:my\\s+|the\\s+)?screen)$",
                RegexOption.IGNORE_CASE
            ).matches(lower)
        ) {
            return ParsedSystemCommand(SystemIntentKind.SCREEN_INTEL, "draft_reply", trimmed)
        }

        // Clipboard Intelligence
        return when {
            lower == "read my clipboard" || lower == "what's on my clipboard" || lower == "whats on my clipboard" || lower == "check clipboard" ->
                ParsedSystemCommand(SystemIntentKind.CLIPBOARD_ACTION, "read")
            lower == "summarize my clipboard" || lower == "summarize clipboard" || lower == "analyze my clipboard" ->
                ParsedSystemCommand(SystemIntentKind.CLIPBOARD_ACTION, "summarize")
            lower == "open link in clipboard" || lower == "open clipboard link" || lower == "open copied link" ->
                ParsedSystemCommand(SystemIntentKind.CLIPBOARD_ACTION, "open_url")
            lower == "save my clipboard" || lower == "remember my clipboard" ->
                ParsedSystemCommand(SystemIntentKind.CLIPBOARD_ACTION, "save")
            Regex("^(?:please\\s+)?translate\\s+(?:my\\s+)?clipboard(?:\\s+(?:in)?to\\s+(.+))?$", RegexOption.IGNORE_CASE).matches(lower) -> {
                val lang = Regex("into\\s+(.+)$|to\\s+(.+)$", RegexOption.IGNORE_CASE)
                    .find(trimmed)?.let { m -> m.groupValues[1].ifBlank { m.groupValues[2] } }?.trim().orEmpty().ifBlank { "English" }
                ParsedSystemCommand(SystemIntentKind.CLIPBOARD_ACTION, "translate", lang)
            }
            // Live AR Vision Eyes & Camera Intelligence
            Regex(
                "^(?:please\\s+)?(?:open\\s+(?:zyrax\\s+)?(?:vision(?:\\s+eyes)?|ar\\s+vision|visual\\s+scanner)|what\\s+(?:am\\s+i|is\\s+this|are\\s+we)\\s+looking\\s+at(?:\\s+here)?|look\\s+(?:at\\s+this\\s+)?through\\s+(?:my\\s+|the\\s+)?camera|scan\\s+(?:this|what'?s\\s+in\\s+front\\s+of\\s+me|this\\s+(?:sign|object|document|page|qr|code|math|problem))|use\\s+vision\\s+(?:eyes|mode)(?:\\s+to\\s+(.+))?)$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.VISION_SCAN, trimmed)
            }
            // Emergency SOS Morse Pulse on Hardware Flashlight
            Regex(
                "^(?:please\\s+)?(?:flash|signal|activate|send)\\s+sos(?:\\s+(?:on|with)\\s+(?:my\\s+|the\\s+)?(?:flashlight|torch))?$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.FLASHLIGHT_CONTROL, "sos")
            }
            // Cognitive Copilot Modes (10 modes)
            Regex(
                "^(?:please\\s+)?(?:switch|set|change|enable|activate)\\s+(?:to\\s+|into\\s+)?(autonomous|jarvis|deep\\s+research|research|code(?:\\s+and|\\s*&)?\\s+quant|quant|coding|live\\s+translator|translator|interpreter|meeting\\s+scribe|scribe|cyber\\s+sentinel|cyber|bio\\s+coach|bio|executive|chief\\s+of\\s+staff|creative|tutor)\\s*(?:mode|copilot|persona)?$",
                RegexOption.IGNORE_CASE
            ).find(lower) != null -> {
                val targetMode = when {
                    lower.contains("research") -> ZyraxCognitiveMode.DEEP_RESEARCH.id
                    lower.contains("quant") || lower.contains("code") || lower.contains("coding") -> ZyraxCognitiveMode.CODE_QUANT.id
                    lower.contains("translat") || lower.contains("interpret") -> ZyraxCognitiveMode.LIVE_TRANSLATOR.id
                    lower.contains("scribe") || lower.contains("meeting") -> ZyraxCognitiveMode.MEETING_SCRIBE.id
                    lower.contains("cyber") -> ZyraxCognitiveMode.CYBER_SENTINEL.id
                    lower.contains("bio") -> ZyraxCognitiveMode.BIO_COACH.id
                    lower.contains("exec") || lower.contains("chief") -> ZyraxCognitiveMode.EXECUTIVE_CHIEF.id
                    lower.contains("creativ") -> ZyraxCognitiveMode.CREATIVE_DIRECTOR.id
                    lower.contains("tutor") -> ZyraxCognitiveMode.SOCRATIC_TUTOR.id
                    else -> ZyraxCognitiveMode.AUTONOMOUS.id
                }
                ParsedSystemCommand(SystemIntentKind.COGNITIVE_MODE, targetMode)
            }
            // Multi-Agent Council Debate
            Regex(
                "^(?:please\\s+)?(?:ask\\s+the\\s+council|council\\s+debate|multi[- ]agent\\s+(?:debate|council|analysis))\\s+(?:on\\s+|about\\s+)?(.+)$",
                RegexOption.IGNORE_CASE
            ).find(trimmed)?.let { m ->
                ParsedSystemCommand(SystemIntentKind.COUNCIL_DEBATE, m.groupValues[1].trim())
            } != null -> {
                val q = Regex(
                    "^(?:please\\s+)?(?:ask\\s+the\\s+council|council\\s+debate|multi[- ]agent\\s+(?:debate|council|analysis))\\s+(?:on\\s+|about\\s+)?(.+)$",
                    RegexOption.IGNORE_CASE
                ).find(trimmed)!!.groupValues[1].trim()
                ParsedSystemCommand(SystemIntentKind.COUNCIL_DEBATE, q)
            }
            // Autonomous Deep Research Dossier
            Regex(
                "^(?:please\\s+)?(?:run\\s+)?(?:deep\\s+research|compile\\s+(?:a\\s+)?research\\s+dossier)\\s+(?:on\\s+|about\\s+)?(.+)$",
                RegexOption.IGNORE_CASE
            ).find(trimmed) != null -> {
                val topic = Regex(
                    "^(?:please\\s+)?(?:run\\s+)?(?:deep\\s+research|compile\\s+(?:a\\s+)?research\\s+dossier)\\s+(?:on\\s+|about\\s+)?(.+)$",
                    RegexOption.IGNORE_CASE
                ).find(trimmed)!!.groupValues[1].trim()
                ParsedSystemCommand(SystemIntentKind.DEEP_RESEARCH, topic)
            }
            // Binaural Focus Audio Synth
            Regex(
                "^(?:please\\s+)?(?:(play|start|enable)\\s+(?:the\\s+)?(?:(?:40\\s*hz|gamma|alpha|theta|432\\s*hz|binaural|brown\\s+noise)\\s*)+(?:(?:focus|deep)\\s+)?(?:sound|audio|beats?|waves?)?|(stop|pause|turn\\s+off)\\s+(?:the\\s+)?(?:binaural|focus\\s+audio|brown\\s+noise))$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                val isStop = lower.startsWith("stop") || lower.startsWith("pause") || lower.startsWith("turn off")
                val arg = if (isStop) "stop" else BinauralPreset.fromRaw(lower).id
                ParsedSystemCommand(SystemIntentKind.BINAURAL_SYNTH, arg)
            }
            // ISO-18004 QR Code Generator
            Regex(
                "^(?:please\\s+)?(?:generate|create|make)\\s+(?:a\\s+)?qr\\s*(?:code)?\\s+(?:for\\s+)?(.+)$",
                RegexOption.IGNORE_CASE
            ).find(trimmed) != null -> {
                val payload = Regex(
                    "^(?:please\\s+)?(?:generate|create|make)\\s+(?:a\\s+)?qr\\s*(?:code)?\\s+(?:for\\s+)?(.+)$",
                    RegexOption.IGNORE_CASE
                ).find(trimmed)!!.groupValues[1].trim()
                ParsedSystemCommand(SystemIntentKind.GENERATE_QR, payload)
            }
            // GPS Coordinates & Solar Ephemeris
            Regex(
                "^(?:please\\s+)?(?:where\\s+am\\s+i|what'?s\\s+my\\s+(?:gps|location|coordinates|sunrise|sunset)|(?:gps|location|solar)\\s+(?:hud|status|coordinates|times))$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.GPS_LOCATION, trimmed)
            }
            // Hands-free incoming/active call control
            Regex(
                "^(?:please\\s+)?(?:answer|pick\\s+up|accept)\\s+(?:the\\s+|my\\s+|incoming\\s+)?(?:phone\\s+)?call$",
                RegexOption.IGNORE_CASE
            ).matches(lower) || lower in setOf("answer", "pick up", "accept call", "answer call") -> {
                ParsedSystemCommand(SystemIntentKind.CALL_CONTROL, "answer")
            }
            Regex(
                "^(?:please\\s+)?(?:decline|reject|ignore|dismiss)\\s+(?:the\\s+|my\\s+|incoming\\s+)?(?:phone\\s+)?call$",
                RegexOption.IGNORE_CASE
            ).matches(lower) || lower in setOf("decline call", "reject call") -> {
                ParsedSystemCommand(SystemIntentKind.CALL_CONTROL, "decline")
            }
            Regex(
                "^(?:please\\s+)?(?:hang\\s+up|end\\s+(?:the\\s+|my\\s+)?call|cut\\s+(?:the\\s+)?call|disconnect\\s+(?:the\\s+)?call)$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.CALL_CONTROL, "end")
            }
            Regex(
                "^(?:please\\s+)?(?:turn\\s+on\\s+speaker(?:phone)?|speaker(?:phone)?\\s+on|put\\s+(?:call\\s+)?on\\s+speaker)$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.CALL_CONTROL, "speaker_on")
            }
            Regex(
                "^(?:please\\s+)?(?:turn\\s+off\\s+speaker(?:phone)?|speaker(?:phone)?\\s+off)$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.CALL_CONTROL, "speaker_off")
            }
            // Activity history recall, search, repeat, and clear
            Regex(
                "^(?:please\\s+)?(?:repeat|redo|run\\s+again)\\s+(?:my\\s+|the\\s+)?last\\s+(?:command|task|action|thing)$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.HISTORY_RECALL, "repeat")
            }
            Regex(
                "^(?:please\\s+)?(?:clear|wipe|delete)\\s+(?:my\\s+|the\\s+)?(?:activity\\s+)?history$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.HISTORY_RECALL, "clear")
            }
            Regex(
                "^(?:please\\s+)?search\\s+(?:my\\s+)?history\\s+for\\s+(.+)$",
                RegexOption.IGNORE_CASE
            ).find(trimmed) != null -> {
                val q = Regex("^(?:please\\s+)?search\\s+(?:my\\s+)?history\\s+for\\s+(.+)$", RegexOption.IGNORE_CASE)
                    .find(trimmed)!!.groupValues[1].trim()
                ParsedSystemCommand(SystemIntentKind.HISTORY_RECALL, "search", q)
            }
            Regex(
                "^(?:what\\s+did\\s+i\\s+do(?:\\s+recently|\\s+today|\\s+earlier)?|show\\s+(?:me\\s+)?(?:my\\s+)?(?:activity\\s+)?history|recent\\s+activity)$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.HISTORY_RECALL, "recent")
            }
            // Live API key model scan & auto-pick best
            Regex(
                "^(?:please\\s+)?(?:scan\\s+(?:available\\s+)?models|find\\s+the\\s+best\\s+model|auto[- ]?(?:select|pick)\\s+(?:the\\s+)?best\\s+model|refresh\\s+api\\s+models)$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.SCAN_MODELS)
            }
            // Omni-Core 108 Suite voice triggers
            Regex("^(?:please\\s+)?(?:open|show|launch)\\s+(?:omni[\\s-]?core|omega(?:\\s+suite)?|all\\s+(?:108|520|628)\\s+features|security\\s+center)$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "open", "all")
            }
            Regex("^(?:please\\s+)?(?:state\\s+of\\s+zyrax|zyrax\\s+health\\s+report)$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "state_of_zyrax")
            }
            Regex("^(?:please\\s+)?(?:generate|make)\\s+(?:a\\s+)?(?:strong\\s+)?passphrase$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "passphrase")
            }
            Regex("^(?:please\\s+)?(?:clean|scrub)\\s+(?:tracking\\s+)?(?:url|link)\\s+(.+)$", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) -> {
                val url = Regex("^(?:please\\s+)?(?:clean|scrub)\\s+(?:tracking\\s+)?(?:url|link)\\s+(.+)$", RegexOption.IGNORE_CASE).find(trimmed)!!.groupValues[1].trim()
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "clean_url", url)
            }
            Regex("^(?:please\\s+)?(?:morse\\s+code|encode\\s+morse)\\s+(.+)$", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) -> {
                val txt = Regex("^(?:please\\s+)?(?:morse\\s+code|encode\\s+morse)\\s+(.+)$", RegexOption.IGNORE_CASE).find(trimmed)!!.groupValues[1].trim()
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "morse", txt)
            }
            Regex("^(?:please\\s+)?(?:nato\\s+spell|spell\\s+in\\s+nato)\\s+(.+)$", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) -> {
                val txt = Regex("^(?:please\\s+)?(?:nato\\s+spell|spell\\s+in\\s+nato)\\s+(.+)$", RegexOption.IGNORE_CASE).find(trimmed)!!.groupValues[1].trim()
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "nato", txt)
            }
            Regex("^(?:please\\s+)?(?:barbell\\s+plates?|plates?)\\s+(?:for\\s+)?(\\d+(?:\\.\\d+)?)\\s*(?:kg)?$", RegexOption.IGNORE_CASE).containsMatchIn(lower) -> {
                val kg = Regex("(\\d+(?:\\.\\d+)?)").find(lower)?.groupValues?.getOrNull(1) ?: "60"
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "plates", kg)
            }
            Regex("^(?:engage|turn\\s+on|activate|enable)\\s+panic\\s+(?:lockdown|mode)$|^panic\\s+lockdown$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "panic_on")
            }
            Regex("^(?:release|turn\\s+off|disable|end)\\s+panic\\s+(?:lockdown|mode)$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "panic_off")
            }
            Regex("^(?:turn\\s+on|enable)\\s+dry[\\s-]?run(?:\\s+mode)?$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "dry_run_on")
            }
            Regex("^(?:turn\\s+off|disable)\\s+dry[\\s-]?run(?:\\s+mode)?$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "dry_run_off")
            }
            Regex("^(?:please\\s+)?(?:scan|check)(?:\\s+for)?\\s+(?:phishing|scam)(?:\\s+link|\\s+url|\\s+sms)?\\s+(.+)$", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) -> {
                val target = Regex("^(?:please\\s+)?(?:scan|check)(?:\\s+for)?\\s+(?:phishing|scam)(?:\\s+link|\\s+url|\\s+sms)?\\s+(.+)$", RegexOption.IGNORE_CASE)
                    .find(trimmed)!!.groupValues[1].trim()
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "phishing", target)
            }
            Regex("^(?:please\\s+)?decode\\s+(?:obd|dtc|car)(?:\\s+code)?\\s+([A-Za-z]\\d{4})$", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) -> {
                val code = Regex("([A-Za-z]\\d{4})").find(trimmed)!!.groupValues[1].uppercase(Locale.US)
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "obd", code)
            }
            Regex("^(?:please\\s+)?(?:calculate\\s+)?sleep[\\s-]?cycle(?:\\s+alarm|\\s+wake\\s+times?)?$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "sleep_cycle")
            }
            Regex("^(?:please\\s+)?(?:log\\s+water|drank\\s+water|add\\s+water)(?:\\s+(\\d+)\\s*(?:ml)?)?$", RegexOption.IGNORE_CASE).containsMatchIn(lower) -> {
                val ml = Regex("(\\d+)").find(lower)?.groupValues?.getOrNull(1) ?: "250"
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "log_water", ml)
            }
            Regex("^(?:please\\s+)?(?:show|check)\\s+(?:my\\s+)?(?:trade\\s+journal|trading\\s+stats|pnl|drawdown)$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "trade_stats")
            }
            Regex("^(?:please\\s+)?(?:show|check)\\s+(?:my\\s+)?(?:privacy\\s+)?audit\\s+log$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "audit_log")
            }
            Regex("^(?:please\\s+)?(?:open|show)\\s+(?:the\\s+)?(?:app\\s+firewall|encrypted\\s+vault|oauth\\s+pkce|pine\\s+validator|flashcards|knowledge\\s+graph)$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.OMNI_CORE, "open_tab", lower)
            }
            // Delete / unsend sent or pending draft messages
            Regex(
                "^(?:please\\s+)?(?:clear|discard|erase|delete|cancel)\\s+(?:my\\s+|the\\s+)?(?:pending|unsent|draft)(?:\\s+(?:message|text|reply|draft))?$",
                RegexOption.IGNORE_CASE
            ).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.DELETE_MESSAGE, "pending")
            }
            Regex(
                "^(?:please\\s+)?(?:delete|unsend|retract|remove)\\s+(?:my\\s+|the\\s+)?(?:last|latest|recent|sent|that)?\\s*(?:message|text|dm|msg)(?:\\s+(?:on|in|to|from)\\s+(.+))?$",
                RegexOption.IGNORE_CASE
            ).find(trimmed) != null -> {
                val target = Regex(
                    "^(?:please\\s+)?(?:delete|unsend|retract|remove)\\s+(?:my\\s+|the\\s+)?(?:last|latest|recent|sent|that)?\\s*(?:message|text|dm|msg)(?:\\s+(?:on|in|to|from)\\s+(.+))?$",
                    RegexOption.IGNORE_CASE
                ).find(trimmed)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val mode = if (lower.contains("pending") || lower.contains("draft") || lower.contains("unsent")) "pending" else "sent"
                ParsedSystemCommand(SystemIntentKind.DELETE_MESSAGE, mode, target)
            }
            // Inline notification reply
            Regex(
                "^(?:please\\s+)?(?:reply|respond)(?:\\s+to\\s+(?:that|the\\s+last\\s+message|last\\s+notification|it|them|that\\s+mention))?\\s+(?:saying|with|that|:)\\s*(.+)$",
                RegexOption.IGNORE_CASE
            ).find(trimmed) != null -> {
                val replyBody = Regex(
                    "^(?:please\\s+)?(?:reply|respond)(?:\\s+to\\s+(?:that|the\\s+last\\s+message|last\\s+notification|it|them|that\\s+mention))?\\s+(?:saying|with|that|:)\\s*(.+)$",
                    RegexOption.IGNORE_CASE
                ).find(trimmed)!!.groupValues[1].trim()
                ParsedSystemCommand(SystemIntentKind.REPLY_NOTIFICATION, replyBody)
            }
            Regex("^(?:please\\s+)?(?:run\\s+(?:full\\s+|system\\s+)?diagnostics|check\\s+(?:my\\s+)?(?:sensors|compass|heading|ram|memory\\s+and\\s+storage|storage|neural\\s+core|model\\s+size)|what\\s+(?:direction|way)\\s+am\\s+i\\s+facing|how\\s+(?:much\\s+storage|big)\\s+(?:is|are)\\s+zyrax'?s?\\s*(?:neural|models?|app)?|neural\\s+core\\s+status)$", RegexOption.IGNORE_CASE).matches(lower) -> {
                ParsedSystemCommand(SystemIntentKind.SYSTEM_DIAGNOSTICS, trimmed)
            }
            else -> null
        }
    }

    fun canResolveInstalledApp(context: Context, rawQuery: String): Boolean {
        val cleanQuery = rawQuery.trim()
        val queryLower = cleanQuery.lowercase(Locale.US)
        val queryCompact = compactAppKey(cleanQuery)
        if (cleanQuery.isBlank()) return false
        if (queryLower == "settings" || queryLower == "system settings") return true
        val installedApps = listInstalledLauncherApps(context)
        if (installedApps.any { it.appName.equals(cleanQuery, ignoreCase = true) }) return true
        if (queryCompact.length >= 3 && installedApps.any { compactAppKey(it.appName) == queryCompact }) return true
        if (knownAppAliases.containsKey(queryLower)) return true
        if (installedApps.any {
                it.appName.lowercase(Locale.US).startsWith(queryLower) ||
                    (queryLower.length >= 4 && it.appName.lowercase(Locale.US).contains(queryLower)) ||
                    (queryCompact.length >= 4 && compactAppKey(it.appName).contains(queryCompact))
            }
        ) return true
        if (websiteDirectory.containsKey(queryLower)) return true
        return queryLower in setOf(
            "chrome", "google chrome", "browser", "internet", "calculator", "calendar",
            "contacts", "email", "mail", "gmail", "gallery", "photos", "maps",
            "navigation", "messages", "sms", "text", "music", "audio"
        )
    }

    private fun launchInstalledApp(context: Context, rawQuery: String): SystemExecutionResult {
        val cleanQuery = rawQuery.trim()
        val queryLower = cleanQuery.lowercase(Locale.US)
        val queryCompact = compactAppKey(cleanQuery)
        val pm = context.packageManager

        if (queryLower == "settings" || queryLower == "system settings") {
            return openSystemSettings(context, "general")
        }

        val installedApps = listInstalledLauncherApps(context)

        // 1. Exact label match (including punctuation/space-collapsed match like "Chat GPT" -> "ChatGPT")
        val exactMatch = installedApps.firstOrNull { it.appName.equals(cleanQuery, ignoreCase = true) }
            ?: installedApps.firstOrNull { queryCompact.length >= 2 && compactAppKey(it.appName) == queryCompact }
        if (exactMatch != null) {
            pm.getLaunchIntentForPackage(exactMatch.packageName)?.let { intent ->
                intent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                if (Settings.canDrawOverlays(context)) {
                    JarvisFloatingOrbService.start(context, expandBubble = false)
                }
                return launchIntent(
                    context = context,
                    intent = intent,
                    successReply = "Opening ${exactMatch.appName}, Sir.",
                    failureReply = "I located ${exactMatch.appName}, but Android prevented opening it from the background. Turn on Screen Helper or Display Over Other Apps.",
                    actionLabel = "App Launch"
                )
            }
        }

        // 2. Curated package aliases BEFORE fuzzy substring match (so "X" opens X/Twitter, not Netflix/Exness)
        val aliasPackages = knownAppAliases[queryLower].orEmpty()
        for (pkg in aliasPackages) {
            val intent = pm.getLaunchIntentForPackage(pkg)
                ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg).takeIf {
                    it.resolveActivity(pm) != null
                }
                ?: if (queryLower in browserTargetNames) {
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com")).setPackage(pkg).takeIf {
                        it.resolveActivity(pm) != null
                    }
                } else null

            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                if (Settings.canDrawOverlays(context)) {
                    JarvisFloatingOrbService.start(context, expandBubble = false)
                }
                val result = launchIntent(
                    context = context,
                    intent = intent,
                    successReply = "Opening $cleanQuery, Sir.",
                    failureReply = "",
                    actionLabel = "App Launch"
                )
                if (result.launchedTarget) return result
            }
        }

        // 3. Fuzzy installed app label match
        val queryTokens = queryLower.split(Regex("\\s+")).filter { it.length >= 2 }
        val fuzzyMatch = installedApps.firstOrNull { it.appName.lowercase(Locale.US).startsWith(queryLower) }
            ?: installedApps.firstOrNull { queryLower.length >= 3 && it.appName.lowercase(Locale.US).contains(queryLower) }
            ?: installedApps.firstOrNull { queryCompact.length >= 3 && compactAppKey(it.appName).contains(queryCompact) }
            ?: installedApps.firstOrNull { app ->
                queryTokens.size >= 2 && queryTokens.all { tok -> app.appName.lowercase(Locale.US).contains(tok) }
            }
            ?: installedApps.firstOrNull { it.appName.length >= 3 && queryLower.contains(it.appName.lowercase(Locale.US)) }

        if (fuzzyMatch != null) {
            pm.getLaunchIntentForPackage(fuzzyMatch.packageName)?.let { intent ->
                intent.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                if (Settings.canDrawOverlays(context)) {
                    JarvisFloatingOrbService.start(context, expandBubble = false)
                }
                return launchIntent(
                    context = context,
                    intent = intent,
                    successReply = "Opening ${fuzzyMatch.appName}, Sir.",
                    failureReply = "I located ${fuzzyMatch.appName}, but Android prevented launching it from background.",
                    actionLabel = "App Launch"
                )
            }
        }

        // If app isn't installed locally, check curated website directory & open in Chrome cleanly!
        websiteDirectory[queryLower]?.let { webUrl ->
            return openWebsiteInChrome(context, webUrl)
        }

        val category = when (queryLower) {
            "chrome", "google chrome", "browser", "internet" -> Intent.CATEGORY_APP_BROWSER
            "calculator" -> Intent.CATEGORY_APP_CALCULATOR
            "calendar" -> Intent.CATEGORY_APP_CALENDAR
            "contacts" -> Intent.CATEGORY_APP_CONTACTS
            "email", "mail", "gmail" -> Intent.CATEGORY_APP_EMAIL
            "gallery", "photos" -> Intent.CATEGORY_APP_GALLERY
            "maps", "navigation" -> Intent.CATEGORY_APP_MAPS
            "messages", "sms", "text" -> Intent.CATEGORY_APP_MESSAGING
            "music", "audio" -> Intent.CATEGORY_APP_MUSIC
            else -> null
        }
        if (category != null) {
            val catIntent = Intent(Intent.ACTION_MAIN).addCategory(category)
            val result = launchIntent(
                context = context,
                intent = catIntent,
                successReply = "Opening $cleanQuery, Sir.",
                failureReply = "",
                actionLabel = "App Launch"
            )
            if (result.launchedTarget) return result
        }

        val sample = installedApps.take(5).joinToString(", ") { it.appName }
        val hint = if (sample.isNotBlank()) " Installed apps include: $sample." else ""
        return SystemExecutionResult(
            handled = true,
            replyText = "I could not find \"$cleanQuery\" installed as an app, Sir.$hint If you want me to open its website in Chrome, say \"Open $cleanQuery website\" or tell me its link.",
            actionLabel = "App Lookup",
            launchedTarget = false
        )
    }

    private fun openSystemSettings(context: Context, target: String): SystemExecutionResult {
        val lower = normalizeSettingName(target)
        val intent = when (lower) {
            "wifi", "wi-fi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "network", "mobile data", "internet" -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            "display", "brightness" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "sound", "volume" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            "battery" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "location", "gps" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "security" -> Intent(Settings.ACTION_SECURITY_SETTINGS)
            "privacy" -> Intent(Settings.ACTION_PRIVACY_SETTINGS)
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "overlay" -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            "storage" -> Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            "apps", "all apps" -> Intent(Settings.ACTION_APPLICATION_SETTINGS)
            "notifications" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else {
                Intent(Settings.ACTION_SETTINGS)
            }
            "date", "time" -> Intent(Settings.ACTION_DATE_SETTINGS)
            "language" -> Intent(Settings.ACTION_LOCALE_SETTINGS)
            "developer" -> Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            "assistant" -> Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)
            "nfc" -> Intent(Settings.ACTION_NFC_SETTINGS)
            "cast" -> Intent(Settings.ACTION_CAST_SETTINGS)
            "vpn" -> Intent(Settings.ACTION_VPN_SETTINGS)
            "accounts" -> Intent(Settings.ACTION_SYNC_SETTINGS)
            "keyboard" -> Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
            "about", "about phone" -> Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
            "hotspot", "tethering" -> Intent(Settings.ACTION_WIRELESS_SETTINGS)
            "dark theme", "night display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "airplane mode" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "do not disturb" -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        return launchIntent(
            context = context,
            intent = intent,
            successReply = "Opening ${target.ifBlank { "system" }} settings, Sir.",
            failureReply = "Unable to open ${target.ifBlank { "system" }} settings on this device, Sir.",
            actionLabel = "System Settings"
        )
    }

    fun openSettingPanelForModification(context: Context, setting: String): SystemExecutionResult {
        val norm = normalizeSettingName(setting)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val panelAction = when (norm) {
                "wifi" -> Settings.Panel.ACTION_WIFI
                "mobile data", "airplane mode" -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                "nfc" -> Settings.Panel.ACTION_NFC
                "sound" -> Settings.Panel.ACTION_VOLUME
                else -> null
            }
            if (panelAction != null) {
                val res = launchIntent(
                    context = context,
                    intent = Intent(panelAction),
                    successReply = "Opened quick $norm control panel, Sir.",
                    failureReply = "",
                    actionLabel = "Settings Panel"
                )
                if (res.launchedTarget) return res
            }
        }
        return openSystemSettings(context, norm)
    }

    fun resolveSettingKeywords(setting: String): List<String> {
        return when (normalizeSettingName(setting)) {
            "wifi" -> listOf("wi-fi", "wifi", "use wi-fi", "wlan", "internet")
            "bluetooth" -> listOf("bluetooth", "use bluetooth")
            "mobile data" -> listOf("mobile data", "cellular data", "sim", "data")
            "hotspot" -> listOf("hotspot", "wi-fi hotspot", "mobile hotspot", "tethering")
            "dark theme" -> listOf("dark theme", "dark mode", "dark")
            "battery" -> listOf("battery saver", "use battery saver", "power saving")
            "airplane mode" -> listOf("airplane mode", "flight mode")
            "location" -> listOf("use location", "location")
            "nfc" -> listOf("nfc", "use nfc")
            "auto rotate" -> listOf("auto-rotate screen", "auto-rotate", "auto rotate", "portrait")
            "do not disturb" -> listOf("do not disturb", "dnd")
            "flashlight" -> listOf("flashlight", "torch")
            else -> listOf(setting.lowercase(Locale.US).trim())
        }
    }

    fun hasInstalledCapabilityHandler(context: Context, capability: String): Boolean {
        val pm = context.packageManager
        val intent = when (capability.lowercase(Locale.US)) {
            "alarm" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            "timer" -> Intent(AlarmClock.ACTION_SET_TIMER)
            "calendar" -> Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            else -> return true
        }
        return runCatching {
            val primaryOk = intent.resolveActivity(pm) != null
            if (primaryOk) return@runCatching true
            if (capability.equals("alarm", ignoreCase = true)) {
                Intent(AlarmClock.ACTION_SET_ALARM).resolveActivity(pm) != null
            } else false
        }.getOrDefault(false)
    }

    fun openCapabilityHandler(context: Context, capability: String, labelHint: String = ""): SystemExecutionResult {
        val cap = capability.lowercase(Locale.US).trim()
        return when (cap) {
            "alarm" -> {
                val showAlarms = Intent(AlarmClock.ACTION_SHOW_ALARMS)
                val showTry = launchIntent(
                    context = context,
                    intent = showAlarms,
                    successReply = "Opening your Clock alarms, Sir — tell me the time and I'll set the alarm for you automatically.",
                    failureReply = "",
                    actionLabel = "Clock Alarms"
                )
                if (showTry.launchedTarget) showTry else launchInstalledApp(context, "Clock")
            }
            "timer" -> {
                val launchClock = launchInstalledApp(context, "Clock")
                if (launchClock.launchedTarget) {
                    launchClock.copy(replyText = "Opening your Clock timer, Sir — tell me how many minutes or seconds.")
                } else {
                    SystemExecutionResult(true, "No timer app is installed on this device, Sir.", "Missing App", false)
                }
            }
            "calendar" -> {
                val calIntent = Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    if (labelHint.isNotBlank()) putExtra(CalendarContract.Events.TITLE, labelHint)
                }
                launchIntent(
                    context = context,
                    intent = calIntent,
                    successReply = "Opening your Calendar app, Sir.",
                    failureReply = "No Calendar app is installed on this device, Sir.",
                    actionLabel = "Calendar"
                )
            }
            else -> SystemExecutionResult(false, "", "", false)
        }
    }

    fun buildSystemTelemetryReport(context: Context): String {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val batteryPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
        val isCharging = bm?.isCharging == true

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val networkLabel = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi Connected"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular Data Connected"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet Connected"
            else -> "Online"
        }

        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val mediaVol = audio?.let {
            val max = it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = it.getStreamVolume(AudioManager.STREAM_MUSIC)
            "${(cur * 100) / max}%"
        } ?: "Unknown"

        val accSnapshot = JarvisAccessibilityClient.syncDiagnosticsBlocking(context)
        val screenHelper = accSnapshot.state.label
        val timeStr = SimpleDateFormat("h:mm a, EEE MMM d", Locale.getDefault()).format(Date())
        val batText = batteryPct?.let { "$it%${if (isCharging) " (Charging)" else ""}" } ?: "Unavailable"
        return "System telemetry, Sir: Battery $batText, Network $networkLabel, Media Volume $mediaVol, Screen Helper $screenHelper, Local Time $timeStr."
    }

    private fun launchIntent(
        context: Context,
        intent: Intent,
        successReply: String,
        failureReply: String,
        actionLabel: String
    ): SystemExecutionResult {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pm = context.packageManager
        val canResolve = runCatching { intent.resolveActivity(pm) != null }.getOrDefault(false)
        if (!canResolve) {
            return SystemExecutionResult(
                handled = failureReply.isNotBlank(),
                replyText = failureReply,
                actionLabel = actionLabel,
                launchedTarget = false
            )
        }

        if (context is android.app.Activity) {
            val directOk = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (directOk) {
                return SystemExecutionResult(
                    handled = true,
                    replyText = successReply,
                    actionLabel = actionLabel,
                    launchedTarget = true
                )
            }
        } else if (JarvisAccessibilityClient.launchIntentViaServiceSync(context, intent)) {
            return SystemExecutionResult(
                handled = true,
                replyText = successReply,
                actionLabel = actionLabel,
                launchedTarget = true
            )
        }

        // On Android 14+ (API 34+) without AccessibilityService, PendingIntent + BAL opt-in honors SYSTEM_ALERT_WINDOW exemption
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && Settings.canDrawOverlays(context)) {
            val piSent = runCatching {
                val opts = ActivityOptions.makeBasic().apply {
                    @Suppress("DEPRECATION")
                    setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                    )
                }
                val reqCode = (System.currentTimeMillis() and 0xFFFF).toInt()
                val pi = PendingIntent.getActivity(
                    context,
                    reqCode,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                pi.send(context, 0, null, null, null, null, opts.toBundle())
                true
            }.getOrDefault(false)
            if (piSent) {
                return SystemExecutionResult(
                    handled = true,
                    replyText = successReply,
                    actionLabel = actionLabel,
                    launchedTarget = true
                )
            }
        }

        return runCatching {
            context.startActivity(intent)
            SystemExecutionResult(
                handled = true,
                replyText = successReply,
                actionLabel = actionLabel,
                launchedTarget = true
            )
        }.getOrElse {
            SystemExecutionResult(
                handled = failureReply.isNotBlank(),
                replyText = failureReply,
                actionLabel = actionLabel,
                launchedTarget = false
            )
        }
    }
}
