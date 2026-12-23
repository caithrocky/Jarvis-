package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import com.example.domain.model.VoicePersonality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.roundToInt

enum class HumanNeuralEngine(val label: String) {
    NVIDIA_MAGPIE("NVIDIA Magpie TTS"),
    EDGE_NEURAL("Edge Neural (Free)"),
    KOKORO_82M_STUDIO("Kokoro-82M Studio")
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

sealed class NeuralSynthOutcome {
    data class Success(val mp3File: File) : NeuralSynthOutcome()
    data class Error(val message: String) : NeuralSynthOutcome()
}

/**
 * 100% genuine human neural voice catalog — ZERO robotic Android TTS and ZERO disguised Google Translate voices:
 * 1. NVIDIA Magpie TTS Multilingual voices (10 studio profiles, uses NVIDIA NIM key)
 * 2. Microsoft Edge Read-Aloud Neural voices (44 genuinely distinct, 100% free, zero-key human voices)
 * 3. ALL 54 official Kokoro-82M v1.0 Studio free voices (connects to real Kokoro-FastAPI server URL — never faked!)
 */
object NeuralVoiceCatalog {

    const val DEFAULT_FREE_VOICE_ID = "edge:en-GB-RyanNeural"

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

    /** 44 genuinely distinct, 100% free, zero-key Microsoft Edge Neural voices (real studio prosody). */
    val edgeNeuralAllVoices: List<NeuralVoiceProfile> = listOf(
        // British English (Jarvis-style & studio)
        NeuralVoiceProfile("edge:en-GB-RyanNeural", "Ryan (UK • M • Jarvis)", HumanNeuralEngine.EDGE_NEURAL, "en-GB", "M", "UK"),
        NeuralVoiceProfile("edge:en-GB-ThomasNeural", "Thomas (UK • M • Calm)", HumanNeuralEngine.EDGE_NEURAL, "en-GB", "M", "UK"),
        NeuralVoiceProfile("edge:en-GB-SoniaNeural", "Sonia (UK • F • Studio)", HumanNeuralEngine.EDGE_NEURAL, "en-GB", "F", "UK"),
        NeuralVoiceProfile("edge:en-GB-LibbyNeural", "Libby (UK • F • Warm)", HumanNeuralEngine.EDGE_NEURAL, "en-GB", "F", "UK"),
        NeuralVoiceProfile("edge:en-GB-MaisieNeural", "Maisie (UK • F • Bright)", HumanNeuralEngine.EDGE_NEURAL, "en-GB", "F", "UK"),
        // American English (Multilingual HD & classic neural)
        NeuralVoiceProfile("edge:en-US-AndrewMultilingualNeural", "Andrew HD (US • M • Natural)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "M", "US"),
        NeuralVoiceProfile("edge:en-US-AvaMultilingualNeural", "Ava HD (US • F • Warm)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "F", "US"),
        NeuralVoiceProfile("edge:en-US-BrianMultilingualNeural", "Brian HD (US • M • Deep)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "M", "US"),
        NeuralVoiceProfile("edge:en-US-EmmaMultilingualNeural", "Emma HD (US • F • Crisp)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "F", "US"),
        NeuralVoiceProfile("edge:en-US-AriaNeural", "Aria (US • F • Expressive)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "F", "US"),
        NeuralVoiceProfile("edge:en-US-GuyNeural", "Guy (US • M • Confident)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "M", "US"),
        NeuralVoiceProfile("edge:en-US-ChristopherNeural", "Christopher (US • M • Exec)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "M", "US"),
        NeuralVoiceProfile("edge:en-US-JennyNeural", "Jenny (US • F • Assistant)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "F", "US"),
        NeuralVoiceProfile("edge:en-US-EricNeural", "Eric (US • M • Smooth)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "M", "US"),
        NeuralVoiceProfile("edge:en-US-MichelleNeural", "Michelle (US • F • Soft)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "F", "US"),
        NeuralVoiceProfile("edge:en-US-RogerNeural", "Roger (US • M • Rich)", HumanNeuralEngine.EDGE_NEURAL, "en-US", "M", "US"),
        // African English & Swahili
        NeuralVoiceProfile("edge:en-KE-AsiliaNeural", "Asilia (KE • F)", HumanNeuralEngine.EDGE_NEURAL, "en-KE", "F", "KE"),
        NeuralVoiceProfile("edge:en-KE-ChilembaNeural", "Chilemba (KE • M)", HumanNeuralEngine.EDGE_NEURAL, "en-KE", "M", "KE"),
        NeuralVoiceProfile("edge:sw-KE-ZuriNeural", "Zuri (Swahili • F)", HumanNeuralEngine.EDGE_NEURAL, "sw-KE", "F", "KE"),
        NeuralVoiceProfile("edge:sw-KE-RafikiNeural", "Rafiki (Swahili • M)", HumanNeuralEngine.EDGE_NEURAL, "sw-KE", "M", "KE"),
        NeuralVoiceProfile("edge:en-NG-EzinneNeural", "Ezinne (NG • F)", HumanNeuralEngine.EDGE_NEURAL, "en-NG", "F", "NG"),
        NeuralVoiceProfile("edge:en-NG-AbeoNeural", "Abeo (NG • M)", HumanNeuralEngine.EDGE_NEURAL, "en-NG", "M", "NG"),
        NeuralVoiceProfile("edge:en-ZA-LeahNeural", "Leah (ZA • F)", HumanNeuralEngine.EDGE_NEURAL, "en-ZA", "F", "ZA"),
        NeuralVoiceProfile("edge:en-ZA-LukeNeural", "Luke (ZA • M)", HumanNeuralEngine.EDGE_NEURAL, "en-ZA", "M", "ZA"),
        // Global English
        NeuralVoiceProfile("edge:en-AU-NatashaNeural", "Natasha (AU • F)", HumanNeuralEngine.EDGE_NEURAL, "en-AU", "F", "AU"),
        NeuralVoiceProfile("edge:en-AU-WilliamNeural", "William (AU • M)", HumanNeuralEngine.EDGE_NEURAL, "en-AU", "M", "AU"),
        NeuralVoiceProfile("edge:en-CA-ClaraNeural", "Clara (CA • F)", HumanNeuralEngine.EDGE_NEURAL, "en-CA", "F", "CA"),
        NeuralVoiceProfile("edge:en-CA-LiamNeural", "Liam (CA • M)", HumanNeuralEngine.EDGE_NEURAL, "en-CA", "M", "CA"),
        NeuralVoiceProfile("edge:en-IE-EmilyNeural", "Emily (IE • F)", HumanNeuralEngine.EDGE_NEURAL, "en-IE", "F", "IE"),
        NeuralVoiceProfile("edge:en-IE-ConnorNeural", "Connor (IE • M)", HumanNeuralEngine.EDGE_NEURAL, "en-IE", "M", "IE"),
        NeuralVoiceProfile("edge:en-IN-NeerjaNeural", "Neerja (IN • F)", HumanNeuralEngine.EDGE_NEURAL, "en-IN", "F", "IN"),
        NeuralVoiceProfile("edge:en-IN-PrabhatNeural", "Prabhat (IN • M)", HumanNeuralEngine.EDGE_NEURAL, "en-IN", "M", "IN"),
        // World languages
        NeuralVoiceProfile("edge:es-ES-ElviraNeural", "Elvira (ES • F)", HumanNeuralEngine.EDGE_NEURAL, "es-ES", "F", "ES"),
        NeuralVoiceProfile("edge:es-MX-DaliaNeural", "Dalia (ES-MX • F)", HumanNeuralEngine.EDGE_NEURAL, "es-MX", "F", "MX"),
        NeuralVoiceProfile("edge:fr-FR-DeniseNeural", "Denise (FR • F)", HumanNeuralEngine.EDGE_NEURAL, "fr-FR", "F", "FR"),
        NeuralVoiceProfile("edge:de-DE-KatjaNeural", "Katja (DE • F)", HumanNeuralEngine.EDGE_NEURAL, "de-DE", "F", "DE"),
        NeuralVoiceProfile("edge:it-IT-ElsaNeural", "Elsa (IT • F)", HumanNeuralEngine.EDGE_NEURAL, "it-IT", "F", "IT"),
        NeuralVoiceProfile("edge:pt-BR-FranciscaNeural", "Francisca (PT-BR • F)", HumanNeuralEngine.EDGE_NEURAL, "pt-BR", "F", "BR"),
        NeuralVoiceProfile("edge:hi-IN-SwaraNeural", "Swara (HI • F)", HumanNeuralEngine.EDGE_NEURAL, "hi-IN", "F", "IN"),
        NeuralVoiceProfile("edge:ar-EG-SalmaNeural", "Salma (AR • F)", HumanNeuralEngine.EDGE_NEURAL, "ar-EG", "F", "AR"),
        NeuralVoiceProfile("edge:ja-JP-NanamiNeural", "Nanami (JP • F)", HumanNeuralEngine.EDGE_NEURAL, "ja-JP", "F", "JP"),
        NeuralVoiceProfile("edge:ko-KR-SunHiNeural", "SunHi (KR • F)", HumanNeuralEngine.EDGE_NEURAL, "ko-KR", "F", "KR"),
        NeuralVoiceProfile("edge:zh-CN-XiaoxiaoNeural", "Xiaoxiao (ZH • F)", HumanNeuralEngine.EDGE_NEURAL, "zh-CN", "F", "CN"),
        NeuralVoiceProfile("edge:ru-RU-SvetlanaNeural", "Svetlana (RU • F)", HumanNeuralEngine.EDGE_NEURAL, "ru-RU", "F", "RU")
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
        magpieProfiles + edgeNeuralAllVoices + kokoro82mAllVoices

    fun findProfile(voiceId: String?): NeuralVoiceProfile? {
        if (voiceId.isNullOrBlank()) return null
        return allFreeHumanVoices.firstOrNull { it.id.equals(voiceId, ignoreCase = true) }
    }

    fun isKokoroVoice(voiceId: String?): Boolean =
        kokoro82mAllVoices.any { it.id.equals(voiceId, ignoreCase = true) }

    fun isEdgeVoice(voiceId: String?): Boolean =
        !voiceId.isNullOrBlank() && voiceId.startsWith("edge:", ignoreCase = true)

    fun edgeShortName(voiceId: String?, fallbackLocaleTag: String = "en-GB"): String {
        if (!voiceId.isNullOrBlank() && voiceId.startsWith("edge:", ignoreCase = true)) {
            return voiceId.substring(5).trim()
        }
        val tag = fallbackLocaleTag.lowercase(Locale.US)
        val match = edgeNeuralAllVoices.firstOrNull { it.languageTag.equals(tag, ignoreCase = true) }
            ?: edgeNeuralAllVoices.firstOrNull { tag.startsWith(it.languageTag.substringBefore("-").lowercase(Locale.US)) }
        return match?.id?.removePrefix("edge:") ?: "en-GB-RyanNeural"
    }

    fun toInstalledVoiceOptions(): List<InstalledVoiceOption> =
        (edgeNeuralAllVoices + kokoro82mAllVoices).map { vp ->
            InstalledVoiceOption(
                id = vp.id,
                displayName = vp.displayName,
                localeTag = vp.languageTag,
                isNetwork = true,
                qualityScore = if (vp.engine == HumanNeuralEngine.EDGE_NEURAL) 960 else 980,
                badge = if (vp.engine == HumanNeuralEngine.EDGE_NEURAL) "EDGE NEURAL" else "KOKORO-82M"
            )
        }

    fun resolveVoiceLocale(voiceId: String?, fallbackLocaleTag: String = "en-GB"): String {
        val profile = findProfile(voiceId)
        return profile?.languageTag?.ifBlank { fallbackLocaleTag } ?: fallbackLocaleTag
    }

    /**
     * Generates Microsoft Edge Read-Aloud Sec-MS-GEC token (SHA-256 of rounded 5-min Windows epoch ticks + token).
     */
    fun generateSecMsGec(unixSeconds: Long = System.currentTimeMillis() / 1000L): String {
        val winEpochOffset = 11644473600L
        var ticksSeconds = unixSeconds + winEpochOffset
        ticksSeconds -= (ticksSeconds % 300L)
        val ticks100ns = ticksSeconds * 10_000_000L
        val payload = "${ticks100ns}$EDGE_TRUSTED_CLIENT_TOKEN"
        return MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(Charsets.US_ASCII))
            .joinToString("") { "%02X".format(it) }
    }

    fun escapeSsmlText(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    /**
     * Automated sentence chunker for fast time-to-first-audio across Edge Neural & Kokoro-82M.
     */
    fun chunkTextForNeuralMp3(
        text: String,
        maxChars: Int = 185,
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

    const val EDGE_TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    const val EDGE_CHROMIUM_FULL_VERSION = "143.0.3650.75"
    val EDGE_CHROMIUM_MAJOR_VERSION: String = EDGE_CHROMIUM_FULL_VERSION.substringBefore(".")
    const val EDGE_SEC_MS_GEC_VERSION = "2-$EDGE_CHROMIUM_FULL_VERSION"
    const val EDGE_SEC_MS_GEC_VERSION_FALLBACK = "1-$EDGE_CHROMIUM_FULL_VERSION"

    /**
     * Exact timestamp format expected by Microsoft Edge Read-Aloud WebSocket frames (no trailing 'Z').
     */
    fun formatEdgeTimestamp(date: Date = Date()): String =
        SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(date)

    fun buildEdgeConfigFrame(timestamp: String): String =
        "X-Timestamp:$timestamp\r\n" +
            "Content-Type:application/json; charset=utf-8\r\n" +
            "Path:speech.config\r\n\r\n" +
            """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""

    fun buildEdgeSsmlFrame(
        reqId: String,
        timestamp: String,
        voiceShortName: String,
        rateAttr: String,
        pitchAttr: String,
        escapedText: String
    ): String {
        val lang = voiceShortName.split("-").take(2).joinToString("-").ifBlank { "en-GB" }
        val ssmlBody = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='$lang'>" +
            "<voice name='$voiceShortName'>" +
            "<prosody pitch='$pitchAttr' rate='$rateAttr' volume='+0%'>$escapedText</prosody>" +
            "</voice></speak>"
        return "X-RequestId:$reqId\r\n" +
            "Content-Type:application/ssml+xml\r\n" +
            "X-Timestamp:$timestamp\r\n" +
            "Path:ssml\r\n\r\n$ssmlBody"
    }

    fun parseHttpDateEpochSeconds(dateHeader: String?): Long? {
        val raw = dateHeader?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss 'GMT'"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("GMT") }
                    .parse(raw)
            }.getOrNull()
            if (parsed != null) return parsed.time / 1000L
        }
        return null
    }
}

private data class EdgeSynthResult(
    val bytes: ByteArray?,
    val httpCode: Int? = null,
    val dateHeader: String? = null,
    val error: String? = null
)

/**
 * Genuine human neural TTS synthesizer & 30 MB LRU MP3 disk cache.
 * Supports:
 * - Microsoft Edge Read-Aloud Neural TTS (WebSocket, 100% free, zero API key, 44 distinct voices)
 * - Kokoro-82M Studio (real OpenAI-compatible /v1/audio/speech endpoint — NEVER faked with a robotic fallback!)
 */
class NeuralMp3Synthesizer(
    context: Context,
    private val httpClient: OkHttpClient
) {
    private val cacheDir: File = File(context.cacheDir, "zyrax_neural_mp3_cache").apply { mkdirs() }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wsClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(0L, TimeUnit.MILLISECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var clockSkewSeconds: Long = 0L

    @Volatile
    var kokoroEndpointUrl: String = ""

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    fun stopPlayback() {
        runOnMain {
            val mp = activeMediaPlayer
            activeMediaPlayer = null
            if (mp != null) {
                runCatching { if (mp.isPlaying) mp.stop() }
                runCatching { mp.release() }
            }
        }
    }

    suspend fun testKokoroServer(endpointUrl: String, voiceId: String = "af_heart"): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val cleanUrl = endpointUrl.trim().trimEnd('/')
            if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
                return@withContext false to "Enter a valid http:// or https:// Kokoro-82M server URL."
            }
            val bytes = downloadKokoroMp3("Systems online.", voiceId, 1.0f, cleanUrl)
            if (bytes != null && bytes.size > 256) {
                true to "Kokoro-82M connected! Real audio received (${bytes.size / 1024} KB)."
            } else {
                false to "Could not reach Kokoro-82M /v1/audio/speech at $cleanUrl"
            }
        }

    suspend fun fetchChunkMp3Outcome(
        chunkText: String,
        voiceId: String,
        languageTag: String,
        isOnline: Boolean,
        speed: Float = 1.0f,
        pitchPercent: Int = 0
    ): NeuralSynthOutcome = withContext(Dispatchers.IO) {
        val clean = chunkText.trim()
        if (clean.isBlank()) return@withContext NeuralSynthOutcome.Error("Nothing to speak.")

        val resolvedVoiceId = voiceId.ifBlank { NeuralVoiceCatalog.DEFAULT_FREE_VOICE_ID }
        val normalizedLang = NeuralVoiceCatalog.resolveVoiceLocale(resolvedVoiceId, languageTag)
        val cacheKeyVoice = if (NeuralVoiceCatalog.isKokoroVoice(resolvedVoiceId)) {
            "$resolvedVoiceId@${kokoroEndpointUrl.trim()}"
        } else {
            resolvedVoiceId
        }
        val cacheFile = cacheFileFor(cacheKeyVoice, normalizedLang, clean)
        if (cacheFile.exists() && cacheFile.length() > 256L) {
            runCatching { cacheFile.setLastModified(System.currentTimeMillis()) }
            return@withContext NeuralSynthOutcome.Success(cacheFile)
        }

        if (!isOnline) {
            return@withContext NeuralSynthOutcome.Error("Offline — phrase not cached yet.")
        }

        // 1. Kokoro-82M Studio: ONLY call the real Kokoro server — NEVER disguise a robotic fallback as Kokoro!
        if (NeuralVoiceCatalog.isKokoroVoice(resolvedVoiceId)) {
            val server = kokoroEndpointUrl.trim()
            if (server.isBlank()) {
                return@withContext NeuralSynthOutcome.Error(
                    "Set your Kokoro-82M server URL in Settings, or pick a free Edge Neural voice."
                )
            }
            val kokoroBytes = downloadKokoroMp3(clean, resolvedVoiceId, speed, server)
            return@withContext if (kokoroBytes != null && kokoroBytes.size > 256) {
                NeuralSynthOutcome.Success(writeCacheFile(cacheFile, kokoroBytes))
            } else {
                NeuralSynthOutcome.Error("Kokoro-82M server unreachable at $server")
            }
        }

        // 2. Microsoft Edge Read-Aloud Neural TTS (real human neural voices, zero key, zero Google Translate robot)
        val shortName = NeuralVoiceCatalog.edgeShortName(resolvedVoiceId, normalizedLang)
        var result = synthesizeEdgeNeuralMp3(
            text = clean,
            voiceShortName = shortName,
            speed = speed,
            pitchPercent = pitchPercent,
            gecVersion = NeuralVoiceCatalog.EDGE_SEC_MS_GEC_VERSION
        )
        if (result.bytes == null && result.httpCode == 403) {
            val serverEpoch = NeuralVoiceCatalog.parseHttpDateEpochSeconds(result.dateHeader)
            if (serverEpoch != null) {
                val localEpoch = System.currentTimeMillis() / 1000L
                val newSkew = serverEpoch - localEpoch
                if (kotlin.math.abs(newSkew - clockSkewSeconds) >= 30L) {
                    clockSkewSeconds = newSkew
                    result = synthesizeEdgeNeuralMp3(
                        text = clean,
                        voiceShortName = shortName,
                        speed = speed,
                        pitchPercent = pitchPercent,
                        gecVersion = NeuralVoiceCatalog.EDGE_SEC_MS_GEC_VERSION
                    )
                }
            }
            if (result.bytes == null && result.httpCode == 403) {
                result = synthesizeEdgeNeuralMp3(
                    text = clean,
                    voiceShortName = shortName,
                    speed = speed,
                    pitchPercent = pitchPercent,
                    gecVersion = NeuralVoiceCatalog.EDGE_SEC_MS_GEC_VERSION_FALLBACK
                )
            }
        }

        val edgeBytes = result.bytes
        return@withContext if (edgeBytes != null && edgeBytes.size > 256) {
            NeuralSynthOutcome.Success(writeCacheFile(cacheFile, edgeBytes))
        } else {
            val reason = result.error
                ?: result.httpCode?.let { "Edge Neural error (HTTP $it)" }
                ?: "Edge Neural voice unavailable right now — check internet or try again."
            NeuralSynthOutcome.Error(reason)
        }
    }

    private fun downloadKokoroMp3(text: String, voiceId: String, speed: Float, baseEndpoint: String): ByteArray? {
        val baseUrl = baseEndpoint.trim().trimEnd('/')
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

    private suspend fun synthesizeEdgeNeuralMp3(
        text: String,
        voiceShortName: String,
        speed: Float,
        pitchPercent: Int,
        gecVersion: String
    ): EdgeSynthResult {
        val result = withTimeoutOrNull(14_000L) {
            suspendCancellableCoroutine { cont ->
                val connId = UUID.randomUUID().toString().replace("-", "")
                val reqId = UUID.randomUUID().toString().replace("-", "")
                val muid = UUID.randomUUID().toString().replace("-", "").uppercase(Locale.US)
                val adjustedEpoch = (System.currentTimeMillis() / 1000L) + clockSkewSeconds
                val gec = NeuralVoiceCatalog.generateSecMsGec(unixSeconds = adjustedEpoch)
                val wssUrl = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1" +
                    "?TrustedClientToken=${NeuralVoiceCatalog.EDGE_TRUSTED_CLIENT_TOKEN}" +
                    "&Sec-MS-GEC=$gec" +
                    "&Sec-MS-GEC-Version=$gecVersion" +
                    "&ConnectionId=$connId"

                val major = NeuralVoiceCatalog.EDGE_CHROMIUM_MAJOR_VERSION
                val request = Request.Builder()
                    .url(wssUrl)
                    .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                            "(KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36 Edg/$major.0.0.0"
                    )
                    .header("Cookie", "muid=$muid")
                    .header("Accept-Encoding", "gzip, deflate, br")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Pragma", "no-cache")
                    .header("Cache-Control", "no-cache")
                    .build()

                val audioOut = ByteArrayOutputStream()
                val finished = AtomicBoolean(false)
                var socketRef: WebSocket? = null

                fun finish(outcome: EdgeSynthResult) {
                    if (!finished.compareAndSet(false, true)) return
                    runCatching { socketRef?.close(1000, "done") }
                    if (cont.isActive) cont.resume(outcome)
                }

                cont.invokeOnCancellation {
                    finished.set(true)
                    runCatching { socketRef?.cancel() }
                }

                val ratePct = ((speed.coerceIn(0.65f, 1.55f) - 1.0f) * 100f).roundToInt()
                val rateAttr = if (ratePct >= 0) "+$ratePct%" else "$ratePct%"
                val pitchAttr = if (pitchPercent >= 0) "+${pitchPercent}Hz" else "${pitchPercent}Hz"
                val timestamp = NeuralVoiceCatalog.formatEdgeTimestamp(Date(adjustedEpoch * 1000L))
                val escaped = NeuralVoiceCatalog.escapeSsmlText(text)
                val configFrame = NeuralVoiceCatalog.buildEdgeConfigFrame(timestamp)
                val ssmlFrame = NeuralVoiceCatalog.buildEdgeSsmlFrame(
                    reqId = reqId,
                    timestamp = timestamp,
                    voiceShortName = voiceShortName,
                    rateAttr = rateAttr,
                    pitchAttr = pitchAttr,
                    escapedText = escaped
                )

                val ws = wsClient.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val sentConfig = webSocket.send(configFrame)
                        val sentSsml = webSocket.send(ssmlFrame)
                        if (!sentConfig || !sentSsml) {
                            finish(EdgeSynthResult(bytes = null, error = "Edge Neural failed to send speech request."))
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        val arr = bytes.toByteArray()
                        if (arr.size < 2) return
                        val headerLen = ((arr[0].toInt() and 0xFF) shl 8) or (arr[1].toInt() and 0xFF)
                        val audioStart = 2 + headerLen
                        if (audioStart < arr.size) {
                            val headerText = String(arr, 2, headerLen, Charsets.UTF_8)
                            if (headerText.contains("Path:audio")) {
                                synchronized(audioOut) {
                                    audioOut.write(arr, audioStart, arr.size - audioStart)
                                }
                            }
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        if (text.contains("Path:turn.end")) {
                            val collected = synchronized(audioOut) { audioOut.toByteArray() }
                            if (collected.size > 256) {
                                finish(EdgeSynthResult(bytes = collected))
                            } else {
                                finish(EdgeSynthResult(bytes = null, error = "Edge Neural returned empty audio."))
                            }
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val code = response?.code
                        val dateHeader = response?.header("Date")
                        val detail = when {
                            code == 403 -> "Edge Neural rejected request (HTTP 403)"
                            code != null -> "Edge Neural error (HTTP $code)"
                            !t.message.isNullOrBlank() -> "Edge Neural error: ${t.message?.take(80)}"
                            else -> "Edge Neural connection failed."
                        }
                        finish(EdgeSynthResult(bytes = null, httpCode = code, dateHeader = dateHeader, error = detail))
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        val collected = synchronized(audioOut) { audioOut.toByteArray() }
                        if (collected.size > 256) {
                            finish(EdgeSynthResult(bytes = collected))
                        } else {
                            val suffix = if (reason.isNotBlank()) ": $reason" else ""
                            finish(EdgeSynthResult(bytes = null, error = "Edge Neural closed stream (code $code)$suffix"))
                        }
                    }
                })
                socketRef = ws
            }
        }
        return result ?: EdgeSynthResult(bytes = null, error = "Edge Neural timeout — check internet connection.")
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
        val finished = AtomicBoolean(false)
        var playerRef: MediaPlayer? = null

        fun finish(ok: Boolean, deleteCorruptFile: Boolean = false) {
            if (!finished.compareAndSet(false, true)) return
            if (deleteCorruptFile) {
                runCatching { file.delete() }
            }
            runOnMain {
                val mp = playerRef
                playerRef = null
                if (mp != null) {
                    if (activeMediaPlayer === mp) activeMediaPlayer = null
                    runCatching { mp.release() }
                }
            }
            if (cont.isActive) cont.resume(ok)
        }

        cont.invokeOnCancellation {
            runOnMain {
                val mp = playerRef
                if (mp != null) {
                    runCatching { if (mp.isPlaying) mp.stop() }
                }
                finish(ok = false)
            }
        }

        runOnMain {
            if (finished.get() || !isStillValid()) {
                finish(ok = false)
                return@runOnMain
            }
            runCatching {
                val mp = MediaPlayer()
                playerRef = mp
                activeMediaPlayer = mp
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                mp.setDataSource(file.absolutePath)
                mp.setOnPreparedListener { player ->
                    if (finished.get() || !isStillValid()) {
                        finish(ok = false)
                        return@setOnPreparedListener
                    }
                    runCatching {
                        val params = player.playbackParams
                        params.speed = playbackRate.coerceIn(0.75f, 1.45f)
                        player.playbackParams = params
                    }
                    runCatching {
                        player.start()
                        onStart()
                    }.onFailure { finish(ok = false) }
                }
                mp.setOnCompletionListener { finish(ok = true) }
                mp.setOnErrorListener { _, _, _ ->
                    finish(ok = false, deleteCorruptFile = true)
                    true
                }
                mp.prepareAsync()
            }.onFailure { finish(ok = false, deleteCorruptFile = true) }
        }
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
