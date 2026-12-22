package com.example.assistant

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import com.example.omnicore.OmegaLifeHardwareEngines
import java.util.Calendar
import java.util.Locale

enum class ZyraxFailureCode(val code: String) {
    LOCKED("BLOCKED_BY_LOCKSCREEN"),
    NO_ACCESSIBILITY("NO_ACCESSIBILITY"),
    A11Y_DISCONNECTED("A11Y_DISCONNECTED"),
    UNSUPPORTED_BY_APP("UNSUPPORTED_BY_APP"),
    TIMEOUT("TIMEOUT"),
    MISSING_DETAIL("MISSING_DETAIL"),
    SAFETY_BLOCKED("SAFETY_BLOCKED")
}

data class ReliabilityRepairResult(
    val original: String,
    val repaired: String,
    val correctionsApplied: List<String>
)

data class GuaranteedAlarmResult(
    val backupScheduled: Boolean,
    val clockIntentLaunched: Boolean,
    val exactAlarmAllowed: Boolean,
    val message: String
)

/**
 * Core reliability layer fixing real-world Zyrax failures:
 * 1) STT filler/homophone/typo/self-correction repair
 * 2) Relationship alias matching (Mom <-> Mummy/Mum/Mother + emoji stripping)
 * 3) Secret/OTP/password redaction before LLM calls & loudspeaker privacy
 * 4) Guaranteed AlarmManager.setAlarmClock() backup so alarms never silently vanish
 * 5) Device readiness checks (screen awake, lockscreen, headset audio route)
 */
object ZyraxReliabilityCore {

    const val ACTION_BACKUP_ALARM_FIRE = "com.example.assistant.ACTION_BACKUP_ALARM_FIRE"
    const val EXTRA_ALARM_LABEL = "extra_alarm_label"
    const val EXTRA_ALARM_TIME_TEXT = "extra_alarm_time_text"

    private val relationshipAliasGroups: List<Set<String>> = listOf(
        setOf("mom", "mum", "mummy", "mommy", "mother", "mama", "ma"),
        setOf("dad", "daddy", "father", "papa", "pa"),
        setOf("bro", "brother", "bruh"),
        setOf("sis", "sister"),
        setOf("wife", "wifey", "spouse"),
        setOf("husband", "hubby"),
        setOf("grandma", "granny", "nana", "grandmother", "gma"),
        setOf("grandpa", "gramps", "grandfather", "gpa"),
        setOf("boss", "manager", "lead"),
        setOf("bae", "honey", "love", "babe", "sweetheart")
    )

    private val phraseReplacements: List<Pair<Regex, Pair<String, String>>> = listOf(
        Regex("(?i)\\b(what'?s\\s+up|what\\s+app|wasapp|watsapp|whats\\s+app|whasapp)\\b") to ("WhatsApp" to "app:whatsapp"),
        Regex("(?i)\\b(telegam|tele\\s+gram|telgram)\\b") to ("Telegram" to "app:telegram"),
        Regex("(?i)\\b(instagrm|insta\\s+gram|intagram)\\b") to ("Instagram" to "app:instagram"),
        Regex("(?i)\\b(sit|said|sat|set\\s+a)\\s+(alrm|alram|a\\s*larm|alarm|a\\s*arm)\\b") to ("set alarm" to "intent:alarm"),
        Regex("(?i)\\b(alrm|alram)\\b") to ("alarm" to "typo:alarm"),
        Regex("(?i)\\btimr\\b") to ("timer" to "typo:timer"),
        Regex("(?i)\\b(un\\s*send|retract|delete\\s+sent)\\b") to ("unsend" to "intent:unsend"),
        Regex("(?i)\\bate\\s*(am|pm|a\\.m\\.|p\\.m\\.)\\b") to ("8 $1" to "time:ate->8"),
        Regex("(?i)\\bwon\\s*(am|pm|a\\.m\\.|p\\.m\\.)\\b") to ("1 $1" to "time:won->1"),
        Regex("(?i)\\bto\\s*(am|pm|a\\.m\\.|p\\.m\\.)\\b") to ("2 $1" to "time:to->2"),
        Regex("(?i)\\bfor\\s*(am|pm|a\\.m\\.|p\\.m\\.)\\b") to ("4 $1" to "time:for->4"),
        Regex("(?i)\\b(six|6)\\s+thirty\\b") to ("6:30" to "time:6:30"),
        Regex("(?i)\\b(seven|7)\\s+thirty\\b") to ("7:30" to "time:7:30"),
        Regex("(?i)\\b(eight|8)\\s+thirty\\b") to ("8:30" to "time:8:30"),
        Regex("(?i)\\b(nine|9)\\s+thirty\\b") to ("9:30" to "time:9:30")
    )

    private val selfCorrectionMarkers = listOf(
        Regex("(?i)\\b(?:no\\s+wait|actually\\s+wait|wait\\s+no|i\\s+mean|scratch\\s+that|never\\s+mind)\\b")
    )

    /**
     * Repairs filler words, self-corrections, STT homophones, and misheard app/alarm words.
     */
    fun repairVoiceCommand(rawInput: String): ReliabilityRepairResult {
        val corrections = mutableListOf<String>()
        var text = OmegaLifeHardwareEngines.cleanDictation(rawInput)
        if (text != rawInput.trim()) corrections += "filler_cleaned"

        // Self-correction handling: e.g. "open whatsapp and text Jen no wait Jane" -> keep corrected tail
        for (marker in selfCorrectionMarkers) {
            val match = marker.find(text) ?: continue
            val before = text.substring(0, match.range.first).trim()
            val after = text.substring(match.range.last + 1).trim()
            if (after.isNotBlank()) {
                val afterWords = after.split(Regex("\\s+")).filter { it.isNotBlank() }
                val beforeWords = before.split(Regex("\\s+")).filter { it.isNotBlank() }
                text = if (afterWords.size <= 2 && beforeWords.size > afterWords.size) {
                    // Replace only the last N words (e.g. "text Jen" + "no wait" + "Jane" -> "text Jane")
                    (beforeWords.dropLast(afterWords.size) + afterWords).joinToString(" ")
                } else {
                    after
                }
                corrections += "self_correction"
            }
        }

        // Homophone & garbled app/alarm repair
        for ((regex, rep) in phraseReplacements) {
            if (rep.second == "app:whatsapp" &&
                Regex("(?i)^(?:hey|yo|hi|ok|okay)?[\\s,]*(?:zyrax[\\s,]*)?what'?s\\s+up\\b").containsMatchIn(text)
            ) {
                continue
            }
            if (regex.containsMatchIn(text)) {
                text = regex.replace(text, rep.first)
                corrections += rep.second
            }
        }

        text = text.replace(Regex("\\s+"), " ").trim()
        return ReliabilityRepairResult(rawInput, text, corrections.distinct())
    }

    /**
     * Normalizes contact/chat names by stripping emojis, punctuation, and extra spaces.
     */
    fun normalizeContactName(raw: String): String {
        return raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Expands relationship queries like "mom" -> ["mom", "mum", "mummy", "mommy", "mother", "mama", "ma"].
     */
    fun expandRelationshipAliases(query: String): Set<String> {
        val norm = normalizeContactName(query)
        if (norm.isBlank()) return emptySet()
        val out = mutableSetOf(norm)
        for (group in relationshipAliasGroups) {
            if (norm in group || group.any { norm.split(" ").contains(it) }) {
                out.addAll(group)
            }
        }
        return out
    }

    /**
     * Checks whether a saved contact name (even with emojis like "Mummy ❤️🙏") matches a query like "mom".
     */
    fun matchesContactAlias(query: String, candidateDisplayName: String): Boolean {
        val qAliases = expandRelationshipAliases(query)
        val cNorm = normalizeContactName(candidateDisplayName)
        if (qAliases.isEmpty() || cNorm.isBlank()) return false
        val cTokens = cNorm.split(" ").filter { it.isNotBlank() }.toSet()
        return qAliases.any { alias ->
            cNorm == alias || cNorm.contains(alias) || cTokens.contains(alias)
        }
    }

    /**
     * Detects @mentions or owner-name mentions inside group chat messages.
     */
    fun isMentionForOwner(
        text: String,
        ownerNames: List<String> = listOf("rocky")
    ): Boolean {
        val lower = text.lowercase(Locale.US)
        if (lower.contains("mentioned you") || lower.contains("tagged you") || lower.contains("replied to you")) return true
        return ownerNames.any { name ->
            val n = name.trim().lowercase(Locale.US)
            n.length >= 2 && (lower.contains("@$n") || Regex("\\b${Regex.escape(n)}\\b").containsMatchIn(lower))
        }
    }

    /**
     * Redacts OTPs, API keys, passwords, CVVs, and long card numbers before sending text to an LLM or speaker.
     */
    fun redactSecrets(raw: String): String {
        return raw
            .replace(Regex("(nvapi-[A-Za-z0-9_\\-]{8,}|sk-[A-Za-z0-9_\\-]{8,}|AIza[A-Za-z0-9_\\-]{10,})"), "[REDACTED_API_KEY]")
            .replace(Regex("(?i)(password|passcode|pin|cvv|secret)\\s*[:=]\\s*\\S+"), "$1: [REDACTED]")
            .replace(Regex("\\b\\d{4}[\\s\\-]?\\d{4}[\\s\\-]?\\d{4}[\\s\\-]?\\d{4}\\b"), "[REDACTED_CARD]")
    }

    /**
     * Masks 4–8 digit verification/OTP codes when speaking over loudspeaker in public.
     */
    fun maskOtpForSpeaker(text: String, headsetConnected: Boolean): String {
        if (headsetConnected) return text
        val lower = text.lowercase(Locale.US)
        val looksLikeOtp = listOf("otp", "code", "verification", "verify", "passcode", "2fa").any { lower.contains(it) }
        return if (looksLikeOtp) {
            text.replace(Regex("\\b\\d{4,8}\\b"), "[hidden code]")
        } else {
            text
        }
    }

    fun isHeadsetConnected(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { d ->
                d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    d.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
        } else {
            @Suppress("DEPRECATION")
            am.isBluetoothA2dpOn || am.isWiredHeadsetOn
        }
    }

    fun isScreenAwakeAndUnlocked(context: Context): Pair<Boolean, String> {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val awake = pm?.isInteractive ?: true
        val locked = km?.isKeyguardLocked ?: false
        return when {
            !awake -> false to "Screen is asleep (${ZyraxFailureCode.LOCKED.code})"
            locked -> false to "Phone is locked (${ZyraxFailureCode.LOCKED.code})"
            else -> true to "Ready"
        }
    }

    /**
     * Schedules a REAL guaranteed backup alarm using AlarmManager.setAlarmClock() (exempt from Doze!)
     * so even if an OEM Clock app ignores EXTRA_SKIP_UI=true, the alarm will still ring on time.
     */
    fun scheduleGuaranteedBackupAlarm(
        context: Context,
        hour24: Int,
        minute: Int,
        label: String
    ): Pair<Boolean, Long> {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false to 0L
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour24.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 5_000L) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        val fireAt = cal.timeInMillis
        val timeText = format12Hour(hour24, minute)
        val reqCode = ((hour24 * 60 + minute) + 40_000)

        val broadcastIntent = Intent(context, ScheduledAutomationReceiver::class.java).apply {
            action = ACTION_BACKUP_ALARM_FIRE
            putExtra(EXTRA_ALARM_LABEL, label.ifBlank { "ZYRAX Alarm" })
            putExtra(EXTRA_ALARM_TIME_TEXT, timeText)
        }
        val firePi = PendingIntent.getBroadcast(
            context,
            reqCode,
            broadcastIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val showIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val showPi = PendingIntent.getActivity(
            context,
            reqCode + 1,
            showIntent ?: Intent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val ok = runCatching {
            val info = AlarmManager.AlarmClockInfo(fireAt, showPi)
            am.setAlarmClock(info, firePi)
            true
        }.getOrElse {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fireAt, firePi)
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, fireAt, firePi)
                }
                true
            }.getOrDefault(false)
        }
        return ok to fireAt
    }

    fun format12Hour(hour24: Int, minute: Int): String {
        val h = hour24.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val displayH = when {
            h == 0 -> 12
            h > 12 -> h - 12
            else -> h
        }
        val suffix = if (h >= 12) "PM" else "AM"
        return "$displayH:${"%02d".format(m)} $suffix"
    }
}
