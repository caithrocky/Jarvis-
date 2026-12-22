package com.example.ui.screens.omnicore

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.MemoryFactEntity
import com.example.omnicore.OmniCategory
import com.example.omnicore.OmniCoreRepository
import com.example.omnicore.OmniFeatureCatalog
import com.example.omnicore.OmniFeatureSpec
import com.example.ui.components.HudGlassCard
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftTurquoise
import com.example.ui.theme.WarningAmber
import okhttp3.OkHttpClient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniCoreHubScreen(
    repo: OmniCoreRepository,
    httpClient: OkHttpClient,
    memories: List<MemoryFactEntity>,
    initialTab: Int = 0,
    onRunVoiceCommand: (String) -> Unit,
    onOpenVisionEyes: () -> Unit,
    onOpenHyperLab: (Int) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val state by repo.state.collectAsStateWithLifecycle()
    var activeTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 4)) }
    val tabs = listOf("Omega 520", "Catalog 108", "Quant & Finance", "Auto & Security", "Life & Memory")
    val totalCount = com.example.omnicore.OmegaCatalog.TOTAL_COMBINED_COUNT
    val activeCount = totalCount - state.disabledFeatureIds.size

    Column(modifier = Modifier.fillMaxSize()) {
        // Compact header status strip
        HudGlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Omni-Core 628 Suite",
                        style = MaterialTheme.typography.titleMedium,
                        color = ArcCyan,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "$activeCount / $totalCount modules active • " +
                            (if (state.panicLockdown) "PANIC LOCKDOWN" else if (state.dryRunMode) "DRY-RUN PREVIEW" else "LIVE GUARDED"),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.panicLockdown) WarningAmber else ProfitEmerald
                    )
                }
                Icon(
                    imageVector = Icons.Filled.Security,
                    contentDescription = "Omni-Core Security Status",
                    tint = if (state.panicLockdown) WarningAmber else ProfitEmerald
                )
            }
        }

        PrimaryScrollableTabRow(
            selectedTabIndex = activeTab,
            edgePadding = 12.dp,
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.25f)
        ) {
            tabs.forEachIndexed { idx, label ->
                Tab(
                    selected = activeTab == idx,
                    onClick = { activeTab = idx },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("omni_tab_$idx"),
                    text = { Text(label, fontWeight = if (activeTab == idx) FontWeight.Bold else FontWeight.Normal) }
                )
            }
        }

        when (activeTab) {
            0 -> OmegaSuitePanel(
                repo = repo,
                state = state,
                onShowMessage = onShowMessage
            )
            1 -> OmniCoreCatalogTab(
                disabledIds = state.disabledFeatureIds,
                onToggleFeature = repo::setFeatureEnabled,
                onLaunchFeature = { spec ->
                    when (spec.toolKey) {
                        "vision_launch" -> onOpenVisionEyes()
                        "hyperlab_research" -> onOpenHyperLab(1)
                        "interpreter" -> onOpenHyperLab(3)
                        "quant_calc", "pine_validator", "trade_journal", "backtest", "greeks", "finance_ledger" -> activeTab = 2
                        "rules_engine", "geofence", "routines", "notif_digest", "vip_bypass", "file_sorter",
                        "missed_call", "macro_tool", "msg_composer", "msg_schedule", "social_planner",
                        "home_assistant", "hardware_bridge", "obd_decoder", "nfc_beam", "pkce_tool",
                        "encrypted_vault", "phishing", "audit_log", "security_controls", "checkpoints",
                        "app_firewall" -> activeTab = 3
                        else -> activeTab = 4
                    }
                },
                onRunVoiceCommand = onRunVoiceCommand
            )
            2 -> OmniCoreQuantFinancePanel(
                repo = repo,
                state = state,
                onShowMessage = onShowMessage
            )
            3 -> OmniCoreAutomationSecurityPanel(
                repo = repo,
                state = state,
                httpClient = httpClient,
                onShowMessage = onShowMessage
            )
            else -> OmniCoreKnowledgeLifePanel(
                repo = repo,
                state = state,
                memories = memories,
                onOpenVisionEyes = onOpenVisionEyes,
                onShowMessage = onShowMessage
            )
        }
    }
}

@Composable
private fun OmniCoreCatalogTab(
    disabledIds: Set<Int>,
    onToggleFeature: (Int, Boolean) -> Unit,
    onLaunchFeature: (OmniFeatureSpec) -> Unit,
    onRunVoiceCommand: (String) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<OmniCategory?>(null) }

    val filtered = remember(searchQuery, selectedCategory) {
        OmniFeatureCatalog.search(searchQuery, selectedCategory)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("omni_catalog_search"),
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search 108 features") },
                label = { Text("Search all 108 features (or type #56)") }
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("omni_cat_all"),
                    label = { Text("All (108)") }
                )
                OmniCategory.entries.forEach { cat ->
                    val count = remember(cat) { OmniFeatureCatalog.byCategory(cat).size }
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("omni_cat_${cat.name.lowercase()}"),
                        label = { Text("${cat.shortLabel} ($count)") }
                    )
                }
            }
        }

        item {
            Text(
                text = "Showing ${filtered.size} feature(s)",
                style = MaterialTheme.typography.labelMedium,
                color = SoftTurquoise
            )
        }

        items(filtered, key = { it.id }) { spec ->
            val enabled = spec.id !in disabledIds
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = ArcCyan.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = "#${spec.id}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ArcCyan,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(
                                    text = spec.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = "${spec.category.shortLabel} • ${spec.kind.badge}" +
                                    if (spec.hardwareNote.isNotBlank()) " • ${spec.hardwareNote}" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (spec.hardwareNote.isNotBlank()) WarningAmber else ProfitEmerald
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { onToggleFeature(spec.id, it) },
                            modifier = Modifier.testTag("omni_toggle_${spec.id}")
                        )
                    }
                    Text(
                        text = spec.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { onLaunchFeature(spec) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("omni_open_${spec.id}")
                        ) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Open ${spec.title}")
                            Spacer(Modifier.width(4.dp))
                            Text("Open Tool")
                        }
                        OutlinedButton(
                            onClick = { onRunVoiceCommand(spec.voiceCommand) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("omni_voice_${spec.id}"),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = SoftTurquoise)
                        ) {
                            Text("\"${spec.voiceCommand}\"", maxLines = 1)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
