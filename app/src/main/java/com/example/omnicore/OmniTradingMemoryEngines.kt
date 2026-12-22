package com.example.omnicore

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

data class PineValidationReport(
    val isValid: Boolean,
    val detectedVersion: String,
    val errors: List<String>,
    val warnings: List<String>
)

data class TradeJournalAnalytics(
    val totalTrades: Int,
    val wins: Int,
    val losses: Int,
    val winRatePercent: Double,
    val netPnl: Double,
    val expectancy: Double,
    val profitFactor: Double,
    val maxDrawdown: Double,
    val bestSymbol: String
)

data class PositionSizeResult(
    val riskAmount: Double,
    val stopDistance: Double,
    val units: Double,
    val notionalValue: Double,
    val rewardToRisk: Double?
)

data class OptionGreeksResult(
    val callPrice: Double,
    val putPrice: Double,
    val callDelta: Double,
    val putDelta: Double,
    val gamma: Double,
    val callThetaDaily: Double,
    val vegaPer1Pct: Double
)

data class BacktestResult(
    val strategyName: String,
    val trades: Int,
    val wins: Int,
    val returnPercent: Double,
    val maxDrawdownPercent: Double,
    val finalEquity: Double
)

data class SubscriptionInsight(
    val merchant: String,
    val averageAmount: Double,
    val currency: String,
    val occurrences: Int,
    val estimatedAnnualCost: Double
)

data class RagSearchHit(
    val title: String,
    val snippet: String,
    val score: Double
)

data class TaxLotResult(
    val method: String,
    val realizedGain: Double,
    val remainingUnits: Double,
    val averageRemainingCost: Double
)

/**
 * Pure Kotlin engines backing Omni-Core Trading/Quant/Finance (#49–#64)
 * and Memory/Knowledge/Reasoning (#65–#74).
 */
object OmniTradingMemoryEngines {

    // #50: Real Pine Script Static Validator
    fun validatePineScript(code: String): PineValidationReport {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val versionMatch = Regex("//@version=(\\d+)").find(code)
        val version = versionMatch?.groupValues?.getOrNull(1)?.let { "v$it" } ?: "unspecified"
        if (versionMatch == null) warnings += "Missing //@version=5 or //@version=6 header."
        if (version == "v3" || version == "v4") warnings += "Legacy Pine $version detected; consider migrating to v5/v6."
        if (!Regex("\\b(indicator|strategy|library)\\s*\\(").containsMatchIn(code)) {
            errors += "Missing indicator(), strategy(), or library() declaration."
        }

        // Balance parens / brackets
        var paren = 0
        var bracket = 0
        var inString: Char? = null
        for (line in code.lines()) {
            val trimmed = line.substringBefore("//")
            for (ch in trimmed) {
                if (inString != null) {
                    if (ch == inString) inString = null
                    continue
                }
                if (ch == '"' || ch == '\'') { inString = ch; continue }
                when (ch) {
                    '(' -> paren++
                    ')' -> paren--
                    '[' -> bracket++
                    ']' -> bracket--
                }
                if (paren < 0) errors += "Unexpected closing ')'."
                if (bracket < 0) errors += "Unexpected closing ']'."
            }
        }
        if (paren != 0) errors += "Unmatched parenthesis count: $paren."
        if (bracket != 0) errors += "Unmatched bracket count: $bracket."
        if (code.contains("study(")) warnings += "study() is deprecated in v5/v6; use indicator()."
        if (code.contains("security(") && !code.contains("request.security(")) {
            warnings += "security() is deprecated; use request.security()."
        }
        if (code.contains("repaint") || (code.contains("request.security") && !code.contains("lookahead"))) {
            warnings += "Verify lookahead_off on request.security() to prevent repainting."
        }
        return PineValidationReport(errors.isEmpty(), version, errors.distinct(), warnings.distinct())
    }

    // #51–#52: Trade Journal Analytics
    fun computeTradeAnalytics(trades: List<OmniTradeJournalEntry>): TradeJournalAnalytics {
        if (trades.isEmpty()) {
            return TradeJournalAnalytics(0, 0, 0, 0.0, 0.0, 0.0, 0.0, 0.0, "-")
        }
        val sorted = trades.sortedBy { it.timestampMs }
        val pnls = sorted.map { it.netPnl }
        val wins = pnls.count { it > 0.0 }
        val losses = pnls.count { it < 0.0 }
        val grossWin = pnls.filter { it > 0.0 }.sum()
        val grossLoss = abs(pnls.filter { it < 0.0 }.sum())
        val net = pnls.sum()
        var equity = 0.0
        var peak = 0.0
        var maxDd = 0.0
        for (p in pnls) {
            equity += p
            if (equity > peak) peak = equity
            val dd = peak - equity
            if (dd > maxDd) maxDd = dd
        }
        val bestSymbol = trades.groupBy { it.symbol.uppercase(Locale.US) }
            .maxByOrNull { e -> e.value.sumOf { it.netPnl } }?.key ?: "-"
        return TradeJournalAnalytics(
            totalTrades = trades.size,
            wins = wins,
            losses = losses,
            winRatePercent = (wins.toDouble() / trades.size) * 100.0,
            netPnl = net,
            expectancy = net / trades.size,
            profitFactor = if (grossLoss > 0.0) grossWin / grossLoss else if (grossWin > 0.0) 99.9 else 0.0,
            maxDrawdown = maxDd,
            bestSymbol = bestSymbol
        )
    }

    // #53: Position Size & Margin Calculator
    fun calculatePositionSize(
        accountBalance: Double,
        riskPercent: Double,
        entryPrice: Double,
        stopPrice: Double,
        targetPrice: Double? = null
    ): Result<PositionSizeResult> {
        val stopDist = abs(entryPrice - stopPrice)
        if (accountBalance <= 0 || riskPercent <= 0 || entryPrice <= 0 || stopDist <= 0.0) {
            return Result.failure(IllegalArgumentException("Enter positive balance, risk %, entry, and distinct stop price."))
        }
        val riskAmt = accountBalance * (riskPercent / 100.0)
        val units = riskAmt / stopDist
        val rr = targetPrice?.let { abs(it - entryPrice) / stopDist }
        return Result.success(PositionSizeResult(riskAmt, stopDist, units, units * entryPrice, rr))
    }

    // #54: Correlation Exposure Warning Matrix
    fun analyzeCorrelationExposure(symbols: List<String>): List<String> {
        val upper = symbols.map { it.trim().uppercase(Locale.US) }.filter { it.isNotBlank() }
        if (upper.size < 2) return emptyList()
        val warnings = mutableListOf<String>()
        val usdLongs = upper.filter { it.startsWith("USD") }
        val usdShorts = upper.filter { it.endsWith("USD") && !it.startsWith("BTC") && !it.startsWith("ETH") }
        if (usdLongs.size >= 2) warnings += "High USD-long concentration: ${usdLongs.joinToString(", ")}"
        if (usdShorts.size >= 2) warnings += "High USD-short concentration: ${usdShorts.joinToString(", ")}"
        val crypto = upper.filter { it.contains("BTC") || it.contains("ETH") || it.contains("SOL") }
        if (crypto.size >= 2) warnings += "Correlated crypto beta cluster: ${crypto.joinToString(", ")}"
        val metals = upper.filter { it.contains("XAU") || it.contains("XAG") || it.contains("GOLD") || it.contains("SILVER") }
        if (metals.size >= 2) warnings += "Correlated precious-metals exposure: ${metals.joinToString(", ")}"
        return warnings
    }

    // #55: SMA Crossover Backtester
    fun runSmaCrossoverBacktest(prices: List<Double>, fastPeriod: Int = 5, slowPeriod: Int = 12, initialEquity: Double = 10_000.0): BacktestResult {
        if (prices.size <= slowPeriod + 1 || fastPeriod >= slowPeriod || fastPeriod < 1) {
            return BacktestResult("SMA($fastPeriod/$slowPeriod)", 0, 0, 0.0, 0.0, initialEquity)
        }
        var equity = initialEquity
        var peak = equity
        var maxDd = 0.0
        var entry: Double? = null
        var trades = 0
        var wins = 0

        for (i in slowPeriod until prices.size) {
            val prevFast = prices.subList(i - fastPeriod, i).average()
            val prevSlow = prices.subList(i - slowPeriod, i).average()
            val curFast = prices.subList(i - fastPeriod + 1, i + 1).average()
            val curSlow = prices.subList(i - slowPeriod + 1, i + 1).average()
            if (entry == null && prevFast <= prevSlow && curFast > curSlow) {
                entry = prices[i]
            } else if (entry != null && ((prevFast >= prevSlow && curFast < curSlow) || i == prices.lastIndex)) {
                val ret = (prices[i] - entry) / entry
                equity *= (1.0 + ret)
                trades++
                if (ret > 0) wins++
                entry = null
                if (equity > peak) peak = equity
                val dd = if (peak > 0) ((peak - equity) / peak) * 100.0 else 0.0
                if (dd > maxDd) maxDd = dd
            }
        }
        val retPct = ((equity - initialEquity) / initialEquity) * 100.0
        return BacktestResult("SMA($fastPeriod/$slowPeriod)", trades, wins, retPct, maxDd, equity)
    }

    // #56: Black-Scholes Option Greeks Calculator
    fun calculateBlackScholesGreeks(
        spot: Double,
        strike: Double,
        timeYears: Double,
        rateDecimal: Double,
        volatilityDecimal: Double
    ): Result<OptionGreeksResult> {
        if (spot <= 0 || strike <= 0 || timeYears <= 0 || volatilityDecimal <= 0) {
            return Result.failure(IllegalArgumentException("Spot, strike, time, and volatility must be positive."))
        }
        val sqrtT = sqrt(timeYears)
        val d1 = (ln(spot / strike) + (rateDecimal + 0.5 * volatilityDecimal * volatilityDecimal) * timeYears) / (volatilityDecimal * sqrtT)
        val d2 = d1 - volatilityDecimal * sqrtT
        val nd1 = normalCdf(d1)
        val nd2 = normalCdf(d2)
        val pdfD1 = normalPdf(d1)
        val disc = exp(-rateDecimal * timeYears)

        val call = spot * nd1 - strike * disc * nd2
        val put = strike * disc * normalCdf(-d2) - spot * normalCdf(-d1)
        val gamma = pdfD1 / (spot * volatilityDecimal * sqrtT)
        val vega = (spot * pdfD1 * sqrtT) / 100.0
        val callTheta = (-(spot * pdfD1 * volatilityDecimal) / (2.0 * sqrtT) - rateDecimal * strike * disc * nd2) / 365.0
        return Result.success(OptionGreeksResult(call, put, nd1, nd1 - 1.0, gamma, callTheta, vega))
    }

    private fun normalPdf(x: Double): Double = exp(-0.5 * x * x) / sqrt(2.0 * PI)

    private fun normalCdf(x: Double): Double {
        // Abramowitz & Stegun approximation (error < 7.5e-8)
        val t = 1.0 / (1.0 + 0.2316419 * abs(x))
        val d = 0.3989422804014327 * exp(-x * x / 2.0)
        val p = d * t * (0.31938153 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))))
        return if (x >= 0.0) 1.0 - p else p
    }

    // #60: Dividend yield & annual income
    fun calculateDividendIncome(shares: Double, annualDividendPerShare: Double, avgBuyPrice: Double): Pair<Double, Double> {
        val annualIncome = (shares * annualDividendPerShare).coerceAtLeast(0.0)
        val yieldOnCost = if (avgBuyPrice > 0) (annualDividendPerShare / avgBuyPrice) * 100.0 else 0.0
        return annualIncome to yieldOnCost
    }

    // #61: Expense SMS / Bank Alert Parser
    fun parseExpenseSms(rawSms: String): OmniExpenseEntry? {
        val amtMatch = Regex("(?i)(USD|EUR|GBP|KES|KSh|\\$|€|£)\\s*(\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})|\\d+(?:\\.\\d{1,2})?)").find(rawSms)
            ?: Regex("(?i)(\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2}))\\s*(USD|EUR|GBP|KES)").find(rawSms)
            ?: return null
        val g1 = amtMatch.groupValues[1]
        val g2 = amtMatch.groupValues[2]
        val (rawCur, rawAmt) = if (g1.firstOrNull()?.isDigit() == true) g2 to g1 else g1 to g2
        val currency = when (rawCur.uppercase(Locale.US)) {
            "$", "USD" -> "USD"
            "€", "EUR" -> "EUR"
            "£", "GBP" -> "GBP"
            "KSH", "KES" -> "KES"
            else -> "USD"
        }
        val amount = rawAmt.replace(",", "").toDoubleOrNull() ?: return null
        val merchant = Regex("(?i)(?:at|to|from)\\s+([A-Za-z0-9&'.\\- ]{2,28})").find(rawSms)?.groupValues?.getOrNull(1)
            ?.trim()?.trimEnd('.', ',') ?: "Merchant"
        val lower = rawSms.lowercase(Locale.US)
        val category = when {
            lower.contains("uber") || lower.contains("fuel") || lower.contains("bolt") -> "Transport"
            lower.contains("netflix") || lower.contains("spotify") || lower.contains("subscription") -> "Subscription"
            lower.contains("market") || lower.contains("grocery") || lower.contains("coffee") || lower.contains("food") -> "Food"
            lower.contains("rent") || lower.contains("electric") || lower.contains("wifi") -> "Bills"
            else -> "General"
        }
        val isRecurring = category == "Subscription" || lower.contains("monthly") || lower.contains("renewal")
        return OmniExpenseEntry(merchant = merchant, amount = amount, currency = currency, category = category, isRecurring = isRecurring)
    }

    // #62: Recurring Subscription Detector
    fun detectRecurringSubscriptions(expenses: List<OmniExpenseEntry>): List<SubscriptionInsight> {
        return expenses.groupBy { it.merchant.trim().lowercase(Locale.US) }
            .filter { (_, list) -> list.size >= 2 || list.any { it.isRecurring } }
            .map { (_, list) ->
                val avg = list.map { it.amount }.average()
                val cur = list.first().currency
                SubscriptionInsight(
                    merchant = list.first().merchant,
                    averageAmount = avg,
                    currency = cur,
                    occurrences = list.size,
                    estimatedAnnualCost = avg * 12.0
                )
            }
            .sortedByDescending { it.estimatedAnnualCost }
    }

    // #63: Offline Currency Converter
    fun convertCurrency(amount: Double, from: String, to: String, ratesFromUsd: Map<String, Double>): Double? {
        val f = ratesFromUsd[from.uppercase(Locale.US)] ?: return null
        val t = ratesFromUsd[to.uppercase(Locale.US)] ?: return null
        if (f <= 0.0) return null
        return (amount / f) * t
    }

    // #64: Tax-Lot FIFO / LIFO Estimator
    fun estimateTaxLotGain(lots: List<Pair<Double, Double>>, sellUnits: Double, sellPrice: Double, lifo: Boolean): TaxLotResult {
        val ordered = (if (lifo) lots.reversed() else lots).map { it.first to it.second }.toMutableList()
        var toSell = sellUnits
        var costBasis = 0.0
        var i = 0
        while (toSell > 0.0 && i < ordered.size) {
            val (qty, price) = ordered[i]
            val taken = minOf(qty, toSell)
            costBasis += taken * price
            ordered[i] = (qty - taken) to price
            toSell -= taken
            i++
        }
        val soldQty = sellUnits - toSell
        val remaining = ordered.filter { it.first > 0.0001 }
        val remUnits = remaining.sumOf { it.first }
        val avgRem = if (remUnits > 0) remaining.sumOf { it.first * it.second } / remUnits else 0.0
        return TaxLotResult(if (lifo) "LIFO" else "FIFO", (soldQty * sellPrice) - costBasis, remUnits, avgRem)
    }

    // #84: CSV Expense Report Export
    fun exportExpensesToCsv(expenses: List<OmniExpenseEntry>): String {
        val sb = StringBuilder("Merchant,Amount,Currency,Category,Recurring\n")
        for (e in expenses) {
            val safeMerchant = e.merchant.replace("\"", "\"\"")
            sb.appendLine("\"$safeMerchant\",${String.format(Locale.US, "%.2f", e.amount)},${e.currency},${e.category},${e.isRecurring}")
        }
        return sb.toString()
    }

    // #65–#66: Local TF-IDF Cosine Semantic RAG Search
    fun semanticSearch(query: String, documents: List<Pair<String, String>>, topK: Int = 6): List<RagSearchHit> {
        val qTokens = tokenize(query)
        if (qTokens.isEmpty() || documents.isEmpty()) return emptyList()
        val docTokensList = documents.map { tokenize("${it.first} ${it.second}") }
        val n = documents.size.toDouble()
        val idf = (qTokens + docTokensList.flatten()).toSet().associateWith { term ->
            val df = docTokensList.count { it.contains(term) }
            ln((n + 1.0) / (df + 1.0)) + 1.0
        }
        fun tfidf(tokens: List<String>): Map<String, Double> {
            val counts = tokens.groupingBy { it }.eachCount()
            val len = max(1, tokens.size).toDouble()
            return counts.mapValues { (t, c) -> (c / len) * (idf[t] ?: 1.0) }
        }
        val qVec = tfidf(qTokens)
        return documents.mapIndexedNotNull { idx, (title, body) ->
            val dVec = tfidf(docTokensList[idx])
            val score = cosineSimilarity(qVec, dVec)
            if (score > 0.01) RagSearchHit(title, body.take(180), score) else null
        }.sortedByDescending { it.score }.take(topK)
    }

    private fun tokenize(text: String): List<String> {
        val stop = setOf("the", "and", "for", "that", "this", "with", "from", "are", "was", "have", "you", "your", "can", "about", "what")
        return text.lowercase(Locale.US)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && it !in stop }
    }

    private fun cosineSimilarity(a: Map<String, Double>, b: Map<String, Double>): Double {
        val dot = a.entries.sumOf { (k, v) -> v * (b[k] ?: 0.0) }
        val normA = sqrt(a.values.sumOf { it * it })
        val normB = sqrt(b.values.sumOf { it * it })
        return if (normA == 0.0 || normB == 0.0) 0.0 else dot / (normA * normB)
    }

    // #68 & #74: Contradiction Detector & Assumption Audit
    fun detectContradictions(statements: List<String>): List<String> {
        val warnings = mutableListOf<String>()
        val timeMentions = mutableMapOf<String, MutableSet<String>>()
        val budgetMentions = mutableListOf<Pair<String, Double>>()
        val timeRegex = Regex("(?i)\\b(meeting|flight|alarm|call|deadline)\\b[^.\\n]{0,30}\\b(\\d{1,2}:\\d{2}|\\d{1,2}\\s?(?:am|pm))\\b")
        val budgetRegex = Regex("(?i)\\b(?:budget|limit|cap)\\b[^0-9\\n]{0,12}(\\d+(?:\\.\\d+)?)")
        for (s in statements) {
            timeRegex.findAll(s).forEach { m ->
                val topic = m.groupValues[1].lowercase(Locale.US)
                val time = m.groupValues[2].lowercase(Locale.US).replace(" ", "")
                timeMentions.getOrPut(topic) { mutableSetOf() }.add(time)
            }
            budgetRegex.find(s)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { amt ->
                budgetMentions += s.take(40) to amt
            }
        }
        timeMentions.filter { it.value.size > 1 }.forEach { (topic, times) ->
            warnings += "Conflicting $topic times: ${times.joinToString(" vs ")}"
        }
        val distinctBudgets = budgetMentions.map { it.second }.distinct()
        if (distinctBudgets.size > 1) {
            warnings += "Conflicting budget/limit values: ${distinctBudgets.joinToString(" vs ")}"
        }
        return warnings
    }

    fun auditAssumptions(claim: String): List<String> {
        val lower = claim.lowercase(Locale.US)
        val notes = mutableListOf<String>()
        if (Regex("\\b(always|never|guaranteed|100%|certain|impossible)\\b").containsMatchIn(lower)) {
            notes += "Contains absolute language — verify edge cases and failure rates."
        }
        if (Regex("\\b(probably|maybe|might|seems|assume|likely)\\b").containsMatchIn(lower)) {
            notes += "Contains hedged assumption — request primary evidence or numbers."
        }
        if (!Regex("\\d").containsMatchIn(lower)) {
            notes += "No quantitative metric cited — ask for sample size or timeframe."
        }
        if (notes.isEmpty()) notes += "Claim is specific; still verify primary source date."
        return notes
    }

    // #71: Real SM-2 Spaced Repetition Scheduler
    fun reviewFlashcardSm2(card: OmniFlashcard, quality: Int, nowMs: Long = System.currentTimeMillis()): OmniFlashcard {
        val q = quality.coerceIn(0, 5)
        var reps = card.repetitions
        var interval = card.intervalDays
        var ef = card.easeFactor
        if (q < 3) {
            reps = 0
            interval = 1
        } else {
            interval = when (reps) {
                0 -> 1
                1 -> 6
                else -> (interval * ef).toInt().coerceAtLeast(1)
            }
            reps += 1
        }
        ef = (ef + (0.1 - (5 - q) * (0.08 + (5 - q) * 0.02))).coerceAtLeast(1.3)
        return card.copy(
            repetitions = reps,
            intervalDays = interval,
            easeFactor = ef,
            nextReviewMs = nowMs + interval * 86_400_000L
        )
    }
}
