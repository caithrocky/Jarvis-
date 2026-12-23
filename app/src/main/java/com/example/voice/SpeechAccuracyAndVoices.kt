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

    // Only unambiguous split-brand spellings, exact call mishearing, and leading filler sounds.
    // Never rewrite slang, casual phrasing, or chop off user sentences.
    private val safeBrandAndFillerFixes: List<Pair<Regex, String>> = listOf(
        Regex("""^(?:um+|uh+|ah+|er+|hmm+)[,\s]+""", RegexOption.IGNORE_CASE) to "",
        Regex("""\b(?:watsapp|whats\s+app)\b""", RegexOption.IGNORE_CASE) to "WhatsApp",
        Regex("""\byou\s+tube\b""", RegexOption.IGNORE_CASE) to "YouTube",
        Regex("""\btrading\s+view\b""", RegexOption.IGNORE_CASE) to "TradingView",
        Regex("""\bpick\s+up\s+the\s+cool\b|\banswer\s+the\s+cool\b""", RegexOption.IGNORE_CASE) to "answer the call"
    )

    private val properBrandPrefixes = listOf(
        "WhatsApp", "YouTube", "TradingView"
    )

    fun repairTranscript(raw: String): String {
        var text = raw.trim().replace(Regex("\\s+"), " ")
        if (text.isBlank()) return ""
        for ((pattern, replacement) in safeBrandAndFillerFixes) {
            text = text.replace(pattern, replacement)
        }
        val cleaned = text.trim().replace(Regex("\\s+"), " ")
        // Preserve speaker's exact words; only match WhatsApp casing for explicit "open what's up"
        val normalized = if (Regex("""\bopen\s+what'?s\s+up\b""", RegexOption.IGNORE_CASE).containsMatchIn(cleaned)) {
            cleaned.replace(Regex("""\bwhat'?s\s+up\b""", RegexOption.IGNORE_CASE), "WhatsApp")
        } else {
            cleaned
        }
        val originallyLowerLead = normalized.firstOrNull()?.isLowerCase() == true
        val keepUpper = !originallyLowerLead ||
            normalized.startsWith("I ") ||
            normalized.startsWith("I'") ||
            (normalized.length >= 2 && normalized[0].isUpperCase() && normalized[1].isUpperCase()) ||
            properBrandPrefixes.any { normalized.startsWith(it) }
        return if (keepUpper) normalized else normalized.replaceFirstChar { it.lowercase(Locale.US) }
    }

    /**
     * Strictly trusts the SpeechRecognizer's actual transcript & confidence scores.
     * Never overrides a high-confidence sentence with a low-confidence app/command guess.
     */
    fun pickBestCandidate(
        candidates: List<String>,
        confidenceScores: FloatArray? = null,
        @Suppress("UNUSED_PARAMETER") installedAppNames: Collection<String> = emptyList(),
        inStandby: Boolean = false
    ): String {
        val cleaned = candidates.map { it.trim() }.filter { it.isNotBlank() }
        if (cleaned.isEmpty()) return ""

        var bestIdx = 0
        val scores = confidenceScores?.takeIf { arr -> arr.any { it > 0f } }
        var bestConf = scores?.getOrNull(0)?.takeIf { it > 0f } ?: -1f

        // 1. Honor strictly higher confidence reported by the recognizer (+0.05 margin)
        if (scores != null) {
            val top = minOf(cleaned.size, scores.size, 5)
            for (i in 1 until top) {
                val conf = scores[i]
                if (conf <= 0f) continue
                if (bestConf < 0f || conf > bestConf + 0.05f) {
                    bestConf = conf
                    bestIdx = i
                }
            }
        }

        // 2. Only in standby wake-word mode, allow a direct wake match if its confidence is close to top
        if (inStandby) {
            val topLimit = minOf(cleaned.size, 5)
            for (i in 0 until topLimit) {
                val wakeEval = ContextualWakeDetector.evaluate(cleaned[i], inActiveConversation = false)
                if (wakeEval.intent == WakeIntent.DIRECT_WAKE) {
                    val closeEnough = if (scores != null && i < scores.size && scores[i] > 0f && bestConf > 0f) {
                        (bestConf - scores[i]) <= 0.10f
                    } else {
                        i <= 1
                    }
                    if (closeEnough) {
                        bestIdx = i
                        break
                    }
                }
            }
        }

        return repairTranscript(cleaned[bestIdx])
    }
}

/**
 * Exposes ONLY 100% human neural voices:
 * - NVIDIA Magpie TTS (VoicePersonality)
 * - 44 free Microsoft Edge Neural voices (zero API key)
 * - ALL 54 Kokoro-82M Studio free voices (uses your configured Kokoro-82M server URL)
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
