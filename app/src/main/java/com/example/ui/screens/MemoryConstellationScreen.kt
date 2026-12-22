package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentPasteSearch
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.assistant.ClipboardIntelReport
import com.example.assistant.ZyraxIntelForge
import com.example.data.local.MemoryFactEntity
import com.example.data.local.ScheduledAutomationEntity
import com.example.ui.JarvisUiState
import com.example.ui.components.HudGlassCard
import com.example.ui.components.StatusBadge
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LocalJarvisColors
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftTurquoise
import com.example.ui.theme.SoftViolet
import com.example.ui.theme.WarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryConstellationScreen(
    uiState: JarvisUiState,
    memories: List<MemoryFactEntity>,
    scheduledMissions: List<ScheduledAutomationEntity>,
    onAddMemoryFact: (String, String) -> Unit,
    onDeleteMemoryFact: (Long) -> Unit,
    onCreateScheduledMission: (String, String, Int, Boolean) -> Unit,
    onToggleScheduledMission: (Long, Boolean) -> Unit,
    onDeleteScheduledMission: (Long) -> Unit,
    onRunMissionNow: (String) -> Unit,
    onAskZyrax: (String) -> Unit
) {
    val context = LocalContext.current
    val jc = LocalJarvisColors.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("all") }
    var showAddMemoryDialog by remember { mutableStateOf(false) }
    var showAddMissionDialog by remember { mutableStateOf(false) }
    var clipboardReport by remember { mutableStateOf<ClipboardIntelReport?>(null) }

    val categories = remember(memories) {
        listOf("all") + memories.map { it.category.lowercase(Locale.US) }.distinct().sorted()
    }
    val filteredMemories = remember(memories, searchQuery, selectedCategory) {
        memories.filter { m ->
            val catOk = selectedCategory == "all" || m.category.equals(selectedCategory, ignoreCase = true)
            val queryOk = searchQuery.isBlank() ||
                m.summary.contains(searchQuery, ignoreCase = true) ||
                m.category.contains(searchQuery, ignoreCase = true)
            catOk && queryOk
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Neural Memory Constellation Star-Map
        item {
            HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.5f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Psychology, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("NEURAL MEMORY CONSTELLATION", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                    }
                    StatusBadge("${memories.size} Facts", SoftViolet)
                }
                Spacer(Modifier.height(10.dp))
                MemoryConstellationCanvas(memories = memories)
                if (uiState.rollingSummary.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text("ACTIVE CONVERSATION THREAD SUMMARY", style = MaterialTheme.typography.labelSmall, color = SoftTurquoise)
                    Spacer(Modifier.height(4.dp))
                    Text(uiState.rollingSummary, style = MaterialTheme.typography.bodySmall, color = Color(0xFFDCE8FC))
                }
            }
        }

        // 2. Smart Clipboard Radar & Notification Triage
        item {
            HudGlassCard(borderColor = SoftTurquoise.copy(alpha = 0.45f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.ContentPasteSearch, contentDescription = null, tint = SoftTurquoise, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("CLIPBOARD & NOTIFICATION RADAR", style = MaterialTheme.typography.titleMedium, color = SoftTurquoise)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            clipboardReport = if (clipText.isBlank()) {
                                ClipboardIntelReport("Empty Clipboard", "Copy a URL, JSON, error log, or note first.", "Open Chat", "Hello ZYRAX")
                            } else {
                                ZyraxIntelForge.classifyClipboard(clipText)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("inspect_clipboard_btn")
                    ) {
                        Text("Inspect Clipboard", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onAskZyrax("Summarize my unread notifications and highlight anything urgent.") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Alerts (${uiState.unreadNotificationCount})", maxLines = 1)
                    }
                }
                clipboardReport?.let { rep ->
                    Spacer(Modifier.height(10.dp))
                    StatusBadge(rep.kind, ArcCyan)
                    Spacer(Modifier.height(4.dp))
                    Text(rep.summary, style = MaterialTheme.typography.bodySmall, color = Color.White)
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { onAskZyrax(rep.suggestedPrompt) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(rep.suggestedActionLabel)
                    }
                }
            }
        }

        // 3. Scheduled Autopilot Missions
        item {
            HudGlassCard(borderColor = WarningAmber.copy(alpha = 0.45f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Schedule, contentDescription = null, tint = WarningAmber, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("AUTOPILOT MISSIONS (${scheduledMissions.size})", style = MaterialTheme.typography.titleMedium, color = WarningAmber)
                    }
                    OutlinedButton(
                        onClick = { showAddMissionDialog = true },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("new_mission_btn")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Schedule")
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (scheduledMissions.isEmpty()) {
                    Text(
                        text = "No timed missions yet. Schedule daily briefings or say \"at 8 AM open Chrome\" anytime.",
                        style = MaterialTheme.typography.bodySmall,
                        color = jc.mutedSlate
                    )
                } else {
                    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
                    scheduledMissions.forEach { mission ->
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mission.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
                                Text(
                                    text = "${fmt.format(Date(mission.triggerAtMs))}${if (mission.repeatDaily) " • Daily" else ""} • ${mission.commandPrompt}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = jc.mutedSlate,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = mission.isEnabled,
                                onCheckedChange = { onToggleScheduledMission(mission.id, it) }
                            )
                            IconButton(onClick = { onRunMissionNow(mission.commandPrompt) }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = "Run mission now", tint = ProfitEmerald)
                            }
                            IconButton(onClick = { onDeleteScheduledMission(mission.id) }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete mission", tint = jc.mutedSlate)
                            }
                        }
                    }
                }
            }
        }

        // 4. Long-Term Memory Vault List
        item {
            HudGlassCard(borderColor = SoftViolet.copy(alpha = 0.45f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("STORED MEMORY FACTS", style = MaterialTheme.typography.titleMedium, color = SoftViolet)
                    OutlinedButton(
                        onClick = { showAddMemoryDialog = true },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("add_memory_btn")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Teach Fact")
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search ZYRAX memory graph") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.replaceFirstChar { it.uppercase() }) }
                        )
                    }
                }
            }
        }

        items(filteredMemories, key = { it.id }) { fact ->
            HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.25f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusBadge(fact.category.uppercase(Locale.US), ArcCyan)
                        Spacer(Modifier.height(4.dp))
                        Text(fact.summary, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    }
                    IconButton(onClick = { onDeleteMemoryFact(fact.id) }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete fact", tint = jc.mutedSlate)
                    }
                }
            }
        }

        item { Spacer(Modifier.height(20.dp)) }
    }

    if (showAddMemoryDialog) {
        var cat by remember { mutableStateOf("preference") }
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddMemoryDialog = false },
            title = { Text("Teach ZYRAX a Durable Fact") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("preference", "trading", "contact", "context", "rule").forEach { c ->
                            FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c) })
                        }
                    }
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("Fact or rule to remember permanently") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (text.isNotBlank()) onAddMemoryFact(cat, text.trim())
                        showAddMemoryDialog = false
                    }
                ) { Text("Save Fact") }
            },
            dismissButton = {
                TextButton(onClick = { showAddMemoryDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showAddMissionDialog) {
        var title by remember { mutableStateOf("") }
        var prompt by remember { mutableStateOf("") }
        var delayMin by remember { mutableStateOf("60") }
        var repeatDaily by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showAddMissionDialog = false },
            title = { Text("Schedule Autopilot Mission") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Mission Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("Voice/AI Command to Execute") }, maxLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = delayMin, onValueChange = { delayMin = it.filter { ch -> ch.isDigit() } }, label = { Text("Trigger in (minutes)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Repeat Daily", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = repeatDaily, onCheckedChange = { repeatDaily = it })
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (prompt.isNotBlank()) {
                            onCreateScheduledMission(
                                title.ifBlank { prompt.take(28) },
                                prompt.trim(),
                                delayMin.toIntOrNull()?.coerceIn(1, 10080) ?: 60,
                                repeatDaily
                            )
                        }
                        showAddMissionDialog = false
                    }
                ) { Text("Schedule") }
            },
            dismissButton = {
                TextButton(onClick = { showAddMissionDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun MemoryConstellationCanvas(memories: List<MemoryFactEntity>) {
    val grouped = remember(memories) {
        val counts = memories.groupingBy { it.category.lowercase(Locale.US) }.eachCount()
        if (counts.isEmpty()) mapOf("preference" to 0, "trading" to 0, "context" to 0, "contact" to 0, "rule" to 0)
        else counts
    }
    val palette = listOf(ArcCyan, ProfitEmerald, SoftViolet, WarningAmber, SoftTurquoise, ElectricBlue)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(175.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0x550A2247), Color(0x99040914))
                )
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val rx = size.width * 0.34f
            val ry = size.height * 0.34f

            drawCircle(ArcCyan.copy(alpha = 0.12f), radius = ry * 1.15f, center = center, style = Stroke(1.dp.toPx()))
            drawCircle(SoftViolet.copy(alpha = 0.15f), radius = ry * 0.65f, center = center, style = Stroke(1.dp.toPx()))

            val entries = grouped.entries.toList()
            entries.forEachIndexed { idx, (_, count) ->
                val angle = (2.0 * PI * idx / entries.size.coerceAtLeast(1)) - PI / 2.0
                val node = Offset(center.x + (cos(angle) * rx).toFloat(), center.y + (sin(angle) * ry).toFloat())
                val color = palette[idx % palette.size]
                drawLine(color.copy(alpha = 0.45f), center, node, strokeWidth = 1.8.dp.toPx())
                val radius = (9f + (count * 1.8f)).coerceAtMost(24f).dp.toPx()
                drawCircle(color.copy(alpha = 0.25f), radius = radius + 5.dp.toPx(), center = node)
                drawCircle(color, radius = radius, center = node)
            }

            drawCircle(ElectricBlue.copy(alpha = 0.32f), radius = 24.dp.toPx(), center = center)
            drawCircle(ArcCyan, radius = 14.dp.toPx(), center = center)
        }
    }
}
