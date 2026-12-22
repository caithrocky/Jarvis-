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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.omnicore.OmniCoreRepository
import com.example.omnicore.OmniCoreState
import com.example.omnicore.OmniTradeJournalEntry
import com.example.omnicore.OmniTradingMemoryEngines
import com.example.ui.components.HudGlassCard
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ProfitEmerald
import com.example.ui.theme.WarningAmber
import java.util.Locale

@Composable
fun OmniCoreQuantFinancePanel(
    repo: OmniCoreRepository,
    state: OmniCoreState,
    onShowMessage: (String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val analytics = remember(state.tradeJournal) {
        OmniTradingMemoryEngines.computeTradeAnalytics(state.tradeJournal)
    }
    val subscriptions = remember(state.expenses) {
        OmniTradingMemoryEngines.detectRecurringSubscriptions(state.expenses)
    }

    // Position Size (#53)
    var balance by remember { mutableStateOf("10000") }
    var riskPct by remember { mutableStateOf("1.0") }
    var entry by remember { mutableStateOf("1.1000") }
    var stop by remember { mutableStateOf("1.0950") }
    var target by remember { mutableStateOf("1.1120") }
    var posOutput by remember { mutableStateOf("") }

    // Greeks (#56)
    var spot by remember { mutableStateOf("100") }
    var strike by remember { mutableStateOf("100") }
    var daysExp by remember { mutableStateOf("30") }
    var ivPct by remember { mutableStateOf("25") }
    var greeksOutput by remember { mutableStateOf("") }

    // Pine Script (#50)
    var pineCode by remember { mutableStateOf("//@version=5\nstrategy(\"EMA Cross\", overlay=true)\nplot(ta.ema(close, 21))") }
    var pineOutput by remember { mutableStateOf("") }

    // Trade Journal (#51–#52)
    var tjSymbol by remember { mutableStateOf("EURUSD") }
    var tjDir by remember { mutableStateOf("LONG") }
    var tjEntry by remember { mutableStateOf("1.0800") }
    var tjExit by remember { mutableStateOf("1.0860") }
    var tjQty by remember { mutableStateOf("10000") }

    // Correlation (#54) & Backtest (#55)
    var corrInput by remember { mutableStateOf("EURUSD, GBPUSD, BTCUSD, ETHUSD") }
    var corrOutput by remember { mutableStateOf("") }
    var btPrices by remember { mutableStateOf("100,101,102,101,99,98,100,103,106,108,107,109,112,115,114,118,120") }
    var btOutput by remember { mutableStateOf("") }

    // Expense SMS (#61–#64)
    var smsInput by remember { mutableStateOf("Paid USD 14.99 at Netflix monthly subscription") }
    var fxAmount by remember { mutableStateOf("100") }
    var fxFrom by remember { mutableStateOf("USD") }
    var fxTo by remember { mutableStateOf("KES") }
    var fxOutput by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // #53 Position Size & R:R
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#53 Position Size & R:R Calculator", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(balance, { balance = it }, Modifier.weight(1f).testTag("pos_balance"), label = { Text("Balance") }, singleLine = true)
                        OutlinedTextField(riskPct, { riskPct = it }, Modifier.weight(1f).testTag("pos_risk"), label = { Text("Risk %") }, singleLine = true)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(entry, { entry = it }, Modifier.weight(1f), label = { Text("Entry") }, singleLine = true)
                        OutlinedTextField(stop, { stop = it }, Modifier.weight(1f), label = { Text("Stop") }, singleLine = true)
                        OutlinedTextField(target, { target = it }, Modifier.weight(1f), label = { Text("Target") }, singleLine = true)
                    }
                    Button(
                        onClick = {
                            val res = OmniTradingMemoryEngines.calculatePositionSize(
                                balance.toDoubleOrNull() ?: 0.0,
                                riskPct.toDoubleOrNull() ?: 0.0,
                                entry.toDoubleOrNull() ?: 0.0,
                                stop.toDoubleOrNull() ?: 0.0,
                                target.toDoubleOrNull()
                            )
                            posOutput = res.fold(
                                onSuccess = {
                                    "Risk: ${"%.2f".format(it.riskAmount)} | Units: ${"%.2f".format(it.units)} | Notional: ${"%.2f".format(it.notionalValue)}" +
                                        (it.rewardToRisk?.let { rr -> " | R:R ${"%.2f".format(rr)}R" } ?: "")
                                },
                                onFailure = { it.message ?: "Invalid inputs" }
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("pos_calc_btn")
                    ) { Text("Compute Position Size") }
                    if (posOutput.isNotBlank()) Text(posOutput, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                }
            }
        }

        // #56 Black-Scholes Option Greeks
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#56 Black-Scholes Option Greeks", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(spot, { spot = it }, Modifier.weight(1f), label = { Text("Spot") }, singleLine = true)
                        OutlinedTextField(strike, { strike = it }, Modifier.weight(1f), label = { Text("Strike") }, singleLine = true)
                        OutlinedTextField(daysExp, { daysExp = it }, Modifier.weight(1f), label = { Text("Days") }, singleLine = true)
                        OutlinedTextField(ivPct, { ivPct = it }, Modifier.weight(1f), label = { Text("IV %") }, singleLine = true)
                    }
                    Button(
                        onClick = {
                            val res = OmniTradingMemoryEngines.calculateBlackScholesGreeks(
                                spot.toDoubleOrNull() ?: 0.0,
                                strike.toDoubleOrNull() ?: 0.0,
                                (daysExp.toDoubleOrNull() ?: 0.0) / 365.0,
                                0.045,
                                (ivPct.toDoubleOrNull() ?: 0.0) / 100.0
                            )
                            greeksOutput = res.fold(
                                onSuccess = {
                                    "Call: ${"%.2f".format(it.callPrice)} (Δ ${"%.3f".format(it.callDelta)}) | Put: ${"%.2f".format(it.putPrice)} (Δ ${"%.3f".format(it.putDelta)})\n" +
                                        "Gamma: ${"%.4f".format(it.gamma)} | Theta/day: ${"%.3f".format(it.callThetaDaily)} | Vega/1%: ${"%.3f".format(it.vegaPer1Pct)}"
                                },
                                onFailure = { it.message ?: "Invalid inputs" }
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("greeks_calc_btn")
                    ) { Text("Calculate Greeks") }
                    if (greeksOutput.isNotBlank()) Text(greeksOutput, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                }
            }
        }

        // #50 Pine Script Static Validator
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#50 Pine Script Syntax Validator", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = pineCode,
                        onValueChange = { pineCode = it },
                        modifier = Modifier.fillMaxWidth().testTag("pine_input"),
                        minLines = 3,
                        maxLines = 6,
                        label = { Text("Paste Pine Script v4/v5/v6") }
                    )
                    Button(
                        onClick = {
                            val r = OmniTradingMemoryEngines.validatePineScript(pineCode)
                            pineOutput = buildString {
                                appendLine("${if (r.isValid) "VALID" else "ERRORS"} (${r.detectedVersion})")
                                r.errors.forEach { appendLine("• ERROR: $it") }
                                r.warnings.forEach { appendLine("• WARN: $it") }
                            }.trim()
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("pine_validate_btn")
                    ) { Text("Validate Pine Script") }
                    if (pineOutput.isNotBlank()) {
                        Text(pineOutput, style = MaterialTheme.typography.bodySmall, color = if (pineOutput.startsWith("VALID")) ProfitEmerald else WarningAmber)
                    }
                }
            }
        }

        // #51–#52 Trade Journal & Analytics
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#51–#52 Trade Journal & P&L Analytics", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    Text(
                        "Trades: ${analytics.totalTrades} | Win: ${"%.1f".format(analytics.winRatePercent)}% | " +
                            "Net: ${"%.2f".format(analytics.netPnl)} | PF: ${"%.2f".format(analytics.profitFactor)} | MaxDD: ${"%.2f".format(analytics.maxDrawdown)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (analytics.netPnl >= 0) ProfitEmerald else WarningAmber
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(tjSymbol, { tjSymbol = it }, Modifier.weight(1f), label = { Text("Symbol") }, singleLine = true)
                        OutlinedTextField(tjDir, { tjDir = it }, Modifier.weight(1f), label = { Text("LONG/SHORT") }, singleLine = true)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(tjEntry, { tjEntry = it }, Modifier.weight(1f), label = { Text("Entry") }, singleLine = true)
                        OutlinedTextField(tjExit, { tjExit = it }, Modifier.weight(1f), label = { Text("Exit") }, singleLine = true)
                        OutlinedTextField(tjQty, { tjQty = it }, Modifier.weight(1f), label = { Text("Qty") }, singleLine = true)
                    }
                    Button(
                        onClick = {
                            val e = tjEntry.toDoubleOrNull() ?: return@Button
                            val x = tjExit.toDoubleOrNull() ?: return@Button
                            val q = tjQty.toDoubleOrNull() ?: return@Button
                            repo.addTrade(OmniTradeJournalEntry(symbol = tjSymbol.uppercase(Locale.US), direction = tjDir.uppercase(Locale.US), entryPrice = e, exitPrice = x, quantity = q))
                            onShowMessage("Logged trade ${tjSymbol.uppercase(Locale.US)}.")
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("tj_add_btn")
                    ) { Text("Log Trade") }
                }
            }
        }

        // #54–#55 Correlation & Backtester
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#54–#55 Correlation Matrix & SMA Backtest", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(corrInput, { corrInput = it }, Modifier.fillMaxWidth(), label = { Text("Open symbols (comma separated)") }, singleLine = true)
                    OutlinedTextField(btPrices, { btPrices = it }, Modifier.fillMaxWidth(), label = { Text("Price series CSV for SMA(5/12)") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val warns = OmniTradingMemoryEngines.analyzeCorrelationExposure(corrInput.split(","))
                                corrOutput = if (warns.isEmpty()) "No major correlation overlaps found." else warns.joinToString("\n") { "• $it" }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("corr_check_btn")
                        ) { Text("Check Risk") }
                        Button(
                            onClick = {
                                val prices = btPrices.split(",").mapNotNull { it.trim().toDoubleOrNull() }
                                val bt = OmniTradingMemoryEngines.runSmaCrossoverBacktest(prices)
                                btOutput = "${bt.strategyName}: ${bt.trades} trades, ${bt.wins} wins, Return ${"%.2f".format(bt.returnPercent)}%, MaxDD ${"%.2f".format(bt.maxDrawdownPercent)}%"
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("backtest_run_btn")
                        ) { Text("Run Backtest") }
                    }
                    if (corrOutput.isNotBlank()) Text(corrOutput, style = MaterialTheme.typography.bodySmall, color = WarningAmber)
                    if (btOutput.isNotBlank()) Text(btOutput, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                }
            }
        }

        // #61–#64 & #84 Finance Ledger, Subscriptions, FX Cache & CSV Export
        item {
            HudGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("#61–#64 Expense Parser, Subs, FX & CSV", style = MaterialTheme.typography.titleSmall, color = ArcCyan, fontWeight = FontWeight.Bold)
                    OutlinedTextField(smsInput, { smsInput = it }, Modifier.fillMaxWidth().testTag("expense_sms_input"), label = { Text("Paste bank/card SMS alert") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val parsed = OmniTradingMemoryEngines.parseExpenseSms(smsInput)
                                if (parsed != null) {
                                    repo.addExpense(parsed)
                                    onShowMessage("Logged ${parsed.merchant} ${parsed.currency} ${"%.2f".format(parsed.amount)}.")
                                } else onShowMessage("Could not find currency amount in text.")
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("expense_parse_btn")
                        ) { Text("Parse & Log") }
                        OutlinedButton(
                            onClick = {
                                val csv = OmniTradingMemoryEngines.exportExpensesToCsv(state.expenses)
                                clipboard.setText(AnnotatedString(csv))
                                onShowMessage("Copied ${state.expenses.size} expense rows as CSV.")
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("expense_csv_btn")
                        ) { Text("Copy CSV") }
                    }
                    Text(
                        "Logged expenses: ${state.expenses.size} • Detected subscriptions: ${subscriptions.size}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    subscriptions.take(3).forEach { sub ->
                        Text("• ${sub.merchant}: ${sub.currency} ${"%.2f".format(sub.averageAmount)}/mo (~${"%.0f".format(sub.estimatedAnnualCost)}/yr)", style = MaterialTheme.typography.bodySmall, color = WarningAmber)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(fxAmount, { fxAmount = it }, Modifier.weight(1f), label = { Text("Amt") }, singleLine = true)
                        OutlinedTextField(fxFrom, { fxFrom = it }, Modifier.weight(1f), label = { Text("From") }, singleLine = true)
                        OutlinedTextField(fxTo, { fxTo = it }, Modifier.weight(1f), label = { Text("To") }, singleLine = true)
                    }
                    OutlinedButton(
                        onClick = {
                            val res = OmniTradingMemoryEngines.convertCurrency(fxAmount.toDoubleOrNull() ?: 0.0, fxFrom, fxTo, state.cachedFxRates)
                            fxOutput = if (res != null) "$fxAmount ${fxFrom.uppercase(Locale.US)} ≈ ${"%.2f".format(res)} ${fxTo.uppercase(Locale.US)} (cached)" else "Unsupported currency code."
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("fx_convert_btn")
                    ) { Text("Convert Offline FX") }
                    if (fxOutput.isNotBlank()) Text(fxOutput, style = MaterialTheme.typography.bodySmall, color = ProfitEmerald)
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
