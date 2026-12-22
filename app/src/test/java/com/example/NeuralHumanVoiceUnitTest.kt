package com.example

import com.example.domain.model.VoicePersonality
import com.example.voice.HumanNeuralEngine
import com.example.voice.NeuralVoiceCatalog
import com.example.voice.SpeechHypothesisRanker
import com.example.voice.VoiceEngineCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NeuralHumanVoiceUnitTest {

    @Test
    fun kokoro82mCatalog_containsAll54OfficialFreeVoices() {
        val kokoro = NeuralVoiceCatalog.kokoro82mAllVoices
        assertEquals(54, kokoro.size)
        assertEquals(54, kokoro.map { it.id }.toSet().size)
        assertTrue(kokoro.all { it.isFree && it.engine == HumanNeuralEngine.KOKORO_82M_STUDIO })

        // Spot-check every language family is included (leave out none!)
        val ids = kokoro.map { it.id }.toSet()
        listOf(
            "af_heart", "af_bella", "af_sarah", "af_sky",
            "am_adam", "am_michael", "am_onyx", "am_santa",
            "bf_alice", "bf_emma", "bf_lily",
            "bm_daniel", "bm_george", "bm_lewis",
            "jf_alpha", "jm_kumo",
            "zf_xiaobei", "zm_yunyang",
            "ef_dora", "em_alex", "em_santa",
            "ff_siwis",
            "hf_alpha", "hm_psi",
            "if_sara", "im_nicola",
            "pf_dora", "pm_santa"
        ).forEach { expectedId ->
            assertTrue("Missing Kokoro-82M voice $expectedId", expectedId in ids)
        }
    }

    @Test
    fun magpieAndInstantCloudMp3Catalogs_areCompleteAndUnique() {
        assertEquals(VoicePersonality.entries.size, NeuralVoiceCatalog.magpieProfiles.size)
        assertTrue(NeuralVoiceCatalog.instantCloudMp3AllVoices.size >= 38)
        assertTrue(NeuralVoiceCatalog.instantCloudMp3AllVoices.all { it.isFree && it.id.startsWith("mp3:") })

        val discovered = VoiceEngineCatalog.discoverBestLocalVoices(null)
        assertEquals(
            NeuralVoiceCatalog.kokoro82mAllVoices.size + NeuralVoiceCatalog.instantCloudMp3AllVoices.size,
            discovered.size
        )
        assertTrue(discovered.all { it.badge == "KOKORO-82M" || it.badge == "NEURAL MP3" })
    }

    @Test
    fun chunkTextForNeuralMp3_keepsFirstChunkFastAndNeverOverflowsLimit() {
        val longReply = "Your alarm is set for 6:30 AM tomorrow morning with a Doze-exempt backup armed. " +
            "Also, I checked your WhatsApp notifications and found two new messages waiting from Alex in the Core Team group chat, " +
            "one of which directly mentioned you about the morning standup meeting and project deadline. " +
            "Just say reply saying I will join on time if you would like me to answer inline right now."

        val chunks = NeuralVoiceCatalog.chunkTextForNeuralMp3(longReply, maxChars = 175, firstChunkMaxChars = 90)
        assertTrue("Expected multiple chunks for long reply", chunks.size >= 3)
        assertTrue("Opening chunk should be fast (<= 90 chars), was ${chunks.first().length}", chunks.first().length <= 90)
        assertTrue("All chunks must fit <= 175 chars", chunks.all { it.length <= 175 })
        assertTrue("All text should be preserved", chunks.joinToString(" ").contains("answer inline right now"))
        assertTrue(NeuralVoiceCatalog.chunkTextForNeuralMp3("   ").isEmpty())
    }

    @Test
    fun speechHypothesisRanker_repairsHomophonesSlangAndPicksBestCommand() {
        val best = SpeechHypothesisRanker.pickBestCandidate(
            candidates = listOf("what's app open", "open what's up and text jen no wait jane"),
            confidenceScores = floatArrayOf(0.55f, 0.72f),
            installedAppNames = listOf("WhatsApp", "Chrome"),
            inStandby = false
        )
        assertTrue(best.contains("WhatsApp"))
        assertTrue(best.contains("jane", ignoreCase = true))
        assertFalse(best.contains("jen", ignoreCase = true))

        val alarm = SpeechHypothesisRanker.repairTranscript("sit alrm at ate pm")
        assertTrue(alarm.lowercase().contains("set alarm"))
        assertTrue(alarm.lowercase().contains("8 pm"))
    }

    @Test
    fun standbyWakeVad_triggersOnSofterSpeechAndIgnoresSilence() {
        val vad = com.example.voice.VoiceActivityDetector()
        // Silence floor should never trigger wake capture
        assertFalse(vad.isStandbyWakeOverThreshold(rms = 0.002f, peak = 120))
        // Softer / far-field "Hey ZYRAX" (missed by strict 0.010f / 420 gate) must trigger standby wake
        assertTrue(vad.isStandbyWakeOverThreshold(rms = 0.014f, peak = 300))
        // Strict active gate still ignores that softer peak
        assertFalse(vad.isSpeechOverThreshold(rms = 0.014f, peak = 300))
    }
}
