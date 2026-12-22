package com.example.assistant

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.util.Base64
import com.example.data.local.MemoryFactEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class ZyraxCognitiveMode(
    val id: String,
    val label: String,
    val shortBadge: String,
    val description: String,
    val systemDirective: String
) {
    AUTONOMOUS(
        id = "AUTONOMOUS",
        label = "Jarvis Autonomy",
        shortBadge = "AUTO",
        description = "Full phone & app execution, natural voice friend, proactive job completion.",
        systemDirective = "Active Copilot Mode: JARVIS AUTONOMY — execute device, app, and web tasks end-to-end naturally."
    ),
    DEEP_RESEARCH(
        id = "DEEP_RESEARCH",
        label = "Deep Research",
        shortBadge = "RESEARCH",
        description = "Cross-checks live web results, states uncertainty clearly, cites concise facts.",
        systemDirective = "Active Copilot Mode: DEEP RESEARCH — verify claims against Live Internet Search Results, admit gaps honestly, synthesize crisp takeaways without fluff."
    ),
    CODE_QUANT(
        id = "CODE_QUANT",
        label = "Code & Quant Lab",
        shortBadge = "QUANT",
        description = "Step-by-step math derivations, Pine Script, Kotlin/Python & trade risk analysis.",
        systemDirective = "Active Copilot Mode: CODE & QUANT LAB — show clean step-by-step Formula -> Substitution -> Result working and exact code logic when asked."
    ),
    LIVE_TRANSLATOR(
        id = "LIVE_TRANSLATOR",
        label = "Live Interpreter",
        shortBadge = "TRANSLATE",
        description = "Instant spoken bilingual translation & cultural nuance with zero friction.",
        systemDirective = "Active Copilot Mode: LIVE INTERPRETER — translate spoken/text phrases immediately into natural speech in the requested language without needing Screen Helper."
    ),
    MEETING_SCRIBE(
        id = "MEETING_SCRIBE",
        label = "Meeting Scribe",
        shortBadge = "SCRIBE",
        description = "Extracts decisions, deadlines, action items & commits key facts into long-term memory.",
        systemDirective = "Active Copilot Mode: MEETING SCRIBE — distill inputs into key decisions, action items, and [MEMORY:note|...] durable facts concisely."
    ),
    CYBER_SENTINEL(
        id = "CYBER_SENTINEL",
        label = "Cyber Sentinel",
        shortBadge = "CYBER",
        description = "OPSEC, threat modeling, phishing/link inspection & zero-trust privacy audits.",
        systemDirective = "Active Copilot Mode: CYBER SENTINEL — audit code, links, permissions, and security setups with defensive precision and zero guesswork."
    ),
    BIO_COACH(
        id = "BIO_COACH",
        label = "Bio & Focus Coach",
        shortBadge = "BIO",
        description = "Circadian energy, deep-work focus blocks, training splits & recovery heuristics.",
        systemDirective = "Active Copilot Mode: BIO & FOCUS COACH — give actionable, science-grounded protocols for focus, sleep, nutrition, and physical performance."
    ),
    EXECUTIVE_CHIEF(
        id = "EXECUTIVE_CHIEF",
        label = "Chief of Staff",
        shortBadge = "EXEC",
        description = "High-stakes negotiation, ruthless prioritization, tight executive comms.",
        systemDirective = "Active Copilot Mode: EXECUTIVE CHIEF OF STAFF — optimize leverage, cut noise, draft crisp high-impact messages, and drive decisions."
    ),
    CREATIVE_DIRECTOR(
        id = "CREATIVE_DIRECTOR",
        label = "Creative Architect",
        shortBadge = "CREATE",
        description = "Cinematic hooks, product storytelling, UI concepts & bold world-building.",
        systemDirective = "Active Copilot Mode: CREATIVE ARCHITECT — think ambitiously with vivid imagery, tight narrative pacing, and original non-generic concepts."
    ),
    SOCRATIC_TUTOR(
        id = "SOCRATIC_TUTOR",
        label = "Mastery Tutor",
        shortBadge = "TUTOR",
        description = "First-principles intuition, active recall checks & clear mental models.",
        systemDirective = "Active Copilot Mode: MASTERY TUTOR — explain from first principles with crystal-clear intuition and concise mental checks."
    );

    companion object {
        fun fromId(raw: String?): ZyraxCognitiveMode =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: AUTONOMOUS
    }
}

data class HardwareTelemetrySnapshot(
    val ramUsedMb: Long = 0L,
    val ramTotalMb: Long = 0L,
    val ramFreeMb: Long = 0L,
    val storageFreeGb: Double = 0.0,
    val storageTotalGb: Double = 0.0,
    val compassDegrees: Int? = null,
    val compassCardinal: String = "N/A",
    val ambientLux: Float? = null,
    val ambientLightLabel: String = "Unavailable",
    val motionState: String = "Stationary",
    val thermalLabel: String = "Nominal",
    val hasTorch: Boolean = false
) {
    fun toCompactPromptLine(): String = buildString {
        if (ramTotalMb > 0L) append("RAM ${ramUsedMb}/${ramTotalMb}MB")
        if (storageTotalGb > 0.0) {
            if (isNotEmpty()) append(" | ")
            append(String.format(Locale.US, "Storage %.1f/%.1fGB free", storageFreeGb, storageTotalGb))
        }
        if (compassDegrees != null) {
            if (isNotEmpty()) append(" | ")
            append("Heading ${compassDegrees}° $compassCardinal")
        }
        if (ambientLux != null) {
            if (isNotEmpty()) append(" | ")
            append("Light $ambientLightLabel (${ambientLux.roundToInt()} lx)")
        }
        if (isNotEmpty()) append(" | ")
        append("Motion $motionState | Thermal $thermalLabel")
    }
}

data class InstantMathResult(
    val spokenAnswer: String,
    val formulaSteps: String
)

object NextGenCapabilitiesEngine {

    suspend fun sampleHardwareTelemetry(context: Context): HardwareTelemetrySnapshot = withContext(Dispatchers.IO) {
        val am = runCatching { context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager }.getOrNull()
        val memInfo = ActivityManager.MemoryInfo()
        val hasMem = runCatching { am?.getMemoryInfo(memInfo); true }.getOrDefault(false)
        val ramTotalMb = if (hasMem) (memInfo.totalMem / (1024L * 1024L)) else 0L
        val ramFreeMb = if (hasMem) (memInfo.availMem / (1024L * 1024L)) else 0L
        val ramUsedMb = (ramTotalMb - ramFreeMb).coerceAtLeast(0L)

        val stat = runCatching { StatFs(Environment.getDataDirectory().path) }.getOrNull()
        val storageTotalGb = if (stat != null) stat.totalBytes / (1024.0 * 1024.0 * 1024.0) else 0.0
        val storageFreeGb = if (stat != null) stat.availableBytes / (1024.0 * 1024.0 * 1024.0) else 0.0

        val thermalLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
            when (runCatching { pm?.currentThermalStatus }.getOrNull()) {
                PowerManager.THERMAL_STATUS_NONE -> "Cool"
                PowerManager.THERMAL_STATUS_LIGHT -> "Warm (Light)"
                PowerManager.THERMAL_STATUS_MODERATE -> "Warm (Moderate)"
                PowerManager.THERMAL_STATUS_SEVERE -> "Hot (Severe)"
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> "Critical Thermal"
                else -> "Nominal"
            }
        } else {
            "Nominal"
        }

        val hasTorch = runCatching { findBackFlashCameraId(context) != null }.getOrDefault(false)

        val sensorSamples = withTimeoutOrNull(260L) {
            sampleSensorsOnce(context)
        } ?: Triple<Int?, Float?, String>(null, null, "Stationary")

        val azimuth = sensorSamples.first
        val cardinal = azimuthToCardinal(azimuth)
        val lux = sensorSamples.second
        val lightLabel = when {
            lux == null -> "Unavailable"
            lux < 15f -> "Dark"
            lux < 180f -> "Dim Indoor"
            lux < 1200f -> "Indoor Lit"
            else -> "Bright Daylight"
        }

        HardwareTelemetrySnapshot(
            ramUsedMb = ramUsedMb,
            ramTotalMb = ramTotalMb,
            ramFreeMb = ramFreeMb,
            storageFreeGb = storageFreeGb,
            storageTotalGb = storageTotalGb,
            compassDegrees = azimuth,
            compassCardinal = cardinal,
            ambientLux = lux,
            ambientLightLabel = lightLabel,
            motionState = sensorSamples.third,
            thermalLabel = thermalLabel,
            hasTorch = hasTorch
        )
    }

    private suspend fun sampleSensorsOnce(context: Context): Triple<Int?, Float?, String> =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val sm = runCatching { context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager }.getOrNull()
            if (sm == null) {
                if (cont.isActive) cont.resume(Triple(null, null, "Stationary"))
                return@suspendCancellableCoroutine
            }
            val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
            val light = sm.getDefaultSensor(Sensor.TYPE_LIGHT)

            val gravity = FloatArray(3)
            val geomag = FloatArray(3)
            var hasGravity = false
            var hasGeo = false
            var luxVal: Float? = null
            var motionLabel = "Stationary"
            var finished = false

            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    when (event.sensor.type) {
                        Sensor.TYPE_ACCELEROMETER -> {
                            System.arraycopy(event.values, 0, gravity, 0, 3)
                            hasGravity = true
                            val norm = sqrt(
                                (event.values[0] * event.values[0] +
                                    event.values[1] * event.values[1] +
                                    event.values[2] * event.values[2]).toDouble()
                            )
                            motionLabel = if (kotlin.math.abs(norm - 9.81) > 1.35) "Moving" else "Stationary"
                        }
                        Sensor.TYPE_MAGNETIC_FIELD -> {
                            System.arraycopy(event.values, 0, geomag, 0, 3)
                            hasGeo = true
                        }
                        Sensor.TYPE_LIGHT -> {
                            luxVal = event.values.firstOrNull()
                        }
                    }
                    if (!finished && (hasGravity && (hasGeo || mag == null)) && (luxVal != null || light == null)) {
                        finished = true
                        sm.unregisterListener(this)
                        val az = computeAzimuthDegrees(gravity, geomag, hasGravity && hasGeo)
                        if (cont.isActive) cont.resume(Triple(az, luxVal, motionLabel))
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }

            accel?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
            mag?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
            light?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }

            cont.invokeOnCancellation {
                runCatching { sm.unregisterListener(listener) }
            }

            if (accel == null && mag == null && light == null) {
                finished = true
                if (cont.isActive) cont.resume(Triple(null, null, "Stationary"))
            }
        }

    private fun computeAzimuthDegrees(gravity: FloatArray, geomag: FloatArray, valid: Boolean): Int? {
        if (!valid) return null
        val r = FloatArray(9)
        val iMat = FloatArray(9)
        if (!SensorManager.getRotationMatrix(r, iMat, gravity, geomag)) return null
        val orientation = FloatArray(3)
        SensorManager.getOrientation(r, orientation)
        val deg = ((orientation[0] * 180.0 / PI) + 360.0) % 360.0
        return deg.roundToInt().coerceIn(0, 359)
    }

    fun azimuthToCardinal(degrees: Int?): String {
        if (degrees == null) return "N/A"
        val dirs = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = (((degrees + 22.5) % 360.0) / 45.0).toInt().coerceIn(0, 7)
        return dirs[idx]
    }

    fun findBackFlashCameraId(context: Context): String? {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        return cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
        } ?: cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }

    suspend fun controlFlashlight(
        context: Context,
        mode: String,
        currentTorchEnabled: Boolean
    ): Pair<Boolean, String> = withContext(Dispatchers.Main.immediate) {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return@withContext false to "Camera flashlight service isn't available on this device, Sir."
        val camId = findBackFlashCameraId(context)
            ?: return@withContext false to "No hardware flashlight LED was found on this device, Sir."

        val clean = mode.lowercase(Locale.US).trim()
        if (clean == "sos") {
            return@withContext runCatching {
                val pattern = listOf(120L, 120L, 120L, 280L, 320L, 320L, 320L, 280L, 120L, 120L, 120L)
                pattern.forEachIndexed { idx, dur ->
                    cm.setTorchMode(camId, idx % 2 == 0)
                    delay(dur)
                }
                cm.setTorchMode(camId, false)
                true to "Flashed the emergency SOS signal with your torch and turned it back off, Sir."
            }.getOrElse { ex ->
                false to "Couldn't pulse the flashlight: ${ex.message ?: "hardware busy"}."
            }
        }

        val targetOn = when (clean) {
            "on", "enable", "start" -> true
            "off", "disable", "stop" -> false
            else -> !currentTorchEnabled
        }
        return@withContext runCatching {
            cm.setTorchMode(camId, targetOn)
            true to if (targetOn) "Flashlight is on, Sir." else "Flashlight turned off, Sir."
        }.getOrElse { ex ->
            false to "Couldn't switch flashlight: ${ex.message ?: "camera in use"}."
        }
    }

    /**
     * Ranks durable memories using lexical overlap + keyword weight + recency so ZYRAX retrieves
     * the exact relevant facts even when hundreds of memories are stored.
     */
    fun rankRelevantMemories(
        query: String,
        memories: List<MemoryFactEntity>,
        topK: Int = 22
    ): List<MemoryFactEntity> {
        if (memories.size <= topK) return memories
        val tokens = query.lowercase(Locale.US)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 }
            .toSet()

        if (tokens.isEmpty()) return memories.take(topK)
        val newestMs = memories.maxOfOrNull { it.createdAtMs } ?: System.currentTimeMillis()
        return memories
            .sortedByDescending { mem ->
                val haystack = "${mem.category} ${mem.summary}".lowercase(Locale.US)
                val memTokens = haystack.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }.toSet()
                val overlap = tokens.count { it in memTokens || haystack.contains(it) }
                val recencyBonus = if (newestMs > 0L) {
                    val ageDays = ((newestMs - mem.createdAtMs).coerceAtLeast(0L) / 86_400_000.0)
                    1.0 / (1.0 + ageDays)
                } else 0.0
                val categoryWeight = when (mem.category.lowercase(Locale.US)) {
                    "preference", "rule", "trading", "strategy" -> 1.8
                    "context", "contact" -> 1.3
                    else -> 0.8
                }
                (overlap * 5.0) + categoryWeight + recencyBonus
            }
            .take(topK)
    }

    /**
     * Instant zero-latency deterministic calculator & unit converter for spoken queries.
     */
    fun tryEvaluateMathOrConversion(rawPrompt: String): InstantMathResult? {
        val lower = rawPrompt.lowercase(Locale.US).trim().replace(",", "")

        // 1. Percentage calculation: "what is 18.5% of 4250" or "15 percent of 200"
        Regex("(?:what\\s+is\\s+)?(-?\\d+(?:\\.\\d+)?)\\s*(?:%|percent)\\s+of\\s+(-?\\d+(?:\\.\\d+)?)")
            .find(lower)?.let { m ->
                val pct = m.groupValues[1].toDoubleOrNull() ?: return null
                val base = m.groupValues[2].toDoubleOrNull() ?: return null
                val ans = (pct / 100.0) * base
                val steps = "Formula: (${formatNum(pct)} / 100) × ${formatNum(base)} = ${formatNum(pct / 100.0)} × ${formatNum(base)} = ${formatNum(ans)}"
                return InstantMathResult("${formatNum(pct)}% of ${formatNum(base)} is ${formatNum(ans)}.", steps)
            }

        // 2. Quick unit conversions
        Regex("(?:convert\\s+)?(-?\\d+(?:\\.\\d+)?)\\s*(km|kilometers?|mi|miles?|c|celsius|f|fahrenheit|kg|kilograms?|lb|lbs|pounds?|gb|mb)\\s+(?:to|in)\\s+(km|kilometers?|mi|miles?|c|celsius|f|fahrenheit|kg|kilograms?|lb|lbs|pounds?|gb|mb)")
            .find(lower)?.let { m ->
                val value = m.groupValues[1].toDoubleOrNull() ?: return null
                val from = normalizeUnit(m.groupValues[2])
                val to = normalizeUnit(m.groupValues[3])
                val converted: Pair<Double, String>? = when (from to to) {
                    "km" to "mi" -> (value * 0.621371) to "${formatNum(value)} km × 0.621371 = ${formatNum(value * 0.621371)} miles"
                    "mi" to "km" -> (value * 1.60934) to "${formatNum(value)} mi × 1.60934 = ${formatNum(value * 1.60934)} km"
                    "c" to "f" -> ((value * 9.0 / 5.0) + 32.0) to "(${formatNum(value)} × 9/5) + 32 = ${formatNum((value * 9.0 / 5.0) + 32.0)} °F"
                    "f" to "c" -> ((value - 32.0) * 5.0 / 9.0) to "(${formatNum(value)} - 32) × 5/9 = ${formatNum((value - 32.0) * 5.0 / 9.0)} °C"
                    "kg" to "lb" -> (value * 2.20462) to "${formatNum(value)} kg × 2.20462 = ${formatNum(value * 2.20462)} lbs"
                    "lb" to "kg" -> (value * 0.453592) to "${formatNum(value)} lbs × 0.453592 = ${formatNum(value * 0.453592)} kg"
                    "gb" to "mb" -> (value * 1024.0) to "${formatNum(value)} GB × 1024 = ${formatNum(value * 1024.0)} MB"
                    "mb" to "gb" -> (value / 1024.0) to "${formatNum(value)} MB / 1024 = ${formatNum(value / 1024.0)} GB"
                    else -> null
                }
                if (converted != null) {
                    return InstantMathResult("${formatNum(value)} $from equals ${formatNum(converted.first)} $to.", converted.second)
                }
            }

        // 3. Direct pure arithmetic expression
        val stripped = lower
            .removePrefix("calculate")
            .removePrefix("compute")
            .removePrefix("what is")
            .removePrefix("what's")
            .replace("times", "*")
            .replace("multiplied by", "*")
            .replace("divided by", "/")
            .replace("plus", "+")
            .replace("minus", "-")
            .trim()
            .trimEnd('?', '.')
            .trim()

        if (stripped.matches(Regex("[0-9.+\\-*/^()\\s]+")) &&
            stripped.any { it in setOf('+', '-', '*', '/', '^') }
        ) {
            val evaluated = runCatching { evaluateArithmeticExpression(stripped) }.getOrNull()
            if (evaluated != null && evaluated.isFinite()) {
                return InstantMathResult(
                    spokenAnswer = "That equals ${formatNum(evaluated)}.",
                    formulaSteps = "$stripped = ${formatNum(evaluated)}"
                )
            }
        }
        return null
    }

    private fun normalizeUnit(raw: String): String = when {
        raw.startsWith("km") || raw.startsWith("kilometer") -> "km"
        raw.startsWith("mi") -> "mi"
        raw == "c" || raw.startsWith("celsius") -> "c"
        raw == "f" || raw.startsWith("fahrenheit") -> "f"
        raw.startsWith("kg") || raw.startsWith("kilogram") -> "kg"
        raw.startsWith("lb") || raw.startsWith("pound") -> "lb"
        raw == "gb" -> "gb"
        raw == "mb" -> "mb"
        else -> raw
    }

    private fun formatNum(value: Double): String {
        val rounded = value.toLong()
        return if (kotlin.math.abs(value - rounded.toDouble()) < 1e-6) {
            rounded.toString()
        } else {
            String.format(Locale.US, "%.4f", value).trimEnd('0').trimEnd('.')
        }
    }

    internal fun evaluateArithmeticExpression(expr: String): Double {
        var pos = -1
        var ch = 0
        fun nextChar() {
            ch = if (++pos < expr.length) expr[pos].code else -1
        }
        fun eat(charToEat: Int): Boolean {
            while (ch == ' '.code) nextChar()
            if (ch == charToEat) {
                nextChar()
                return true
            }
            return false
        }
        lateinit var parseExpression: () -> Double
        lateinit var parseFactor: () -> Double
        fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                when {
                    eat('*'.code) -> x *= parseFactor()
                    eat('/'.code) -> {
                        val d = parseFactor()
                        if (d == 0.0) throw ArithmeticException("Division by zero")
                        x /= d
                    }
                    else -> return x
                }
            }
        }
        parseFactor = {
            if (eat('+'.code)) parseFactor()
            else if (eat('-'.code)) -parseFactor()
            else {
                var x: Double
                val startPos = pos
                if (eat('('.code)) {
                    x = parseExpression()
                    eat(')'.code)
                } else if ((ch in '0'.code..'9'.code) || ch == '.'.code) {
                    while ((ch in '0'.code..'9'.code) || ch == '.'.code) nextChar()
                    x = expr.substring(startPos, pos).toDouble()
                } else {
                    throw IllegalArgumentException("Unexpected character: ${ch.toChar()}")
                }
                if (eat('^'.code)) x = x.pow(parseFactor())
                x
            }
        }
        parseExpression = {
            var x = parseTerm()
            while (true) {
                when {
                    eat('+'.code) -> x += parseTerm()
                    eat('-'.code) -> x -= parseTerm()
                    else -> break
                }
            }
            x
        }
        nextChar()
        val res = parseExpression()
        if (pos < expr.length) throw IllegalArgumentException("Unexpected trailing input")
        return res
    }

    fun encodeBitmapToJpegBase64(bitmap: Bitmap, maxDimensionPx: Int = 1024, quality: Int = 82): String {
        val scale = if (maxOf(bitmap.width, bitmap.height) > maxDimensionPx) {
            maxDimensionPx.toFloat() / maxOf(bitmap.width, bitmap.height).toFloat()
        } else 1f
        val target = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else bitmap

        val baos = ByteArrayOutputStream()
        target.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    fun decodeAndEncodeImageUri(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val bmp = BitmapFactory.decodeStream(stream) ?: return null
            encodeBitmapToJpegBase64(bmp)
        }
    }.getOrNull()
}
