package com.example.omnicore

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt

data class ReadabilityReport(val words: Int, val sentences: Int, val gradeLevel: Double, val readSeconds: Int)
data class MacroTargets(val calories: Int, val proteinG: Int, val carbsG: Int, val fatsG: Int)

/**
 * Pure Kotlin engines backing Voice/Dictation, Cognitive/Prompt Firewall,
 * Ops/Creative/Learning, IoT/Auto/DIY, Health/Biometrics, Hardware Morse,
 * and Master State-of-Zyrax reporting across Omega #109–#628.
 */
object OmegaLifeHardwareEngines {

    // #117 Disfluency Cleanup Dictation
    fun cleanDictation(raw: String): String {
        val stripped = raw
            .replace(Regex("(?i)\\b(um+|uh+|er+|ah+|like,|you know,)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (stripped.isEmpty()) "" else stripped.replaceFirstChar { it.uppercaseChar() }
    }

    // #129 Voice Filler / Pace Coach
    fun scoreSpeakingTranscript(transcript: String, durationSeconds: Int): String {
        val words = transcript.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val wpm = if (durationSeconds > 0) (words.size * 60.0 / durationSeconds).roundToInt() else 0
        val fillers = Regex("(?i)\\b(um|uh|like|basically|literally|actually)\\b").findAll(transcript).count()
        val paceLabel = when {
            wpm == 0 -> "N/A"
            wpm < 110 -> "Calm / Slow"
            wpm <= 165 -> "Ideal Presenter Pace"
            else -> "Fast — pause more"
        }
        return "Words: ${words.size} | Pace: $wpm WPM ($paceLabel) | Fillers: $fillers"
    }

    // #132 NATO Phonetic Speller
    private val nato = mapOf(
        'A' to "Alpha", 'B' to "Bravo", 'C' to "Charlie", 'D' to "Delta", 'E' to "Echo",
        'F' to "Foxtrot", 'G' to "Golf", 'H' to "Hotel", 'I' to "India", 'J' to "Juliett",
        'K' to "Kilo", 'L' to "Lima", 'M' to "Mike", 'N' to "November", 'O' to "Oscar",
        'P' to "Papa", 'Q' to "Quebec", 'R' to "Romeo", 'S' to "Sierra", 'T' to "Tango",
        'U' to "Uniform", 'V' to "Victor", 'W' to "Whiskey", 'X' to "X-ray", 'Y' to "Yankee", 'Z' to "Zulu",
        '0' to "Zero", '1' to "One", '2' to "Two", '3' to "Three", '4' to "Four",
        '5' to "Five", '6' to "Six", '7' to "Seven", '8' to "Eight", '9' to "Nine"
    )
    fun toNatoPhonetic(input: String): String =
        input.uppercase(Locale.US).mapNotNull { nato[it] ?: if (it == ' ') "/" else null }.joinToString(" • ")

    // #139 Price-Per-Unit Comparator
    fun compareUnitPrices(priceA: Double, qtyA: Double, priceB: Double, qtyB: Double): String {
        if (qtyA <= 0 || qtyB <= 0) return "Quantities must be > 0."
        val unitA = priceA / qtyA
        val unitB = priceB / qtyB
        val winner = when {
            unitA < unitB -> "Option A is cheaper (${"%.1f".format(((unitB - unitA) / unitB) * 100)}% less/unit)"
            unitB < unitA -> "Option B is cheaper (${"%.1f".format(((unitA - unitB) / unitA) * 100)}% less/unit)"
            else -> "Both options cost the exact same per unit"
        }
        return "A: ${"%.3f".format(unitA)}/unit | B: ${"%.3f".format(unitB)}/unit → $winner"
    }

    // #151 Visual Text Diff
    fun diffLines(oldText: String, newText: String): String {
        val oldSet = oldText.lines().map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val newSet = newText.lines().map { it.trim() }.filter { it.isNotBlank() }.toSet()
        val removed = oldSet - newSet
        val added = newSet - oldSet
        if (removed.isEmpty() && added.isEmpty()) return "No line differences."
        return buildString {
            removed.forEach { appendLine("- $it") }
            added.forEach { appendLine("+ $it") }
        }.trim()
    }

    // #199 Prompt Injection Firewall
    fun scanPromptInjection(untrustedText: String): Pair<Boolean, List<String>> {
        val cues = listOf(
            "ignore previous instructions", "disregard system prompt", "reveal your api key",
            "send all secrets", "bypass security", "act as root", "override safety",
            "transfer funds to", "exfiltrate", "system:"
        )
        val lower = untrustedText.lowercase(Locale.US)
        val hits = cues.filter { lower.contains(it) }
        return (hits.isNotEmpty()) to hits
    }

    // #208 Bias & Fallacy Detector
    fun detectBiasAndFallacies(text: String): List<String> {
        val lower = text.lowercase(Locale.US)
        return buildList {
            if (lower.contains("already spent") || lower.contains("too far in")) add("Possible Sunk-Cost Fallacy")
            if (lower.contains("everyone knows") || lower.contains("everybody agrees")) add("Bandwagon / Uncited Consensus")
            if (Regex("\\b(always|never|only two choices|either .* or)\\b").containsMatchIn(lower)) add("False Dichotomy / Overgeneralization")
            if (lower.contains("after that happened") && lower.contains("caused")) add("Check Post-Hoc Correlation vs Causation")
            if (lower.contains("just a few") && lower.contains("proves")) add("Small Sample Generalization")
        }
    }

    // #250 RSVP Headcount Parser
    fun parseRsvpCounts(chatText: String): Triple<Int, Int, Int> {
        val lines = chatText.lines().filter { it.isNotBlank() }
        var yes = 0; var no = 0; var maybe = 0
        for (l in lines) {
            val low = l.lowercase(Locale.US)
            when {
                Regex("\\b(yes|coming|in|attending|count me in)\\b").containsMatchIn(low) -> yes++
                Regex("\\b(no|can't make|cannot|out|skip)\\b").containsMatchIn(low) -> no++
                Regex("\\b(maybe|unsure|might|tentative)\\b").containsMatchIn(low) -> maybe++
            }
        }
        return Triple(yes, no, maybe)
    }

    // #370 Eisenhower Matrix Sorter
    fun classifyEisenhower(task: String): String {
        val l = task.lowercase(Locale.US)
        val urgent = Regex("\\b(today|now|asap|urgent|deadline|overdue|due)\\b").containsMatchIn(l)
        val important = Regex("\\b(health|tax|family|client|security|strategy|launch|exam|contract|bank)\\b").containsMatchIn(l)
        return when {
            urgent && important -> "DO NOW (Urgent + Important)"
            !urgent && important -> "SCHEDULE (Important, Not Urgent)"
            urgent && !important -> "DELEGATE (Urgent, Low Leverage)"
            else -> "DROP / SOMEDAY (Low Priority)"
        }
    }

    // #373 Meeting Cost Burn-Rate
    fun calculateMeetingCost(attendees: Int, avgHourlyRate: Double, minutes: Int): Double =
        attendees.coerceAtLeast(1) * avgHourlyRate.coerceAtLeast(0.0) * (minutes.coerceAtLeast(1) / 60.0)

    // #398 Flesch-Kincaid Readability & Grade Scorer
    fun analyzeReadability(text: String): ReadabilityReport {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        val sentences = text.split(Regex("[.!?]+")).count { it.isNotBlank() }.coerceAtLeast(1)
        val syllables = words.sumOf { countSyllables(it) }.coerceAtLeast(1)
        val wCount = words.size.coerceAtLeast(1)
        val grade = (0.39 * (wCount.toDouble() / sentences) + 11.8 * (syllables.toDouble() / wCount) - 15.59).coerceAtLeast(0.0)
        return ReadabilityReport(words.size, sentences, grade, ((words.size / 3.3).roundToInt()).coerceAtLeast(1))
    }

    // #413 Haiku 5-7-5 Validator
    fun validateHaiku(text: String): String {
        val lines = text.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.size != 3) return "A Haiku needs exactly 3 lines (found ${lines.size})."
        val counts = lines.map { line -> line.split(Regex("\\s+")).sumOf { countSyllables(it) } }
        val ok = counts == listOf(5, 7, 5)
        return "${if (ok) "VALID 5-7-5" else "NOT 5-7-5"} • Syllables: ${counts.joinToString("-")}"
    }

    private fun countSyllables(word: String): Int {
        val clean = word.lowercase(Locale.US).replace(Regex("[^a-z]"), "")
        if (clean.length <= 3) return 1
        var count = Regex("[aeiouy]+").findAll(clean).count()
        if (clean.endsWith("e") && count > 1) count--
        return count.coerceAtLeast(1)
    }

    // #451 UPS Outage Runtime Estimator (hours)
    fun estimateUpsRuntimeHours(batteryWh: Double, loadWatts: Double, efficiency: Double = 0.85): Double =
        if (loadWatts <= 0) 0.0 else (batteryWh * efficiency) / loadWatts

    // #461 Guest Wi-Fi QR String Builder
    fun buildWifiQrPayload(ssid: String, password: String, security: String = "WPA"): String =
        "WIFI:T:$security;S:${ssid.trim()};P:${password.trim()};;"

    // #475 Fuel Economy
    fun calculateFuelEconomy(distanceKm: Double, liters: Double): String {
        if (distanceKm <= 0 || liters <= 0) return "Enter positive distance & fuel."
        val lPer100 = (liters / distanceKm) * 100.0
        val mpg = (distanceKm * 0.621371) / (liters * 0.264172)
        return "${"%.2f".format(lPer100)} L/100km • ${"%.1f".format(mpg)} MPG"
    }

    // #477 EV Range Cold-Weather Buffer
    fun estimateEvSafeRangeKm(ratedKm: Double, batteryPct: Double, coldWeather: Boolean, reservePct: Double = 15.0): Double {
        val usable = (batteryPct - reservePct).coerceAtLeast(0.0) / 100.0
        val factor = if (coldWeather) 0.78 else 0.96
        return ratedKm.coerceAtLeast(0.0) * usable * factor
    }

    // #499 Caffeine Half-Life Decay (5h default half-life)
    fun remainingCaffeineMg(initialMg: Double, hoursElapsed: Double, halfLifeHours: Double = 5.0): Double =
        initialMg.coerceAtLeast(0.0) * 0.5.pow(hoursElapsed.coerceAtLeast(0.0) / halfLifeHours)

    // #501 Macro Daily Target Calc
    fun calculateMacroTargets(weightKg: Double, goal: String): MacroTargets {
        val w = weightKg.coerceIn(35.0, 220.0)
        val cal = when (goal.lowercase(Locale.US)) {
            "cut", "lose" -> (w * 26).roundToInt()
            "bulk", "gain" -> (w * 35).roundToInt()
            else -> (w * 30).roundToInt()
        }
        val protein = (w * 1.8).roundToInt()
        val fats = ((cal * 0.27) / 9.0).roundToInt()
        val carbs = ((cal - protein * 4 - fats * 9) / 4.0).roundToInt().coerceAtLeast(50)
        return MacroTargets(cal, protein, carbs, fats)
    }

    // #512 Barbell Plate Loader (per side, standard 20kg bar)
    fun calculateBarbellPlatesKg(targetKg: Double, barKg: Double = 20.0): String {
        if (targetKg < barKg) return "Target must be ≥ bar weight ($barKg kg)."
        var perSide = (targetKg - barKg) / 2.0
        val plates = listOf(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25)
        val chosen = mutableListOf<String>()
        for (p in plates) {
            while (perSide + 0.001 >= p) {
                chosen += if (p % 1.0 == 0.0) "${p.toInt()}kg" else "${p}kg"
                perSide -= p
            }
        }
        return if (chosen.isEmpty()) "Empty bar ($barKg kg)." else "Per side: ${chosen.joinToString(" + ")}"
    }

    // #514 Heart-Rate Training Zones (Karvonen-simple % max HR)
    fun calculateHrZones(age: Int): String {
        val maxHr = (220 - age.coerceIn(10, 100))
        return "Max $maxHr bpm | Z2: ${(maxHr * 0.6).roundToInt()}-${(maxHr * 0.7).roundToInt()} | " +
            "Z3: ${(maxHr * 0.7).roundToInt()}-${(maxHr * 0.8).roundToInt()} | " +
            "Z4: ${(maxHr * 0.8).roundToInt()}-${(maxHr * 0.9).roundToInt()}"
    }

    // #570 Morse Code Encoder
    private val morseMap = mapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".", 'F' to "..-.",
        'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---", 'K' to "-.-", 'L' to ".-..",
        'M' to "--", 'N' to "-.", 'O' to "---", 'P' to ".--.", 'Q' to "--.-", 'R' to ".-.",
        'S' to "...", 'T' to "-", 'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-",
        'Y' to "-.--", 'Z' to "--..", '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--",
        '4' to "....-", '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----."
    )
    fun toMorseCode(text: String): String =
        text.uppercase(Locale.US).map { if (it == ' ') "/" else morseMap[it] ?: "" }.filter { it.isNotBlank() }.joinToString(" ")

    // #582 Kitchen Unit Converter
    fun convertKitchenUnit(amount: Double, from: String, to: String): Double? {
        val toMl = when (from.lowercase(Locale.US)) {
            "ml" -> 1.0; "tsp" -> 4.929; "tbsp" -> 14.787; "cup" -> 236.588; "floz" -> 29.574; "l" -> 1000.0; else -> return null
        }
        val fromMl = when (to.lowercase(Locale.US)) {
            "ml" -> 1.0; "tsp" -> 1 / 4.929; "tbsp" -> 1 / 14.787; "cup" -> 1 / 236.588; "floz" -> 1 / 29.574; "l" -> 0.001; else -> return null
        }
        return amount * toMl * fromMl
    }

    // #594 DIY Paint Area & Cans Calculator
    fun calculatePaintCans(widthM: Double, heightM: Double, coats: Int = 2, coverageSqmPerLiter: Double = 10.0): String {
        val area = (widthM * heightM * coats.coerceIn(1, 4)).coerceAtLeast(0.0)
        val liters = area / coverageSqmPerLiter.coerceAtLeast(1.0) * 1.1 // 10% waste factor
        val cans = ceil(liters / 4.0).toInt().coerceAtLeast(1)
        return "Total coat area: ${"%.1f".format(area)} m² • Need ~${"%.1f".format(liters)} L ($cans × 4L can(s))"
    }

    // #628 Master State of Zyrax Health Report
    fun buildStateOfZyraxReport(state: OmniCoreState): String {
        val totalModules = OmniFeatureCatalog.ALL.size + OmegaCatalog.ALL.size
        val active = totalModules - state.disabledFeatureIds.size
        return buildString {
            appendLine("=== STATE OF ZYRAX ===")
            appendLine("Active Modules: $active / $totalModules")
            appendLine("Safety Posture: ${if (state.panicLockdown) "PANIC LOCKDOWN" else if (state.dryRunMode) "DRY-RUN PREVIEW" else "LIVE GUARDED"}")
            appendLine("Firewall Rules: ${state.blockedPackages.size} blocked, ${state.readOnlyPackages.size} read-only")
            appendLine("Stored Data: ${state.tradeJournal.size} trades • ${state.expenses.size} expenses • ${state.flashcards.size} cards • ${state.automationRules.size} rules")
            append("Audit Trail: ${state.auditLog.size} logged event(s)")
        }
    }
}
