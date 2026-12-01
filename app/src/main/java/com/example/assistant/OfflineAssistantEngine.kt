package com.example.assistant

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.data.local.DeviceAppKnowledgeEntity
import com.example.data.local.LearnedWorkflowEntity
import com.example.data.local.MemoryFactEntity
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Genuine on-device offline intelligence engine used when internet connectivity is absent or
 * NVIDIA NIM cloud cannot be reached. Answers strictly from real device data, local Room
 * memory & learned workflows, active screen summaries, and deterministic math/utilities.
 */
object OfflineAssistantEngine {

    fun isNetworkConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun canHandleLocally(
        prompt: String,
        memories: List<MemoryFactEntity>,
        screenSummary: String?
    ): Boolean {
        val lower = prompt.trim().lowercase(Locale.US)
        if (lower.isBlank()) return false
        if (isGreetingOrIdentity(lower) || isFastSocialBanter(prompt)) return true
        if (tryEvaluateMath(lower) != null) return true
        if (isMemoryQuery(lower)) return true
        if (isLearnedAppsQuery(lower)) return true
        if (isScreenQuery(lower) && !screenSummary.isNullOrBlank()) return true
        if (findMemoryKeywordHit(lower, memories) != null) return true
        if (isTimeOrDateQuery(lower) || isDeviceStatusQuery(lower)) return true
        return false
    }

    fun answerOffline(
        context: Context,
        prompt: String,
        memories: List<MemoryFactEntity>,
        learnedApps: List<DeviceAppKnowledgeEntity>,
        learnedWorkflows: List<LearnedWorkflowEntity>,
        screenSummary: String?
    ): Pair<String, String> {
        val trimmed = prompt.trim()
        val lower = trimmed.lowercase(Locale.US)

        // 1. Conversational greetings / identity / readiness
        if (isGreetingOrIdentity(lower) || isFastSocialBanter(trimmed)) {
            val cleanLower = lower.replace(Regex("[!?.,:;]+"), " ").replace(Regex("\\s+"), " ").trim()
            return when {
                cleanLower.contains("how are you") ||
                    cleanLower.contains("how's it going") ||
                    cleanLower.contains("hows it going") ||
                    cleanLower.contains("how is it going") ||
                    cleanLower.contains("how you doing") ||
                    cleanLower.contains("how are things") ->
                    "Doing great and running smoothly, Sir — what would you like to do?" to "Local Assistant"
                cleanLower.contains("what's up") || cleanLower.contains("whats up") ->
                    "Right here and ready, Sir. What are we working on?" to "Local Assistant"
                cleanLower.contains("are you there") ||
                    cleanLower.contains("are you listening") ||
                    cleanLower.contains("you there") ||
                    cleanLower.contains("you awake") ->
                    "Right here and listening, Sir. Go ahead." to "Local Assistant"
                cleanLower.contains("who are you") ||
                    cleanLower.contains("what is your name") ||
                    cleanLower.contains("what's your name") ||
                    cleanLower.contains("whats your name") ->
                    "I'm ZYRAX, your personal AI and phone co-pilot, Sir. You can also call me Zy, Rax, Zee, or Zax anytime." to "Local Assistant"
                cleanLower.contains("thank") ->
                    "Anytime, Sir." to "Local Assistant"
                cleanLower.contains("what can you do") || cleanLower.contains("how can you help") ->
                    "I can open and navigate your apps, take screenshots, tap or scroll anywhere on screen, toggle Quick Settings, read notifications, manage schedules, recall memories, and search online via NVIDIA NIM, Sir." to "Local Assistant"
                else -> {
                    val cal = java.util.Calendar.getInstance()
                    val telemetry = runCatching { JarvisSystemAssistant.buildSystemTelemetryReport(context) }.getOrDefault("")
                    val report = buildTimeAwareGreetingReport(
                        hourOfDay = cal.get(java.util.Calendar.HOUR_OF_DAY),
                        telemetrySummary = telemetry,
                        unreadCount = NotificationVaultBridge.notifications.value.size,
                        missedCallsCount = NotificationVaultBridge.notifications.value.count { it.isMissedCall },
                        automationsCount = 0,
                        nextAutomationTitle = null,
                        learnedAppsCount = learnedApps.size,
                        habitsCount = learnedWorkflows.size,
                        topAppName = learnedApps.maxByOrNull { it.usageCount }?.appName,
                        batteryPercent = -1,
                        isOnline = isNetworkConnected(context)
                    )
                    report to "Daily Greeting & Brief"
                }
            }
        }

        // 2. Deterministic arithmetic evaluator
        tryEvaluateMath(lower)?.let { result ->
            return "$result, Sir." to "Offline Calculator"
        }

        // 3. Explicit memory recall ("what do you remember", "what did I tell you about ...")
        if (isMemoryQuery(lower)) {
            if (memories.isEmpty()) {
                return "You don't have any saved memories stored locally yet, Sir." to "Offline Memory"
            }
            val queryTokens = lower.split(Regex("\\s+"))
                .filter { it.length >= 3 && it !in stopWords }
            val matching = if (queryTokens.isEmpty()) {
                memories.take(4)
            } else {
                memories.filter { fact ->
                    val s = fact.summary.lowercase(Locale.US)
                    queryTokens.any { s.contains(it) }
                }.ifEmpty { memories.take(4) }
            }
            val summary = matching.take(4).joinToString(" • ") { it.summary }
            return "Here is what I remember locally, Sir: $summary." to "Offline Memory"
        }

        // 4. Learned apps & workflows recall
        if (isLearnedAppsQuery(lower)) {
            val topApps = learnedApps.sortedByDescending { it.usageCount }.take(5).joinToString(", ") { it.appName }
            val cats = learnedApps.groupingBy { it.category }.eachCount()
                .entries.sortedByDescending { it.value }
                .take(5)
                .joinToString(", ") { "${it.key} (${it.value})" }
            val wfCount = learnedWorkflows.size
            val msg = buildString {
                append("Right now I have ${learnedApps.size} apps and $wfCount workflows mapped on your device, Sir")
                if (cats.isNotBlank()) append(" ($cats)")
                append(".")
                if (topApps.isNotBlank()) append(" Your top apps are $topApps.")
            }
            return msg to "Offline Device Map"
        }

        // 5. Screen summary inspection offline
        if (isScreenQuery(lower) && !screenSummary.isNullOrBlank()) {
            return screenSummary to "Offline Screen Read"
        }

        // 6. Fallback local memory keyword match before reporting offline cloud boundary
        findMemoryKeywordHit(lower, memories)?.let { hit ->
            return "From what you told me earlier, Sir: ${hit.summary}." to "Offline Memory"
        }

        // 7. Time / Device status quick check
        if (isTimeOrDateQuery(lower)) {
            val formatted = SimpleDateFormat("EEEE, MMMM d, yyyy 'at' h:mm a", Locale.getDefault()).format(Date())
            return "It's $formatted, Sir." to "Offline Clock"
        }
        if (isDeviceStatusQuery(lower)) {
            return JarvisSystemAssistant.buildSystemTelemetryReport(context) to "Offline Telemetry"
        }

        return "We're offline right now, Sir, so I can't reach cloud AI for \"$trimmed\" yet — though all your device controls, gestures, saved memories, and quick calculations still work right here." to "Offline Mode"
    }

    fun timeOfDayGreeting(hourOfDay: Int): String = when (hourOfDay) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..20 -> "Good evening"
        else -> "Good night"
    }

    fun buildTimeAwareGreetingReport(
        hourOfDay: Int,
        telemetrySummary: String = "",
        unreadCount: Int = 0,
        missedCallsCount: Int = 0,
        automationsCount: Int = 0,
        nextAutomationTitle: String? = null,
        learnedAppsCount: Int = 0,
        habitsCount: Int = 0,
        topAppName: String? = null,
        batteryPercent: Int = -1,
        isOnline: Boolean = true
    ): String {
        val greeting = timeOfDayGreeting(hourOfDay)
        val isMorning = hourOfDay in 5..11
        val sb = StringBuilder()
        sb.append("$greeting, Sir. ")

        if (isMorning) {
            sb.append("Here's your morning report: ")
        }

        if (telemetrySummary.isNotBlank()) {
            sb.append(telemetrySummary.removePrefix("System telemetry, Sir:").trim())
            if (!sb.endsWith(".")) sb.append(".")
            sb.append(" ")
        } else {
            val netTxt = if (isOnline) "online" else "offline"
            val batTxt = if (batteryPercent in 0..100) "Your battery is at $batteryPercent% and you're " else "You're "
            sb.append("$batTxt$netTxt. ")
        }

        if (unreadCount > 0 || missedCallsCount > 0) {
            sb.append("You have $unreadCount unread alert${if (unreadCount == 1) "" else "s"}")
            if (missedCallsCount > 0) {
                sb.append(" including $missedCallsCount missed call${if (missedCallsCount == 1) "" else "s"}")
            }
            sb.append(". ")
        } else if (isMorning) {
            sb.append("Your notification tray is clear right now. ")
        }

        if (automationsCount > 0) {
            sb.append("$automationsCount scheduled automation${if (automationsCount == 1) "" else "s"} active")
            if (!nextAutomationTitle.isNullOrBlank()) {
                sb.append(" (next: $nextAutomationTitle)")
            }
            sb.append(". ")
        }

        if (learnedAppsCount > 0) {
            sb.append("I have $learnedAppsCount device apps and $habitsCount learned habits ready. ")
        }

        // Proactive contextual ideas (extra focus in the mornings)
        val ideas = mutableListOf<String>()
        if (unreadCount > 0) {
            ideas.add("say \"Check my notifications\" to triage unread alerts")
        }
        if (batteryPercent in 1..25) {
            ideas.add("say \"Turn on battery saver\" to extend battery")
        }
        when (hourOfDay) {
            in 5..11 -> {
                if (isOnline && ideas.size < 2) ideas.add("say \"Latest news\" or \"Daily briefing\" for headlines")
                if (!topAppName.isNullOrBlank() && ideas.size < 2) ideas.add("say \"Open $topAppName\" to jump into your top app")
                if (automationsCount == 0 && ideas.size < 2) ideas.add("schedule a daily routine like \"Every morning at 8:00 AM give me my daily briefing\"")
            }
            in 12..16 -> {
                if (!topAppName.isNullOrBlank() && ideas.size < 2) ideas.add("launch $topAppName")
                if (ideas.size < 2) ideas.add("manage Quick Settings or control any open app")
            }
            in 17..20 -> {
                if (ideas.size < 2) ideas.add("review missed calls and messages or queue tomorrow's alarms")
            }
            else -> {
                if (ideas.size < 2) ideas.add("say \"Enable dark mode\" or \"Make the device sleep\" when you turn in")
            }
        }

        if (ideas.isNotEmpty()) {
            sb.append("Idea${if (ideas.size > 1) "s" else ""}: you can ${ideas.take(2).joinToString(", or ")}. ")
        }
        sb.append("How would you like to begin, Sir?")
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    fun isConversationalGreeting(rawPrompt: String): Boolean {
        val clean = rawPrompt.lowercase(Locale.US)
            .replace(Regex("[!?.,:;]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (clean in setOf(
                "hi", "hello", "hey", "yo", "sup",
                "good morning", "morning", "good afternoon", "afternoon",
                "good evening", "evening", "good night",
                "morning report", "morning ideas", "give me morning ideas", "ideas for today"
            )
        ) return true
        val stripped = clean.replace(
            Regex("\\b(zyrax|zyrex|zirax|zayrax|zyrox|cyrax|xirax|zairax|zy|zee|rax|zax|zyx|raxxy|boss|chief|buddy|copilot)\\b"),
            ""
        ).replace(Regex("\\s+"), " ").trim()
        return stripped in setOf(
            "hi", "hello", "hey", "yo", "sup",
            "good morning", "morning", "good afternoon", "good evening", "good night",
            "morning report", "morning ideas"
        )
    }

    fun isFastSocialBanter(rawPrompt: String): Boolean {
        val clean = rawPrompt.lowercase(Locale.US)
            .replace(Regex("[!?.,:;]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (clean.isBlank()) return false
        val stripped = clean.replace(
            Regex("\\b(zyrax|zyrex|zirax|zayrax|zyrox|cyrax|xirax|zairax|zy|zee|rax|zax|zyx|raxxy|boss|chief|buddy|copilot|please|hey|yo)\\b"),
            ""
        ).replace(Regex("\\s+"), " ").trim()
        return stripped in setOf(
            "how are you",
            "how are you doing",
            "how you doing",
            "how's it going",
            "hows it going",
            "how is it going",
            "how are things",
            "what's up",
            "whats up",
            "thank you",
            "thanks",
            "thank you so much",
            "thanks a lot",
            "who are you",
            "what are you",
            "what is your name",
            "what's your name",
            "whats your name",
            "are you there",
            "are you listening",
            "you there",
            "you awake"
        )
    }

    private fun isGreetingOrIdentity(lower: String): Boolean {
        val clean = lower.replace(Regex("[!?.,:;]+"), " ").replace(Regex("\\s+"), " ").trim()
        if (clean in exactGreetings) return true
        val words = clean.split(" ").filter { it.isNotBlank() }
        if (words.size <= 4 && Regex("^(hi|hello|hey|yo|good morning|morning|good afternoon|good evening|good night)\\b").containsMatchIn(clean)) {
            return true
        }
        return false
    }

    private fun isMemoryQuery(lower: String): Boolean =
        lower.contains("remember") || lower.contains("memory") || lower.contains("memories") ||
            lower.contains("what did i") || lower.contains("saved about")

    private fun isLearnedAppsQuery(lower: String): Boolean =
        lower.contains("learned") || lower.contains("which apps") || lower.contains("what apps") || lower.contains("workflows")

    private fun isScreenQuery(lower: String): Boolean =
        lower.contains("screen") || lower.contains("page") || lower.contains("visible") || lower.contains("what is here")

    private fun isTimeOrDateQuery(lower: String): Boolean =
        lower.contains("time") || lower.contains("date")

    private fun isDeviceStatusQuery(lower: String): Boolean =
        lower.contains("battery") || lower.contains("status") || lower.contains("network") ||
            lower.contains("offline") || lower.contains("online")

    private fun findMemoryKeywordHit(lower: String, memories: List<MemoryFactEntity>): MemoryFactEntity? {
        val promptKeywords = lower.split(Regex("\\s+")).filter { it.length >= 4 && it !in stopWords }
        if (promptKeywords.isEmpty()) return null
        return memories.firstOrNull { fact ->
            val s = fact.summary.lowercase(Locale.US)
            promptKeywords.any { s.contains(it) }
        }
    }

    private val exactGreetings = setOf(
        "hi", "hello", "hey", "yo", "sup",
        "good morning", "morning", "good afternoon", "good evening", "good night",
        "morning report", "morning ideas", "give me morning ideas",
        "how are you", "who are you", "what's up", "whats up",
        "how is it going", "hows it going", "are you there", "are you listening",
        "what can you do", "how can you help", "thank you", "thanks", "test"
    )

    internal fun tryEvaluateMath(lower: String): String? {
        val cleaned = lower
            .replace("what is", "")
            .replace("calculate", "")
            .replace("compute", "")
            .replace("plus", "+")
            .replace("minus", "-")
            .replace("times", "*")
            .replace("multiplied by", "*")
            .replace("divided by", "/")
            .replace("x", "*")
            .trim()

        // Percentage form: "15% of 240"
        val pctMatch = Regex("""(-?\d+(?:\.\d+)?)\s*%\s*of\s*(-?\d+(?:\.\d+)?)""").find(cleaned)
        if (pctMatch != null) {
            val pct = pctMatch.groupValues[1].toDoubleOrNull() ?: return null
            val base = pctMatch.groupValues[2].toDoubleOrNull() ?: return null
            return "${pctMatch.groupValues[1]}% of ${pctMatch.groupValues[2]} is ${formatNumber((pct / 100.0) * base)}"
        }

        val binaryMatch = Regex("""(-?\d+(?:\.\d+)?)\s*([+\-*/])\s*(-?\d+(?:\.\d+)?)""").find(cleaned) ?: return null
        val left = binaryMatch.groupValues[1].toDoubleOrNull() ?: return null
        val op = binaryMatch.groupValues[2]
        val right = binaryMatch.groupValues[3].toDoubleOrNull() ?: return null
        val res = when (op) {
            "+" -> left + right
            "-" -> left - right
            "*" -> left * right
            "/" -> if (abs(right) < 1e-12) return "Division by zero is undefined" else left / right
            else -> return null
        }
        return "${formatNumber(left)} $op ${formatNumber(right)} = ${formatNumber(res)}"
    }

    private fun formatNumber(value: Double): String {
        return if (abs(value - value.toLong().toDouble()) < 1e-9) {
            value.toLong().toString()
        } else {
            DecimalFormat("#.####").format(value)
        }
    }

    private val stopWords = setOf(
        "what", "when", "where", "which", "about", "remember", "memory", "memories",
        "zyrax", "please", "could", "would", "should", "tell", "have", "that", "this", "with", "from"
    )
}
