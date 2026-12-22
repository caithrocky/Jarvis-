package com.example.omnicore

import android.content.Context
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.UUID

enum class OmniCategory(val label: String, val shortLabel: String, val tabIndex: Int) {
    VOICE_AUDIO("Voice, Audio & Wake", "Voice", 2),
    VISION_EYES("Vision & Eyes", "Vision", 2),
    AUTOMATION("Android Automation", "Auto", 1),
    MESSAGING("Messaging & Social", "Msgs", 1),
    TRADING_FINANCE("Trading, Quant & Finance", "Quant", 0),
    MEMORY_REASONING("Memory & Reasoning", "Memory", 2),
    PRODUCTIVITY("Productivity & Planning", "Tasks", 2),
    HARDWARE_HOME("Smart Home & Hardware", "Home", 1),
    HEALTH_WELLBEING("Health & Wellbeing", "Health", 2),
    SECURITY_PRIVACY("Security & Privacy", "Secure", 1)
}

enum class OmniImplementationKind(val badge: String) {
    LOCAL_ENGINE("On-Device"),
    ANDROID_SDK("Android API"),
    LIVE_HTTP("Live HTTP"),
    COMPANION_BRIDGE("Bridge/Setup")
}

data class OmniFeatureSpec(
    val id: Int,
    val title: String,
    val summary: String,
    val category: OmniCategory,
    val kind: OmniImplementationKind,
    val voiceCommand: String,
    val toolKey: String,
    val hardwareNote: String = ""
)

data class OmniAutomationRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val triggerType: String, // "TIME", "BATTERY_LOW", "CHARGING", "WIFI", "GEOFENCE", "APP", "NOTIFICATION"
    val triggerValue: String,
    val actionType: String, // "SPEAK", "MODE", "DND", "SMS_DRAFT", "WEBHOOK", "CHECKLIST"
    val actionPayload: String,
    val enabled: Boolean = true,
    val lastTriggeredMs: Long = 0L
)

data class OmniTradeJournalEntry(
    val id: String = UUID.randomUUID().toString(),
    val symbol: String,
    val direction: String, // "LONG" or "SHORT"
    val entryPrice: Double,
    val exitPrice: Double,
    val quantity: Double,
    val fees: Double = 0.0,
    val setupTag: String = "Breakout",
    val emotionNote: String = "Disciplined",
    val timestampMs: Long = System.currentTimeMillis()
) {
    val grossPnl: Double
        get() = if (direction.equals("SHORT", ignoreCase = true)) {
            (entryPrice - exitPrice) * quantity
        } else {
            (exitPrice - entryPrice) * quantity
        }
    val netPnl: Double get() = grossPnl - fees
}

data class OmniExpenseEntry(
    val id: String = UUID.randomUUID().toString(),
    val merchant: String,
    val amount: Double,
    val currency: String = "USD",
    val category: String = "General",
    val isRecurring: Boolean = false,
    val billingCycleDays: Int = 30,
    val timestampMs: Long = System.currentTimeMillis()
)

data class OmniFlashcard(
    val id: String = UUID.randomUUID().toString(),
    val deck: String,
    val front: String,
    val back: String,
    val repetitions: Int = 0,
    val intervalDays: Int = 1,
    val easeFactor: Double = 2.5,
    val nextReviewMs: Long = System.currentTimeMillis()
)

data class OmniKnowledgeEdge(
    val id: String = UUID.randomUUID().toString(),
    val fromNode: String,
    val relation: String,
    val toNode: String,
    val confidence: Float = 0.9f,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class OmniTaskEntry(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val listType: String = "SHARED", // "SHARED", "GROCERY", "PACKING", "HABIT"
    val category: String = "General",
    val assignee: String = "Me",
    val done: Boolean = false,
    val dueAtMs: Long = 0L
)

data class OmniWorkoutLog(
    val id: String = UUID.randomUUID().toString(),
    val exercise: String,
    val sets: Int,
    val reps: Int,
    val weightKg: Double,
    val timestampMs: Long = System.currentTimeMillis()
)

data class OmniMedicationEntry(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val dosage: String,
    val timeLabel: String,
    val takenToday: Boolean = false,
    val lastTakenMs: Long = 0L
)

data class OmniInventoryItem(
    val id: String = UUID.randomUUID().toString(),
    val code: String,
    val label: String,
    val quantity: Int = 1,
    val location: String = "Home",
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class OmniAuditEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val featureId: Int,
    val category: String,
    val action: String,
    val detail: String,
    val allowed: Boolean = true
)

data class OmniCheckpoint(
    val id: String = UUID.randomUUID().toString(),
    val workflowName: String,
    val completedSteps: List<String> = emptyList(),
    val remainingSteps: List<String> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class OmniQueuedWebhook(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val method: String = "POST",
    val bodyJson: String = "{}",
    val createdAtMs: Long = System.currentTimeMillis(),
    val attempts: Int = 0
)

data class OmniVoiceMemo(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val transcript: String,
    val tags: List<String> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis()
)

data class OmniCustomPersona(
    val id: String,
    val name: String,
    val roleSummary: String,
    val systemInstruction: String
)

data class OmniCoreState(
    val disabledFeatureIds: Set<Int> = emptySet(),
    val customWakePhrase: String = "Hey Zyrax",
    val whisperSensitivity: Float = 0.72f,
    val adaptiveSpeechEnabled: Boolean = true,
    val noiseGateEnabled: Boolean = true,
    val meetingSpeakerDiarization: Boolean = true,
    val voiceMemos: List<OmniVoiceMemo> = emptyList(),
    val activePersonaId: String = "executive",
    val customPersonas: List<OmniCustomPersona> = defaultPersonas(),
    val automationRules: List<OmniAutomationRule> = defaultRules(),
    val vipContacts: List<String> = listOf("Mom", "Dad", "Emergency"),
    val tradeJournal: List<OmniTradeJournalEntry> = emptyList(),
    val expenses: List<OmniExpenseEntry> = emptyList(),
    val cachedFxRates: Map<String, Double> = mapOf(
        "USD" to 1.0, "EUR" to 0.92, "GBP" to 0.79, "JPY" to 154.2, "KES" to 129.0, "CAD" to 1.39, "AUD" to 1.53
    ),
    val fxUpdatedAtMs: Long = 0L,
    val blackoutEvents: List<String> = listOf("FOMC Rate Decision", "US CPI Release", "Non-Farm Payrolls"),
    val flashcards: List<OmniFlashcard> = emptyList(),
    val knowledgeEdges: List<OmniKnowledgeEdge> = emptyList(),
    val tasks: List<OmniTaskEntry> = emptyList(),
    val inventory: List<OmniInventoryItem> = emptyList(),
    val workouts: List<OmniWorkoutLog> = emptyList(),
    val medications: List<OmniMedicationEntry> = emptyList(),
    val hydrationMlToday: Int = 0,
    val hydrationGoalMl: Int = 2600,
    val breathingStreakDays: Int = 0,
    val sleepHoursLastNight: Double = 7.5,
    val homeAssistantUrl: String = "",
    val nfcTagDraft: String = "",
    val dryRunMode: Boolean = false,
    val panicLockdown: Boolean = false,
    val blockedPackages: Set<String> = emptySet(),
    val readOnlyPackages: Set<String> = emptySet(),
    val auditLog: List<OmniAuditEntry> = emptyList(),
    val checkpoints: List<OmniCheckpoint> = emptyList(),
    val webhookQueue: List<OmniQueuedWebhook> = emptyList(),
    val scheduledMessages: List<String> = emptyList(),
    val lastUpdatedMs: Long = System.currentTimeMillis()
) {
    val activeFeatureCount: Int get() = OmniFeatureCatalog.ALL.size - disabledFeatureIds.size

    companion object {
        fun defaultPersonas(): List<OmniCustomPersona> = listOf(
            OmniCustomPersona("executive", "Executive Aide", "Crisp, proactive, concise action plans.", "Answer decisively in bullet actions with owners and deadlines."),
            OmniCustomPersona("quant", "Quant Strategist", "Risk-first statistical trading analyst.", "Compute expectancy, drawdown, correlation, and invalidation levels first."),
            OmniCustomPersona("engineer", "Staff Engineer", "Root-cause debugger & architect.", "Diagnose root cause, verify edge cases, and keep changes minimal and clean."),
            OmniCustomPersona("legal_check", "Contract Checker", "Spots risky clauses and obligations.", "Highlight indemnity, auto-renewal, IP assignment, and termination traps."),
            OmniCustomPersona("security", "Security Auditor", "Zero-trust threat modeler.", "Identify phishing, privilege abuse, secret leaks, and mitigations."),
            OmniCustomPersona("coach", "Focus & Health Coach", "Calm habit and training partner.", "Give realistic sustainable steps tied to sleep, recovery, and consistency.")
        )

        fun defaultRules(): List<OmniAutomationRule> = listOf(
            OmniAutomationRule(name = "Bedtime Shield", triggerType = "TIME", triggerValue = "22:30", actionType = "MODE", actionPayload = "Enable DND, dim screen, check morning alarms"),
            OmniAutomationRule(name = "Low Battery Saver", triggerType = "BATTERY_LOW", triggerValue = "15", actionType = "SPEAK", actionPayload = "Battery below 15%. Suggesting saver mode."),
            OmniAutomationRule(name = "Morning Briefing", triggerType = "CHARGING", triggerValue = "07:00", actionType = "SPEAK", actionPayload = "Read weather, calendar conflicts, and VIP inbox.")
        )
    }
}

object OmniFeatureCatalog {
    val ALL: List<OmniFeatureSpec> = listOf(
        // 1–12: Voice, Audio & Wake
        OmniFeatureSpec(1, "Barge-In Interrupt", "Stops TTS immediately when you start speaking.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.ANDROID_SDK, "stop talking", "voice_profile"),
        OmniFeatureSpec(2, "Custom Wake Phrase Trainer", "Tune custom wake words and standby phrases.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.LOCAL_ENGINE, "set wake phrase", "voice_profile"),
        OmniFeatureSpec(3, "Whisper / Low-Voice Mode", "Boosts gain sensitivity for quiet speech detection.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.LOCAL_ENGINE, "whisper mode on", "voice_profile"),
        OmniFeatureSpec(4, "Multilingual Code-Switch", "Detects mixed-language sentences and picks locale.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.LOCAL_ENGINE, "detect language", "voice_lang"),
        OmniFeatureSpec(5, "Live Full-Duplex Interpreter", "Real-time bidirectional voice translation bridge.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.LOCAL_ENGINE, "open interpreter", "interpreter"),
        OmniFeatureSpec(6, "Adaptive Speech Speed", "Adjusts TTS rate dynamically by urgency & length.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.LOCAL_ENGINE, "adaptive speech", "voice_profile"),
        OmniFeatureSpec(7, "Meeting Diarization", "Separates speaker turns and creates action digests.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.LOCAL_ENGINE, "summarize meeting", "meeting_note"),
        OmniFeatureSpec(8, "Voice Memo Indexer", "Save, tag, and search spoken voice memos locally.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.LOCAL_ENGINE, "save voice memo", "voice_memo"),
        OmniFeatureSpec(9, "Call Screening Greeting", "Generates calm screening scripts & caller summaries.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.ANDROID_SDK, "screen incoming call", "call_screen"),
        OmniFeatureSpec(10, "Voicemail Spam Scorer", "Scores voicemail transcripts for scam/spam intent.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.LOCAL_ENGINE, "score voicemail", "voicemail_spam"),
        OmniFeatureSpec(11, "Noise-Gate & Clarity Profile", "RMS gating threshold tuning for loud environments.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.LOCAL_ENGINE, "noise gate on", "voice_profile"),
        OmniFeatureSpec(12, "Audio Ducking & Bluetooth Sync", "Manages focus ducking and headset route status.", OmniCategory.VOICE_AUDIO, OmniImplementationKind.ANDROID_SDK, "check audio route", "voice_profile"),

        // 13–22: Vision & Eyes
        OmniFeatureSpec(13, "Continuous AR Screen Guide", "Guides taps using live accessibility node reading.", OmniCategory.VISION_EYES, OmniImplementationKind.ANDROID_SDK, "guide me on screen", "vision_launch"),
        OmniFeatureSpec(14, "Receipt & Invoice Extractor", "Parses vendor, date, tax, and total into ledger.", OmniCategory.VISION_EYES, OmniImplementationKind.LOCAL_ENGINE, "scan receipt", "receipt_parser"),
        OmniFeatureSpec(15, "Math Equation Solver", "Evaluates arithmetic and algebra from camera/text.", OmniCategory.VISION_EYES, OmniImplementationKind.LOCAL_ENGINE, "solve equation", "math_solver"),
        OmniFeatureSpec(16, "Business Card to vCard", "Extracts name, phone, email, and exports vCard.", OmniCategory.VISION_EYES, OmniImplementationKind.LOCAL_ENGINE, "parse business card", "vcard_parser"),
        OmniFeatureSpec(17, "Medicine & Allergen Checker", "Flags common allergens and ingredient cautions.", OmniCategory.VISION_EYES, OmniImplementationKind.LOCAL_ENGINE, "check ingredients", "allergen_check"),
        OmniFeatureSpec(18, "Barcode & QR Inventory", "Tracks scanned SKUs, quantities, and locations.", OmniCategory.VISION_EYES, OmniImplementationKind.LOCAL_ENGINE, "add inventory item", "inventory"),
        OmniFeatureSpec(19, "Live Subtitle Formatter", "Formats spoken captions into clean SRT/line blocks.", OmniCategory.VISION_EYES, OmniImplementationKind.LOCAL_ENGINE, "format subtitles", "subtitle_tool"),
        OmniFeatureSpec(20, "Whiteboard Action Extractor", "Turns photo notes into structured task checklists.", OmniCategory.VISION_EYES, OmniImplementationKind.LOCAL_ENGINE, "extract action items", "whiteboard"),
        OmniFeatureSpec(21, "Parking / Location Memory", "Saves photo/text spot tags with quick retrieval.", OmniCategory.VISION_EYES, OmniImplementationKind.LOCAL_ENGINE, "remember parking spot", "parking_spot"),
        OmniFeatureSpec(22, "Object Color & Label Inspector", "Multimodal camera inspection via Vision Eyes.", OmniCategory.VISION_EYES, OmniImplementationKind.ANDROID_SDK, "open vision eyes", "vision_launch"),

        // 23–38: Android Device Automation
        OmniFeatureSpec(23, "If/Then Rules Engine", "Triggers actions on time, battery, charging, Wi-Fi.", OmniCategory.AUTOMATION, OmniImplementationKind.LOCAL_ENGINE, "show automation rules", "rules_engine"),
        OmniFeatureSpec(24, "Geofence Trigger Evaluator", "Checks Haversine radius distance to saved places.", OmniCategory.AUTOMATION, OmniImplementationKind.LOCAL_ENGINE, "check geofence", "geofence"),
        OmniFeatureSpec(25, "Battery & Charging Routines", "Executes low-battery and charger-plug automations.", OmniCategory.AUTOMATION, OmniImplementationKind.ANDROID_SDK, "check battery rules", "rules_engine"),
        OmniFeatureSpec(26, "Wi-Fi & BT State Rules", "Matches connected network rules for app modes.", OmniCategory.AUTOMATION, OmniImplementationKind.ANDROID_SDK, "run network rules", "rules_engine"),
        OmniFeatureSpec(27, "Driving Mode Routine", "Hands-free brief, DND prep, and nav launcher.", OmniCategory.AUTOMATION, OmniImplementationKind.ANDROID_SDK, "start driving mode", "routines"),
        OmniFeatureSpec(28, "Bedtime Routine", "Night checklist, DND prep, and sleep-cycle alarm.", OmniCategory.AUTOMATION, OmniImplementationKind.ANDROID_SDK, "start bedtime mode", "routines"),
        OmniFeatureSpec(29, "Morning Routine", "Briefing, inbox digest, weather, and schedule check.", OmniCategory.AUTOMATION, OmniImplementationKind.ANDROID_SDK, "start morning routine", "routines"),
        OmniFeatureSpec(30, "Notification Digest Grouper", "Batches non-urgent alerts into hourly summaries.", OmniCategory.AUTOMATION, OmniImplementationKind.ANDROID_SDK, "read notification digest", "notif_digest"),
        OmniFeatureSpec(31, "VIP Bypass Matcher", "Lets urgent contacts break through focus quiet mode.", OmniCategory.AUTOMATION, OmniImplementationKind.LOCAL_ENGINE, "show vip contacts", "vip_bypass"),
        OmniFeatureSpec(32, "Downloads File Sorter", "Categorizes files into Docs, Media, Archives, Code.", OmniCategory.AUTOMATION, OmniImplementationKind.LOCAL_ENGINE, "sort downloads", "file_sorter"),
        OmniFeatureSpec(33, "Duplicate File Scanner", "Groups duplicate filenames/sizes to reclaim space.", OmniCategory.AUTOMATION, OmniImplementationKind.LOCAL_ENGINE, "find duplicate files", "file_sorter"),
        OmniFeatureSpec(34, "Auto Screenshot Clean Plan", "Flags old/large screenshots ready for archive.", OmniCategory.AUTOMATION, OmniImplementationKind.LOCAL_ENGINE, "review screenshots", "file_sorter"),
        OmniFeatureSpec(35, "App Launch Routine Hook", "Triggers checklist when opening target apps.", OmniCategory.AUTOMATION, OmniImplementationKind.ANDROID_SDK, "configure app rule", "rules_engine"),
        OmniFeatureSpec(36, "Missed-Call SMS Follow-Up", "Drafts polite callback text for missed callers.", OmniCategory.AUTOMATION, OmniImplementationKind.ANDROID_SDK, "draft missed call sms", "missed_call"),
        OmniFeatureSpec(37, "Macro Import/Export Serializer", "Exports reusable multi-step gesture macros as JSON.", OmniCategory.AUTOMATION, OmniImplementationKind.LOCAL_ENGINE, "export macros", "macro_tool"),
        OmniFeatureSpec(38, "Cross-App Share Pipeline", "Routes text/links between apps via Android Intents.", OmniCategory.AUTOMATION, OmniImplementationKind.ANDROID_SDK, "share pipeline", "macro_tool"),

        // 39–48: Messaging & Social
        OmniFeatureSpec(39, "Unified Inbox Digest", "Combines recent WhatsApp, SMS, and app notices.", OmniCategory.MESSAGING, OmniImplementationKind.ANDROID_SDK, "read unified inbox", "notif_digest"),
        OmniFeatureSpec(40, "Smart Reply Suggestions", "Builds 3 context-aware replies by tone preset.", OmniCategory.MESSAGING, OmniImplementationKind.LOCAL_ENGINE, "suggest replies", "msg_composer"),
        OmniFeatureSpec(41, "Follow-Up Nudge Detector", "Finds unanswered threads needing a polite bump.", OmniCategory.MESSAGING, OmniImplementationKind.LOCAL_ENGINE, "check follow ups", "msg_composer"),
        OmniFeatureSpec(42, "Delayed Message Queue", "Queues future messages with reminder trigger time.", OmniCategory.MESSAGING, OmniImplementationKind.LOCAL_ENGINE, "schedule message", "msg_schedule"),
        OmniFeatureSpec(43, "Contact Dossier Card", "Summarizes VIP status, notes, and last interaction.", OmniCategory.MESSAGING, OmniImplementationKind.LOCAL_ENGINE, "show vip contacts", "vip_bypass"),
        OmniFeatureSpec(44, "Relationship Reminder", "Tracks birthdays and check-in nudge intervals.", OmniCategory.MESSAGING, OmniImplementationKind.LOCAL_ENGINE, "add check-in reminder", "tasks"),
        OmniFeatureSpec(45, "Group Chat Catch-Up", "Extracts key decisions & mentions from chat dumps.", OmniCategory.MESSAGING, OmniImplementationKind.LOCAL_ENGINE, "summarize group chat", "msg_composer"),
        OmniFeatureSpec(46, "Email Draft Formatter", "Formats subject, body, and bullets with tone control.", OmniCategory.MESSAGING, OmniImplementationKind.ANDROID_SDK, "draft email", "msg_composer"),
        OmniFeatureSpec(47, "Newsletter Unsubscribe Finder", "Detects bulk sender cues and opt-out URLs.", OmniCategory.MESSAGING, OmniImplementationKind.LOCAL_ENGINE, "check newsletter links", "phishing"),
        OmniFeatureSpec(48, "Social Post & Hashtag Planner", "Formats hooks, captions, and tag sets for posts.", OmniCategory.MESSAGING, OmniImplementationKind.LOCAL_ENGINE, "plan social post", "social_planner"),

        // 49–64: Trading, Quant & Finance
        OmniFeatureSpec(49, "Live Market Alert Rules", "Configures price/spread threshold alert specs.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "check market alerts", "quant_calc"),
        OmniFeatureSpec(50, "Pine Script Syntax Validator", "Checks parens, brackets, v4/v5 calls & study flags.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "validate pine script", "pine_validator"),
        OmniFeatureSpec(51, "Trade Journal & P&L Analytics", "Win rate, expectancy, profit factor, max drawdown.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "show trade journal", "trade_journal"),
        OmniFeatureSpec(52, "Execution Emotion Tagging", "Tracks setup tags & discipline vs net P&L.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "log trade", "trade_journal"),
        OmniFeatureSpec(53, "Position Size & Margin Calc", "Computes risk units, lots, stop cost & R:R ratio.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "calculate position size", "quant_calc"),
        OmniFeatureSpec(54, "Correlation Exposure Matrix", "Flags overlapping USD/EUR/Gold/BTC risk clusters.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "check correlation risk", "quant_calc"),
        OmniFeatureSpec(55, "SMA & RSI Rule Backtester", "Runs real strategy backtests on price series CSV.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "run backtest", "backtest"),
        OmniFeatureSpec(56, "Black-Scholes Option Greeks", "Call/Put price, Delta, Gamma, Theta & Vega math.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "option greeks", "greeks"),
        OmniFeatureSpec(57, "Economic Event Blackout Check", "Warns before high-impact macro news windows.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "check blackout events", "quant_calc"),
        OmniFeatureSpec(58, "Chart Pattern Checklists", "Structured confirmation criteria for setups.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "setup checklist", "trade_journal"),
        OmniFeatureSpec(59, "Pre-Market Morning Brief", "Prepares bias, risk cap, and macro event checklist.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "premarket brief", "quant_calc"),
        OmniFeatureSpec(60, "Dividend & Yield Tracker", "Annual dividend income & yield-on-cost calculator.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "calculate dividend yield", "finance_ledger"),
        OmniFeatureSpec(61, "Expense SMS/Bank Parser", "Extracts merchant, amount, currency & category.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "parse bank sms", "finance_ledger"),
        OmniFeatureSpec(62, "Recurring Subscription Detector", "Spots repeating charges and annual burn rate.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "detect subscriptions", "finance_ledger"),
        OmniFeatureSpec(63, "Offline Currency Converter", "Converts using cached multi-currency FX rates.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "convert currency", "finance_ledger"),
        OmniFeatureSpec(64, "Tax-Lot FIFO/LIFO Estimator", "Estimates realized gain/loss across buy lots.", OmniCategory.TRADING_FINANCE, OmniImplementationKind.LOCAL_ENGINE, "estimate tax lot", "finance_ledger"),

        // 65–74: Memory, Knowledge & Reasoning
        OmniFeatureSpec(65, "Local Semantic RAG Search", "TF-IDF cosine search across facts, memos & logs.", OmniCategory.MEMORY_REASONING, OmniImplementationKind.LOCAL_ENGINE, "search my memory", "rag_search"),
        OmniFeatureSpec(66, "Document Q&A Chunker", "Ranks matching paragraphs inside pasted notes/docs.", OmniCategory.MEMORY_REASONING, OmniImplementationKind.LOCAL_ENGINE, "search document", "rag_search"),
        OmniFeatureSpec(67, "Personal Knowledge Graph", "Links people, projects, places & custom relations.", OmniCategory.MEMORY_REASONING, OmniImplementationKind.LOCAL_ENGINE, "open knowledge graph", "knowledge_graph"),
        OmniFeatureSpec(68, "Contradiction Detector", "Flags conflicting times, budgets or statements.", OmniCategory.MEMORY_REASONING, OmniImplementationKind.LOCAL_ENGINE, "check contradictions", "contradiction"),
        OmniFeatureSpec(69, "Source Credibility Scorer", "Rates domain authority, HTTPS, citation cues.", OmniCategory.MEMORY_REASONING, OmniImplementationKind.LOCAL_ENGINE, "score source credibility", "phishing"),
        OmniFeatureSpec(70, "Multi-Source Research Dossier", "Opens Deep Research synthesizer in Hyper-Lab.", OmniCategory.MEMORY_REASONING, OmniImplementationKind.LIVE_HTTP, "open deep research", "hyperlab_research"),
        OmniFeatureSpec(71, "SM-2 Spaced Flashcards", "Real SuperMemo-2 interval review scheduler.", OmniCategory.MEMORY_REASONING, OmniImplementationKind.LOCAL_ENGINE, "review flashcards", "flashcards"),
        OmniFeatureSpec(72, "Self-Quiz Generator", "Turns study notes into active-recall prompt cards.", OmniCategory.MEMORY_REASONING, OmniImplementationKind.LOCAL_ENGINE, "create flashcard", "flashcards"),
        OmniFeatureSpec(73, "Custom Prompt Personas", "Switch between 6 tuned domain expert personas.", OmniCategory.MEMORY_REASONING, OmniImplementationKind.LOCAL_ENGINE, "switch persona", "personas"),
        OmniFeatureSpec(74, "Confidence & Assumption Audit", "Extracts hedge cues and key assumptions in claims.", OmniCategory.MEMORY_REASONING, OmniImplementationKind.LOCAL_ENGINE, "audit assumptions", "contradiction"),

        // 75–84: Productivity, Calendar & Planning
        OmniFeatureSpec(75, "Calendar Free-Slot Finder", "Finds conflict-free meeting windows in your day.", OmniCategory.PRODUCTIVITY, OmniImplementationKind.LOCAL_ENGINE, "find free slots", "calendar_slots"),
        OmniFeatureSpec(76, "Time-Block Auto-Rescheduler", "Shifts overflowing tasks into next open blocks.", OmniCategory.PRODUCTIVITY, OmniImplementationKind.LOCAL_ENGINE, "reschedule blocks", "calendar_slots"),
        OmniFeatureSpec(77, "Shared Task Lists", "Household & team checklists with assignee tags.", OmniCategory.PRODUCTIVITY, OmniImplementationKind.LOCAL_ENGINE, "show shared tasks", "tasks"),
        OmniFeatureSpec(78, "Travel Itinerary Builder", "Day-by-day trip checklist & booking tracker.", OmniCategory.PRODUCTIVITY, OmniImplementationKind.LOCAL_ENGINE, "build travel packing list", "travel_packing"),
        OmniFeatureSpec(79, "Climate Packing Generator", "Builds packing list by trip days, climate & work.", OmniCategory.PRODUCTIVITY, OmniImplementationKind.LOCAL_ENGINE, "generate packing list", "travel_packing"),
        OmniFeatureSpec(80, "Grocery Aisle Categorizer", "Groups ingredients into Produce, Dairy, Pantry, etc.", OmniCategory.PRODUCTIVITY, OmniImplementationKind.LOCAL_ENGINE, "sort grocery list", "grocery"),
        OmniFeatureSpec(81, "Multi-Timer Kitchen Coord", "Tracks staggered prep & finish times together.", OmniCategory.PRODUCTIVITY, OmniImplementationKind.LOCAL_ENGINE, "plan kitchen timers", "kitchen_timers"),
        OmniFeatureSpec(82, "Contract Risk Highlighter", "Scans text for indemnity, renewal & IP traps.", OmniCategory.PRODUCTIVITY, OmniImplementationKind.LOCAL_ENGINE, "scan contract risks", "contract_risk"),
        OmniFeatureSpec(83, "Teleprompter Script Splitter", "Splits long scripts into timed speaking cues.", OmniCategory.PRODUCTIVITY, OmniImplementationKind.LOCAL_ENGINE, "prepare teleprompter", "teleprompter"),
        OmniFeatureSpec(84, "CSV Expense Report Export", "Exports ledger rows as clean RFC-4180 CSV text.", OmniCategory.PRODUCTIVITY, OmniImplementationKind.LOCAL_ENGINE, "export expense csv", "finance_ledger"),

        // 85–93: Smart Home, Wearables & Hardware
        OmniFeatureSpec(85, "Home Assistant REST Bridge", "Calls real /api/services endpoints on your LAN.", OmniCategory.HARDWARE_HOME, OmniImplementationKind.LIVE_HTTP, "trigger home assistant", "home_assistant", "Requires your HA URL & token"),
        OmniFeatureSpec(86, "Smart Scene Presets", "Triggers Home/Away/Movie scenes via HA or Webhook.", OmniCategory.HARDWARE_HOME, OmniImplementationKind.COMPANION_BRIDGE, "run smart scene", "home_assistant", "Requires Home Assistant / Matter hub"),
        OmniFeatureSpec(87, "Energy & Solar Threshold Tip", "Flags peak-load usage advice from wattage input.", OmniCategory.HARDWARE_HOME, OmniImplementationKind.LOCAL_ENGINE, "check energy load", "home_assistant"),
        OmniFeatureSpec(88, "Android Auto Companion Status", "Shows status & launches driving hands-free mode.", OmniCategory.HARDWARE_HOME, OmniImplementationKind.COMPANION_BRIDGE, "open driving companion", "hardware_bridge", "Requires Android Auto head unit"),
        OmniFeatureSpec(89, "OBD-II Fault Code Decoder", "Decodes P0/P1/U0 diagnostic trouble codes locally.", OmniCategory.HARDWARE_HOME, OmniImplementationKind.LOCAL_ENGINE, "decode obd code", "obd_decoder"),
        OmniFeatureSpec(90, "Wear OS Companion Status", "Prepares wrist shortcut intent & status report.", OmniCategory.HARDWARE_HOME, OmniImplementationKind.COMPANION_BRIDGE, "check wear os status", "hardware_bridge", "Requires paired Wear OS watch APK"),
        OmniFeatureSpec(91, "NFC Payload Builder", "Builds NDEF URI/text/Wi-Fi tag trigger payloads.", OmniCategory.HARDWARE_HOME, OmniImplementationKind.ANDROID_SDK, "build nfc payload", "nfc_beam"),
        OmniFeatureSpec(92, "LAN / Share Clipboard Beam", "Dispatches clipboard/text over Android Share Sheet.", OmniCategory.HARDWARE_HOME, OmniImplementationKind.ANDROID_SDK, "beam clipboard", "nfc_beam"),
        OmniFeatureSpec(93, "TV / Cast Media Launcher", "Opens Android Cast/Display settings & media intent.", OmniCategory.HARDWARE_HOME, OmniImplementationKind.ANDROID_SDK, "open cast settings", "hardware_bridge"),

        // 94–99: Health, Fitness & Wellbeing
        OmniFeatureSpec(94, "Workout Overload Tracker", "Logs sets, reps, weight & computes est. 1RM.", OmniCategory.HEALTH_WELLBEING, OmniImplementationKind.LOCAL_ENGINE, "log workout", "health_tracker"),
        OmniFeatureSpec(95, "Adaptive Rest Timer Plan", "Recommends rest seconds by lift intensity/reps.", OmniCategory.HEALTH_WELLBEING, OmniImplementationKind.LOCAL_ENGINE, "rest timer guide", "health_tracker"),
        OmniFeatureSpec(96, "Hydration Goal Tracker", "Computes daily mL target by weight & activity.", OmniCategory.HEALTH_WELLBEING, OmniImplementationKind.LOCAL_ENGINE, "log water", "health_tracker"),
        OmniFeatureSpec(97, "Sleep-Cycle Wake Calculator", "Calculates optimal 90-min wake windows & alarms.", OmniCategory.HEALTH_WELLBEING, OmniImplementationKind.LOCAL_ENGINE, "calculate sleep alarm", "sleep_cycle"),
        OmniFeatureSpec(98, "Medication Adherence Log", "Tracks daily doses, times, and taken check-offs.", OmniCategory.HEALTH_WELLBEING, OmniImplementationKind.LOCAL_ENGINE, "check medications", "health_tracker"),
        OmniFeatureSpec(99, "Box & 4-7-8 Breathing Coach", "Timed breathing cadence tracker with daily streaks.", OmniCategory.HEALTH_WELLBEING, OmniImplementationKind.LOCAL_ENGINE, "start breathing coach", "health_tracker"),

        // 100–108: Security, Privacy & Reliability
        OmniFeatureSpec(100, "OAuth 2.0 PKCE Generator", "CSPRNG verifier + SHA-256 S256 auth URL builder.", OmniCategory.SECURITY_PRIVACY, OmniImplementationKind.LOCAL_ENGINE, "generate oauth pkce", "pkce_tool"),
        OmniFeatureSpec(101, "AES-256-GCM Encrypted Backup", "Exports/restores PBKDF2-encrypted .zyrax vaults.", OmniCategory.SECURITY_PRIVACY, OmniImplementationKind.LOCAL_ENGINE, "export encrypted backup", "encrypted_vault"),
        OmniFeatureSpec(102, "Phishing URL & SMS Scanner", "Flags typosquats, IP hosts, punycode & lure cues.", OmniCategory.SECURITY_PRIVACY, OmniImplementationKind.LOCAL_ENGINE, "scan phishing link", "phishing"),
        OmniFeatureSpec(103, "Privacy Access Audit Log", "Records every Omni-Core & sensitive action check.", OmniCategory.SECURITY_PRIVACY, OmniImplementationKind.LOCAL_ENGINE, "show audit log", "audit_log"),
        OmniFeatureSpec(104, "Panic Lockdown Mode", "Blocks automation, webhooks & risky app actions.", OmniCategory.SECURITY_PRIVACY, OmniImplementationKind.LOCAL_ENGINE, "panic lockdown", "security_controls"),
        OmniFeatureSpec(105, "Dry-Run Preview Mode", "Previews planned external actions before executing.", OmniCategory.SECURITY_PRIVACY, OmniImplementationKind.LOCAL_ENGINE, "dry run mode on", "security_controls"),
        OmniFeatureSpec(106, "Crash-Recovery Checkpoints", "Saves multi-step workflow progress for resume.", OmniCategory.SECURITY_PRIVACY, OmniImplementationKind.LOCAL_ENGINE, "show checkpoints", "checkpoints"),
        OmniFeatureSpec(107, "Offline Plugin Webhook Queue", "Queues outbound webhooks when offline for retry.", OmniCategory.SECURITY_PRIVACY, OmniImplementationKind.LOCAL_ENGINE, "show webhook queue", "checkpoints"),
        OmniFeatureSpec(108, "Per-App Permission Firewall", "Sets Read-Only or Blocked packages for automation.", OmniCategory.SECURITY_PRIVACY, OmniImplementationKind.LOCAL_ENGINE, "open app firewall", "app_firewall")
    )

    fun byId(id: Int): OmniFeatureSpec? = ALL.firstOrNull { it.id == id }
    fun byCategory(category: OmniCategory): List<OmniFeatureSpec> = ALL.filter { it.category == category }
    fun search(query: String, category: OmniCategory? = null): List<OmniFeatureSpec> {
        val q = query.trim().lowercase()
        return ALL.filter { spec ->
            (category == null || spec.category == category) &&
                (q.isBlank() ||
                    spec.title.lowercase().contains(q) ||
                    spec.summary.lowercase().contains(q) ||
                    spec.voiceCommand.lowercase().contains(q) ||
                    "#${spec.id}" == q ||
                    spec.id.toString() == q)
        }
    }
}

class OmniCoreRepository(private val storageFile: File) {
    constructor(context: Context) : this(File(context.filesDir, "omni_core_store.json"))

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()
    private val adapter = moshi.adapter(OmniCoreState::class.java)

    private val _state = MutableStateFlow(loadFromDisk())
    val state: StateFlow<OmniCoreState> = _state.asStateFlow()

    val current: OmniCoreState get() = _state.value

    @Synchronized
    private fun loadFromDisk(): OmniCoreState {
        return runCatching {
            if (!storageFile.exists()) return OmniCoreState()
            val raw = storageFile.readText(Charsets.UTF_8)
            adapter.fromJson(raw) ?: OmniCoreState()
        }.getOrElse { OmniCoreState() }
    }

    @Synchronized
    private fun persist(next: OmniCoreState) {
        runCatching {
            storageFile.parentFile?.mkdirs()
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(adapter.toJson(next), Charsets.UTF_8)
            if (!tmp.renameTo(storageFile)) {
                storageFile.writeText(adapter.toJson(next), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun update(transform: (OmniCoreState) -> OmniCoreState): OmniCoreState {
        var updated = OmniCoreState()
        _state.update { current ->
            val next = transform(current).copy(lastUpdatedMs = System.currentTimeMillis())
            updated = next
            next
        }
        persist(updated)
        return updated
    }

    fun setFeatureEnabled(featureId: Int, enabled: Boolean) {
        update { s ->
            val nextDisabled = if (enabled) s.disabledFeatureIds - featureId else s.disabledFeatureIds + featureId
            s.copy(disabledFeatureIds = nextDisabled)
        }
        logAudit(featureId, "CATALOG", if (enabled) "Enable" else "Disable", "Feature #$featureId set to $enabled")
    }

    fun isFeatureEnabled(featureId: Int): Boolean = featureId !in current.disabledFeatureIds

    fun canAutomatePackage(packageName: String, requiresWrite: Boolean): Boolean {
        val pkg = packageName.trim().lowercase()
        val s = current
        if (s.panicLockdown) return false
        if (pkg.isBlank()) return true
        if (s.blockedPackages.any { it.equals(pkg, ignoreCase = true) }) return false
        if (requiresWrite && s.readOnlyPackages.any { it.equals(pkg, ignoreCase = true) }) return false
        return true
    }

    fun logAudit(featureId: Int, category: String, action: String, detail: String, allowed: Boolean = true) {
        update { s ->
            val entry = OmniAuditEntry(
                featureId = featureId,
                category = category,
                action = action,
                detail = detail.take(220),
                allowed = allowed
            )
            s.copy(auditLog = (listOf(entry) + s.auditLog).take(250))
        }
    }

    fun exportJson(): String = adapter.toJson(current)

    fun importJson(rawJson: String): Boolean {
        val decoded = runCatching { adapter.fromJson(rawJson) }.getOrNull() ?: return false
        _state.value = decoded.copy(lastUpdatedMs = System.currentTimeMillis())
        persist(_state.value)
        logAudit(101, "SECURITY", "Vault Restore", "Restored Omni-Core backup successfully")
        return true
    }

    fun togglePanicLockdown(enabled: Boolean) {
        update { it.copy(panicLockdown = enabled) }
        logAudit(104, "SECURITY", "Panic Lockdown", if (enabled) "ENGAGED — automation & outbound hooks halted" else "RELEASED", allowed = !enabled)
    }

    fun toggleDryRunMode(enabled: Boolean) {
        update { it.copy(dryRunMode = enabled) }
        logAudit(105, "SECURITY", "Dry-Run Mode", if (enabled) "Enabled" else "Disabled")
    }

    fun addTrade(entry: OmniTradeJournalEntry) {
        update { it.copy(tradeJournal = (listOf(entry) + it.tradeJournal).take(500)) }
        logAudit(51, "TRADING", "Log Trade", "${entry.direction} ${entry.symbol} net=${"%.2f".format(entry.netPnl)}")
    }

    fun deleteTrade(id: String) {
        update { it.copy(tradeJournal = it.tradeJournal.filterNot { t -> t.id == id }) }
    }

    fun addExpense(entry: OmniExpenseEntry) {
        update { it.copy(expenses = (listOf(entry) + it.expenses).take(500)) }
        logAudit(61, "FINANCE", "Log Expense", "${entry.merchant} ${entry.currency} ${"%.2f".format(entry.amount)}")
    }

    fun addAutomationRule(rule: OmniAutomationRule) {
        update { it.copy(automationRules = listOf(rule) + it.automationRules) }
        logAudit(23, "AUTOMATION", "Create Rule", "${rule.name}: ${rule.triggerType}=${rule.triggerValue}")
    }

    fun toggleAutomationRule(id: String, enabled: Boolean) {
        update { s -> s.copy(automationRules = s.automationRules.map { if (it.id == id) it.copy(enabled = enabled) else it }) }
    }

    fun deleteAutomationRule(id: String) {
        update { s -> s.copy(automationRules = s.automationRules.filterNot { it.id == id }) }
    }

    fun addFlashcard(card: OmniFlashcard) {
        update { it.copy(flashcards = listOf(card) + it.flashcards) }
        logAudit(71, "MEMORY", "Add Flashcard", "Deck: ${card.deck}")
    }

    fun updateFlashcard(card: OmniFlashcard) {
        update { s -> s.copy(flashcards = s.flashcards.map { if (it.id == card.id) card else it }) }
    }

    fun addKnowledgeEdge(edge: OmniKnowledgeEdge) {
        update { it.copy(knowledgeEdges = (listOf(edge) + it.knowledgeEdges).take(500)) }
        logAudit(67, "MEMORY", "Link Node", "${edge.fromNode} -[${edge.relation}]-> ${edge.toNode}")
    }

    fun addTask(task: OmniTaskEntry) {
        update { it.copy(tasks = listOf(task) + it.tasks) }
    }

    fun toggleTaskDone(id: String) {
        update { s -> s.copy(tasks = s.tasks.map { if (it.id == id) it.copy(done = !it.done) else it }) }
    }

    fun deleteTask(id: String) {
        update { s -> s.copy(tasks = s.tasks.filterNot { it.id == id }) }
    }

    fun addWorkout(entry: OmniWorkoutLog) {
        update { it.copy(workouts = (listOf(entry) + it.workouts).take(300)) }
        logAudit(94, "HEALTH", "Log Set", "${entry.exercise} ${entry.sets}x${entry.reps} @ ${entry.weightKg}kg")
    }

    fun addMedication(entry: OmniMedicationEntry) {
        update { it.copy(medications = listOf(entry) + it.medications) }
    }

    fun markMedicationTaken(id: String, taken: Boolean) {
        update { s ->
            s.copy(medications = s.medications.map {
                if (it.id == id) it.copy(takenToday = taken, lastTakenMs = if (taken) System.currentTimeMillis() else it.lastTakenMs) else it
            })
        }
    }

    fun logWater(amountMl: Int) {
        update { it.copy(hydrationMlToday = (it.hydrationMlToday + amountMl).coerceAtLeast(0)) }
    }

    fun addVoiceMemo(title: String, transcript: String, tags: List<String> = emptyList()) {
        update {
            it.copy(voiceMemos = (listOf(OmniVoiceMemo(title = title.trim(), transcript = transcript.trim(), tags = tags)) + it.voiceMemos).take(200))
        }
        logAudit(8, "VOICE", "Save Memo", title)
    }

    fun saveCheckpoint(workflowName: String, completed: List<String>, remaining: List<String>) {
        update { s ->
            val cp = OmniCheckpoint(workflowName = workflowName, completedSteps = completed, remainingSteps = remaining)
            s.copy(checkpoints = (listOf(cp) + s.checkpoints.filterNot { it.workflowName == workflowName }).take(30))
        }
    }

    fun queueWebhook(url: String, bodyJson: String, method: String = "POST") {
        update { s ->
            val item = OmniQueuedWebhook(url = url, method = method, bodyJson = bodyJson)
            s.copy(webhookQueue = (listOf(item) + s.webhookQueue).take(100))
        }
        logAudit(107, "SECURITY", "Queue Webhook", "$method $url")
    }
}
