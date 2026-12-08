package com.example.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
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
 * Context-aware wake phrase detector.
 * Distinguishes direct commands/summons ("Hey Zyrax", "Zyrax, open Instagram", "Okay Zyrax")
 * from casual mid-sentence third-person mentions ("I think Zyrax we need to find a better way").
 */
object ContextualWakeDetector {

    private val fullNameVariants = setOf(
        "zyrax", "zyrex", "zirax", "zayrax", "zyrox", "cyrax", "xirax", "zairax", "zyraxs",
        "zerax", "zarax", "sirax"
    )
    private val distinctiveNicknames = setOf("zy", "zee", "rax", "zax", "zyx", "raxxy")
    private val guardedNicknames = setOf("z", "boss", "chief", "buddy", "copilot")
    private val allNicknames = distinctiveNicknames + guardedNicknames

    private val fullNamePattern = "(?:zyrax|zyrex|zirax|zayrax|zyrox|cyrax|xirax|zairax|zyraxs|zerax|zarax|sirax)"
    private val allNamePattern =
        "(?:zyrax|zyrex|zirax|zayrax|zyrox|cyrax|xirax|zairax|zyraxs|zerax|zarax|sirax|zy|zee|rax|zax|zyx|raxxy|z|boss|chief|buddy|copilot)"
    private val wakeLeadPattern =
        "(?:hey|ok|okay|hi|hello|yo|calling|wake\\s+up|arise|are\\s+you\\s+(?:there|awake|up|listening)|good\\s+morning|good\\s+afternoon|good\\s+evening|listen|talk\\s+to\\s+me|come\\s+in|excuse\\s+me)"

    private val directGreetingRegex = Regex(
        "^(?:.*\\b)?($wakeLeadPattern)[,\\s]+$allNamePattern\\b[:,.!?\\s]*(.*)$",
        RegexOption.IGNORE_CASE
    )

    private val leadFullNameDirectRegex = Regex(
        "^$fullNamePattern\\s*(?:,|\\.|:|\\s+)\\s*(.*)$",
        RegexOption.IGNORE_CASE
    )

    // Nickname or alias at start with explicit imperative punctuation ("Zy, open WhatsApp", "Boss: lock screen")
    private val leadPunctuatedNicknameRegex = Regex(
        "^(?:zy|zee|rax|zax|zyx|raxxy|z|boss|chief|buddy|copilot)\\s*[,:]\\s*(.+)$",
        RegexOption.IGNORE_CASE
    )

    // Distinctive unpunctuated nickname followed directly by imperative words ("Rax lock screen", "Zy open clock")
    private val leadDistinctiveNicknameRegex = Regex(
        "^(?:zy|zee|rax|zax|zyx|raxxy)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    // Punctuated suffix for any nickname ("Open Clock, Boss", "Open Instagram, Zyrax")
    private val trailingPunctuatedRegex = Regex(
        "^(.+?),\\s*$allNamePattern[.!?]*$",
        RegexOption.IGNORE_CASE
    )

    // Unpunctuated trailing full-name or distinctive nickname ("Open Instagram Zyrax", "Check battery Rax")
    private val trailingUnpunctuatedRegex = Regex(
        "^(.+?)\\s+(?:$fullNamePattern|zy|zee|rax|zax|zyx|raxxy)[.!?]*$",
        RegexOption.IGNORE_CASE
    )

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
        "because zyrax"
    )

    private val bargeInPhrases = setOf(
        "wait", "stop", "hold on", "be quiet", "quiet", "shut up",
        "cancel that", "listen to me", "stop talking", "pause", "never mind"
    )

    fun timeOfDayGreeting(hourOfDay: Int = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)): String {
        return when (hourOfDay) {
            in 5..11 -> "Good morning"
            in 12..16 -> "Good afternoon"
            in 17..20 -> "Good evening"
            else -> "Good night"
        }
    }

    fun evaluate(rawText: String, inActiveConversation: Boolean = false): WakeEvalResult {
        val trimmed = rawText.trim()
        if (trimmed.isBlank()) return WakeEvalResult(WakeIntent.NONE, "")
        val lower = trimmed.lowercase(Locale.US)

        val hasAnyKnownName = Regex("\\b$allNamePattern\\b").containsMatchIn(lower)
        if (!hasAnyKnownName && !lower.contains("hey service")) {
            return WakeEvalResult(WakeIntent.NONE, "")
        }

        // Legacy phrase compatibility
        if (lower.contains("hey service")) {
            val remainder = trimmed.replace(Regex("(?i)\\bhey\\s+service\\b[:,.!?\\s]*"), "").trim()
            return WakeEvalResult(WakeIntent.DIRECT_WAKE, remainder)
        }

        // Explicit wake lead + full name or nickname ("Hey Zyrax", "Good morning Rax", "Yo Zy", "Wake up Buddy")
        directGreetingRegex.find(trimmed)?.let { m ->
            val remainder = m.groupValues[2].trim()
            return WakeEvalResult(WakeIntent.DIRECT_WAKE, remainder)
        }

        // Standalone full name or standalone distinctive nickname ("Zyrax", "Zy", "Rax", "Zee", "Zax")
        val strippedName = lower.replace(Regex("[.!?,:]"), "").trim()
        if (strippedName in fullNameVariants || strippedName in distinctiveNicknames) {
            return WakeEvalResult(WakeIntent.DIRECT_WAKE, "")
        }

        // Casual third-person mention while idling
        if (!inActiveConversation && casualThirdPersonLeads.any { lower.startsWith(it) || lower.contains(" $it ") }) {
            return WakeEvalResult(WakeIntent.CASUAL_MENTION, trimmed)
        }

        // Explicit comma/colon imperative start with any nickname ("Zy, open WhatsApp", "Boss, lock screen", "Z, time")
        leadPunctuatedNicknameRegex.find(trimmed)?.let { m ->
            val remainder = m.groupValues[1].trim()
            if (remainder.isNotBlank()) {
                return WakeEvalResult(WakeIntent.DIRECT_WAKE, remainder)
            }
        }

        // Direct address starting with full name ("Zyrax, open Instagram" or "Zyrax open Instagram")
        leadFullNameDirectRegex.find(trimmed)?.let { m ->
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

        // Distinctive nickname at utterance start ("Rax open Clock", "Zee check battery")
        leadDistinctiveNicknameRegex.find(trimmed)?.let { m ->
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

        // Polite suffix summon with comma: "Open Instagram, Zyrax" or "Open Clock, Rax"
        trailingPunctuatedRegex.find(trimmed)?.let { m ->
            val prefix = m.groupValues[1].trim()
            if (prefix.isNotBlank() && !casualThirdPersonLeads.any { lower.contains(it) }) {
                return WakeEvalResult(WakeIntent.DIRECT_WAKE, prefix)
            }
        }

        // Natural speech trailing summon without comma: "Open Instagram Zyrax", "What time is it Zyrax"
        trailingUnpunctuatedRegex.find(trimmed)?.let { m ->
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
                !casualThirdPersonLeads.any { lower.contains(it) }
            ) {
                return WakeEvalResult(WakeIntent.DIRECT_WAKE, prefix)
            }
        }

        // Guarded mid-sentence casual aliases ("my buddy came", "the boss told me", "give me a z") never false-wake
        val hasFullName = Regex("\\b$fullNamePattern\\b").containsMatchIn(lower)
        if (!hasFullName) {
            return WakeEvalResult(WakeIntent.NONE, "")
        }

        // Any remaining embedded full-name mention defaults to casual mention in standby
        return WakeEvalResult(WakeIntent.CASUAL_MENTION, trimmed)
    }

    fun isBargeInCommand(rawText: String): Boolean {
        val clean = rawText.lowercase(Locale.US)
            .replace(Regex("[.!?,]+$"), "")
            .trim()
        if (clean in bargeInPhrases || clean == "cancel") return true
        return Regex("^(?:wait|stop|hold\\s+on|quiet|pause)\\s+$allNamePattern$").matches(clean)
    }

    fun stripWakePrefixForText(rawText: String): String {
        val eval = evaluate(rawText, inActiveConversation = true)
        return if (eval.intent == WakeIntent.DIRECT_WAKE && eval.remainder.isNotBlank()) {
            eval.remainder
        } else {
            rawText.trim()
        }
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
 * Uses VOICE_COMMUNICATION + hardware AcousticEchoCanceler when available so
 * owner speech interrupts ZYRAX cleanly without speaker feedback self-triggering.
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
        // Lower the minimum gate so quiet/normal speech is not discarded.
        // Keep an adaptive ceiling to avoid opening the gate too far in noisy rooms.
        val threshold = (adaptiveNoiseFloor * 2.0f).coerceIn(0.010f, 0.060f)
        return rms >= threshold && peak >= 450
    }

    fun startBargeInMonitor(
        scope: CoroutineScope,
        hasMicPermission: Boolean,
        isStillSpeaking: () -> Boolean,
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

            // Require strong sustained near-field speech so TTS speaker output never self-interrupts
            val bargeInThreshold = if (aec?.enabled == true) 0.26f else 0.42f
            val buf = ShortArray(640) // 40ms frames
            var hotFrames = 0
            val warmupUntil = System.currentTimeMillis() + 850L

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
                    if (rms >= bargeInThreshold && peak > 4400) {
                        hotFrames++
                        if (hotFrames >= 7) { // ~280ms sustained loud speech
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
