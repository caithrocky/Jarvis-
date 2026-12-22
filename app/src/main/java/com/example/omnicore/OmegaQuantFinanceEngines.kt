package com.example.omnicore

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

data class KellyResult(val fullKellyPct: Double, val halfKellyPct: Double, val quarterKellyPct: Double, val edgePositive: Boolean)
data class RiskRatiosResult(val sharpe: Double, val sortino: Double, val calmar: Double, val meanReturn: Double)
data class RuinSimResult(val riskOfRuinPct: Double, val medianEndingEquity: Double, val maxDrawdownPct: Double)
data class BudgetSplit(val needs: Double, val growth: Double, val funMoney: Double, val buffer: Double)
data class LoanSummary(val monthlyPayment: Double, val totalInterest: Double, val totalPaid: Double)
data class SettlementTransfer(val from: String, val to: String, val amount: Double)

object OmegaQuantFinanceEngines {

    // #266 ATR Volatility Position Scaler
    fun atrPositionSize(balance: Double, riskPct: Double, atr: Double, atrMult: Double = 2.0): Double {
        if (balance <= 0 || riskPct <= 0 || atr <= 0 || atrMult <= 0) return 0.0
        val stopDist = atr * atrMult
        return (balance * (riskPct / 100.0)) / stopDist
    }

    // #267 Kelly Criterion
    fun calculateKelly(winRatePercent: Double, avgWinToLossRatio: Double): KellyResult {
        val p = (winRatePercent / 100.0).coerceIn(0.0, 1.0)
        val q = 1.0 - p
        val b = avgWinToLossRatio.coerceAtLeast(0.01)
        val f = ((b * p) - q) / b
        val pct = (f * 100.0).coerceAtLeast(0.0)
        return KellyResult(pct, pct * 0.5, pct * 0.25, f > 0.0)
    }

    // #269 FX Session Overlap Clock (UTC)
    fun currentFxSessionsUtc(utcHour: Int = Calendar.getInstance(TimeZone.getTimeZone("UTC")).get(Calendar.HOUR_OF_DAY)): String {
        val open = buildList {
            if (utcHour in 0..8 || utcHour >= 22) add("Sydney/Tokyo")
            if (utcHour in 7..15) add("London")
            if (utcHour in 12..20) add("New York")
        }
        val overlap = when {
            utcHour in 12..15 -> " • PEAK OVERLAP (London/NY)"
            utcHour in 7..8 -> " • Asia/London handover"
            else -> ""
        }
        return "Active: ${open.joinToString(" + ").ifBlank { "Inter-session" }}$overlap"
    }

    // #274 Monte Carlo Risk-of-Ruin Simulation
    fun simulateMonteCarloRuin(
        winRatePct: Double,
        rewardToRisk: Double,
        riskPerTradePct: Double,
        tradesPerRun: Int = 100,
        runs: Int = 400,
        ruinDrawdownPct: Double = 30.0,
        seed: Long = 42L
    ): RuinSimResult {
        val rng = Random(seed)
        val p = (winRatePct / 100.0).coerceIn(0.01, 0.99)
        val r = riskPerTradePct.coerceIn(0.1, 20.0) / 100.0
        val endings = mutableListOf<Double>()
        var ruined = 0
        var worstDd = 0.0
        repeat(runs.coerceIn(50, 2000)) {
            var eq = 100.0
            var peak = 100.0
            var hitRuin = false
            repeat(tradesPerRun.coerceIn(10, 500)) {
                eq *= if (rng.nextDouble() < p) (1.0 + r * rewardToRisk) else (1.0 - r)
                if (eq > peak) peak = eq
                val dd = ((peak - eq) / peak) * 100.0
                if (dd > worstDd) worstDd = dd
                if (dd >= ruinDrawdownPct) hitRuin = true
            }
            if (hitRuin) ruined++
            endings += eq
        }
        endings.sort()
        return RuinSimResult(
            riskOfRuinPct = (ruined.toDouble() / runs.coerceIn(50, 2000)) * 100.0,
            medianEndingEquity = endings[endings.size / 2],
            maxDrawdownPct = worstDd
        )
    }

    // #276 Sharpe, Sortino & Calmar Ratio Calculator
    fun calculateRiskRatios(periodReturnsPct: List<Double>, riskFreePct: Double = 0.0, maxDrawdownPct: Double = 10.0): RiskRatiosResult {
        if (periodReturnsPct.size < 2) return RiskRatiosResult(0.0, 0.0, 0.0, 0.0)
        val mean = periodReturnsPct.average()
        val excess = mean - riskFreePct
        val variance = periodReturnsPct.map { (it - mean).pow(2) }.average()
        val std = sqrt(variance)
        val downsideSq = periodReturnsPct.filter { it < riskFreePct }.map { (it - riskFreePct).pow(2) }
        val downsideDev = if (downsideSq.isNotEmpty()) sqrt(downsideSq.average()) else 0.0
        val sharpe = if (std > 0) excess / std else 0.0
        val sortino = if (downsideDev > 0) excess / downsideDev else 0.0
        val calmar = if (maxDrawdownPct > 0) (mean * periodReturnsPct.size) / maxDrawdownPct else 0.0
        return RiskRatiosResult(sharpe, sortino, calmar, mean)
    }

    // #279 Pairs-Trading Z-Score
    fun calculatePairsZScore(spreadSeries: List<Double>): Double {
        if (spreadSeries.size < 2) return 0.0
        val mean = spreadSeries.average()
        val std = sqrt(spreadSeries.map { (it - mean).pow(2) }.average())
        return if (std > 0) (spreadSeries.last() - mean) / std else 0.0
    }

    // #281 Crypto Perpetual Liquidation Price Estimate
    fun estimateLiquidationPrice(entryPrice: Double, leverage: Double, isLong: Boolean, maintMarginPct: Double = 0.5): Double {
        if (entryPrice <= 0 || leverage <= 0) return 0.0
        val mm = maintMarginPct / 100.0
        return if (isLong) {
            entryPrice * (1.0 - (1.0 / leverage) + mm)
        } else {
            entryPrice * (1.0 + (1.0 / leverage) - mm)
        }.coerceAtLeast(0.0)
    }

    // #283 Earnings Implied Move from ATM Straddle
    fun calculateImpliedMovePct(stockPrice: Double, atmCall: Double, atmPut: Double): Double {
        if (stockPrice <= 0) return 0.0
        return ((atmCall + atmPut) / stockPrice) * 100.0
    }

    // #286 Prop-Firm Compliance Checker
    fun checkPropFirmCompliance(startBalance: Double, currentBalance: Double, dailyLossPct: Double, maxDailyPct: Double = 5.0, maxTotalDdPct: Double = 10.0): String {
        val totalDd = if (startBalance > 0) ((startBalance - currentBalance) / startBalance) * 100.0 else 0.0
        val flags = buildList {
            if (dailyLossPct >= maxDailyPct) add("DAILY LIMIT BREACHED (${"%.2f".format(dailyLossPct)}% >= $maxDailyPct%)")
            else if (dailyLossPct >= maxDailyPct * 0.75) add("Near daily limit (${"%.2f".format(dailyLossPct)}%)")
            if (totalDd >= maxTotalDdPct) add("MAX DRAWDOWN BREACHED (${"%.2f".format(totalDd)}%)")
            else if (totalDd >= maxTotalDdPct * 0.75) add("Near max drawdown (${"%.2f".format(totalDd)}%)")
        }
        return if (flags.isEmpty()) "COMPLIANT • Daily ${"%.2f".format(dailyLossPct)}% | Total DD ${"%.2f".format(totalDd.coerceAtLeast(0.0))}%"
        else flags.joinToString(" | ")
    }

    // #289 Macro Headline Sentiment Scorer
    fun scoreHeadlineSentiment(headline: String): Pair<Int, String> {
        val lower = headline.lowercase(Locale.US)
        val bull = listOf("beat", "surge", "rally", "upgrade", "growth", "profit", "record", "cut rates", "bullish", "strong")
        val bear = listOf("miss", "crash", "plunge", "downgrade", "recession", "loss", "inflation spike", "hike", "bearish", "warning", "default")
        val score = bull.count { lower.contains(it) } - bear.count { lower.contains(it) }
        val label = when {
            score >= 2 -> "Strongly Bullish"
            score == 1 -> "Mildly Bullish"
            score <= -2 -> "Strongly Bearish"
            score == -1 -> "Mildly Bearish"
            else -> "Neutral"
        }
        return score to label
    }

    // #291 Zero-Based Monthly Budget Allocator (50/20/15/15)
    fun allocateZeroBasedBudget(monthlyIncome: Double): BudgetSplit {
        val inc = monthlyIncome.coerceAtLeast(0.0)
        return BudgetSplit(inc * 0.50, inc * 0.20, inc * 0.15, inc * 0.15)
    }

    // #292 Safe-to-Spend Daily Allowance
    fun safeToSpendDaily(cashBalance: Double, upcomingBills: Double, savingsGoal: Double, daysLeftInMonth: Int): Double {
        val days = daysLeftInMonth.coerceAtLeast(1)
        return ((cashBalance - upcomingBills - savingsGoal) / days).coerceAtLeast(0.0)
    }

    // #295 Compound Interest / FIRE Projection
    fun projectCompoundFutureValue(principal: Double, monthlyContrib: Double, annualReturnPct: Double, years: Int): Double {
        val r = (annualReturnPct / 100.0) / 12.0
        val n = years.coerceIn(1, 60) * 12
        var total = principal.coerceAtLeast(0.0)
        repeat(n) { total = total * (1.0 + r) + monthlyContrib.coerceAtLeast(0.0) }
        return total
    }

    // #297 Loan Amortization Summary
    fun calculateLoanSummary(principal: Double, annualRatePct: Double, years: Int): LoanSummary {
        val p = principal.coerceAtLeast(0.0)
        val n = (years.coerceIn(1, 40) * 12)
        val r = (annualRatePct / 100.0) / 12.0
        val monthly = if (r == 0.0) p / n else p * (r * (1.0 + r).pow(n)) / ((1.0 + r).pow(n) - 1.0)
        val totalPaid = monthly * n
        return LoanSummary(monthly, (totalPaid - p).coerceAtLeast(0.0), totalPaid)
    }

    // #300 Split-Bill Minimum-Transfer Settlement Solver
    fun settleGroupBalances(netBalances: Map<String, Double>): List<SettlementTransfer> {
        val debtors = netBalances.filter { it.value < -0.01 }.map { it.key to -it.value }.toMutableList()
        val creditors = netBalances.filter { it.value > 0.01 }.map { it.key to it.value }.toMutableList()
        val transfers = mutableListOf<SettlementTransfer>()
        var i = 0; var j = 0
        while (i < debtors.size && j < creditors.size) {
            val (dName, dAmt) = debtors[i]
            val (cName, cAmt) = creditors[j]
            val pay = minOf(dAmt, cAmt)
            transfers += SettlementTransfer(dName, cName, pay)
            debtors[i] = dName to (dAmt - pay)
            creditors[j] = cName to (cAmt - pay)
            if (debtors[i].second <= 0.01) i++
            if (creditors[j].second <= 0.01) j++
        }
        return transfers
    }

    // #303 Quarterly Tax Reserve
    fun estimateQuarterlyTaxReserve(quarterlyGross: Double, effectiveTaxPct: Double = 25.0): Double =
        (quarterlyGross.coerceAtLeast(0.0) * (effectiveTaxPct.coerceIn(0.0, 60.0) / 100.0))

    // #308 Cost-Per-Use Value Meter
    fun costPerUse(price: Double, uses: Int): Double = if (uses <= 0) price else price / uses

    // #309 Emergency Fund Runway (months)
    fun emergencyRunwayMonths(liquidCash: Double, monthlyBurn: Double): Double =
        if (monthlyBurn <= 0) 0.0 else liquidCash.coerceAtLeast(0.0) / monthlyBurn

    // #483 Tip & Bill Split Calculator
    fun calculateTipSplit(bill: Double, tipPct: Double, people: Int): Triple<Double, Double, Double> {
        val tip = bill.coerceAtLeast(0.0) * (tipPct.coerceAtLeast(0.0) / 100.0)
        val total = bill.coerceAtLeast(0.0) + tip
        val perPerson = total / people.coerceAtLeast(1)
        return Triple(tip, total, perPerson)
    }

    // #312 Hidden Bank Fee Detector
    fun detectHiddenFees(expenses: List<OmniExpenseEntry>): List<OmniExpenseEntry> =
        expenses.filter { e ->
            Regex("(?i)(fee|markup|overdraft|atm|maintenance|commission|surcharge|fx charge)").containsMatchIn(e.merchant + " " + e.category)
        }
}
