package com.example.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class NewsBriefingResult(
    val topic: String,
    val headlinesSummary: String,
    val sources: List<String>,
    val webContextForAi: String,
    val timeframeLabel: String = "Latest"
)

data class ParsedNewsTimeframe(
    val label: String,
    val afterIso: String? = null,
    val beforeIso: String? = null,
    val monthDayPair: Pair<Int, Int>? = null
)

/**
 * Live & Custom-Timeframe News, Wikipedia, Kenyan Headlines, Weather, Traffic & Research Engine.
 * Fetches verified headlines from Citizen Digital, Daily Nation, Standard, BBC, Google News RSS,
 * and Wikipedia without fabricating facts, formatted naturally so ZYRAX talks it out clearly.
 */
class NewsAndResearchEngine(private val webClient: WebKnowledgeClient) {

    suspend fun fetchBriefing(rawQuery: String, nowMs: Long = System.currentTimeMillis()): NewsBriefingResult =
        withContext(Dispatchers.IO) {
            val lower = rawQuery.lowercase(Locale.US)
            val timeframe = parseNewsTimeframe(rawQuery, nowMs)
            val searchQuery = buildFocusedQuery(rawQuery, lower)
            val isKenya = lower.contains("kenya") || lower.contains("nairobi") ||
                lower.contains("mombasa") || lower.contains("kisumu") ||
                lower.contains("ruto") || lower.contains("shilling")

            val result = webClient.searchNewsMultiPlatform(
                topicQuery = searchQuery,
                kenyaFocused = isKenya,
                afterDateIso = timeframe.afterIso,
                beforeDateIso = timeframe.beforeIso,
                monthDayPair = timeframe.monthDayPair
            )

            val sources = result.items
                .mapNotNull { item ->
                    when {
                        item.title.startsWith("Wikipedia", ignoreCase = true) -> "Wikipedia"
                        item.snippet.contains(": ") -> item.snippet.substringBefore(": ").take(28).trim()
                        else -> runCatching {
                            java.net.URI(item.url).host?.removePrefix("www.")
                        }.getOrNull()
                    }?.takeIf { it.isNotBlank() }
                }
                .distinct()
                .take(4)

            val isMarketQuery = lower.contains("market") || lower.contains("forex") ||
                lower.contains("gold") || lower.contains("btc") || lower.contains("bitcoin") ||
                lower.contains("stock") || lower.contains("trading") || lower.contains("crypto")

            val summary = if (!result.hasUsefulInfo) {
                "I couldn't reach live news or Wikipedia for \"$rawQuery\" right now, Sir. Check your internet connection or ask me to open Google News in Chrome."
            } else {
                buildSpokenNewsBriefing(
                    timeframeLabel = timeframe.label,
                    items = result.items,
                    sources = sources,
                    isMarketQuery = isMarketQuery
                )
            }

            NewsBriefingResult(
                topic = searchQuery,
                headlinesSummary = summary,
                sources = sources,
                webContextForAi = result.formatForPrompt(maxItems = 6),
                timeframeLabel = timeframe.label
            )
        }

    internal fun buildSpokenNewsBriefing(
        timeframeLabel: String,
        items: List<WebSearchSnippet>,
        sources: List<String>,
        isMarketQuery: Boolean
    ): String {
        val intro = if (timeframeLabel.equals("Latest", ignoreCase = true)) {
            "Here's the latest update, Sir."
        } else {
            "Here's what I found for $timeframeLabel, Sir."
        }
        val stories = items.take(3).mapIndexed { idx, item ->
            val cleanTitle = item.title
                .replace(Regex("\\s+-\\s+[^-]{2,36}$"), "")
                .replace(Regex("^Wikipedia:\\s*", RegexOption.IGNORE_CASE), "From Wikipedia on ")
                .trim()
            val cleanSnippet = item.snippet
                .replace(Regex("^[^:]{2,32}:\\s+"), "")
                .trim()
            val connector = when (idx) {
                0 -> "First,"
                1 -> "Next,"
                else -> "Also,"
            }
            if (cleanSnippet.isBlank() || cleanSnippet.equals(cleanTitle, ignoreCase = true)) {
                "$connector $cleanTitle."
            } else {
                val shortened = cleanSnippet.take(150).trimEnd('.', ' ', ',')
                "$connector $cleanTitle — $shortened."
            }
        }
        val sb = StringBuilder()
        sb.append(intro)
        stories.forEach { sb.append(" ").append(it) }
        if (sources.isNotEmpty()) {
            sb.append(" Covered via ${sources.joinToString(", ")}.")
        }
        if (isMarketQuery) {
            sb.append(" Market conditions carry risk, Sir — let me know if you want to check the charts.")
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    internal fun parseNewsTimeframe(rawQuery: String, nowMs: Long = System.currentTimeMillis()): ParsedNewsTimeframe {
        val lower = rawQuery.lowercase(Locale.US)
        val isoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }

        if (lower.contains("yesterday")) {
            val todayIso = isoFmt.format(cal.time)
            cal.add(Calendar.DAY_OF_YEAR, -1)
            val yestIso = isoFmt.format(cal.time)
            val labelFmt = SimpleDateFormat("MMMM d, yyyy", Locale.US)
            return ParsedNewsTimeframe(
                label = "yesterday (${labelFmt.format(cal.time)})",
                afterIso = yestIso,
                beforeIso = todayIso,
                monthDayPair = (cal.get(Calendar.MONTH) + 1) to cal.get(Calendar.DAY_OF_MONTH)
            )
        }

        if (lower.contains("last week") || lower.contains("past week") || lower.contains("past 7 days") || lower.contains("this week")) {
            val endCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
            val startCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -7) }
            return ParsedNewsTimeframe(
                label = if (lower.contains("this week")) "this week" else "last week",
                afterIso = isoFmt.format(startCal.time),
                beforeIso = isoFmt.format(endCal.time)
            )
        }

        if (lower.contains("last month") || lower.contains("past month")) {
            val endCal = (cal.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
            val startCal = (endCal.clone() as Calendar).apply { add(Calendar.MONTH, -1) }
            val labelFmt = SimpleDateFormat("MMMM yyyy", Locale.US)
            return ParsedNewsTimeframe(
                label = labelFmt.format(startCal.time),
                afterIso = isoFmt.format(startCal.time),
                beforeIso = isoFmt.format(endCal.time)
            )
        }

        val months = mapOf(
            "january" to 1, "jan" to 1,
            "february" to 2, "feb" to 2,
            "march" to 3, "mar" to 3,
            "april" to 4, "apr" to 4,
            "may" to 5,
            "june" to 6, "jun" to 6,
            "july" to 7, "jul" to 7,
            "august" to 8, "aug" to 8,
            "september" to 9, "sept" to 9, "sep" to 9,
            "october" to 10, "oct" to 10,
            "november" to 11, "nov" to 11,
            "december" to 12, "dec" to 12
        )

        // Check "<Month> <Day>[, <Year>]" e.g. "December 1 2024" or "Nov 25 news"
        val monthDayRegex = Regex(
            "\\b(january|jan|february|feb|march|mar|april|apr|may|june|jun|july|jul|august|aug|september|sept|sep|october|oct|november|nov|december|dec)\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:[,\\s]+((?:19|20)\\d{2}))?\\b",
            RegexOption.IGNORE_CASE
        )
        monthDayRegex.find(lower)?.let { m ->
            val monthNum = months[m.groupValues[1].lowercase(Locale.US)] ?: return@let
            val dayNum = m.groupValues[2].toIntOrNull()?.coerceIn(1, 31) ?: return@let
            val explicitYear = m.groupValues[3].toIntOrNull()
            val targetYear = explicitYear ?: cal.get(Calendar.YEAR)
            val targetCal = Calendar.getInstance().apply {
                set(targetYear, monthNum - 1, dayNum, 0, 0, 0)
            }
            val nextCal = (targetCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
            val dispFmt = SimpleDateFormat(if (explicitYear != null) "MMMM d, yyyy" else "MMMM d", Locale.US)
            return ParsedNewsTimeframe(
                label = dispFmt.format(targetCal.time),
                afterIso = isoFmt.format(targetCal.time),
                beforeIso = isoFmt.format(nextCal.time),
                monthDayPair = monthNum to dayNum
            )
        }

        // Check "<Month> <Year>" e.g. "November 2024 news"
        val monthYearRegex = Regex(
            "\\b(january|jan|february|feb|march|mar|april|apr|may|june|jun|july|jul|august|aug|september|sept|sep|october|oct|november|nov|december|dec)\\s+((?:19|20)\\d{2})\\b",
            RegexOption.IGNORE_CASE
        )
        monthYearRegex.find(lower)?.let { m ->
            val monthNum = months[m.groupValues[1].lowercase(Locale.US)] ?: return@let
            val yearNum = m.groupValues[2].toIntOrNull() ?: return@let
            val startCal = Calendar.getInstance().apply { set(yearNum, monthNum - 1, 1, 0, 0, 0) }
            val endCal = (startCal.clone() as Calendar).apply { add(Calendar.MONTH, 1) }
            val dispFmt = SimpleDateFormat("MMMM yyyy", Locale.US)
            return ParsedNewsTimeframe(
                label = dispFmt.format(startCal.time),
                afterIso = isoFmt.format(startCal.time),
                beforeIso = isoFmt.format(endCal.time)
            )
        }

        // Check explicit year e.g. "news from 2023" or "what happened in 2022"
        val yearRegex = Regex("\\b((?:19|20)\\d{2})\\b")
        yearRegex.find(lower)?.let { ym ->
            val yr = ym.groupValues[1].toIntOrNull()
            val curYr = cal.get(Calendar.YEAR)
            if (yr != null && yr < curYr) {
                return ParsedNewsTimeframe(
                    label = yr.toString(),
                    afterIso = "$yr-01-01",
                    beforeIso = "${yr + 1}-01-01"
                )
            }
        }

        // Check "<N> days/weeks/months ago"
        val agoMatch = Regex("\\b(\\d{1,2})\\s+(day|days|week|weeks|month|months)\\s+ago\\b").find(lower)
        if (agoMatch != null) {
            val amount = (agoMatch.groupValues[1].toIntOrNull() ?: 1).coerceIn(1, 365)
            val unit = agoMatch.groupValues[2]
            val startCal = (cal.clone() as Calendar)
            when {
                unit.startsWith("day") -> startCal.add(Calendar.DAY_OF_YEAR, -amount)
                unit.startsWith("week") -> startCal.add(Calendar.WEEK_OF_YEAR, -amount)
                else -> startCal.add(Calendar.MONTH, -amount)
            }
            val endCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
            return ParsedNewsTimeframe(
                label = agoMatch.value,
                afterIso = isoFmt.format(startCal.time),
                beforeIso = isoFmt.format(endCal.time)
            )
        }

        return ParsedNewsTimeframe(label = "Latest")
    }

    internal fun buildFocusedQuery(rawQuery: String, lower: String): String {
        val strippedTime = rawQuery
            .replace(Regex("\\b(?:from|on|in|for|of)?\\s*(?:yesterday|last week|this week|past week|last month|\\d{1,2}\\s+(?:days?|weeks?|months?)\\s+ago)\\b", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        val effectiveRaw = strippedTime.ifBlank { rawQuery.trim() }

        return when {
            lower.contains("kenya") || lower.contains("nairobi") || lower.contains("mombasa") ||
                lower.contains("kisumu") || lower.contains("ruto") || lower.contains("shilling") -> {
                when {
                    lower.contains("weather") -> "Kenya Nairobi weather forecast today"
                    lower.contains("traffic") -> "Nairobi traffic update today"
                    else -> "Kenya latest news today Nation Africa Citizen Digital Standard"
                }
            }
            lower.contains("weather") -> effectiveRaw
            lower.contains("traffic") -> effectiveRaw
            lower.contains("tech news") || lower.contains("technology news") -> "latest technology AI news today"
            lower.contains("business news") || lower.contains("economy") -> "latest business economy market news today"
            lower.contains("sports news") || lower.contains("football") || lower.contains("premier league") -> "latest sports football news today"
            lower.contains("world news") -> "latest breaking world news BBC Reuters today"
            lower == "latest news" || lower == "news" || lower == "today's news" || lower == "todays news" ||
                lower == "top news today" || lower == "breaking news" || lower == "tell me the news" ||
                lower == "give me the news" || lower == "what's in the news" || lower == "whats the news" -> {
                "latest breaking world news BBC Reuters"
            }
            else -> effectiveRaw
        }
    }
}
