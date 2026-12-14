package com.example.plugins

import com.example.security.SecureCredentialStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class PluginRepository(
    private val credentialStore: SecureCredentialStore
) {
    private val _customPlugins = MutableStateFlow(loadCustomPlugins())
    val customPlugins: StateFlow<List<PluginDefinition>> = _customPlugins.asStateFlow()

    private val _connectedPlugins = MutableStateFlow(loadConnectedConfigs())
    val connectedPlugins: StateFlow<Map<String, ConnectedPluginConfig>> = _connectedPlugins.asStateFlow()

    private val _allPlugins = MutableStateFlow(mergeCatalog(_customPlugins.value))
    val allPlugins: StateFlow<List<PluginDefinition>> = _allPlugins.asStateFlow()

    fun isConnected(pluginId: String): Boolean {
        val cfg = _connectedPlugins.value[pluginId] ?: return false
        if (!cfg.enabled) return false
        return when (cfg.connectionMode) {
            PluginConnectionMode.INSTANT_PUBLIC,
            PluginConnectionMode.APP_BRIDGE -> true
            else -> cfg.apiToken.isNotBlank() || cfg.endpointUrl.isNotBlank()
        }
    }

    fun getConnection(pluginId: String): ConnectedPluginConfig? = _connectedPlugins.value[pluginId]

    fun findPluginById(pluginId: String): PluginDefinition? =
        _allPlugins.value.firstOrNull { it.id == pluginId }

    fun quickConnectPlugin(
        plugin: PluginDefinition,
        mode: PluginConnectionMode = plugin.connectionMode,
        accountLabel: String = ""
    ): ConnectedPluginConfig {
        val label = accountLabel.trim().ifBlank {
            when (mode) {
                PluginConnectionMode.INSTANT_PUBLIC -> "Instant Public API"
                PluginConnectionMode.APP_BRIDGE -> "Phone App Bridge"
                else -> plugin.name
            }
        }
        val cfg = ConnectedPluginConfig(
            pluginId = plugin.id,
            accountLabel = label,
            apiToken = "",
            endpointUrl = plugin.defaultEndpointUrl,
            httpMethod = plugin.defaultHttpMethod,
            authHeaderName = plugin.defaultAuthHeaderName,
            authPrefix = plugin.defaultAuthPrefix,
            bodyTemplate = plugin.defaultBodyTemplate,
            connectionMode = mode,
            enabled = true
        )
        saveConnection(cfg)
        return cfg
    }

    fun saveConnection(config: ConnectedPluginConfig) {
        val updated = _connectedPlugins.value.toMutableMap()
        updated[config.pluginId] = config.copy(
            accountLabel = config.accountLabel.trim(),
            apiToken = config.apiToken.trim(),
            endpointUrl = config.endpointUrl.trim(),
            secondarySecret = config.secondarySecret.trim(),
            httpMethod = config.httpMethod.trim().uppercase().ifBlank { "GET" },
            authHeaderName = config.authHeaderName.trim().ifBlank { "Authorization" },
            authPrefix = config.authPrefix.trim(),
            customHeadersJson = config.customHeadersJson.trim(),
            bodyTemplate = config.bodyTemplate.trim(),
            connectedAtMs = System.currentTimeMillis(),
            enabled = true
        )
        persistConnectedConfigs(updated)
        _connectedPlugins.value = updated
    }

    fun disconnectPlugin(pluginId: String) {
        val updated = _connectedPlugins.value.toMutableMap()
        updated.remove(pluginId)
        persistConnectedConfigs(updated)
        _connectedPlugins.value = updated
    }

    fun addCustomPlugin(
        name: String,
        description: String,
        endpointUrl: String,
        apiToken: String,
        accountLabel: String = "",
        authType: PluginAuthType = PluginAuthType.API_ENDPOINT_AND_KEY,
        httpMethod: String = "POST",
        authHeaderName: String = "Authorization",
        authPrefix: String = "Bearer",
        customHeadersJson: String = "",
        bodyTemplate: String = """{"prompt":"{{prompt}}","source":"ZYRAX"}"""
    ): PluginDefinition {
        val cleanName = name.trim().ifBlank { "Private API Endpoint" }
        val cleanId = "custom_" + cleanName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_') +
            "_" + UUID.randomUUID().toString().take(4)
        val normalizedMethod = httpMethod.trim().uppercase().ifBlank { "POST" }
        val normalizedHeader = authHeaderName.trim().ifBlank { "Authorization" }
        val newPlugin = PluginDefinition(
            id = cleanId,
            name = cleanName,
            category = PluginCategory.CUSTOM,
            description = description.trim().ifBlank { "Private proprietary API ($normalizedMethod $endpointUrl)" },
            capabilities = listOf("Query $cleanName ($normalizedMethod)", "Send structured payload to $cleanName"),
            triggerKeywords = listOf(cleanName.lowercase(), cleanId),
            authType = authType,
            docsUrl = endpointUrl.trim().ifBlank { "https://modelcontextprotocol.io" },
            defaultEndpointUrl = endpointUrl.trim(),
            supportsRead = true,
            supportsWrite = true,
            isCustom = true,
            defaultHttpMethod = normalizedMethod,
            defaultAuthHeaderName = normalizedHeader,
            defaultAuthPrefix = authPrefix.trim(),
            defaultBodyTemplate = bodyTemplate.trim()
        )
        val updatedCustom = _customPlugins.value + newPlugin
        persistCustomPlugins(updatedCustom)
        _customPlugins.value = updatedCustom
        _allPlugins.value = mergeCatalog(updatedCustom)

        if (apiToken.isNotBlank() || endpointUrl.isNotBlank()) {
            saveConnection(
                ConnectedPluginConfig(
                    pluginId = cleanId,
                    accountLabel = accountLabel.ifBlank { cleanName },
                    apiToken = apiToken,
                    endpointUrl = endpointUrl,
                    httpMethod = normalizedMethod,
                    authHeaderName = normalizedHeader,
                    authPrefix = authPrefix.trim(),
                    customHeadersJson = customHeadersJson.trim(),
                    bodyTemplate = bodyTemplate.trim()
                )
            )
        }
        return newPlugin
    }

    fun removeCustomPlugin(pluginId: String) {
        disconnectPlugin(pluginId)
        val updatedCustom = _customPlugins.value.filterNot { it.id == pluginId }
        persistCustomPlugins(updatedCustom)
        _customPlugins.value = updatedCustom
        _allPlugins.value = mergeCatalog(updatedCustom)
    }

    private fun mergeCatalog(custom: List<PluginDefinition>): List<PluginDefinition> =
        custom + PluginCatalog.builtInPlugins

    private fun loadConnectedConfigs(): Map<String, ConnectedPluginConfig> {
        val raw = credentialStore.getDecrypted(KEY_CONNECTED_PLUGINS_JSON) ?: return emptyMap()
        return runCatching {
            val arr = JSONArray(raw)
            val map = linkedMapOf<String, ConnectedPluginConfig>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("pluginId").trim()
                if (id.isBlank()) continue
                val modeName = obj.optString("connectionMode")
                val mode = PluginConnectionMode.entries.firstOrNull { it.name == modeName }
                    ?: PluginConnectionMode.TOKEN_OR_KEY
                map[id] = ConnectedPluginConfig(
                    pluginId = id,
                    accountLabel = obj.optString("accountLabel"),
                    apiToken = obj.optString("apiToken"),
                    endpointUrl = obj.optString("endpointUrl"),
                    secondarySecret = obj.optString("secondarySecret"),
                    httpMethod = obj.optString("httpMethod", "GET").ifBlank { "GET" },
                    authHeaderName = obj.optString("authHeaderName", "Authorization").ifBlank { "Authorization" },
                    authPrefix = obj.optString("authPrefix", "Bearer"),
                    customHeadersJson = obj.optString("customHeadersJson", ""),
                    bodyTemplate = obj.optString("bodyTemplate", ""),
                    connectedAtMs = obj.optLong("connectedAtMs", System.currentTimeMillis()),
                    connectionMode = mode,
                    enabled = obj.optBoolean("enabled", true)
                )
            }
            map
        }.getOrDefault(emptyMap())
    }

    private fun persistConnectedConfigs(configs: Map<String, ConnectedPluginConfig>) {
        val arr = JSONArray()
        configs.values.forEach { c ->
            arr.put(
                JSONObject().apply {
                    put("pluginId", c.pluginId)
                    put("accountLabel", c.accountLabel)
                    put("apiToken", c.apiToken)
                    put("endpointUrl", c.endpointUrl)
                    put("secondarySecret", c.secondarySecret)
                    put("httpMethod", c.httpMethod)
                    put("authHeaderName", c.authHeaderName)
                    put("authPrefix", c.authPrefix)
                    put("customHeadersJson", c.customHeadersJson)
                    put("bodyTemplate", c.bodyTemplate)
                    put("connectedAtMs", c.connectedAtMs)
                    put("connectionMode", c.connectionMode.name)
                    put("enabled", c.enabled)
                }
            )
        }
        credentialStore.putEncrypted(KEY_CONNECTED_PLUGINS_JSON, arr.toString())
    }

    private fun loadCustomPlugins(): List<PluginDefinition> {
        val raw = credentialStore.getDecrypted(KEY_CUSTOM_PLUGINS_JSON) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    val name = obj.optString("name").trim()
                    if (id.isBlank() || name.isBlank()) continue
                    val authName = obj.optString("authType")
                    val auth = PluginAuthType.entries.firstOrNull { it.name == authName }
                        ?: PluginAuthType.API_ENDPOINT_AND_KEY
                    add(
                        PluginDefinition(
                            id = id,
                            name = name,
                            category = PluginCategory.CUSTOM,
                            description = obj.optString("description"),
                            capabilities = listOf("Query $name", "Automate $name actions"),
                            triggerKeywords = listOf(name.lowercase(), id),
                            authType = auth,
                            docsUrl = obj.optString("docsUrl"),
                            defaultEndpointUrl = obj.optString("defaultEndpointUrl"),
                            supportsRead = true,
                            supportsWrite = true,
                            isCustom = true,
                            defaultHttpMethod = obj.optString("defaultHttpMethod", "POST").ifBlank { "POST" },
                            defaultAuthHeaderName = obj.optString("defaultAuthHeaderName", "Authorization").ifBlank { "Authorization" },
                            defaultAuthPrefix = obj.optString("defaultAuthPrefix", "Bearer"),
                            defaultBodyTemplate = obj.optString("defaultBodyTemplate", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistCustomPlugins(plugins: List<PluginDefinition>) {
        val arr = JSONArray()
        plugins.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("description", p.description)
                    put("authType", p.authType.name)
                    put("docsUrl", p.docsUrl)
                    put("defaultEndpointUrl", p.defaultEndpointUrl)
                    put("defaultHttpMethod", p.defaultHttpMethod)
                    put("defaultAuthHeaderName", p.defaultAuthHeaderName)
                    put("defaultAuthPrefix", p.defaultAuthPrefix)
                    put("defaultBodyTemplate", p.defaultBodyTemplate)
                }
            )
        }
        credentialStore.putEncrypted(KEY_CUSTOM_PLUGINS_JSON, arr.toString())
    }

    companion object {
        private const val KEY_CONNECTED_PLUGINS_JSON = "zyrax_connected_plugins_json"
        private const val KEY_CUSTOM_PLUGINS_JSON = "zyrax_custom_plugins_json"
    }
}
