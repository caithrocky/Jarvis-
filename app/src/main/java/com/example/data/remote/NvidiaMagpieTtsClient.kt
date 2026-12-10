package com.example.data.remote

import com.example.domain.model.VoicePersonality
import com.example.security.SecretsConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class SynthesizedAudio(
    val pcmBytes: ByteArray,
    val sampleRateHz: Int,
    val channels: Int,
    val bitsPerSample: Int
)

/**
 * Client for NVIDIA NIM Magpie-TTS Multilingual (nvidia/magpie-tts-multilingual)
 * hosted on NVIDIA Cloud Functions (NVCF).
 */
class NvidiaMagpieTtsClient(private val httpClient: OkHttpClient) {

    private val rejectedEmotionVoices = ConcurrentHashMap.newKeySet<String>()

    suspend fun synthesize(
        text: String,
        personality: VoicePersonality
    ): Result<SynthesizedAudio> = withContext(Dispatchers.IO) {
        val key = SecretsConfig.nvidiaNimApiKey
            ?: return@withContext Result.failure(IllegalStateException("NVIDIA_NIM_API_KEY not configured"))

        val cleanText = sanitizeForSpeech(text).take(600)
        if (cleanText.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("No speakable text"))
        }

        runCatching {
            val primaryVoice = personality.nimVoiceName
            val segments = primaryVoice.split('.')
            val baseVoice = if (segments.size > 3) segments.take(3).joinToString(".") else null

            if (baseVoice != null && primaryVoice in rejectedEmotionVoices) {
                return@runCatching executeSynthesizeCall(key, cleanText, baseVoice).getOrThrow()
            }

            val firstTry = executeSynthesizeCall(key, cleanText, primaryVoice)
            if (firstTry.isSuccess) return@runCatching firstTry.getOrThrow()

            // If an .Emotion suffix (4+ parts) was rejected by a container revision, cache and retry same speaker's base voice
            if (baseVoice != null) {
                val msg = firstTry.exceptionOrNull()?.message.orEmpty()
                if ("HTTP 400" in msg || "HTTP 404" in msg || "HTTP 422" in msg) {
                    rejectedEmotionVoices.add(primaryVoice)
                }
                val baseTry = executeSynthesizeCall(key, cleanText, baseVoice)
                if (baseTry.isSuccess) return@runCatching baseTry.getOrThrow()
            }
            firstTry.getOrThrow()
        }
    }

    private fun executeSynthesizeCall(key: String, cleanText: String, voiceName: String): Result<SynthesizedAudio> = runCatching {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("text", cleanText)
            .addFormDataPart("language", "en-US")
            .addFormDataPart("voice", voiceName)
            .addFormDataPart("encoding", "LINEAR_PCM")
            .addFormDataPart("sample_rate_hz", DEFAULT_SAMPLE_RATE.toString())
            .build()

        val request = Request.Builder()
            .url(MAGPIE_NVCF_SYNTHESIZE_URL)
            .header("Authorization", "Bearer $key")
            .post(body)
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val rawBytes = resp.body?.bytes() ?: ByteArray(0)
            if (!resp.isSuccessful) {
                val errPreview = rawBytes.decodeToString().take(200)
                error("Magpie TTS HTTP ${resp.code}: $errPreview")
            }
            if (rawBytes.isEmpty()) {
                error("Magpie TTS returned empty audio")
            }
            parseWavOrRawPcm(rawBytes)
        }
    }

    suspend fun testTtsConnection(personality: VoicePersonality): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val key = SecretsConfig.nvidiaNimApiKey
            ?: return@withContext false to "NVIDIA_NIM_API_KEY missing"
        synthesize("Systems online, Rocky.", personality).fold(
            onSuccess = { true to "Magpie TTS active (${personality.label})" },
            onFailure = { false to (it.message ?: "Magpie TTS error") }
        )
    }

    /**
     * Pre-warms TCP/TLS connection to NVCF while ZYRAX is listening/thinking so first-chunk TTS
     * doesn't pay a 400-900ms cold TLS handshake penalty after reply text is already visible.
     */
    suspend fun warmUpConnection() = withContext(Dispatchers.IO) {
        val key = SecretsConfig.nvidiaNimApiKey ?: return@withContext
        runCatching {
            val req = Request.Builder()
                .url(MAGPIE_NVCF_SYNTHESIZE_URL)
                .header("Authorization", "Bearer $key")
                .head()
                .build()
            httpClient.newCall(req).execute().use { /* keep socket warm in OkHttp pool */ }
        }
    }

    internal fun parseWavOrRawPcm(bytes: ByteArray): SynthesizedAudio {
        // Check RIFF / WAVE container header
        if (bytes.size > 44 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
        ) {
            var sampleRate = DEFAULT_SAMPLE_RATE
            var channels = 1
            var bitsPerSample = 16
            var offset = 12
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

            while (offset + 8 <= bytes.size) {
                val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
                val chunkSize = buf.getInt(offset + 4).coerceAtLeast(0)
                val dataStart = offset + 8
                when (chunkId) {
                    "fmt " -> if (dataStart + 16 <= bytes.size) {
                        channels = buf.getShort(dataStart + 2).toInt().coerceIn(1, 2)
                        sampleRate = buf.getInt(dataStart + 4).coerceIn(8000, 96000)
                        bitsPerSample = buf.getShort(dataStart + 14).toInt().coerceIn(8, 32)
                    }
                    "data" -> {
                        val end = (dataStart + chunkSize).coerceAtMost(bytes.size)
                        val rawPcm = bytes.copyOfRange(dataStart, end)
                        val trimmed = trimSilenceEdges(rawPcm, sampleRate, channels, bitsPerSample)
                        return SynthesizedAudio(trimmed, sampleRate, channels, bitsPerSample)
                    }
                }
                val paddedSize = chunkSize + (chunkSize and 1)
                offset = dataStart + paddedSize
            }
        }
        val trimmedRaw = trimSilenceEdges(bytes, DEFAULT_SAMPLE_RATE, 1, 16)
        return SynthesizedAudio(trimmedRaw, DEFAULT_SAMPLE_RATE, 1, 16)
    }

    internal fun trimSilenceEdges(
        pcm: ByteArray,
        sampleRateHz: Int,
        channels: Int,
        bitsPerSample: Int
    ): ByteArray {
        if (bitsPerSample != 16 || channels < 1 || sampleRateHz <= 0) return pcm
        val frameBytes = channels * 2
        val totalFrames = pcm.size / frameBytes
        if (totalFrames < 8) return pcm

        val bb = ByteBuffer.wrap(pcm, 0, totalFrames * frameBytes).order(ByteOrder.LITTLE_ENDIAN)
        var firstActive = -1
        var lastActive = -1
        for (frameIdx in 0 until totalFrames) {
            var framePeak = 0
            for (ch in 0 until channels) {
                val sample = abs(bb.getShort((frameIdx * channels + ch) * 2).toInt())
                if (sample > framePeak) framePeak = sample
            }
            if (framePeak > SILENCE_AMPLITUDE_THRESHOLD) {
                if (firstActive == -1) firstActive = frameIdx
                lastActive = frameIdx
            }
        }
        if (firstActive == -1 || lastActive < firstActive) return pcm

        // Keep 10ms leading breath so speech begins cleanly without click, and 36ms smooth tail between streamed chunks
        val leadPadFrames = (sampleRateHz * 10L / 1000L).toInt().coerceAtLeast(1)
        val tailPadFrames = (sampleRateHz * 36L / 1000L).toInt().coerceAtLeast(1)
        val startFrame = (firstActive - leadPadFrames).coerceAtLeast(0)
        val endFrameExclusive = (lastActive + 1 + tailPadFrames).coerceAtMost(totalFrames)
        val startByte = startFrame * frameBytes
        val endByte = endFrameExclusive * frameBytes
        return if (startByte <= 0 && endByte >= pcm.size) {
            pcm
        } else {
            pcm.copyOfRange(startByte, endByte)
        }
    }

    internal fun sanitizeForSpeech(raw: String): String {
        return raw
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("[*_`~#>]"), "")
            .replace(Regex("\\s*[•|]\\s*"), ", ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    companion object {
        const val MAGPIE_MODEL_ID = "nvidia/magpie-tts-multilingual"
        const val MAGPIE_NVCF_FUNCTION_ID = "877104f7-e885-42b9-8de8-f6e4c6303969"
        const val MAGPIE_NVCF_SYNTHESIZE_URL =
            "https://$MAGPIE_NVCF_FUNCTION_ID.invocation.api.nvcf.nvidia.com/v1/audio/synthesize"
        private const val DEFAULT_SAMPLE_RATE = 22050
        private const val SILENCE_AMPLITUDE_THRESHOLD = 220
    }
}
