package com.example.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.AiActivityLogEntity
import com.example.ui.components.HudGlassCard
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LocalJarvisColors
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.WarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class HistoryCategoryFilter(val label: String) {
    ALL("All"),
    COMMANDS("Commands"),
    APPS_WEB("Apps & Web"),
    CALLS_GESTURES("Calls & Gestures"),
    PLUGINS("Plugins"),
    AI_SCANS("AI & Scans")
}

@Composable
fun HistoryScreen(
    aiLogs: List<AiActivityLogEntity>,
    onClearHistory: () -> Unit = {},
    onRepeatCommand: (String) -> Unit = {}
) {
    val jc = LocalJarvisColors.current
    val fmt = remember { SimpleDateFormat("MMM dd HH:mm:ss", Locale.US) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(HistoryCategoryFilter.ALL) }

    val webAndChromeCount = remember(aiLogs) {
        aiLogs.count {
            it.actionType.contains("URL", ignoreCase = true) ||
                it.actionType.contains("SEARCH", ignoreCase = true) ||
                it.actionType.contains("WEB", ignoreCase = true)
        }
    }
    val callsAndCommandsCount = remember(aiLogs) {
        aiLogs.count {
            it.actionType.contains("COMMAND", ignoreCase = true) ||
                it.actionType.contains("CALL", ignoreCase = true) ||
                it.actionType.contains("SYSTEM_ACTION", ignoreCase = true)
        }
    }

    val filteredLogs = remember(aiLogs, searchQuery, selectedFilter) {
        aiLogs.filter { log ->
            val catOk = when (selectedFilter) {
                HistoryCategoryFilter.ALL -> true
                HistoryCategoryFilter.COMMANDS ->
                    log.actionType.contains("COMMAND", true) ||
                        log.actionType.contains("MACRO", true) ||
                        log.actionType.contains("AUTOMATION", true)
                HistoryCategoryFilter.APPS_WEB ->
                    log.actionType.contains("URL", true) ||
                        log.actionType.contains("WEB", true) ||
                        log.actionType.contains("SEARCH", true) ||
                        log.actionType.contains("SYSTEM_ACTION", true)
                HistoryCategoryFilter.CALLS_GESTURES ->
                    log.actionType.contains("CALL", true) ||
                        log.actionType.contains("GESTURE", true) ||
                        log.actionType.contains("SCREEN", true)
                HistoryCategoryFilter.PLUGINS ->
                    log.actionType.contains("PLUGIN", true)
                HistoryCategoryFilter.AI_SCANS ->
                    log.actionType.contains("MODEL_SCAN", true) ||
                        log.actionType.contains("VISION", true) ||
                        log.actionType.contains("COUNCIL", true) ||
                        log.actionType.contains("RESEARCH", true) ||
                        log.actionType.contains("DIAGNOSTIC", true)
            }
            val q = searchQuery.trim()
            val queryOk = q.isBlank() ||
                log.detail.contains(q, ignoreCase = true) ||
                log.actionType.contains(q, ignoreCase = true)
            catOk && queryOk
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("ACTIVITY HISTORY", style = MaterialTheme.typography.headlineMedium, color = ElectricBlue)
                    Text(
                        "Tracked commands, calls, apps, plugins & model scans for recall",
                        style = MaterialTheme.typography.bodyMedium,
                        color = jc.mutedSlate
                    )
                }
                if (aiLogs.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onClearHistory,
                        modifier = Modifier.testTag("clear_history_btn")
                    ) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = "Clear history")
                        Spacer(Modifier.padding(horizontal = 2.dp))
                        Text("Clear")
                    }
                }
            }
        }

        item {
            HudGlassCard {
                Text("ACTIVITY SUMMARY", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MetricBlock("Total Tracked", aiLogs.size.toString(), ElectricBlue)
                    MetricBlock("Web & Apps", webAndChromeCount.toString(), ArcCyan)
                    MetricBlock("Cmds & Calls", callsAndCommandsCount.toString(), ProfitEmerald)
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search your activity history") },
                    placeholder = { Text("WhatsApp, call, TradingView, plugin...") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotBlank()) {
                            IconButton(
                                onClick = { searchQuery = "" },
                                modifier = Modifier.testTag("clear_history_search_btn")
                            ) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("history_search_input")
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HistoryCategoryFilter.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedFilter == cat,
                            onClick = { selectedFilter = cat },
                            label = { Text(cat.label) },
                            modifier = Modifier.testTag("history_filter_${cat.name.lowercase(Locale.US)}")
                        )
                    }
                }
            }
        }

        if (filteredLogs.isEmpty()) {
            item {
                HudGlassCard {
                    Text(
                        text = if (aiLogs.isEmpty()) {
                            "No ZYRAX activity recorded yet. Every command, call, app action, and plugin run will be saved here so you can ask \"what did I do recently?\" or \"repeat my last task\"."
                        } else {
                            "No history entries match your current filter or search."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = jc.mutedSlate
                    )
                }
            }
        }

        items(filteredLogs, key = { it.id }) { log ->
            val accent = when {
                log.actionType.contains("CALL", true) -> ProfitEmerald
                log.actionType.contains("MODEL_SCAN", true) -> WarningAmber
                log.actionType.contains("PLUGIN", true) -> ArcCyan
                else -> ElectricBlue
            }
            HudGlassCard(contentPadding = PaddingValues(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(log.actionType, style = MaterialTheme.typography.labelMedium, color = accent)
                    Text(fmt.format(Date(log.timestampMs)), style = MaterialTheme.typography.labelSmall, color = jc.mutedSlate)
                }
                Spacer(Modifier.height(4.dp))
                Text(log.detail, style = MaterialTheme.typography.bodyMedium)
                if (log.actionType == "USER_COMMAND") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = { onRepeatCommand(log.detail) },
                            modifier = Modifier.testTag("repeat_history_${log.id}")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Repeat command")
                            Text("Repeat")
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun MetricBlock(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = color)
        Text(label, style = MaterialTheme.typography.labelSmall, color = LocalJarvisColors.current.mutedSlate)
    }
}
