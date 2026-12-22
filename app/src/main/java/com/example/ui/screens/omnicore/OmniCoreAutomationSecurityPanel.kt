package com.example.ui.screens.omnicore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.assistant.NotificationVaultBridge
import com.example.omnicore.OmniAutomationRule
import com.example.omnicore.OmniCoreRepository
import com.example.omnicore.OmniCoreState
import com.example.omnicore.OmniProdHardwareHealthSecurityEngines
import com.example.omnicore.OmniVoiceVisionAutomationEngines
import com.example.ui.components.HudGlassCard
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftTurquoise
import com.example.ui.theme.WarningAmber
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

@Composable
fun OmniCoreAutomationSecurityPanel(
    repo: OmniCoreRepository,
    state: OmniCoreState,
    httpClient: OkHttpClient,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    // #102 Phishing Scanner
    var phishingInput by remember { mutableStateOf("") }
    var phishingOut by remember { mutableStateOf("") }

    // #100 OAuth PKCE
    var pkceEndpoint by remember { mutableStateOf("https://accounts.example.com/oauth/authorize") }
    var pkceClientId by remember { mutableStateOf("zyrax-android") }
    var pkceOut by remember { mutableStateOf("") }

    // #101 AES-256-GCM Encrypted Vault
    var vaultPass by remember { mutableStateOf("") }
    var vaultArchive by remember { mutableStateOf("") }
    var vaultStatus by remember { mutableStateOf("") }

    // #108 Firewall
    var fwPackage by remember { mutableStateOf("") }

    // #23 If/Then Rule
    var ruleName by remember { mutableStateOf("") }
    var ruleTrigger by remember { mutableStateOf("BATTERY_LOW") }
    var ruleValue by remember { mutableStateOf("20") }
    var ruleAction by remember { mutableStateOf("Suggest power saver") }

    // #85 Home Assistant REST
    var haUrl by remember(state.homeAssistantUrl) { mutableStateOf(state.homeAssistantUrl) }
    var haToken by remember { mutableStateOf("") }
    var haEntity by remember { mutableStateOf("light.living_room") }
    var haOut by remember { mutableStateOf("") }

    // #89 OBD-II & #91 NFC
    var obdInput by remember { mutableStateOf("P0301") }
    var obdOut by remember { mutableStateOf("") }

    // #39–#48 Unified Inbox / Smart Replies
    var msgDraftIn by remember { mutableStateOf("Are you free to meet today?") }
    var replyOut by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // #104–#105 Panic Lockdown & Dry-Run Mode
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#104–#105 Safety Guardrails", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Panic Lockdown (#104)", fontWeight = FontWeight.SemiBold)
                            Text("Halts risky automation, typing, taps & webhooks.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = state.panicLockdown,
                            onCheckedChange = { repo.togglePanicLockdown(it) },
                            modifier = Modifier.testTag("panic_lockdown_switch")
                        )
                    }
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Dry-Run Preview Mode (#105)", fontWeight = FontWeight.SemiBold)
                            Text("Logs planned external actions without executing them.", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = state.dryRunMode,
                            onCheckedChange = { repo.toggleDryRunMode(it) },
                            modifier = Modifier.testTag("dry_run_switch")
                        )
                    }
                }
            }
        }

        // #108 Per-App Permission Firewall
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#108 Per-App Permission Firewall", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(fwPackage, { fwPackage = it }, Modifier.fillMaxWidth().testTag("firewall_pkg_input"), label = { Text("Package name (e.g. com.example.bank)") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val pkg = fwPackage.trim()
                                if (pkg.isNotBlank()) {
                                    repo.update { it.copy(blockedPackages = it.blockedPackages + pkg) }
                                    repo.logAudit(108, "FIREWALL", "Block App", pkg, allowed = false)
                                    fwPackage = ""
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("firewall_block_btn"),
                            colors = ButtonDefaults.buttonColors(containerColor = WarningAmber)
                        ) { Text("Block") }
                        OutlinedButton(
                            onClick = {
                                val pkg = fwPackage.trim()
                                if (pkg.isNotBlank()) {
                                    repo.update { it.copy(readOnlyPackages = it.readOnlyPackages + pkg) }
                                    repo.logAudit(108, "FIREWALL", "Read-Only", pkg)
                                    fwPackage = ""
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("firewall_readonly_btn")
                        ) { Text("Read-Only") }
                    }
                    Text("Blocked: ${state.blockedPackages.joinToString().ifBlank { "None" }}", style = MaterialTheme.typography.bodySmall, color = WarningAmber)
                    Text("Read-only: ${state.readOnlyPackages.joinToString().ifBlank { "None" }}", style = MaterialTheme.typography.bodySmall, color = SoftTurquoise)
                }
            }
        }

        // #102 Phishing URL & SMS Scanner
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#102 Phishing URL & SMS Scanner", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(phishingInput, { phishingInput = it }, Modifier.fillMaxWidth().testTag("phishing_input"), label = { Text("Paste suspicious URL or SMS") }, minLines = 2)
                    Button(
                        onClick = {
                            val r = OmniProdHardwareHealthSecurityEngines.scanForPhishing(phishingInput)
                            phishingOut = "${r.verdict} (${r.riskScore}/100)\n" + r.reasons.joinToString("\n") { "• $it" }
                            repo.logAudit(102, "SECURITY", "Phishing Scan", "${r.verdict} (${r.riskScore}/100)")
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("phishing_scan_btn")
                    ) { Text("Scan Risk") }
                    if (phishingOut.isNotBlank()) Text(phishingOut, style = MaterialTheme.typography.bodySmall, color = if (phishingOut.startsWith("LOW")) ProfitEmerald else WarningAmber)
                }
            }
        }

        // #100 OAuth 2.0 PKCE Generator
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#100 OAuth 2.0 PKCE S256 Generator", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(pkceEndpoint, { pkceEndpoint = it }, Modifier.fillMaxWidth(), label = { Text("Auth Endpoint URL") }, singleLine = true)
                    OutlinedTextField(pkceClientId, { pkceClientId = it }, Modifier.fillMaxWidth(), label = { Text("Client ID") }, singleLine = true)
                    Button(
                        onClick = {
                            val b = OmniProdHardwareHealthSecurityEngines.generateOAuthPkce(pkceEndpoint, pkceClientId, "zyrax://oauth/callback", "read write")
                            pkceOut = "Challenge (S256): ${b.codeChallenge}\nState: ${b.state}\nURL ready (copied to clipboard)."
                            clipboard.setText(AnnotatedString(b.authUrl))
                            repo.logAudit(100, "SECURITY", "Generate PKCE", "Client $pkceClientId")
                            onShowMessage("PKCE Auth URL copied (keep verifier private).")
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("pkce_gen_btn")
                    ) { Text("Generate PKCE Bundle") }
                    if (pkceOut.isNotBlank()) Text(pkceOut, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                }
            }
        }

        // #101 AES-256-GCM Encrypted .zyrax Vault Backup / Restore
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#101 Encrypted .zyrax Vault Backup", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        vaultPass, { vaultPass = it },
                        Modifier.fillMaxWidth().testTag("vault_pass_input"),
                        label = { Text("Passphrase (min 6 chars)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true
                    )
                    OutlinedTextField(vaultArchive, { vaultArchive = it }, Modifier.fillMaxWidth().testTag("vault_archive_input"), label = { Text("Encrypted ZYRAX1:... archive") }, minLines = 2, maxLines = 4)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                runCatching {
                                    OmniProdHardwareHealthSecurityEngines.encryptVaultArchive(repo.exportJson(), vaultPass)
                                }.onSuccess { enc ->
                                    vaultArchive = enc
                                    clipboard.setText(AnnotatedString(enc))
                                    vaultStatus = "Encrypted (${enc.length} chars) & copied to clipboard."
                                    repo.logAudit(101, "SECURITY", "Export Vault", "AES-256-GCM backup created")
                                }.onFailure { vaultStatus = it.message ?: "Export failed." }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("vault_export_btn")
                        ) { Text("Encrypt Export") }
                        OutlinedButton(
                            onClick = {
                                OmniProdHardwareHealthSecurityEngines.decryptVaultArchive(vaultArchive, vaultPass).fold(
                                    onSuccess = { json ->
                                        vaultStatus = if (repo.importJson(json)) "Restored Omni-Core vault!" else "Decrypted JSON invalid."
                                    },
                                    onFailure = { vaultStatus = "Restore failed: wrong passphrase or corrupted archive." }
                                )
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("vault_import_btn")
                        ) { Text("Decrypt Restore") }
                    }
                    if (vaultStatus.isNotBlank()) Text(vaultStatus, style = MaterialTheme.typography.bodySmall, color = SoftTurquoise)
                }
            }
        }

        // #23–#31 If/Then Automation Rules & Inbox Digest (#39–#48)
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#23–#38 If/Then Automation Rules (${state.automationRules.size})", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(ruleName, { ruleName = it }, Modifier.fillMaxWidth(), label = { Text("Rule name") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(ruleTrigger, { ruleTrigger = it }, Modifier.weight(1f), label = { Text("TIME/BATTERY_LOW/WIFI") }, singleLine = true)
                        OutlinedTextField(ruleValue, { ruleValue = it }, Modifier.weight(1f), label = { Text("Value") }, singleLine = true)
                    }
                    OutlinedTextField(ruleAction, { ruleAction = it }, Modifier.fillMaxWidth(), label = { Text("Action note") }, singleLine = true)
                    Button(
                        onClick = {
                            if (ruleName.isNotBlank()) {
                                repo.addAutomationRule(OmniAutomationRule(name = ruleName.trim(), triggerType = ruleTrigger.trim(), triggerValue = ruleValue.trim(), actionType = "SPEAK", actionPayload = ruleAction.trim()))
                                ruleName = ""
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("add_rule_btn")
                    ) { Text("Add Rule") }
                    state.automationRules.take(5).forEach { r ->
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text("• ${r.name} (${r.triggerType}=${r.triggerValue})", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Switch(checked = r.enabled, onCheckedChange = { repo.toggleAutomationRule(r.id, it) })
                        }
                    }
                    val notifLines = NotificationVaultBridge.notifications.value.map { "${it.appLabel}: ${it.title} ${it.text}" }
                    val digest = remember(notifLines, state.vipContacts) {
                        OmniVoiceVisionAutomationEngines.buildUnifiedInboxDigest(notifLines, state.vipContacts)
                    }
                    Text("#39 Unified Inbox Digest: ${digest.urgentCount} VIP/urgent, ${digest.normalCount} normal", style = MaterialTheme.typography.bodySmall, color = SoftTurquoise)
                    OutlinedTextField(msgDraftIn, { msgDraftIn = it }, Modifier.fillMaxWidth(), label = { Text("#40 Smart Reply input") }, singleLine = true)
                    OutlinedButton(
                        onClick = { replyOut = OmniVoiceVisionAutomationEngines.generateSmartReplies(msgDraftIn).joinToString("\n") { "• $it" } },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("smart_reply_btn")
                    ) { Text("Suggest Replies") }
                    if (replyOut.isNotBlank()) Text(replyOut, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                }
            }
        }

        // #85–#93 Home Assistant Real HTTP Bridge & OBD-II Decoder
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#85–#93 Home Assistant REST & OBD-II", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(haUrl, { haUrl = it }, Modifier.fillMaxWidth(), label = { Text("Home Assistant URL (http://homeassistant.local:8123)") }, singleLine = true)
                    OutlinedTextField(haToken, { haToken = it }, Modifier.fillMaxWidth(), label = { Text("Long-Lived Bearer Token (in-memory)") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    OutlinedTextField(haEntity, { haEntity = it }, Modifier.fillMaxWidth(), label = { Text("Entity ID (e.g. light.living_room)") }, singleLine = true)
                    Button(
                        onClick = {
                            repo.update { it.copy(homeAssistantUrl = haUrl.trim()) }
                            scope.launch {
                                val res = OmniProdHardwareHealthSecurityEngines.callHomeAssistantService(httpClient, haUrl, haToken, "homeassistant", "toggle", haEntity)
                                haOut = res.message
                                repo.logAudit(85, "HOME", "HA Toggle $haEntity", res.message, allowed = res.success)
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("ha_toggle_btn")
                    ) { Text("Call HA Toggle") }
                    if (haOut.isNotBlank()) Text(haOut, style = MaterialTheme.typography.bodySmall, color = SoftTurquoise)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(obdInput, { obdInput = it }, Modifier.weight(1f).testTag("obd_input"), label = { Text("#89 OBD-II Code") }, singleLine = true)
                        Button(
                            onClick = { obdOut = OmniProdHardwareHealthSecurityEngines.decodeObdCode(obdInput) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("obd_decode_btn")
                        ) { Text("Decode") }
                    }
                    if (obdOut.isNotBlank()) Text(obdOut, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                    OutlinedButton(
                        onClick = {
                            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_CAST_SETTINGS)) }
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("cast_settings_btn")
                    ) { Text("#93 Open Cast / Display Settings") }
                }
            }
        }

        // #103 & #106–#107 Privacy Audit Log, Checkpoints & Webhook Queue
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("#103 Audit Log (${state.auditLog.size}) • #106 Checkpoints (${state.checkpoints.size}) • #107 Webhooks (${state.webhookQueue.size})", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    if (state.auditLog.isEmpty()) {
                        Text("No audit entries yet.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        state.auditLog.take(8).forEach { entry ->
                            Text(
                                "• [#${entry.featureId}] ${entry.action}: ${entry.detail}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (entry.allowed) MaterialTheme.colorScheme.onSurfaceVariant else WarningAmber
                            )
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
