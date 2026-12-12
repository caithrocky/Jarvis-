package com.example.assistant

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.data.local.ScheduledAutomationEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class ParsedScheduledTaskSpec(
    val title: String,
    val commandPrompt: String,
    val triggerAtMs: Long,
    val repeatDaily: Boolean
)

/**
 * Real timed-automation scheduler & natural-language time parser.
 * Uses Play-Policy compliant AlarmManager.setAndAllowWhileIdle backed by in-process due checks
 * and BootRecoveryReceiver rescheduling so voice-scheduled tasks execute reliably at their target time.
 */
object ScheduledAutomationEngine {

    const val ACTION_RUN_SCHEDULED_TASK = "com.example.assistant.ACTION_RUN_SCHEDULED_TASK"
    const val EXTRA_TASK_ID = "extra_task_id"

    fun scheduleAlarm(context: Context, task: ScheduledAutomationEntity) {
        if (!task.isEnabled || task.id <= 0L) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = buildPendingIntent(context, task.id) ?: return
        val fireAt = maxOf(task.triggerAtMs, System.currentTimeMillis() + 2_000L)
        runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    if (alarmManager.canScheduleExactAlarms()) {
                        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pi)
                    } else {
                        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pi)
                    }
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pi)
                }
                else -> {
                    alarmManager.setExact(AlarmManager.RTC_WAKEUP, fireAt, pi)
                }
            }
        }.onFailure {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, pi)
                } else {
                    alarmManager.set(AlarmManager.RTC_WAKEUP, fireAt, pi)
                }
            }
        }
    }

    fun cancelAlarm(context: Context, taskId: Long) {
        if (taskId <= 0L) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, ScheduledAutomationReceiver::class.java).apply {
            action = ACTION_RUN_SCHEDULED_TASK
        }
        val pi = PendingIntent.getBroadcast(
            context,
            taskId.toInt(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        )
        if (pi != null) {
            runCatching { alarmManager.cancel(pi) }
            runCatching { pi.cancel() }
        }
    }

    private fun buildPendingIntent(context: Context, taskId: Long): PendingIntent? {
        val intent = Intent(context, ScheduledAutomationReceiver::class.java).apply {
            action = ACTION_RUN_SCHEDULED_TASK
            putExtra(EXTRA_TASK_ID, taskId)
        }
        return PendingIntent.getBroadcast(
            context,
            taskId.toInt(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /**
     * Parses natural-language scheduled commands such as:
     * - "At 7:30 am open WhatsApp and say good morning"
     * - "Every day at 8 am give me my daily briefing"
     * - "In 15 minutes turn off Wi-Fi" / "Text Mom in 10 minutes"
     * - "At midnight turn on dark mode" / "At noon check my notifications"
     * - "Schedule study installed apps at 9:00 pm"
     */
    fun parseScheduleCommand(
        rawPrompt: String,
        nowMs: Long = System.currentTimeMillis()
    ): ParsedScheduledTaskSpec? {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank()) return null
        val lower = trimmed.lowercase(Locale.US)

        // Do not intercept plain Clock app alarm/timer intents unless explicitly paired with schedule/automate/remind
        val isPlainClockAlarmPhrase = Regex(
            """^(?:please\s+)?(?:set|create|make|add|put|change|edit)\s+(?:a\s+|an\s+)?(?:new\s+)?(?:alarm|timer|countdown)\b|^wake\s+me(?:\s+up)?\b|^countdown\b|^alarm\b|^timer\b""",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(lower)
        val hasAutomationKeyword = lower.contains("automate") ||
            lower.contains("automation") ||
            lower.contains("schedule") ||
            lower.contains("remind") ||
            lower.contains("every day") ||
            lower.contains("everyday") ||
            lower.contains("every morning") ||
            lower.contains("every evening") ||
            lower.contains("every night") ||
            lower.contains("daily")
        if (isPlainClockAlarmPhrase && !hasAutomationKeyword) return null

        val repeatDaily = Regex("""\b(every day|everyday|daily|every morning|every evening|every night)\b""")
            .containsMatchIn(lower)

        // Case 1: Any relative delay — "in 10 minutes turn off wifi", "text mom after 5 minutes", "15 mins from now open Spotify"
        val relativeRegex = Regex(
            """(?:(?:\bin|\bafter)\s+(\d{1,3})\s*(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs)\b|\b(\d{1,3})\s*(second|seconds|sec|secs|minute|minutes|min|mins|hour|hours|hr|hrs)\s+from\s+now\b)""",
            RegexOption.IGNORE_CASE
        )
        val relMatch = relativeRegex.find(trimmed)
        if (relMatch != null && !isInsideQuotesOrNonScheduleClause(trimmed, relMatch.range.first, hasAutomationKeyword)) {
            val amountStr = relMatch.groupValues[1].ifBlank { relMatch.groupValues[3] }
            val unitStr = relMatch.groupValues[2].ifBlank { relMatch.groupValues[4] }
            val amount = amountStr.toLongOrNull()?.coerceAtLeast(1L) ?: return null
            val unit = unitStr.lowercase(Locale.US)
            val delayMs = when {
                unit.startsWith("h") -> amount * 3_600_000L
                unit.startsWith("m") -> amount * 60_000L
                else -> amount * 1_000L
            }
            val cleanedTask = cleanupTaskPhrase(trimmed.removeRange(relMatch.range))
            if (cleanedTask.isBlank() || isLikelyHistoricalQuestion(cleanedTask, trimmed)) return null
            val title = buildConciseTitle(cleanedTask)
            return ParsedScheduledTaskSpec(
                title = title,
                commandPrompt = cleanedTask,
                triggerAtMs = nowMs + delayMs,
                repeatDaily = repeatDaily
            )
        }

        // Case 2a: Named verbal times ("at noon", "at midnight")
        val namedTimeRegex = Regex(
            """\b(?:at\s+|by\s+|every\s+(?:morning|evening|night|day)\s+at\s+)(noon|midnight|midday)\b""",
            RegexOption.IGNORE_CASE
        )
        val namedMatch = namedTimeRegex.find(trimmed)
        if (namedMatch != null && !isInsideQuotesOrNonScheduleClause(trimmed, namedMatch.range.first, hasAutomationKeyword)) {
            val word = namedMatch.groupValues[1].lowercase(Locale.US)
            val hour24 = if (word == "midnight") 0 else 12
            val cal = buildNextCalendarTrigger(nowMs, hour24, 0, lower.contains("tomorrow"))
            val strippedTime = trimmed
                .removeRange(namedMatch.range)
                .replace(Regex("""\b(every day|everyday|daily|every morning|every evening|every night|tomorrow|today)\b""", RegexOption.IGNORE_CASE), "")
            val cleanedTask = cleanupTaskPhrase(strippedTime)
            if (cleanedTask.isBlank() || isLikelyHistoricalQuestion(cleanedTask, trimmed)) return null
            return ParsedScheduledTaskSpec(
                title = buildConciseTitle(cleanedTask),
                commandPrompt = cleanedTask,
                triggerAtMs = cal.timeInMillis,
                repeatDaily = repeatDaily
            )
        }

        // Case 2b: "half past 7", "quarter past 8 pm", "quarter to 9 am"
        val phraseTimeRegex = Regex(
            """\b(?:at\s+|for\s+|by\s+)?(half\s+past|quarter\s+past|quarter\s+to)\s+(\d{1,2})\s*(a\.?m\.?|p\.?m\.?)?\b""",
            RegexOption.IGNORE_CASE
        )
        val phraseMatch = phraseTimeRegex.find(trimmed)
        if (phraseMatch != null && !isInsideQuotesOrNonScheduleClause(trimmed, phraseMatch.range.first, hasAutomationKeyword)) {
            val kind = phraseMatch.groupValues[1].lowercase(Locale.US).replace(Regex("\\s+"), " ")
            var h = phraseMatch.groupValues[2].toIntOrNull() ?: return null
            val meridiem = phraseMatch.groupValues[3].replace(".", "").lowercase(Locale.US)
            val minute = when {
                kind == "half past" -> 30
                kind == "quarter past" -> 15
                else -> {
                    h = if (h <= 1) 12 else h - 1
                    45
                }
            }
            if (h in 0..23) {
                val hour24 = resolveHour24(h, meridiem, lower, minute, nowMs)
                val cal = buildNextCalendarTrigger(nowMs, hour24, minute, lower.contains("tomorrow"))
                val strippedTime = trimmed
                    .removeRange(phraseMatch.range)
                    .replace(Regex("""\b(every day|everyday|daily|every morning|every evening|every night|tomorrow|today)\b""", RegexOption.IGNORE_CASE), "")
                val cleanedTask = cleanupTaskPhrase(strippedTime)
                if (cleanedTask.isNotBlank() && !isLikelyHistoricalQuestion(cleanedTask, trimmed)) {
                    return ParsedScheduledTaskSpec(
                        title = buildConciseTitle(cleanedTask),
                        commandPrompt = cleanedTask,
                        triggerAtMs = cal.timeInMillis,
                        repeatDaily = repeatDaily
                    )
                }
            }
        }

        // Case 2c: Clock time — "at 7:30 am", "at 21:00", "at 8 pm", "at 7 tomorrow", "by 10 pm"
        val atTimeRegex = Regex(
            """\b(?:at\s+|for\s+|by\s+|every\s+(?:morning|evening|night|day)\s+at\s+)(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)?\b""",
            RegexOption.IGNORE_CASE
        )
        val timeMatch = atTimeRegex.find(trimmed) ?: return null
        if (isInsideQuotesOrNonScheduleClause(trimmed, timeMatch.range.first, hasAutomationKeyword)) return null
        val rawHour = timeMatch.groupValues[1].toIntOrNull() ?: return null
        val minute = timeMatch.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
        val meridiem = timeMatch.groupValues[3].replace(".", "").lowercase(Locale.US)

        if (rawHour !in 0..23) return null
        val strippedPre = trimmed
            .removeRange(timeMatch.range)
            .replace(Regex("""\b(every day|everyday|daily|every morning|every evening|every night|tomorrow|today)\b""", RegexOption.IGNORE_CASE), "")
        val cleanedTask = cleanupTaskPhrase(strippedPre)
        if (cleanedTask.isBlank()) return null

        // Guard against misreading factual questions ("what happened at 8?", "why was traffic bad at 5?")
        // or plain numeric ratios ("divide 100 by 5") when there's no scheduling/command signal
        if (isLikelyHistoricalQuestion(cleanedTask, trimmed)) return null
        val hasBareByForPrep = timeMatch.value.trim().lowercase(Locale.US).let { it.startsWith("by ") || it.startsWith("for ") }
        if (hasBareByForPrep && meridiem.isEmpty() && timeMatch.groupValues[2].isBlank() && !hasAutomationKeyword) {
            return null
        }

        val hour24 = resolveHour24(rawHour, meridiem, lower, minute, nowMs)
        val cal = buildNextCalendarTrigger(nowMs, hour24, minute, lower.contains("tomorrow"))

        return ParsedScheduledTaskSpec(
            title = buildConciseTitle(cleanedTask),
            commandPrompt = cleanedTask,
            triggerAtMs = cal.timeInMillis,
            repeatDaily = repeatDaily
        )
    }

    private fun resolveHour24(
        rawHour: Int,
        meridiem: String,
        fullLower: String,
        minute: Int,
        nowMs: Long
    ): Int {
        if (meridiem == "pm" && rawHour in 1..11) return rawHour + 12
        if (meridiem == "am" && rawHour == 12) return 0
        if (meridiem == "am" || rawHour > 12 || rawHour == 0) return rawHour.coerceIn(0, 23)
        if (fullLower.contains("tonight") || fullLower.contains("evening") || fullLower.contains("night") || fullLower.contains("afternoon")) {
            return if (rawHour in 1..11) rawHour + 12 else rawHour
        }
        if (fullLower.contains("morning")) {
            return if (rawHour == 12) 0 else rawHour
        }
        // Smart next-occurrence inference when AM/PM omitted (e.g., "at 8 turn off wifi" at 2pm -> 20:00 today)
        if (rawHour in 1..11) {
            val amToday = Calendar.getInstance().apply {
                timeInMillis = nowMs
                set(Calendar.HOUR_OF_DAY, rawHour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val pmToday = Calendar.getInstance().apply {
                timeInMillis = nowMs
                set(Calendar.HOUR_OF_DAY, rawHour + 12)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            if (amToday <= nowMs && pmToday > nowMs) {
                return rawHour + 12
            }
        }
        return rawHour.coerceIn(0, 23)
    }

    private fun buildNextCalendarTrigger(
        nowMs: Long,
        hour24: Int,
        minute: Int,
        forceTomorrow: Boolean
    ): Calendar {
        return Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, hour24)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (forceTomorrow || timeInMillis <= nowMs) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
    }

    private fun isInsideQuotesOrNonScheduleClause(
        full: String,
        matchStart: Int,
        hasAutomationKeyword: Boolean
    ): Boolean {
        val prefix = full.substring(0, matchStart.coerceIn(0, full.length))
        val doubleQuotesBefore = prefix.count { it == '"' }
        if (doubleQuotesBefore % 2 == 1) return true
        if (hasAutomationKeyword) return false
        if (Regex("""\b(?:saying|highlight|long[- ]?press|tap|click)\b""", RegexOption.IGNORE_CASE).containsMatchIn(prefix)) {
            return true
        }
        return false
    }

    private fun isLikelyHistoricalQuestion(cleanedTask: String, originalTrimmed: String): Boolean {
        val low = cleanedTask.lowercase(Locale.US).trim()
        val origLow = originalTrimmed.lowercase(Locale.US).trim()
        val hasActionCue = origLow.contains("schedule") ||
            origLow.contains("automate") ||
            origLow.contains("remind") ||
            origLow.contains("every ")
        if (hasActionCue) return false
        val questionLead = Regex(
            """^(what|what's|whats|who|why|when|where|how|is|are|was|were|did|does|do|tell me what happened|what happened)\b"""
        ).containsMatchIn(low)
        return questionLead || origLow.endsWith("?")
    }

    fun parseAiScheduleTag(
        whenSpec: String,
        repeatArg: String,
        titleArg: String,
        commandArg: String,
        nowMs: Long = System.currentTimeMillis()
    ): ParsedScheduledTaskSpec? {
        val command = commandArg.trim().ifBlank { titleArg.trim() }
        if (command.isBlank()) return null
        val repeatDaily = repeatArg.trim().equals("true", ignoreCase = true) ||
            repeatArg.trim().equals("daily", ignoreCase = true)
        val whenClean = whenSpec.trim().lowercase(Locale.US)

        val triggerAtMs = when {
            whenClean.toLongOrNull() != null && whenClean.toLong() > 1_000_000_000_000L -> {
                whenClean.toLong()
            }
            Regex("""^\d+\s*s$""").matches(whenClean) -> {
                val secs = whenClean.removeSuffix("s").trim().toLongOrNull()?.coerceAtLeast(3L) ?: 30L
                nowMs + secs * 1_000L
            }
            Regex("""^\d+\s*m$""").matches(whenClean) -> {
                val mins = whenClean.removeSuffix("m").trim().toLongOrNull()?.coerceAtLeast(1L) ?: 10L
                nowMs + mins * 60_000L
            }
            Regex("""^\d+\s*h$""").matches(whenClean) -> {
                val hrs = whenClean.removeSuffix("h").trim().toLongOrNull()?.coerceAtLeast(1L) ?: 1L
                nowMs + hrs * 3_600_000L
            }
            Regex("""^\d{1,2}:\d{2}$""").matches(whenClean) -> {
                val parts = whenClean.split(":")
                val h = parts[0].toIntOrNull()?.coerceIn(0, 23) ?: 8
                val m = parts[1].toIntOrNull()?.coerceIn(0, 59) ?: 0
                Calendar.getInstance().apply {
                    timeInMillis = nowMs
                    set(Calendar.HOUR_OF_DAY, h)
                    set(Calendar.MINUTE, m)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                    if (timeInMillis <= nowMs) add(Calendar.DAY_OF_YEAR, 1)
                }.timeInMillis
            }
            else -> nowMs + 15 * 60_000L
        }

        val title = titleArg.trim().ifBlank { buildConciseTitle(command) }
        return ParsedScheduledTaskSpec(
            title = title,
            commandPrompt = command,
            triggerAtMs = triggerAtMs,
            repeatDaily = repeatDaily
        )
    }

    private fun cleanupTaskPhrase(raw: String): String {
        var text = raw.trim()
        val prefixes = listOf(
            "zyrax ",
            "hey zyrax ",
            "please ",
            "schedule an automation to ",
            "schedule automation to ",
            "schedule a task to ",
            "schedule task to ",
            "schedule to ",
            "schedule ",
            "automate ",
            "remind me to ",
            "remind me ",
            "make sure to ",
            "can you ",
            "you should ",
            "i want you to ",
            "task:",
            "to "
        )
        var changed = true
        while (changed) {
            changed = false
            val low = text.lowercase(Locale.US)
            for (prefix in prefixes) {
                if (low.startsWith(prefix)) {
                    text = text.drop(prefix.length).trimStart(',', ':', '-', ' ')
                    changed = true
                    break
                }
            }
        }
        return text.trim().trimEnd(',', '.', ';')
    }

    fun buildConciseTitle(commandPrompt: String): String {
        val clean = commandPrompt
            .replace(Regex("""^(open|launch|check|run|give me|do|tell me|read)\s+my\s+""", RegexOption.IGNORE_CASE), "$1 ")
            .trim()
        val words = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
        val joined = words.take(5).joinToString(" ")
        val truncated = if (joined.length > 34) joined.take(31).trimEnd() + "..." else joined
        return truncated.replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString()
        }
    }

    fun formatScheduleTime(triggerAtMs: Long): String {
        return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(triggerAtMs))
    }

    fun formatCountdown(triggerAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diffMs = triggerAtMs - nowMs
        if (diffMs <= 60_000L) return "Due now"
        val totalMinutes = (diffMs / 60_000L).toInt()
        val hours = totalMinutes / 60
        val mins = totalMinutes % 60
        return when {
            hours >= 24 -> "${hours / 24}d ${hours % 24}h"
            hours > 0 && mins > 0 -> "In ${hours}h ${mins}m"
            hours > 0 -> "In ${hours}h"
            else -> "In ${mins}m"
        }
    }
}
