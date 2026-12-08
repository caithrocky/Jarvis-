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
            if (config.apiToken.isBlank() && config.endpointUrl.isBlank()) {
                return@withContext false to "Enter a token or endpoint URL first."
            }
            runCatching {
                when (plugin.id) {
                    "gmail" -> {
                        val req = Request.Builder()
                            .url("https://gmail.googleapis.com/gmail/v1/users/me/profile")
                            .header("Authorization", "Bearer ${config.apiToken}")
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) {
                                val email = JSONObject(resp.body?.string().orEmpty()).optString("emailAddress")
                                true to "Connected to Gmail${if (email.isNotBlank()) " ($email)" else ""}"
                            } else {
                                false to "Gmail HTTP ${resp.code} — check OAuth token & gmail.readonly / gmail.send scope"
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
                            if (resp.isSuccessful) {
                                val login = JSONObject(resp.body?.string().orEmpty()).optString("login")
                                true to "Connected to GitHub${if (login.isNotBlank()) " (@$login)" else ""}"
                            } else {
                                false to "GitHub HTTP ${resp.code} — check Personal Access Token"
                            }
                        }
                    }
                    "telegram_bot" -> {
                        val req = Request.Builder()
                            .url("https://api.telegram.org/bot${config.apiToken}/getMe")
                            .build()
                        httpClient.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) {
                                val user = JSONObject(resp.body?.string().orEmpty())
                                    .optJSONObject("result")?.optString("username").orEmpty()
                                true to "Connected to Telegram Bot${if (user.isNotBlank()) " (@$user)" else ""}"
                            } else {
                                false to "Telegram Bot HTTP ${resp.code}"
                            }
                        }
                    }
                    else -> {
                        val endpoint = config.endpointUrl.ifBlank { plugin.defaultEndpointUrl }
                        if (endpoint.isBlank()) {
                            true to "Saved ${plugin.name} credentials securely in Keystore."
                        } else {
                            val req = Request.Builder().url(endpoint).apply {
                                if (config.apiToken.isNotBlank()) header("Authorization", "Bearer ${config.apiToken}")
                            }.build()
                            httpClient.newCall(req).execute().use { resp ->
                                if (resp.isSuccessful || resp.code in listOf(401, 405)) {
                                    true to "${plugin.name} saved (HTTP ${resp.code})."
                                } else {
                                    true to "${plugin.name} saved (Endpoint returned HTTP ${resp.code})."
                                }
                            }
                        }
                    }
                }
            }.getOrElse {
                true to "Saved ${plugin.name} credentials securely (offline verify skipped: ${it.message})."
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
        val isWrite = plugin.authType == PluginAuthType.WEBHOOK_URL ||
            Regex("\\b(send|post|create|trigger|run|update|delete|reply)\\b").containsMatchIn(lower)
        if (isWrite) {
            val draft = PendingPluginActionDraft(plugin.id, plugin.name, "Run ${plugin.name}", endpoint, userPrompt.take(60), userPrompt)
            return PluginExecutionOutcome(true, "Ready to run that ${plugin.name} action, Sir. Confirm to execute.", "${plugin.name} Draft", true, draft)
        }
        val req = Request.Builder().url(endpoint).apply {
            if (config.apiToken.isNotBlank()) header("Authorization", "Bearer ${config.apiToken}")
        }.build()
        return httpClient.newCall(req).execute().use { resp ->
            val snippet = resp.body?.string().orEmpty().take(360)
            if (resp.isSuccessful) {
                PluginExecutionOutcome(true, "${plugin.name} responded, Sir: ${snippet.ifBlank { "HTTP ${resp.code} OK" }}", plugin.name)
            } else {
                PluginExecutionOutcome(false, "${plugin.name} returned HTTP ${resp.code}, Sir.", "${plugin.name} Error")
            }
        }
    }

    private fun executeGenericPost(config: ConnectedPluginConfig, pluginName: String, bodyText: String): PluginExecutionOutcome {
        val endpoint = config.endpointUrl
        if (endpoint.isBlank()) return PluginExecutionOutcome(false, "Missing endpoint URL for $pluginName.", "$pluginName Error")
        val json = JSONObject().put("prompt", bodyText).put("source", "ZYRAX")
        val req = Request.Builder().url(endpoint).apply {
            if (config.apiToken.isNotBlank()) header("Authorization", "Bearer ${config.apiToken}")
        }.post(json.toString().toRequestBody("application/json".toMediaType())).build()
        return httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) PluginExecutionOutcome(true, "Executed $pluginName action, Sir.", pluginName)
            else PluginExecutionOutcome(false, "$pluginName returned HTTP ${resp.code}.", "$pluginName Error")
        }
    }
}
