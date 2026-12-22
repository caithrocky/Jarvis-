package com.example.omnicore

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt

data class TimeSlot(val startMinutes: Int, val endMinutes: Int) {
    fun format(): String = "${fmt(startMinutes)} – ${fmt(endMinutes)}"
    private fun fmt(m: Int) = String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
}

data class ContractRiskFinding(val clauseType: String, val severity: String, val excerpt: String)

data class PkceBundle(
    val codeVerifier: String,
    val codeChallenge: String,
    val state: String,
    val authUrl: String
)

data class PhishingScanResult(
    val riskScore: Int,
    val verdict: String,
    val reasons: List<String>
)

data class HomeAssistantResult(
    val success: Boolean,
    val statusCode: Int,
    val message: String
)

/**
 * Pure Kotlin & Android-safe engines backing Omni-Core Productivity (#75–#84),
 * Smart Home/Hardware (#85–#93), Health/Wellbeing (#94–#99), and Security/Privacy (#100–#108).
 */
object OmniProdHardwareHealthSecurityEngines {

    // #75–#76: Calendar Free-Slot Finder
    fun findFreeSlots(busy: List<TimeSlot>, dayStartMin: Int = 9 * 60, dayEndMin: Int = 18 * 60, minDurationMin: Int = 30): List<TimeSlot> {
        val merged = mutableListOf<TimeSlot>()
        for (slot in busy.sortedBy { it.startMinutes }) {
            val s = slot.startMinutes.coerceIn(dayStartMin, dayEndMin)
            val e = slot.endMinutes.coerceIn(dayStartMin, dayEndMin)
            if (e <= s) continue
            val last = merged.lastOrNull()
            if (last != null && s <= last.endMinutes) {
                merged[merged.lastIndex] = TimeSlot(last.startMinutes, maxOf(last.endMinutes, e))
            } else {
                merged += TimeSlot(s, e)
            }
        }
        val free = mutableListOf<TimeSlot>()
        var cursor = dayStartMin
        for (b in merged) {
            if (b.startMinutes - cursor >= minDurationMin) free += TimeSlot(cursor, b.startMinutes)
            cursor = maxOf(cursor, b.endMinutes)
        }
        if (dayEndMin - cursor >= minDurationMin) free += TimeSlot(cursor, dayEndMin)
        return free
    }

    // #79: Climate & Trip Packing List Generator
    fun generatePackingList(days: Int, climate: String, workTrip: Boolean): List<OmniTaskEntry> {
        val d = days.coerceIn(1, 30)
        val items = mutableListOf(
            "Underwear (x${minOf(d + 1, 10)})" to "Essentials",
            "Socks (x${minOf(d + 1, 10)})" to "Essentials",
            "Shirts/Tops (x${minOf(d, 8)})" to "Clothing",
            "Phone charger & power bank" to "Tech",
            "Passport / ID & cards" to "Documents",
            "Toothbrush & toiletries" to "Health"
        )
        when (climate.lowercase(Locale.US)) {
            "cold", "winter" -> {
                items += "Insulated jacket & scarf" to "Cold Weather"
                items += "Thermal base layer" to "Cold Weather"
            }
            "rain", "wet" -> items += "Compact umbrella & rain shell" to "Weather"
            else -> {
                items += "Sunglasses & sunscreen" to "Warm Weather"
                items += "Light breathable layer" to "Warm Weather"
            }
        }
        if (workTrip) {
            items += "Laptop, charger & adapters" to "Work"
            items += "Smart outfit / blazer" to "Work"
        }
        return items.map { (title, cat) -> OmniTaskEntry(title = title, listType = "PACKING", category = cat) }
    }

    // #80: Grocery Aisle Categorizer
    fun categorizeGroceryItem(item: String): String {
        val l = item.lowercase(Locale.US)
        return when {
            Regex("\\b(apple|banana|tomato|onion|lettuce|spinach|carrot|avocado|berry|lemon|fruit|veg)\\b").containsMatchIn(l) -> "Produce"
            Regex("\\b(milk|cheese|yogurt|butter|cream|egg)\\b").containsMatchIn(l) -> "Dairy & Eggs"
            Regex("\\b(chicken|beef|fish|salmon|pork|turkey|meat)\\b").containsMatchIn(l) -> "Meat & Seafood"
            Regex("\\b(bread|bagel|bun|muffin|tortilla)\\b").containsMatchIn(l) -> "Bakery"
            Regex("\\b(rice|pasta|oil|sauce|beans|oat|flour|sugar|coffee|tea|spice)\\b").containsMatchIn(l) -> "Pantry"
            Regex("\\b(frozen|ice cream|peas)\\b").containsMatchIn(l) -> "Frozen"
            Regex("\\b(soap|detergent|tissue|shampoo|toothpaste)\\b").containsMatchIn(l) -> "Household"
            else -> "General Aisle"
        }
    }

    // #81: Multi-Timer Kitchen Coordinator (returns start offsets from t=0)
    fun planKitchenTimers(dishes: List<Pair<String, Int>>): List<String> {
        val maxMin = dishes.maxOfOrNull { it.second } ?: return emptyList()
        return dishes.sortedByDescending { it.second }.map { (name, mins) ->
            val startAt = maxMin - mins
            "Start $name at +${startAt}m (cook ${mins}m -> done at +${maxMin}m)"
        }
    }

    // #82: Contract Risk Clause Highlighter
    fun highlightContractRisks(contractText: String): List<ContractRiskFinding> {
        val checks = listOf(
            Triple("Auto-Renewal", "HIGH", Regex("(?i)auto(?:matic(?:ally)?)?\\s+renew[^.\\n]{0,90}")),
            Triple("Unlimited Liability / Indemnity", "HIGH", Regex("(?i)(?:indemnif\\w+|unlimited\\s+liability|hold\\s+harmless)[^.\\n]{0,90}")),
            Triple("IP Assignment", "MEDIUM", Regex("(?i)(?:assign(?:s|ment)?\\s+all\\s+intellectual|work\\s+made\\s+for\\s+hire)[^.\\n]{0,90}")),
            Triple("Non-Compete / Exclusivity", "HIGH", Regex("(?i)(?:non-?compete|exclusiv\\w+)[^.\\n]{0,90}")),
            Triple("Termination Penalty", "MEDIUM", Regex("(?i)(?:early\\s+termination\\s+fee|liquidated\\s+damages)[^.\\n]{0,90}")),
            Triple("Unilateral Amendment", "MEDIUM", Regex("(?i)(?:modify\\s+these\\s+terms\\s+at\\s+any\\s+time)[^.\\n]{0,90}"))
        )
        return checks.mapNotNull { (type, sev, rx) ->
            rx.find(contractText)?.value?.trim()?.let { ContractRiskFinding(type, sev, it) }
        }
    }

    // #83: Teleprompter Script Splitter
    fun splitTeleprompterScript(script: String, wordsPerCue: Int = 18): List<String> {
        val words = script.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val step = wordsPerCue.coerceIn(6, 50)
        return words.chunked(step).mapIndexed { i, chunk ->
            val secs = ((i * step) / 2.4).roundToInt()
            "[+${secs}s] ${chunk.joinToString(" ")}"
        }
    }

    // #85: Real Home Assistant REST Service Call
    suspend fun callHomeAssistantService(
        httpClient: OkHttpClient,
        baseUrl: String,
        bearerToken: String,
        domain: String,
        service: String,
        entityId: String
    ): HomeAssistantResult = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (!cleanBase.startsWith("http://") && !cleanBase.startsWith("https://")) {
            return@withContext HomeAssistantResult(false, 0, "Configure a valid Home Assistant http/https URL first.")
        }
        if (bearerToken.isBlank()) {
            return@withContext HomeAssistantResult(false, 0, "Enter a Home Assistant Long-Lived Access Token.")
        }
        val endpoint = "$cleanBase/api/services/${domain.trim()}/${service.trim()}"
        val payload = "{\"entity_id\":\"${entityId.trim()}\"}"
        runCatching {
            val req = Request.Builder()
                .url(endpoint)
                .addHeader("Authorization", "Bearer ${bearerToken.trim()}")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    HomeAssistantResult(true, resp.code, "Home Assistant executed $domain.$service on $entityId.")
                } else {
                    HomeAssistantResult(false, resp.code, "Home Assistant returned HTTP ${resp.code}.")
                }
            }
        }.getOrElse { err ->
            HomeAssistantResult(false, 0, "Connection failed: ${err.message ?: "unreachable"}")
        }
    }

    // #87: Energy load tip
    fun evaluateEnergyLoad(currentWatts: Int): String = when {
        currentWatts >= 4500 -> "Peak load (${currentWatts}W): stagger dryer/EV/oven to avoid breaker & tariff spikes."
        currentWatts >= 2000 -> "Moderate load (${currentWatts}W): good window for solar offset; defer non-urgent heavy loads."
        else -> "Low load (${currentWatts}W): ideal efficiency window."
    }

    // #89: OBD-II Fault Code Decoder Database
    private val obdCodes = mapOf(
        "P0101" to "Mass Air Flow (MAF) Sensor Circuit Range/Performance — check air filter, intake leaks, MAF sensor.",
        "P0113" to "Intake Air Temp Sensor High Input — inspect IAT wiring or connector.",
        "P0128" to "Coolant Thermostat Below Regulating Temp — thermostat may be stuck open.",
        "P0171" to "System Too Lean (Bank 1) — vacuum leak, weak fuel pressure, or dirty MAF.",
        "P0172" to "System Too Rich (Bank 1) — leaking injector, high fuel pressure, or faulty O2 sensor.",
        "P0300" to "Random/Multiple Cylinder Misfire — check spark plugs, ignition coils, fuel, compression.",
        "P0301" to "Cylinder 1 Misfire Detected — inspect plug/coil/injector #1.",
        "P0302" to "Cylinder 2 Misfire Detected — inspect plug/coil/injector #2.",
        "P0303" to "Cylinder 3 Misfire Detected — inspect plug/coil/injector #3.",
        "P0304" to "Cylinder 4 Misfire Detected — inspect plug/coil/injector #4.",
        "P0401" to "EGR Flow Insufficient — clogged EGR passages or valve.",
        "P0420" to "Catalyst System Efficiency Below Threshold (Bank 1) — check cat converter & downstream O2.",
        "P0442" to "EVAP Small Leak Detected — often loose gas cap or cracked purge hose.",
        "P0455" to "EVAP Large Leak Detected — check fuel cap seal and EVAP lines.",
        "P0505" to "Idle Air Control System Malfunction — clean throttle body / IAC valve.",
        "P0562" to "System Voltage Low — test battery and alternator charging output.",
        "P0700" to "Transmission Control System Malfunction — scan TCM for sub-codes.",
        "U0100" to "Lost Communication With ECM/PCM — inspect CAN bus wiring, fuses, and grounds."
    )

    fun decodeObdCode(code: String): String {
        val norm = code.trim().uppercase(Locale.US)
        obdCodes[norm]?.let { return "$norm: $it" }
        return when (norm.firstOrNull()) {
            'P' -> "$norm: Powertrain DTC (generic/OEM specific). Verify with live freeze-frame data."
            'C' -> "$norm: Chassis/ABS/Stability DTC."
            'B' -> "$norm: Body/Airbag/Climate DTC."
            'U' -> "$norm: Network/CAN Bus Communication DTC."
            else -> "Invalid OBD-II format. Use codes like P0301, P0420, or U0100."
        }
    }

    // #91: NFC Payload Builder
    fun buildNfcPayload(type: String, value: String): String = when (type.uppercase(Locale.US)) {
        "URI", "URL" -> "NDEF:TNF_WELL_KNOWN/U -> ${value.trim()}"
        "WIFI" -> "WIFI:T:WPA;S:${value.trim()};P:<set-password>;;"
        else -> "NDEF:TNF_WELL_KNOWN/T -> en:${value.trim()}"
    }

    // #94–#99: Health & Wellbeing calculators
    fun estimateOneRepMaxKg(weightKg: Double, reps: Int): Double {
        if (weightKg <= 0 || reps <= 0) return 0.0
        return if (reps == 1) weightKg else weightKg * (1.0 + reps / 30.0) // Epley formula
    }

    fun recommendedRestSeconds(reps: Int): Int = when {
        reps <= 5 -> 180
        reps <= 8 -> 120
        reps <= 12 -> 75
        else -> 45
    }

    fun calculateHydrationGoalMl(weightKg: Double, activeMinutes: Int): Int {
        val base = (weightKg.coerceIn(30.0, 220.0) * 33.0)
        val activityBonus = (activeMinutes.coerceAtLeast(0) / 30.0) * 350.0
        return (base + activityBonus).roundToInt()
    }

    fun calculateSleepCycleWakeTimes(bedHour: Int, bedMinute: Int, fallAsleepMin: Int = 15): List<String> {
        val start = bedHour * 60 + bedMinute + fallAsleepMin
        return listOf(4, 5, 6).map { cycles ->
            val total = (start + cycles * 90) % 1440
            String.format(Locale.US, "%02d:%02d (%d cycles / %.1fh)", total / 60, total % 60, cycles, cycles * 1.5)
        }
    }

    // #100: Real OAuth 2.0 PKCE S256 Generator
    fun generateOAuthPkce(authEndpoint: String, clientId: String, redirectUri: String, scope: String): PkceBundle {
        val random = SecureRandom()
        val verifierBytes = ByteArray(32).also { random.nextBytes(it) }
        val stateBytes = ByteArray(16).also { random.nextBytes(it) }
        val verifier = base64UrlNoPad(verifierBytes)
        val challenge = base64UrlNoPad(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(StandardCharsets.US_ASCII)))
        val state = base64UrlNoPad(stateBytes)
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        val sep = if (authEndpoint.contains("?")) "&" else "?"
        val url = "${authEndpoint.trim()}${sep}response_type=code&client_id=${enc(clientId.trim())}&redirect_uri=${enc(redirectUri.trim())}&scope=${enc(scope.trim())}&state=$state&code_challenge=$challenge&code_challenge_method=S256"
        return PkceBundle(verifier, challenge, state, url)
    }

    // #101: Real AES-256-GCM Encrypted .zyrax Vault Backup / Restore (PBKDF2WithHmacSHA256)
    fun encryptVaultArchive(plaintext: String, passphrase: String): String {
        require(passphrase.length >= 6) { "Use a passphrase of at least 6 characters." }
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val key = deriveAes256Key(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        return "ZYRAX1:${base64UrlNoPad(salt)}:${base64UrlNoPad(iv)}:${base64UrlNoPad(ct)}"
    }

    fun decryptVaultArchive(archive: String, passphrase: String): Result<String> = runCatching {
        val parts = archive.trim().split(":")
        require(parts.size == 4 && parts[0] == "ZYRAX1") { "Invalid .zyrax archive header." }
        val salt = base64UrlDecode(parts[1])
        val iv = base64UrlDecode(parts[2])
        val ct = base64UrlDecode(parts[3])
        val key = deriveAes256Key(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }

    private fun deriveAes256Key(passphrase: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, 65_536, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private val b64UrlAlphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private fun base64UrlNoPad(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val out = StringBuilder(((bytes.size * 4) + 2) / 3)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val has1 = i + 1 < bytes.size
            val has2 = i + 2 < bytes.size
            val b1 = if (has1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) bytes[i + 2].toInt() and 0xFF else 0
            out.append(b64UrlAlphabet[(b0 ushr 2) and 0x3F])
            out.append(b64UrlAlphabet[((b0 shl 4) or (b1 ushr 4)) and 0x3F])
            if (has1) out.append(b64UrlAlphabet[((b1 shl 2) or (b2 ushr 6)) and 0x3F])
            if (has2) out.append(b64UrlAlphabet[b2 and 0x3F])
            i += 3
        }
        return out.toString()
    }

    private fun base64UrlDecode(encoded: String): ByteArray {
        val clean = encoded.trimEnd('=')
        if (clean.isEmpty()) return ByteArray(0)
        val out = ByteArray((clean.length * 3) / 4)
        var outPos = 0
        var buf = 0
        var bits = 0
        for (ch in clean) {
            val v = b64UrlAlphabet.indexOf(ch)
            require(v >= 0) { "Invalid Base64URL character: $ch" }
            buf = (buf shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                if (outPos < out.size) {
                    out[outPos++] = ((buf ushr bits) and 0xFF).toByte()
                }
            }
        }
        return if (outPos == out.size) out else out.copyOf(outPos)
    }

    // #102 & #69: Phishing URL / SMS Heuristic Scanner
    fun scanForPhishing(input: String): PhishingScanResult {
        val reasons = mutableListOf<String>()
        var score = 0
        val lower = input.lowercase(Locale.US)

        val urlMatch = Regex("https?://[^\\s]+").find(input)?.value
        val candidateUrl = urlMatch ?: if (input.contains('.') && !input.contains(' ')) "https://$input" else null

        if (candidateUrl != null) {
            val host = runCatching { URI(candidateUrl).host.orEmpty().lowercase(Locale.US) }.getOrDefault("")
            if (candidateUrl.startsWith("http://")) { score += 20; reasons += "Unencrypted HTTP link" }
            if (host.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))) { score += 35; reasons += "Raw IP address host" }
            if (host.contains("xn--")) { score += 35; reasons += "Punycode lookalike domain (xn--)" }
            if (host.count { it == '-' } >= 3) { score += 18; reasons += "Excessive hyphens in domain" }
            if (listOf(".xyz", ".top", ".click", ".zip", ".ru", ".tk", ".ml", ".gq").any { host.endsWith(it) }) {
                score += 22; reasons += "High-risk TLD detected"
            }
            if (candidateUrl.contains("@")) { score += 35; reasons += "Credential-masking '@' in URL" }
            val lookalikes = listOf("paypa1", "g00gle", "arnazon", "micr0soft", "app1e", "binance-verify", "secure-login")
            if (lookalikes.any { host.contains(it) }) { score += 40; reasons += "Brand typosquat pattern in host" }
        }

        val lureWords = listOf("suspend", "verify immediately", "seed phrase", "private key", "gift card", "otp", "urgent", "locked account", "winner")
        val hits = lureWords.filter { lower.contains(it) }
        if (hits.isNotEmpty()) {
            score += (hits.size * 14).coerceAtMost(42)
            reasons += "Urgency/lure cues: ${hits.joinToString(", ")}"
        }

        val clamped = score.coerceIn(0, 100)
        val verdict = when {
            clamped >= 60 -> "DANGEROUS — Do not open"
            clamped >= 30 -> "SUSPICIOUS — Verify sender"
            else -> "LOW RISK — Still double-check domain"
        }
        return PhishingScanResult(clamped, verdict, reasons)
    }
}
