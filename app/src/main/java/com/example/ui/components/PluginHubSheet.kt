package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.plugins.ConnectedPluginConfig
import com.example.plugins.PluginAuthType
import com.example.plugins.PluginCatalog
import com.example.plugins.PluginCategory
import com.example.plugins.PluginDefinition
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LocalJarvisColors
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.ObsidianBlack
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.WarningAmber

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PluginsHubSettingsCard(
    allPlugins: List<PluginDefinition>,
    connectedPlugins: Map<String, ConnectedPluginConfig>,
    onOpenPluginConnect: (PluginDefinition) -> Unit,
    onOpenFullCatalog: () -> Unit,
    onOpenAddCustomPlugin: () -> Unit
) {
    val jc = LocalJarvisColors.current
    var quickQuery by remember { mutableStateOf("") }
    val connectedIds = remember(connectedPlugins) { connectedPlugins.keys }

    val previewPlugins = remember(allPlugins, quickQuery, connectedPlugins) {
        if (quickQuery.isNotBlank()) {
            PluginCatalog.search(allPlugins, quickQuery, PluginCategory.ALL, connectedIds).take(6)
        } else {
            val priorityIds = listOf("gmail", "github", "google_calendar", "notion", "slack")
            val connectedList = allPlugins.filter { it.id in connectedIds }
            val priorityList = priorityIds.mapNotNull { id -> allPlugins.firstOrNull { it.id == id && it.id !in connectedIds } }
            (connectedList + priorityList).take(6)
        }
    }

    HudGlassCard(borderColor = ElectricBlue.copy(alpha = 0.42f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Filled.Extension,
                    contentDescription = "AI Plugins Hub",
                    tint = ArcCyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "AI PLUGINS & INTEGRATIONS HUB",
                    style = MaterialTheme.typography.titleMedium,
                    color = ArcCyan
                )
            }
            StatusBadge(
                text = "${connectedPlugins.size} ACTIVE • ${allPlugins.size}+",
                color = if (connectedPlugins.isNotEmpty()) ProfitEmerald else ElectricBlue
            )
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = "Connect Gmail, GitHub, Google Workspace, Slack, Notion, MCP servers, Trading & Smart Home APIs, or add unlimited custom plugins. Just ask ZYRAX in voice/chat and it automatically connects or executes on your behalf.",
            style = MaterialTheme.typography.bodySmall,
            color = jc.mutedSlate
        )

        if (connectedPlugins.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                connectedPlugins.keys.take(8).forEach { id ->
                    val def = allPlugins.firstOrNull { it.id == id }
                    if (def != null) {
                        FilterChip(
                            selected = true,
                            onClick = { onOpenPluginConnect(def) },
                            label = { Text("${def.name} ✓", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = quickQuery,
            onValueChange = { quickQuery = it },
            placeholder = { Text("Search ${allPlugins.size}+ plugins (Gmail, GitHub, Notion...)") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search plugins") },
            trailingIcon = {
                if (quickQuery.isNotEmpty()) {
                    IconButton(onClick = { quickQuery = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("plugin_quick_search_input")
        )

        Spacer(Modifier.height(8.dp))
        previewPlugins.forEach { plugin ->
            val isConnected = plugin.id in connectedIds
            PluginCompactRow(
                plugin = plugin,
                isConnected = isConnected,
                accountLabel = connectedPlugins[plugin.id]?.accountLabel.orEmpty(),
                onClick = { onOpenPluginConnect(plugin) },
                onDeleteCustom = null
            )
            Spacer(Modifier.height(6.dp))
        }

        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onOpenFullCatalog,
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .testTag("browse_all_plugins_btn")
            ) {
                Text("All ${allPlugins.size}+ Plugins")
            }
            OutlinedButton(
                onClick = onOpenAddCustomPlugin,
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .testTag("add_custom_plugin_btn")
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Custom Plugin")
            }
        }
    }
}

@Composable
private fun PluginCompactRow(
    plugin: PluginDefinition,
    isConnected: Boolean,
    accountLabel: String,
    onClick: () -> Unit,
    onDeleteCustom: (() -> Unit)?
) {
    val jc = LocalJarvisColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x3D0B1A36))
            .border(
                width = 1.dp,
                color = if (isConnected) ProfitEmerald.copy(alpha = 0.45f) else ArcCyan.copy(alpha = 0.22f),
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = plugin.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(6.dp))
                StatusBadge(
                    text = if (isConnected) "CONNECTED" else plugin.category.label.uppercase(),
                    color = if (isConnected) ProfitEmerald else jc.mutedSlate
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (isConnected && accountLabel.isNotBlank()) {
                    "Connected as $accountLabel • ${plugin.description}"
                } else {
                    plugin.description
                },
                style = MaterialTheme.typography.bodySmall,
                color = jc.mutedSlate,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (onDeleteCustom != null && plugin.isCustom) {
            IconButton(onClick = onDeleteCustom) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Remove custom plugin ${plugin.name}",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("plugin_action_${plugin.id}")
        ) {
            Text(if (isConnected) "Manage" else "Connect")
        }
    }
}

@Composable
fun PluginBrowserDialog(
    allPlugins: List<PluginDefinition>,
    connectedPlugins: Map<String, ConnectedPluginConfig>,
    onDismiss: () -> Unit,
    onSelectPlugin: (PluginDefinition) -> Unit,
    onAddCustomPlugin: () -> Unit,
    onRemoveCustomPlugin: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(PluginCategory.ALL) }
    val connectedIds = remember(connectedPlugins) { connectedPlugins.keys }

    val filtered = remember(allPlugins, query, selectedCategory, connectedPlugins) {
        PluginCatalog.search(allPlugins, query, selectedCategory, connectedIds)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .fillMaxHeight(0.92f)
                    .border(1.dp, ArcCyan.copy(alpha = 0.4f), RoundedCornerShape(20.dp)),
                shape = RoundedCornerShape(20.dp),
                color = ObsidianBlack
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MidnightNavy.copy(alpha = 0.7f))
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "UNIVERSAL PLUGINS (${allPlugins.size}+)",
                                style = MaterialTheme.typography.titleLarge,
                                color = ArcCyan
                            )
                            Text(
                                "${connectedPlugins.size} active • Unlimited custom APIs supported",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalJarvisColors.current.mutedSlate
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("close_plugin_browser_btn")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Close Plugins Catalog", tint = Color.White)
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search plugins, platforms, APIs...") },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("plugin_browser_search")
                        )
                        Button(
                            onClick = onAddCustomPlugin,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("browser_add_custom_plugin_btn")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Add Custom Plugin")
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(PluginCategory.entries) { cat ->
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat },
                                label = { Text(cat.label) }
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    if (filtered.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    "No built-in plugin matched \"$query\"",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LocalJarvisColors.current.mutedSlate
                                )
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = onAddCustomPlugin) {
                                    Text("Add \"$query\" as Custom Plugin")
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(filtered, key = { it.id }) { plugin ->
                                val isConn = plugin.id in connectedIds
                                PluginCompactRow(
                                    plugin = plugin,
                                    isConnected = isConn,
                                    accountLabel = connectedPlugins[plugin.id]?.accountLabel.orEmpty(),
                                    onClick = { onSelectPlugin(plugin) },
                                    onDeleteCustom = if (plugin.isCustom) {
                                        { onRemoveCustomPlugin(plugin.id) }
                                    } else null
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConnectPluginDialog(
    plugin: PluginDefinition,
    existingConfig: ConnectedPluginConfig?,
    isVerifying: Boolean,
    verifyStatus: String?,
    onDismiss: () -> Unit,
    onVerify: (
        accountLabel: String,
        apiToken: String,
        endpointUrl: String,
        httpMethod: String,
        authHeaderName: String,
        authPrefix: String,
        customHeadersJson: String,
        bodyTemplate: String
    ) -> Unit,
    onSaveConnect: (
        accountLabel: String,
        apiToken: String,
        endpointUrl: String,
        httpMethod: String,
        authHeaderName: String,
        authPrefix: String,
        customHeadersJson: String,
        bodyTemplate: String
    ) -> Unit,
    onDisconnect: () -> Unit
) {
    val context = LocalContext.current
    var accountLabel by remember(plugin.id) { mutableStateOf(existingConfig?.accountLabel.orEmpty()) }
    var apiToken by remember(plugin.id) { mutableStateOf(existingConfig?.apiToken.orEmpty()) }
    var endpointUrl by remember(plugin.id) {
        mutableStateOf(existingConfig?.endpointUrl?.ifBlank { plugin.defaultEndpointUrl } ?: plugin.defaultEndpointUrl)
    }
    var httpMethod by remember(plugin.id) {
        mutableStateOf(existingConfig?.httpMethod?.ifBlank { plugin.defaultHttpMethod } ?: plugin.defaultHttpMethod)
    }
    var authHeaderName by remember(plugin.id) {
        mutableStateOf(existingConfig?.authHeaderName?.ifBlank { plugin.defaultAuthHeaderName } ?: plugin.defaultAuthHeaderName)
    }
    var authPrefix by remember(plugin.id) {
        mutableStateOf(existingConfig?.authPrefix ?: plugin.defaultAuthPrefix)
    }
    var customHeadersJson by remember(plugin.id) {
        mutableStateOf(existingConfig?.customHeadersJson.orEmpty())
    }
    var bodyTemplate by remember(plugin.id) {
        mutableStateOf(existingConfig?.bodyTemplate?.ifBlank { plugin.defaultBodyTemplate } ?: plugin.defaultBodyTemplate)
    }
    var showAdvancedConfig by remember(plugin.id) {
        mutableStateOf(
            plugin.isCustom ||
                plugin.authType == PluginAuthType.API_ENDPOINT_AND_KEY ||
                !existingConfig?.customHeadersJson.isNullOrBlank() ||
                !existingConfig?.bodyTemplate.isNullOrBlank()
        )
    }
    var showSecret by remember { mutableStateOf(false) }

    val needsEndpointField = plugin.authType.requiresEndpoint ||
        plugin.defaultEndpointUrl.isNotBlank() ||
        plugin.isCustom

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(plugin.name, modifier = Modifier.weight(1f))
                StatusBadge(
                    text = if (existingConfig != null) "CONNECTED" else "DISCONNECTED",
                    color = if (existingConfig != null) ProfitEmerald else WarningAmber
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(plugin.description, style = MaterialTheme.typography.bodyMedium)
                if (plugin.capabilities.isNotEmpty()) {
                    Text(
                        "Capabilities: ${plugin.capabilities.joinToString(" • ")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = ArcCyan
                    )
                }

                if (plugin.docsUrl.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(plugin.docsUrl)))
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Open ${plugin.name} Token / Docs")
                    }
                }

                OutlinedTextField(
                    value = accountLabel,
                    onValueChange = { accountLabel = it },
                    label = { Text("Account / Channel Label (optional)") },
                    placeholder = { Text("e.g. me@gmail.com, #general, main-repo") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (needsEndpointField || showAdvancedConfig) {
                    OutlinedTextField(
                        value = endpointUrl,
                        onValueChange = { endpointUrl = it },
                        label = { Text("API Endpoint / Webhook URL") },
                        placeholder = { Text("https://api.example.com/v1/run?q={{query}}") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (plugin.authType != PluginAuthType.WEBHOOK_URL) {
                    OutlinedTextField(
                        value = apiToken,
                        onValueChange = { apiToken = it },
                        label = { Text(plugin.authType.credentialLabel) },
                        placeholder = { Text(plugin.authType.credentialHint) },
                        singleLine = true,
                        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showSecret = !showSecret }) {
                                Icon(
                                    imageVector = if (showSecret) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showSecret) "Hide token" else "Show token"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("plugin_token_input")
                    )
                }

                TextButton(
                    onClick = { showAdvancedConfig = !showAdvancedConfig },
                    modifier = Modifier.testTag("toggle_advanced_api_btn")
                ) {
                    Text(if (showAdvancedConfig) "Hide Private API Headers & Method" else "Configure Method, Headers & Payload")
                }

                if (showAdvancedConfig) {
                    Text("HTTP Method", style = MaterialTheme.typography.labelSmall, color = ArcCyan)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("GET", "POST", "PUT", "PATCH", "DELETE").forEach { method ->
                            FilterChip(
                                selected = httpMethod.equals(method, ignoreCase = true),
                                onClick = { httpMethod = method },
                                label = { Text(method) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = authHeaderName,
                            onValueChange = { authHeaderName = it },
                            label = { Text("Auth Header") },
                            placeholder = { Text("Authorization / X-API-Key") },
                            singleLine = true,
                            modifier = Modifier.weight(1.2f)
                        )
                        OutlinedTextField(
                            value = authPrefix,
                            onValueChange = { authPrefix = it },
                            label = { Text("Prefix") },
                            placeholder = { Text("Bearer or empty") },
                            singleLine = true,
                            modifier = Modifier.weight(0.8f)
                        )
                    }
                    OutlinedTextField(
                        value = customHeadersJson,
                        onValueChange = { customHeadersJson = it },
                        label = { Text("Custom Headers JSON (optional)") },
                        placeholder = { Text("""{"X-Client":"zyrax"}""") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!httpMethod.equals("GET", ignoreCase = true)) {
                        OutlinedTextField(
                            value = bodyTemplate,
                            onValueChange = { bodyTemplate = it },
                            label = { Text("JSON Body Template ({{prompt}})") },
                            placeholder = { Text("""{"prompt":"{{prompt}}"}""") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                verifyStatus?.let { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status.contains("Connected", ignoreCase = true) || status.contains("Saved", ignoreCase = true)) {
                            ProfitEmerald
                        } else {
                            WarningAmber
                        }
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        onVerify(
                            accountLabel,
                            apiToken,
                            endpointUrl,
                            httpMethod,
                            authHeaderName,
                            authPrefix,
                            customHeadersJson,
                            bodyTemplate
                        )
                    },
                    enabled = !isVerifying && (apiToken.isNotBlank() || endpointUrl.isNotBlank()),
                    modifier = Modifier.testTag("plugin_verify_btn")
                ) {
                    Text(if (isVerifying) "Testing..." else "Verify")
                }
                Button(
                    onClick = {
                        onSaveConnect(
                            accountLabel,
                            apiToken,
                            endpointUrl,
                            httpMethod,
                            authHeaderName,
                            authPrefix,
                            customHeadersJson,
                            bodyTemplate
                        )
                    },
                    enabled = apiToken.isNotBlank() || endpointUrl.isNotBlank(),
                    modifier = Modifier.testTag("plugin_save_connect_btn")
                ) {
                    Text("Save & Connect")
                }
            }
        },
        dismissButton = {
            Row {
                if (existingConfig != null) {
                    TextButton(
                        onClick = onDisconnect,
                        modifier = Modifier.testTag("plugin_disconnect_btn")
                    ) {
                        Text("Disconnect", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Close")
                }
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddCustomPluginDialog(
    onDismiss: () -> Unit,
    onCreatePlugin: (
        name: String,
        description: String,
        endpointUrl: String,
        apiToken: String,
        accountLabel: String,
        authType: PluginAuthType,
        httpMethod: String,
        authHeaderName: String,
        authPrefix: String,
        customHeadersJson: String,
        bodyTemplate: String
    ) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var endpointUrl by remember { mutableStateOf("") }
    var apiToken by remember { mutableStateOf("") }
    var accountLabel by remember { mutableStateOf("") }
    var authType by remember { mutableStateOf(PluginAuthType.API_ENDPOINT_AND_KEY) }
    var httpMethod by remember { mutableStateOf("POST") }
    var authHeaderName by remember { mutableStateOf("Authorization") }
    var authPrefix by remember { mutableStateOf("Bearer") }
    var customHeadersJson by remember { mutableStateOf("") }
    var bodyTemplate by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Private / Custom API Endpoint") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Connect any private REST/GraphQL endpoint, trading webhook, internal server, or MCP — no plugin limit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalJarvisColors.current.mutedSlate
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Endpoint / Plugin Name") },
                    placeholder = { Text("e.g. My Signal Server, Desk OMS, Private MCP") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_plugin_name_input")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("What it does") },
                    placeholder = { Text("Fetch portfolio risk, trigger proprietary order check...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        PluginAuthType.API_ENDPOINT_AND_KEY to "REST / MCP",
                        PluginAuthType.WEBHOOK_URL to "Webhook",
                        PluginAuthType.OAUTH_BEARER to "OAuth2",
                        PluginAuthType.BOT_TOKEN to "Bot Token"
                    ).forEach { (type, label) ->
                        FilterChip(
                            selected = authType == type,
                            onClick = { authType = type },
                            label = { Text(label) }
                        )
                    }
                }
                Text("HTTP Method", style = MaterialTheme.typography.labelSmall, color = ArcCyan)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("GET", "POST", "PUT", "PATCH", "DELETE").forEach { method ->
                        FilterChip(
                            selected = httpMethod == method,
                            onClick = { httpMethod = method },
                            label = { Text(method) }
                        )
                    }
                }
                OutlinedTextField(
                    value = endpointUrl,
                    onValueChange = { endpointUrl = it },
                    label = { Text("Endpoint or Webhook URL") },
                    placeholder = { Text("https://api.example.com/v1/...") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_plugin_url_input")
                )
                if (authType != PluginAuthType.WEBHOOK_URL) {
                    OutlinedTextField(
                        value = apiToken,
                        onValueChange = { apiToken = it },
                        label = { Text("API Key / Secret (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = authHeaderName,
                            onValueChange = { authHeaderName = it },
                            label = { Text("Auth Header") },
                            placeholder = { Text("Authorization / X-API-Key") },
                            singleLine = true,
                            modifier = Modifier.weight(1.2f)
                        )
                        OutlinedTextField(
                            value = authPrefix,
                            onValueChange = { authPrefix = it },
                            label = { Text("Prefix") },
                            placeholder = { Text("Bearer or empty") },
                            singleLine = true,
                            modifier = Modifier.weight(0.8f)
                        )
                    }
                }
                OutlinedTextField(
                    value = customHeadersJson,
                    onValueChange = { customHeadersJson = it },
                    label = { Text("Custom Headers JSON (optional)") },
                    placeholder = { Text("""{"X-Env":"prod"}""") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (httpMethod != "GET") {
                    OutlinedTextField(
                        value = bodyTemplate,
                        onValueChange = { bodyTemplate = it },
                        label = { Text("Body JSON Template ({{prompt}})") },
                        placeholder = { Text("""{"query":"{{prompt}}"}""") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = accountLabel,
                    onValueChange = { accountLabel = it },
                    label = { Text("Account / Label (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onCreatePlugin(
                        name,
                        description,
                        endpointUrl,
                        apiToken,
                        accountLabel,
                        authType,
                        httpMethod,
                        authHeaderName,
                        authPrefix,
                        customHeadersJson,
                        bodyTemplate
                    )
                },
                enabled = name.isNotBlank() && (endpointUrl.isNotBlank() || apiToken.isNotBlank()),
                modifier = Modifier.testTag("custom_plugin_save_btn")
            ) {
                Text("Add & Connect")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
