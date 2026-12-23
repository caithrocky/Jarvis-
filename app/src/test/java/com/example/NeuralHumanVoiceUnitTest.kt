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
    fun magpieAndEdgeNeuralCatalogs_areCompleteAndUnique() {
        assertEquals(VoicePersonality.entries.size, NeuralVoiceCatalog.magpieProfiles.size)
        assertEquals(44, NeuralVoiceCatalog.edgeNeuralAllVoices.size)
        assertTrue(NeuralVoiceCatalog.edgeNeuralAllVoices.all { it.isFree && it.id.startsWith("edge:") && it.engine == HumanNeuralEngine.EDGE_NEURAL })
        assertEquals(44, NeuralVoiceCatalog.edgeNeuralAllVoices.map { it.id }.toSet().size)

        val discovered = VoiceEngineCatalog.discoverBestLocalVoices(null)
        assertEquals(
            NeuralVoiceCatalog.edgeNeuralAllVoices.size + NeuralVoiceCatalog.kokoro82mAllVoices.size,
            discovered.size
        )
        assertTrue(discovered.all { it.badge == "KOKORO-82M" || it.badge == "EDGE NEURAL" })

        val gec = NeuralVoiceCatalog.generateSecMsGec(unixSeconds = 1700000000L)
        assertEquals(64, gec.length)
        assertTrue(gec.all { it in '0'..'9' || it in 'A'..'F' })

        assertEquals(
            "A &amp; B &lt;C&gt; &quot;D&quot; &apos;E&apos;",
            NeuralVoiceCatalog.escapeSsmlText("A & B <C> \"D\" 'E'")
        )
        assertEquals("en-GB-RyanNeural", NeuralVoiceCatalog.edgeShortName("edge:en-GB-RyanNeural"))
        assertEquals("sw-KE-ZuriNeural", NeuralVoiceCatalog.edgeShortName(null, "sw-KE"))

        // Edge Read-Aloud protocol regression guards
        assertTrue(NeuralVoiceCatalog.EDGE_SEC_MS_GEC_VERSION.startsWith("2-"))
        assertTrue(NeuralVoiceCatalog.EDGE_SEC_MS_GEC_VERSION_FALLBACK.startsWith("1-"))
        assertEquals("143", NeuralVoiceCatalog.EDGE_CHROMIUM_MAJOR_VERSION)

        val formattedTs = NeuralVoiceCatalog.formatEdgeTimestamp(java.util.Date(1700000000_000L))
        assertTrue(formattedTs.contains("GMT+0000 (Coordinated Universal Time)"))
        assertFalse(formattedTs.endsWith("Z"))

        val ssmlFrame = NeuralVoiceCatalog.buildEdgeSsmlFrame(
            reqId = "abc123",
            timestamp = formattedTs,
            voiceShortName = "en-GB-RyanNeural",
            rateAttr = "+0%",
            pitchAttr = "+0Hz",
            escapedText = "Hello"
        )
        assertTrue(ssmlFrame.contains("X-Timestamp:$formattedTs\r\n"))
        assertFalse(ssmlFrame.contains(")Z\r\n"))
        assertEquals(
            1700000000L,
            NeuralVoiceCatalog.parseHttpDateEpochSeconds("Tue, 14 Nov 2023 22:13:20 GMT")
        )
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
    fun speechHypothesisRanker_preservesVerbatimHighConfidenceSpeech() {
        // High-confidence natural sentence MUST NOT be overridden by a low-confidence app-name guess
        val verbatim = SpeechHypothesisRanker.pickBestCandidate(
            candidates = listOf("open the window please", "open whatsapp please"),
            confidenceScores = floatArrayOf(0.94f, 0.15f),
            installedAppNames = listOf("WhatsApp", "Chrome"),
            inStandby = false
        )
        assertEquals("open the window please", verbatim)

        // When candidate 0 reports unknown (0f/-1f) confidence, still pick a strongly scored candidate
        val scoredFallback = SpeechHypothesisRanker.pickBestCandidate(
            candidates = listOf("open the batter", "open the weather"),
            confidenceScores = floatArrayOf(0f, 0.92f),
            installedAppNames = emptyList(),
            inStandby = false
        )
        assertEquals("open the weather", scoredFallback)

        // Sentences containing "I mean" must NEVER have the first half chopped off
        val keptFull = SpeechHypothesisRanker.repairTranscript("Wait for me, I mean we could go later")
        assertEquals("Wait for me, I mean we could go later", keptFull)

        // Casual "what's up" greeting stays "what's up", not "WhatsApp"
        assertEquals("hey what's up friend", SpeechHypothesisRanker.repairTranscript("hey what's up friend"))

        // Unambiguous split app names and leading filler still clean up cleanly
        assertEquals("open WhatsApp", SpeechHypothesisRanker.repairTranscript("open what's up"))
        assertEquals("answer the call", SpeechHypothesisRanker.repairTranscript("um pick up the cool"))

        // Unrelated everyday names/cities must NOT trigger wake detection
        assertEquals(
            com.example.voice.WakeIntent.NONE,
            com.example.voice.ContextualWakeDetector.evaluate("Hey Zara call Zach in Zurich").intent
        )
        assertEquals(
            com.example.voice.WakeIntent.NONE,
            com.example.voice.ContextualWakeDetector.evaluate("Hey Cyrus ask Rex about Sirius").intent
        )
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
