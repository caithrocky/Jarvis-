package com.example.voice

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

enum class WakeIntent {
    NONE,
    CASUAL_MENTION,
    DIRECT_WAKE
}

data class WakeEvalResult(
    val intent: WakeIntent,
    val remainder: String
)

/**
 * Context-aware + phonetically forgiving wake-word detector.
 * Activates reliably on all standard wake phrases ("Hey ZYRAX", "OK Assistant", "Hey Boss", "Wake up"),
 * bare name mentions, trailing mentions, AND common STT phonetic near-matches for ZYRAX
 * ("Zyrex", "Zirax", "Zerax", "Xerox", "Cyrus", "Zurich", "Sirex", "Sir Rex", etc.),
 * while ignoring casual third-person narrative mentions.
 */
object ContextualWakeDetector {

    private val exactNameVariants = setOf(
        "zyrax", "zyrex", "zirax", "zayrax", "zyrox", "cyrax", "xirax", "zairax", "zyraxs",
        "zerax", "zarax", "sirax", "syrax", "sorax", "sorex", "xirex", "xerox", "cyrus",
        "cyrix", "cyril", "zara", "zahra", "zorax", "zorex", "thyrax", "tyrax", "drax",
        "zacks", "zax", "zack", "rex", "rax", "raxxy", "raks", "virex", "kirex", "byrax",
        "zurich", "sirius", "sirus", "zyras", "zyraks", "zeraks", "zirex", "zayrex",
        "zirecks", "zyracks", "cyrex", "sirex", "tyrex", "zarox", "xeros", "zyra", "zira",
        "zera", "zaris", "cyris", "sarax", "serax", "sairax", "zyrack", "zirack"
    )

    private val splitPhoneticPhrases = listOf(
        "sir rex", "the rax", "zy rack", "zy racks", "z racks", "zy rex",
        "say rax", "see rax", "he rax", "zai rax", "zai rex", "see rex", "si rax",
        "say rex", "z rack", "x y rax", "sci rax"
    )

    private val nonZyraxStopwords = setOf(
        "six", "box", "fax", "tax", "fix", "mix", "wax", "max", "flex", "relax",
        "index", "exact", "exists", "lyrics", "tracks", "facts", "cracks", "stacks",
        "backs", "packs", "snacks", "attacks", "series", "serious", "zero", "zebra",
        "pirate", "chris", "rocks", "socks", "fox", "next", "text", "desk",
        "direct", "directs", "parks", "marks", "dark", "darks", "spark", "sparks",
        "star", "stars", "start", "starts", "sorry", "three", "tree", "trees",
        "price", "prices", "trade", "trades", "first", "third", "great", "right",
        "write", "light", "night", "crash", "fresh", "press", "stress"
    )

    val defaultCustomNicknames = listOf("zy", "zee", "rax", "zax")

    @Volatile
    private var distinctiveNicknames: Set<String> = setOf("zy", "zee", "rax", "zax", "zyx", "raxxy")
    private val universalAssistAliases = setOf("assistant", "ai", "copilot", "boss", "chief", "sir", "partner", "buddy", "z")

    @Volatile
    private var allNicknames: Set<String> = distinctiveNicknames + universalAssistAliases

    @Volatile
    private var customAliasAlternatives: String = "zy|zee|rax|zax|zyx|raxxy"

    @Volatile
    private var canonicalAliasPattern: String = buildCanonicalAliasPattern(distinctiveNicknames)

    private const val wakeLeadPattern =
        "(?:hey|ok|okay|hi|hello|yo|hiya|sup|calling|wake\\s+up|arise|activate|are\\s+you\\s+(?:there|awake|up|listening)|you\\s+there|good\\s+morning|good\\s+afternoon|good\\s+evening|morning|listen(?:\\s+up)?|talk\\s+to\\s+me|speak\\s+to\\s+me|come\\s+in|excuse\\s+me|pardon\\s+me|yes)"

    @Volatile
    private var directGreetingRegex: Regex = buildDirectGreetingRegex(canonicalAliasPattern)

    private val standaloneWakePhraseRegex = Regex(
        "^(?:wake\\s+up(?:\\s+please)?|activate(?:\\s+voice)?|attention\\s+please|hey\\s+service|hey\\s+assistant|ok(?:ay)?\\s+assistant|hey\\s+ai|ok(?:ay)?\\s+ai)[,.!?\\s]*(.*)$",
        RegexOption.IGNORE_CASE
    )

    private val leadFullNameDirectRegex = Regex(
        "^zyrax\\s*(?:,|\\.|:|\\s+)\\s*(.*)$",
        RegexOption.IGNORE_CASE
    )

    @Volatile
    private var leadPunctuatedNicknameRegex: Regex = buildLeadPunctuatedRegex(customAliasAlternatives)

    @Volatile
    private var leadDistinctiveNicknameRegex: Regex = buildLeadDistinctiveRegex(customAliasAlternatives)

    @Volatile
    private var trailingPunctuatedRegex: Regex = buildTrailingPunctuatedRegex(canonicalAliasPattern)

    @Volatile
    private var trailingUnpunctuatedRegex: Regex = buildTrailingUnpunctuatedRegex(customAliasAlternatives)

    @Synchronized
    fun setCustomNicknames(nicknames: List<String>) {
        val cleaned = nicknames
            .map { it.trim().lowercase(Locale.US) }
            .filter { it.length >= 2 }
            .toSet()
        distinctiveNicknames = cleaned
        allNicknames = cleaned + universalAssistAliases
        val escapedList = cleaned.sortedByDescending { it.length }.map { Regex.escape(it) }
        customAliasAlternatives = escapedList.joinToString("|")
        canonicalAliasPattern = buildCanonicalAliasPattern(cleaned)
        directGreetingRegex = buildDirectGreetingRegex(canonicalAliasPattern)
        leadPunctuatedNicknameRegex = buildLeadPunctuatedRegex(customAliasAlternatives)
        leadDistinctiveNicknameRegex = buildLeadDistinctiveRegex(customAliasAlternatives)
        trailingPunctuatedRegex = buildTrailingPunctuatedRegex(canonicalAliasPattern)
        trailingUnpunctuatedRegex = buildTrailingUnpunctuatedRegex(customAliasAlternatives)
    }

    fun getCustomNicknames(): List<String> = distinctiveNicknames.toList().sorted()

    fun resetDefaultNicknames() = setCustomNicknames(listOf("zy", "zee", "rax", "zax", "zyx", "raxxy"))

    private fun buildCanonicalAliasPattern(custom: Set<String>): String {
        val all = (listOf("zyrax") + custom.sortedByDescending { it.length } + universalAssistAliases)
            .distinct()
            .joinToString("|") { Regex.escape(it) }
        return "(?:$all)"
    }

    private fun buildDirectGreetingRegex(canonicalPat: String) = Regex(
        "^(?:.*\\b)?($wakeLeadPattern)[,\\s]+$canonicalPat\\b[:,.!?\\s]*(.*)$",
        RegexOption.IGNORE_CASE
    )

    private fun buildLeadPunctuatedRegex(customAlt: String): Regex {
        val univ = "z|boss|chief|sir|assistant|buddy|copilot"
        val combined = if (customAlt.isNotBlank()) "$customAlt|$univ" else univ
        return Regex("^(?:$combined)\\s*[,:]\\s*(.+)$", RegexOption.IGNORE_CASE)
    }

    private fun buildLeadDistinctiveRegex(customAlt: String): Regex {
        if (customAlt.isBlank()) return Regex("^\\b\\B$")
        return Regex("^(?:$customAlt)\\s+(.+)$", RegexOption.IGNORE_CASE)
    }

    private fun buildTrailingPunctuatedRegex(canonicalPat: String) = Regex(
        "^(.+?),\\s*$canonicalPat[.!?]*$",
        RegexOption.IGNORE_CASE
    )

    private fun buildTrailingUnpunctuatedRegex(customAlt: String): Regex {
        val tail = if (customAlt.isNotBlank()) "zyrax|$customAlt|boss|sir" else "zyrax|boss|sir"
        return Regex("^(.+?)\\s+(?:$tail)[.!?]*$", RegexOption.IGNORE_CASE)
    }

    private val embeddedFullNameRegex = Regex("\\bzyrax\\b", RegexOption.IGNORE_CASE)

    private val casualThirdPersonLeads = listOf(
        "i think zyrax",
        "we think zyrax",
        "i guess zyrax",
        "maybe zyrax",
        "like zyrax",
        "about zyrax",
        "told zyrax",
        "ask zyrax if",
        "what zyrax",
        "why zyrax",
        "when zyrax",
        "because zyrax",
        "talking about zyrax",
        "talked about zyrax"
    )

    private val bargeInPhrases = setOf(
        "wait", "stop", "hold on", "be quiet", "quiet", "shut up",
        "cancel that", "listen to me", "stop talking", "pause", "never mind", "stand down"
    )

    fun timeOfDayGreeting(hourOfDay: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)): String {
        return when (hourOfDay) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..20 -> "Good evening"
            else -> "Good night"
        }
    }

    /**
     * Phonetic near-name matcher for STT errors when hearing "ZYRAX".
     */
    fun soundsLikeZyrax(rawToken: String): Boolean {
        val clean = rawToken.lowercase(Locale.US)
            .removeSuffix("'s")
            .replace(Regex("[^a-z]"), "")
        if (clean.length < 3) return false
        if (clean in allNicknames) return false
        if (clean in exactNameVariants) return true
        if (clean in nonZyraxStopwords) return false
        if (clean.length !in 4..8) return false

        val startsPlausible = clean[0] in charArrayOf('z', 's', 'c', 'x', 't', 'd', 'v', 'k')
        if (!startsPlausible) return false
        val hasRSound = clean.contains('r')
        val hasTrailingFricative = clean.endsWith("x") ||
            clean.endsWith("xs") ||
            clean.endsWith("ks") ||
            clean.endsWith("cks") ||
            clean.endsWith("ck") ||
            clean.endsWith("us") ||
            clean.endsWith("is") ||
            clean.endsWith("ch") ||
            clean.endsWith("s")
        if (!hasRSound && !hasTrailingFricative) return false

        val targets = arrayOf("zyrax", "zirax", "zyrex", "zerax")
        return targets.any { editDistance(clean, it) <= 2 }
    }

    private fun canonicalizeWakeSpans(rawText: String): String {
        var text = rawText.trim()
        // Collapse common 2-word STT splits of "ZYRAX" while preserving casing of the rest of the utterance
        for (phrase in splitPhoneticPhrases) {
            val regex = Regex("(?i)\\b${Regex.escape(phrase)}\\b")
            text = text.replace(regex, "zyrax")
        }
        // Replace single-word exact variants or fuzzy phonetic matches with canonical "zyrax"
        val wordRegex = Regex("[A-Za-z][A-Za-z'-]*")
        return wordRegex.replace(text) { match ->
            val word = match.value
            val cleanLower = word.lowercase(Locale.US).removeSuffix("'s").replace(Regex("[^a-z]"), "")
            if (cleanLower in nonZyraxStopwords || cleanLower in allNicknames) {
                word
            } else if (soundsLikeZyrax(word)) {
                "zyrax"
            } else {
                word
            }
        }
    }

    fun evaluate(rawText: String, inActiveConversation: Boolean = false): WakeEvalResult {
        val trimmed = rawText.trim()
        if (trimmed.isBlank()) return WakeEvalResult(WakeIntent.NONE, "")

        val canonical = canonicalizeWakeSpans(trimmed)
        val lowerCanonical = canonical.lowercase(Locale.US)

        // Universal standalone wake triggers ("Wake up", "Hey assistant", "OK AI", "Hey service")
        standaloneWakePhraseRegex.find(trimmed)?.let { m ->
            val remainder = m.groupValues[1].trim()
            return WakeEvalResult(WakeIntent.DIRECT_WAKE, remainder)
        }

        val hasAnyAlias = Regex("\\b$canonicalAliasPattern\\b").containsMatchIn(lowerCanonical)
        if (!hasAnyAlias) {
            return WakeEvalResult(WakeIntent.NONE, "")
        }

        // Explicit wake lead + ZYRAX / alias ("Hey Zyrax", "Yo Boss", "Good morning Assistant", "Are you there Chief")
        directGreetingRegex.find(canonical)?.let { m ->
            val remainder = m.groupValues[2].trim()
            return WakeEvalResult(WakeIntent.DIRECT_WAKE, remainder)
        }

        // Standalone canonical name or distinctive nickname ("Zyrax", "Xerox", "Cyrus", "Zy", "Rax")
        val strippedName = lowerCanonical.replace(Regex("[.!?,:]"), "").trim()
        if (strippedName == "zyrax" || strippedName in distinctiveNicknames) {
            return WakeEvalResult(WakeIntent.DIRECT_WAKE, "")
        }

        // Casual third-person narrative mention guard while idling
        if (!inActiveConversation && casualThirdPersonLeads.any { lowerCanonical.startsWith(it) || lowerCanonical.contains(" $it ") }) {
            return WakeEvalResult(WakeIntent.CASUAL_MENTION, trimmed)
        }

        // Comma/colon imperative start with any alias ("Boss, check notifications", "Zy, open YouTube")
        leadPunctuatedNicknameRegex.find(canonical)?.let { m ->
            val remainder = m.groupValues[1].trim()
            if (remainder.isNotBlank()) {
                return WakeEvalResult(WakeIntent.DIRECT_WAKE, remainder)
            }
        }

        // Direct utterance starting with ZYRAX / near-match ("Zyrax, open Instagram" or "Zyrex check Bitcoin")
        leadFullNameDirectRegex.find(canonical)?.let { m ->
            val remainder = m.groupValues[1].trim()
            val remLower = remainder.lowercase(Locale.US)
            val looksNarrative = !inActiveConversation && (
                remLower.startsWith("we need") ||
                    remLower.startsWith("was ") ||
                    remLower.startsWith("is a ") ||
                    remLower.startsWith("did ") ||
                    remLower.startsWith("used to")
                )
            return if (looksNarrative) {
                WakeEvalResult(WakeIntent.CASUAL_MENTION, trimmed)
            } else {
                WakeEvalResult(WakeIntent.DIRECT_WAKE, remainder)
            }
        }

        // Distinctive nickname at start ("Rax lock screen", "Zee check battery")
        leadDistinctiveNicknameRegex.find(canonical)?.let { m ->
            val remainder = m.groupValues[1].trim()
            val remLower = remainder.lowercase(Locale.US)
            val looksNarrative = !inActiveConversation && (
                remLower.startsWith("was ") ||
                    remLower.startsWith("is ") ||
                    remLower.startsWith("did ")
                )
            return if (looksNarrative) {
                WakeEvalResult(WakeIntent.CASUAL_MENTION, trimmed)
            } else {
                WakeEvalResult(WakeIntent.DIRECT_WAKE, remainder)
            }
        }

        // Suffix summon with comma ("Open Instagram, Zyrax", "Open Clock, Boss")
        trailingPunctuatedRegex.find(canonical)?.let { m ->
            val prefix = m.groupValues[1].trim()
            if (prefix.isNotBlank() && !casualThirdPersonLeads.any { lowerCanonical.contains(it) }) {
                return WakeEvalResult(WakeIntent.DIRECT_WAKE, prefix)
            }
        }

        // Natural trailing summon without comma ("Open Instagram Zyrax", "What time is it Boss")
        trailingUnpunctuatedRegex.find(canonical)?.let { m ->
            val prefix = m.groupValues[1].trim()
            val prefixLower = prefix.lowercase(Locale.US)
            val isThirdPersonPreposition = prefixLower.endsWith(" about") ||
                prefixLower.endsWith(" named") ||
                prefixLower.endsWith(" called") ||
                prefixLower.endsWith(" of") ||
                prefixLower.endsWith(" from") ||
                prefixLower == "it is" ||
                prefixLower == "it's" ||
                prefixLower == "that is" ||
                prefixLower == "that's"
            if (prefix.isNotBlank() &&
                !isThirdPersonPreposition &&
                !casualThirdPersonLeads.any { lowerCanonical.contains(it) }
            ) {
                return WakeEvalResult(WakeIntent.DIRECT_WAKE, prefix)
            }
        }

        // Embedded ZYRAX / near-match anywhere else in a live utterance activates fast unless it's clearly passive narration
        val hasCanonicalZyrax = embeddedFullNameRegex.containsMatchIn(lowerCanonical)
        if (!hasCanonicalZyrax) {
            return WakeEvalResult(WakeIntent.NONE, "")
        }

        val isPassiveAbout = lowerCanonical.contains("about zyrax") ||
            lowerCanonical.contains("named zyrax") ||
            lowerCanonical.contains("called zyrax")
        if (!inActiveConversation && isPassiveAbout) {
            return WakeEvalResult(WakeIntent.CASUAL_MENTION, trimmed)
        }

        val cleanedRemainder = canonical
            .replace(Regex("(?i)\\b(?:hey|ok|okay|hi|yo)?\\s*zyrax\\b[:,.!?\\s]*"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return WakeEvalResult(WakeIntent.DIRECT_WAKE, cleanedRemainder)
    }

    fun evaluateCandidates(candidates: List<String>, inActiveConversation: Boolean = false): Pair<String, WakeEvalResult> {
        val cleaned = candidates.map { it.trim() }.filter { it.isNotBlank() }
        if (cleaned.isEmpty()) return "" to WakeEvalResult(WakeIntent.NONE, "")
        for (candidate in cleaned.take(5)) {
            val eval = evaluate(candidate, inActiveConversation)
            if (eval.intent == WakeIntent.DIRECT_WAKE) {
                return candidate to eval
            }
        }
        val primary = cleaned.first()
        return primary to evaluate(primary, inActiveConversation)
    }

    fun isBargeInCommand(rawText: String): Boolean {
        val clean = canonicalizeWakeSpans(rawText)
            .lowercase(Locale.US)
            .replace(Regex("[.!?,]+$"), "")
            .trim()
        if (clean in bargeInPhrases || clean == "cancel") return true
        return Regex("^(?:wait|stop|hold\\s+on|quiet|pause)\\s+$canonicalAliasPattern$").matches(clean)
    }

    fun stripWakePrefixForText(rawText: String): String {
        val eval = evaluate(rawText, inActiveConversation = true)
        return if (eval.intent == WakeIntent.DIRECT_WAKE && eval.remainder.isNotBlank()) {
            eval.remainder
        } else {
            rawText.trim()
        }
    }

    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    curr[j - 1] + 1,
                    prev[j] + 1,
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }
}

/**
 * Chime playback is disabled per user preference so the assistant never emits microphone noises.
 */
object JarvisChimePlayer {
    @Suppress("UNUSED_PARAMETER")
    fun playActivationChime(scope: CoroutineScope) {
        // Intentionally silent: user denied microphone activation chimes/noises.
    }
}

/**
 * Adaptive Voice Activity & Hardware-AEC Barge-In Detector.
 * Uses VOICE_COMMUNICATION + hardware AcousticEchoCanceler + output-envelope gating so
 * ZYRAX speaker playback never falsely self-interrupts mid-sentence.
 */
class VoiceActivityDetector {

    private var bargeInJob: Job? = null
    @Volatile
    private var adaptiveNoiseFloor = 0.007f

    fun updateAmbientRms(rms: Float) {
        if (rms < adaptiveNoiseFloor * 1.8f) {
            adaptiveNoiseFloor = (adaptiveNoiseFloor * 0.92f + rms * 0.08f).coerceIn(0.003f, 0.035f)
        }
    }

    fun isSpeechOverThreshold(rms: Float, peak: Int = 1000): Boolean {
        val threshold = (adaptiveNoiseFloor * 2.0f).coerceIn(0.010f, 0.055f)
        return rms >= threshold && peak >= 420
    }

    /**
     * More forgiving trigger threshold used while idling in closed-app/screen-off standby
     * so quieter, pocket, or across-the-room "Hey ZYRAX" phrases still open recognition.
     */
    fun isStandbyWakeOverThreshold(rms: Float, peak: Int = 1000): Boolean {
        val threshold = (adaptiveNoiseFloor * 1.9f).coerceIn(0.0075f, 0.048f)
        return rms >= threshold && peak >= 260
    }

    fun startBargeInMonitor(
        scope: CoroutineScope,
        hasMicPermission: Boolean,
        isStillSpeaking: () -> Boolean,
        isExternalAudioConnected: () -> Boolean = { false },
        playbackRmsProvider: () -> Float = { 0f },
        onSpeechBargeIn: () -> Unit
    ) {
        stopBargeInMonitor()
        if (!hasMicPermission) return

        bargeInJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return@launch

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            }.getOrNull() ?: return@launch

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder.release() }
                return@launch
            }

            var aec: AcousticEchoCanceler? = null
            if (AcousticEchoCanceler.isAvailable()) {
                aec = runCatching {
                    AcousticEchoCanceler.create(recorder.audioSessionId)?.apply {
                        enabled = true
                    }
                }.getOrNull()
            }

            val externalOutput = isExternalAudioConnected()
            val baseThreshold = when {
                externalOutput -> 0.28f
                aec?.enabled == true -> 0.48f
                else -> 0.58f
            }
            val minPeak = if (externalOutput) 4500 else 11500
            val requiredHotFrames = if (externalOutput) 6 else 10
            val warmupMs = if (externalOutput) 650L else 1150L

            val buf = ShortArray(640) // 40ms frames
            var hotFrames = 0
            val warmupUntil = System.currentTimeMillis() + warmupMs

            try {
                recorder.startRecording()
                while (isActive && isStillSpeaking()) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (read <= 0) break
                    if (System.currentTimeMillis() < warmupUntil) continue

                    var sumSq = 0.0
                    var peak = 0
                    for (i in 0 until read) {
                        val s = buf[i] / 32768.0
                        sumSq += s * s
                        val absV = abs(buf[i].toInt())
                        if (absV > peak) peak = absV
                    }
                    val rms = sqrt(sumSq / read).toFloat()
                    val playbackFloor = if (externalOutput) 0f else (playbackRmsProvider() * 0.72f)
                    val dynamicThreshold = maxOf(baseThreshold, playbackFloor)

                    if (rms >= dynamicThreshold && peak >= minPeak) {
                        hotFrames++
                        if (hotFrames >= requiredHotFrames) {
                            onSpeechBargeIn()
                            break
                        }
                    } else {
                        hotFrames = (hotFrames - 1).coerceAtLeast(0)
                    }
                }
            } catch (_: Throwable) {
                // Gracefully degrade if audio hardware is busy
            } finally {
                runCatching { aec?.release() }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
            }
        }
    }

    fun stopBargeInMonitor() {
        bargeInJob?.cancel()
        bargeInJob = null
    }
}
