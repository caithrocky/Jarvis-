package com.example.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.location.Location
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

enum class BinauralPreset(
    val id: String,
    val label: String,
    val subtitle: String,
    val leftHz: Double,
    val rightHz: Double,
    val isNoise: Boolean = false
) {
    GAMMA_40("gamma", "40 Hz Gamma Focus", "200 / 240 Hz peak cognitive lock", 200.0, 240.0),
    ALPHA_10("alpha", "10 Hz Alpha Flow", "200 / 210 Hz calm deep study", 200.0, 210.0),
    THETA_4("theta", "4 Hz Theta Reset", "180 / 184 Hz recovery & insight", 180.0, 184.0),
    HARMONIC_432("432hz", "432 Hz Resonance", "Pure dual harmonic grounding", 432.0, 432.0),
    BROWN_NOISE("brown_noise", "Brown Noise Shield", "Deep 1/f² acoustic focus mask", 0.0, 0.0, isNoise = true);

    companion object {
        fun fromRaw(raw: String): BinauralPreset {
            val l = raw.lowercase(Locale.US)
            return when {
                l.contains("alpha") || l.contains("10") -> ALPHA_10
                l.contains("theta") || l.contains("sleep") || l.contains("4hz") || l.contains("4 hz") -> THETA_4
                l.contains("432") || l.contains("harmon") -> HARMONIC_432
                l.contains("brown") || l.contains("noise") -> BROWN_NOISE
                else -> GAMMA_40
            }
        }
    }
}

data class BinauralSynthState(
    val isPlaying: Boolean = false,
    val activePreset: BinauralPreset = BinauralPreset.GAMMA_40,
    val remainingSeconds: Int = 0,
    val waveformSamples: List<Float> = List(28) { 0f }
)

/**
 * Real-time programmatic DSP stereo synthesizer using Android AudioTrack (zero audio bloat).
 */
class BinauralAudioSynthEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var synthJob: Job? = null

    private val _state = MutableStateFlow(BinauralSynthState())
    val state: StateFlow<BinauralSynthState> = _state.asStateFlow()

    fun start(preset: BinauralPreset, timerMinutes: Int = 25) {
        stop()
        val totalSeconds = (timerMinutes.coerceIn(1, 180)) * 60
        _state.value = BinauralSynthState(
            isPlaying = true,
            activePreset = preset,
            remainingSeconds = totalSeconds
        )
        synthJob = scope.launch {
            val sampleRate = 44100
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull()

            if (track == null) {
                _state.value = BinauralSynthState()
                return@launch
            }

            val framesPerChunk = 2048
            val pcm = ShortArray(framesPerChunk * 2)
            var phaseL = 0.0
            var phaseR = 0.0
            var brownL = 0.0
            var brownR = 0.0
            val twoPi = 2.0 * PI
            val startMs = System.currentTimeMillis()
            val endMs = startMs + totalSeconds * 1000L

            try {
                track.play()
                while (isActive && System.currentTimeMillis() < endMs) {
                    val preview = ArrayList<Float>(28)
                    val stepPreview = framesPerChunk / 28
                    for (i in 0 until framesPerChunk) {
                        val sL: Double
                        val sR: Double
                        if (preset.isNoise) {
                            brownL = (brownL + (Random.nextDouble(-1.0, 1.0) * 0.045)).coerceIn(-0.95, 0.95) * 0.992
                            brownR = (brownR + (Random.nextDouble(-1.0, 1.0) * 0.045)).coerceIn(-0.95, 0.95) * 0.992
                            sL = brownL * 0.45
                            sR = brownR * 0.45
                        } else {
                            sL = sin(phaseL) * 0.24
                            sR = sin(phaseR) * 0.24
                            phaseL = (phaseL + twoPi * preset.leftHz / sampleRate) % twoPi
                            phaseR = (phaseR + twoPi * preset.rightHz / sampleRate) % twoPi
                        }
                        pcm[i * 2] = (sL * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                        pcm[i * 2 + 1] = (sR * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                        if (i % stepPreview == 0 && preview.size < 28) {
                            preview.add(((sL + sR) * 0.5).toFloat().coerceIn(-1f, 1f))
                        }
                    }
                    track.write(pcm, 0, pcm.size)
                    val rem = ((endMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
                    _state.value = BinauralSynthState(
                        isPlaying = true,
                        activePreset = preset,
                        remainingSeconds = rem,
                        waveformSamples = preview
                    )
                }
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
                _state.value = BinauralSynthState()
            }
        }
    }

    fun stop() {
        synthJob?.cancel()
        synthJob = null
        _state.value = BinauralSynthState()
    }
}

data class SolarEphemeris(
    val sunriseLocal: String,
    val solarNoonLocal: String,
    val sunsetLocal: String,
    val daylightHours: String
)

data class GpsSensorHudSnapshot(
    val hasLocationPermission: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Double? = null,
    val speedKmh: Float? = null,
    val accuracyMeters: Float? = null,
    val placeLabel: String = "Tap Refresh GPS or grant Location",
    val solar: SolarEphemeris? = null,
    val pitchDegrees: Float = 0f,
    val rollDegrees: Float = 0f,
    val pressureHpa: Float? = null,
    val pressureAltitudeM: Float? = null
)

object GpsSolarTelemetryEngine {

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    suspend fun captureFullHudSnapshot(context: Context): GpsSensorHudSnapshot = withContext(Dispatchers.IO) {
        val perm = hasLocationPermission(context)
        val tiltBaro = withTimeoutOrNull(260L) { sampleTiltAndBarometer(context) } ?: Triple(0f, 0f, null)

        var location: Location? = null
        if (perm) {
            val client = LocationServices.getFusedLocationProviderClient(context)
            location = withTimeoutOrNull(3500L) {
                suspendCancellableCoroutine { cont ->
                    val cts = CancellationTokenSource()
                    client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                        .addOnSuccessListener { loc ->
                            if (cont.isActive) cont.resume(loc)
                        }
                        .addOnFailureListener {
                            client.lastLocation
                                .addOnSuccessListener { last -> if (cont.isActive) cont.resume(last) }
                                .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                        }
                    cont.invokeOnCancellation { cts.cancel() }
                }
            } ?: withTimeoutOrNull(1200L) {
                suspendCancellableCoroutine { cont ->
                    client.lastLocation
                        .addOnSuccessListener { last -> if (cont.isActive) cont.resume(last) }
                        .addOnFailureListener { if (cont.isActive) cont.resume(null) }
                }
            }
        }

        val place = if (location != null) {
            reverseGeocodePlace(context, location.latitude, location.longitude)
        } else {
            if (perm) "Acquiring GPS fix..." else "Location permission needed for live GPS"
        }

        val solar = if (location != null) {
            val cal = Calendar.getInstance()
            val tzHours = TimeZone.getDefault().getOffset(cal.timeInMillis) / 3_600_000.0
            computeSolarEphemeris(
                latDeg = location.latitude,
                lonDeg = location.longitude,
                dayOfYear = cal.get(Calendar.DAY_OF_YEAR),
                tzOffsetHours = tzHours
            )
        } else null

        val pressureHpa = tiltBaro.third
        val baroAlt = pressureHpa?.let { hpa ->
            44330f * (1f - Math.pow((hpa / 1013.25).toDouble(), 0.190295).toFloat())
        }

        GpsSensorHudSnapshot(
            hasLocationPermission = perm,
            latitude = location?.latitude,
            longitude = location?.longitude,
            altitudeMeters = location?.takeIf { it.hasAltitude() }?.altitude,
            speedKmh = location?.takeIf { it.hasSpeed() }?.speed?.times(3.6f),
            accuracyMeters = location?.takeIf { it.hasAccuracy() }?.accuracy,
            placeLabel = place,
            solar = solar,
            pitchDegrees = tiltBaro.first,
            rollDegrees = tiltBaro.second,
            pressureHpa = pressureHpa,
            pressureAltitudeM = baroAlt
        )
    }

    @Suppress("DEPRECATION")
    private fun reverseGeocodePlace(context: Context, lat: Double, lon: Double): String = runCatching {
        if (!Geocoder.isPresent()) return@runCatching String.format(Locale.US, "%.4f, %.4f", lat, lon)
        val geo = Geocoder(context, Locale.getDefault())
        val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Synchronous fallback list using maxResults
            @Suppress("DEPRECATION")
            geo.getFromLocation(lat, lon, 1)
        } else {
            @Suppress("DEPRECATION")
            geo.getFromLocation(lat, lon, 1)
        }
        val addr = list?.firstOrNull()
        listOfNotNull(addr?.thoroughfare, addr?.locality ?: addr?.subAdminArea, addr?.countryName)
            .distinct()
            .joinToString(", ")
            .ifBlank { String.format(Locale.US, "%.4f, %.4f", lat, lon) }
    }.getOrElse { String.format(Locale.US, "%.4f, %.4f", lat, lon) }

    fun computeSolarEphemeris(
        latDeg: Double,
        lonDeg: Double,
        dayOfYear: Int,
        tzOffsetHours: Double
    ): SolarEphemeris {
        val gamma = (2.0 * PI / 365.0) * (dayOfYear - 1)
        val eqTime = 229.18 * (
            0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) -
                0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma)
            )
        val decl = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) -
            0.006758 * cos(2 * gamma) + 0.000907 * sin(2 * gamma) -
            0.002697 * cos(3 * gamma) + 0.00148 * sin(3 * gamma)

        val latRad = Math.toRadians(latDeg.coerceIn(-89.0, 89.0))
        val zenithRad = Math.toRadians(90.833)
        val cosHa = ((cos(zenithRad) / (cos(latRad) * cos(decl))) - (kotlin.math.tan(latRad) * kotlin.math.tan(decl)))
            .coerceIn(-1.0, 1.0)
        val haDeg = Math.toDegrees(acos(cosHa))

        val solarNoonMin = 720.0 - 4.0 * lonDeg - eqTime + tzOffsetHours * 60.0
        val sunriseMin = solarNoonMin - haDeg * 4.0
        val sunsetMin = solarNoonMin + haDeg * 4.0
        val daylightMin = (sunsetMin - sunriseMin).coerceAtLeast(0.0)

        fun fmtMin(totalMin: Double): String {
            val wrapped = ((totalMin.roundToInt() % 1440) + 1440) % 1440
            val hh = wrapped / 60
            val mm = wrapped % 60
            return String.format(Locale.US, "%02d:%02d", hh, mm)
        }
        val dH = (daylightMin / 60.0)
        return SolarEphemeris(
            sunriseLocal = fmtMin(sunriseMin),
            solarNoonLocal = fmtMin(solarNoonMin),
            sunsetLocal = fmtMin(sunsetMin),
            daylightHours = String.format(Locale.US, "%.1f hrs", dH)
        )
    }

    private suspend fun sampleTiltAndBarometer(context: Context): Triple<Float, Float, Float?> =
        suspendCancellableCoroutine { cont ->
            val sm = runCatching { context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager }.getOrNull()
            if (sm == null) {
                if (cont.isActive) cont.resume(Triple(0f, 0f, null))
                return@suspendCancellableCoroutine
            }
            val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val baro = sm.getDefaultSensor(Sensor.TYPE_PRESSURE)
            var pitch = 0f
            var roll = 0f
            var pressure: Float? = null
            var gotAccel = accel == null
            var gotBaro = baro == null
            var finished = false

            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                        val ax = event.values[0]
                        val ay = event.values[1]
                        val az = event.values[2]
                        pitch = Math.toDegrees(atan2(-ax.toDouble(), sqrt((ay * ay + az * az).toDouble()))).toFloat()
                        roll = Math.toDegrees(atan2(ay.toDouble(), az.toDouble())).toFloat()
                        gotAccel = true
                    } else if (event.sensor.type == Sensor.TYPE_PRESSURE) {
                        pressure = event.values.firstOrNull()
                        gotBaro = true
                    }
                    if (!finished && gotAccel && gotBaro) {
                        finished = true
                        sm.unregisterListener(this)
                        if (cont.isActive) cont.resume(Triple(pitch, roll, pressure))
                    }
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }

            accel?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
            baro?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
            cont.invokeOnCancellation { runCatching { sm.unregisterListener(listener) } }

            if (gotAccel && gotBaro) {
                finished = true
                if (cont.isActive) cont.resume(Triple(0f, 0f, null))
            }
        }
}

data class AcousticMeterState(
    val isRunning: Boolean = false,
    val dbfs: Float = -90f,
    val peakHz: Int = 0,
    val noiseFloorLabel: String = "Idle",
    val bars: List<Float> = List(20) { 0.05f }
)

/**
 * Real-time microphone dBFS SPL & Pitch/Spectrum Analyzer (runs ONLY on explicit user toggle).
 */
class AcousticMeterEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private val _state = MutableStateFlow(AcousticMeterState())
    val state: StateFlow<AcousticMeterState> = _state.asStateFlow()

    @SuppressLint("MissingPermission")
    fun start(context: Context) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        stop()
        job = scope.launch {
            val sampleRate = 16000
            val bufSize = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)
            val rec = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
            }.getOrNull() ?: return@launch

            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { rec.release() }
                return@launch
            }
            val frame = ShortArray(1024)
            try {
                rec.startRecording()
                while (isActive) {
                    val read = rec.read(frame, 0, frame.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        var zeroCross = 0
                        for (i in 0 until read) {
                            val v = frame[i].toDouble() / 32768.0
                            sumSq += v * v
                            if (i > 0 && ((frame[i - 1] >= 0 && frame[i] < 0) || (frame[i - 1] < 0 && frame[i] >= 0))) {
                                zeroCross++
                            }
                        }
                        val rms = sqrt(sumSq / read).coerceAtLeast(1e-5)
                        val db = (20.0 * log10(rms)).toFloat().coerceIn(-90f, 0f)
                        val estHz = ((zeroCross * sampleRate) / (2.0 * read)).roundToInt().coerceIn(0, 8000)
                        val bars = (0 until 20).map { b ->
                            val start = (b * read) / 20
                            val end = (((b + 1) * read) / 20).coerceAtMost(read)
                            var peak = 0f
                            for (k in start until end) {
                                peak = maxOf(peak, abs(frame[k].toFloat()) / 32768f)
                            }
                            (peak * 3.2f).coerceIn(0.06f, 1f)
                        }
                        val label = when {
                            db > -18f -> "Loud / Clipping Near"
                            db > -32f -> "Conversational Voice"
                            db > -48f -> "Moderate Ambient"
                            else -> "Quiet Studio Floor"
                        }
                        _state.value = AcousticMeterState(
                            isRunning = true,
                            dbfs = db,
                            peakHz = estHz,
                            noiseFloorLabel = label,
                            bars = bars
                        )
                    }
                    delay(45L)
                }
            } finally {
                runCatching { rec.stop() }
                runCatching { rec.release() }
                _state.value = AcousticMeterState()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        _state.value = AcousticMeterState()
    }
}
