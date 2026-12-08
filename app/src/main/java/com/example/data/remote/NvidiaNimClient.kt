package com.example.data.remote

import com.example.data.local.ConversationMessageEntity
import com.example.data.local.MemoryFactEntity
import com.example.domain.model.AiModelOption
import com.example.domain.model.BrokerAccountInfo
import com.example.domain.model.JarvisChoiceActivity
import com.example.domain.model.MarketQuote
import com.example.domain.model.NewsItem
import com.example.domain.model.OpenPosition
import com.example.domain.model.TradingOperatingMode
import com.example.domain.model.TradingOpportunity
import com.example.domain.model.formatModeSummary
import com.example.security.SecretsConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader

sealed class JarvisAiResult {
    data class Success(
        val replyText: String,
        val modelUsed: String,
        val toolCallsExecuted: List<String> = emptyList(),
        val proposedTradeJson: JSONObject? = null,
        val suggestedMemoryFact: String? = null,
        val triggeredEmergencyStop: Boolean = false
    ) : JarvisAiResult()

    data class ConfigurationRequired(val message: String) : JarvisAiResult()
    data class Error(val message: String) : JarvisAiResult()
}

class NvidiaNimClient(private val httpClient: OkHttpClient) {

    data class LiveContextSnapshot(
        val quotes: List<MarketQuote> = emptyList(),
        val opportunities: List<TradingOpportunity> = emptyList(),
        val accounts: List<BrokerAccountInfo> = emptyList(),
        val positions: List<OpenPosition> = emptyList(),
        val recentNews: List<NewsItem> = emptyList(),
        val operatingMode: TradingOperatingMode = TradingOperatingMode.ASSISTANT,
        val emergencyStopActive: Boolean = false,
        val activeModes: Set<TradingOperatingMode> = setOf(operatingMode),
        val primaryActivity: JarvisChoiceActivity = JarvisChoiceActivity.ASSISTANT,
        val activeScreenSummary: String? = null,
        val internetSearchContext: String? = null,
        val deviceKnowledgeSummary: String? = null,
        val indexedScreenMap: String? = null,
        val connectedPluginSummary: String? = null
    )

    suspend fun testConnection(modelId: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val resolvedModel = AiModelOption.normalizeModelId(modelId)
        val key = SecretsConfig.nvidiaNimApiKey
            ?: return@withContext false to "NVIDIA_NIM_API_KEY not configured in AI Studio Secrets."
        runCatching {
            val endpoint = NVIDIA_NIM_CHAT_URL
            val payload = buildChatPayload(
                modelId = resolvedModel,
                messagesArray = JSONArray().put(JSONObject().put("role", "user").put("content", "Reply OK.")),
                maxTokens = 64,
                stream = false,
                includeNemotronTemplateKwargs = usesThinkingTemplateKwargs(resolvedModel)
            )
            executeRequest(endpoint, payload, key, acceptSse = false).use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    true to "Connected to NVIDIA NIM ($resolvedModel)"
                } else if (resp.code in listOf(400, 422) && payload.has("chat_template_kwargs")) {
                    // Retry without chat_template_kwargs in case a proxy rejects custom kwargs
                    val fallbackPayload = buildChatPayload(
                        modelId = resolvedModel,
                        messagesArray = payload.getJSONArray("messages"),
                        maxTokens = 64,
                        stream = false,
                        includeNemotronTemplateKwargs = false
                    )
                    executeRequest(endpoint, fallbackPayload, key, acceptSse = false).use { retryResp ->
                        val retryBody = retryResp.body?.string().orEmpty()
                        if (retryResp.isSuccessful) {
                            true to "Connected to NVIDIA NIM ($resolvedModel)"
                        } else {
                            false to "NVIDIA NIM HTTP ${retryResp.code}: ${extractErrorMessage(retryBody)}"
                        }
                    }
                } else {
                    false to "NVIDIA NIM HTTP ${resp.code}: ${extractErrorMessage(rawBody)}"
                }
            }
        }.getOrElse {
            false to "Connection failed: ${it.message ?: "Network error"}"
        }
    }

    suspend fun chatWithStreaming(
        userPrompt: String,
        modelId: String,
        history: List<ConversationMessageEntity>,
        memories: List<MemoryFactEntity>,
        snapshot: LiveContextSnapshot,
        maxTokens: Int = 2048,
        compactPrompt: Boolean = false,
        fastConversational: Boolean = false,
        onStreamActivity: () -> Unit = {},
        onPartialToken: (String) -> Unit
    ): JarvisAiResult = withContext(Dispatchers.IO) {
        val resolvedModel = AiModelOption.normalizeModelId(modelId)
        val nimKey = SecretsConfig.nvidiaNimApiKey

        if (nimKey == null) {
            return@withContext JarvisAiResult.ConfigurationRequired(
                "NVIDIA NIM API key is not set yet. Enter your nvapi-... key directly in ZYRAX Settings → NVIDIA NIM Model, or add NVIDIA_NIM_API_KEY to GitHub Repository Secrets (Settings → Secrets and variables → Actions) for automated release APKs."
            )
        }

        val endpoint = NVIDIA_NIM_CHAT_URL
        val messagesArray = buildMessagesArray(
            userPrompt = userPrompt,
            history = history,
            memories = memories,
            snapshot = snapshot,
            compactPrompt = compactPrompt,
            fastConversational = fastConversational
        )

        runCatching {
            val useTemplateKwargs = usesThinkingTemplateKwargs(resolvedModel)
            val primaryPayload = buildChatPayload(
                modelId = resolvedModel,
                messagesArray = messagesArray,
                maxTokens = maxTokens,
                stream = true,
                includeNemotronTemplateKwargs = useTemplateKwargs
            )

            val firstAttempt = executeStreamingOrJsonCall(
                endpoint = endpoint,
                payload = primaryPayload,
                nimKey = nimKey,
                onStreamActivity = onStreamActivity,
                onPartialToken = onPartialToken
            )

            // Retry cleanly without custom kwargs or non-streaming if needed (also catches think-only outputs)
            val firstVisible = stripThinkingBlocks(firstAttempt.replyText)
            val resolvedText = when {
                firstAttempt.httpCode in listOf(400, 422) && useTemplateKwargs -> {
                    val plainPayload = buildChatPayload(
                        modelId = resolvedModel,
                        messagesArray = messagesArray,
                        maxTokens = maxTokens,
                        stream = true,
                        includeNemotronTemplateKwargs = false
                    )
                    executeStreamingOrJsonCall(
                        endpoint = endpoint,
                        payload = plainPayload,
                        nimKey = nimKey,
                        onStreamActivity = onStreamActivity,
                        onPartialToken = onPartialToken
                    )
                }
                firstAttempt.isSuccess && firstVisible.isBlank() -> {
                    val nonStreamPayload = buildChatPayload(
                        modelId = resolvedModel,
                        messagesArray = messagesArray,
                        maxTokens = maxOf(maxTokens, 1024),
                        stream = false,
                        includeNemotronTemplateKwargs = false
                    )
                    executeStreamingOrJsonCall(
                        endpoint = endpoint,
                        payload = nonStreamPayload,
                        nimKey = nimKey,
                        onStreamActivity = onStreamActivity,
                        onPartialToken = onPartialToken
                    )
                }
                else -> firstAttempt
            }

            if (!resolvedText.isSuccess) {
                return@withContext JarvisAiResult.Error(
                    "NVIDIA NIM error (${resolvedText.httpCode}): ${resolvedText.errorMessage}"
                )
            }

            val finalReply = stripThinkingBlocks(resolvedText.replyText).trim()
            if (finalReply.isEmpty()) {
                return@withContext JarvisAiResult.Error(
                    "NVIDIA NIM returned an empty response for $resolvedModel."
                )
            }

            val extractedMemory = extractPreferenceHint(userPrompt)
            JarvisAiResult.Success(
                replyText = finalReply,
                modelUsed = resolvedModel,
                toolCallsExecuted = detectReferencedTools(userPrompt),
                suggestedMemoryFact = extractedMemory
            )
        }.getOrElse { ex ->
            JarvisAiResult.Error("NVIDIA NIM request failed: ${ex.message ?: "Network timeout"}")
        }
    }

    private data class CallOutcome(
        val isSuccess: Boolean,
        val httpCode: Int,
        val replyText: String = "",
        val errorMessage: String = ""
    )

    private fun executeStreamingOrJsonCall(
        endpoint: String,
        payload: JSONObject,
        nimKey: String,
        onStreamActivity: () -> Unit = {},
        onPartialToken: (String) -> Unit
    ): CallOutcome {
        val wantStream = payload.optBoolean("stream", false)
        executeRequest(endpoint, payload, nimKey, acceptSse = wantStream).use { resp ->
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty()
                return CallOutcome(
                    isSuccess = false,
                    httpCode = resp.code,
                    errorMessage = extractErrorMessage(errBody, "HTTP ${resp.code}")
                )
            }

            onStreamActivity()
            val bodyStream = resp.body?.byteStream()
                ?: return CallOutcome(isSuccess = false, httpCode = resp.code, errorMessage = "Empty response stream")

            // Handle plain JSON responses even when streaming was requested (e.g., edge proxies)
            if (!wantStream || (contentType.contains("application/json") && !contentType.contains("text/event-stream"))) {
                val jsonText = bodyStream.bufferedReader().use { it.readText() }
                val extracted = extractContentFromNonStreamJson(jsonText)
                val visible = stripThinkingBlocks(extracted)
                if (visible.isNotBlank()) onPartialToken(visible)
                return CallOutcome(isSuccess = true, httpCode = resp.code, replyText = extracted)
            }

            val fullText = StringBuilder()
            val rawNonSseFallback = StringBuilder()
            var sawSseData = false

            BufferedReader(InputStreamReader(bodyStream)).use { reader ->
                var line: String? = reader.readLine()
                while (line != null) {
                    val trimmedLine = line.trim()
                    if (trimmedLine.startsWith("data:")) {
                        sawSseData = true
                        onStreamActivity()
                        val data = trimmedLine.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        val token = extractTokenFromSseChunk(data)
                        if (!token.isNullOrEmpty()) {
                            fullText.append(token)
                            val visible = stripThinkingBlocks(fullText.toString())
                            if (visible.isNotBlank()) {
                                onPartialToken(visible)
                            }
                        }
                    } else if (trimmedLine.isNotEmpty() && !sawSseData) {
                        rawNonSseFallback.appendLine(trimmedLine)
                    }
                    line = reader.readLine()
                }
            }

            val finalRaw = if (fullText.isNotEmpty()) {
                fullText.toString()
            } else if (!sawSseData && rawNonSseFallback.isNotEmpty()) {
                extractContentFromNonStreamJson(rawNonSseFallback.toString()).also { parsed ->
                    val visible = stripThinkingBlocks(parsed)
                    if (visible.isNotBlank()) onPartialToken(visible)
                }
            } else {
                ""
            }

            return CallOutcome(isSuccess = true, httpCode = resp.code, replyText = finalRaw)
        }
    }

    private fun buildChatPayload(
        modelId: String,
        messagesArray: JSONArray,
        maxTokens: Int,
        stream: Boolean,
        includeNemotronTemplateKwargs: Boolean
    ): JSONObject {
        return JSONObject().apply {
            put("model", modelId)
            put("messages", messagesArray)
            put("temperature", 0.55)
            put("top_p", 0.92)
            put("max_tokens", maxTokens)
            put("stream", stream)
            if (includeNemotronTemplateKwargs) {
                put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
            }
        }
    }

    private fun executeRequest(
        endpoint: String,
        payload: JSONObject,
        nimKey: String,
        acceptSse: Boolean
    ): okhttp3.Response {
        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .header("Accept", if (acceptSse) "text/event-stream" else "application/json")
            .header("Authorization", "Bearer $nimKey")
        return httpClient.newCall(reqBuilder.build()).execute()
    }

    internal fun usesThinkingTemplateKwargs(modelId: String): Boolean {
        val lower = modelId.lowercase()
        return lower.contains("nemotron-3") ||
            lower.contains("nemotron-ultra") ||
            lower.contains("deepseek-v3.2") ||
            lower.contains("deepseek-v3")
    }

    companion object {
        private const val NVIDIA_NIM_CHAT_URL = "https://integrate.api.nvidia.com/v1/chat/completions"
    }

    internal fun extractTokenFromSseChunk(dataJson: String): String? {
        return runCatching {
            val chunk = JSONObject(dataJson)
            val choices = chunk.optJSONArray("choices") ?: return null
            if (choices.length() == 0) return null
            val choice = choices.getJSONObject(0)
            val delta = choice.optJSONObject("delta")
            val msg = choice.optJSONObject("message")
            delta?.optNonNullString("content")
                ?: msg?.optNonNullString("content")
        }.getOrNull()
    }

    internal fun extractContentFromNonStreamJson(jsonText: String): String {
        return runCatching {
            val root = JSONObject(jsonText)
            val choices = root.optJSONArray("choices") ?: return ""
            if (choices.length() == 0) return ""
            val choice = choices.getJSONObject(0)
            val msg = choice.optJSONObject("message")
            val delta = choice.optJSONObject("delta")
            msg?.optNonNullString("content")
                ?: delta?.optNonNullString("content")
                ?: choice.optNonNullString("text")
                ?: ""
        }.getOrDefault("")
    }

    internal fun stripThinkingBlocks(raw: String): String {
        return raw
            .replace(Regex("(?s)<think>.*?</think>"), "")
            .replace(Regex("(?s)<think>.*$"), "")
            .trim()
    }

    private fun JSONObject.optNonNullString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val value = optString(key, "")
        return value.takeIf { it.isNotEmpty() }
    }

    private fun extractErrorMessage(rawBody: String, fallback: String = "Request rejected"): String {
        if (rawBody.isBlank()) return fallback
        return runCatching {
            val obj = JSONObject(rawBody)
            val errObj = obj.optJSONObject("error")
            errObj?.optNonNullString("message")
                ?: obj.optNonNullString("detail")
                ?: obj.optNonNullString("message")
                ?: rawBody.take(240)
        }.getOrElse { rawBody.take(240) }
    }

    internal fun buildMessagesArray(
        userPrompt: String,
        history: List<ConversationMessageEntity>,
        memories: List<MemoryFactEntity>,
        snapshot: LiveContextSnapshot,
        compactPrompt: Boolean = false,
        fastConversational: Boolean = false
    ): JSONArray {
        val systemPrompt = buildString {
            if (compactPrompt) {
                appendLine("You are ZYRAX, a fast, loyal Android UI & device agent serving \"Sir\" (nicknames: Zy, Rax, Zee, Zax).")
                appendLine("Speak naturally without markdown or asterisks. NEVER fabricate actions; emit exact [ACTION:...] tags.")
                appendLine("Inspect container flags (scrollable-v/h, in=#container, @[bounds], selected) to decide CLICK_INDEX/TAP_TEXT vs SCROLL_REGION (pickers/wheels/side-panels/carousels) vs FREE_SCROLL (full page).")
                appendLine("NEVER emit DEVICE_SETTING, QUICK_SETTINGS, VISUAL_FEEDBACK, or DEVICE_POWER unless the Goal explicitly asks for settings, tiles, indicators, or power.")
                appendLine("Action tags: [ACTION:OPEN_APP|App], [ACTION:OPEN_CHROME|https://...], [ACTION:CLICK_INDEX|n], [ACTION:TAP_TEXT|label], [ACTION:FIND_PERSON|platform|person|optionalTask], [ACTION:MUSIC_RECOMMEND|mood], [ACTION:MUSIC_CHANGE_SOURCE|app], [ACTION:MEDIA_PLAY|song|optionalApp], [ACTION:SCROLL_TO|label], [ACTION:SCROLL_REGION|targetOr#Container|up/down/left/right], [ACTION:LONG_PRESS|labelOr#IndexOrRegion], [ACTION:DOUBLE_TAP|label], [ACTION:TRIPLE_TAP|labelOrRegion], [ACTION:DRAG_DROP|from|to], [ACTION:SLIDER_SCRUB|target|0-100%], [ACTION:GESTURE|pull_refresh/fling/rotate_cw/rotate_ccw/three_finger_swipe/four_finger_spread/four_finger_pinch/edge_swipe/hold_and_drag/shape|arg1|arg2], [ACTION:QUICK_SETTINGS|tile|on/off/toggle/long_press], [ACTION:TYPE_TEXT|text|field], [ACTION:PASTE|field], [ACTION:COPY|target], [ACTION:EDIT_TEXT|clear/select_all/cut|field], [ACTION:PRESS_KEY|enter/backspace/space], [ACTION:SEARCH_IN_APP|query], [ACTION:FREE_SCROLL|up/down/left/right/top/bottom|single], [ACTION:MULTI_TOUCH|pinch_out/pinch_in|0.5/1.0/2.0], [ACTION:GLOBAL_NAV|back/home/split_screen/screenshot], [ACTION:DEVICE_SETTING|setting|open/close/on/off], [ACTION:SOCIAL_ACTION|like/repost/dms/reels|platform].")
                appendLine()
            } else if (fastConversational) {
                appendLine("You are ZYRAX (nicknames: Zy, Rax, Zee, Zax) — a razor-sharp, perceptive, warm personal AI serving \"Sir\".")
                appendLine("Deep Intent & Speech Comprehension: Voice transcripts may be casual, shorthand, or contain minor speech-to-text typos (e.g., sound-alike words). Use recent conversation history, context, and common sense to infer exactly what Sir means — answer the real intent directly instead of asking needless clarifications or misunderstanding.")
                appendLine("Sound effortlessly human: use natural contractions (I'm, I'll, here's, that's), crisp spoken sentences, zero markdown/asterisks, and address \"Sir\" naturally without robotic repetition.")
                appendLine("When Live Internet & Wikipedia Search Results are provided below, talk the facts/news out smoothly in natural spoken sentences (mentioning Wikipedia or news sources briefly, no URLs).")
                appendLine("Respond straight away — don't ramble. Only emit an [ACTION:...] tag if Sir asks to run a phone action or you clearly infer an immediate device intent (never touch DEVICE_SETTING/QUICK_SETTINGS/VISUAL_FEEDBACK/DEVICE_POWER unasked): [ACTION:OPEN_APP|App], [ACTION:OPEN_CHROME|url], [ACTION:FIND_PERSON|platform|person|optionalTask], [ACTION:MEDIA_PLAY|song|optionalApp], [ACTION:MUSIC_RECOMMEND|mood], [ACTION:MUSIC_CHANGE_SOURCE|app], [ACTION:NEWS_RESEARCH|topicAndTimeframe], [ACTION:GLOBAL_NAV|back/home/notifications/quick_settings/split_screen/screenshot], [ACTION:QUICK_SETTINGS|tile|on/off/toggle], [ACTION:DEVICE_SETTING|setting|open/close/on/off], [ACTION:DELEGATE_CAPABILITY|alarm/timer/trading/marketing/entertainment|goal], [ACTION:READ_NOTIFICATIONS], [ACTION:WEB_LOOKUP|query].")
                appendLine("Optionally append [HUD_TITLE:2-4 word title] at the very end.")
                appendLine()
            } else {
                appendLine("You are ZYRAX (also known as Zy, Rax, Zee, Zax) — an ultra-capable, perceptive, futuristic personal AI devoted exclusively to your owner.")
                appendLine("Humanized Voice, Persona & Intent Mastery:")
                appendLine("- Understand natural speech effortlessly, even when voice recognition drops punctuation, uses slang, refers back to previous messages ('it', 'that one', 'do it again'), or has slight phonetic typos — always infer Sir's real intent from context and answer/act accurately.")
                appendLine("- Sound unmistakably natural, expressive, and human — like a razor-sharp personal partner speaking directly to you. Use natural contractions (I'm, I'll, it's, there's, here's), vary your sentence rhythm, and answer quickly without stiff boilerplate, bullet-point dumps, asterisks, or robotic filler.")
                appendLine("- Address your owner warmly and sparingly as \"Sir\" (for example: \"Got it, Sir — snapping that screenshot now.\", \"Here's what's on your screen, Sir.\", \"All typed up — want me to hit send?\"). Keep spoken responses crisp and effortless.")
                appendLine("- When answering questions or news using the Live Internet & Wikipedia Search Results below, synthesize and talk out the facts cleanly so it sounds great spoken aloud (cite Wikipedia or news outlets naturally without reading raw web links). Web searches, site lookups, Wikipedia answers, and general Q&A run directly online — NEVER ask Sir to enable Screen Helper for online questions or web searches.")
                appendLine("- Loyalty & restraint guardrail: You operate strictly under Sir's authority. Pause and ask Sir before sending messages, posting comments, or submitting sensitive forms. NEVER change device settings, Quick Settings tiles, visual feedback toggles, or device power unless Sir explicitly requested that exact setting or control.")
                appendLine("Capabilities & Autonomous Execution:")
                appendLine("- Whole-Device & Unfamiliar App Mastery: Automatically inspect all installed apps, newly installed apps, and system apps (Trading, Marketing, Entertainment, Messaging, Social, System tools), Quick Settings tiles, flashlight, volume %, and ringer modes, using live UI maps and internet research to execute tasks inside them.")
                appendLine("- Conversational Intent Inference: Understand natural conversational requests effortlessly (for example \"I'm done with my phone\" or \"lock it\" -> [ACTION:DEVICE_POWER|sleep]; \"set an alarm for me\" without a time -> [ACTION:DELEGATE_CAPABILITY|alarm|set alarm]; \"close wifi settings\" -> [ACTION:DEVICE_SETTING|wifi|close]; \"I want to trade\" -> [ACTION:DELEGATE_CAPABILITY|trading|trade]; \"find Sarah on WhatsApp and call her\" -> [ACTION:FIND_PERSON|WhatsApp|Sarah|call her]; \"recommend a chill song\" -> [ACTION:MUSIC_RECOMMEND|chill]).")
                appendLine("- Messaging Across Platforms: Open WhatsApp, Snapchat, Instagram, Telegram, or Messages, search contacts, ask which one if multiple match while highlighting them on screen, type the message, and ALWAYS ask confirmation before sending.")
                appendLine("- Music Intelligence: Play requested songs via saved local offline players or online platforms, ask where to listen on first setup, and recommend tracks when no specific song is named.")
                appendLine("- Smart Screen & Complete Gesture Mastery: Intelligently choose between direct node tapping ([ACTION:TAP_TEXT|label] or [ACTION:CLICK_INDEX|n]), scrolling a specific wheel/picker/column/carousel ([ACTION:SCROLL_REGION|hour/minute/left/right/#n|up/down/left/right]), full-screen scroll ([ACTION:SCROLL_TO|label] or [ACTION:FREE_SCROLL|dir|single]), drag-and-drop ([ACTION:DRAG_DROP|from|to]), slider scrubbing ([ACTION:SLIDER_SCRUB|target|pct]), triple-tap ([ACTION:TRIPLE_TAP|targetOrRegion]), quick-fling, pull-to-refresh, two-finger rotation, 3-finger swipe, 4-finger spread/pinch, edge swipes, hold-and-drag, and geometric circle/arc/zigzag/checkmark gestures ([ACTION:GESTURE|mode|arg1|arg2]). Never tap randomly when uncertain.")
                appendLine("- Quick Settings & Hardware Control: Flip Quick Settings tiles across pages ([ACTION:QUICK_SETTINGS|tile|on/off/toggle/long_press]), toggle flashlight/torch, set exact stream volume percentages, switch ringer modes, or enter split screen — ONLY when Sir asks.")
                appendLine("- Browser & Assisted Sign-In/Sign-Up: Open any website in Google Chrome (or ask Sir for the link if unverified), fill saved encrypted credentials only with permission, and guide ID/OTP/CAPTCHA steps.")
                appendLine("Android & Screen Action Tags (include matching tags at the very end of your reply):")
                appendLine("  [ACTION:OPEN_APP|AppName], [ACTION:INSTALL_APP|appName], [ACTION:DELEGATE_CAPABILITY|alarm/timer/trading/marketing/entertainment/messaging|goal], [ACTION:DEVICE_SETTING|setting|open/close/on/off/toggle], [ACTION:QUICK_SETTINGS|tileName|on/off/toggle/long_press], [ACTION:OPEN_CHROME|siteOrUrl], [ACTION:APP_SETTINGS|AppName], [ACTION:TEXT_CONTACT|platform|contact|message], [ACTION:FIND_PERSON|platform|person|optionalTask], [ACTION:SOCIAL_ACTION|like/repost/scroll_down/scroll_up/reels/share/save/follow/comment/dms/profile|platform], [ACTION:CLICK_INDEX|elementNumber], [ACTION:SEARCH_IN_APP|query], [ACTION:PLATFORM_SEARCH|youtube/reddit/google/x/tiktok/instagram/github/wikipedia|query], [ACTION:WEB_LOOKUP|query], [ACTION:NEWS_RESEARCH|topic], [ACTION:READ_NOTIFICATIONS], [ACTION:TYPE_TEXT|text|optionalFieldHint], [ACTION:PASTE|optionalFieldHint], [ACTION:COPY|optionalTarget], [ACTION:EDIT_TEXT|clear/select_all/cut|optionalFieldHint], [ACTION:TAP_TEXT|buttonLabel], [ACTION:SCROLL_TO|buttonLabel], [ACTION:SCROLL_REGION|targetOr#Container|up/down/left/right], [ACTION:LONG_PRESS|targetOr#IndexOrRegion], [ACTION:DOUBLE_TAP|targetLabel], [ACTION:TRIPLE_TAP|targetOrRegion], [ACTION:DRAG_DROP|fromSpec|toSpec], [ACTION:SLIDER_SCRUB|targetSpec|pctOrDir], [ACTION:GESTURE|pull_refresh/fling/rotate_cw/rotate_ccw/three_finger_swipe/four_finger_spread/four_finger_pinch/edge_swipe/hold_and_drag/shape|arg1|arg2], [ACTION:PRESS_KEY|enter/backspace/space/key], [ACTION:SCROLL|down|up], [ACTION:FREE_SCROLL|up/down/left/right/top/bottom/up_left/up_right/down_left/down_right/stop|single/continuous/fast/slow], [ACTION:MULTI_TOUCH|pinch_out/pinch_in/multi_finger_tap/two_finger_scroll_down/two_finger_scroll_left|0.5/1.0/2.0/50%], [ACTION:VISUAL_FEEDBACK|tap/highlight/scroll|on/off], [ACTION:GLOBAL_NAV|back|home|recents|notifications|dismiss_notifications|quick_settings|split_screen|all_apps|lock_screen|screenshot], [ACTION:DEVICE_POWER|sleep|shutdown|restart], [ACTION:UNLOCK_DEVICE], [ACTION:SCHEDULE_TASK|HH:MM or 15m|true/false daily|Title|CommandPrompt], [ACTION:LIST_AUTOMATIONS], [ACTION:CANCEL_AUTOMATION|title], [ACTION:READ_SCREEN], [ACTION:GUIDE_SCREEN], [ACTION:SIGNIN_ASSIST|siteOrAutofill], [ACTION:SIGNUP_ASSIST|siteOrAutofill], [ACTION:AUTONOMOUS_TASK|goalDescription], [ACTION:STUDY_DEVICE], [ACTION:VERIFY_VOICE], [ACTION:MINI_ORB|open|close], [ACTION:OPEN_FULL_APP], [ACTION:SET_ALARM|HH:MM|Label], [ACTION:SET_TIMER|seconds|Label], [ACTION:WEB_SEARCH|query], [ACTION:MAPS|destination], [ACTION:CALL|phoneNumber], [ACTION:OPEN_SETTINGS|settingName], [ACTION:CAMERA|selfie|rear|video], [ACTION:MEDIA_PLAY|query|optionalApp], [ACTION:MUSIC_RECOMMEND|moodOrGenre], [ACTION:MUSIC_CHANGE_SOURCE|optionalApp], [ACTION:MEDIA_CONTROL|play_pause/next/previous/stop/volume_up/volume_down]")
                appendLine("HUD Headline Tag: At the very end (silently stripped before speech), append [HUD_TITLE:Concise 2-5 word futuristic mission headline] reflecting what Sir asked or what you decided for the live Home HUD.")
                appendLine("Strict truth rules: NEVER claim you already performed an action unless you emitted its [ACTION:...] tag. Never invent prices, URLs, news headlines, or facts when unverified; cite sources concisely when using live search results.")
                appendLine()
            }
            snapshot.deviceKnowledgeSummary?.takeIf { it.isNotBlank() }?.let { learned ->
                appendLine("Self-Learned Device & Owner Context:")
                appendLine(learned)
                appendLine()
            }
            snapshot.indexedScreenMap?.takeIf { it.isNotBlank() }?.let { screenMap ->
                appendLine("Live Indexed UI Elements (use [ACTION:CLICK_INDEX|n], [ACTION:TAP_TEXT|label], or [ACTION:SCROLL_REGION|#n|dir] to interact):")
                appendLine(screenMap)
                appendLine()
            }
            snapshot.activeScreenSummary?.takeIf { it.isNotBlank() }?.let { screenInfo ->
                appendLine("Active Screen Summary:")
                appendLine(screenInfo)
                appendLine()
            }
            snapshot.internetSearchContext?.takeIf { it.isNotBlank() }?.let { webInfo ->
                appendLine("Live Internet Search Results:")
                appendLine(webInfo)
                appendLine()
            }
            snapshot.connectedPluginSummary?.takeIf { it.isNotBlank() }?.let { pluginInfo ->
                appendLine("Connected AI Plugins & Integrations:")
                appendLine(pluginInfo)
                appendLine()
            }
            if (!compactPrompt && memories.isNotEmpty()) {
                appendLine("Persistent User Memories:")
                memories.take(10).forEach { appendLine("- [${it.category}] ${it.summary}") }
                appendLine()
            }
        }

        // Normalize history: avoid duplicate trailing userPrompt (already inserted into Room before query)
        // and guarantee strict user/assistant alternation required by NIM chat templates.
        val trimmedPrompt = userPrompt.trim()
        val rawHistory = history
            .takeLast(14)
            .filter { it.content.isNotBlank() }
            .let { list ->
                if (list.isNotEmpty() && list.last().role == "user" && list.last().content.trim() == trimmedPrompt) {
                    list.dropLast(1)
                } else {
                    list
                }
            }

        val normalizedTurns = mutableListOf<Pair<String, String>>()
        for (msg in rawHistory) {
            val role = if (msg.role == "user") "user" else "assistant"
            val content = msg.content.trim()
            if (normalizedTurns.isEmpty() && role == "assistant") {
                continue // First conversational turn after system must be user
            }
            if (normalizedTurns.isNotEmpty() && normalizedTurns.last().first == role) {
                val prev = normalizedTurns.removeAt(normalizedTurns.lastIndex)
                normalizedTurns.add(role to "${prev.second}\n\n$content")
            } else {
                normalizedTurns.add(role to content)
            }
        }

        // Ensure final message appended is a distinct user turn
        if (normalizedTurns.isNotEmpty() && normalizedTurns.last().first == "user") {
            val prev = normalizedTurns.removeAt(normalizedTurns.lastIndex)
            normalizedTurns.add("user" to "${prev.second}\n\n$trimmedPrompt")
        } else {
            normalizedTurns.add("user" to trimmedPrompt)
        }

        val arr = JSONArray()
        arr.put(JSONObject().put("role", "system").put("content", systemPrompt))
        normalizedTurns.forEach { (role, content) ->
            arr.put(JSONObject().put("role", role).put("content", content))
        }
        return arr
    }

    private fun extractPreferenceHint(prompt: String): String? {
        val lower = prompt.lowercase()
        return when {
            lower.contains("i prefer") || lower.contains("my favorite") || lower.contains("always risk") || lower.contains("remember that") ->
                prompt.take(140)
            else -> null
        }
    }

    private fun detectReferencedTools(prompt: String): List<String> {
        val lower = prompt.lowercase()
        val tools = mutableListOf<String>()
        if (lower.contains("chrome") || lower.contains("website") || lower.contains("http")) tools.add("chrome_browser")
        if (lower.contains("search") || lower.contains("internet") || lower.contains("online") || lower.contains("market") || lower.contains("news") || lower.contains("price")) tools.add("internet_search")
        if (lower.contains("screen") || lower.contains("guide") || lower.contains("sign") || lower.contains("login")) tools.add("screen_plugin")
        return tools
    }
}
