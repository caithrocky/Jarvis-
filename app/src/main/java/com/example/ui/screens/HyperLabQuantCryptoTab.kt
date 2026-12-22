package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.assistant.ZyraxIntelForge
import com.example.ui.components.HudGlassCard
import com.example.ui.components.StatusBadge
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.LocalJarvisColors
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftViolet
import com.example.ui.theme.WarningAmber
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HyperLabQuantCryptoContent(
    onAskZyrax: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val jc = LocalJarvisColors.current
    val clipboard = LocalClipboardManager.current

    // Quant Monte Carlo State
    var winRate by remember { mutableFloatStateOf(55f) }
    var rewardRisk by remember { mutableFloatStateOf(2.0f) }
    var riskPct by remember { mutableFloatStateOf(1.5f) }
    val simResult = remember(winRate, rewardRisk, riskPct) {
        ZyraxIntelForge.simulateQuantMonteCarlo(
            startingEquity = 10_000.0,
            winRatePct = winRate.toDouble(),
            rewardToRisk = rewardRisk.toDouble(),
            riskPerTradePct = riskPct.toDouble(),
            numTrades = 100
        )
    }

    // Crypto & Regex Workbench State
    var cryptoInput by remember { mutableStateOf("Z.Y.R.A.X Quantum Core") }
    var cryptoMode by remember { mutableStateOf("SHA256") }
    var regexPattern by remember { mutableStateOf("""\b[A-Z]{3}/[A-Z]{3}\b|\$\d+(?:\.\d+)?""") }
    var regexText by remember { mutableStateOf("Watching EUR/USD at $10850 and GBP/USD breakout.") }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 1. Monte Carlo & Kelly Criterion Quant Simulator
        HudGlassCard(borderColor = ProfitEmerald.copy(alpha = 0.45f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.TrendingUp, contentDescription = null, tint = ProfitEmerald, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("QUANT MONTE CARLO & KELLY", style = MaterialTheme.typography.titleMedium, color = ProfitEmerald)
                }
                StatusBadge("EV ${String.format(Locale.US, "%.2fR", simResult.expectedValueR)}", if (simResult.expectedValueR >= 0) ProfitEmerald else AlertCrimson)
            }
            Spacer(Modifier.height(8.dp))
            MonteCarloEquityCanvas(sim = simResult)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "100-Trade Projection ($10k Start): P10 $${simResult.p10FinalEquity.roundToInt()} • Median $${simResult.medianFinalEquity.roundToInt()} • P90 $${simResult.p90FinalEquity.roundToInt()}",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White
            )
            Text(
                text = "Full Kelly: ${String.format(Locale.US, "%.1f%%", simResult.fullKellyPct)} • Half-Kelly: ${String.format(Locale.US, "%.1f%%", simResult.halfKellyPct)} • 30% DD Risk: ${String.format(Locale.US, "%.1f%%", simResult.riskOfDrawdown30Pct)}",
                style = MaterialTheme.typography.labelSmall,
                color = jc.mutedSlate
            )
            Spacer(Modifier.height(8.dp))
            Text("Win Rate: ${winRate.roundToInt()}%", style = MaterialTheme.typography.labelSmall, color = ArcCyan)
            Slider(value = winRate, onValueChange = { winRate = it }, valueRange = 25f..80f)
            Text("Reward : Risk = ${String.format(Locale.US, "%.1f", rewardRisk)}R", style = MaterialTheme.typography.labelSmall, color = ArcCyan)
            Slider(value = rewardRisk, onValueChange = { rewardRisk = it }, valueRange = 0.5f..5.0f)
            Text("Risk Per Trade: ${String.format(Locale.US, "%.1f%%", riskPct)}", style = MaterialTheme.typography.labelSmall, color = WarningAmber)
            Slider(value = riskPct, onValueChange = { riskPct = it }, valueRange = 0.5f..8.0f)

            OutlinedButton(
                onClick = {
                    onAskZyrax(
                        "Audit my strategy math: ${winRate.roundToInt()}% win rate, ${String.format(Locale.US, "%.1f", rewardRisk)}R reward-to-risk, ${String.format(Locale.US, "%.1f", riskPct)}% risk per trade. Show Kelly sizing and survival tips."
                    )
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.Calculate, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Ask ZYRAX to Audit Risk Curve")
            }
        }

        // 2. Cryptographic & JWT Security Workbench
        HudGlassCard(borderColor = SoftViolet.copy(alpha = 0.45f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = SoftViolet, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("CRYPTO, HASH & JWT WORKBENCH", style = MaterialTheme.typography.titleMedium, color = SoftViolet)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = cryptoInput,
                onValueChange = { cryptoInput = it },
                label = { Text("Input text, Base64, or JWT token") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth().testTag("crypto_input_field")
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("SHA256", "SHA512", "B64_ENC", "B64_DEC", "JWT").forEach { mode ->
                    FilterChip(
                        selected = cryptoMode == mode,
                        onClick = { cryptoMode = mode },
                        label = { Text(mode) }
                    )
                }
            }
            val output = remember(cryptoInput, cryptoMode) {
                when (cryptoMode) {
                    "SHA256" -> ZyraxIntelForge.hashDigest("SHA-256", cryptoInput)
                    "SHA512" -> ZyraxIntelForge.hashDigest("SHA-512", cryptoInput)
                    "B64_ENC" -> ZyraxIntelForge.encodeBase64(cryptoInput.toByteArray(Charsets.UTF_8))
                    "B64_DEC" -> runCatching { String(ZyraxIntelForge.decodeBase64(cryptoInput), Charsets.UTF_8) }.getOrElse { "Invalid Base64" }
                    else -> ZyraxIntelForge.inspectJwt(cryptoInput)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = output,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = ArcCyan,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(output))
                        onShowMessage("Copied $cryptoMode result to clipboard")
                    },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy output", tint = ArcCyan)
                }
            }
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    val (pwd, bits) = ZyraxIntelForge.generateSecurePassword(24, includeSymbols = true)
                    cryptoInput = pwd
                    clipboard.setText(AnnotatedString(pwd))
                    onShowMessage("Generated 24-char key (${bits.roundToInt()}-bit entropy) & copied!")
                },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("csprng_keygen_btn")
            ) {
                Icon(Icons.Filled.Password, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Generate CSPRNG 156-Bit Vault Key")
            }
        }

        // 3. Live Regex Lab
        HudGlassCard(borderColor = ArcCyan.copy(alpha = 0.4f)) {
            Text("LIVE REGEX INSPECTOR", style = MaterialTheme.typography.titleMedium, color = ArcCyan)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = regexPattern,
                onValueChange = { regexPattern = it },
                label = { Text("Regex Pattern") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = regexText,
                onValueChange = { regexText = it },
                label = { Text("Sample Text") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
            val regexResult = remember(regexPattern, regexText) {
                runCatching { ZyraxIntelForge.evaluateRegex(regexPattern, regexText) }
            }
            Spacer(Modifier.height(6.dp))
            regexResult.onSuccess { matches ->
                Text(
                    text = if (matches.isEmpty()) "0 matches" else "${matches.size} match(es): ${matches.joinToString(" | ") { "\"${it.matchText}\" [${it.start}..${it.end}]" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (matches.isEmpty()) jc.mutedSlate else ProfitEmerald
                )
            }.onFailure { err ->
                Text("Invalid pattern: ${err.message}", style = MaterialTheme.typography.bodySmall, color = AlertCrimson)
            }
        }
    }
}
