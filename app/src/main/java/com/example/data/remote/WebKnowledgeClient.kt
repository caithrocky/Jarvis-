package com.example.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

data class WebSearchSnippet(
    val title: String,
    val snippet: String,
    val url: String
)

data class WebSearchResult(
    val query: String,
    val items: List<WebSearchSnippet>,
    val officialUrl: String? = null,
    val sourceNote: String = ""
) {
    val hasUsefulInfo: Boolean get() = items.isNotEmpty() || !officialUrl.isNullOrBlank()

    fun formatForPrompt(maxItems: Int = 5): String {
        if (!hasUsefulInfo) return ""
        return buildString {
            officialUrl?.let { appendLine("Detected Official Link: $it") }
            items.take(maxItems).forEachIndexed { idx, item ->
                appendLine("${idx + 1}. ${item.title}: ${item.snippet} (${item.url})")
            }
        }.trim()
    }

    fun formatForUserReply(): String {
        if (!hasUsefulInfo) return ""
        val first = items.firstOrNull()
        return buildString {
            if (first != null) {
                append(first.snippet.take(360))
                if (first.url.isNotBlank()) {
                    append(" (Source: ${first.title})")
                }
            } else if (!officialUrl.isNullOrBlank()) {
                append("Found link: $officialUrl")
            }
        }.trim()
    }
}

class WebKnowledgeClient(private val httpClient: OkHttpClient) {

    suspend fun searchInternet(rawQuery: String): WebSearchResult = withContext(Dispatchers.IO) {
        val query = rawQuery.trim()
        if (query.isBlank()) {
            return@withContext WebSearchResult(query = "", items = emptyList())
        }

        val encoded = URLEncoder.encode(query, "UTF-8")

        val (ddgInstantOutcome, ddgHtmlOutcome, wikiOutcome) = coroutineScope {
            val instantDeferred = async { fetchDuckDuckGoInstant(query, encoded) }
            val htmlDeferred = async { fetchDuckDuckGoHtml(query, encoded) }
            val wikiDeferred = async { fetchWikipediaWithExtracts(query, maxItems = 3) }
            Triple(instantDeferred.await(), htmlDeferred.await(), wikiDeferred.await())
        }

        val combinedSnippets = mutableListOf<WebSearchSnippet>()
        combinedSnippets.addAll(ddgInstantOutcome.first)
        ddgHtmlOutcome.first.forEach { item ->
            if (combinedSnippets.none { it.url == item.url }) combinedSnippets.add(item)
        }
        // Always blend in at least the top Wikipedia extract when available so factual questions get verified encyclopedia context
        wikiOutcome.forEachIndexed { idx, item ->
            if ((idx == 0 || combinedSnippets.size < 5) && combinedSnippets.none { it.url == item.url }) {
                combinedSnippets.add(item)
            }
        }
        val officialUrl = ddgInstantOutcome.second ?: ddgHtmlOutcome.second

        WebSearchResult(
            query = query,
            items = combinedSnippets.distinctBy { it.url }.take(6),
            officialUrl = officialUrl,
            sourceNote = if (combinedSnippets.isNotEmpty()) "Live Web & Wikipedia Search" else "No results returned"
        )
    }

    /**
     * Deep knowledge lookup used when ZYRAX is asked about unfamiliar facts, entities, history,
     * science, definitions, or people: prioritizes full Wikipedia lead extracts alongside live web results.
     */
    suspend fun searchWikipediaAndWeb(rawQuery: String): WebSearchResult = withContext(Dispatchers.IO) {
        val query = rawQuery.trim()
        if (query.isBlank()) return@withContext WebSearchResult(query = "", items = emptyList())
        val cleanedTopic = stripQuestionLead(query).ifBlank { query }
        val encoded = URLEncoder.encode(query, "UTF-8")

        val (wikiItems, ddgInstant, ddgHtml) = coroutineScope {
            val w = async { fetchWikipediaWithExtracts(cleanedTopic, maxItems = 3) }
            val i = async { fetchDuckDuckGoInstant(cleanedTopic, URLEncoder.encode(cleanedTopic, "UTF-8")) }
            val h = async { fetchDuckDuckGoHtml(query, encoded) }
            Triple(w.await(), i.await(), h.await())
        }

        val combined = mutableListOf<WebSearchSnippet>()
        combined.addAll(wikiItems)
        combined.addAll(ddgInstant.first)
        ddgHtml.first.forEach { item ->
            if (combined.none { it.url == item.url }) combined.add(item)
        }
        WebSearchResult(
            query = query,
            items = combined.distinctBy { it.url }.take(6),
            officialUrl = ddgInstant.second ?: ddgHtml.second ?: wikiItems.firstOrNull()?.url,
            sourceNote = if (wikiItems.isNotEmpty()) "Wikipedia & Web" else "Live Web Search"
        )
    }

    /**
     * Searches live and custom-timeframe news feeds (Google News RSS, BBC RSS, Wikipedia/Wikimedia
     * historical & current events, plus DDG web fallback).
     */
    suspend fun searchNewsMultiPlatform(
        topicQuery: String,
        kenyaFocused: Boolean = false,
        afterDateIso: String? = null,
        beforeDateIso: String? = null,
        monthDayPair: Pair<Int, Int>? = null
    ): WebSearchResult = withContext(Dispatchers.IO) {
        val cleanTopic = topicQuery.trim().ifBlank { if (kenyaFocused) "Kenya news" else "world news" }

        val (googleRss, bbcRss, wikiNews, webFallback) = coroutineScope {
            val gJob = async {
                fetchGoogleNewsRss(
                    query = cleanTopic,
                    kenyaEdition = kenyaFocused,
                    afterDateIso = afterDateIso,
                    beforeDateIso = beforeDateIso
                )
            }
            val bbcJob = async {
                if (!kenyaFocused && afterDateIso == null && monthDayPair == null) {
                    fetchBbcRss(cleanTopic)
                } else emptyList()
            }
            val wikiJob = async {
                val out = mutableListOf<WebSearchSnippet>()
                if (monthDayPair != null) {
                    out.addAll(fetchWikimediaOnThisDay(monthDayPair.first, monthDayPair.second))
                }
                out.addAll(fetchWikipediaWithExtracts(cleanTopic, maxItems = 2))
                out
            }
            val ddgJob = async {
                val datedQuery = buildString {
                    append(cleanTopic)
                    if (afterDateIso != null) append(" $afterDateIso")
                    if (beforeDateIso != null && beforeDateIso != afterDateIso) append(" $beforeDateIso")
                }
                fetchDuckDuckGoHtml(datedQuery, URLEncoder.encode(datedQuery, "UTF-8")).first
            }
            Quadruple(gJob.await(), bbcJob.await(), wikiJob.await(), ddgJob.await())
        }

        val merged = mutableListOf<WebSearchSnippet>()
        merged.addAll(googleRss)
        bbcRss.forEach { item -> if (merged.none { it.url == item.url }) merged.add(item) }
        webFallback.forEach { item -> if (merged.none { it.url == item.url }) merged.add(item) }
        wikiNews.forEach { item -> if (merged.none { it.url == item.url }) merged.add(item) }

        WebSearchResult(
            query = cleanTopic,
            items = merged.distinctBy { it.url }.take(7),
            officialUrl = merged.firstOrNull()?.url,
            sourceNote = if (merged.isNotEmpty()) "News Feeds & Wikipedia" else "No news results returned"
        )
    }

    private fun fetchDuckDuckGoInstant(query: String, encoded: String): Pair<List<WebSearchSnippet>, String?> {
        val out = mutableListOf<WebSearchSnippet>()
        var detectedOfficial: String? = null
        runCatching {
            val req = Request.Builder()
                .url("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val abstractText = json.optString("AbstractText").trim()
                    val abstractUrl = sanitizePublicHttpUrl(json.optString("AbstractURL"))
                    val heading = json.optString("Heading").trim().ifBlank { query }
                    if (abstractText.isNotBlank() && abstractUrl != null) {
                        out.add(WebSearchSnippet(heading, abstractText, abstractUrl))
                    }

                    val results = json.optJSONArray("Results")
                    if (results != null) {
                        for (i in 0 until minOf(results.length(), 3)) {
                            val obj = results.optJSONObject(i) ?: continue
                            val firstUrl = sanitizePublicHttpUrl(obj.optString("FirstURL"))
                            val text = stripHtml(obj.optString("Text"))
                            if (firstUrl != null) {
                                if (detectedOfficial == null) detectedOfficial = firstUrl
                                if (text.isNotBlank()) {
                                    out.add(WebSearchSnippet(text.take(60), text, firstUrl))
                                }
                            }
                        }
                    }

                    val related = json.optJSONArray("RelatedTopics")
                    if (related != null) {
                        for (i in 0 until minOf(related.length(), 4)) {
                            val topic = related.optJSONObject(i) ?: continue
                            val topicText = stripHtml(topic.optString("Text"))
                            val topicUrl = sanitizePublicHttpUrl(topic.optString("FirstURL"))
                            if (topicText.isNotBlank() && topicUrl != null) {
                                out.add(WebSearchSnippet(topicText.substringBefore(" - ").take(64), topicText, topicUrl))
                            }
                        }
                    }
                }
            }
        }
        return out to detectedOfficial
    }

    private fun fetchDuckDuckGoHtml(query: String, encoded: String): Pair<List<WebSearchSnippet>, String?> {
        val out = mutableListOf<WebSearchSnippet>()
        var detectedOfficial: String? = null
        runCatching {
            val req = Request.Builder()
                .url("https://html.duckduckgo.com/html/?q=$encoded")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body?.string().orEmpty()
                    val parsed = parseDuckDuckGoHtml(html)
                    for (item in parsed) {
                        if (detectedOfficial == null && isLikelyHomepage(item.url, query)) {
                            detectedOfficial = item.url
                        }
                        out.add(item)
                        if (out.size >= 6) break
                    }
                    if (detectedOfficial == null) {
                        detectedOfficial = parsed.firstOrNull()?.url
                    }
                }
            }
        }
        return out to detectedOfficial
    }

    internal fun fetchWikipediaWithExtracts(topic: String, maxItems: Int = 3): List<WebSearchSnippet> {
        val out = mutableListOf<WebSearchSnippet>()
        val clean = topic.trim()
        if (clean.isBlank()) return out
        val encoded = URLEncoder.encode(clean, "UTF-8")

        // Step 1: search matching Wikipedia titles
        val matchedTitles = mutableListOf<Pair<String, String>>()
        runCatching {
            val req = Request.Builder()
                .url("https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=$maxItems&utf8=&format=json")
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val json = JSONObject(resp.body?.string().orEmpty())
                    val searchArr = json.optJSONObject("query")?.optJSONArray("search")
                    if (searchArr != null) {
                        for (i in 0 until searchArr.length()) {
                            val item = searchArr.optJSONObject(i) ?: continue
                            val title = item.optString("title").trim()
                            val snippet = stripHtml(item.optString("snippet"))
                            if (title.isNotBlank()) {
                                matchedTitles.add(title to snippet)
                            }
                        }
                    }
                }
            }
        }

        val topTitle = matchedTitles.firstOrNull()?.first ?: clean
        // Step 2: fetch concise 3-sentence lead extract for top matched Wikipedia article
        val topExtract = runCatching {
            val encTitle = URLEncoder.encode(topTitle, "UTF-8")
            val req = Request.Builder()
                .url("https://en.wikipedia.org/w/api.php?action=query&prop=extracts&exintro=1&explaintext=1&exsentences=3&redirects=1&titles=$encTitle&format=json")
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string().orEmpty())
                val pages = json.optJSONObject("query")?.optJSONObject("pages") ?: return@use null
                val keys = pages.keys()
                var extractFound: Pair<String, String>? = null
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key == "-1") continue
                    val page = pages.optJSONObject(key) ?: continue
                    val pageTitle = page.optString("title", topTitle).trim()
                    val extract = page.optString("extract", "").replace(Regex("\\s+"), " ").trim()
                    if (extract.isNotBlank()) {
                        extractFound = pageTitle to extract
                        break
                    }
                }
                extractFound
            }
        }.getOrNull()

        if (topExtract != null) {
            val wikiUrl = "https://en.wikipedia.org/wiki/${URLEncoder.encode(topExtract.first.replace(" ", "_"), "UTF-8")}"
            out.add(WebSearchSnippet("Wikipedia: ${topExtract.first}", topExtract.second.take(520), wikiUrl))
        }

        matchedTitles.forEach { (title, snippet) ->
            if (snippet.isNotBlank() && out.none { it.title.contains(title, ignoreCase = true) }) {
                val wikiUrl = "https://en.wikipedia.org/wiki/${URLEncoder.encode(title.replace(" ", "_"), "UTF-8")}"
                out.add(WebSearchSnippet("Wikipedia: $title", snippet, wikiUrl))
            }
        }
        return out.take(maxItems)
    }

    private fun fetchGoogleNewsRss(
        query: String,
        kenyaEdition: Boolean,
        afterDateIso: String? = null,
        beforeDateIso: String? = null
    ): List<WebSearchSnippet> {
        val rssQuery = buildString {
            append(query.trim())
            if (!afterDateIso.isNullOrBlank()) append(" after:$afterDateIso")
            if (!beforeDateIso.isNullOrBlank()) append(" before:$beforeDateIso")
        }.trim()

        val geo = if (kenyaEdition) "hl=en-KE&gl=KE&ceid=KE:en" else "hl=en-US&gl=US&ceid=US:en"
        val isGenericTopHeadlines = (query.equals("world news", true) || query.equals("latest breaking news", true)) &&
            afterDateIso == null && beforeDateIso == null && !kenyaEdition
        val url = if (isGenericTopHeadlines) {
            "https://news.google.com/rss?$geo"
        } else {
            "https://news.google.com/rss/search?q=${URLEncoder.encode(rssQuery, "UTF-8")}&$geo"
        }

        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                parseRssItems(resp.body?.string().orEmpty(), defaultSource = "Google News", maxItems = 5)
            }
        }.getOrDefault(emptyList())
    }

    private fun fetchBbcRss(topicQuery: String): List<WebSearchSnippet> {
        val lower = topicQuery.lowercase(Locale.US)
        val feedUrl = when {
            lower.contains("tech") -> "https://feeds.bbci.co.uk/news/technology/rss.xml"
            lower.contains("business") || lower.contains("economy") -> "https://feeds.bbci.co.uk/news/business/rss.xml"
            lower.contains("africa") || lower.contains("kenya") -> "https://feeds.bbci.co.uk/news/world/africa/rss.xml"
            lower.contains("sport") || lower.contains("football") -> "https://feeds.bbci.co.uk/sport/rss.xml"
            else -> "https://feeds.bbci.co.uk/news/world/rss.xml"
        }
        return runCatching {
            val req = Request.Builder()
                .url(feedUrl)
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                parseRssItems(resp.body?.string().orEmpty(), defaultSource = "BBC News", maxItems = 4)
            }
        }.getOrDefault(emptyList())
    }

    private fun fetchWikimediaOnThisDay(month: Int, day: Int): List<WebSearchSnippet> {
        val mm = month.toString().padStart(2, '0')
        val dd = day.toString().padStart(2, '0')
        return runCatching {
            val req = Request.Builder()
                .url("https://api.wikimedia.org/feed/v1/wikipedia/en/onthisday/events/$mm/$dd")
                .header("User-Agent", USER_AGENT)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val json = JSONObject(resp.body?.string().orEmpty())
                val events = json.optJSONArray("events") ?: return emptyList()
                val list = mutableListOf<WebSearchSnippet>()
                for (i in 0 until minOf(events.length(), 3)) {
                    val ev = events.optJSONObject(i) ?: continue
                    val year = ev.optInt("year", 0)
                    val text = ev.optString("text").trim()
                    if (text.isNotBlank()) {
                        val title = if (year > 0) "Wikipedia ($year)" else "Wikipedia History"
                        val pageUrl = "https://en.wikipedia.org/wiki/$mm/$dd"
                        list.add(WebSearchSnippet(title, text, pageUrl))
                    }
                }
                list
            }
        }.getOrDefault(emptyList())
    }

    internal fun parseRssItems(xml: String, defaultSource: String, maxItems: Int = 5): List<WebSearchSnippet> {
        if (xml.isBlank()) return emptyList()
        val itemRegex = Regex("<item>(.*?)</item>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val out = mutableListOf<WebSearchSnippet>()
        for (match in itemRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val rawTitle = extractXmlTag(block, "title")
            val rawDesc = extractXmlTag(block, "description")
            val rawLink = extractXmlTag(block, "link")
            val pubDate = extractXmlTag(block, "pubDate")
            val sourceTag = extractXmlTag(block, "source").ifBlank { defaultSource }

            val title = stripHtml(rawTitle)
            val link = sanitizePublicHttpUrl(rawLink.trim()) ?: continue
            val descClean = stripHtml(rawDesc)
                .takeIf { it.isNotBlank() && !it.equals(title, ignoreCase = true) }
                ?: title

            val dateShort = pubDate.substringBeforeLast(':').substringAfter(", ", pubDate).trim()
            val formattedSnippet = buildString {
                if (sourceTag.isNotBlank()) append("$sourceTag: ")
                append(descClean.take(180))
                if (dateShort.isNotBlank() && dateShort.length <= 24) {
                    append(" ($dateShort)")
                }
            }.trim()

            if (title.isNotBlank()) {
                out.add(WebSearchSnippet(title = title, snippet = formattedSnippet, url = link))
            }
            if (out.size >= maxItems) break
        }
        return out
    }

    private fun extractXmlTag(block: String, tag: String): String {
        val m = Regex(
            "<$tag(?:\\s+[^>]*)?>(?:<!\\[CDATA\\[(.*?)\\]\\]>|(.*?))</$tag>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        ).find(block) ?: return ""
        return (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
    }

    private fun stripQuestionLead(raw: String): String {
        return raw.replace(
            Regex("^(?:who|what|when|where|why|how|is|are|did|does|do|can you tell me|tell me about|explain|define|search wikipedia for|look up|check)\\s+(?:is|are|was|were|did|does|do|the|a|an|about)?\\s*", RegexOption.IGNORE_CASE),
            ""
        ).trim('?', '.', '!', ' ')
    }

    suspend fun findWebsiteUrl(siteName: String): String? {
        val clean = siteName.trim()
        if (clean.isBlank()) return null
        val result = searchInternet("$clean official website")
        return sanitizePublicHttpUrl(result.officialUrl)
            ?: result.items.firstOrNull { isLikelyHomepage(it.url, clean) }?.url
            ?: result.items.firstOrNull()?.url?.takeIf { !it.contains("wikipedia.org") }
    }

    internal fun parseDuckDuckGoHtml(html: String): List<WebSearchSnippet> {
        if (html.isBlank()) return emptyList()
        val linkRegex = Regex(
            "<a[^>]*class=\"[^\"]*result__a[^\"]*\"[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val snippetRegex = Regex(
            "<a[^>]*class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</a>|<div[^>]*class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</div>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )

        val links = linkRegex.findAll(html).toList()
        val texts = snippetRegex.findAll(html).map { m ->
            stripHtml(m.groupValues[1].ifBlank { m.groupValues[2] })
        }.toList()

        val items = mutableListOf<WebSearchSnippet>()
        links.forEachIndexed { idx, match ->
            val rawHref = unescapeHtml(match.groupValues[1])
            val resolvedUrl = unwrapDuckDuckGoRedirect(rawHref)
            val safeUrl = sanitizePublicHttpUrl(resolvedUrl)
            val title = stripHtml(match.groupValues[2])
            val snippet = texts.getOrElse(idx) { title }
            if (safeUrl != null && title.isNotBlank() && !safeUrl.contains("duckduckgo.com")) {
                items.add(WebSearchSnippet(title = title, snippet = snippet.ifBlank { title }, url = safeUrl))
            }
        }
        return items
    }

    private fun unwrapDuckDuckGoRedirect(rawHref: String): String {
        val normalized = if (rawHref.startsWith("//")) "https:$rawHref" else rawHref
        if (!normalized.contains("uddg=")) return normalized
        return runCatching {
            val uri = URI(normalized)
            val query = uri.rawQuery.orEmpty()
            val uddgParam = query.split("&").firstOrNull { it.startsWith("uddg=") }
                ?.removePrefix("uddg=")
            if (!uddgParam.isNullOrBlank()) {
                java.net.URLDecoder.decode(uddgParam, "UTF-8")
            } else normalized
        }.getOrDefault(normalized)
    }

    private fun isLikelyHomepage(url: String, siteQuery: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase().orEmpty() }.getOrDefault("")
        val compact = siteQuery.lowercase().replace(Regex("[^a-z0-9]"), "")
        if (compact.length < 3) return false
        return host.contains(compact) && !host.contains("wikipedia.org") && !host.contains("reddit.com")
    }

    private fun stripHtml(raw: String): String {
        return unescapeHtml(raw.replace(Regex("<[^>]+>"), " "))
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun unescapeHtml(text: String): String {
        return text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
    }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    companion object {
        private const val USER_AGENT = "ZYRAX-AI-Assistant/1.0 (Android)"

        fun sanitizePublicHttpUrl(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            val withScheme = when {
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("http://", ignoreCase = true) -> trimmed
                else -> return null
            }
            return runCatching {
                val uri = URI(withScheme)
                val scheme = uri.scheme?.lowercase() ?: return null
                if (scheme != "https" && scheme != "http") return null
                val host = uri.host?.lowercase()?.trim() ?: return null
                if (host.isBlank() ||
                    host == "localhost" ||
                    host.endsWith(".local") ||
                    host.startsWith("127.") ||
                    host.startsWith("10.") ||
                    host.startsWith("192.168.") ||
                    host.startsWith("169.254.") ||
                    host == "::1" ||
                    host == "[::1]" ||
                    Regex("^172\\.(1[6-9]|2[0-9]|3[0-1])\\.").containsMatchIn(host)
                ) {
                    return null
                }
                uri.toString()
            }.getOrNull()
        }
    }
}
