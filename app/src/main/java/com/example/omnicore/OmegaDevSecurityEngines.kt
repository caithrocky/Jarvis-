package com.example.omnicore

import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class JwtDecoded(val headerJson: String, val payloadJson: String, val isValidFormat: Boolean)
data class PasswordAudit(val entropyBits: Double, val strength: String, val tips: List<String>)
data class EmailAuthReport(val spf: String, val dkim: String, val dmarc: String, val verdict: String)

/**
 * Pure Kotlin offline Developer (#317–#342) and Cyber-Security (#525–#550) engines.
 * No API 26 java.util.Base64 — fully minSdk 24 & JVM unit-test compatible.
 */
object OmegaDevSecurityEngines {

    // #318 Regex Tester
    fun testRegex(pattern: String, sample: String): Result<List<String>> = runCatching {
        Regex(pattern).findAll(sample).map { it.value }.toList()
    }

    // #320 Offline JWT Decoder
    fun decodeJwtOffline(token: String): JwtDecoded {
        val parts = token.trim().split(".")
        if (parts.size < 2) return JwtDecoded("", "", false)
        return runCatching {
            val header = String(base64UrlDecode(parts[0]), StandardCharsets.UTF_8)
            val payload = String(base64UrlDecode(parts[1]), StandardCharsets.UTF_8)
            JwtDecoded(header, payload, true)
        }.getOrElse { JwtDecoded("", "", false) }
    }

    // #321 Cron Expression Humanizer
    fun humanizeCron(expr: String): String {
        val p = expr.trim().split(Regex("\\s+"))
        if (p.size != 5) return "Expected 5 fields: min hour day month weekday (e.g. 0 9 * * 1-5)"
        val (min, hr, dom, mon, dow) = p
        val timeStr = when {
            min.startsWith("*/") && hr == "*" -> "every ${min.drop(2)} minute(s)"
            hr.startsWith("*/") -> "every ${hr.drop(2)} hour(s) at minute :${min.padStart(2, '0')}"
            hr == "*" -> "every hour at minute :${min.padStart(2, '0')}"
            else -> "at ${hr.padStart(2, '0')}:${min.padStart(2, '0')}"
        }
        val dayStr = when {
            dom == "*" && mon == "*" && dow == "*" -> "every day"
            dow == "1-5" -> "weekdays (Mon–Fri)"
            dow != "*" -> "on weekday(s) $dow"
            else -> "day $dom of month $mon"
        }
        return "Runs $timeStr, $dayStr."
    }

    // #322 SQL Security & Perf Audit
    fun auditSql(query: String): List<String> {
        val q = query.trim()
        val lower = q.lowercase(Locale.US)
        val notes = mutableListOf<String>()
        if (lower.contains("select *")) notes += "Avoid SELECT * in production; list explicit columns."
        if ((lower.startsWith("delete ") || lower.startsWith("update ")) && !lower.contains("where ")) {
            notes += "DANGER: DELETE/UPDATE missing WHERE clause!"
        }
        if (Regex("(['\"])\\s*\\+\\s*\\w+|\\\$\\{").containsMatchIn(q)) {
            notes += "SQL injection risk: use parameterized queries instead of concatenation."
        }
        if (lower.contains(" like '%")) notes += "Leading wildcard LIKE '%...' prevents B-tree index usage."
        if (notes.isEmpty()) notes += "No common SQL safety or perf smells found."
        return notes
    }

    // #325 cURL-to-OkHttp Kotlin Converter
    fun curlToOkHttpKotlin(curl: String): String {
        val url = Regex("https?://[^\\s'\"]+").find(curl)?.value ?: "https://api.example.com"
        val method = Regex("-X\\s+([A-Z]+)").find(curl)?.groupValues?.getOrNull(1)
            ?: if (curl.contains("-d ") || curl.contains("--data")) "POST" else "GET"
        val headers = Regex("-H\\s+['\"]([^:'\"]+):\\s*([^'\"]+)['\"]").findAll(curl).toList()
        return buildString {
            appendLine("val request = Request.Builder()")
            appendLine("    .url(\"$url\")")
            headers.forEach { m ->
                appendLine("    .addHeader(\"${m.groupValues[1].trim()}\", \"${m.groupValues[2].trim()}\")")
            }
            if (method == "POST" || method == "PUT") {
                appendLine("    .$method(body.toRequestBody(\"application/json\".toMediaType()))")
            } else {
                appendLine("    .method(\"$method\", null)")
            }
            append("    .build()")
        }
    }

    // #328 UUID, SHA-256 & HMAC-SHA256 Forge
    fun generateUuid(): String = UUID.randomUUID().toString()
    fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(StandardCharsets.UTF_8)).toHex()
    fun hmacSha256Hex(message: String, secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(message.toByteArray(StandardCharsets.UTF_8)).toHex()
    }

    // #329 WCAG Color Contrast Ratio Checker
    fun wcagContrastRatio(hex1: String, hex2: String): Result<Double> = runCatching {
        val l1 = relativeLuminance(hex1)
        val l2 = relativeLuminance(hex2)
        (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    private fun relativeLuminance(hex: String): Double {
        val clean = hex.trim().removePrefix("#")
        require(clean.length == 6) { "Use 6-digit hex like #FFFFFF" }
        fun ch(offset: Int): Double {
            val s = clean.substring(offset, offset + 2).toInt(16) / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * ch(0) + 0.7152 * ch(2) + 0.0722 * ch(4)
    }

    // #335 Binary / Hex / Decimal Converter
    fun formatNumberBases(value: Long): String =
        "DEC: $value | HEX: 0x${value.toString(16).uppercase(Locale.US)} | BIN: ${value.toString(2)}"

    // #336 Epoch Timestamp Converter
    fun formatEpochMs(epochInput: Long): String {
        val ms = if (epochInput in 1L..9_999_999_999L) epochInput * 1000L else epochInput
        val utcFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val localFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
        val d = Date(ms)
        return "${utcFmt.format(d)}\nLocal: ${localFmt.format(d)}"
    }

    // #337 CSV to Markdown Table
    fun csvToMarkdownTable(csv: String): String {
        val rows = csv.lines().map { it.split(",").map { c -> c.trim() } }.filter { it.isNotEmpty() }
        if (rows.isEmpty()) return ""
        val header = rows.first()
        val sep = header.map { "---" }
        return buildString {
            appendLine("| ${header.joinToString(" | ")} |")
            appendLine("| ${sep.joinToString(" | ")} |")
            rows.drop(1).forEach { r -> appendLine("| ${r.joinToString(" | ")} |") }
        }.trim()
    }

    // #526 Password Entropy Meter
    fun auditPasswordEntropy(password: String): PasswordAudit {
        if (password.isEmpty()) return PasswordAudit(0.0, "Empty", listOf("Enter a password to evaluate locally."))
        var pool = 0
        if (password.any { it.isLowerCase() }) pool += 26
        if (password.any { it.isUpperCase() }) pool += 26
        if (password.any { it.isDigit() }) pool += 10
        if (password.any { !it.isLetterOrDigit() }) pool += 32
        val entropy = password.length * log2(pool.coerceAtLeast(1).toDouble())
        val strength = when {
            entropy >= 80 -> "Very Strong"
            entropy >= 60 -> "Strong"
            entropy >= 40 -> "Moderate"
            else -> "Weak"
        }
        val tips = buildList {
            if (password.length < 12) add("Use 12+ characters (or a 4–6 word passphrase).")
            if (!password.any { it.isUpperCase() } || !password.any { it.isDigit() }) add("Mix case, digits, or symbols.")
            if (Regex("(?i)(password|1234|qwerty|admin)").containsMatchIn(password)) add("Avoid common dictionary words/patterns.")
        }
        return PasswordAudit(entropy, strength, tips)
    }

    // #527 Diceware Passphrase Generator
    private val wordList = listOf(
        "anchor", "aurora", "beacon", "cactus", "canyon", "cipher", "cobalt", "comet", "copper", "crimson",
        "delta", "drift", "ember", "falcon", "fjord", "forest", "glacier", "granite", "harbor", "horizon",
        "indigo", "island", "jasper", "jungle", "kestrel", "lantern", "linden", "marble", "meadow", "meteor",
        "nebula", "nickel", "nordic", "oakwood", "obsidian", "orbit", "osprey", "paddle", "pebble", "phoenix",
        "quartz", "quiver", "raptor", "ribbon", "ridge", "river", "saffron", "saturn", "shadow", "signal",
        "silver", "solstice", "spark", "spruce", "summit", "tempo", "thistle", "timber", "topaz", "tundra",
        "vector", "velvet", "vertex", "voyage", "willow", "winter", "zephyr", "zenith"
    )

    fun generatePassphrase(words: Int = 5, separator: String = "-"): String {
        val rng = SecureRandom()
        return (1..words.coerceIn(3, 10)).joinToString(separator) { wordList[rng.nextInt(wordList.size)] }
    }

    // #528 Real RFC 6238 TOTP 2FA Code Generator (Base32 + HMAC-SHA1)
    fun generateTotpCode(base32Secret: String, timeSec: Long = System.currentTimeMillis() / 1000L, digits: Int = 6): Result<String> = runCatching {
        val key = decodeBase32(base32Secret)
        require(key.isNotEmpty()) { "Enter a valid Base32 TOTP secret." }
        val counter = timeSec / 30L
        val buf = ByteArray(8)
        var c = counter
        for (i in 7 downTo 0) {
            buf[i] = (c and 0xFF).toByte()
            c = c ushr 8
        }
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        val hash = mac.doFinal(buf)
        val offset = hash[hash.lastIndex].toInt() and 0x0F
        val binCode = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        val mod = 10.0.pow(digits).toInt()
        (binCode % mod).toString().padStart(digits, '0')
    }

    private fun decodeBase32(raw: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val clean = raw.uppercase(Locale.US).replace(" ", "").replace("-", "").trimEnd('=')
        if (clean.isEmpty()) return ByteArray(0)
        val out = ByteArray((clean.length * 5) / 8)
        var buffer = 0; var bitsLeft = 0; var pos = 0
        for (ch in clean) {
            val v = alphabet.indexOf(ch)
            require(v >= 0) { "Invalid Base32 char: $ch" }
            buffer = (buffer shl 5) or v
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                if (pos < out.size) out[pos++] = ((buffer ushr bitsLeft) and 0xFF).toByte()
            }
        }
        return if (pos == out.size) out else out.copyOf(pos)
    }

    // #535 Email SPF/DKIM/DMARC Checker
    fun parseEmailAuthHeaders(headers: String): EmailAuthReport {
        fun pick(key: String): String =
            Regex("(?i)$key=([a-z]+)").find(headers)?.groupValues?.getOrNull(1)?.uppercase(Locale.US) ?: "NONE"
        val spf = pick("spf")
        val dkim = pick("dkim")
        val dmarc = pick("dmarc")
        val verdict = when {
            spf == "PASS" && dkim == "PASS" -> "Authenticated sender"
            spf == "FAIL" || dkim == "FAIL" || dmarc == "FAIL" -> "SPOOFING WARNING — auth check failed"
            else -> "Incomplete auth headers — verify sender independently"
        }
        return EmailAuthReport(spf, dkim, dmarc, verdict)
    }

    // #536 Homograph / IDN Lookalike Detector
    fun detectHomographChars(input: String): List<String> {
        val suspicious = mutableListOf<String>()
        val hasAscii = input.any { it.code in 0x41..0x7A }
        for (ch in input) {
            when {
                ch.code in 0x0400..0x04FF && hasAscii -> suspicious += "Cyrillic '${ch}' (U+${ch.code.toString(16).uppercase(Locale.US)}) mixed with Latin"
                ch.code in 0x0370..0x03FF && hasAscii -> suspicious += "Greek '${ch}' (U+${ch.code.toString(16).uppercase(Locale.US)}) mixed with Latin"
            }
        }
        if (input.contains("xn--", ignoreCase = true)) suspicious += "Contains Punycode prefix (xn--)"
        return suspicious.distinct()
    }

    // #538 Crypto Wallet Format Guard
    fun validateCryptoAddressFormat(addr: String): String {
        val a = addr.trim()
        return when {
            a.matches(Regex("^0x[a-fA-F0-9]{40}$")) -> "Valid EVM/ETH address format (42 chars). Verify first/last 6 chars."
            a.matches(Regex("^(bc1)[a-zA-HJ-NP-Z0-9]{25,62}$")) -> "Valid BTC Bech32 format."
            a.matches(Regex("^[13][a-km-zA-HJ-NP-Z1-9]{25,34}$")) -> "Valid BTC Legacy/P2SH format."
            a.matches(Regex("^[1-9A-HJ-NP-Za-z]{32,44}$")) -> "Likely Solana/Base58 format — confirm chain before sending."
            else -> "Unrecognized address format — DO NOT send funds without double-checking."
        }
    }

    // #545 Tracker URL Param Scrubber
    fun scrubTrackingParams(url: String): String {
        val blockedPrefixes = listOf("utm_", "fbclid", "gclid", "igshid", "mc_cid", "mc_eid", "ref_src", "si")
        return runCatching {
            val uri = URI(url.trim())
            val q = uri.rawQuery ?: return url.trim()
            val kept = q.split("&").filter { pair ->
                val k = pair.substringBefore("=").lowercase(Locale.US)
                blockedPrefixes.none { k == it || k.startsWith(it) }
            }
            val rebuiltQuery = if (kept.isEmpty()) null else kept.joinToString("&")
            URI(uri.scheme, uri.authority, uri.path, rebuiltQuery, uri.fragment).toString()
        }.getOrElse { url.trim() }
    }

    // #548 Privacy Policy Risk Grader
    fun gradePrivacyPolicy(text: String): Pair<String, List<String>> {
        val lower = text.lowercase(Locale.US)
        val flags = mutableListOf<String>()
        if (lower.contains("sell your personal") || lower.contains("data broker")) flags += "Possible data selling / broker sharing"
        if (lower.contains("train") && lower.contains("model")) flags += "May use data to train AI models"
        if (lower.contains("binding arbitration") || lower.contains("class action waiver")) flags += "Contains forced arbitration / waiver"
        if (lower.contains("indefinitely") || lower.contains("retain forever")) flags += "Unclear/indefinite data retention"
        if (lower.contains("biometric")) flags += "Collects biometric identifiers"
        val grade = when (flags.size) {
            0 -> "A (Clean cues)"
            1 -> "B (Minor caution)"
            2 -> "C (Review carefully)"
            else -> "D (High privacy risk)"
        }
        return grade to flags
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private val b64UrlAlphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private fun base64UrlDecode(encoded: String): ByteArray {
        val clean = encoded.trimEnd('=')
        val out = ByteArray((clean.length * 3) / 4)
        var pos = 0; var buf = 0; var bits = 0
        for (ch in clean) {
            val v = b64UrlAlphabet.indexOf(ch)
            require(v >= 0) { "Invalid Base64URL char" }
            buf = (buf shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                if (pos < out.size) out[pos++] = ((buf ushr bits) and 0xFF).toByte()
            }
        }
        return if (pos == out.size) out else out.copyOf(pos)
    }
}
