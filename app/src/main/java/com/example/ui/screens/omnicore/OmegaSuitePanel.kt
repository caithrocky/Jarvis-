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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.omnicore.OmegaCatalog
import com.example.omnicore.OmegaDevSecurityEngines
import com.example.omnicore.OmegaDomain
import com.example.omnicore.OmegaLifeHardwareEngines
import com.example.omnicore.OmegaQuantFinanceEngines
import com.example.omnicore.OmniCoreRepository
import com.example.omnicore.OmniCoreState
import com.example.ui.components.HudGlassCard
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.SoftTurquoise
import com.example.ui.theme.WarningAmber

@Composable
fun OmegaSuitePanel(
    repo: OmniCoreRepository,
    state: OmniCoreState,
    onShowMessage: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var showWorkbench by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedDomain by remember { mutableStateOf<OmegaDomain?>(null) }

    val filtered = remember(searchQuery, selectedDomain) {
        OmegaCatalog.search(searchQuery, selectedDomain)
    }

    // Workbench states
    var wbKellyWin by remember { mutableStateOf("55") }
    var wbKellyRr by remember { mutableStateOf("2.0") }
    var wbQuantOut by remember { mutableStateOf("") }

    var wbIncome by remember { mutableStateOf("4000") }
    var wbLoanPrin by remember { mutableStateOf("25000") }
    var wbWealthOut by remember { mutableStateOf("") }

    var wbDevIn by remember { mutableStateOf("0 9 * * 1-5") }
    var wbDevOut by remember { mutableStateOf("") }

    var wbTotpSecret by remember { mutableStateOf("JBSWY3DPEHPK3PXP") }
    var wbSecUrl by remember { mutableStateOf("https://example.com/page?utm_source=x&fbclid=123&id=9") }
    var wbSecOut by remember { mutableStateOf("") }

    var wbLifeIn by remember { mutableStateOf("Um, like, launch critical client security audit today") }
    var wbWeightKg by remember { mutableStateOf("80") }
    var wbLifeOut by remember { mutableStateOf("") }

    var wbMorseOrPaint by remember { mutableStateOf("SOS ZYRAX") }
    var wbMiscOut by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !showWorkbench,
                    onClick = { showWorkbench = false },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("omega_mode_catalog"),
                    label = { Text("Catalog 520") }
                )
                FilterChip(
                    selected = showWorkbench,
                    onClick = { showWorkbench = true },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("omega_mode_workbench"),
                    label = { Text("Live Workbench") }
                )
            }
        }

        if (showWorkbench) {
            // 1. Master State of Zyrax (#628)
            item {
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("#628 State of Zyrax (628 Modules)", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                        Text(OmegaLifeHardwareEngines.buildStateOfZyraxReport(state), style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                    }
                }
            }

            // 2. Institutional Quant (#265–#290)
            item {
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Quant Lab (#267 Kelly • #269 Sessions • #274 Ruin • #281 Liq)", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(wbKellyWin, { wbKellyWin = it }, Modifier.weight(1f), label = { Text("Win %") }, singleLine = true)
                            OutlinedTextField(wbKellyRr, { wbKellyRr = it }, Modifier.weight(1f), label = { Text("R:R") }, singleLine = true)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val k = OmegaQuantFinanceEngines.calculateKelly(wbKellyWin.toDoubleOrNull() ?: 50.0, wbKellyRr.toDoubleOrNull() ?: 1.5)
                                val mc = OmegaQuantFinanceEngines.simulateMonteCarloRuin(wbKellyWin.toDoubleOrNull() ?: 50.0, wbKellyRr.toDoubleOrNull() ?: 1.5, 1.0)
                                wbQuantOut = "Kelly: ${"%.1f".format(k.fullKellyPct)}% (½=${"%.1f".format(k.halfKellyPct)}%)\n" +
                                    "Monte Carlo Ruin(30%DD): ${"%.1f".format(mc.riskOfRuinPct)}% | Median eq: ${"%.1f".format(mc.medianEndingEquity)}"
                            }, Modifier.heightIn(min = 48.dp).testTag("omega_kelly_btn")) { Text("Kelly + Ruin") }
                            OutlinedButton(onClick = {
                                wbQuantOut = OmegaQuantFinanceEngines.currentFxSessionsUtc() +
                                    "\n10x Long Liq (entry 100): ${"%.2f".format(OmegaQuantFinanceEngines.estimateLiquidationPrice(100.0, 10.0, true))}"
                            }, Modifier.heightIn(min = 48.dp).testTag("omega_fx_sess_btn")) { Text("Sessions + Liq") }
                        }
                        if (wbQuantOut.isNotBlank()) Text(wbQuantOut, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                    }
                }
            }

            // 3. Personal Wealth (#291–#316)
            item {
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Wealth Lab (#291 Budget • #295 FIRE • #297 Loan)", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(wbIncome, { wbIncome = it }, Modifier.weight(1f), label = { Text("Monthly Inc") }, singleLine = true)
                            OutlinedTextField(wbLoanPrin, { wbLoanPrin = it }, Modifier.weight(1f), label = { Text("Loan $") }, singleLine = true)
                        }
                        Button(onClick = {
                            val b = OmegaQuantFinanceEngines.allocateZeroBasedBudget(wbIncome.toDoubleOrNull() ?: 0.0)
                            val l = OmegaQuantFinanceEngines.calculateLoanSummary(wbLoanPrin.toDoubleOrNull() ?: 0.0, 7.5, 5)
                            val fire = OmegaQuantFinanceEngines.projectCompoundFutureValue(10_000.0, 500.0, 8.0, 15)
                            wbWealthOut = "Budget: Needs $${"%.0f".format(b.needs)} | Growth $${"%.0f".format(b.growth)} | Fun $${"%.0f".format(b.funMoney)}\n" +
                                "5yr Loan@7.5%: $${"%.2f".format(l.monthlyPayment)}/mo | 15yr FIRE@8%: $${"%.0f".format(fire)}"
                        }, Modifier.heightIn(min = 48.dp).testTag("omega_wealth_btn")) { Text("Compute Wealth") }
                        if (wbWealthOut.isNotBlank()) Text(wbWealthOut, style = MaterialTheme.typography.bodySmall, color = SoftTurquoise)
                    }
                }
            }

            // 4. DevOps & Coding (#317–#342)
            item {
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Dev Lab (#320 JWT • #321 Cron • #322 SQL • #325 cURL)", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                        OutlinedTextField(wbDevIn, { wbDevIn = it }, Modifier.fillMaxWidth().testTag("omega_dev_input"), label = { Text("Cron, JWT, SQL, or cURL snippet") }, minLines = 2)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                wbDevOut = when {
                                    wbDevIn.trim().startsWith("curl ", true) -> OmegaDevSecurityEngines.curlToOkHttpKotlin(wbDevIn)
                                    wbDevIn.count { it == '.' } >= 2 -> {
                                        val j = OmegaDevSecurityEngines.decodeJwtOffline(wbDevIn)
                                        if (j.isValidFormat) "HEADER: ${j.headerJson}\nPAYLOAD: ${j.payloadJson}" else "Invalid JWT format"
                                    }
                                    wbDevIn.contains("select", true) || wbDevIn.contains("delete", true) -> OmegaDevSecurityEngines.auditSql(wbDevIn).joinToString("\n")
                                    else -> OmegaDevSecurityEngines.humanizeCron(wbDevIn)
                                }
                            }, Modifier.heightIn(min = 48.dp).testTag("omega_dev_run_btn")) { Text("Analyze") }
                            OutlinedButton(onClick = {
                                wbDevOut = "UUID: ${OmegaDevSecurityEngines.generateUuid()}\nSHA256: ${OmegaDevSecurityEngines.sha256Hex(wbDevIn).take(24)}..."
                            }, Modifier.heightIn(min = 48.dp).testTag("omega_hash_btn")) { Text("UUID+Hash") }
                        }
                        if (wbDevOut.isNotBlank()) Text(wbDevOut, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                    }
                }
            }

            // 5. Cyber Security (#525–#550)
            item {
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Cyber Lab (#527 Passphrase • #528 TOTP • #545 URL Clean)", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                        OutlinedTextField(wbTotpSecret, { wbTotpSecret = it }, Modifier.fillMaxWidth(), label = { Text("Base32 TOTP Secret") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                        OutlinedTextField(wbSecUrl, { wbSecUrl = it }, Modifier.fillMaxWidth().testTag("omega_url_input"), label = { Text("URL / Domain / Policy text") }, singleLine = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val code = OmegaDevSecurityEngines.generateTotpCode(wbTotpSecret).getOrElse { it.message ?: "err" }
                                val rem = 30 - ((System.currentTimeMillis() / 1000L) % 30L)
                                wbSecOut = "TOTP: $code (rotates in ${rem}s)\nClean URL: ${OmegaDevSecurityEngines.scrubTrackingParams(wbSecUrl)}"
                                repo.logAudit(528, "SECURITY", "Generate TOTP", "Offline code computed")
                            }, Modifier.heightIn(min = 48.dp).testTag("omega_totp_btn")) { Text("TOTP + Clean") }
                            OutlinedButton(onClick = {
                                val pw = OmegaDevSecurityEngines.generatePassphrase(5)
                                val audit = OmegaDevSecurityEngines.auditPasswordEntropy(pw)
                                val homo = OmegaDevSecurityEngines.detectHomographChars(wbSecUrl)
                                clipboard.setText(AnnotatedString(pw))
                                wbSecOut = "Passphrase copied (${audit.strength}, ${"%.0f".format(audit.entropyBits)} bits)" +
                                    if (homo.isNotEmpty()) "\n⚠ ${homo.joinToString()}" else ""
                                onShowMessage("Generated 5-word Diceware passphrase.")
                            }, Modifier.heightIn(min = 48.dp).testTag("omega_pw_btn")) { Text("Passphrase") }
                        }
                        if (wbSecOut.isNotBlank()) Text(wbSecOut, style = MaterialTheme.typography.bodySmall, color = WarningAmber)
                    }
                }
            }

            // 6. Ops, Cognitive, Dictation & Health (#117, #199, #370, #398, #499, #512)
            item {
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Ops & Health (#117 Dictation • #199 Injection • #370 Matrix • #512 Plates)", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                        OutlinedTextField(wbLifeIn, { wbLifeIn = it }, Modifier.fillMaxWidth(), label = { Text("Text, task, or prompt to inspect") }, minLines = 2)
                        OutlinedTextField(wbWeightKg, { wbWeightKg = it }, Modifier.fillMaxWidth(), label = { Text("Target kg (barbell/macros)") }, singleLine = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val clean = OmegaLifeHardwareEngines.cleanDictation(wbLifeIn)
                                val mat = OmegaLifeHardwareEngines.classifyEisenhower(clean)
                                val (inj, hits) = OmegaLifeHardwareEngines.scanPromptInjection(wbLifeIn)
                                val rd = OmegaLifeHardwareEngines.analyzeReadability(clean)
                                wbLifeOut = "Clean: $clean\nMatrix: $mat | Grade ${"%.1f".format(rd.gradeLevel)}\nInjection: ${if (inj) "FLAGGED (${hits.joinToString()})" else "Safe"}"
                            }, Modifier.heightIn(min = 48.dp).testTag("omega_ops_btn")) { Text("Inspect Text") }
                            OutlinedButton(onClick = {
                                val w = wbWeightKg.toDoubleOrNull() ?: 80.0
                                val m = OmegaLifeHardwareEngines.calculateMacroTargets(w, "maintain")
                                wbLifeOut = "${OmegaLifeHardwareEngines.calculateBarbellPlatesKg(w)}\n" +
                                    "Macros(${w.toInt()}kg): ${m.calories} kcal • ${m.proteinG}g P / ${m.carbsG}g C / ${m.fatsG}g F\n" +
                                    "Caffeine 200mg after 6h: ${"%.0f".format(OmegaLifeHardwareEngines.remainingCaffeineMg(200.0, 6.0))} mg"
                            }, Modifier.heightIn(min = 48.dp).testTag("omega_health_btn")) { Text("Plates + Macros") }
                        }
                        if (wbLifeOut.isNotBlank()) Text(wbLifeOut, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                    }
                }
            }

            // 7. Morse, DIY, EV, NATO (#132, #477, #570, #594)
            item {
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Field & Utility (#132 NATO • #461 Wi-Fi QR • #570 Morse • #594 Paint)", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                        OutlinedTextField(wbMorseOrPaint, { wbMorseOrPaint = it }, Modifier.fillMaxWidth(), label = { Text("Text for Morse / NATO") }, singleLine = true)
                        Button(onClick = {
                            wbMiscOut = "NATO: ${OmegaLifeHardwareEngines.toNatoPhonetic(wbMorseOrPaint)}\n" +
                                "Morse: ${OmegaLifeHardwareEngines.toMorseCode(wbMorseOrPaint)}\n" +
                                "Wall 4x3m (2 coats): ${OmegaLifeHardwareEngines.calculatePaintCans(4.0, 3.0)}\n" +
                                "EV 400km@65% cold: ${"%.0f".format(OmegaLifeHardwareEngines.estimateEvSafeRangeKm(400.0, 65.0, true))} km safe"
                        }, Modifier.heightIn(min = 48.dp).testTag("omega_misc_btn")) { Text("Encode & Calc") }
                        if (wbMiscOut.isNotBlank()) Text(wbMiscOut, style = MaterialTheme.typography.bodySmall, color = SoftTurquoise)
                    }
                }
            }
        } else {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth().testTag("omega_catalog_search"),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Search 520 Omega features") },
                    label = { Text("Search #109–#628 (e.g. TOTP, Kelly, Morse)") }
                )
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedDomain == null,
                        onClick = { selectedDomain = null },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("omega_dom_all"),
                        label = { Text("All (520)") }
                    )
                    OmegaDomain.entries.forEach { d ->
                        FilterChip(
                            selected = selectedDomain == d,
                            onClick = { selectedDomain = if (selectedDomain == d) null else d },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("omega_dom_${d.name.lowercase()}"),
                            label = { Text("${d.shortLabel} (26)") }
                        )
                    }
                }
            }
            item {
                Text(
                    text = "Showing ${filtered.size} of 520 Omega modules (Combined: 628 total)",
                    style = MaterialTheme.typography.labelMedium,
                    color = SoftTurquoise
                )
            }
            items(filtered, key = { it.id }) { spec ->
                val enabled = spec.id !in state.disabledFeatureIds
                HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Surface(shape = RoundedCornerShape(6.dp), color = ArcCyan.copy(alpha = 0.16f)) {
                                        Text("#${spec.id}", style = MaterialTheme.typography.labelSmall, color = ArcCyan, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontWeight = FontWeight.Bold)
                                    }
                                    Text(spec.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                }
                                Text("${spec.domain.shortLabel} • ${spec.kind.badge}", style = MaterialTheme.typography.labelSmall, color = ProfitEmerald)
                            }
                            Switch(
                                checked = enabled,
                                onCheckedChange = { repo.setFeatureEnabled(spec.id, it) },
                                modifier = Modifier.testTag("omega_toggle_${spec.id}")
                            )
                        }
                        Text(spec.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (spec.toolKey != "omega_info") {
                            OutlinedButton(
                                onClick = { showWorkbench = true },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Open in Live Workbench") }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
