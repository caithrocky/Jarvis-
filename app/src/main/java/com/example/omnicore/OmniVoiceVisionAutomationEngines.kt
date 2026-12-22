package com.example.omnicore

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class ReceiptExtraction(
    val vendor: String,
    val date: String,
    val currency: String,
    val subtotal: Double?,
    val tax: Double?,
    val total: Double?
)

data class VoicemailSpamAssessment(
    val scorePercent: Int,
    val verdict: String,
    val triggers: List<String>
)

data class BusinessCardVCard(
    val fullName: String,
    val phone: String,
    val email: String,
    val company: String,
    val vCardText: String
)

data class AllergenScanResult(
    val flaggedAllergens: List<String>,
    val cautionTerms: List<String>,
    val summary: String
)

data class GeofenceEvaluation(
    val distanceMeters: Double,
    val insideRadius: Boolean
)

data class RuleEvaluationResult(
    val matchedRules: List<OmniAutomationRule>,
    val skippedReason: String = ""
)

data class UnifiedInboxDigest(
    val urgentCount: Int,
    val normalCount: Int,
    val summaryLines: List<String>
)

/**
 * Pure Kotlin engines backing Omni-Core Voice/Audio (#1–#12), Vision/Eyes (#13–#22),
 * Android Automation (#23–#38), and Messaging/Social (#39–#48).
 */
object OmniVoiceVisionAutomationEngines {

    // #1–#12: Voice, Audio & Wake helpers
    fun shouldTriggerBargeIn(rmsDb: Float, isTtsSpeaking: Boolean, whisperMode: Boolean): Boolean {
        if (!isTtsSpeaking) return false
        val threshold = if (whisperMode) -24f else -14f
        return rmsDb >= threshold
    }

    fun matchesCustomWakePhrase(heard: String, configuredPhrase: String): Boolean {
        val h = heard.lowercase(Locale.US).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        val p = configuredPhrase.lowercase(Locale.US).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (h.isBlank() || p.isBlank()) return false
        if (h.contains(p)) return true
        val tokensP = p.split(" ")
        val tokensH = h.split(" ")
        if (tokensP.size == 1) return tokensH.any { levenshtein(it, tokensP.first()) <= 1 }
        val overlap = tokensP.count { tp -> tokensH.any { th -> levenshtein(th, tp) <= 1 } }
        return overlap >= tokensP.size
    }

    fun computeAdaptiveSpeechRate(baseRate: Float, text: String, urgent: Boolean): Float {
        val words = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        val lengthBoost = when {
            urgent -> 0.14f
            words > 65 -> 0.08f
            words in 1..12 -> -0.04f
            else -> 0f
        }
        return (baseRate + lengthBoost).coerceIn(0.75f, 1.55f)
    }

    fun detectCodeSwitchLanguages(text: String): List<String> {
        val lower = text.lowercase(Locale.US)
        val detected = mutableListOf<String>()
        if (Regex("\\b(hello|please|open|alarm|trade|today|what|how|send|thanks)\\b").containsMatchIn(lower)) detected += "en"
        if (Regex("\\b(habari|sasa|asante|tafadhali|fungua|tuma|kesho|pesa|karibu)\\b").containsMatchIn(lower)) detected += "sw"
        if (Regex("\\b(hola|gracias|por favor|mañana|abre|envia|como|buenos)\\b").containsMatchIn(lower)) detected += "es"
        if (Regex("\\b(bonjour|merci|sil vous|demain|ouvre|comment|salut)\\b").containsMatchIn(lower)) detected += "fr"
        if (Regex("[\\u0600-\\u06FF]").containsMatchIn(text)) detected += "ar"
        if (Regex("[\\u4E00-\\u9FFF]").containsMatchIn(text)) detected += "zh"
        if (Regex("[\\u0900-\\u097F]").containsMatchIn(text)) detected += "hi"
        return if (detected.isEmpty()) listOf("en") else detected.distinct()
    }

    fun diarizeMeetingTranscript(rawTranscript: String): List<String> {
        return rawTranscript.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .mapIndexed { idx, line ->
                if (Regex("^[A-Za-z][A-Za-z0-9 _]{0,20}:").containsMatchIn(line)) line
                else "Speaker ${(idx % 2) + 1}: $line"
            }
    }

    fun scoreVoicemailSpam(transcript: String): VoicemailSpamAssessment {
        val lower = transcript.lowercase(Locale.US)
        val indicators = listOf(
            "extended warranty" to 30,
            "social security" to 35,
            "arrest warrant" to 40,
            "gift card" to 35,
            "urgent action required" to 25,
            "verify your bank" to 35,
            "press 1" to 20,
            "crypto doubling" to 35,
            "tax debt" to 30,
            "wire transfer" to 30,
            "final notice" to 22
        )
        val hits = indicators.filter { lower.contains(it.first) }
        val score = hits.sumOf { it.second }.coerceIn(0, 100)
        val verdict = when {
            score >= 60 -> "High Scam Risk"
            score >= 30 -> "Suspicious"
            else -> "Likely Legitimate"
        }
        return VoicemailSpamAssessment(score, verdict, hits.map { it.first })
    }

    fun buildCallScreeningGreeting(ownerName: String, callerLabel: String): String {
        val caller = callerLabel.ifBlank { "there" }
        return "Hello $caller, you've reached $ownerName's assistant Zyrax. Please state your name and reason for calling so I can pass it along right away."
    }

    // #13–#22: Vision & Eyes text/document parsers
    fun parseReceipt(rawText: String): ReceiptExtraction {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }
        val vendor = lines.firstOrNull { !it.contains(Regex("\\d{2,}")) } ?: lines.firstOrNull().orEmpty().ifBlank { "Unknown Vendor" }
        val dateMatch = Regex("\\b(\\d{4}-\\d{2}-\\d{2}|\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4})\\b").find(rawText)?.value.orEmpty()
        val currency = when {
            rawText.contains("EUR", true) || rawText.contains("€") -> "EUR"
            rawText.contains("GBP", true) || rawText.contains("£") -> "GBP"
            rawText.contains("KES", true) || rawText.contains("KSh", true) -> "KES"
            else -> "USD"
        }
        fun extractLabeledAmount(label: String): Double? {
            val regex = Regex("(?i)$label[^0-9\\n]{0,12}(\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})|\\d+(?:\\.\\d{1,2})?)")
            return regex.find(rawText)?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()
        }
        val subtotal = extractLabeledAmount("sub\\s*total")
        val tax = extractLabeledAmount("(?:sales\\s*)?tax|vat")
        val total = extractLabeledAmount("(?:grand\\s*)?total|amount\\s*due")
            ?: Regex("(\\d+\\.\\d{2})").findAll(rawText).mapNotNull { it.value.toDoubleOrNull() }.maxOrNull()
        return ReceiptExtraction(vendor, dateMatch, currency, subtotal, tax, total)
    }

    fun evaluateArithmeticExpression(expr: String): Result<Double> {
        val cleaned = expr.replace("×", "*").replace("÷", "/").replace(" ", "")
        if (cleaned.isBlank()) return Result.failure(IllegalArgumentException("Empty equation"))
        if (!cleaned.matches(Regex("^[0-9.+\\-*/()^]+$"))) {
            return Result.failure(IllegalArgumentException("Only numbers and + - * / ^ ( ) are supported"))
        }
        return runCatching { ArithmeticParser(cleaned).parse() }
    }

    fun parseBusinessCardToVCard(rawText: String): BusinessCardVCard {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotBlank() }
        val email = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}").find(rawText)?.value.orEmpty()
        val phone = Regex("(\\+?\\d[\\d\\s()\\-]{6,}\\d)").find(rawText)?.value?.trim().orEmpty()
        val name = lines.firstOrNull { !it.contains("@") && !it.contains(Regex("\\d{4,}")) } ?: "Contact"
        val company = lines.drop(1).firstOrNull { it != name && !it.contains("@") && !it.contains(Regex("\\d{4,}")) }.orEmpty()
        val vCard = buildString {
            appendLine("BEGIN:VCARD")
            appendLine("VERSION:3.0")
            appendLine("FN:$name")
            if (company.isNotBlank()) appendLine("ORG:$company")
            if (phone.isNotBlank()) appendLine("TEL:$phone")
            if (email.isNotBlank()) appendLine("EMAIL:$email")
            append("END:VCARD")
        }
        return BusinessCardVCard(name, phone, email, company, vCard)
    }

    fun scanAllergensAndCautions(ingredientsText: String): AllergenScanResult {
        val lower = ingredientsText.lowercase(Locale.US)
        val allergens = listOf("peanut", "tree nut", "almond", "cashew", "walnut", "milk", "dairy", "lactose", "egg", "soy", "wheat", "gluten", "fish", "shellfish", "shrimp", "sesame", "sulfite")
        val cautions = listOf("ibuprofen", "aspirin", "acetaminophen", "paracetamol", "penicillin", "high fructose", "aspartame", "alcohol", "caffeine", "sedative")
        val foundAllergens = allergens.filter { lower.contains(it) }
        val foundCautions = cautions.filter { lower.contains(it) }
        val summary = if (foundAllergens.isEmpty() && foundCautions.isEmpty()) {
            "No common allergens or caution ingredients detected."
        } else {
            "Flagged ${foundAllergens.size} allergen(s) and ${foundCautions.size} caution term(s)."
        }
        return AllergenScanResult(foundAllergens, foundCautions, summary)
    }

    fun formatSrtSubtitles(lines: List<String>, secondsPerLine: Int = 4): String {
        val step = secondsPerLine.coerceIn(1, 30)
        return lines.filter { it.isNotBlank() }.mapIndexed { idx, line ->
            val start = idx * step
            val end = start + step
            "${idx + 1}\n${formatSrtTime(start)} --> ${formatSrtTime(end)}\n${line.trim()}\n"
        }.joinToString("\n")
    }

    private fun formatSrtTime(totalSeconds: Int): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return String.format(Locale.US, "%02d:%02d:%02d,000", h, m, s)
    }

    fun extractWhiteboardActionItems(rawText: String): List<String> {
        return rawText.lines()
            .map { it.trim().removePrefix("-").removePrefix("*").removePrefix("•").trim() }
            .filter { line ->
                line.length >= 4 && (
                    Regex("(?i)\\b(todo|action|call|send|buy|fix|build|review|schedule|follow up|finish|email|ship|test|update)\\b").containsMatchIn(line) ||
                        line.startsWith("[ ]")
                    )
            }
            .map { it.removePrefix("[ ]").trim() }
    }

    // #23–#38: Android Device Automation helpers
    fun evaluateGeofence(lat1: Double, lon1: Double, targetLat: Double, targetLon: Double, radiusMeters: Double): GeofenceEvaluation {
        val r = 6371000.0
        val dLat = Math.toRadians(targetLat - lat1)
        val dLon = Math.toRadians(targetLon - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(targetLat)) * sin(dLon / 2).pow(2)
        val distance = 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
        return GeofenceEvaluation(distance, distance <= radiusMeters)
    }

    fun evaluateAutomationRules(
        rules: List<OmniAutomationRule>,
        currentTimeHhMm: String,
        batteryPercent: Int,
        isCharging: Boolean,
        connectedWifi: Boolean,
        foregroundApp: String,
        panicLockdown: Boolean
    ): RuleEvaluationResult {
        if (panicLockdown) return RuleEvaluationResult(emptyList(), "Panic Lockdown active — automations paused.")
        val matched = rules.filter { rule ->
            if (!rule.enabled) return@filter false
            when (rule.triggerType.uppercase(Locale.US)) {
                "TIME" -> rule.triggerValue.trim() == currentTimeHhMm.trim()
                "BATTERY_LOW" -> batteryPercent <= (rule.triggerValue.toIntOrNull() ?: 15)
                "CHARGING" -> isCharging && (rule.triggerValue.isBlank() || rule.triggerValue == currentTimeHhMm)
                "WIFI" -> connectedWifi
                "APP" -> foregroundApp.contains(rule.triggerValue, ignoreCase = true)
                else -> false
            }
        }
        return RuleEvaluationResult(matched)
    }

    fun categorizeFileName(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "pdf", "doc", "docx", "txt", "md", "csv", "xlsx", "pptx" -> "Documents"
            "jpg", "jpeg", "png", "webp", "heic", "gif" -> "Images"
            "mp4", "mov", "mkv", "webm" -> "Videos"
            "mp3", "wav", "m4a", "flac", "ogg" -> "Audio"
            "zip", "rar", "7z", "tar", "gz" -> "Archives"
            "kt", "java", "py", "js", "ts", "json", "xml", "pine" -> "Code"
            "apk", "aab" -> "Installers"
            else -> "Other"
        }
    }

    fun findDuplicateFileNames(files: List<Pair<String, Long>>): Map<String, List<String>> {
        return files.groupBy { "${it.first.substringAfterLast('/').lowercase(Locale.US)}|${it.second}" }
            .filter { it.value.size > 1 }
            .mapValues { entry -> entry.value.map { it.first } }
    }

    fun draftMissedCallSms(callerName: String, contextNote: String = "in a meeting"): String {
        val name = callerName.trim().ifBlank { "there" }
        return "Hi $name, sorry I missed your call — I'm $contextNote right now. I'll call you back as soon as I'm free."
    }

    // #39–#48: Messaging & Social helpers
    fun buildUnifiedInboxDigest(entries: List<String>, vipContacts: List<String>): UnifiedInboxDigest {
        val vipLower = vipContacts.map { it.lowercase(Locale.US) }
        val urgent = mutableListOf<String>()
        val normal = mutableListOf<String>()
        for (line in entries) {
            val l = line.lowercase(Locale.US)
            if (vipLower.any { it.isNotBlank() && l.contains(it) } || l.contains("urgent") || l.contains("otp") || l.contains("asap")) {
                urgent += line
            } else {
                normal += line
            }
        }
        val lines = buildList {
            if (urgent.isNotEmpty()) {
                add("VIP / Urgent (${urgent.size}):")
                urgent.take(5).forEach { add("• $it") }
            }
            if (normal.isNotEmpty()) {
                add("Digest (${normal.size}):")
                normal.take(6).forEach { add("• $it") }
            }
        }
        return UnifiedInboxDigest(urgent.size, normal.size, lines)
    }

    fun generateSmartReplies(incomingMessage: String): List<String> {
        val lower = incomingMessage.lowercase(Locale.US)
        return when {
            lower.contains("?") && (lower.contains("free") || lower.contains("meet") || lower.contains("call")) -> listOf(
                "Yes, I'm free later today — what time works best?",
                "Busy right now, can we do tomorrow morning?",
                "Send me a quick summary first and I'll confirm."
            )
            lower.contains("thank") -> listOf(
                "You're welcome! Happy to help.",
                "Anytime — let me know if you need anything else.",
                "Glad that worked out!"
            )
            else -> listOf(
                "Got it — thanks for the update!",
                "Sounds good, I'll handle that shortly.",
                "Can you share a bit more detail when you have a moment?"
            )
        }
    }

    fun detectFollowUpNudges(threads: List<Pair<String, Int>>): List<String> {
        return threads.filter { it.second >= 48 }
            .sortedByDescending { it.second }
            .map { (name, hours) -> "Follow up with $name (no reply in ${hours / 24}d ${hours % 24}h)" }
    }

    fun planSocialPost(topic: String, platform: String = "LinkedIn"): String {
        val clean = topic.trim().ifBlank { "New update" }
        val tagBase = clean.split(Regex("\\s+")).filter { it.length > 3 }.take(4)
            .joinToString(" ") { "#${it.replace(Regex("[^A-Za-z0-9]"), "")}" }
        return buildString {
            appendLine("[$platform Draft]")
            appendLine("Hook: Here's what actually moved the needle with $clean.")
            appendLine("Body: 1) Key lesson  2) What we changed  3) Practical takeaway.")
            appendLine("CTA: What's your approach?")
            append("Tags: ${tagBase.ifBlank { "#Focus #Build #Growth" }}")
        }
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }

    private class ArithmeticParser(private val s: String) {
        private var pos = 0

        fun parse(): Double {
            val result = parseExpr()
            if (pos != s.length) throw IllegalArgumentException("Unexpected character at index $pos")
            return result
        }

        private fun parseExpr(): Double {
            var x = parseTerm()
            while (pos < s.length) {
                when (s[pos]) {
                    '+' -> { pos++; x += parseTerm() }
                    '-' -> { pos++; x -= parseTerm() }
                    else -> return x
                }
            }
            return x
        }

        private fun parseTerm(): Double {
            var x = parsePower()
            while (pos < s.length) {
                when (s[pos]) {
                    '*' -> { pos++; x *= parsePower() }
                    '/' -> {
                        pos++
                        val d = parsePower()
                        if (d == 0.0) throw ArithmeticException("Division by zero")
                        x /= d
                    }
                    else -> return x
                }
            }
            return x
        }

        private fun parsePower(): Double {
            var x = parseFactor()
            if (pos < s.length && s[pos] == '^') {
                pos++
                x = x.pow(parsePower())
            }
            return x
        }

        private fun parseFactor(): Double {
            if (pos < s.length && s[pos] == '+') { pos++; return parseFactor() }
            if (pos < s.length && s[pos] == '-') { pos++; return -parseFactor() }
            if (pos < s.length && s[pos] == '(') {
                pos++
                val v = parseExpr()
                if (pos >= s.length || s[pos] != ')') throw IllegalArgumentException("Missing closing parenthesis")
                pos++
                return v
            }
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            if (start == pos) throw IllegalArgumentException("Expected number at index $pos")
            return s.substring(start, pos).toDouble()
        }
    }

    fun formatMeters(m: Double): String = if (m >= 1000) String.format(Locale.US, "%.2f km", m / 1000.0) else "${max(0, m.toInt())} m"
}
