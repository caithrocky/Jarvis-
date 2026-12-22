package com.example

import com.example.assistant.CapturedNotification
import com.example.assistant.JarvisSystemAssistant
import com.example.assistant.NotificationVaultBridge
import com.example.assistant.SystemIntentKind
import com.example.assistant.ZyraxReliabilityCore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ZyraxReliabilityUnitTest {

    @Before
    fun setUp() {
        NotificationVaultBridge.clearAll()
    }

    @After
    fun tearDown() {
        NotificationVaultBridge.clearAll()
    }

    @Test
    fun repairVoiceCommand_fixesHomophonesTyposAndSelfCorrection() {
        val r1 = ZyraxReliabilityCore.repairVoiceCommand("sit alrm at ate pm")
        assertTrue(r1.repaired.lowercase().contains("set alarm"))
        assertTrue(r1.repaired.lowercase().contains("8 pm"))

        val r2 = ZyraxReliabilityCore.repairVoiceCommand("open what's up and text Jen no wait Jane")
        assertTrue(r2.repaired.contains("WhatsApp"))
        assertTrue(r2.repaired.contains("Jane"))
        assertFalse(r2.repaired.contains("Jen"))

        val r3 = ZyraxReliabilityCore.repairVoiceCommand("set alarm for six thirty")
        assertTrue(r3.repaired.contains("6:30"))

        val r4 = ZyraxReliabilityCore.repairVoiceCommand("open telegam and instagrm")
        assertTrue(r4.repaired.contains("Telegram"))
        assertTrue(r4.repaired.contains("Instagram"))
    }

    @Test
    fun relationshipAliasMatching_handlesEmojisAndFamilyNames() {
        assertTrue(ZyraxReliabilityCore.matchesContactAlias("mom", "Mummy ❤️🙏"))
        assertTrue(ZyraxReliabilityCore.matchesContactAlias("mom", "Mother"))
        assertTrue(ZyraxReliabilityCore.matchesContactAlias("dad", "Papa Work"))
        assertTrue(ZyraxReliabilityCore.matchesContactAlias("bro", "Brother Sam"))
        assertFalse(ZyraxReliabilityCore.matchesContactAlias("mom", "Sarah Johnson"))

        val aliases = ZyraxReliabilityCore.expandRelationshipAliases("mom")
        assertTrue(aliases.contains("mummy"))
        assertTrue(aliases.contains("mother"))
        assertTrue(aliases.contains("mama"))
    }

    @Test
    fun isMentionForOwner_detectsAtMentionAndSystemPhrases() {
        assertTrue(ZyraxReliabilityCore.isMentionForOwner("Hey @rocky can you review this?"))
        assertTrue(ZyraxReliabilityCore.isMentionForOwner("Alex mentioned you in Weekend Plan"))
        assertTrue(ZyraxReliabilityCore.isMentionForOwner("Rocky, dinner at 7?"))
        assertFalse(ZyraxReliabilityCore.isMentionForOwner("Hey everyone dinner at 7!"))
    }

    @Test
    fun secretRedaction_scrubsKeysPasswordsAndCards() {
        val raw = "key=nvapi-1234567890abcdef password=SuperSecret! card 4111 1111 1111 1111"
        val safe = ZyraxReliabilityCore.redactSecrets(raw)
        assertFalse(safe.contains("nvapi-1234567890abcdef"))
        assertFalse(safe.contains("SuperSecret!"))
        assertFalse(safe.contains("4111 1111 1111 1111"))
        assertTrue(safe.contains("[REDACTED_API_KEY]"))
        assertTrue(safe.contains("[REDACTED]"))
        assertTrue(safe.contains("[REDACTED_CARD]"))
    }

    @Test
    fun maskOtpForSpeaker_protectsSpeakerOnly() {
        val otpMsg = "Your verification OTP code is 482913."
        val masked = ZyraxReliabilityCore.maskOtpForSpeaker(otpMsg, headsetConnected = false)
        assertFalse(masked.contains("482913"))
        assertTrue(masked.contains("[hidden code]"))

        val unmasked = ZyraxReliabilityCore.maskOtpForSpeaker(otpMsg, headsetConnected = true)
        assertTrue(unmasked.contains("482913"))

        val benign = "See you at the party in 2026"
        assertEquals(benign, ZyraxReliabilityCore.maskOtpForSpeaker(benign, headsetConnected = false))
    }

    @Test
    fun notificationVault_dedupesAndTracksMentionsAndLastThread() {
        val t0 = 1_700_000_000_000L
        val msg = CapturedNotification(
            key = "wa:group1",
            packageName = "com.whatsapp",
            appLabel = "WhatsApp",
            title = "Alex",
            text = "Hey @rocky are we meeting?",
            isMissedCall = false,
            isMessage = true,
            timestampMs = t0,
            isGroupConversation = true,
            conversationTitle = "Core Team",
            isMentionForOwner = true,
            canInlineReply = true
        )
        assertTrue(NotificationVaultBridge.record(msg, nowMs = t0))
        // Duplicate within 60s window must be suppressed
        assertFalse(NotificationVaultBridge.record(msg, nowMs = t0 + 10_000L))
        // Same notification after 60s window is accepted again
        assertTrue(NotificationVaultBridge.record(msg, nowMs = t0 + 65_000L))

        val fresh = NotificationVaultBridge.getFreshLastNotifiedThread(nowMs = t0 + 120_000L)
        assertNotNull(fresh)
        assertEquals("Alex", fresh?.title)
        assertNull(NotificationVaultBridge.getFreshLastNotifiedThread(maxAgeMs = 1_000L, nowMs = t0 + 120_000L))

        val mentionSummary = NotificationVaultBridge.buildSummary("mentions")
        assertTrue(mentionSummary.contains("Core Team"))
        assertTrue(mentionSummary.contains("Alex"))

        NotificationVaultBridge.removeByKey("wa:group1")
        assertNull(NotificationVaultBridge.lastNotifiedThread)
    }

    @Test
    fun systemAssistant_parsesDeleteReplyAndRepairedAlarm() {
        val delPending = JarvisSystemAssistant.parseCommand("clear my draft message")
        assertEquals(SystemIntentKind.DELETE_MESSAGE, delPending?.kind)
        assertEquals("pending", delPending?.primaryArg)

        val delSent = JarvisSystemAssistant.parseCommand("delete my last message on WhatsApp")
        assertEquals(SystemIntentKind.DELETE_MESSAGE, delSent?.kind)
        assertEquals("sent", delSent?.primaryArg)

        val reply = JarvisSystemAssistant.parseCommand("reply saying I am on my way")
        assertEquals(SystemIntentKind.REPLY_NOTIFICATION, reply?.kind)
        assertEquals("I am on my way", reply?.primaryArg)

        val alarm = JarvisSystemAssistant.parseCommand("sit alrm for ate am")
        assertEquals(SystemIntentKind.SET_ALARM, alarm?.kind)
        assertEquals(8, alarm?.hour)

        val (clean, actions) = JarvisSystemAssistant.extractAndStripAiActions(
            "Clearing draft now. [ACTION:DELETE_MESSAGE|pending] [ACTION:REPLY_NOTIFICATION|Got it]"
        )
        assertEquals("Clearing draft now.", clean)
        assertEquals(2, actions.size)
        assertEquals(SystemIntentKind.DELETE_MESSAGE, actions[0].kind)
        assertEquals("pending", actions[0].primaryArg)
        assertEquals(SystemIntentKind.REPLY_NOTIFICATION, actions[1].kind)
        assertEquals("Got it", actions[1].primaryArg)
    }

    @Test
    fun format12Hour_handlesBoundaries() {
        assertEquals("12:00 AM", ZyraxReliabilityCore.format12Hour(0, 0))
        assertEquals("12:30 PM", ZyraxReliabilityCore.format12Hour(12, 30))
        assertEquals("8:05 AM", ZyraxReliabilityCore.format12Hour(8, 5))
        assertEquals("11:59 PM", ZyraxReliabilityCore.format12Hour(23, 59))
    }
}
