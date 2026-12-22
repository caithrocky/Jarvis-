package com.example.voice

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import com.example.assistant.JarvisSystemAssistant
import com.example.domain.model.VoicePersonality
import java.util.Locale

data class InstalledVoiceOption(
    val id: String,
    val displayName: String,
    val localeTag: String,
    val isNetwork: Boolean,
    val qualityScore: Int,
    val badge: String
)

enum class VoiceTonePreset(
    val id: String,
    val label: String,
    val pitchMultiplier: Float,
    val rateMultiplier: Float
) {
    NATURAL("natural", "Natural Human", 1.00f, 1.00f),
    JARVIS_CALM("jarvis_calm", "Jarvis Calm", 0.90f, 0.97f),
    CRISP_EXEC("crisp_exec", "Sharp Executive", 0.96f, 1.08f),
    WARM_FRIEND("warm_friend", "Warm Friend", 1.03f, 0.98f),
    DEEP_CINEMA("deep_cinema", "Deep Studio", 0.84f, 0.95f),
    RAPID_BRIEF("rapid_brief", "Rapid Brief", 0.98f, 1.22f);

    companion object {
        fun fromId(id: String?): VoiceTonePreset =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: NATURAL
    }
}

/**
 * Multi-hypothesis STT accuracy ranker and domain phonetic repair engine.
 * Evaluates ALL SpeechRecognizer candidates (not just hypothesis[0]) so ZYRAX picks
 * the phrasing matching actual commands, apps, contacts, trading terms, and wake names.
 */
object SpeechHypothesisRanker {

    private val domainPhraseRepairs: List<Pair<Regex, String>> = listOf(
        // App names frequently split or misheard by speech engines
        Regex("""\b(?:what'?s\s+up|wat\s+sup|watsapp|whats\s+app)\b""", RegexOption.IGNORE_CASE) to "WhatsApp",
        Regex("""\byou\s+tube\b""", RegexOption.IGNORE_CASE) to "YouTube",
        Regex("""\btrading\s+view\b""", RegexOption.IGNORE_CASE) to "TradingView",
        Regex("""\bthink\s+or\s+swim\b""", RegexOption.IGNORE_CASE) to "Thinkorswim",
        Regex("""\btele\s+gram\b""", RegexOption.IGNORE_CASE) to "Telegram",
        Regex("""\binsta\s+gram\b""", RegexOption.IGNORE_CASE) to "Instagram",
        Regex("""\btik\s+tok\b""", RegexOption.IGNORE_CASE) to "TikTok",
        Regex("""\bgit\s+hub\b""", RegexOption.IGNORE_CASE) to "GitHub",
        Regex("""\beye\s+bee\s+kay\s+are\b""", RegexOption.IGNORE_CASE) to "IBKR",
        Regex("""\bopen\s+a\s+eye\b""", RegexOption.IGNORE_CASE) to "OpenAI",
        Regex("""\bchat\s+g\s*p\s*t\b""", RegexOption.IGNORE_CASE) to "ChatGPT",
        Regex("""\bdeep\s+seek\b""", RegexOption.IGNORE_CASE) to "DeepSeek",
        Regex("""\bpine\s+script\b""", RegexOption.IGNORE_CASE) to "Pine Script",
        Regex("""\bgoogle\s+chrome\b""", RegexOption.IGNORE_CASE) to "Chrome",
        Regex("""\bspot\s+if\s+i\b|\bspot\s+a\s+fly\b""", RegexOption.IGNORE_CASE) to "Spotify",
        // Common currency pair STT fixes
        Regex("""\beuro\s+(?:slash\s+)?(?:us\s+)?dollar\b""", RegexOption.IGNORE_CASE) to "EUR/USD",
        Regex("""\beur\s+usd\b""", RegexOption.IGNORE_CASE) to "EUR/USD",
        Regex("""\bgbp\s+usd\b""", RegexOption.IGNORE_CASE) to "GBP/USD",
        Regex("""\busd\s+jpy\b""", RegexOption.IGNORE_CASE) to "USD/JPY",
        Regex("""\bxau\s+usd\b""", RegexOption.IGNORE_CASE) to "XAU/USD",
        Regex("""\bbitcoin\s+usdt\b|\bbtc\s+usdt\b""", RegexOption.IGNORE_CASE) to "BTC/USDT",
        // Common call/action STT mishearings
        Regex("""\bpick\s+up\s+the\s+cool\b|\banswer\s+the\s+cool\b""", RegexOption.IGNORE_CASE) to "answer the call",
        Regex("""\bhung\s+up\b(?=\s*$)""", RegexOption.IGNORE_CASE) to "hang up",
        Regex("""\bscreen\s+shot\b""", RegexOption.IGNORE_CASE) to "screenshot",
        Regex("""\bflick\s+on\s+flashlight\b""", RegexOption.IGNORE_CASE) to "turn on flashlight",
        Regex("""\bscan\s+my\s+models\b|\bscan\s+models\b""", RegexOption.IGNORE_CASE) to "scan available models",
        // Leading accidental ASR filler words
        Regex("""^(?:um+|uh+|ah+|er+|hmm+)[,\s]+""", RegexOption.IGNORE_CASE) to ""
    )

    private val actionBoostVerbs = setOf(
        "open", "launch", "start", "close", "call", "answer", "pick", "decline", "reject",
        "end", "hang", "text", "message", "send", "reply", "whatsapp", "telegram",
        "search", "find", "check", "show", "read", "summarize", "translate", "explain",
        "set", "alarm", "timer", "remind", "schedule", "play", "pause", "stop", "skip",
        "next", "volume", "brightness", "wifi", "bluetooth", "flashlight", "torch",
        "screenshot", "swipe", "scroll", "tap", "click", "press", "double", "triple",
        "long", "drag", "drop", "pinch", "zoom", "rotate", "draw", "circle", "star",
        "zigzag", "spiral", "diamond", "heart", "scan", "history", "repeat", "chrome",
        "youtube", "tradingview", "spotify", "instagram", "tiktok", "github", "gmail"
    )

    private val properBrandPrefixes = listOf(
        "WhatsApp", "YouTube", "TradingView", "Thinkorswim", "Telegram",
        "Instagram", "TikTok", "GitHub", "IBKR", "OpenAI", "ChatGPT",
        "DeepSeek", "Pine Script", "Chrome", "Spotify", "EUR/USD", "GBP/USD",
        "USD/JPY", "XAU/USD", "BTC/USDT"
    )

    fun repairTranscript(raw: String): String {
        var text = raw.trim().replace(Regex("\\s+"), " ")
        if (text.isBlank()) return ""
        for ((pattern, replacement) in domainPhraseRepairs) {
            // Only turn "what's up" into "WhatsApp" when used like an app command, not a casual greeting
            if (replacement == "WhatsApp" &&
                Regex("""^(?:hey|yo|hi)?\s*(?:zyrax\s*)?what'?s\s+up\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)
            ) {
                continue
            }
            text = text.replace(pattern, replacement)
        }
        val originallyLowerLead = text.firstOrNull()?.isLowerCase() == true
        val reliabilityRepaired = com.example.assistant.ZyraxReliabilityCore.repairVoiceCommand(text).repaired.ifBlank { text }
        val expanded = com.example.assistant.ZyraxConversationBrain.expandCommandHeadOnly(reliabilityRepaired)
            .trim()
            .replace(Regex("\\s+"), " ")
        val keepUpper = !originallyLowerLead ||
            expanded.startsWith("I ") ||
            expanded.startsWith("I'") ||
            (expanded.length >= 2 && expanded[0].isUpperCase() && expanded[1].isUpperCase()) ||
            properBrandPrefixes.any { expanded.startsWith(it) }
        return if (keepUpper) expanded else expanded.replaceFirstChar { it.lowercase(Locale.US) }
    }

    fun pickBestCandidate(
        candidates: List<String>,
        confidenceScores: FloatArray? = null,
        installedAppNames: Collection<String> = emptyList(),
        inStandby: Boolean = false
    ): String {
        val cleaned = candidates.map { it.trim() }.filter { it.isNotBlank() }
        if (cleaned.isEmpty()) return ""

        val lowerApps = installedAppNames.map { it.lowercase(Locale.US).trim() }.filter { it.length >= 3 }.toSet()
        var bestText = repairTranscript(cleaned.first())
        var bestScore = Double.NEGATIVE_INFINITY

        cleaned.take(5).forEachIndexed { idx, raw ->
            val repaired = repairTranscript(raw)
            val lower = repaired.lowercase(Locale.US)
            val tokens = lower.split(Regex("[^a-z0-9']+")).filter { it.isNotBlank() }

            // Base recognizer confidence (or rank decay when OEM omits scores)
            var score = when {
                confidenceScores != null && idx < confidenceScores.size && confidenceScores[idx] > 0f ->
                    confidenceScores[idx].toDouble() * 4.0
                else -> (5 - idx) * 0.45
            }

            // Reward wake phrase precision
            val wakeEval = ContextualWakeDetector.evaluate(repaired, inActiveConversation = !inStandby)
            if (wakeEval.intent == WakeIntent.DIRECT_WAKE) {
                score += if (inStandby) 3.8 else 1.2
            }

            // Reward candidates that contain real command verbs
            val verbHits = tokens.count { it in actionBoostVerbs }
            score += (verbHits.coerceAtMost(4) * 0.65)

            // Reward candidates that match installed app names
            if (lowerApps.isNotEmpty() && lowerApps.any { app -> app in lower }) {
                score += 1.6
            }

            // Reward clean parseable commands over garbled homophones
            val parsed = runCatching { JarvisSystemAssistant.parseCommands(repaired) }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) {
                score += 1.4
            }

            // Slight bonus for slightly richer complete sentences (avoid truncated 1-word misfires)
            if (tokens.size in 2..18) {
                score += 0.25
            }

            if (score > bestScore) {
                bestScore = score
                bestText = repaired
            }
        }

        return bestText
    }
}

/**
 * Exposes ONLY 100% human neural voices:
 * - NVIDIA Magpie TTS (VoicePersonality)
 * - ALL 54 Kokoro-82M Studio free voices
 * - ALL 38 Instant Cloud Neural MP3 free voices
 * Never returns robotic on-device Android TTS voices.
 */
object VoiceEngineCatalog {

    fun discoverBestLocalVoices(@Suppress("UNUSED_PARAMETER") tts: TextToSpeech?): List<InstalledVoiceOption> {
        return NeuralVoiceCatalog.toInstalledVoiceOptions()
    }

    private fun toVoiceOption(v: Voice): InstalledVoiceOption {
        val nameLower = v.name.lowercase(Locale.US)
        val isNet = v.isNetworkConnectionRequired
        val localeTag = v.locale?.toLanguageTag() ?: "en-US"
        val regionLabel = when {
            localeTag.startsWith("en-GB", true) -> "UK"
            localeTag.startsWith("en-US", true) -> "US"
            localeTag.startsWith("en-AU", true) -> "AU"
            localeTag.startsWith("en-IN", true) -> "IN"
            localeTag.startsWith("en-IE", true) -> "IE"
            localeTag.startsWith("en-KE", true) -> "KE"
            localeTag.startsWith("en-ZA", true) -> "ZA"
            localeTag.startsWith("en-NG", true) -> "NG"
            localeTag.startsWith("en-CA", true) -> "CA"
            else -> v.locale?.country?.uppercase(Locale.US).orEmpty().ifBlank { "EN" }
        }

        val score = buildQualityScore(v, nameLower, isNet, localeTag)
        val badge = when {
            score >= 850 -> "STUDIO HD"
            score >= 700 -> "NEURAL"
            isNet -> "CLOUD"
            v.quality >= Voice.QUALITY_HIGH -> "HIGH"
            else -> "LOCAL"
        }

        // Turn cryptic IDs like "en-gb-x-gba-network" into friendly names
        val shortCode = v.name
            .substringAfter("-x-", v.name)
            .replace("-network", "")
            .replace("-local", "")
            .replace("_", " ")
            .replace("-", " ")
            .uppercase(Locale.US)
            .take(12)

        return InstalledVoiceOption(
            id = v.name,
            displayName = "$regionLabel • $shortCode",
            localeTag = localeTag,
            isNetwork = isNet,
            qualityScore = score,
            badge = badge
        )
    }

    private fun buildQualityScore(v: Voice, nameLower: String, isNet: Boolean, localeTag: String): Int {
        var score = v.quality
        if (isNet) score += 260
        if ("wavenet" in nameLower || "neural" in nameLower || "studio" in nameLower || "journey" in nameLower || "chirp" in nameLower) {
            score += 340
        }
        if ("gba" in nameLower || "gbd" in nameLower || "rjs" in nameLower || "iol" in nameLower || "tpf" in nameLower || "sfg" in nameLower) {
            score += 75
        }
        if (localeTag.startsWith("en-GB", true) || localeTag.startsWith("en-US", true)) {
            score += 45
        }
        if (v.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) {
            score -= 600
        }
        return score
    }

    fun resolveBestVoiceObject(
        tts: TextToSpeech,
        preferredVoiceName: String,
        personality: VoicePersonality
    ): Voice? {
        val voices = runCatching { tts.voices.orEmpty() }.getOrDefault(emptyList())
        if (voices.isEmpty()) return null

        if (preferredVoiceName.isNotBlank()) {
            voices.firstOrNull { it.name == preferredVoiceName }?.let { return it }
        }

        val options = discoverBestLocalVoices(tts)
        if (options.isEmpty()) return null

        // Prefer UK British accent for classic Jarvis persona when available
        val targetLocale = when (personality) {
            VoicePersonality.JARVIS_CLASSIC, VoicePersonality.LEO_CALM -> "en-GB"
            else -> "en-US"
        }
        val preferredOpt = options.firstOrNull { it.localeTag.startsWith(targetLocale, true) && it.qualityScore >= 500 }
            ?: options.first()
        return voices.firstOrNull { it.name == preferredOpt.id }
    }
}
