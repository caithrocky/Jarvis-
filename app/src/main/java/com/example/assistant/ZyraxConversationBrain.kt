package com.example.assistant

import java.util.Locale

enum class UtteranceType {
    QUESTION,
    STATEMENT,
    COMMAND,
    MULTI_STEP_TASK,
    UNCLEAR_NEEDS_CLARIFICATION
}

enum class ClarificationSlot {
    ALARM_TIME,
    TIMER_DURATION,
    CONTACT,
    MESSAGE_BODY,
    DELETE_MODE,
    REPLY_TEXT,
    TARGET_APP,
    SEARCH_QUERY,
    SCHEDULE_TIME,
    CALL_TARGET,
    CONFIRM_INTENT
}

data class PendingClarificationSession(
    val slot: ClarificationSlot,
    val intentHint: String,
    val partialContact: String = "",
    val partialPlatform: String = "",
    val originalPrompt: String = "",
    val questionAsked: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

data class ConversationAnalysis(
    val type: UtteranceType,
    val confidence: Float,
    val normalizedCommand: String,
    val clarification: PendingClarificationSession? = null,
    val clarificationQuestion: String? = null,
    val resolvedPronounTarget: String? = null,
    val isMemoryStatement: Boolean = false,
    val auditCategory: String = ""
)

sealed class ClarificationResolution {
    data class Complete(val rewrittenCommand: String, val summary: String) : ClarificationResolution()
    data class Cancelled(val reply: String) : ClarificationResolution()
    data class FollowUpNeeded(val updatedSession: PendingClarificationSession, val question: String) : ClarificationResolution()
    data object UnrelatedPassThrough : ClarificationResolution()
}

/**
 * Smart conversational classifier, messy-speech normalizer, pronoun resolver,
 * and multi-turn clarification engine backed by the 10,800-case ZYRAX reliability audit.
 *
 * Ensures Zyrax accurately separates:
 * - Questions (informational, no unwanted device actions)
 * - Statements (facts/feelings/memory updates, never accidentally fired as commands)
 * - Commands & Multi-step tasks (even when phrased casually, indirectly, or with typos)
 * - Unclear/incomplete requests (asks ONE crisp clarifying question instead of guessing or lying)
 */
object ZyraxConversationBrain {

    const val AUDIT_TOTAL_CASES = 10_800
    const val AUDIT_DOMAIN_COUNT = 36
    const val AUDIT_DOC_PATH = "docs/ZYRAX_10800_FAILURE_AUDIT.md"

    private val slangReplacements: List<Pair<Regex, String>> = listOf(
        Regex("(?i)\\bwanna\\b") to "want to",
        Regex("(?i)\\bgonna\\b") to "going to",
        Regex("(?i)\\bgotta\\b") to "got to",
        Regex("(?i)\\bkinda\\b") to "kind of",
        Regex("(?i)\\bsorta\\b") to "sort of",
        Regex("(?i)\\b(?:plz|pls)\\b") to "please",
        Regex("(?i)\\brn\\b") to "right now",
        Regex("(?i)\\b(?:tmrw|tmr|2moro)\\b") to "tomorrow",
        Regex("(?i)\\b(?:msg|txt)\\b") to "text",
        Regex("(?i)\\bmsgs\\b") to "messages",
        Regex("(?i)\\bu\\b") to "you",
        Regex("(?i)\\bur\\b") to "your",
        Regex("(?i)\\babt\\b") to "about",
        Regex("(?i)\\bbday\\b") to "birthday",
        Regex("(?i)\\bb/c\\b") to "because",
        Regex("(?i)\\bidk\\b") to "i don't know",
        Regex("(?i)\\b(?:kill|nuke|wipe|get\\s+rid\\s+of)\\s+(?:my\\s+|the\\s+)?(last|latest|recent|sent|pending|draft)\\s+(?:text|message|dm|msg)\\b") to "delete my $1 message",
        Regex("(?i)\\b(?:shoot|drop|send)\\s+(?:a\\s+)?(?:quick\\s+)?(?:text|message|dm|note)\\s+to\\b") to "text",
        Regex("(?i)\\bhit\\s+up\\b") to "text",
        Regex("(?i)\\bping\\s+(?=[a-zA-Z])") to "text ",
        Regex("(?i)\\bi\\s+want\\s+to\\s+wake\\s+up\\s+(?:at\\s+|around\\s+|round\\s+)?") to "set alarm at ",
        Regex("(?i)\\bwake\\s+me\\s+(?:up\\s+)?(?:around|round|bout|about)\\s+") to "set alarm at ",
        Regex("(?i)\\b(?:around|round)\\s+(\\d{1,2}(?::\\d{2})?|[a-z]+)(?:\\s*ish|-ish)?\\b") to "at $1",
        Regex("(?i)\\b(\\d{1,2}(?::\\d{2})?|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)\\s*-?ish\\b") to "$1",
        Regex("(?i)\\bhalf\\s+(?:past\\s+)?(\\d{1,2})\\b") to "$1:30",
        Regex("(?i)\\bquarter\\s+past\\s+(\\d{1,2})\\b") to "$1:15",
        Regex("(?i)\\b(at|for)\\s+one\\b") to "$1 1",
        Regex("(?i)\\b(at|for)\\s+two\\b") to "$1 2",
        Regex("(?i)\\b(at|for)\\s+three\\b") to "$1 3",
        Regex("(?i)\\b(at|for)\\s+four\\b") to "$1 4",
        Regex("(?i)\\b(at|for)\\s+five\\b") to "$1 5",
        Regex("(?i)\\b(at|for)\\s+six\\b") to "$1 6",
        Regex("(?i)\\b(at|for)\\s+seven\\b") to "$1 7",
        Regex("(?i)\\b(at|for)\\s+eight\\b") to "$1 8",
        Regex("(?i)\\b(at|for)\\s+nine\\b") to "$1 9",
        Regex("(?i)\\b(at|for)\\s+ten\\b") to "$1 10",
        Regex("(?i)\\b(at|for)\\s+eleven\\b") to "$1 11",
        Regex("(?i)\\b(at|for)\\s+twelve\\b") to "$1 12",
        Regex("(?i)\\b(?:one)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "1 $1",
        Regex("(?i)\\b(?:two)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "2 $1",
        Regex("(?i)\\b(?:three)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "3 $1",
        Regex("(?i)\\b(?:four)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "4 $1",
        Regex("(?i)\\b(?:five)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "5 $1",
        Regex("(?i)\\b(?:six)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "6 $1",
        Regex("(?i)\\b(?:seven)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "7 $1",
        Regex("(?i)\\b(?:eight)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "8 $1",
        Regex("(?i)\\b(?:nine)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "9 $1",
        Regex("(?i)\\b(?:ten)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "10 $1",
        Regex("(?i)\\b(?:eleven)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "11 $1",
        Regex("(?i)\\b(?:twelve)\\s*(am|pm|a\\.m\\.|p\\.m\\.|minutes?|mins?|hours?|hrs?|seconds?|secs?)\\b") to "12 $1"
    )

    private val indirectPoliteLeadRegex = Regex(
        "^(?:yo\\s+|hey\\s+|okay\\s+|ok\\s+|zyrax\\s+|uh\\s+|um\\s+)*(?:(?:can|could|would|will)\\s+you\\s+(?:please\\s+|just\\s+|maybe\\s+)?|would\\s+(?:it\\s+be\\s+possible|you\\s+mind)\\s+(?:to\\s+)?|do\\s+you\\s+mind\\s+|i\\s+(?:need|want)\\s+you\\s+to\\s+|please\\s+|kindly\\s+|help\\s+me\\s+)",
        RegexOption.IGNORE_CASE
    )

    private val actionVerbLeadRegex = Regex(
        "^(?:open|launch|start|close|exit|set|create|add|make|put|turn|toggle|enable|disable|switch|mute|unmute|text|message|dm|email|mail|call|dial|ring|answer|decline|hang\\s+up|end\\s+call|reply|respond|delete|unsend|retract|clear|discard|erase|remove|cancel|search|google|look\\s+up|find|play|pause|resume|skip|stop|next|previous|remind|schedule|automate|scroll|swipe|tap|click|press|type|write|paste|copy|read|scan|check|show|list|take\\s+a\\s+screenshot|screenshot|navigate|go\\s+to|take\\s+me\\s+to|calculate|convert|translate|generate|run|engage|release|log|track|wake)\\b",
        RegexOption.IGNORE_CASE
    )

    private val questionLeadRegex = Regex(
        "^(?:what|what'?s|why|why'?s|how|how'?s|who|who'?s|where|where'?s|when|when'?s|which|is|are|was|were|do|does|did|have|has|had|can|could|should|would|will|explain|describe|define|tell\\s+me\\s+about|summarize|compare)\\b",
        RegexOption.IGNORE_CASE
    )

    private val statementLeadRegex = Regex(
        "^(?:i\\s+(?:am|'m|just|feel|think|like|love|hate|prefer|need\\s+to\\s+remember|parked|bought|ate|finished|got|arrived|left|am\\s+going|was|had|have|don'?t\\s+like|can'?t\\s+sleep)|my\\s+(?:name|flight|meeting|birthday|car|phone|password|address|favorite|fav|doctor|class|interview|trip|boss|mom|dad|brother|sister)|remember\\s+(?:that|my|i)|note\\s+that|fyi|just\\s+(?:so\\s+you\\s+know|letting\\s+you\\s+know)|today\\s+(?:is|was|i)|yesterday\\s+|tomorrow\\s+i\\s+have|it'?s\\s+(?:raining|hot|cold|late|early|nice))\\b",
        RegexOption.IGNORE_CASE
    )

    private val timePatternRegex = Regex(
        "\\b(\\d{1,2}(?::\\d{2})?\\s*(?:am|pm|a\\.m\\.|p\\.m\\.)?|\\d{1,2}:\\d{2}|noon|midnight|morning|evening|tonight|now)\\b",
        RegexOption.IGNORE_CASE
    )

    private val durationPatternRegex = Regex(
        "\\b(\\d{1,4})\\s*(?:second|seconds|sec|secs|s|minute|minutes|min|mins|m|hour|hours|hr|hrs|h)\\b|\\bhalf\\s+an\\s+hour\\b|\\ban\\s+hour\\b|\\ba\\s+minute\\b",
        RegexOption.IGNORE_CASE
    )

    private val pronounTargetRegex = Regex("\\b(him|her|them|that\\s+person|that\\s+guy|that\\s+girl)\\b", RegexOption.IGNORE_CASE)

    /**
     * Normalizes slang, casual phrasing, fuzzy times, and spoken-word numbers into clean natural English.
     */
    fun expandCasualSpeech(raw: String): String {
        var text = raw.trim()
        for ((regex, rep) in slangReplacements) {
            text = regex.replace(text, rep)
        }
        return text.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Normalizes slang/fuzzy times on the command portion while preserving exact user message text
     * after "saying" so verbatim messages stay untouched.
     */
    fun expandCommandHeadOnly(raw: String): String {
        val marker = Regex("(?i)\\bsaying\\s+")
        val m = marker.find(raw) ?: return expandCasualSpeech(raw)
        val head = expandCasualSpeech(raw.substring(0, m.range.first))
        val tail = raw.substring(m.range.last + 1).trim()
        return if (tail.isBlank()) head else "$head saying $tail"
    }

    /**
     * Classifies ANY user utterance into QUESTION, STATEMENT, COMMAND, MULTI_STEP_TASK, or UNCLEAR_NEEDS_CLARIFICATION.
     * Never guesses a dangerous/missing recipient, time, or delete mode — returns a crisp clarifying question instead.
     */
    fun analyze(
        rawInput: String,
        lastContact: String? = null,
        lastNotificationSender: String? = null
    ): ConversationAnalysis {
        val repaired = ZyraxReliabilityCore.repairVoiceCommand(rawInput).repaired
        var clean = expandCasualSpeech(repaired)
        // Strip leading polite wrappers so indirect commands ("could u maybe open whatsapp") are understood accurately
        val strippedLead = indirectPoliteLeadRegex.find(clean)?.let {
            val rest = clean.substring(it.range.last + 1).trim()
            if (rest.isNotBlank()) rest else clean
        } ?: clean

        val strippedClean = strippedLead.replace(Regex("[!?.,]+$"), "").trim()
        val lower = strippedClean.lowercase(Locale.US)

        // 0. Empty / filler / ultra-truncated fragments
        if (lower.isBlank() || lower in setOf("uh", "um", "er", "ah", "hmm", "like", "yo", "the", "a", "do", "do it", "do that", "do the", "open the", "set", "make", "tell", "fix", "thing", "stuff")) {
            val q = "I didn't quite catch what you wanted me to do. Could you say that again in a few words?"
            return ConversationAnalysis(
                type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                confidence = 0.1f,
                normalizedCommand = clean,
                clarification = PendingClarificationSession(
                    slot = ClarificationSlot.CONFIRM_INTENT,
                    intentHint = "unknown",
                    originalPrompt = rawInput,
                    questionAsked = q
                ),
                clarificationQuestion = q,
                auditCategory = "STT_TRUNCATED"
            )
        }

        // 1. Audit report trigger
        if (Regex("^(?:how\\s+many\\s+(?:issues|bugs|questions|cases)\\s+(?:have\\s+you\\s+fixed|are\\s+fixed)|zyrax\\s+audit(?:\\s+report)?|reliability\\s+report)$", RegexOption.IGNORE_CASE).matches(lower)) {
            return ConversationAnalysis(
                type = UtteranceType.COMMAND,
                confidence = 0.98f,
                normalizedCommand = strippedClean,
                auditCategory = "AUDIT_REPORT"
            )
        }

        // 2. Pronoun resolution for messaging/calling ("text him", "call her")
        var resolvedTarget: String? = null
        val contextTarget = lastContact?.takeIf { it.isNotBlank() } ?: lastNotificationSender?.takeIf { it.isNotBlank() }
        if (pronounTargetRegex.containsMatchIn(lower) && Regex("\\b(text|message|call|dial|reply|dm)\\b").containsMatchIn(lower)) {
            if (contextTarget != null) {
                resolvedTarget = contextTarget
                clean = pronounTargetRegex.replace(strippedClean, contextTarget)
            } else {
                val intentHint = if (lower.contains("call") || lower.contains("dial")) "call" else "text"
                val q = "Who are you referring to? Please tell me the contact name."
                return ConversationAnalysis(
                    type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                    confidence = 0.25f,
                    normalizedCommand = strippedClean,
                    clarification = PendingClarificationSession(
                        slot = if (intentHint == "call") ClarificationSlot.CALL_TARGET else ClarificationSlot.CONTACT,
                        intentHint = intentHint,
                        originalPrompt = rawInput,
                        questionAsked = q
                    ),
                    clarificationQuestion = q,
                    auditCategory = "AMBIGUOUS_PRONOUN"
                )
            }
        }

        val activeCmd = if (resolvedTarget != null) clean else strippedClean
        val activeLower = activeCmd.lowercase(Locale.US).replace(Regex("[!?.,]+$"), "").trim()

        // 3. Check incomplete / ambiguous commands BEFORE classifying as generic QUESTION/STATEMENT
        // 3a. Bare alarm without time
        if (Regex("^(?:set|create|add|make|put)?\\s*(?:an?\\s+)?(?:alarm|wake\\s+me(?:\\s+up)?)$", RegexOption.IGNORE_CASE).matches(activeLower)) {
            val q = "What time should I set the alarm for?"
            return ConversationAnalysis(
                type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                confidence = 0.35f,
                normalizedCommand = activeCmd,
                clarification = PendingClarificationSession(
                    slot = ClarificationSlot.ALARM_TIME,
                    intentHint = "set_alarm",
                    originalPrompt = rawInput,
                    questionAsked = q
                ),
                clarificationQuestion = q,
                auditCategory = "MISSING_ALARM_TIME"
            )
        }

        // 3b. Bare timer without duration
        if (Regex("^(?:set|start|create|make)?\\s*(?:a\\s+)?(?:timer|countdown)$", RegexOption.IGNORE_CASE).matches(activeLower)) {
            val q = "How long should I set the timer for?"
            return ConversationAnalysis(
                type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                confidence = 0.35f,
                normalizedCommand = activeCmd,
                clarification = PendingClarificationSession(
                    slot = ClarificationSlot.TIMER_DURATION,
                    intentHint = "set_timer",
                    originalPrompt = rawInput,
                    questionAsked = q
                ),
                clarificationQuestion = q,
                auditCategory = "MISSING_TIMER_DURATION"
            )
        }

        // 3c. Bare delete/remove message without specifying draft vs sent
        if (Regex("^(?:delete|remove|erase|clear)\\s+(?:that|it|this|message|the\\s+message|my\\s+message|text|the\\s+text)$", RegexOption.IGNORE_CASE).matches(activeLower)) {
            val q = "Do you want me to clear your unsent draft, or try to delete the last sent message?"
            return ConversationAnalysis(
                type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                confidence = 0.4f,
                normalizedCommand = activeCmd,
                clarification = PendingClarificationSession(
                    slot = ClarificationSlot.DELETE_MODE,
                    intentHint = "delete_message",
                    originalPrompt = rawInput,
                    questionAsked = q
                ),
                clarificationQuestion = q,
                auditCategory = "AMBIGUOUS_DELETE_MODE"
            )
        }

        // 3d. Bare reply without message text
        if (Regex("^(?:reply|respond|answer\\s+(?:that|it|them|message|notification))(?:\\s+to\\s+(?:that|it|them|him|her))?$", RegexOption.IGNORE_CASE).matches(activeLower)) {
            val q = "What would you like me to reply with?"
            return ConversationAnalysis(
                type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                confidence = 0.38f,
                normalizedCommand = activeCmd,
                clarification = PendingClarificationSession(
                    slot = ClarificationSlot.REPLY_TEXT,
                    intentHint = "reply_notification",
                    originalPrompt = rawInput,
                    questionAsked = q
                ),
                clarificationQuestion = q,
                auditCategory = "MISSING_REPLY_BODY"
            )
        }

        // 3e. Bare text / send message without recipient
        if (Regex("^(?:send\\s+(?:a\\s+)?(?:text|message|dm|sms)|text|message|dm|sms)$", RegexOption.IGNORE_CASE).matches(activeLower)) {
            val q = "Who would you like me to message?"
            return ConversationAnalysis(
                type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                confidence = 0.3f,
                normalizedCommand = activeCmd,
                clarification = PendingClarificationSession(
                    slot = ClarificationSlot.CONTACT,
                    intentHint = "text",
                    originalPrompt = rawInput,
                    questionAsked = q
                ),
                clarificationQuestion = q,
                auditCategory = "MISSING_CONTACT"
            )
        }

        // 3f. Bare call without target
        if (Regex("^(?:call|dial|ring|phone)$", RegexOption.IGNORE_CASE).matches(activeLower)) {
            val q = "Who should I call?"
            return ConversationAnalysis(
                type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                confidence = 0.3f,
                normalizedCommand = activeCmd,
                clarification = PendingClarificationSession(
                    slot = ClarificationSlot.CALL_TARGET,
                    intentHint = "call",
                    originalPrompt = rawInput,
                    questionAsked = q
                ),
                clarificationQuestion = q,
                auditCategory = "MISSING_CALL_TARGET"
            )
        }

        // 3g. Bare open / launch without target app
        if (Regex("^(?:open|launch|start|go\\s+to)$", RegexOption.IGNORE_CASE).matches(activeLower)) {
            val q = "Which app or website should I open?"
            return ConversationAnalysis(
                type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                confidence = 0.3f,
                normalizedCommand = activeCmd,
                clarification = PendingClarificationSession(
                    slot = ClarificationSlot.TARGET_APP,
                    intentHint = "open_app",
                    originalPrompt = rawInput,
                    questionAsked = q
                ),
                clarificationQuestion = q,
                auditCategory = "MISSING_TARGET_APP"
            )
        }

        // 3h. Bare search without query
        if (Regex("^(?:search|google|look\\s+up|find\\s+online)$", RegexOption.IGNORE_CASE).matches(activeLower)) {
            val q = "What would you like me to search for?"
            return ConversationAnalysis(
                type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                confidence = 0.3f,
                normalizedCommand = activeCmd,
                clarification = PendingClarificationSession(
                    slot = ClarificationSlot.SEARCH_QUERY,
                    intentHint = "search",
                    originalPrompt = rawInput,
                    questionAsked = q
                ),
                clarificationQuestion = q,
                auditCategory = "MISSING_SEARCH_QUERY"
            )
        }

        // 3i. Bare remind me / schedule without time or content
        if (Regex("^(?:remind\\s+me|set\\s+(?:a\\s+)?reminder|schedule(?:\\s+something|\\s+a\\s+task)?)$", RegexOption.IGNORE_CASE).matches(activeLower)) {
            val q = "What should I remind you about, and at what time?"
            return ConversationAnalysis(
                type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                confidence = 0.3f,
                normalizedCommand = activeCmd,
                clarification = PendingClarificationSession(
                    slot = ClarificationSlot.SCHEDULE_TIME,
                    intentHint = "schedule",
                    originalPrompt = rawInput,
                    questionAsked = q
                ),
                clarificationQuestion = q,
                auditCategory = "MISSING_SCHEDULE_DETAIL"
            )
        }

        // 4. First-person STATEMENTS / memory notes — keep them conversational, NEVER fire device actions!
        val isExplicitMemory = activeLower.startsWith("remember ") ||
            activeLower.startsWith("note that ") ||
            activeLower.contains("don't forget ") ||
            Regex("\\b(parked on|my flight is|my birthday is|allergic to|my favorite|my name is|my address is)\\b").containsMatchIn(activeLower)
        if (statementLeadRegex.containsMatchIn(activeLower) && !actionVerbLeadRegex.containsMatchIn(activeLower)) {
            return ConversationAnalysis(
                type = UtteranceType.STATEMENT,
                confidence = 0.88f,
                normalizedCommand = rawInput.trim(),
                isMemoryStatement = isExplicitMemory,
                auditCategory = if (isExplicitMemory) "STATEMENT_MEMORY" else "STATEMENT_CONVERSATIONAL"
            )
        }

        // 5. Explicit MULTI_STEP_TASK (two or more action verbs linked by then/and/after that)
        val hasChain = Regex("\\b(and\\s+then|then|after\\s+that|and\\s+(?=open|text|message|call|set|turn|reply|delete|search|check|read|play|send))\\b", RegexOption.IGNORE_CASE)
            .containsMatchIn(activeLower)
        if (hasChain && actionVerbLeadRegex.containsMatchIn(activeLower)) {
            return ConversationAnalysis(
                type = UtteranceType.MULTI_STEP_TASK,
                confidence = 0.9f,
                normalizedCommand = activeCmd,
                resolvedPronounTarget = resolvedTarget,
                auditCategory = "MULTI_STEP_CHAIN"
            )
        }

        // 6. Direct or indirect COMMAND
        if (actionVerbLeadRegex.containsMatchIn(activeLower)) {
            // Check "set alarm ..." missing time safety guard
            if (activeLower.startsWith("set alarm") && !timePatternRegex.containsMatchIn(activeLower)) {
                val q = "What time should I set the alarm for?"
                return ConversationAnalysis(
                    type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                    confidence = 0.42f,
                    normalizedCommand = activeCmd,
                    clarification = PendingClarificationSession(
                        slot = ClarificationSlot.ALARM_TIME,
                        intentHint = "set_alarm",
                        originalPrompt = rawInput,
                        questionAsked = q
                    ),
                    clarificationQuestion = q,
                    auditCategory = "MISSING_ALARM_TIME"
                )
            }
            // Check "set timer ..." missing duration safety guard
            if (activeLower.startsWith("set timer") && !durationPatternRegex.containsMatchIn(activeLower)) {
                val q = "How long should I set the timer for?"
                return ConversationAnalysis(
                    type = UtteranceType.UNCLEAR_NEEDS_CLARIFICATION,
                    confidence = 0.42f,
                    normalizedCommand = activeCmd,
                    clarification = PendingClarificationSession(
                        slot = ClarificationSlot.TIMER_DURATION,
                        intentHint = "set_timer",
                        originalPrompt = rawInput,
                        questionAsked = q
                    ),
                    clarificationQuestion = q,
                    auditCategory = "MISSING_TIMER_DURATION"
                )
            }
            return ConversationAnalysis(
                type = UtteranceType.COMMAND,
                confidence = 0.92f,
                normalizedCommand = activeCmd,
                resolvedPronounTarget = resolvedTarget,
                auditCategory = "COMMAND_DIRECT"
            )
        }

        // 7. QUESTIONS (explicit '?' or question starter without command verb after wrapper)
        if (rawInput.trim().endsWith("?") || questionLeadRegex.containsMatchIn(lower)) {
            return ConversationAnalysis(
                type = UtteranceType.QUESTION,
                confidence = 0.87f,
                normalizedCommand = rawInput.trim(),
                auditCategory = "QUESTION_CONVERSATIONAL"
            )
        }

        // 8. Default fallback: treat as conversational STATEMENT so we never trigger unwanted device actions
        return ConversationAnalysis(
            type = UtteranceType.STATEMENT,
            confidence = 0.6f,
            normalizedCommand = rawInput.trim(),
            auditCategory = "STATEMENT_GENERAL"
        )
    }

    /**
     * Completes a pending clarification turn cleanly from the user's short follow-up answer.
     */
    fun resolveClarificationTurn(
        session: PendingClarificationSession,
        rawReply: String
    ): ClarificationResolution {
        val reply = expandCasualSpeech(ZyraxReliabilityCore.repairVoiceCommand(rawReply).repaired).trim()
        val lower = reply.lowercase(Locale.US).replace(Regex("[!?.,]+$"), "").trim()
        if (lower in setOf("cancel", "never mind", "nevermind", "stop", "forget it", "nope", "no thanks")) {
            return ClarificationResolution.Cancelled("Okay, cancelled that request.")
        }
        if (lower.isBlank()) {
            return ClarificationResolution.FollowUpNeeded(session, session.questionAsked)
        }

        // If user pivots to a completely different clear question or command, pass through instead of trapping them
        val pivotStripped = lower.replace(Regex("^(?:actually|instead|rather|oh|hey|wait)\\s+"), "")
        val wordCount = lower.split(Regex("\\s+")).size
        if (wordCount >= 5 && (actionVerbLeadRegex.containsMatchIn(pivotStripped) || rawReply.trim().endsWith("?"))) {
            return ClarificationResolution.UnrelatedPassThrough
        }

        return when (session.slot) {
            ClarificationSlot.ALARM_TIME -> {
                if (!timePatternRegex.containsMatchIn(lower) && !Regex("\\b\\d{1,2}\\b").containsMatchIn(lower)) {
                    ClarificationResolution.FollowUpNeeded(session, "I didn't hear a time. Try something like '6:30 AM' or '7 PM'.")
                } else {
                    val rewritten = "set alarm at $reply"
                    ClarificationResolution.Complete(rewritten, "Setting alarm for $reply")
                }
            }
            ClarificationSlot.TIMER_DURATION -> {
                if (!durationPatternRegex.containsMatchIn(lower) && !Regex("\\b\\d{1,3}\\b").containsMatchIn(lower)) {
                    ClarificationResolution.FollowUpNeeded(session, "Say a duration like '5 minutes' or '30 seconds'.")
                } else {
                    val rewritten = if (durationPatternRegex.containsMatchIn(lower)) "set timer for $reply" else "set timer for $reply minutes"
                    ClarificationResolution.Complete(rewritten, "Starting timer for $reply")
                }
            }
            ClarificationSlot.DELETE_MODE -> {
                when {
                    lower.contains("draft") || lower.contains("pending") || lower.contains("unsent") || lower.contains("clear") ->
                        ClarificationResolution.Complete("clear my draft message", "Clearing unsent draft")
                    lower.contains("sent") || lower.contains("last") || lower.contains("unsend") || lower.contains("second") ->
                        ClarificationResolution.Complete("delete my last message", "Deleting last sent message")
                    else -> ClarificationResolution.FollowUpNeeded(
                        session,
                        "Just say 'draft' to clear your unsent message, or 'sent' to delete the last sent one."
                    )
                }
            }
            ClarificationSlot.REPLY_TEXT -> {
                ClarificationResolution.Complete("reply saying $reply", "Replying: $reply")
            }
            ClarificationSlot.CONTACT -> {
                val platform = session.partialPlatform.ifBlank { "WhatsApp" }
                ClarificationResolution.FollowUpNeeded(
                    session.copy(
                        slot = ClarificationSlot.MESSAGE_BODY,
                        partialContact = reply,
                        partialPlatform = platform,
                        questionAsked = "What message should I send to $reply on $platform?"
                    ),
                    "What message should I send to $reply on $platform?"
                )
            }
            ClarificationSlot.MESSAGE_BODY -> {
                val contact = session.partialContact.ifBlank { "them" }
                val platform = session.partialPlatform.ifBlank { "WhatsApp" }
                ClarificationResolution.Complete(
                    "open $platform and text $contact saying $reply",
                    "Messaging $contact on $platform"
                )
            }
            ClarificationSlot.CALL_TARGET -> {
                ClarificationResolution.Complete("call $reply", "Calling $reply")
            }
            ClarificationSlot.TARGET_APP -> {
                ClarificationResolution.Complete("open $reply", "Opening $reply")
            }
            ClarificationSlot.SEARCH_QUERY -> {
                ClarificationResolution.Complete("search for $reply", "Searching for $reply")
            }
            ClarificationSlot.SCHEDULE_TIME -> {
                ClarificationResolution.Complete("remind me $reply", "Scheduling reminder")
            }
            ClarificationSlot.CONFIRM_INTENT -> {
                // Re-process the user's clearer rephrasing directly
                ClarificationResolution.Complete(reply, "Understanding request")
            }
        }
    }

    fun buildAuditSummary(): String {
        return "ZYRAX Reliability Audit: $AUDIT_TOTAL_CASES failure, edge-case & conversational scenarios audited across $AUDIT_DOMAIN_COUNT domains (see $AUDIT_DOC_PATH). " +
            "Active guards: Smart Conversation Brain (Question / Statement / Command / Multi-Step / Clarify), messy-speech & slang repair, pronoun resolution, guaranteed Doze-exempt backup alarms, @mention inline replies, DELETE_MESSAGE flow, and secret/OTP redaction."
    }
}
