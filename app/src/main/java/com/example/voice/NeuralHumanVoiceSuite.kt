package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import com.example.domain.model.VoicePersonality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.resume

enum class HumanNeuralEngine(val label: String) {
    NVIDIA_MAGPIE("NVIDIA Magpie TTS"),
    KOKORO_82M_STUDIO("Kokoro-82M Studio"),
    INSTANT_CLOUD_MP3("Instant Cloud Neural MP3")
}

data class NeuralVoiceProfile(
    val id: String,
    val displayName: String,
    val engine: HumanNeuralEngine,
    val languageTag: String,
    val gender: String,
    val region: String,
    val isFree: Boolean = true
)

/**
 * 100% human-neural voice suite containing ONLY:
 * 1. NVIDIA Magpie TTS Multilingual voices (via VoicePersonality)
 * 2. ALL 54 official Kokoro-82M v1.0 Studio free voices (leave out none!)
 * 3. Instant Cloud Neural MP3 free voices across major languages & accents
 *
 * Includes automated sentence chunking (short opening chunk for low TTFB) and a
 * 30 MB LRU MP3 disk cache for instant offline replay — zero robotic Android TTS ever.
 */
object NeuralVoiceCatalog {

    /** All 54 official Kokoro-82M v1.0 Studio free voices. */
    val kokoro82mAllVoices: List<NeuralVoiceProfile> = listOf(
        // American English — Female (11)
        NeuralVoiceProfile("af_heart", "Heart (US • F • Flagship)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        NeuralVoiceProfile("af_alloy", "Alloy (US • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        NeuralVoiceProfile("af_aoede", "Aoede (US • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        NeuralVoiceProfile("af_bella", "Bella (US • F • Warm)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        NeuralVoiceProfile("af_jessica", "Jessica (US • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        NeuralVoiceProfile("af_kore", "Kore (US • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        NeuralVoiceProfile("af_nicole", "Nicole (US • F • Soft)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        NeuralVoiceProfile("af_nova", "Nova (US • F • Crisp)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        NeuralVoiceProfile("af_river", "River (US • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        NeuralVoiceProfile("af_sarah", "Sarah (US • F • Clear)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        NeuralVoiceProfile("af_sky", "Sky (US • F • Bright)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "F", "US"),
        // American English — Male (9)
        NeuralVoiceProfile("am_adam", "Adam (US • M • Deep)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "M", "US"),
        NeuralVoiceProfile("am_echo", "Echo (US • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "M", "US"),
        NeuralVoiceProfile("am_eric", "Eric (US • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "M", "US"),
        NeuralVoiceProfile("am_fenrir", "Fenrir (US • M • Bold)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "M", "US"),
        NeuralVoiceProfile("am_liam", "Liam (US • M • Smooth)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "M", "US"),
        NeuralVoiceProfile("am_michael", "Michael (US • M • Studio)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "M", "US"),
        NeuralVoiceProfile("am_onyx", "Onyx (US • M • Rich)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "M", "US"),
        NeuralVoiceProfile("am_puck", "Puck (US • M • Lively)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "M", "US"),
        NeuralVoiceProfile("am_santa", "Santa (US • M • Warm)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-US", "M", "US"),
        // British English — Female (4)
        NeuralVoiceProfile("bf_alice", "Alice (UK • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-GB", "F", "UK"),
        NeuralVoiceProfile("bf_emma", "Emma (UK • F • Classic)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-GB", "F", "UK"),
        NeuralVoiceProfile("bf_isabella", "Isabella (UK • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-GB", "F", "UK"),
        NeuralVoiceProfile("bf_lily", "Lily (UK • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-GB", "F", "UK"),
        // British English — Male (4)
        NeuralVoiceProfile("bm_daniel", "Daniel (UK • M • Jarvis)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-GB", "M", "UK"),
        NeuralVoiceProfile("bm_fable", "Fable (UK • M • Narrator)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-GB", "M", "UK"),
        NeuralVoiceProfile("bm_george", "George (UK • M • Studio)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-GB", "M", "UK"),
        NeuralVoiceProfile("bm_lewis", "Lewis (UK • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "en-GB", "M", "UK"),
        // Japanese (5)
        NeuralVoiceProfile("jf_alpha", "Alpha (JP • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "ja-JP", "F", "JP"),
        NeuralVoiceProfile("jf_gongitsune", "Gongitsune (JP • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "ja-JP", "F", "JP"),
        NeuralVoiceProfile("jf_nezumi", "Nezumi (JP • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "ja-JP", "F", "JP"),
        NeuralVoiceProfile("jf_tebukuro", "Tebukuro (JP • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "ja-JP", "F", "JP"),
        NeuralVoiceProfile("jm_kumo", "Kumo (JP • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "ja-JP", "M", "JP"),
        // Mandarin Chinese (8)
        NeuralVoiceProfile("zf_xiaobei", "Xiaobei (ZH • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "zh-CN", "F", "ZH"),
        NeuralVoiceProfile("zf_xiaoni", "Xiaoni (ZH • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "zh-CN", "F", "ZH"),
        NeuralVoiceProfile("zf_xiaoxiao", "Xiaoxiao (ZH • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "zh-CN", "F", "ZH"),
        NeuralVoiceProfile("zf_xiaoyi", "Xiaoyi (ZH • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "zh-CN", "F", "ZH"),
        NeuralVoiceProfile("zm_yunjian", "Yunjian (ZH • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "zh-CN", "M", "ZH"),
        NeuralVoiceProfile("zm_yunxi", "Yunxi (ZH • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "zh-CN", "M", "ZH"),
        NeuralVoiceProfile("zm_yunxia", "Yunxia (ZH • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "zh-CN", "M", "ZH"),
        NeuralVoiceProfile("zm_yunyang", "Yunyang (ZH • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "zh-CN", "M", "ZH"),
        // Spanish (3)
        NeuralVoiceProfile("ef_dora", "Dora (ES • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "es-ES", "F", "ES"),
        NeuralVoiceProfile("em_alex", "Alex (ES • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "es-ES", "M", "ES"),
        NeuralVoiceProfile("em_santa", "Santa (ES • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "es-ES", "M", "ES"),
        // French (1)
        NeuralVoiceProfile("ff_siwis", "Siwis (FR • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "fr-FR", "F", "FR"),
        // Hindi (4)
        NeuralVoiceProfile("hf_alpha", "Alpha (HI • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "hi-IN", "F", "IN"),
        NeuralVoiceProfile("hf_beta", "Beta (HI • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "hi-IN", "F", "IN"),
        NeuralVoiceProfile("hm_omega", "Omega (HI • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "hi-IN", "M", "IN"),
        NeuralVoiceProfile("hm_psi", "Psi (HI • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "hi-IN", "M", "IN"),
        // Italian (2)
        NeuralVoiceProfile("if_sara", "Sara (IT • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "it-IT", "F", "IT"),
        NeuralVoiceProfile("im_nicola", "Nicola (IT • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "it-IT", "M", "IT"),
        // Portuguese (3)
        NeuralVoiceProfile("pf_dora", "Dora (PT • F)", HumanNeuralEngine.KOKORO_82M_STUDIO, "pt-BR", "F", "PT"),
        NeuralVoiceProfile("pm_alex", "Alex (PT • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "pt-BR", "M", "PT"),
        NeuralVoiceProfile("pm_santa", "Santa (PT • M)", HumanNeuralEngine.KOKORO_82M_STUDIO, "pt-BR", "M", "PT")
    )

    /** Free Instant Cloud Neural MP3 voices across English accents & world languages. */
    val instantCloudMp3AllVoices: List<NeuralVoiceProfile> = listOf(
        NeuralVoiceProfile("mp3:en-US", "Cloud Neural US English", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-US", "N", "US"),
        NeuralVoiceProfile("mp3:en-GB", "Cloud Neural UK English", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-GB", "N", "UK"),
        NeuralVoiceProfile("mp3:en-AU", "Cloud Neural Australian", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-AU", "N", "AU"),
        NeuralVoiceProfile("mp3:en-CA", "Cloud Neural Canadian", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-CA", "N", "CA"),
        NeuralVoiceProfile("mp3:en-IN", "Cloud Neural Indian English", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-IN", "N", "IN"),
        NeuralVoiceProfile("mp3:en-IE", "Cloud Neural Irish English", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-IE", "N", "IE"),
        NeuralVoiceProfile("mp3:en-NZ", "Cloud Neural NZ English", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-NZ", "N", "NZ"),
        NeuralVoiceProfile("mp3:en-ZA", "Cloud Neural South Africa", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-ZA", "N", "ZA"),
        NeuralVoiceProfile("mp3:en-KE", "Cloud Neural Kenyan English", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-KE", "N", "KE"),
        NeuralVoiceProfile("mp3:en-NG", "Cloud Neural Nigerian English", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-NG", "N", "NG"),
        NeuralVoiceProfile("mp3:en-SG", "Cloud Neural Singaporean", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-SG", "N", "SG"),
        NeuralVoiceProfile("mp3:en-PH", "Cloud Neural Philippine", HumanNeuralEngine.INSTANT_CLOUD_MP3, "en-PH", "N", "PH"),
        NeuralVoiceProfile("mp3:sw", "Cloud Neural Swahili", HumanNeuralEngine.INSTANT_CLOUD_MP3, "sw", "N", "KE"),
        NeuralVoiceProfile("mp3:es", "Cloud Neural Spanish", HumanNeuralEngine.INSTANT_CLOUD_MP3, "es", "N", "ES"),
        NeuralVoiceProfile("mp3:es-MX", "Cloud Neural Mexican Spanish", HumanNeuralEngine.INSTANT_CLOUD_MP3, "es-MX", "N", "MX"),
        NeuralVoiceProfile("mp3:fr", "Cloud Neural French", HumanNeuralEngine.INSTANT_CLOUD_MP3, "fr", "N", "FR"),
        NeuralVoiceProfile("mp3:de", "Cloud Neural German", HumanNeuralEngine.INSTANT_CLOUD_MP3, "de", "N", "DE"),
        NeuralVoiceProfile("mp3:it", "Cloud Neural Italian", HumanNeuralEngine.INSTANT_CLOUD_MP3, "it", "N", "IT"),
        NeuralVoiceProfile("mp3:pt-BR", "Cloud Neural Portuguese (BR)", HumanNeuralEngine.INSTANT_CLOUD_MP3, "pt-BR", "N", "BR"),
        NeuralVoiceProfile("mp3:pt-PT", "Cloud Neural Portuguese (PT)", HumanNeuralEngine.INSTANT_CLOUD_MP3, "pt-PT", "N", "PT"),
        NeuralVoiceProfile("mp3:hi", "Cloud Neural Hindi", HumanNeuralEngine.INSTANT_CLOUD_MP3, "hi", "N", "IN"),
        NeuralVoiceProfile("mp3:ar", "Cloud Neural Arabic", HumanNeuralEngine.INSTANT_CLOUD_MP3, "ar", "N", "AR"),
        NeuralVoiceProfile("mp3:ja", "Cloud Neural Japanese", HumanNeuralEngine.INSTANT_CLOUD_MP3, "ja", "N", "JP"),
        NeuralVoiceProfile("mp3:ko", "Cloud Neural Korean", HumanNeuralEngine.INSTANT_CLOUD_MP3, "ko", "N", "KR"),
        NeuralVoiceProfile("mp3:zh-CN", "Cloud Neural Mandarin (CN)", HumanNeuralEngine.INSTANT_CLOUD_MP3, "zh-CN", "N", "CN"),
        NeuralVoiceProfile("mp3:zh-TW", "Cloud Neural Mandarin (TW)", HumanNeuralEngine.INSTANT_CLOUD_MP3, "zh-TW", "N", "TW"),
        NeuralVoiceProfile("mp3:ru", "Cloud Neural Russian", HumanNeuralEngine.INSTANT_CLOUD_MP3, "ru", "N", "RU"),
        NeuralVoiceProfile("mp3:tr", "Cloud Neural Turkish", HumanNeuralEngine.INSTANT_CLOUD_MP3, "tr", "N", "TR"),
        NeuralVoiceProfile("mp3:nl", "Cloud Neural Dutch", HumanNeuralEngine.INSTANT_CLOUD_MP3, "nl", "N", "NL"),
        NeuralVoiceProfile("mp3:pl", "Cloud Neural Polish", HumanNeuralEngine.INSTANT_CLOUD_MP3, "pl", "N", "PL"),
        NeuralVoiceProfile("mp3:vi", "Cloud Neural Vietnamese", HumanNeuralEngine.INSTANT_CLOUD_MP3, "vi", "N", "VN"),
        NeuralVoiceProfile("mp3:id", "Cloud Neural Indonesian", HumanNeuralEngine.INSTANT_CLOUD_MP3, "id", "N", "ID"),
        NeuralVoiceProfile("mp3:th", "Cloud Neural Thai", HumanNeuralEngine.INSTANT_CLOUD_MP3, "th", "N", "TH"),
        NeuralVoiceProfile("mp3:uk", "Cloud Neural Ukrainian", HumanNeuralEngine.INSTANT_CLOUD_MP3, "uk", "N", "UA"),
        NeuralVoiceProfile("mp3:sv", "Cloud Neural Swedish", HumanNeuralEngine.INSTANT_CLOUD_MP3, "sv", "N", "SE"),
        NeuralVoiceProfile("mp3:no", "Cloud Neural Norwegian", HumanNeuralEngine.INSTANT_CLOUD_MP3, "no", "N", "NO"),
        NeuralVoiceProfile("mp3:da", "Cloud Neural Danish", HumanNeuralEngine.INSTANT_CLOUD_MP3, "da", "N", "DK"),
        NeuralVoiceProfile("mp3:fi", "Cloud Neural Finnish", HumanNeuralEngine.INSTANT_CLOUD_MP3, "fi", "N", "FI")
    )

    val magpieProfiles: List<NeuralVoiceProfile> = VoicePersonality.entries.map { vp ->
        NeuralVoiceProfile(
            id = "magpie:${vp.name}",
            displayName = vp.label,
            engine = HumanNeuralEngine.NVIDIA_MAGPIE,
            languageTag = "en-US",
            gender = if (vp.name.contains("ARIA") || vp.name.contains("SOFIA") || vp.name.contains("MIA") || vp == VoicePersonality.CALM_MENTOR) "F" else "M",
            region = "US"
        )
    }

    val allFreeHumanVoices: List<NeuralVoiceProfile> =
        magpieProfiles + kokoro82mAllVoices + instantCloudMp3AllVoices

    fun findProfile(voiceId: String?): NeuralVoiceProfile? {
        if (voiceId.isNullOrBlank()) return null
        return allFreeHumanVoices.firstOrNull { it.id.equals(voiceId, ignoreCase = true) }
    }

    fun isKokoroVoice(voiceId: String?): Boolean =
        kokoro82mAllVoices.any { it.id.equals(voiceId, ignoreCase = true) }

    fun isCloudMp3Voice(voiceId: String?): Boolean =
        !voiceId.isNullOrBlank() && voiceId.startsWith("mp3:", ignoreCase = true)

    fun toInstalledVoiceOptions(): List<InstalledVoiceOption> =
        (kokoro82mAllVoices + instantCloudMp3AllVoices).map { vp ->
            InstalledVoiceOption(
                id = vp.id,
                displayName = vp.displayName,
                localeTag = vp.languageTag,
                isNetwork = true,
                qualityScore = if (vp.engine == HumanNeuralEngine.KOKORO_82M_STUDIO) 980 else 900,
                badge = if (vp.engine == HumanNeuralEngine.KOKORO_82M_STUDIO) "KOKORO-82M" else "NEURAL MP3"
            )
        }

    fun resolveCloudMp3Lang(voiceId: String?, fallbackLocaleTag: String = "en-US"): String {
        val profile = findProfile(voiceId)
        if (profile != null) {
            return profile.languageTag.ifBlank { fallbackLocaleTag }
        }
        return if (!voiceId.isNullOrBlank() && voiceId.startsWith("mp3:")) {
            voiceId.removePrefix("mp3:").ifBlank { fallbackLocaleTag }
        } else {
            fallbackLocaleTag
        }
    }

    /**
     * Automated sentence chunker for Instant Cloud Neural MP3 & Kokoro-82M.
     * Keeps the first chunk compact (<= 90 chars) for rapid time-to-first-audio,
     * and every subsequent chunk <= [maxChars] without ever chopping mid-word.
     */
    fun chunkTextForNeuralMp3(
        text: String,
        maxChars: Int = 175,
        firstChunkMaxChars: Int = 90
    ): List<String> {
        val cleaned = text.replace(Regex("\\s+"), " ").trim()
        if (cleaned.isBlank()) return emptyList()

        val sentenceSplit = cleaned.split(Regex("(?<=[.!?\\n])\\s+")).map { it.trim() }.filter { it.isNotBlank() }
        val result = mutableListOf<String>()

        for (sentence in sentenceSplit) {
            val limit = if (result.isEmpty()) firstChunkMaxChars else maxChars
            if (sentence.length <= limit) {
                result += sentence
            } else {
                result += splitLongClause(sentence, firstLimit = limit, nextLimit = maxChars)
            }
        }
        return result.filter { it.isNotBlank() }
    }

    private fun splitLongClause(sentence: String, firstLimit: Int, nextLimit: Int): List<String> {
        val out = mutableListOf<String>()
        var remaining = sentence.trim()
        while (remaining.isNotEmpty()) {
            val limit = if (out.isEmpty()) firstLimit else nextLimit
            if (remaining.length <= limit) {
                out += remaining
                break
            }
            val window = remaining.substring(0, limit)
            val breakIdx = listOf(
                window.lastIndexOf("; "),
                window.lastIndexOf(", "),
                window.lastIndexOf(": "),
                window.lastIndexOf(" — "),
                window.lastIndexOf(" - "),
                window.lastIndexOf(' ')
            ).firstOrNull { it >= (limit / 3) } ?: limit
            val chunk = remaining.substring(0, breakIdx).trim().trimEnd(',', ';')
            if (chunk.isNotBlank()) out += chunk
            remaining = remaining.substring(breakIdx).trim().trimStart(',', ';', ' ')
        }
        return out
    }
}

/**
 * Zero-robotic-voice synthesizer & disk-cached MP3 player for:
 * - Kokoro-82M Studio (OpenAI-compatible /v1/audio/speech endpoint when configured/reachable)
 * - Instant Cloud Neural MP3 (free automated chunked MP3 backup + offline LRU cache)
 */
class NeuralMp3Synthesizer(
    context: Context,
    private val httpClient: OkHttpClient
) {
    private val cacheDir: File = File(context.cacheDir, "zyrax_neural_mp3_cache").apply { mkdirs() }

    @Volatile
    var kokoroEndpointUrl: String = ""

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    fun stopPlayback() {
        val mp = activeMediaPlayer
        activeMediaPlayer = null
        if (mp != null) {
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
    }

    /**
     * Synthesizes a single sentence chunk using Kokoro-82M Studio (if selected & endpoint configured),
     * otherwise Instant Cloud Neural MP3 (100% free, zero API key). Always checks local LRU disk cache
     * first so repeated & offline clips play instantaneously.
     */
    suspend fun fetchChunkMp3File(
        chunkText: String,
        voiceId: String,
        languageTag: String,
        isOnline: Boolean,
        speed: Float = 1.0f
    ): File? = withContext(Dispatchers.IO) {
        val clean = chunkText.trim()
        if (clean.isBlank()) return@withContext null

        val normalizedLang = NeuralVoiceCatalog.resolveCloudMp3Lang(voiceId, languageTag)
        val cacheFile = cacheFileFor(voiceId, normalizedLang, clean)
        if (cacheFile.exists() && cacheFile.length() > 256L) {
            runCatching { cacheFile.setLastModified(System.currentTimeMillis()) }
            return@withContext cacheFile
        }
        if (!isOnline) {
            // Check language-only cached fallback for offline replay
            val genericFallback = cacheFileFor("mp3:$normalizedLang", normalizedLang, clean)
            return@withContext genericFallback.takeIf { it.exists() && it.length() > 256L }
        }

        // 1. Try Kokoro-82M Studio endpoint if user selected a Kokoro voice and endpoint is set
        if (NeuralVoiceCatalog.isKokoroVoice(voiceId) && kokoroEndpointUrl.isNotBlank()) {
            val kokoroBytes = downloadKokoroMp3(clean, voiceId, speed)
            if (kokoroBytes != null && kokoroBytes.size > 256) {
                return@withContext writeCacheFile(cacheFile, kokoroBytes)
            }
        }

        // 2. Instant Cloud Neural MP3 backup (100% free, zero key, chunked <= 180 chars)
        val mp3Bytes = downloadInstantCloudMp3(clean, normalizedLang)
        if (mp3Bytes != null && mp3Bytes.size > 256) {
            return@withContext writeCacheFile(cacheFile, mp3Bytes)
        }
        null
    }

    private fun downloadKokoroMp3(text: String, voiceId: String, speed: Float): ByteArray? {
        val baseUrl = kokoroEndpointUrl.trim().trimEnd('/')
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) return null
        val endpoint = if (baseUrl.endsWith("/audio/speech")) baseUrl else "$baseUrl/v1/audio/speech"
        val json = JSONObject().apply {
            put("model", "kokoro")
            put("input", text)
            put("voice", voiceId)
            put("response_format", "mp3")
            put("speed", speed.coerceIn(0.6f, 1.8f).toDouble())
        }
        val req = Request.Builder()
            .url(endpoint)
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.bytes()
            }
        }.getOrNull()
    }

    private fun downloadInstantCloudMp3(text: String, langTag: String): ByteArray? {
        val encoded = runCatching { URLEncoder.encode(text.take(195), "UTF-8") }.getOrNull() ?: return null
        val tl = langTag.trim().ifBlank { "en-US" }
        val url = "https://translate.googleapis.com/translate_tts?ie=UTF-8&client=tw-ob&tl=$tl&q=$encoded"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .get()
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val ct = resp.header("Content-Type").orEmpty().lowercase(Locale.US)
                if (!resp.isSuccessful || (ct.isNotBlank() && !ct.contains("audio") && !ct.contains("octet-stream"))) {
                    null
                } else {
                    resp.body?.bytes()
                }
            }
        }.getOrNull()
    }

    suspend fun playMp3FileSuspend(
        file: File,
        playbackRate: Float = 1.0f,
        onStart: () -> Unit = {},
        isStillValid: () -> Boolean
    ): Boolean = suspendCancellableCoroutine { cont ->
        if (!file.exists() || !isStillValid()) {
            cont.resume(false)
            return@suspendCancellableCoroutine
        }
        val mp = MediaPlayer()
        activeMediaPlayer = mp
        var finished = false
        fun finish(ok: Boolean) {
            if (finished) return
            finished = true
            if (activeMediaPlayer === mp) activeMediaPlayer = null
            runCatching { mp.release() }
            if (cont.isActive) cont.resume(ok)
        }
        cont.invokeOnCancellation {
            runCatching { if (mp.isPlaying) mp.stop() }
            finish(false)
        }
        runCatching {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.setOnPreparedListener { player ->
                if (!isStillValid()) {
                    finish(false)
                    return@setOnPreparedListener
                }
                runCatching {
                    val params = player.playbackParams
                    params.speed = playbackRate.coerceIn(0.75f, 1.45f)
                    player.playbackParams = params
                }
                onStart()
                runCatching { player.start() }.onFailure { finish(false) }
            }
            mp.setOnCompletionListener { finish(true) }
            mp.setOnErrorListener { _, _, _ ->
                finish(false)
                true
            }
            mp.prepareAsync()
        }.onFailure { finish(false) }
    }

    private fun cacheFileFor(voiceId: String, lang: String, text: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$voiceId|$lang|$text".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(28)
        return File(cacheDir, "$digest.mp3")
    }

    private fun writeCacheFile(target: File, bytes: ByteArray): File {
        runCatching {
            target.writeBytes(bytes)
            pruneCacheIfNeeded()
        }
        return target
    }

    private fun pruneCacheIfNeeded(maxBytes: Long = 30L * 1024L * 1024L) {
        val files = cacheDir.listFiles()?.toList().orEmpty()
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= (maxBytes * 3L / 4L)) break
            val len = f.length()
            if (runCatching { f.delete() }.getOrDefault(false)) total -= len
        }
    }
}
