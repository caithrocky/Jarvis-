package com.example.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.PackageInfoCompat
import com.example.assistant.AccessibilityHealthState
import com.example.assistant.ModelInstallStage
import com.example.assistant.OfflineModelItemState
import com.example.assistant.OfflineModelManager
import com.example.data.local.JarvisUserSettings
import com.example.domain.model.AiModelOption
import com.example.domain.model.VoicePersonality
import com.example.plugins.PluginAuthType
import com.example.plugins.PluginDefinition
import com.example.ui.JarvisUiState
import com.example.ui.components.AddCustomPluginDialog
import com.example.ui.components.ConnectPluginDialog
import com.example.ui.components.HudGlassCard
import com.example.ui.components.PluginBrowserDialog
import com.example.ui.components.PluginsHubSettingsCard
import com.example.ui.components.ScreenHelperDisclosureDialog
import com.example.ui.components.StatusBadge
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LocalJarvisColors
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.WarningAmber
import kotlin.math.hypot

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    uiState: JarvisUiState,
    settings: JarvisUserSettings,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationAccessSettings: () -> Unit,
    onToggleFloatingOrb: (Boolean) -> Unit,
    onLaunchFloatingOrbNow: () -> Unit,
    onUpdateOrbInactivityTimeout: (Int) -> Unit,
    onSelectModel: (String) -> Unit,
    onSelectVoicePersonality: (VoicePersonality) -> Unit,
    onUpdateVoiceSpeed: (Float) -> Unit,
    onToggleAlwaysOn: (Boolean) -> Unit,
    onToggleVoiceOutput: (Boolean) -> Unit,
    onToggleRoboticFallback: (Boolean) -> Unit = {},
    onPreviewVoice: () -> Unit,
    onToggleMemory: (Boolean) -> Unit,
    onClearMemories: () -> Unit,
    onClearChat: () -> Unit,
    onToggleHighContrastHud: (Boolean) -> Unit,
    onTestNvidiaConnection: () -> Unit,
    onTriggerManualUpdateCheck: () -> Unit,
    onToggleShowTapIndicator: (Boolean) -> Unit,
    onToggleShowHighlightIndicator: (Boolean) -> Unit,
    onToggleShowScrollIndicator: (Boolean) -> Unit,
    onToggleFuturisticHudMode: (Boolean) -> Unit,
    onToggleVoiceBiometricLock: (Boolean) -> Unit,
    onToggleVoiceFluAdaptation: (Boolean) -> Unit,
    onEnrollOwnerVoice: () -> Unit,
    onVerifyOwnerVoice: () -> Unit,
    onClearOwnerVoice: () -> Unit,
    onToggleAutoLearnDaily: (Boolean) -> Unit,
    onStudyDeviceNow: () -> Unit,
    onToggleKeepScreenAwake: (Boolean) -> Unit,
    onToggleDeviceUnlockEnabled: (Boolean) -> Unit,
    onSaveSafeWord: (String) -> Unit,
    onSaveUnlockPin: (String) -> Unit = {},
    onSaveUnlockPattern: (List<Int>) -> Unit,
    onClearUnlockCredentials: () -> Unit,
    onSaveNvidiaNimKey: (String) -> Unit,
    onClearNvidiaNimKeyOverride: () -> Unit,
    onToggleAutoOfflineSwitch: (Boolean) -> Unit,
    onDownloadLfmModel: () -> Unit,
    onCancelLfmDownload: () -> Unit,
    onDeleteLfmModel: () -> Unit,
    onDownloadVoskModel: () -> Unit,
    onCancelVoskDownload: () -> Unit,
    onDeleteVoskModel: () -> Unit,
    onDownloadStarterNeuralCore: () -> Unit = {},
    onDownloadExtraPack: (String) -> Unit = {},
    onCancelExtraPack: (String) -> Unit = {},
    onDeleteExtraPack: (String) -> Unit = {},
    onSelectActiveOfflineBrain: (String) -> Unit = {},
    onAddQuickSettingsTile: () -> Unit = {},
    onOpenPluginConnect: (PluginDefinition) -> Unit = {},
    onDismissPluginConnect: () -> Unit = {},
    onVerifyPluginConnection: (PluginDefinition, String, String, String, String, String, String, String, String) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    onConnectPlugin: (PluginDefinition, String, String, String, String, String, String, String, String) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    onDisconnectPlugin: (String) -> Unit = {},
    onAddCustomPlugin: (String, String, String, String, String, PluginAuthType, String, String, String, String, String) -> Unit = { _, _, _, _, _, _, _, _, _, _, _ -> },
    onRemoveCustomPlugin: (String) -> Unit = {},
    onQuickTogglePlugin: (PluginDefinition) -> Unit = {},
    onConnectPluginAppBridge: (PluginDefinition) -> Unit = {},
    onAddCustomNickname: (String) -> Unit = {},
    onUpdateCustomNickname: (String, String) -> Unit = { _, _ -> },
    onRemoveCustomNickname: (String) -> Unit = {},
    onResetDefaultNicknames: () -> Unit = {},
    onScanAndAutoSelectBestModel: () -> Unit = {},
    onRefreshInstalledVoices: () -> Unit = {},
    onSelectLocalVoice: (String) -> Unit = {},
    onPreviewLocalVoice: (String) -> Unit = {},
    onSaveKokoroServerUrl: (String) -> Unit = {},
    onTestKokoroServerUrl: (String) -> Unit = {},
    onSelectVoiceTonePreset: (String) -> Unit = {},
    onTogglePreferLocalNeuralVoice: (Boolean) -> Unit = {},
    onToggleAnnounceIncomingCalls: (Boolean) -> Unit = {},
    onToggleAutoTrackActivityHistory: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val jc = LocalJarvisColors.current
    var showScreenDisclosure by remember { mutableStateOf(false) }
    var showAllPluginsBrowser by remember { mutableStateOf(false) }
    var showAddCustomPluginDialog by remember { mutableStateOf(false) }
    var showAddNicknameDialog by remember { mutableStateOf(false) }
    var editingNicknameTarget by remember { mutableStateOf<String?>(null) }
    var nicknameDraft by remember { mutableStateOf("") }
    var callPermTick by remember { mutableStateOf(0) }
    val callPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        callPermTick++
    }
    val hasCallAnswerPerm = remember(callPermTick) {
        com.example.assistant.CallControlManager.hasCallAnswerPermission(context) &&
            com.example.assistant.CallControlManager.hasPhoneStatePermission(context)
    }

    val (installedVersionName, installedVersionCode) = remember {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            (info.versionName ?: "1.0") to PackageInfoCompat.getLongVersionCode(info)
        }.getOrDefault("1.0" to 1L)
    }
    val isBatteryUnrestricted = remember(uiState) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column {
                Text("SYSTEM SETTINGS", style = MaterialTheme.typography.headlineMedium, color = ElectricBlue)
                Text(
                    "Permissions health, companion Mini Orb, NVIDIA NIM AI & voice, GitHub sync",
                    style = MaterialTheme.typography.bodyMedium,
                    color = jc.mutedSlate
                )
            }
        }

        // Permissions & Background Health Dashboard
        item {
            HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.36f)) {
                Text("PERMISSIONS & BACKGROUND HEALTH", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                Spacer(Modifier.height(8.dp))
                PermissionHealthRow(
                    label = "Microphone (Voice & Wake Word)",
                    granted = hasMicPermission,
                    actionLabel = if (hasMicPermission) "Granted" else "Allow",
                    onAction = onRequestMicPermission
                )
                PermissionHealthRow(
                    label = "Display Over Other Apps (Mini Orb)",
                    granted = uiState.hasOverlayPermission,
                    actionLabel = if (uiState.hasOverlayPermission) "Allowed" else "Allow",
                    onAction = onRequestOverlayPermission
                )
                val accState = uiState.accessibilityHealthState
                val accColor = when (accState) {
                    AccessibilityHealthState.OPERATIONAL, AccessibilityHealthState.CONNECTED -> ProfitEmerald
                    AccessibilityHealthState.CONNECTING -> ArcCyan
                    AccessibilityHealthState.MALFUNCTION_DETECTED -> MaterialTheme.colorScheme.error
                    else -> WarningAmber
                }
                val accActionLabel = when (accState) {
                    AccessibilityHealthState.OPERATIONAL -> "Operational"
                    AccessibilityHealthState.CONNECTED -> "Connected"
                    AccessibilityHealthState.CONNECTING -> "Binding"
                    AccessibilityHealthState.MALFUNCTION_DETECTED -> "Repair"
                    AccessibilityHealthState.PERMISSION_ENABLED_NOT_CONNECTED -> "Rebind"
                    AccessibilityHealthState.PERMISSION_DISABLED -> "Enable"
                }
                PermissionHealthRow(
                    label = "Screen Helper (UI & Social Automation)",
                    granted = uiState.isScreenHelperEnabled,
                    actionLabel = accActionLabel,
                    onAction = { showScreenDisclosure = true },
                    statusText = uiState.accessibilityStatusDetail,
                    statusColor = accColor
                )
                PermissionHealthRow(
                    label = "Notification Access (Missed Calls & Texts)",
                    granted = uiState.hasNotificationAccess,
                    actionLabel = if (uiState.hasNotificationAccess) "Connected" else "Enable",
                    onAction = onOpenNotificationAccessSettings
                )
                PermissionHealthRow(
                    label = "Phone Calls (Hands-Free Answer & Decline)",
                    granted = hasCallAnswerPerm,
                    actionLabel = if (hasCallAnswerPerm) "Granted" else "Allow",
                    onAction = {
                        val perms = buildList {
                            add(Manifest.permission.READ_PHONE_STATE)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                add(Manifest.permission.ANSWER_PHONE_CALLS)
                            }
                        }.toTypedArray()
                        callPermLauncher.launch(perms)
                    },
                    statusText = if (hasCallAnswerPerm) {
                        "Ready — say \"Answer the call\", \"Decline\", or \"Speakerphone on\""
                    } else {
                        "Grant to announce & answer incoming phone calls hands-free"
                    },
                    statusColor = if (hasCallAnswerPerm) ProfitEmerald else WarningAmber,
                    testTag = "grant_call_control_btn"
                )
                PermissionHealthRow(
                    label = "Built-In Device Plugin (Closed-App Wake & Orb)",
                    granted = isBatteryUnrestricted && uiState.isScreenHelperEnabled && uiState.hasOverlayPermission,
                    actionLabel = if (isBatteryUnrestricted) "Unrestricted" else "Install",
                    onAction = {
                        if (isBatteryUnrestricted) {
                            onAddQuickSettingsTile()
                        } else {
                            val launched = runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                                true
                            }.getOrDefault(false)
                            if (!launched) {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                }
                            }
                        }
                    },
                    testTag = "install_device_plugin_btn"
                )
                PermissionHealthRow(
                    label = "System Quick Tile (ZYRAX Listen)",
                    granted = settings.wakeWordEnabled && hasMicPermission && !uiState.isMicMuted,
                    actionLabel = "Add Tile",
                    onAction = onAddQuickSettingsTile,
                    statusText = if (settings.wakeWordEnabled && hasMicPermission && !uiState.isMicMuted) {
                        "Listening • Toggle from swipe-down Quick Settings even when ZYRAX is closed"
                    } else {
                        "Add \"ZYRAX Listen\" to Quick Settings for 1-tap background listening"
                    },
                    statusColor = if (settings.wakeWordEnabled && hasMicPermission && !uiState.isMicMuted) {
                        ProfitEmerald
                    } else {
                        ArcCyan
                    },
                    testTag = "add_quick_tile_btn"
                )
                PermissionHealthRow(
                    label = "Default Digital Assistant (Closed-App & Screen-Off Wake)",
                    granted = uiState.isDefaultDigitalAssistant,
                    actionLabel = if (uiState.isDefaultDigitalAssistant) "Default" else "Set Default",
                    onAction = {
                        val launched = runCatching {
                            context.startActivity(
                                com.example.voice.ZyraxVoiceInteractionService.buildRequestDefaultAssistantIntent(context)
                            )
                            true
                        }.getOrDefault(false)
                        if (!launched) {
                            runCatching { context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                        }
                    },
                    statusText = if (uiState.isDefaultDigitalAssistant) {
                        "OS Assistant bound • Closed-app wake, lock-screen trigger & Android Assist context active"
                    } else {
                        "Set ZYRAX as Digital Assistant for full closed-app voice wake & hardware triggers"
                    },
                    statusColor = if (uiState.isDefaultDigitalAssistant) ProfitEmerald else ArcCyan,
                    testTag = "default_assistant_health_btn"
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Built-In Plugin, Default Assistant & Quick Tile: Keeps \"Hey ZYRAX\" and calling ZYRAX by name active even when the app is off or after a reboot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = jc.mutedSlate
                )
            }
        }

        // AI Plugins & Integrations Hub (Gmail, GitHub, Workspace, MCP, Trading, Unlimited Custom)
        item {
            PluginsHubSettingsCard(
                allPlugins = uiState.allPlugins,
                connectedPlugins = uiState.connectedPlugins,
                onOpenPluginConnect = onOpenPluginConnect,
                onOpenFullCatalog = { showAllPluginsBrowser = true },
                onOpenAddCustomPlugin = { showAddCustomPluginDialog = true },
                onQuickTogglePlugin = onQuickTogglePlugin
            )
        }

        // App Updates & GitHub Release Sync
        item {
            HudGlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("APP UPDATES & GITHUB SYNC", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                    StatusBadge(
                        text = "v$installedVersionName ($installedVersionCode)",
                        color = ElectricBlue
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Installed build: v$installedVersionName (code $installedVersionCode). GitHub Actions APKs use repository Secrets to bundle your NVIDIA NIM key and release signature.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = jc.mutedSlate
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onTriggerManualUpdateCheck,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("check_updates_now_btn")
                ) {
                    Text("Check GitHub for Update Now")
                }
            }
        }

        // Floating Mini-Orb & Screen Helper Plugin
        item {
            HudGlassCard {
                Text("FLOATING MINI-ORB & SCREEN PLUGIN", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                Spacer(Modifier.height(8.dp))
                SettingToggleRow(
                    title = "Floating Mini-Orb on Wake",
                    subtitle = if (uiState.hasOverlayPermission) {
                        "Auto-opens glowing companion Mini Orb when Full App is closed and you say \"Hey ZYRAX\""
                    } else {
                        "Grant 'Display over other apps' permission to float over screens"
                    },
                    checked = settings.floatingOrbEnabled && uiState.hasOverlayPermission,
                    onCheckedChange = { want ->
                        if (want && !uiState.hasOverlayPermission) {
                            onRequestOverlayPermission()
                        } else {
                            onToggleFloatingOrb(want)
                        }
                    }
                )
                Text(
                    text = "Mini Orb Auto-Sleep Timeout: ${settings.orbInactivityTimeoutSeconds}s",
                    style = MaterialTheme.typography.labelMedium
                )
                Slider(
                    value = settings.orbInactivityTimeoutSeconds.toFloat(),
                    onValueChange = { onUpdateOrbInactivityTimeout(it.toInt()) },
                    valueRange = 15f..300f
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (!uiState.hasOverlayPermission) onRequestOverlayPermission() else onLaunchFloatingOrbNow()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_launch_orb_btn")
                    ) {
                        Text(if (uiState.hasOverlayPermission) "Open Mini-Orb Now" else "Allow Floating Orb")
                    }
                    OutlinedButton(
                        onClick = { showScreenDisclosure = true },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_accessibility_btn")
                    ) {
                        val btnText = when (uiState.accessibilityHealthState) {
                            AccessibilityHealthState.OPERATIONAL -> "Helper: Operational"
                            AccessibilityHealthState.CONNECTED -> "Helper: Connected"
                            AccessibilityHealthState.CONNECTING -> "Helper: Binding"
                            AccessibilityHealthState.MALFUNCTION_DETECTED -> "Repair Helper"
                            AccessibilityHealthState.PERMISSION_ENABLED_NOT_CONNECTED -> "Rebind Helper"
                            AccessibilityHealthState.PERMISSION_DISABLED -> "Enable Screen Helper"
                        }
                        Text(btnText)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        val launched = runCatching {
                            context.startActivity(
                                com.example.voice.ZyraxVoiceInteractionService.buildRequestDefaultAssistantIntent(context)
                            )
                            true
                        }.getOrDefault(false)
                        if (!launched) {
                            runCatching { context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("default_assistant_settings_btn")
                ) {
                    Text(
                        if (uiState.isDefaultDigitalAssistant) {
                            "ZYRAX is Default Digital Assistant ✓"
                        } else {
                            "Set ZYRAX as Default Digital Assistant"
                        }
                    )
                }
            }
        }

        // NVIDIA NIM Intelligence Model (in-app editable Keystore override + Build/GitHub Secrets)
        item {
            var nimKeyDraft by remember { mutableStateOf("") }
            var showNimKey by remember { mutableStateOf(false) }

            HudGlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "NVIDIA NIM INTELLIGENCE MODEL",
                        style = MaterialTheme.typography.titleMedium,
                        color = ArcCyan,
                        modifier = Modifier.weight(1f)
                    )
                    StatusBadge(
                        text = uiState.nvidiaNimKeySource.uppercase(),
                        color = if (uiState.hasBuildConfigNvidiaKey || uiState.hasRuntimeNvidiaKeyOverride) {
                            ProfitEmerald
                        } else {
                            WarningAmber
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                AiModelOption.catalog.forEach { opt ->
                    val selected = settings.selectedModelId == opt.id
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(opt.displayName, style = MaterialTheme.typography.titleMedium)
                            Text(opt.roleDescription, style = MaterialTheme.typography.bodyMedium, color = jc.mutedSlate)
                        }
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectModel(opt.id) },
                            label = { Text(if (selected) "ACTIVE" else "USE") }
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "API Key Source: ${uiState.nvidiaNimKeySource}. Keys saved here are encrypted in Android Keystore and persist across GitHub APK updates.",
                    style = MaterialTheme.typography.bodySmall,
                    color = jc.mutedSlate
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = nimKeyDraft,
                    onValueChange = { nimKeyDraft = it },
                    label = { Text("Enter or Update NVIDIA NIM API Key") },
                    placeholder = { Text("nvapi-...") },
                    singleLine = true,
                    visualTransformation = if (showNimKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showNimKey = !showNimKey }) {
                            Icon(
                                imageVector = if (showNimKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showNimKey) "Hide API key" else "Show API key"
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("nvidia_nim_key_input")
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onSaveNvidiaNimKey(nimKeyDraft)
                            if (nimKeyDraft.trim().length >= 12) {
                                nimKeyDraft = ""
                            }
                        },
                        enabled = nimKeyDraft.trim().isNotBlank(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_nvidia_nim_key_btn")
                    ) {
                        Text("Save Key")
                    }
                    if (uiState.hasRuntimeNvidiaKeyOverride) {
                        OutlinedButton(
                            onClick = {
                                nimKeyDraft = ""
                                onClearNvidiaNimKeyOverride()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("clear_nvidia_nim_key_btn")
                        ) {
                            Text(if (uiState.hasBuildConfigNvidiaKey) "Use Build Key" else "Clear Key")
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onScanAndAutoSelectBestModel,
                        enabled = !uiState.isScanningModels,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("scan_api_models_btn")
                    ) {
                        Text(if (uiState.isScanningModels) "Scanning..." else "Scan & Pick Best")
                    }
                    OutlinedButton(
                        onClick = onTestNvidiaConnection,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("test_nvidia_nim_btn")
                    ) { Text("Test NIM") }
                }
                uiState.modelScanSummary?.let { summary ->
                    Spacer(Modifier.height(6.dp))
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                }
                if (uiState.scannedModels.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Discovered Models via API Key (${uiState.scannedModels.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = ArcCyan
                    )
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        uiState.scannedModels.take(12).forEach { model ->
                            val isSelected = settings.selectedModelId == model.id
                            FilterChip(
                                selected = isSelected,
                                onClick = { onSelectModel(model.id) },
                                label = { Text("${model.tierBadge} • ${model.displayName.take(24)}") },
                                modifier = Modifier.testTag("scanned_model_${model.id.hashCode()}")
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (uiState.hasBuildConfigNvidiaKey || uiState.hasRuntimeNvidiaKeyOverride) {
                        "NVIDIA NIM & Magpie Voice Status: Key Active (${uiState.nvidiaNimKeySource})"
                    } else {
                        "No NVIDIA NIM Key yet — paste your nvapi-... key above, or add NVIDIA_NIM_API_KEY in GitHub Repo Actions Secrets for release APKs."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (uiState.hasBuildConfigNvidiaKey || uiState.hasRuntimeNvidiaKeyOverride) ProfitEmerald else WarningAmber
                )
                uiState.diagnosticResult?.let { diag ->
                    Spacer(Modifier.height(6.dp))
                    Text(diag, style = MaterialTheme.typography.labelMedium, color = ArcCyan)
                }
            }
        }

        // Offline AI Neural Core (>=500MB Multi-Brain Suite) & Offline Speech Recognition (Vosk)
        item {
            val offlineState = uiState.offlineModelsState
            val lfmItem = offlineState.lfmModel
            val voskItem = offlineState.voskSttModel
            val activeEngineBadge = when {
                uiState.isOnline -> "ONLINE: NIM"
                settings.autoOfflineSwitchEnabled && uiState.isLfmOfflineReady -> "AUTO-OFFLINE: READY"
                else -> "OFFLINE: CORE"
            }
            val activeEngineColor = when {
                uiState.isOnline -> ElectricBlue
                settings.autoOfflineSwitchEnabled && uiState.isLfmOfflineReady -> ProfitEmerald
                else -> WarningAmber
            }
            val targetProgress = (offlineState.totalFootprintBytes.toFloat() / (500f * 1024f * 1024f)).coerceIn(0.04f, 1f)

            HudGlassCard(borderColor = ProfitEmerald.copy(alpha = 0.35f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "OFFLINE NEURAL CORE (500MB+)",
                        style = MaterialTheme.typography.titleMedium,
                        color = ArcCyan,
                        modifier = Modifier.weight(1f)
                    )
                    StatusBadge(text = activeEngineBadge, color = activeEngineColor)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Footprint: ${OfflineModelManager.formatMb(offlineState.totalFootprintBytes)} / 500 MB Target " +
                        "(App ${OfflineModelManager.formatMb(offlineState.appBinaryBytes)} + Weights ${OfflineModelManager.formatMb(offlineState.installedNeuralBytes)})",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (offlineState.meets500MbCoreTarget) ProfitEmerald else jc.mutedSlate
                )
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { targetProgress },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (offlineState.meets500MbCoreTarget) ProfitEmerald else ArcCyan
                )
                if (!offlineState.meets500MbCoreTarget) {
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = onDownloadStarterNeuralCore,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_install_starter_core_btn")
                    ) {
                        Text("Install 772MB+ Offline Neural Core (LFM2.5 + Vosk)")
                    }
                }
                Spacer(Modifier.height(8.dp))
                SettingToggleRow(
                    title = "Auto-Switch to Local Neural Brain",
                    subtitle = "Automatically runs your active on-device GGUF brain whenever internet is offline or NIM is unavailable",
                    checked = settings.autoOfflineSwitchEnabled,
                    onCheckedChange = onToggleAutoOfflineSwitch,
                    testTag = "toggle_auto_offline_switch"
                )

                Text("Active Local Brain", style = MaterialTheme.typography.labelLarge, color = ArcCyan)
                Spacer(Modifier.height(4.dp))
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
                    brainChoices.forEach { (id, label) ->
                        FilterChip(
                            selected = settings.activeOfflineBrainId == id,
                            onClick = { onSelectActiveOfflineBrain(id) },
                            label = { Text(label) }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                OfflineModelRow(
                    title = "LFM2.5 1.2B Instruct (GGUF Q4_K_M)",
                    subtitle = "Balanced autonomous device & reasoning brain (~731 MB, arm64)",
                    item = lfmItem,
                    downloadButtonTag = "download_lfm_model_btn",
                    cancelButtonTag = "cancel_lfm_model_btn",
                    deleteButtonTag = "delete_lfm_model_btn",
                    onDownload = onDownloadLfmModel,
                    onCancel = onCancelLfmDownload,
                    onDelete = onDeleteLfmModel
                )
                OfflineModelManager.EXTRA_GGUF_PACKS.forEach { spec ->
                    Spacer(Modifier.height(10.dp))
                    val extraItem = offlineState.extraPacks[spec.id]
                        ?: com.example.assistant.OfflineModelItemState(totalBytes = spec.approxBytes)
                    OfflineModelRow(
                        title = spec.displayName,
                        subtitle = spec.roleSummary,
                        item = extraItem,
                        downloadButtonTag = "download_${spec.id}_btn",
                        cancelButtonTag = "cancel_${spec.id}_btn",
                        deleteButtonTag = "delete_${spec.id}_btn",
                        onDownload = { onDownloadExtraPack(spec.id) },
                        onCancel = { onCancelExtraPack(spec.id) },
                        onDelete = { onDeleteExtraPack(spec.id) }
                    )
                }
                Spacer(Modifier.height(10.dp))
                OfflineModelRow(
                    title = "Vosk Offline Speech Recognition (EN-US)",
                    subtitle = "Hands-free standby & command voice intake offline (~41 MB)",
                    item = voskItem,
                    downloadButtonTag = "download_vosk_model_btn",
                    cancelButtonTag = "cancel_vosk_model_btn",
                    deleteButtonTag = "delete_vosk_model_btn",
                    onDownload = onDownloadVoskModel,
                    onCancel = onCancelVoskDownload,
                    onDelete = onDeleteVoskModel
                )
            }
        }

        // Voice & Always-On Activation
        item {
            HudGlassCard {
                Text("VOICE & ALWAYS-ON ACTIVATION", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                Spacer(Modifier.height(8.dp))
                SettingToggleRow(
                    title = "Always-On \"Hey ZYRAX\" Listener",
                    subtitle = "Runs foreground microphone service with sleep wake-lock even when screen is off",
                    checked = settings.wakeWordEnabled,
                    onCheckedChange = { want ->
                        if (want && !hasMicPermission) onRequestMicPermission() else onToggleAlwaysOn(want)
                    }
                )
                SettingToggleRow(
                    title = "Keep Screen Awake While Active",
                    subtitle = "Prevents phone auto-sleep while ZYRAX is active unless you say \"Make the device sleep\"",
                    checked = settings.keepScreenAwakeWhileActive,
                    onCheckedChange = onToggleKeepScreenAwake,
                    testTag = "toggle_keep_screen_awake"
                )
                SettingToggleRow(
                    title = "Spoken Human Neural Responses",
                    subtitle = "Uses only NVIDIA Magpie, 44 free Microsoft Edge Neural voices (no key), and 54 Kokoro-82M Studio voices via your Kokoro server URL",
                    checked = settings.voiceOutputEnabled,
                    onCheckedChange = onToggleVoiceOutput
                )
                Spacer(Modifier.height(8.dp))
                Text("NVIDIA Magpie TTS Voices (${VoicePersonality.entries.size} Human Voices)", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VoicePersonality.entries.forEach { vp ->
                        FilterChip(
                            selected = settings.voicePersonality == vp,
                            onClick = { onSelectVoicePersonality(vp) },
                            label = { Text(vp.label) }
                        )
                    }
                }
                SettingToggleRow(
                    title = "Announce Incoming Calls Hands-Free",
                    subtitle = "Speaks caller name/number so you can reply \"Answer\" or \"Decline\" without touching the phone",
                    checked = settings.announceIncomingCalls,
                    onCheckedChange = onToggleAnnounceIncomingCalls,
                    testTag = "toggle_announce_incoming_calls"
                )
                SettingToggleRow(
                    title = "Auto-Track Activity History",
                    subtitle = "Saves commands, calls, apps, plugins & model scans locally for recall and 1-tap repeat",
                    checked = settings.autoTrackActivityHistory,
                    onCheckedChange = onToggleAutoTrackActivityHistory,
                    testTag = "toggle_auto_track_history"
                )
                SettingToggleRow(
                    title = "Use Free Edge Neural / Kokoro-82M Voice Primary",
                    subtitle = "Speaks with your chosen free human voice below (sentence chunking + offline MP3 cache; zero robotic TTS)",
                    checked = settings.preferLocalNeuralVoice,
                    onCheckedChange = onTogglePreferLocalNeuralVoice,
                    testTag = "toggle_prefer_local_neural_voice"
                )
                Spacer(Modifier.height(8.dp))
                var kokoroUrlDraft by remember(settings.kokoroServerUrl) { mutableStateOf(settings.kokoroServerUrl) }
                Text("Kokoro-82M Server URL (Optional)", style = MaterialTheme.typography.labelLarge, color = ArcCyan)
                Spacer(Modifier.height(2.dp))
                Text(
                    "All 44 Edge Neural voices work free with zero key. To use the 54 Kokoro-82M Studio voices, enter your OpenAI-compatible Kokoro server URL (e.g. http://192.168.1.50:8880).",
                    style = MaterialTheme.typography.bodySmall,
                    color = jc.mutedSlate
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = kokoroUrlDraft,
                    onValueChange = { kokoroUrlDraft = it },
                    label = { Text("Kokoro-82M Base URL") },
                    placeholder = { Text("https://your-kokoro-server.example") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("kokoro_server_url_input")
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onSaveKokoroServerUrl(kokoroUrlDraft) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_kokoro_url_btn")
                    ) {
                        Text("Save URL")
                    }
                    OutlinedButton(
                        onClick = { onTestKokoroServerUrl(kokoroUrlDraft) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("test_kokoro_url_btn")
                    ) {
                        Text("Test Server")
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Voice Tone Preset", style = MaterialTheme.typography.labelLarge, color = ArcCyan)
                Spacer(Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    com.example.voice.VoiceTonePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = settings.voiceTonePresetId == preset.id,
                            onClick = { onSelectVoiceTonePreset(preset.id) },
                            label = { Text(preset.label) },
                            modifier = Modifier.testTag("tone_preset_${preset.id}")
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                var voiceEngineFilter by remember { mutableIntStateOf(0) } // 0=All, 1=Edge Neural, 2=Kokoro-82M
                var voiceSearchQuery by remember { mutableStateOf("") }
                val edgeCount = remember(uiState.availableLocalVoices) {
                    uiState.availableLocalVoices.count { it.badge == "EDGE NEURAL" }
                }
                val kokoroCount = remember(uiState.availableLocalVoices) {
                    uiState.availableLocalVoices.count { it.badge == "KOKORO-82M" }
                }
                val filteredVoices = remember(uiState.availableLocalVoices, voiceEngineFilter, voiceSearchQuery) {
                    val q = voiceSearchQuery.trim().lowercase()
                    uiState.availableLocalVoices.filter { v ->
                        val engineMatch = when (voiceEngineFilter) {
                            1 -> v.badge == "EDGE NEURAL"
                            2 -> v.badge == "KOKORO-82M"
                            else -> true
                        }
                        val queryMatch = q.isEmpty() ||
                            v.displayName.lowercase().contains(q) ||
                            v.localeTag.lowercase().contains(q) ||
                            v.id.lowercase().contains(q)
                        engineMatch && queryMatch
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Free Human Neural Voices (${uiState.availableLocalVoices.size} Total)",
                        style = MaterialTheme.typography.labelLarge,
                        color = ArcCyan
                    )
                    IconButton(
                        onClick = onRefreshInstalledVoices,
                        modifier = Modifier.testTag("refresh_local_voices_btn")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh free neural voices")
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilterChip(
                        selected = voiceEngineFilter == 0,
                        onClick = { voiceEngineFilter = 0 },
                        label = { Text("All (${uiState.availableLocalVoices.size})") },
                        modifier = Modifier.testTag("voice_filter_all")
                    )
                    FilterChip(
                        selected = voiceEngineFilter == 1,
                        onClick = { voiceEngineFilter = 1 },
                        label = { Text("Edge Neural ($edgeCount)") },
                        modifier = Modifier.testTag("voice_filter_edge")
                    )
                    FilterChip(
                        selected = voiceEngineFilter == 2,
                        onClick = { voiceEngineFilter = 2 },
                        label = { Text("Kokoro-82M ($kokoroCount)") },
                        modifier = Modifier.testTag("voice_filter_kokoro")
                    )
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = voiceSearchQuery,
                    onValueChange = { voiceSearchQuery = it },
                    label = { Text("Search voices or accents (e.g. Ryan, UK, KE, Swahili, Heart)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("voice_search_input")
                )
                Spacer(Modifier.height(6.dp))
                if (filteredVoices.isEmpty()) {
                    Text(
                        if (uiState.availableLocalVoices.isEmpty()) {
                            "Tap Refresh to load all 44 Edge Neural & 54 Kokoro-82M Studio voices."
                        } else {
                            "No voices match \"$voiceSearchQuery\"."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = jc.mutedSlate
                    )
                } else {
                    Text(
                        "Showing ${filteredVoices.size} of ${uiState.availableLocalVoices.size} voices — scroll to browse all",
                        style = MaterialTheme.typography.labelSmall,
                        color = jc.mutedSlate
                    )
                    Spacer(Modifier.height(4.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        filteredVoices.forEach { voiceOpt ->
                            val isSelected = settings.selectedLocalVoiceId == voiceOpt.id
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(voiceOpt.displayName, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "${voiceOpt.badge} • ${voiceOpt.localeTag}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (voiceOpt.badge == "KOKORO-82M") ArcCyan else ProfitEmerald
                                    )
                                }
                                IconButton(
                                    onClick = { onPreviewLocalVoice(voiceOpt.id) },
                                    modifier = Modifier.testTag("preview_local_voice_${voiceOpt.id.hashCode()}")
                                ) {
                                    Icon(Icons.Filled.VolumeUp, contentDescription = "Preview ${voiceOpt.displayName}")
                                }
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        onSelectLocalVoice(voiceOpt.id)
                                        onTogglePreferLocalNeuralVoice(true)
                                    },
                                    label = { Text(if (isSelected) "ACTIVE" else "USE") }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Voice Speed: ${"%.2f".format(settings.voiceSpeed)}x", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = settings.voiceSpeed,
                    onValueChange = onUpdateVoiceSpeed,
                    valueRange = 0.75f..1.45f
                )
                Button(
                    onClick = onPreviewVoice,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("preview_jarvis_voice_btn")
                ) {
                    Text("Preview Active ZYRAX Voice")
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Wake Word Nicknames (${settings.customNicknames.size})", style = MaterialTheme.typography.labelLarge)
                    TextButton(
                        onClick = onResetDefaultNicknames,
                        modifier = Modifier.testTag("reset_nicknames_btn")
                    ) {
                        Text("Reset Defaults")
                    }
                }
                Text(
                    "Say \"Hey <nickname>\" or just call any nickname to wake ZYRAX hands-free",
                    style = MaterialTheme.typography.bodySmall,
                    color = jc.mutedSlate
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    settings.customNicknames.forEach { nick ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, ArcCyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp)
                        ) {
                            Text(nick, style = MaterialTheme.typography.labelMedium, color = ArcCyan)
                            IconButton(
                                onClick = {
                                    editingNicknameTarget = nick
                                    nicknameDraft = nick
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("edit_nickname_$nick")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Edit,
                                    contentDescription = "Edit nickname $nick",
                                    tint = ElectricBlue,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(
                                onClick = { onRemoveCustomNickname(nick) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("remove_nickname_$nick")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Remove nickname $nick",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        nicknameDraft = ""
                        showAddNicknameDialog = true
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_nickname_btn")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Custom Wake Nickname")
                }

                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Battery Optimization Settings (Unrestricted Listening)")
                }
            }
        }

        // Owner Voiceprint & Flu Adaptation ("Under Me")
        item {
            HudGlassCard(borderColor = ElectricBlue.copy(alpha = 0.35f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("OWNER VOICE ID & FLU ADAPTATION", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                    StatusBadge(
                        text = if (uiState.voiceEnrolled) "ENROLLED" else "OPEN",
                        color = if (uiState.voiceEnrolled) ProfitEmerald else WarningAmber
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = uiState.speakerStatusSummary,
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricBlue
                )
                uiState.voiceEnrollmentProgress?.let { progressMsg ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = progressMsg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ProfitEmerald
                    )
                }
                Spacer(Modifier.height(8.dp))
                SettingToggleRow(
                    title = "Owner-Only Voice Lock (\"Under Me\")",
                    subtitle = "Restricts sensitive actions (logins, sending messages, screen control) strictly to your voiceprint",
                    checked = settings.voiceBiometricLockEnabled,
                    onCheckedChange = onToggleVoiceBiometricLock,
                    testTag = "toggle_voice_biometric_lock"
                )
                SettingToggleRow(
                    title = "Flu & Vocal-Strain Adaptation",
                    subtitle = "Matches your upper-formant vocal tract signature smoothly even if illness, cold, or hoarseness alters pitch",
                    checked = settings.voiceFluAdaptationEnabled,
                    onCheckedChange = onToggleVoiceFluAdaptation,
                    testTag = "toggle_voice_flu_adaptation"
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (!hasMicPermission) onRequestMicPermission() else onEnrollOwnerVoice()
                        },
                        enabled = uiState.voiceEnrollmentProgress == null,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("enroll_owner_voice_btn")
                    ) {
                        Text(if (uiState.voiceEnrolled) "Re-Enroll Voice ID" else "Enroll Voice ID (3x)")
                    }
                    OutlinedButton(
                        onClick = {
                            if (!hasMicPermission) onRequestMicPermission() else onVerifyOwnerVoice()
                        },
                        enabled = uiState.voiceEnrolled && uiState.voiceEnrollmentProgress == null,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("verify_owner_voice_btn")
                    ) {
                        Text("Check Voice")
                    }
                }
                if (uiState.voiceEnrolled) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onClearOwnerVoice,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clear_owner_voice_btn")
                    ) {
                        Text("Clear Saved Owner Voiceprint")
                    }
                }
            }
        }

        // Voice Device Unlock (Safe Word + PIN or 3x3 Pattern Grid)
        item {
            var safeWordDraft by remember { mutableStateOf("") }
            var showSafeWord by remember { mutableStateOf(false) }
            var pinDraft by remember { mutableStateOf("") }
            var showPin by remember { mutableStateOf(false) }
            val draftPattern = remember { mutableStateListOf<Int>() }
            val unlockReady = settings.deviceUnlockEnabled &&
                uiState.hasDeviceSafeWord &&
                (uiState.deviceUnlockPatternLength >= 4 || uiState.deviceUnlockPinLength >= 4)

            HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.4f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("VOICE DEVICE UNLOCK & SAFE WORD", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                    StatusBadge(
                        text = if (unlockReady) "READY" else "SETUP",
                        color = if (unlockReady) ProfitEmerald else WarningAmber
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "When your phone is asleep, say \"Open the device\" or \"Unlock my phone\". ZYRAX wakes the screen, confirms your Safe Word, and automatically enters your saved PIN or draws your pattern.",
                    style = MaterialTheme.typography.bodySmall,
                    color = jc.mutedSlate
                )
                Spacer(Modifier.height(8.dp))
                SettingToggleRow(
                    title = "Enable Voice Unlock From Sleep",
                    subtitle = "Requires Screen Helper + Safe Word + saved PIN or 3x3 Pattern",
                    checked = settings.deviceUnlockEnabled,
                    onCheckedChange = onToggleDeviceUnlockEnabled,
                    testTag = "toggle_device_unlock"
                )
                Text(
                    text = "Safe Word: ${if (uiState.hasDeviceSafeWord) "Saved in Keystore" else "Not set yet"}",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (uiState.hasDeviceSafeWord) ProfitEmerald else WarningAmber
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = safeWordDraft,
                    onValueChange = { safeWordDraft = it },
                    label = { Text("Set or Update Safe Word") },
                    placeholder = { Text("e.g. open sesame or falcon") },
                    singleLine = true,
                    visualTransformation = if (showSafeWord) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showSafeWord = !showSafeWord }) {
                            Icon(
                                imageVector = if (showSafeWord) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showSafeWord) "Hide safe word" else "Show safe word"
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("safe_word_input")
                )
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        onSaveSafeWord(safeWordDraft)
                        if (safeWordDraft.trim().length >= 2) {
                            safeWordDraft = ""
                        }
                    },
                    enabled = safeWordDraft.trim().length >= 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("save_safe_word_btn")
                ) {
                    Text("Save Safe Word")
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Device Unlock PIN (4-12 digits): " + if (uiState.deviceUnlockPinLength >= 4) {
                        "Saved (${uiState.deviceUnlockPinLength} digits)"
                    } else {
                        "Not set yet"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (uiState.deviceUnlockPinLength >= 4) ProfitEmerald else WarningAmber
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = pinDraft,
                    onValueChange = { input ->
                        pinDraft = input.filter { it.isDigit() }.take(12)
                    },
                    label = { Text("Set or Update Unlock PIN") },
                    placeholder = { Text("4-12 digits") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    visualTransformation = if (showPin) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPin = !showPin }) {
                            Icon(
                                imageVector = if (showPin) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showPin) "Hide unlock PIN" else "Show unlock PIN"
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unlock_pin_input")
                )
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = {
                        onSaveUnlockPin(pinDraft)
                        if (pinDraft.length in 4..12) {
                            pinDraft = ""
                        }
                    },
                    enabled = pinDraft.length in 4..12,
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("save_unlock_pin_btn")
                ) {
                    Text("Save Unlock PIN")
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Device Unlock Pattern (3x3 Grid): " + if (uiState.deviceUnlockPatternLength >= 4) {
                        "Saved (${uiState.deviceUnlockPatternLength} dots)"
                    } else {
                        "Not set yet"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (uiState.deviceUnlockPatternLength >= 4) ProfitEmerald else WarningAmber
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Swipe or tap at least 4 dots in order (Draft: ${
                        if (draftPattern.isEmpty()) "none" else draftPattern.joinToString(" -> ")
                    }):",
                    style = MaterialTheme.typography.bodySmall,
                    color = jc.mutedSlate
                )
                Spacer(Modifier.height(8.dp))
                PatternLockInputGrid(
                    selectedDots = draftPattern,
                    onStrokeStart = { firstDot ->
                        draftPattern.clear()
                        draftPattern.add(firstDot)
                    },
                    onStrokeAddDot = { dot ->
                        if (dot !in draftPattern) {
                            val last = draftPattern.lastOrNull()
                            if (last != null) {
                                intermediatePatternDot(last, dot)?.let { mid ->
                                    if (mid !in draftPattern) draftPattern.add(mid)
                                }
                            }
                            draftPattern.add(dot)
                        }
                    },
                    onTapDot = { dot ->
                        if (dot !in draftPattern) {
                            val last = draftPattern.lastOrNull()
                            if (last != null) {
                                intermediatePatternDot(last, dot)?.let { mid ->
                                    if (mid !in draftPattern) draftPattern.add(mid)
                                }
                            }
                            draftPattern.add(dot)
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .testTag("pattern_lock_grid")
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { draftPattern.clear() },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("clear_pattern_draft_btn")
                    ) {
                        Text("Clear Grid")
                    }
                    Button(
                        onClick = {
                            onSaveUnlockPattern(draftPattern.toList())
                            draftPattern.clear()
                        },
                        enabled = draftPattern.size >= 4,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_unlock_pattern_btn")
                    ) {
                        Text("Save Pattern")
                    }
                }
                if (uiState.hasDeviceSafeWord || uiState.deviceUnlockPatternLength > 0 || uiState.deviceUnlockPinLength > 0) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            draftPattern.clear()
                            pinDraft = ""
                            onClearUnlockCredentials()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("wipe_unlock_credentials_btn")
                    ) {
                        Text("Clear Saved Unlock Credentials")
                    }
                }
            }
        }

        // Visual Screen Feedback & Futuristic HUD
        item {
            HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.35f)) {
                Text("VISUAL ACTION OVERLAYS & HUD", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                Spacer(Modifier.height(8.dp))
                SettingToggleRow(
                    title = "Show Tap & Multi-Touch",
                    subtitle = "Display glowing cyan tap circles & multi-finger touch rings (voice: \"Show taps\")",
                    checked = settings.showTapIndicator,
                    onCheckedChange = onToggleShowTapIndicator,
                    testTag = "toggle_show_taps"
                )
                SettingToggleRow(
                    title = "Highlight Screen Targets",
                    subtitle = "Draw glowing borders & #1/#2/#3 badges around targets ZYRAX picks",
                    checked = settings.showHighlightIndicator,
                    onCheckedChange = onToggleShowHighlightIndicator,
                    testTag = "toggle_show_highlights"
                )
                SettingToggleRow(
                    title = "Show Scrolling",
                    subtitle = "Render animated directional & diagonal chevrons during free-roam scrolling (voice: \"Show scrolling\")",
                    checked = settings.showScrollIndicator,
                    onCheckedChange = onToggleShowScrollIndicator,
                    testTag = "toggle_show_scrolls"
                )
                SettingToggleRow(
                    title = "Futuristic Holographic Telemetry",
                    subtitle = "Show live Voice ID, Device Learning & Autonomous HUD strip on Home",
                    checked = settings.futuristicHudMode,
                    onCheckedChange = onToggleFuturisticHudMode,
                    testTag = "toggle_futuristic_hud"
                )
            }
        }

        // Daily Self-Learning Studio
        item {
            HudGlassCard(borderColor = ElectricBlue.copy(alpha = 0.35f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("AUTONOMOUS APP & DEVICE LEARNING", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                    StatusBadge(
                        text = "${uiState.learnedAppsCount} APPS",
                        color = ProfitEmerald
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Studied ${uiState.learnedAppsCount} installed & system apps • ${uiState.learnedWorkflowsCount} screen workflows • ${uiState.ownerHabitsCount} habits.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = jc.mutedSlate
                )
                Spacer(Modifier.height(8.dp))
                SettingToggleRow(
                    title = "Auto-Learn New & Existing Apps",
                    subtitle = "Automatically inspects all apps, newly installed apps & researches commands online",
                    checked = settings.autoLearnDeviceDaily,
                    onCheckedChange = onToggleAutoLearnDaily,
                    testTag = "toggle_auto_learn_daily"
                )
                Button(
                    onClick = onStudyDeviceNow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("study_device_now_btn")
                ) {
                    Text("Inspect & Learn All Apps Now")
                }
            }
        }

        // Memory & Display Controls
        item {
            HudGlassCard {
                Text("MEMORY & DISPLAY CONTROLS", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
                Spacer(Modifier.height(8.dp))
                SettingToggleRow(
                    title = "Persistent Conversational Memory",
                    subtitle = "Save durable facts, preferences & rolling thread summaries across restarts",
                    checked = settings.memoryEnabled,
                    onCheckedChange = onToggleMemory
                )
                if (uiState.rollingSummary.isNotBlank()) {
                    Text(
                        text = "Rolling Thread Summary Active (${uiState.rollingSummary.length} chars) — reloaded automatically at startup.",
                        style = MaterialTheme.typography.bodySmall,
                        color = ProfitEmerald
                    )
                    Spacer(Modifier.height(6.dp))
                }
                SettingToggleRow(
                    title = "High-Contrast Obsidian HUD",
                    subtitle = "Pure black OLED contrast & brighter glow borders",
                    checked = settings.highContrastHud,
                    onCheckedChange = onToggleHighContrastHud
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onClearMemories, modifier = Modifier.weight(1f)) { Text("Clear Memories") }
                    OutlinedButton(onClick = onClearChat, modifier = Modifier.weight(1f)) { Text("Archive & New Chat") }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    if (showScreenDisclosure) {
        ScreenHelperDisclosureDialog(
            healthState = uiState.accessibilityHealthState,
            lastFailure = uiState.accessibilityLastFailure,
            onDismiss = { showScreenDisclosure = false },
            onOpenAccessibilitySettings = onOpenAccessibilitySettings
        )
    }

    if (showAllPluginsBrowser) {
        PluginBrowserDialog(
            allPlugins = uiState.allPlugins,
            connectedPlugins = uiState.connectedPlugins,
            onDismiss = { showAllPluginsBrowser = false },
            onSelectPlugin = { plugin ->
                showAllPluginsBrowser = false
                onOpenPluginConnect(plugin)
            },
            onAddCustomPlugin = {
                showAllPluginsBrowser = false
                showAddCustomPluginDialog = true
            },
            onRemoveCustomPlugin = onRemoveCustomPlugin,
            onQuickTogglePlugin = onQuickTogglePlugin
        )
    }

    uiState.activePluginConnectTarget?.let { targetPlugin ->
        ConnectPluginDialog(
            plugin = targetPlugin,
            existingConfig = uiState.connectedPlugins[targetPlugin.id],
            isVerifying = uiState.isVerifyingPlugin,
            verifyStatus = uiState.pluginVerifyStatus,
            onDismiss = onDismissPluginConnect,
            onVerify = { label, token, url, method, headerName, prefix, customHeaders, bodyTpl ->
                onVerifyPluginConnection(
                    targetPlugin,
                    label,
                    token,
                    url,
                    method,
                    headerName,
                    prefix,
                    customHeaders,
                    bodyTpl
                )
            },
            onSaveConnect = { label, token, url, method, headerName, prefix, customHeaders, bodyTpl ->
                onConnectPlugin(
                    targetPlugin,
                    label,
                    token,
                    url,
                    method,
                    headerName,
                    prefix,
                    customHeaders,
                    bodyTpl
                )
            },
            onDisconnect = { onDisconnectPlugin(targetPlugin.id) },
            onConnectAppBridge = { onConnectPluginAppBridge(targetPlugin) },
            onQuickConnectInstant = { onQuickTogglePlugin(targetPlugin) }
        )
    }

    if (showAddCustomPluginDialog) {
        AddCustomPluginDialog(
            onDismiss = { showAddCustomPluginDialog = false },
            onCreatePlugin = { name, desc, url, token, label, authType, method, headerName, prefix, customHeaders, bodyTpl ->
                onAddCustomPlugin(
                    name,
                    desc,
                    url,
                    token,
                    label,
                    authType,
                    method,
                    headerName,
                    prefix,
                    customHeaders,
                    bodyTpl
                )
                showAddCustomPluginDialog = false
            }
        )
    }

    if (showAddNicknameDialog || editingNicknameTarget != null) {
        val editingOld = editingNicknameTarget
        AlertDialog(
            onDismissRequest = {
                showAddNicknameDialog = false
                editingNicknameTarget = null
            },
            title = {
                Text(if (editingOld != null) "Edit Wake Nickname" else "Add Wake Nickname")
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Call ZYRAX by any custom name or alias (e.g. \"Atlas\", \"Nova\", \"Captain\").",
                        style = MaterialTheme.typography.bodySmall,
                        color = jc.mutedSlate
                    )
                    OutlinedTextField(
                        value = nicknameDraft,
                        onValueChange = { nicknameDraft = it },
                        label = { Text("Nickname") },
                        placeholder = { Text("e.g. Atlas") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("nickname_input_field")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (editingOld != null) {
                            onUpdateCustomNickname(editingOld, nicknameDraft)
                        } else {
                            onAddCustomNickname(nicknameDraft)
                        }
                        showAddNicknameDialog = false
                        editingNicknameTarget = null
                    },
                    enabled = nicknameDraft.trim().length >= 2,
                    modifier = Modifier.testTag("save_nickname_btn")
                ) {
                    Text(if (editingOld != null) "Update" else "Add")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showAddNicknameDialog = false
                        editingNicknameTarget = null
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LocalJarvisColors.current.mutedSlate)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
        )
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun PermissionHealthRow(
    label: String,
    granted: Boolean,
    actionLabel: String,
    onAction: () -> Unit,
    testTag: String? = null,
    statusText: String? = null,
    statusColor: Color? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = statusText ?: if (granted) "Ready" else "Setup recommended",
                style = MaterialTheme.typography.labelSmall,
                color = statusColor ?: if (granted) ProfitEmerald else WarningAmber
            )
        }
        OutlinedButton(
            onClick = onAction,
            modifier = if (testTag != null) Modifier.testTag(testTag) else Modifier
        ) {
            Text(actionLabel)
        }
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun OfflineModelRow(
    title: String,
    subtitle: String,
    item: OfflineModelItemState,
    downloadButtonTag: String,
    cancelButtonTag: String,
    deleteButtonTag: String,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val jc = LocalJarvisColors.current
    val stageBadgeText = when (item.stage) {
        ModelInstallStage.INSTALLED -> "INSTALLED"
        ModelInstallStage.DOWNLOADING -> "DOWNLOADING"
        ModelInstallStage.EXTRACTING -> "EXTRACTING"
        ModelInstallStage.ERROR -> "ERROR"
        ModelInstallStage.NOT_INSTALLED -> "NOT INSTALLED"
    }
    val stageBadgeColor = when (item.stage) {
        ModelInstallStage.INSTALLED -> ProfitEmerald
        ModelInstallStage.DOWNLOADING, ModelInstallStage.EXTRACTING -> ArcCyan
        ModelInstallStage.ERROR -> MaterialTheme.colorScheme.error
        ModelInstallStage.NOT_INSTALLED -> WarningAmber
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x440A1833))
            .border(1.dp, ArcCyan.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            StatusBadge(text = stageBadgeText, color = stageBadgeColor)
        }
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = jc.mutedSlate)

        when (item.stage) {
            ModelInstallStage.DOWNLOADING, ModelInstallStage.EXTRACTING -> {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { item.progressFraction.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (item.stage == ModelInstallStage.EXTRACTING) {
                        "Extracting package..."
                    } else {
                        val pct = (item.progressFraction * 100).toInt()
                        "${OfflineModelManager.formatMb(item.downloadedBytes)} / ${OfflineModelManager.formatMb(item.totalBytes)} ($pct%)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = ArcCyan
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(cancelButtonTag)
                ) {
                    Text("Pause / Cancel Download")
                }
            }

            ModelInstallStage.INSTALLED -> {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Ready on device (${OfflineModelManager.formatMb(item.installedSizeBytes)})",
                        style = MaterialTheme.typography.labelMedium,
                        color = ProfitEmerald,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag(deleteButtonTag)
                    ) {
                        Text("Remove")
                    }
                }
            }

            ModelInstallStage.ERROR, ModelInstallStage.NOT_INSTALLED -> {
                item.errorMessage?.let { err ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (item.downloadedBytes > 0L && item.totalBytes > 0L) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Partial download saved: ${OfflineModelManager.formatMb(item.downloadedBytes)} / ${OfflineModelManager.formatMb(item.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = jc.mutedSlate
                    )
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onDownload,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(downloadButtonTag)
                ) {
                    Text(
                        when {
                            item.stage == ModelInstallStage.ERROR && item.downloadedBytes > 0L -> "Resume Download"
                            item.downloadedBytes > 0L -> "Resume Download"
                            else -> "Download Model"
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PatternLockInputGrid(
    selectedDots: List<Int>,
    onStrokeStart: (Int) -> Unit,
    onStrokeAddDot: (Int) -> Unit,
    onTapDot: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    var activeDragPos by remember { mutableStateOf<Offset?>(null) }

    fun dotCenter(dot: Int, size: IntSize): Offset {
        val idx = dot - 1
        val col = idx % 3
        val row = idx / 3
        return Offset(
            x = (col + 0.5f) * (size.width / 3f),
            y = (row + 0.5f) * (size.height / 3f)
        )
    }

    fun hitTestDot(pos: Offset, size: IntSize): Int? {
        if (size.width <= 0 || size.height <= 0) return null
        val hitRadius = minOf(size.width, size.height) / 7.5f
        for (dot in 1..9) {
            val c = dotCenter(dot, size)
            if (hypot((pos.x - c.x).toDouble(), (pos.y - c.y).toDouble()) <= hitRadius) {
                return dot
            }
        }
        return null
    }

    Box(
        modifier = modifier
            .size(216.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0x66081229))
            .border(1.dp, ArcCyan.copy(alpha = 0.4f), RoundedCornerShape(18.dp))
            .onSizeChanged { boxSize = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val initialHit = hitTestDot(down.position, boxSize)
                    var movedAcrossMultiple = false
                    var lastDragDot = initialHit
                    var strokeStarted = false
                    activeDragPos = down.position

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) {
                            activeDragPos = null
                            if (!movedAcrossMultiple && initialHit != null) {
                                onTapDot(initialHit)
                            }
                            break
                        }
                        activeDragPos = change.position
                        val hit = hitTestDot(change.position, boxSize)
                        val distanceFromStart = hypot(
                            (change.position.x - down.position.x).toDouble(),
                            (change.position.y - down.position.y).toDouble()
                        )
                        if (distanceFromStart > 14.0) {
                            movedAcrossMultiple = true
                            if (!strokeStarted && initialHit != null) {
                                strokeStarted = true
                                onStrokeStart(initialHit)
                            }
                        }
                        if (movedAcrossMultiple && hit != null && hit != lastDragDot) {
                            if (!strokeStarted) {
                                strokeStarted = true
                                onStrokeStart(hit)
                            } else {
                                onStrokeAddDot(hit)
                            }
                            lastDragDot = hit
                        }
                        change.consume()
                    }
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val canvasSize = IntSize(size.width.toInt(), size.height.toInt())
            val strokeColor = ArcCyan.copy(alpha = 0.85f)
            if (selectedDots.size >= 2) {
                for (i in 0 until selectedDots.lastIndex) {
                    drawLine(
                        color = strokeColor,
                        start = dotCenter(selectedDots[i], canvasSize),
                        end = dotCenter(selectedDots[i + 1], canvasSize),
                        strokeWidth = 7f,
                        cap = StrokeCap.Round
                    )
                }
            }
            val dragPos = activeDragPos
            val lastDot = selectedDots.lastOrNull()
            if (dragPos != null && lastDot != null) {
                drawLine(
                    color = ElectricBlue.copy(alpha = 0.55f),
                    start = dotCenter(lastDot, canvasSize),
                    end = dragPos,
                    strokeWidth = 5f,
                    cap = StrokeCap.Round
                )
            }

            for (dot in 1..9) {
                val center = dotCenter(dot, canvasSize)
                val isSelected = dot in selectedDots
                drawCircle(
                    color = if (isSelected) ArcCyan.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f),
                    radius = if (isSelected) 24f else 18f,
                    center = center
                )
                drawCircle(
                    color = if (isSelected) ProfitEmerald else ArcCyan.copy(alpha = 0.65f),
                    radius = if (isSelected) 11f else 7f,
                    center = center
                )
            }
        }
    }
}

private fun intermediatePatternDot(a: Int, b: Int): Int? {
    val ra = (a - 1) / 3
    val ca = (a - 1) % 3
    val rb = (b - 1) / 3
    val cb = (b - 1) % 3
    val dRow = rb - ra
    val dCol = cb - ca
    return if (dRow % 2 == 0 && dCol % 2 == 0) {
        val midRow = (ra + rb) / 2
        val midCol = (ca + cb) / 2
        midRow * 3 + midCol + 1
    } else {
        null
    }
}
