package com.example.plugins

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

class PluginExecutionEngine(
    private val httpClient: OkHttpClient
) {
    suspend fun executePrompt(
        plugin: PluginDefinition,
        config: ConnectedPluginConfig,
        userPrompt: String
    ): PluginExecutionOutcome = withContext(Dispatchers.IO) {
        if (config.connectionMode == PluginConnectionMode.APP_BRIDGE) {
            return@withContext PluginExecutionOutcome(
                success = true,
                replyText = "Bridging through your ${plugin.name} app now, Rocky.",
                actionLabel = "${plugin.name} App Bridge",
                requiresAppBridge = true
            )
        }
        val lower = userPrompt.lowercase(Locale.US)
        runCatching {
            when (plugin.id) {
                "gmail" -> executeGmailPrompt(config, userPrompt, lower)
                "github" -> executeGitHubPrompt(config, userPrompt, lower)
                "google_calendar" -> executeGoogleCalendarPrompt(config, userPrompt, lower)
                "google_drive" -> executeGoogleDrivePrompt(config, userPrompt)
                "notion" -> executeNotionPrompt(config, userPrompt)
                "todoist" -> executeTodoistPrompt(config, userPrompt, lower)
                "slack" -> executeSlackPrompt(config, userPrompt, lower)
                "discord" -> executeWebhookPostPrompt(plugin, config, userPrompt, isDiscord = true)
                "telegram_bot" -> executeTelegramBotPrompt(config, userPrompt, lower)
                "openweather" -> executeOpenWeatherPrompt(config, userPrompt)
                "wikipedia" -> executeWikipediaPrompt(userPrompt)
                "hacker_news" -> executeHackerNewsPrompt()
                "coingecko" -> executeCoinGeckoPrompt(userPrompt, lower)
                "open_meteo" -> executeOpenMeteoPrompt(userPrompt)
                "arxiv_scholar" -> executeArxivPrompt(userPrompt)
                "rest_countries" -> executeRestCountriesPrompt(userPrompt)
                "nasa_apod" -> executeNasaApodPrompt()
                else -> executeGenericHttpPlugin(plugin, config, userPrompt, lower)
            }
        }.getOrElse { err ->
            PluginExecutionOutcome(
                success = false,
                replyText = "${plugin.name} plugin request failed, Sir: ${err.message ?: "network or token error"}. You can refresh its token in Settings → Plugins Hub.",
                actionLabel = "${plugin.name} Error"
            )
        }
    }

    suspend fun executeConfirmedDraft(
        draft: PendingPluginActionDraft,
        config: ConnectedPluginConfig
    ): PluginExecutionOutcome = withContext(Dispatchers.IO) {
        runCatching {
            when (draft.pluginId) {
                "gmail" -> sendGmailReply(config, draft)
                "github" -> createGitHubIssue(config, draft)
                "todoist" -> createTodoistTask(config, draft.bodyOrPayload)
                "slack" -> postSlackMessage(config, draft)
                "discord" -> postWebhookJson(
                    url = config.endpointUrl,
                    json = JSONObject().put("content", draft.bodyOrPayload),
                    pluginName = draft.pluginName
                )
                "telegram_bot" -> sendTelegramMessage(config, draft.recipientOrTarget, draft.bodyOrPayload)
                else -> executeGenericPost(config, draft.pluginName, draft.bodyOrPayload)
            }
        }.getOrElse { err ->
            PluginExecutionOutcome(
                success = false,
                replyText = "Couldn't complete that ${draft.pluginName} action, Sir: ${err.message ?: "API error"}.",
                actionLabel = "${draft.pluginName} Error"
            )
        }
    }

    suspend fun verifyConnection(plugin: PluginDefinition, config: ConnectedPluginConfig): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            if (config.connectionMode == PluginConnectionMode.APP_BRIDGE) {
                return@withContext true to "${plugin.name} App Bridge connected — ZYRAX can operate it on your phone."
            }
            if (config.connectionMode == PluginConnectionMode.INSTANT_PUBLIC) {
                val pingUrl = plugin.defaultEndpointUrl.trim()
                if (pingUrl.startsWith("http://") || pingUrl.startsWith("https://")) {
                    val t0 = System.currentTimeMillis()
                    return@withContext runCatching {
                        val req = Request.Builder().url(pingUrl).get().build()
                        httpClient.newCall(req).execute().use { resp ->
                            val ms = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                            if (resp.isSuccessful) {
                                true to "${plugin.name} live & verified (HTTP ${resp.code}, ${ms}ms)."
                            } else {
                                false to "${plugin.name} public endpoint returned HTTP ${resp.code} (${ms}ms)."
                            }
                        }
                    }.getOrElse { err ->
                        val ms = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                        false to "${plugin.name} unreachable (${ms}ms): ${err.message ?: "Network error"}"
                    }
                }
                return@withContext true to "${plugin.name} 1-tap public connector ready."
            }
            if (config.apiToken.isBlank() && config.endpointUrl.isBlank()) {
                return@withContext false to "Paste a valid API token or endpoint URL first."
            }
            val startMs = System.currentTimeMillis()
            runCatching {
                when (plugin.id) {
                    "gmail" -> {
                        val req = Request.Builder()
                            .url("https://gmail.googleapis.com/gmail/v1/users/me/profile")
                            .header("Authorization", "Bearer ${config.apiToken}")
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            val ms = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            val raw = resp.body?.string().orEmpty()
                            if (resp.isSuccessful) {
                                val email = runCatching { JSONObject(raw).optString("emailAddress") }.getOrDefault("")
                                true to "Connected to Gmail${if (email.isNotBlank()) " ($email)" else ""} • ${ms}ms"
                            } else {
                                false to "Gmail HTTP ${resp.code} (${ms}ms) — check OAuth token & gmail.readonly/send scope"
                            }
                        }
                    }
                    "github" -> {
                        val req = Request.Builder()
                            .url("https://api.github.com/user")
                            .header("Authorization", "Bearer ${config.apiToken}")
                            .header("Accept", "application/vnd.github+json")
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            val ms = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            val raw = resp.body?.string().orEmpty()
                            if (resp.isSuccessful) {
                                val login = runCatching { JSONObject(raw).optString("login") }.getOrDefault("")
                                true to "Connected to GitHub${if (login.isNotBlank()) " (@$login)" else ""} • ${ms}ms"
                            } else {
                                false to "GitHub HTTP ${resp.code} (${ms}ms) — check Personal Access Token"
                            }
                        }
                    }
                    "telegram_bot" -> {
                        val req = Request.Builder()
                            .url("https://api.telegram.org/bot${config.apiToken}/getMe")
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            val ms = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            val raw = resp.body?.string().orEmpty()
                            if (resp.isSuccessful) {
                                val user = runCatching {
                                    JSONObject(raw).optJSONObject("result")?.optString("username").orEmpty()
                                }.getOrDefault("")
                                true to "Connected to Telegram Bot${if (user.isNotBlank()) " (@$user)" else ""} • ${ms}ms"
                            } else {
                                false to "Telegram Bot HTTP ${resp.code} (${ms}ms) — check bot token"
                            }
                        }
                    }
                    else -> {
                        val endpoint = config.endpointUrl.ifBlank { plugin.defaultEndpointUrl }.trim()
                        if (endpoint.isBlank()) {
                            return@withContext false to "${plugin.name} requires an endpoint URL to verify connection."
                        }
                        if (!endpoint.startsWith("https://") && !endpoint.startsWith("http://")) {
                            return@withContext false to "${plugin.name} endpoint must start with https:// or http://"
                        }
                        val req = buildConfiguredRequest(
                            url = endpoint,
                            method = "GET",
                            config = config,
                            plugin = plugin,
                            promptPayload = "ping"
                        )
                        httpClient.newCall(req).execute().use { resp ->
                            val ms = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                            val snippet = resp.body?.string().orEmpty()
                                .replace(Regex("\\s+"), " ")
                                .trim()
                                .take(80)
                            if (resp.isSuccessful) {
                                true to "${plugin.name} verified (HTTP ${resp.code}, ${ms}ms)${if (snippet.isNotBlank()) " • $snippet" else ""}"
                            } else {
                                false to "${plugin.name} rejected connection (HTTP ${resp.code}, ${ms}ms)${if (snippet.isNotBlank()) ": $snippet" else ""}"
                            }
                        }
                    }
                }
            }.getOrElse { err ->
                val ms = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                false to "${plugin.name} connection failed (${ms}ms): ${err.message ?: "Unreachable host or TLS error"}"
            }
        }

    private fun executeGmailPrompt(
        config: ConnectedPluginConfig,
        userPrompt: String,
        lower: String
    ): PluginExecutionOutcome {
        if (config.apiToken.isBlank()) {
            return PluginExecutionOutcome(false, "Gmail OAuth token is blank, Sir.", "Gmail Setup")
        }
        val wantsReplyOrSend = Regex("\\b(reply|respond|send|compose|email\\s+to)\\b").containsMatchIn(lower)
        if (wantsReplyOrSend) {
            val targetEmail = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}").find(userPrompt)?.value.orEmpty()
            val bodyGuess = userPrompt
                .replace(Regex("^(?:please\\s+)?(?:reply|respond|send\\s+an?\\s+email)(?:\\s+on\\s+gmail)?(?:\\s+to\\s+\\S+)?(?:\\s+(?:saying|that|:))?\\s*", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { userPrompt }

            val recipient = targetEmail.ifBlank {
                fetchLatestGmailSenderAndSubject(config.apiToken)?.first.orEmpty()
            }
            if (recipient.isBlank()) {
                return PluginExecutionOutcome(
                    success = false,
                    replyText = "Tell me which email address or person on Gmail you want me to reply to, Sir, and what you'd like me to say.",
                    actionLabel = "Gmail Recipient Needed"
                )
            }
            val latestSubject = fetchLatestGmailSenderAndSubject(config.apiToken)?.second ?: "Re: Your email"
            val draft = PendingPluginActionDraft(
                pluginId = "gmail",
                pluginName = "Gmail",
                actionSummary = "Send Gmail reply to $recipient",
                recipientOrTarget = recipient,
                subjectOrTitle = if (latestSubject.startsWith("Re:", ignoreCase = true)) latestSubject else "Re: $latestSubject",
                bodyOrPayload = bodyGuess
            )
            return PluginExecutionOutcome(
                success = true,
                replyText = "I drafted a Gmail message to $recipient saying: \"$bodyGuess\". Say \"Send it\" or \"Confirm\" and I'll send it on your behalf, Sir.",
                actionLabel = "Gmail Reply Draft",
                requiresConfirmation = true,
                pendingDraft = draft
            )
        }

        val listReq = Request.Builder()
            .url("https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=5&q=${URLEncoder.encode("in:inbox", "UTF-8")}")
            .header("Authorization", "Bearer ${config.apiToken}")
            .build()
        httpClient.newCall(listReq).execute().use { resp ->
            if (!resp.isSuccessful) {
                return PluginExecutionOutcome(
                    false,
                    "Gmail returned HTTP ${resp.code}, Sir. Refresh your Gmail OAuth token in Settings → Plugins Hub.",
                    "Gmail Error"
                )
            }
            val messages = JSONObject(resp.body?.string().orEmpty()).optJSONArray("messages") ?: JSONArray()
            if (messages.length() == 0) {
                return PluginExecutionOutcome(true, "Your Gmail inbox is clear — no recent messages found, Sir.", "Gmail Updates")
            }
            val summaries = mutableListOf<String>()
            for (i in 0 until minOf(messages.length(), 4)) {
                val id = messages.getJSONObject(i).optString("id")
                val metaReq = Request.Builder()
                    .url("https://gmail.googleapis.com/gmail/v1/users/me/messages/$id?format=metadata&metadataHeaders=From&metadataHeaders=Subject")
                    .header("Authorization", "Bearer ${config.apiToken}")
                    .build()
                httpClient.newCall(metaReq).execute().use { mResp ->
                    if (mResp.isSuccessful) {
                        val mJson = JSONObject(mResp.body?.string().orEmpty())
                        val snippet = mJson.optString("snippet").take(90)
                        val headers = mJson.optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
                        var from = ""
                        var subject = ""
                        for (h in 0 until headers.length()) {
                            val ho = headers.getJSONObject(h)
                            when (ho.optString("name")) {
                                "From" -> from = ho.optString("value").substringBefore("<").trim().ifBlank { ho.optString("value") }
                                "Subject" -> subject = ho.optString("value")
                            }
                        }
                        summaries.add("From ${from.ifBlank { "Sender" }} about \"${subject.ifBlank { "(No Subject)" }}\": $snippet")
                    }
                }
            }
            val joined = if (summaries.isEmpty()) "Checked Gmail, Sir, but couldn't parse message headers."
            else "Here are your latest Gmail updates, Sir. ${summaries.joinToString(". ")}. Would you like me to reply to any of them?"
            return PluginExecutionOutcome(true, joined, "Gmail Updates")
        }
    }

    private fun fetchLatestGmailSenderAndSubject(token: String): Pair<String, String>? {
        val listReq = Request.Builder()
            .url("https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=1")
            .header("Authorization", "Bearer $token")
            .build()
        return runCatching {
            httpClient.newCall(listReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val id = JSONObject(resp.body?.string().orEmpty())
                    .optJSONArray("messages")?.optJSONObject(0)?.optString("id").orEmpty()
                if (id.isBlank()) return null
                val metaReq = Request.Builder()
                    .url("https://gmail.googleapis.com/gmail/v1/users/me/messages/$id?format=metadata&metadataHeaders=From&metadataHeaders=Subject")
                    .header("Authorization", "Bearer $token")
                    .build()
                httpClient.newCall(metaReq).execute().use { mResp ->
                    if (!mResp.isSuccessful) return null
                    val headers = JSONObject(mResp.body?.string().orEmpty())
                        .optJSONObject("payload")?.optJSONArray("headers") ?: JSONArray()
                    var from = ""
                    var subject = ""
                    for (h in 0 until headers.length()) {
                        val ho = headers.getJSONObject(h)
                        if (ho.optString("name") == "From") {
                            val raw = ho.optString("value")
                            from = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}").find(raw)?.value ?: raw
                        }
                        if (ho.optString("name") == "Subject") subject = ho.optString("value")
                    }
                    if (from.isNotBlank()) from to subject else null
                }
            }
        }.getOrNull()
    }

    private fun sendGmailReply(config: ConnectedPluginConfig, draft: PendingPluginActionDraft): PluginExecutionOutcome {
        val rfc2822 = "To: ${draft.recipientOrTarget}\r\nSubject: ${draft.subjectOrTitle}\r\nContent-Type: text/plain; charset=\"UTF-8\"\r\n\r\n${draft.bodyOrPayload}"
        val encoded = Base64.encodeToString(rfc2822.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP)
        val payload = JSONObject().put("raw", encoded)
        val req = Request.Builder()
            .url("https://gmail.googleapis.com/gmail/v1/users/me/messages/send")
            .header("Authorization", "Bearer ${config.apiToken}")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) {
                PluginExecutionOutcome(true, "Sent your Gmail message to ${draft.recipientOrTarget}, Sir.", "Gmail Sent")
            } else {
                PluginExecutionOutcome(false, "Gmail refused sending (HTTP ${resp.code}) — ensure your token includes gmail.send scope.", "Gmail Error")
            }
        }
    }

    private fun executeGitHubPrompt(
        config: ConnectedPluginConfig,
        userPrompt: String,
        lower: String
    ): PluginExecutionOutcome {
        val token = config.apiToken
        if (lower.contains("create issue") || lower.contains("open issue") || lower.contains("new issue")) {
            val title = userPrompt.replace(Regex(".*(?:issue\\s+(?:for|titled|about|:)?\\s*)", RegexOption.IGNORE_CASE), "").trim()
                .ifBlank { userPrompt }
            val repoHint = Regex("([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)").find(userPrompt)?.groupValues?.get(1)
                ?: fetchTopGitHubRepo(token).orEmpty()
            if (repoHint.isBlank()) {
                return PluginExecutionOutcome(false, "Specify the repository (owner/repo) to open a GitHub issue on, Sir.", "GitHub Repo Needed")
            }
            val draft = PendingPluginActionDraft(
                pluginId = "github",
                pluginName = "GitHub",
                actionSummary = "Create GitHub issue in $repoHint",
                recipientOrTarget = repoHint,
                subjectOrTitle = title.take(90),
                bodyOrPayload = userPrompt
            )
            return PluginExecutionOutcome(
                success = true,
                replyText = "Ready to open GitHub issue \"${draft.subjectOrTitle}\" in $repoHint, Sir. Say \"Confirm\" or \"Create it\" to submit.",
                actionLabel = "GitHub Issue Draft",
                requiresConfirmation = true,
                pendingDraft = draft
            )
        }

        if (lower.contains("notification") || lower.contains("alert") || lower.contains("update")) {
            val req = Request.Builder()
                .url("https://api.github.com/notifications?per_page=5")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val arr = JSONArray(resp.body?.string().orEmpty())
                    if (arr.length() == 0) {
                        return PluginExecutionOutcome(true, "You have zero unread GitHub notifications, Sir.", "GitHub Notifications")
                    }
                    val lines = (0 until minOf(arr.length(), 4)).map { idx ->
                        val item = arr.getJSONObject(idx)
                        val repo = item.optJSONObject("repository")?.optString("full_name").orEmpty()
                        val title = item.optJSONObject("subject")?.optString("title").orEmpty()
                        "$repo: $title"
                    }
                    return PluginExecutionOutcome(true, "Here are your GitHub updates, Sir: ${lines.joinToString("; ")}.", "GitHub Notifications")
                }
            }
        }

        val req = Request.Builder()
            .url("https://api.github.com/user/repos?sort=updated&per_page=5")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                return PluginExecutionOutcome(false, "GitHub returned HTTP ${resp.code}, Sir. Verify your Personal Access Token in Settings → Plugins Hub.", "GitHub Error")
            }
            val arr = JSONArray(resp.body?.string().orEmpty())
            if (arr.length() == 0) {
                return PluginExecutionOutcome(true, "Connected to GitHub, Sir, and no repositories were listed yet.", "GitHub Repos")
            }
            val repos = (0 until minOf(arr.length(), 5)).map { idx ->
                val r = arr.getJSONObject(idx)
                val full = r.optString("full_name")
                val stars = r.optInt("stargazers_count")
                val issues = r.optInt("open_issues_count")
                "$full ($stars stars, $issues open issues)"
            }
            PluginExecutionOutcome(true, "Your recently updated GitHub repositories, Sir: ${repos.joinToString(", ")}.", "GitHub Repos")
        }
    }

    private fun fetchTopGitHubRepo(token: String): String? = runCatching {
        val req = Request.Builder()
            .url("https://api.github.com/user/repos?sort=updated&per_page=1")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null
            else JSONArray(resp.body?.string().orEmpty()).optJSONObject(0)?.optString("full_name")?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    private fun createGitHubIssue(config: ConnectedPluginConfig, draft: PendingPluginActionDraft): PluginExecutionOutcome {
        val body = JSONObject().put("title", draft.subjectOrTitle).put("body", draft.bodyOrPayload)
        val req = Request.Builder()
            .url("https://api.github.com/repos/${draft.recipientOrTarget}/issues")
            .header("Authorization", "Bearer ${config.apiToken}")
            .header("Accept", "application/vnd.github+json")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) {
                val url = JSONObject(resp.body?.string().orEmpty()).optString("html_url")
                PluginExecutionOutcome(true, "Created GitHub issue \"${draft.subjectOrTitle}\" in ${draft.recipientOrTarget}${if (url.isNotBlank()) " ($url)" else ""}, Sir.", "GitHub Issue Created")
            } else {
                PluginExecutionOutcome(false, "GitHub refused creating issue (HTTP ${resp.code}).", "GitHub Error")
            }
        }
    }

    private fun executeGoogleCalendarPrompt(config: ConnectedPluginConfig, userPrompt: String, lower: String): PluginExecutionOutcome {
        val req = Request.Builder()
            .url("https://www.googleapis.com/calendar/v3/calendars/primary/events?maxResults=5&singleEvents=true&orderBy=startTime")
            .header("Authorization", "Bearer ${config.apiToken}")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                return PluginExecutionOutcome(false, "Google Calendar returned HTTP ${resp.code}, Sir.", "Calendar Error")
            }
            val items = JSONObject(resp.body?.string().orEmpty()).optJSONArray("items") ?: JSONArray()
            if (items.length() == 0) {
                return PluginExecutionOutcome(true, "Your Google Calendar has no upcoming events listed, Sir.", "Google Calendar")
            }
            val lines = (0 until minOf(items.length(), 4)).map { i ->
                val ev = items.getJSONObject(i)
                val summary = ev.optString("summary", "Event")
                val startObj = ev.optJSONObject("start")
                val time = startObj?.optString("dateTime")?.ifBlank { startObj.optString("date") } ?: ""
                "$summary ($time)"
            }
            PluginExecutionOutcome(true, "Your Google Calendar events, Sir: ${lines.joinToString(", ")}.", "Google Calendar")
        }
    }

    private fun executeGoogleDrivePrompt(config: ConnectedPluginConfig, userPrompt: String): PluginExecutionOutcome {
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?pageSize=5&fields=files(id,name,mimeType)")
            .header("Authorization", "Bearer ${config.apiToken}")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                return PluginExecutionOutcome(false, "Google Drive returned HTTP ${resp.code}, Sir.", "Google Drive Error")
            }
            val files = JSONObject(resp.body?.string().orEmpty()).optJSONArray("files") ?: JSONArray()
            val names = (0 until minOf(files.length(), 5)).map { files.getJSONObject(it).optString("name") }
            val reply = if (names.isEmpty()) "No recent Google Drive files found, Sir." else "Your recent Google Drive files, Sir: ${names.joinToString(", ")}."
            PluginExecutionOutcome(true, reply, "Google Drive")
        }
    }

    private fun executeNotionPrompt(config: ConnectedPluginConfig, userPrompt: String): PluginExecutionOutcome {
        val req = Request.Builder()
            .url("https://api.notion.com/v1/search")
            .header("Authorization", "Bearer ${config.apiToken}")
            .header("Notion-Version", "2022-06-28")
            .post(JSONObject().put("page_size", 5).toString().toRequestBody("application/json".toMediaType()))
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                return PluginExecutionOutcome(false, "Notion returned HTTP ${resp.code}, Sir.", "Notion Error")
            }
            val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results") ?: JSONArray()
            PluginExecutionOutcome(true, "Connected to your Notion workspace (${arr.length()} recent items synced), Sir.", "Notion Sync")
        }
    }

    private fun executeTodoistPrompt(config: ConnectedPluginConfig, userPrompt: String, lower: String): PluginExecutionOutcome {
        if (lower.contains("add ") || lower.contains("create ")) {
            val content = userPrompt.replace(Regex("^(?:please\\s+)?(?:add|create)\\s+(?:a\\s+)?(?:task\\s+(?:in|on)\\s+todoist\\s*)?", RegexOption.IGNORE_CASE), "").trim()
            val draft = PendingPluginActionDraft("todoist", "Todoist", "Add Todoist task", "Todoist", content, content)
            return PluginExecutionOutcome(true, "Ready to add Todoist task \"$content\", Sir. Confirm to create it.", "Todoist Draft", true, draft)
        }
        val req = Request.Builder()
            .url("https://api.todoist.com/rest/v2/tasks")
            .header("Authorization", "Bearer ${config.apiToken}")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return PluginExecutionOutcome(false, "Todoist returned HTTP ${resp.code}, Sir.", "Todoist Error")
            val arr = JSONArray(resp.body?.string().orEmpty())
            val tasks = (0 until minOf(arr.length(), 5)).map { arr.getJSONObject(it).optString("content") }
            val reply = if (tasks.isEmpty()) "Your Todoist task list is empty, Sir." else "Your active Todoist tasks, Sir: ${tasks.joinToString(", ")}."
            PluginExecutionOutcome(true, reply, "Todoist")
        }
    }

    private fun createTodoistTask(config: ConnectedPluginConfig, content: String): PluginExecutionOutcome {
        val req = Request.Builder()
            .url("https://api.todoist.com/rest/v2/tasks")
            .header("Authorization", "Bearer ${config.apiToken}")
            .post(JSONObject().put("content", content).toString().toRequestBody("application/json".toMediaType()))
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) PluginExecutionOutcome(true, "Added \"$content\" to Todoist, Sir.", "Todoist Task Added")
            else PluginExecutionOutcome(false, "Todoist returned HTTP ${resp.code}.", "Todoist Error")
        }
    }

    private fun executeSlackPrompt(config: ConnectedPluginConfig, userPrompt: String, lower: String): PluginExecutionOutcome {
        if (lower.contains("send ") || lower.contains("post ") || lower.contains("reply ")) {
            val draft = PendingPluginActionDraft("slack", "Slack", "Post to Slack", config.accountLabel.ifBlank { "#general" }, "Slack Message", userPrompt)
            return PluginExecutionOutcome(true, "Ready to post to Slack (${draft.recipientOrTarget}): \"$userPrompt\". Confirm to send, Sir.", "Slack Draft", true, draft)
        }
        val req = Request.Builder()
            .url("https://slack.com/api/conversations.list?limit=5")
            .header("Authorization", "Bearer ${config.apiToken}")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            val obj = JSONObject(resp.body?.string().orEmpty())
            if (resp.isSuccessful && obj.optBoolean("ok", false)) {
                val chans = obj.optJSONArray("channels") ?: JSONArray()
                val names = (0 until minOf(chans.length(), 5)).map { "#" + chans.getJSONObject(it).optString("name") }
                PluginExecutionOutcome(true, "Connected to Slack channels: ${names.joinToString(", ")}, Sir.", "Slack")
            } else {
                PluginExecutionOutcome(false, "Slack returned ${obj.optString("error", "HTTP ${resp.code}")}, Sir.", "Slack Error")
            }
        }
    }

    private fun postSlackMessage(config: ConnectedPluginConfig, draft: PendingPluginActionDraft): PluginExecutionOutcome {
        val channel = draft.recipientOrTarget.ifBlank { "general" }
        val payload = JSONObject().put("channel", channel).put("text", draft.bodyOrPayload)
        val req = Request.Builder()
            .url("https://slack.com/api/chat.postMessage")
            .header("Authorization", "Bearer ${config.apiToken}")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) PluginExecutionOutcome(true, "Posted your message to Slack, Sir.", "Slack Sent")
            else PluginExecutionOutcome(false, "Slack post failed (HTTP ${resp.code}).", "Slack Error")
        }
    }

    private fun executeTelegramBotPrompt(config: ConnectedPluginConfig, userPrompt: String, lower: String): PluginExecutionOutcome {
        val req = Request.Builder()
            .url("https://api.telegram.org/bot${config.apiToken}/getUpdates?limit=5")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return PluginExecutionOutcome(false, "Telegram Bot returned HTTP ${resp.code}, Sir.", "Telegram Error")
            val results = JSONObject(resp.body?.string().orEmpty()).optJSONArray("result") ?: JSONArray()
            PluginExecutionOutcome(true, "Checked your Telegram Bot (${results.length()} recent update(s)), Sir.", "Telegram Bot")
        }
    }

    private fun sendTelegramMessage(config: ConnectedPluginConfig, chatId: String, text: String): PluginExecutionOutcome {
        val req = Request.Builder()
            .url("https://api.telegram.org/bot${config.apiToken}/sendMessage")
            .post(JSONObject().put("chat_id", chatId).put("text", text).toString().toRequestBody("application/json".toMediaType()))
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) PluginExecutionOutcome(true, "Sent message via Telegram Bot, Sir.", "Telegram Sent")
            else PluginExecutionOutcome(false, "Telegram Bot send failed (HTTP ${resp.code}).", "Telegram Error")
        }
    }

    private fun executeOpenWeatherPrompt(config: ConnectedPluginConfig, userPrompt: String): PluginExecutionOutcome {
        val city = Regex("\\b(?:in|for)\\s+([A-Za-z\\s]{2,28})$", RegexOption.IGNORE_CASE).find(userPrompt)?.groupValues?.get(1)?.trim()
            ?: config.accountLabel.ifBlank { "London" }
        val req = Request.Builder()
            .url("https://api.openweathermap.org/data/2.5/weather?q=${URLEncoder.encode(city, "UTF-8")}&units=metric&appid=${config.apiToken}")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return PluginExecutionOutcome(false, "OpenWeather returned HTTP ${resp.code} for $city, Sir.", "Weather Error")
            val json = JSONObject(resp.body?.string().orEmpty())
            val temp = json.optJSONObject("main")?.optDouble("temp")
            val desc = json.optJSONArray("weather")?.optJSONObject(0)?.optString("description").orEmpty()
            PluginExecutionOutcome(true, "Live weather in $city, Sir: $desc, ${temp?.let { "$it°C" } ?: ""}.", "OpenWeather")
        }
    }

    private fun executeWikipediaPrompt(userPrompt: String): PluginExecutionOutcome {
        val topic = userPrompt
            .replace(Regex("^(?:please\\s+)?(?:check|search|look\\s+up|ask|use)\\s+(?:wikipedia\\s+(?:for|about)?\\s*)?", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { "Artificial intelligence" }
        val slug = URLEncoder.encode(topic.replace(' ', '_'), "UTF-8")
        val req = Request.Builder()
            .url("https://en.wikipedia.org/api/rest_v1/page/summary/$slug")
            .header("User-Agent", "ZYRAX-Android/1.0")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                return PluginExecutionOutcome(false, "Wikipedia didn't have an exact match for \"$topic\", Rocky.", "Wikipedia")
            }
            val json = JSONObject(resp.body?.string().orEmpty())
            val title = json.optString("title", topic)
            val extract = json.optString("extract").take(420)
            PluginExecutionOutcome(true, "$title: $extract", "Wikipedia")
        }
    }

    private fun executeHackerNewsPrompt(): PluginExecutionOutcome {
        val req = Request.Builder().url("https://hacker-news.firebaseio.com/v0/topstories.json").build()
        val ids = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return PluginExecutionOutcome(false, "Hacker News returned HTTP ${resp.code}.", "Hacker News")
            JSONArray(resp.body?.string().orEmpty())
        }
        val titles = mutableListOf<String>()
        for (i in 0 until minOf(ids.length(), 4)) {
            val id = ids.optLong(i)
            val itemReq = Request.Builder().url("https://hacker-news.firebaseio.com/v0/item/$id.json").build()
            httpClient.newCall(itemReq).execute().use { r ->
                if (r.isSuccessful) {
                    val t = JSONObject(r.body?.string().orEmpty()).optString("title")
                    if (t.isNotBlank()) titles.add(t)
                }
            }
        }
        val msg = if (titles.isEmpty()) "No Hacker News headlines loaded right now."
        else "Top Hacker News stories right now, Rocky: ${titles.joinToString("; ")}."
        return PluginExecutionOutcome(true, msg, "Hacker News")
    }

    private fun executeCoinGeckoPrompt(userPrompt: String, lower: String): PluginExecutionOutcome {
        val coinId = when {
            lower.contains("ethereum") || lower.contains("eth") -> "ethereum"
            lower.contains("solana") || lower.contains("sol") -> "solana"
            lower.contains("ripple") || lower.contains("xrp") -> "ripple"
            lower.contains("doge") -> "dogecoin"
            lower.contains("cardano") || lower.contains("ada") -> "cardano"
            else -> "bitcoin"
        }
        val req = Request.Builder()
            .url("https://api.coingecko.com/api/v3/simple/price?ids=$coinId&vs_currencies=usd&include_24hr_change=true")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return PluginExecutionOutcome(false, "CoinGecko returned HTTP ${resp.code}.", "CoinGecko")
            val obj = JSONObject(resp.body?.string().orEmpty()).optJSONObject(coinId)
                ?: return PluginExecutionOutcome(false, "No price returned for $coinId.", "CoinGecko")
            val price = obj.optDouble("usd")
            val change = obj.optDouble("usd_24h_change", 0.0)
            val dir = if (change >= 0) "up" else "down"
            PluginExecutionOutcome(
                true,
                "${coinId.replaceFirstChar { it.uppercase() }} is at $${String.format(Locale.US, "%,.2f", price)} ($dir ${String.format(Locale.US, "%.2f", kotlin.math.abs(change))}% in 24h).",
                "CoinGecko"
            )
        }
    }

    private fun executeOpenMeteoPrompt(userPrompt: String): PluginExecutionOutcome {
        val city = Regex("\\b(?:in|for)\\s+([A-Za-z\\s]{2,28})$", RegexOption.IGNORE_CASE).find(userPrompt)?.groupValues?.get(1)?.trim()
            ?: "Nairobi"
        val geoReq = Request.Builder()
            .url("https://geocoding-api.open-meteo.com/v1/search?name=${URLEncoder.encode(city, "UTF-8")}&count=1")
            .build()
        val (lat, lon, resolvedName) = httpClient.newCall(geoReq).execute().use { resp ->
            if (!resp.isSuccessful) return PluginExecutionOutcome(false, "Couldn't find weather location for $city.", "Open-Meteo")
            val first = JSONObject(resp.body?.string().orEmpty()).optJSONArray("results")?.optJSONObject(0)
                ?: return PluginExecutionOutcome(false, "Couldn't find $city on Open-Meteo.", "Open-Meteo")
            Triple(first.optDouble("latitude"), first.optDouble("longitude"), first.optString("name", city))
        }
        val wxReq = Request.Builder()
            .url("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current_weather=true")
            .build()
        return httpClient.newCall(wxReq).execute().use { resp ->
            if (!resp.isSuccessful) return PluginExecutionOutcome(false, "Open-Meteo returned HTTP ${resp.code}.", "Open-Meteo")
            val cw = JSONObject(resp.body?.string().orEmpty()).optJSONObject("current_weather")
            val temp = cw?.optDouble("temperature")
            val wind = cw?.optDouble("windspeed")
            PluginExecutionOutcome(true, "Live weather in $resolvedName: ${temp?.let { "$it°C" } ?: "clear"}, wind ${wind?.let { "$it km/h" } ?: "calm"}.", "Open-Meteo")
        }
    }

    private fun executeArxivPrompt(userPrompt: String): PluginExecutionOutcome {
        val query = userPrompt
            .replace(Regex("^(?:please\\s+)?(?:search|find|check|fetch)\\s+(?:arxiv\\s+(?:for|about)?\\s*)?", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { "artificial intelligence" }
        val req = Request.Builder()
            .url("https://export.arxiv.org/api/query?search_query=all:${URLEncoder.encode(query, "UTF-8")}&start=0&max_results=3")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return PluginExecutionOutcome(false, "arXiv returned HTTP ${resp.code}.", "arXiv")
            val xml = resp.body?.string().orEmpty()
            val titles = Regex("<entry>[\\s\\S]*?<title>([\\s\\S]*?)</title>").findAll(xml)
                .map { it.groupValues[1].replace(Regex("\\s+"), " ").trim() }
                .take(3)
                .toList()
            val msg = if (titles.isEmpty()) "No arXiv papers found for \"$query\"."
            else "Latest arXiv papers on $query: ${titles.joinToString("; ")}."
            PluginExecutionOutcome(true, msg, "arXiv")
        }
    }

    private fun executeRestCountriesPrompt(userPrompt: String): PluginExecutionOutcome {
        val country = userPrompt
            .replace(Regex("^(?:please\\s+)?(?:check|search|tell me about|country info for)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { "Kenya" }
        val req = Request.Builder()
            .url("https://restcountries.com/v3.1/name/${URLEncoder.encode(country, "UTF-8")}?fields=name,capital,population,region")
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return PluginExecutionOutcome(false, "No country match found for $country.", "World Countries")
            val first = JSONArray(resp.body?.string().orEmpty()).optJSONObject(0)
                ?: return PluginExecutionOutcome(false, "No country data for $country.", "World Countries")
            val name = first.optJSONObject("name")?.optString("common", country) ?: country
            val capital = first.optJSONArray("capital")?.optString(0) ?: "unknown capital"
            val region = first.optString("region", "")
            val pop = first.optLong("population", 0L)
            PluginExecutionOutcome(true, "$name is in $region, capital $capital, population about ${String.format(Locale.US, "%,d", pop)}.", "World Countries")
        }
    }

    private fun executeNasaApodPrompt(): PluginExecutionOutcome {
        val req = Request.Builder().url("https://api.nasa.gov/planetary/apod?api_key=DEMO_KEY").build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return PluginExecutionOutcome(false, "NASA APOD returned HTTP ${resp.code}.", "NASA")
            val obj = JSONObject(resp.body?.string().orEmpty())
            val title = obj.optString("title", "Astronomy Picture")
            val exp = obj.optString("explanation").take(360)
            PluginExecutionOutcome(true, "Today's NASA feature — $title: $exp", "NASA Space")
        }
    }

    private fun executeWebhookPostPrompt(
        plugin: PluginDefinition,
        config: ConnectedPluginConfig,
        userPrompt: String,
        isDiscord: Boolean
    ): PluginExecutionOutcome {
        val draft = PendingPluginActionDraft(
            pluginId = plugin.id,
            pluginName = plugin.name,
            actionSummary = "Trigger ${plugin.name} webhook",
            recipientOrTarget = config.endpointUrl,
            subjectOrTitle = plugin.name,
            bodyOrPayload = userPrompt
        )
        return PluginExecutionOutcome(
            true,
            "Ready to trigger ${plugin.name} with \"$userPrompt\", Sir. Say \"Confirm\" to send.",
            "${plugin.name} Draft",
            requiresConfirmation = true,
            pendingDraft = draft
        )
    }

    private fun postWebhookJson(url: String, json: JSONObject, pluginName: String): PluginExecutionOutcome {
        if (url.isBlank()) return PluginExecutionOutcome(false, "$pluginName webhook URL is empty.", "$pluginName Error")
        val req = Request.Builder().url(url).post(json.toString().toRequestBody("application/json".toMediaType())).build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) PluginExecutionOutcome(true, "Triggered $pluginName successfully, Sir.", "$pluginName Sent")
            else PluginExecutionOutcome(false, "$pluginName returned HTTP ${resp.code}.", "$pluginName Error")
        }
    }

    private fun executeGenericHttpPlugin(
        plugin: PluginDefinition,
        config: ConnectedPluginConfig,
        userPrompt: String,
        lower: String
    ): PluginExecutionOutcome {
        val endpoint = config.endpointUrl.ifBlank { plugin.defaultEndpointUrl }
        if (endpoint.isBlank()) {
            return PluginExecutionOutcome(
                false,
                "${plugin.name} is saved, Sir, but needs an API Endpoint or Webhook URL to execute directly. Open Settings → Plugins Hub → ${plugin.name} to add its URL.",
                "${plugin.name} URL Needed"
            )
        }
        val effectiveMethod = config.httpMethod.ifBlank { plugin.defaultHttpMethod }.uppercase(Locale.US)
        val isWriteMethod = effectiveMethod in setOf("PUT", "PATCH", "DELETE") ||
            plugin.authType == PluginAuthType.WEBHOOK_URL ||
            Regex("\\b(send|post|create|trigger|delete|reply|place|submit|execute order|modify)\\b").containsMatchIn(lower)
        if (isWriteMethod && !plugin.isCustom) {
            val draft = PendingPluginActionDraft(plugin.id, plugin.name, "Run ${plugin.name}", endpoint, userPrompt.take(60), userPrompt)
            return PluginExecutionOutcome(true, "Ready to run that ${plugin.name} action, Sir. Confirm to execute.", "${plugin.name} Draft", true, draft)
        }
        val req = buildConfiguredRequest(
            url = endpoint,
            method = effectiveMethod,
            config = config,
            plugin = plugin,
            promptPayload = userPrompt
        )
        return httpClient.newCall(req).execute().use { resp ->
            val snippet = resp.body?.string().orEmpty().replace(Regex("\\s+"), " ").take(420)
            if (resp.isSuccessful) {
                PluginExecutionOutcome(
                    true,
                    "${plugin.name} (${effectiveMethod}) responded, Sir: ${snippet.ifBlank { "HTTP ${resp.code} OK" }}",
                    plugin.name
                )
            } else {
                PluginExecutionOutcome(false, "${plugin.name} returned HTTP ${resp.code}, Sir${if (snippet.isNotBlank()) ": $snippet" else "."}", "${plugin.name} Error")
            }
        }
    }

    private fun executeGenericPost(config: ConnectedPluginConfig, pluginName: String, bodyText: String): PluginExecutionOutcome {
        val endpoint = config.endpointUrl
        if (endpoint.isBlank()) return PluginExecutionOutcome(false, "Missing endpoint URL for $pluginName.", "$pluginName Error")
        val method = config.httpMethod.uppercase(Locale.US).takeIf { it in setOf("POST", "PUT", "PATCH", "DELETE") } ?: "POST"
        val req = buildConfiguredRequest(
            url = endpoint,
            method = method,
            config = config,
            plugin = null,
            promptPayload = bodyText
        )
        return httpClient.newCall(req).execute().use { resp ->
            val snippet = resp.body?.string().orEmpty().take(300)
            if (resp.isSuccessful) PluginExecutionOutcome(true, "Executed $pluginName ($method) action, Sir${if (snippet.isNotBlank()) ": $snippet" else "."}", pluginName)
            else PluginExecutionOutcome(false, "$pluginName returned HTTP ${resp.code}.", "$pluginName Error")
        }
    }

    internal fun buildConfiguredRequest(
        url: String,
        method: String,
        config: ConnectedPluginConfig,
        plugin: PluginDefinition?,
        promptPayload: String
    ): Request {
        val normalizedMethod = method.trim().uppercase(Locale.US).ifBlank { "GET" }
        val cleanEndpoint = interpolateEndpointUrl(url, promptPayload, normalizedMethod)
        val builder = Request.Builder().url(cleanEndpoint)

        val headerName = config.authHeaderName.ifBlank { plugin?.defaultAuthHeaderName ?: "Authorization" }
        val prefix = config.authPrefix.ifBlank { "" }
        if (config.apiToken.isNotBlank()) {
            val authValue = if (prefix.isNotBlank()) "$prefix ${config.apiToken}" else config.apiToken
            builder.header(headerName, authValue)
        }

        if (config.customHeadersJson.isNotBlank()) {
            val parsedMap = runCatching {
                val out = linkedMapOf<String, String>()
                val headersObj = JSONObject(config.customHeadersJson)
                val keys = headersObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val valStr = headersObj.optString(key)
                    if (key.isNotBlank() && valStr.isNotBlank()) {
                        out[key.trim()] = valStr
                    }
                }
                out.toMap()
            }.getOrElse {
                parseFlatHeadersJsonFallback(config.customHeadersJson)
            }
            parsedMap.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) {
                    builder.header(k, v)
                }
            }
        }

        when (normalizedMethod) {
            "GET", "HEAD" -> builder.method(normalizedMethod, null)
            "DELETE" -> {
                val rawBody = buildBodyPayload(config, plugin, promptPayload)
                if (rawBody.isBlank()) builder.delete() else builder.delete(rawBody.toRequestBody("application/json".toMediaType()))
            }
            else -> {
                val rawBody = buildBodyPayload(config, plugin, promptPayload)
                    .ifBlank { """{"prompt":"${escapeJsonString(promptPayload)}","source":"ZYRAX"}""" }
                builder.method(normalizedMethod, rawBody.toRequestBody("application/json".toMediaType()))
            }
        }
        return builder.build()
    }

    internal fun interpolateEndpointUrl(url: String, promptPayload: String, method: String): String {
        val encoded = URLEncoder.encode(promptPayload, "UTF-8")
        if (url.contains("{{prompt}}") || url.contains("{{query}}")) {
            return url
                .replace("{{prompt}}", encoded)
                .replace("{{query}}", encoded)
        }
        return if (method == "GET" && promptPayload != "ping" && !url.contains("query=") && !url.contains("q=") && promptPayload.isNotBlank()) {
            val sep = if ("?" in url) "&" else "?"
            "${url}${sep}query=$encoded"
        } else {
            url
        }
    }

    internal fun buildBodyPayload(
        config: ConnectedPluginConfig,
        plugin: PluginDefinition?,
        promptPayload: String
    ): String {
        val template = config.bodyTemplate.ifBlank { plugin?.defaultBodyTemplate ?: "" }.trim()
        val escapedPrompt = escapeJsonString(promptPayload)
        if (template.isBlank()) {
            return """{"prompt":"$escapedPrompt","source":"ZYRAX"}"""
        }
        return template
            .replace("{{prompt}}", escapedPrompt)
            .replace("{{input}}", escapedPrompt)
            .replace("{{query}}", escapedPrompt)
    }

    private fun escapeJsonString(raw: String): String = buildString(raw.length + 8) {
        raw.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (ch.code < 0x20) {
                    append("\\u%04x".format(ch.code))
                } else {
                    append(ch)
                }
            }
        }
    }

    private fun parseFlatHeadersJsonFallback(rawJson: String): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val pairRegex = Regex(""""((?:\\.|[^"\\])+)"\s*:\s*"((?:\\.|[^"\\])*)"""")
        pairRegex.findAll(rawJson).forEach { match ->
            val key = match.groupValues[1].replace("\\\"", "\"").trim()
            val value = match.groupValues[2].replace("\\\"", "\"").trim()
            if (key.isNotBlank() && value.isNotBlank()) {
                out[key] = value
            }
        }
        return out
    }
}
