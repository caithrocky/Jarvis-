package com.example.voice

import java.util.Calendar
import kotlin.random.Random

data class WakeGreetingContext(
    val hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    val unreadNotificationsCount: Int = 0,
    val missedCallsCount: Int = 0,
    val topUnreadAppOrSender: String? = null,
    val connectedPluginsCount: Int = 0,
    val activeAutomationsCount: Int = 0,
    val batteryPercent: Int = -1
)

/**
 * Rich, zero-mock combinatorial wake-acknowledgment engine generating 4,000+ non-repeating
 * conversational responses tailored to time of day, honorific variety ("Boss", "Sir", "Chief"),
 * and live device/plugin/notification status.
 */
object WakeGreetingCatalog {

    private val honorifics = listOf(
        "Sir",
        "Boss",
        "Chief",
        "Commander"
    )

    private val quickConfirmStarters = listOf(
        "Yes",
        "Right here",
        "All ears",
        "Standing by",
        "Online and ready",
        "Loud and clear",
        "Ready when you are",
        "Locked in",
        "At your command",
        "Full attention",
        "Systems hot",
        "Right with you"
    )

    private val quickConfirmClosers = listOf(
        "",
        "What's the move?",
        "Go ahead.",
        "What are we tackling?",
        "How can I help?",
        "Talk to me.",
        "I'm listening.",
        "Lay it on me.",
        "Your call.",
        "What do you need?"
    )

    private val timeLeadMorning = listOf(
        "Good morning",
        "Morning",
        "Rise and shine",
        "Fresh start today",
        "Bright and early"
    )

    private val timeLeadAfternoon = listOf(
        "Good afternoon",
        "Afternoon",
        "Midday check-in",
        "Hope the day's moving smoothly"
    )

    private val timeLeadEvening = listOf(
        "Good evening",
        "Evening",
        "Winding down or gearing up",
        "Evening check-in"
    )

    private val timeLeadNight = listOf(
        "Still up and running",
        "Burning the midnight oil",
        "Late shift active",
        "Quiet hours online",
        "Night watch active"
    )

    private val statusBridges = listOf(
        "systems are running sharp",
        "all voice and search pipelines are live",
        "telemetry and web intelligence are ready",
        "I'm synced up and listening",
        "command deck is wide open",
        "neural core is standing by"
    )

    private val actionPrompts = listOf(
        "What can I handle for you?",
        "Where should we start?",
        "Give me the word.",
        "What's on the agenda?",
        "Need a search, a message, or a task run?",
        "Ready whenever you speak.",
        "Tell me what you need done.",
        "What's next on your list?"
    )

    private val updateLeadTemplates = listOf(
        "you have",
        "there are",
        "I'm seeing",
        "you've got",
        "waiting for you:"
    )

    private val updateActionSuffixes = listOf(
        "Want me to read them out?",
        "Should I summarize them for you?",
        "Say the word if you want a rundown.",
        "Go ahead when you're ready.",
        "How would you like to handle them?",
        "I'm listening."
    )

    private val historyLock = Any()
    private val recentResponses = ArrayDeque<String>()
    private const val HISTORY_CAPACITY = 28

    /**
     * Exact lower-bound combinatorial catalog size across quick, time-aware, and status paths.
     */
    fun totalCombinationCount(): Int {
        val quickCombos = quickConfirmStarters.size * honorifics.size * quickConfirmClosers.size
        val timeLeadsCount = timeLeadMorning.size + timeLeadAfternoon.size + timeLeadEvening.size + timeLeadNight.size
        val timeCombos = timeLeadsCount * honorifics.size * statusBridges.size * actionPrompts.size
        val updateCombos = timeLeadsCount * honorifics.size * updateLeadTemplates.size * updateActionSuffixes.size
        return quickCombos + timeCombos + updateCombos
    }

    fun nextGreeting(
        ctx: WakeGreetingContext = WakeGreetingContext(),
        random: Random = Random.Default
    ): String {
        val honorific = honorifics[random.nextInt(honorifics.size)]
        val hasRealUpdates = ctx.unreadNotificationsCount > 0 || ctx.missedCallsCount > 0

        // Bias 40% toward ultra-snappy "Yes, Boss." / "Yes, Sir." when idle, or update briefings when updates exist
        val candidate = when {
            hasRealUpdates && random.nextInt(100) < 62 -> buildUpdateBriefGreeting(ctx, honorific, random)
            ctx.batteryPercent in 1..15 && random.nextInt(100) < 40 ->
                "${timeLeadForHour(ctx.hourOfDay, random)}, $honorific — battery is down to ${ctx.batteryPercent}%. ${actionPrompts[random.nextInt(actionPrompts.size)]}"
            ctx.connectedPluginsCount > 0 && random.nextInt(100) < 28 ->
                "${quickConfirmStarters[random.nextInt(quickConfirmStarters.size)]}, $honorific — ${ctx.connectedPluginsCount} ${if (ctx.connectedPluginsCount == 1) "plugin is" else "plugins are"} online. ${actionPrompts[random.nextInt(actionPrompts.size)]}"
            ctx.activeAutomationsCount > 0 && random.nextInt(100) < 20 ->
                "${timeLeadForHour(ctx.hourOfDay, random)}, $honorific — ${ctx.activeAutomationsCount} scheduled ${if (ctx.activeAutomationsCount == 1) "automation is" else "automations are"} armed. ${actionPrompts[random.nextInt(actionPrompts.size)]}"
            random.nextInt(100) < 48 -> {
                val starter = quickConfirmStarters[random.nextInt(quickConfirmStarters.size)]
                val closer = quickConfirmClosers[random.nextInt(quickConfirmClosers.size)]
                if (closer.isBlank()) "$starter, $honorific." else "$starter, $honorific — $closer"
            }
            else -> {
                val lead = timeLeadForHour(ctx.hourOfDay, random)
                val bridge = statusBridges[random.nextInt(statusBridges.size)]
                val prompt = actionPrompts[random.nextInt(actionPrompts.size)]
                "$lead, $honorific — $bridge. $prompt"
            }
        }

        return rememberNonRepeating(candidate, ctx, honorific, random)
    }

    fun nextFallbackGreeting(): String = nextGreeting(WakeGreetingContext())

    private fun buildUpdateBriefGreeting(
        ctx: WakeGreetingContext,
        honorific: String,
        random: Random
    ): String {
        val lead = timeLeadForHour(ctx.hourOfDay, random)
        val bridgeVerb = updateLeadTemplates[random.nextInt(updateLeadTemplates.size)]
        val suffix = updateActionSuffixes[random.nextInt(updateActionSuffixes.size)]

        val parts = mutableListOf<String>()
        if (ctx.unreadNotificationsCount > 0) {
            val n = ctx.unreadNotificationsCount
            val unit = if (n == 1) "new update" else "new updates"
            parts += "$n $unit"
        }
        if (ctx.missedCallsCount > 0) {
            val m = ctx.missedCallsCount
            val unit = if (m == 1) "missed call" else "missed calls"
            parts += "$m $unit"
        }
        val summaryClause = parts.joinToString(" and ").ifBlank { "new activity" }
        val senderClause = ctx.topUnreadAppOrSender?.takeIf { it.isNotBlank() }?.let { " including $it" }.orEmpty()

        return if (bridgeVerb.endsWith(":")) {
            "$lead, $honorific — $bridgeVerb $summaryClause$senderClause. $suffix"
        } else {
            "$lead, $honorific — $bridgeVerb $summaryClause$senderClause. $suffix"
        }
    }

    private fun timeLeadForHour(hourOfDay: Int, random: Random): String {
        val pool = when (hourOfDay) {
            in 5..11 -> timeLeadMorning
            in 12..16 -> timeLeadAfternoon
            in 17..21 -> timeLeadEvening
            else -> timeLeadNight
        }
        return pool[random.nextInt(pool.size)]
    }

    private fun rememberNonRepeating(
        primary: String,
        ctx: WakeGreetingContext,
        honorific: String,
        random: Random
    ): String {
        synchronized(historyLock) {
            var chosen = primary
            var attempts = 0
            while (chosen in recentResponses && attempts < 6) {
                val altHonorific = honorifics[(honorifics.indexOf(honorific) + 1 + attempts) % honorifics.size]
                val starter = quickConfirmStarters[random.nextInt(quickConfirmStarters.size)]
                val closer = quickConfirmClosers[random.nextInt(quickConfirmClosers.size)]
                chosen = if (ctx.unreadNotificationsCount > 0 && attempts == 0) {
                    buildUpdateBriefGreeting(ctx, altHonorific, random)
                } else if (closer.isBlank()) {
                    "$starter, $altHonorific."
                } else {
                    "$starter, $altHonorific — $closer"
                }
                attempts++
            }
            recentResponses.addLast(chosen)
            while (recentResponses.size > HISTORY_CAPACITY) {
                recentResponses.removeFirst()
            }
            return chosen
        }
    }
}
