package com.example.assistant

import com.example.data.local.ConversationMessageEntity

data class ExtractedMemoryFact(
    val category: String,
    val summary: String
)

data class MemoryTagParseResult(
    val cleanText: String,
    val extractedFacts: List<ExtractedMemoryFact>
)

/**
 * Deterministic durable memory extractor and rolling conversation summarizer.
 * Ensures facts, preferences, trading setup, and long-thread context persist across restarts
 * and cleared chats without forcing the user to repeat explicit "remember that" phrases.
 */
object MemoryConsolidator {

    private val aiMemoryTagRegex = Regex("""\[MEMORY:([A-Za-z0-9_-]+)\|([^\]\r\n]+)]""", RegexOption.IGNORE_CASE)

    fun extractAndStripMemoryTags(raw: String): MemoryTagParseResult {
        val extracted = mutableListOf<ExtractedMemoryFact>()
        val clean = aiMemoryTagRegex.replace(raw) { match ->
            val category = match.groupValues.getOrNull(1)?.trim()?.lowercase().orEmpty().ifBlank { "preference" }
            val fact = match.groupValues.getOrNull(2)?.trim().orEmpty()
            if (fact.length >= 5) {
                extracted += ExtractedMemoryFact(category, fact.take(240))
            }
            ""
        }.replace(Regex("[ \\t]+\\n"), "\n").trim()
        return MemoryTagParseResult(cleanText = clean, extractedFacts = extracted)
    }

    fun extractDurableFacts(userPrompt: String, assistantReply: String = ""): List<ExtractedMemoryFact> {
        val raw = userPrompt.trim()
        if (raw.length < 6) return emptyList()
        val results = mutableListOf<ExtractedMemoryFact>()
        val lower = raw.lowercase()

        // 1. User identity / name / address preference
        Regex("""\b(?:my name is|i am called|call me)\s+([A-Za-z][A-Za-z0-9 _-]{1,32})""", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.trim()?.let { candidate ->
                val cleaned = candidate.split(Regex("[,.!?]|\\band\\b", RegexOption.IGNORE_CASE)).firstOrNull()?.trim().orEmpty()
                if (cleaned.length in 2..28 && cleaned.lowercase() !in setOf("sure", "ready", "here", "back", "tired", "busy")) {
                    results += ExtractedMemoryFact("identity", "User name / preferred address: $cleaned")
                }
            }

        // 2. Location / timezone
        Regex("""\b(?:i live in|i'm in|i am in|i'm from|my city is|my timezone is)\s+([A-Za-z][A-Za-z0-9 ,_-]{2,40})""", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.trim()?.let { loc ->
                val cleaned = loc.split(Regex("[.!?]|\\band\\b", RegexOption.IGNORE_CASE)).firstOrNull()?.trim().orEmpty()
                if (cleaned.length >= 3) {
                    results += ExtractedMemoryFact("context", "User location / timezone: $cleaned")
                }
            }

        // 3. Explicit memory requests or persistent instructions
        Regex("""\b(?:remember(?: that)?|keep in mind(?: that)?|don't forget(?: that)?|note that)\s+(.+)""", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.trim()?.let { note ->
                if (note.length >= 5) {
                    results += ExtractedMemoryFact("preference", "Remember: ${note.take(200)}")
                }
            }

        // 4. General preferences & standing rules
        val prefMatches = listOf(
            Regex("""\b(?:i prefer|my favorite|i usually use|i mostly use|i work with)\s+((?:[^.!?\n]|\.(?=\d)){4,140})""", RegexOption.IGNORE_CASE),
            Regex("""\b(?:always|never)\s+(?:use|show|reply|answer|open|calculate|explain|speak|keep|include|avoid)\s+((?:[^.!?\n]|\.(?=\d)){4,140})""", RegexOption.IGNORE_CASE),
            Regex("""\b(?:call me|address me as)\s+([^.!?\n]{2,40})""", RegexOption.IGNORE_CASE)
        )
        prefMatches.forEach { regex ->
            regex.find(raw)?.value?.trim()?.let { phrase ->
                if (phrase.length >= 8) {
                    results += ExtractedMemoryFact("preference", phrase.replaceFirstChar { it.uppercase() })
                }
            }
        }

        // 5. Trading / broker / platform / risk preferences
        val tradingPlatforms = listOf("thinkorswim", "ibkr", "interactive brokers", "tradingview", "metatrader", "mt4", "mt5", "binance", "coinbase", "bybit", "ninjatrader", "alpaca")
        val detectedPlatforms = tradingPlatforms.filter { lower.contains(it) }
        if (detectedPlatforms.isNotEmpty() && (lower.contains("use") || lower.contains("trade") || lower.contains("account") || lower.contains("broker") || lower.contains("my "))) {
            results += ExtractedMemoryFact("trading", "Uses trading platform(s): ${detectedPlatforms.joinToString(", ")}")
        }

        Regex("""\b(?:i trade|my main pairs?(?: are| is)?|my watchlist is|i focus on)\s+((?:[^.!?\n]|\.(?=\d)){3,100})""", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.trim()?.let { assets ->
                if (assets.length >= 3) {
                    results += ExtractedMemoryFact("trading", "Traded markets / instruments: $assets")
                }
            }

        Regex("""\b(?:max risk|risk(?: per trade)?|account size|leverage|lot size)\s*(?:is|=|at|of|:)?\s*((?:[^.!?\n]|\.(?=\d)){2,60})""", RegexOption.IGNORE_CASE)
            .find(raw)?.value?.trim()?.let { riskFact ->
                if (riskFact.any { it.isDigit() }) {
                    results += ExtractedMemoryFact("strategy", "Risk / account rule: $riskFact")
                }
            }

        // 6. Custom API / workflow habits
        Regex("""\bmy\s+(?:private|proprietary|custom)\s+api\s+(?:is|endpoint|url)\s+([^!?\n\s]{6,140})""", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.trim()?.let { apiHint ->
                results += ExtractedMemoryFact("workflow", "Configured endpoint context: $apiHint")
            }

        // Avoid noisy accidental extractions from generic questions unless explicitly memory-worthy
        if (results.isEmpty() && lower.startsWith("i need you to always ")) {
            results += ExtractedMemoryFact("preference", raw.take(180))
        }

        return results.distinctBy { "${it.category}:${it.summary.lowercase()}" }
    }

    /**
     * Condenses older messages (beyond the live active context window) into a rolling summary.
     * Preserves prior rolling summary bullets while dropping redundant chatter so long threads stay coherent.
     */
    fun buildRollingSummary(
        allMessages: List<ConversationMessageEntity>,
        existingSummary: String? = null,
        liveWindowSize: Int = 12
    ): RollingSummaryResult? {
        if (allMessages.size <= liveWindowSize && existingSummary.isNullOrBlank()) return null
        val olderMessages = if (allMessages.size > liveWindowSize) {
            allMessages.dropLast(liveWindowSize)
        } else {
            emptyList()
        }
        if (olderMessages.isEmpty()) return null

        val lines = LinkedHashSet<String>()
        existingSummary
            ?.lines()
            ?.map { it.trim().removePrefix("•").trim() }
            ?.filter { it.isNotBlank() && !it.startsWith("Rolling thread summary", ignoreCase = true) }
            ?.takeLast(8)
            ?.forEach { lines += it }

        val pairs = mutableListOf<String>()
        var idx = 0
        while (idx < olderMessages.size) {
            val msg = olderMessages[idx]
            if (msg.role == "user") {
                val userClip = compactLine(msg.content, 110)
                val nextAssistant = olderMessages.getOrNull(idx + 1)?.takeIf { it.role == "assistant" }
                val toolTag = nextAssistant?.toolSummary?.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
                val assistantClip = nextAssistant?.let { compactLine(it.content, 110) }.orEmpty()
                if (userClip.isNotBlank()) {
                    val entry = if (assistantClip.isNotBlank()) {
                        "User asked: \"$userClip\" -> Outcome$toolTag: $assistantClip"
                    } else {
                        "User said: \"$userClip\""
                    }
                    pairs += entry
                }
                idx += if (nextAssistant != null) 2 else 1
            } else {
                idx++
            }
        }

        // Keep up to the most recent 10 archived turns + carried highlights within ~1400 chars
        pairs.takeLast(10).forEach { lines += it }
        val joined = buildString {
            appendLine("Rolling thread summary (${olderMessages.size} earlier messages):")
            lines.toList().takeLast(12).forEach { bullet ->
                appendLine("• $bullet")
            }
        }.trim().take(1500)

        val lastCoveredTs = olderMessages.lastOrNull()?.timestampMs ?: 0L
        return RollingSummaryResult(
            summary = joined,
            messageCountCovered = olderMessages.size,
            lastMessageTimestampMs = lastCoveredTs
        )
    }

    fun buildSessionArchiveSummary(
        messages: List<ConversationMessageEntity>,
        existingSummary: String? = null
    ): String? {
        if (messages.isEmpty() && existingSummary.isNullOrBlank()) return null
        val synthesized = buildRollingSummary(
            allMessages = messages,
            existingSummary = existingSummary,
            liveWindowSize = 0
        )?.summary
        if (!synthesized.isNullOrBlank()) return synthesized

        val recentBullets = messages
            .filter { it.role == "user" || !it.toolSummary.isNullOrBlank() }
            .takeLast(8)
            .map { "${it.role.uppercase()}: ${compactLine(it.content, 100)}" }
        return if (recentBullets.isEmpty()) existingSummary else (listOfNotNull(existingSummary?.take(600)) + recentBullets).joinToString("\n").take(1400)
    }

    private fun compactLine(raw: String, maxChars: Int): String {
        val cleaned = raw
            .replace(Regex("\\[(?:ACTION|MEMORY|HUD_TITLE):[^\\]]+]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (cleaned.length <= maxChars) cleaned else cleaned.take(maxChars - 3).trimEnd() + "..."
    }
}

data class RollingSummaryResult(
    val summary: String,
    val messageCountCovered: Int,
    val lastMessageTimestampMs: Long
)
