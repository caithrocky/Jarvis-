package com.example.plugins

enum class PluginCategory(val label: String) {
    ALL("All"),
    CONNECTED("Connected"),
    GOOGLE_WORKSPACE("Google & Email"),
    DEVOPS_CODE("Code & DevOps"),
    MESSAGING("Messaging"),
    AI_AND_MCP("AI, Search & MCP"),
    SOCIAL_CREATOR("Social & Media"),
    PRODUCTIVITY("Productivity"),
    FINANCE_TRADING("Finance & Trading"),
    SMART_HOME_AUTO("Smart Home & Auto"),
    COMMERCE_TRAVEL("Commerce & Travel"),
    CUSTOM("Custom Plugins")
}

enum class PluginAuthType(
    val credentialLabel: String,
    val credentialHint: String,
    val requiresEndpoint: Boolean = false
) {
    OAUTH_BEARER("OAuth2 Access Token", "ya29... or Bearer access token"),
    API_TOKEN("Personal Access Token / API Key", "Token or API key"),
    BOT_TOKEN("Bot / App Token", "Bot token (e.g. 123456:ABC...)"),
    WEBHOOK_URL("Webhook URL", "https://...", requiresEndpoint = true),
    API_ENDPOINT_AND_KEY("Server / API Endpoint URL + Token", "Bearer token or API key", requiresEndpoint = true)
}

data class PluginDefinition(
    val id: String,
    val name: String,
    val category: PluginCategory,
    val description: String,
    val capabilities: List<String>,
    val triggerKeywords: List<String>,
    val authType: PluginAuthType,
    val docsUrl: String,
    val defaultEndpointUrl: String = "",
    val supportsRead: Boolean = true,
    val supportsWrite: Boolean = true,
    val isCustom: Boolean = false,
    val defaultHttpMethod: String = "GET",
    val defaultAuthHeaderName: String = "Authorization",
    val defaultAuthPrefix: String = "Bearer",
    val defaultBodyTemplate: String = ""
)

data class ConnectedPluginConfig(
    val pluginId: String,
    val accountLabel: String = "",
    val apiToken: String = "",
    val endpointUrl: String = "",
    val secondarySecret: String = "",
    val httpMethod: String = "GET",
    val authHeaderName: String = "Authorization",
    val authPrefix: String = "Bearer",
    val customHeadersJson: String = "",
    val bodyTemplate: String = "",
    val connectedAtMs: Long = System.currentTimeMillis()
)

data class PluginExecutionOutcome(
    val success: Boolean,
    val replyText: String,
    val actionLabel: String,
    val requiresConfirmation: Boolean = false,
    val pendingDraft: PendingPluginActionDraft? = null
)

data class PendingPluginActionDraft(
    val pluginId: String,
    val pluginName: String,
    val actionSummary: String,
    val recipientOrTarget: String,
    val subjectOrTitle: String,
    val bodyOrPayload: String,
    val createdAtMs: Long = System.currentTimeMillis()
)
