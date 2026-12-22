package com.example.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.assistant.ModelInstallStage
import com.example.assistant.OfflineModelItemState
import com.example.assistant.OfflineModelManager
import com.example.assistant.ZyraxCognitiveMode
import com.example.data.local.JarvisUserSettings
import com.example.security.SecureCredentialStore
import com.example.ui.JarvisUiState
import com.example.ui.components.HudGlassCard
import com.example.ui.components.StatusBadge
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LocalJarvisColors
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftTurquoise
import com.example.ui.theme.SoftViolet
import com.example.ui.theme.WarningAmber
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NeuralHubScreen(
    uiState: JarvisUiState,
    settings: JarvisUserSettings,
    onSelectCognitiveMode: (ZyraxCognitiveMode) -> Unit,
    onSelectActiveOfflineBrain: (String) -> Unit,
    onDownloadStarterCore: () -> Unit,
    onDownloadQuantPack: () -> Unit,
    onDownloadLfmModel: () -> Unit,
    onCancelLfmDownload: () -> Unit,
    onDeleteLfmModel: () -> Unit,
    onDownloadVoskModel: () -> Unit,
    onCancelVoskDownload: () -> Unit,
    onDeleteVoskModel: () -> Unit,
    onDownloadExtraPack: (String) -> Unit,
    onCancelExtraPack: (String) -> Unit,
    onDeleteExtraPack: (String) -> Unit,
    onRefreshTelemetry: () -> Unit,
    onToggleTorch: () -> Unit,
    onTriggerSosTorch: () -> Unit,
    onRunSpokenDiagnostics: () -> Unit,
    onOpenVisionEyes: () -> Unit,
    onOpenHyperLab: () -> Unit,
    onOpenMemoryGraph: () -> Unit,
    onRunVoiceMacro: (SecureCredentialStore.VoiceMacroEntry) -> Unit,
    onSaveVoiceMacro: (String, String) -> Unit,
    onDeleteVoiceMacro: (String) -> Unit
) {
    val jc = LocalJarvisColors.current
    var showAddRoutineDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefreshTelemetry()
    }

    val offlineState = uiState.offlineModelsState
    val targetBytes = 500f * 1024f * 1024f
    val footprintProgress = (offlineState.totalFootprintBytes.toFloat() / targetBytes).coerceIn(0.03f, 1f)
    val tel = uiState.hardwareTelemetry

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. 500MB+ Neural Core Storage & Multi-Brain Pack Card
        item {
            HudGlassCard(
                borderColor = if (offlineState.meets500MbCoreTarget) ProfitEmerald.copy(alpha = 0.5f) else ArcCyan.copy(alpha = 0.45f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Storage, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("NEURAL CORE FOOTPRINT", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                    }
                    StatusBadge(
                        text = if (offlineState.meets500MbCoreTarget) "500MB+ ACTIVE" else OfflineModelManager.formatMb(offlineState.totalFootprintBytes),
                        color = if (offlineState.meets500MbCoreTarget) ProfitEmerald else WarningAmber
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Installed Footprint: ${OfflineModelManager.formatMb(offlineState.totalFootprintBytes)} / 500 MB Minimum Target " +
                        "(App ${OfflineModelManager.formatMb(offlineState.appBinaryBytes)} + Neural Weights ${OfflineModelManager.formatMb(offlineState.installedNeuralBytes)})",
                    style = MaterialTheme.typography.bodySmall,
                    color = jc.mutedSlate
                )
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { footprintProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = if (offlineState.meets500MbCoreTarget) ProfitEmerald else ArcCyan
                )

                if (!offlineState.meets500MbCoreTarget) {
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onDownloadStarterCore,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("hub_install_starter_core_btn")
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Install 772MB+ Starter Core (LFM2.5 + Vosk)")
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onDownloadQuantPack,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("hub_install_quant_pack_btn")
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Install 2.1GB+ Quant & DeepSeek-R1 Reasoning Pack")
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onOpenHyperLab, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("Open Hyper-Lab OS", maxLines = 1)
                    }
                    OutlinedButton(onClick = onOpenMemoryGraph, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("Memory & Missions", maxLines = 1)
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text("Active Local Brain Selection", style = MaterialTheme.typography.labelLarge, color = SoftTurquoise)
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val brainChoices = buildList {
                        add(OfflineModelManager.PACK_LFM25 to "LFM2.5 1.2B")
                        OfflineModelManager.EXTRA_GGUF_PACKS.forEach { spec ->
                            add(spec.id to spec.displayName.substringBefore(" ("))
                        }
                    }
                    brainChoices.forEach { (id, shortName) ->
                        FilterChip(
                            selected = settings.activeOfflineBrainId == id,
                            onClick = { onSelectActiveOfflineBrain(id) },
                            label = { Text(shortName) }
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                NeuralPackRow(
                    title = "LFM2.5 1.2B Instruct (Q4_K_M)",
                    subtitle = "Balanced autonomous device & reasoning brain (~731 MB)",
                    item = offlineState.lfmModel,
                    tagPrefix = "lfm",
                    onDownload = onDownloadLfmModel,
                    onCancel = onCancelLfmDownload,
                    onDelete = onDeleteLfmModel
                )
                Spacer(Modifier.height(8.dp))
                OfflineModelManager.EXTRA_GGUF_PACKS.forEach { spec ->
                    val packState = offlineState.extraPacks[spec.id] ?: OfflineModelItemState(totalBytes = spec.approxBytes)
                    NeuralPackRow(
                        title = spec.displayName,
                        subtitle = spec.roleSummary,
                        item = packState,
                        tagPrefix = spec.id,
                        onDownload = { onDownloadExtraPack(spec.id) },
                        onCancel = { onCancelExtraPack(spec.id) },
                        onDelete = { onDeleteExtraPack(spec.id) }
                    )
                    Spacer(Modifier.height(8.dp))
                }
                NeuralPackRow(
                    title = "Vosk Offline Speech Recognition (EN-US)",
                    subtitle = "Hands-free offline wake & dictation intake (~41 MB)",
                    item = offlineState.voskSttModel,
                    tagPrefix = "vosk",
                    onDownload = onDownloadVoskModel,
                    onCancel = onCancelVoskDownload,
                    onDelete = onDeleteVoskModel
                )
            }
        }

        // 2. Cognitive Copilot Modes
        item {
            val activeMode = ZyraxCognitiveMode.fromId(settings.cognitiveModeId)
            HudGlassCard(borderColor = SoftViolet.copy(alpha = 0.4f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = SoftViolet, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("COGNITIVE COPILOT MODE", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                    }
                    StatusBadge(text = activeMode.shortBadge, color = SoftViolet)
                }
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZyraxCognitiveMode.entries.forEach { mode ->
                        val selected = mode.id == activeMode.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) Color(0x441B3E7A) else Color(0x280B162C))
                                .border(
                                    1.dp,
                                    if (selected) ArcCyan else Color(0x2856A8FF),
                                    RoundedCornerShape(14.dp)
                                )
                                .clickable { onSelectCognitiveMode(mode) }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("cognitive_mode_${mode.id}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (selected) ArcCyan else Color.White,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                                Text(
                                    text = mode.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = jc.mutedSlate
                                )
                            }
                            if (selected) {
                                StatusBadge(text = "ACTIVE", color = ProfitEmerald)
                            }
                        }
                    }
                }
            }
        }

        // 3. Live Hardware, Sensor & AR Vision Telemetry HUD
        item {
            HudGlassCard(borderColor = SoftTurquoise.copy(alpha = 0.4f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Sensors, contentDescription = null, tint = SoftTurquoise, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("LIVE SENSOR & HARDWARE HUD", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                    }
                    IconButton(
                        onClick = onRefreshTelemetry,
                        modifier = Modifier.testTag("refresh_telemetry_btn")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh hardware sensors", tint = ArcCyan)
                    }
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TelemetryChip(
                        icon = Icons.Filled.Explore,
                        label = "Compass",
                        value = if (tel.compassDegrees != null) "${tel.compassDegrees}° ${tel.compassCardinal}" else "N/A"
                    )
                    TelemetryChip(
                        icon = Icons.Filled.LightMode,
                        label = "Ambient",
                        value = tel.ambientLux?.let { "${it.roundToInt()} lx (${tel.ambientLightLabel})" } ?: tel.ambientLightLabel
                    )
                    TelemetryChip(
                        icon = Icons.Filled.Memory,
                        label = "RAM",
                        value = "${tel.ramUsedMb}/${tel.ramTotalMb} MB"
                    )
                    TelemetryChip(
                        icon = Icons.Filled.Storage,
                        label = "Disk Free",
                        value = String.format(Locale.US, "%.1f / %.0f GB", tel.storageFreeGb, tel.storageTotalGb)
                    )
                    TelemetryChip(
                        icon = Icons.Filled.Bolt,
                        label = "Motion / Thermal",
                        value = "${tel.motionState} • ${tel.thermalLabel}"
                    )
                }

                Spacer(Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onOpenVisionEyes,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("hub_open_vision_btn")
                    ) {
                        Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Vision Eyes")
                    }
                    OutlinedButton(
                        onClick = onToggleTorch,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("hub_toggle_torch_btn")
                    ) {
                        Icon(
                            imageVector = if (uiState.torchEnabled) Icons.Filled.FlashlightOn else Icons.Filled.FlashlightOff,
                            contentDescription = null,
                            tint = if (uiState.torchEnabled) WarningAmber else ArcCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (uiState.torchEnabled) "Torch On" else "Torch")
                    }
                    OutlinedButton(
                        onClick = onTriggerSosTorch,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("hub_sos_torch_btn")
                    ) {
                        Text("Flash SOS")
                    }
                    OutlinedButton(
                        onClick = onRunSpokenDiagnostics,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("hub_spoken_diag_btn")
                    ) {
                        Text("Voice Report")
                    }
                }
            }
        }

        // 4. Custom Voice Routines Manager
        item {
            HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.35f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("CUSTOM VOICE ROUTINES", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                    IconButton(
                        onClick = { showAddRoutineDialog = true },
                        modifier = Modifier.testTag("hub_add_routine_btn")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Add voice routine", tint = ProfitEmerald)
                    }
                }
                Text(
                    text = "Trigger multi-step jobs instantly with one phrase — e.g. \"Work Mode\" or \"Morning Brief\".",
                    style = MaterialTheme.typography.bodySmall,
                    color = jc.mutedSlate
                )
                Spacer(Modifier.height(8.dp))
                if (uiState.savedVoiceMacros.isEmpty()) {
                    Text(
                        text = "No custom voice routines yet. Tap + or say \"Save routine Work Mode to turn off Bluetooth and open Gmail\".",
                        style = MaterialTheme.typography.bodySmall,
                        color = jc.mutedSlate
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        uiState.savedVoiceMacros.forEach { macro ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x3310264C))
                                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "\"${macro.triggerPhrase}\"",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = ArcCyan,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = macro.stepsPrompt,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = jc.mutedSlate,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onRunVoiceMacro(macro) },
                                    modifier = Modifier.testTag("run_macro_${macro.id}")
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = "Run ${macro.triggerPhrase}", tint = ProfitEmerald)
                                }
                                IconButton(
                                    onClick = { onDeleteVoiceMacro(macro.id) },
                                    modifier = Modifier.testTag("delete_macro_${macro.id}")
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete ${macro.triggerPhrase}", tint = AlertCrimson)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddRoutineDialog) {
        var triggerDraft by remember { mutableStateOf("") }
        var stepsDraft by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddRoutineDialog = false },
            title = { Text("New Voice Routine") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = triggerDraft,
                        onValueChange = { triggerDraft = it },
                        label = { Text("Wake Command (e.g. Trading Desk)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = stepsDraft,
                        onValueChange = { stepsDraft = it },
                        label = { Text("Chained Actions (e.g. Open TradingView and read notifications)") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (triggerDraft.isNotBlank() && stepsDraft.isNotBlank()) {
                            onSaveVoiceMacro(triggerDraft.trim(), stepsDraft.trim())
                            showAddRoutineDialog = false
                        }
                    }
                ) {
                    Text("Save Routine")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddRoutineDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun TelemetryChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String
) {
    val jc = LocalJarvisColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x380A1936))
            .border(1.dp, ArcCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Icon(icon, contentDescription = null, tint = ArcCyan, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelSmall, color = jc.mutedSlate)
            Text(value, style = MaterialTheme.typography.labelMedium, color = Color.White, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun NeuralPackRow(
    title: String,
    subtitle: String,
    item: OfflineModelItemState,
    tagPrefix: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val jc = LocalJarvisColors.current
    val badgeColor = when (item.stage) {
        ModelInstallStage.INSTALLED -> ProfitEmerald
        ModelInstallStage.DOWNLOADING, ModelInstallStage.EXTRACTING -> ArcCyan
        ModelInstallStage.ERROR -> AlertCrimson
        ModelInstallStage.NOT_INSTALLED -> WarningAmber
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x3A091730))
            .border(1.dp, ArcCyan.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Color.White, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            StatusBadge(text = item.stage.name.replace('_', ' '), color = badgeColor)
        }
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = jc.mutedSlate)

        when (item.stage) {
            ModelInstallStage.DOWNLOADING, ModelInstallStage.EXTRACTING -> {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { item.progressFraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${OfflineModelManager.formatMb(item.downloadedBytes)} / ${OfflineModelManager.formatMb(item.totalBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = ArcCyan
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth().testTag("hub_cancel_${tagPrefix}_btn")
                ) { Text("Pause Download") }
            }
            ModelInstallStage.INSTALLED -> {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Installed (${OfflineModelManager.formatMb(item.installedSizeBytes)})",
                        style = MaterialTheme.typography.labelMedium,
                        color = ProfitEmerald
                    )
                    OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("hub_delete_${tagPrefix}_btn")
                    ) { Text("Remove") }
                }
            }
            ModelInstallStage.ERROR, ModelInstallStage.NOT_INSTALLED -> {
                item.errorMessage?.let { err ->
                    Text(err, style = MaterialTheme.typography.labelSmall, color = AlertCrimson)
                }
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = onDownload,
                    modifier = Modifier.fillMaxWidth().testTag("hub_download_${tagPrefix}_btn")
                ) {
                    Text(if (item.downloadedBytes > 0L) "Resume (${OfflineModelManager.formatMb(item.downloadedBytes)})" else "Download Pack")
                }
            }
        }
    }
}
