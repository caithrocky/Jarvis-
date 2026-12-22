package com.example

import com.example.assistant.ClarificationResolution
import com.example.assistant.ClarificationSlot
import com.example.assistant.JarvisSystemAssistant
import com.example.assistant.SystemIntentKind
import com.example.assistant.UtteranceType
import com.example.assistant.ZyraxConversationBrain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZyraxConversationBrainUnitTest {

    @Test
    fun classifiesQuestionsAndStatementsWithoutTriggeringCommands() {
        val q1 = ZyraxConversationBrain.analyze("What is the capital of Japan?")
        assertEquals(UtteranceType.QUESTION, q1.type)

        val q2 = ZyraxConversationBrain.analyze("how do alarms work on Android")
        assertEquals(UtteranceType.QUESTION, q2.type)

        val s1 = ZyraxConversationBrain.analyze("I parked on level 3 near the elevator")
        assertEquals(UtteranceType.STATEMENT, s1.type)
        assertTrue(s1.isMemoryStatement)

        val s2 = ZyraxConversationBrain.analyze("I'm feeling really tired today")
        assertEquals(UtteranceType.STATEMENT, s2.type)
        assertFalse(s2.isMemoryStatement)

        val s3 = ZyraxConversationBrain.analyze("my flight is at 9pm tomorrow")
        assertEquals(UtteranceType.STATEMENT, s3.type)
        assertTrue(s3.isMemoryStatement)
    }

    @Test
    fun understandsMessySlangIndirectCommandsAndMultiStepTasks() {
        val c1 = ZyraxConversationBrain.analyze("yo could u maybe open whatsapp")
        assertEquals(UtteranceType.COMMAND, c1.type)
        assertTrue(c1.normalizedCommand.lowercase().contains("open whatsapp"))

        val c2 = ZyraxConversationBrain.analyze("i wanna wake up round seven ish")
        assertEquals(UtteranceType.COMMAND, c2.type)
        assertTrue(c2.normalizedCommand.lowercase().contains("set alarm at 7"))

        val c3 = ZyraxConversationBrain.analyze("kill my last txt")
        assertEquals(UtteranceType.COMMAND, c3.type)
        assertTrue(c3.normalizedCommand.lowercase().contains("delete my last message"))

        val c4 = ZyraxConversationBrain.analyze("open whatsapp and text mom saying hi")
        assertEquals(UtteranceType.MULTI_STEP_TASK, c4.type)

        val preserved = ZyraxConversationBrain.expandCommandHeadOnly("shoot a quick msg to mom saying call me rn plz")
        assertTrue(preserved.startsWith("text mom saying "))
        assertTrue(preserved.endsWith("call me rn plz"))
    }

    @Test
    fun resolvesPronounsWhenContextExistsOrAsksWhenMissing() {
        val unresolved = ZyraxConversationBrain.analyze("call him")
        assertEquals(UtteranceType.UNCLEAR_NEEDS_CLARIFICATION, unresolved.type)
        assertEquals(ClarificationSlot.CALL_TARGET, unresolved.clarification?.slot)

        val resolved = ZyraxConversationBrain.analyze("call him", lastContact = "Alex")
        assertEquals(UtteranceType.COMMAND, resolved.type)
        assertEquals("Alex", resolved.resolvedPronounTarget)
        assertTrue(resolved.normalizedCommand.contains("Alex"))
    }

    @Test
    fun asksClarificationForIncompleteOrAmbiguousCommands() {
        assertEquals(ClarificationSlot.ALARM_TIME, ZyraxConversationBrain.analyze("set alarm").clarification?.slot)
        assertEquals(ClarificationSlot.TIMER_DURATION, ZyraxConversationBrain.analyze("timer").clarification?.slot)
        assertEquals(ClarificationSlot.DELETE_MODE, ZyraxConversationBrain.analyze("delete that").clarification?.slot)
        assertEquals(ClarificationSlot.REPLY_TEXT, ZyraxConversationBrain.analyze("reply").clarification?.slot)
        assertEquals(ClarificationSlot.CONTACT, ZyraxConversationBrain.analyze("send a message").clarification?.slot)
        assertEquals(ClarificationSlot.CALL_TARGET, ZyraxConversationBrain.analyze("call").clarification?.slot)
        assertEquals(ClarificationSlot.TARGET_APP, ZyraxConversationBrain.analyze("open").clarification?.slot)
        assertEquals(ClarificationSlot.SEARCH_QUERY, ZyraxConversationBrain.analyze("google").clarification?.slot)
        assertEquals(ClarificationSlot.SCHEDULE_TIME, ZyraxConversationBrain.analyze("remind me").clarification?.slot)
        assertEquals(ClarificationSlot.CONFIRM_INTENT, ZyraxConversationBrain.analyze("uh").clarification?.slot)
    }

    @Test
    fun completesMultiTurnClarificationFlowsCleanly() {
        // Alarm slot fill
        val alarmAsk = ZyraxConversationBrain.analyze("set alarm").clarification!!
        val alarmDone = ZyraxConversationBrain.resolveClarificationTurn(alarmAsk, "6 30 am")
        assertTrue(alarmDone is ClarificationResolution.Complete)
        assertTrue((alarmDone as ClarificationResolution.Complete).rewrittenCommand.contains("6 30 am"))

        // Two-turn Contact -> Message Body slot fill
        val contactAsk = ZyraxConversationBrain.analyze("text").clarification!!
        val bodyAsk = ZyraxConversationBrain.resolveClarificationTurn(contactAsk, "Alex")
        assertTrue(bodyAsk is ClarificationResolution.FollowUpNeeded)
        val bodySession = (bodyAsk as ClarificationResolution.FollowUpNeeded).updatedSession
        assertEquals(ClarificationSlot.MESSAGE_BODY, bodySession.slot)
        val msgDone = ZyraxConversationBrain.resolveClarificationTurn(bodySession, "be right there")
        assertTrue(msgDone is ClarificationResolution.Complete)
        assertEquals("open WhatsApp and text Alex saying Be right there", (msgDone as ClarificationResolution.Complete).rewrittenCommand)

        // Delete mode disambiguation
        val delAsk = ZyraxConversationBrain.analyze("delete that").clarification!!
        val delDraft = ZyraxConversationBrain.resolveClarificationTurn(delAsk, "draft")
        assertEquals("clear my draft message", (delDraft as ClarificationResolution.Complete).rewrittenCommand)
        val delSent = ZyraxConversationBrain.resolveClarificationTurn(delAsk, "the sent one")
        assertEquals("delete my last message", (delSent as ClarificationResolution.Complete).rewrittenCommand)

        // Cancel & unrelated pivot
        assertTrue(ZyraxConversationBrain.resolveClarificationTurn(delAsk, "never mind") is ClarificationResolution.Cancelled)
        assertTrue(
            ZyraxConversationBrain.resolveClarificationTurn(
                alarmAsk,
                "actually open spotify and play some jazz music please"
            ) is ClarificationResolution.UnrelatedPassThrough
        )
    }

    @Test
    fun parsesEndToEndCasualCommandsAndAuditReport() {
        val alarm = JarvisSystemAssistant.parseCommand("i wanna wake up round seven pm")
        assertNotNull(alarm)
        assertEquals(SystemIntentKind.SET_ALARM, alarm?.kind)
        assertEquals(19, alarm?.hour)

        val del = JarvisSystemAssistant.parseCommand("kill my last txt")
        assertNotNull(del)
        assertEquals(SystemIntentKind.DELETE_MESSAGE, del?.kind)
        assertEquals("sent", del?.primaryArg)

        assertTrue(ZyraxConversationBrain.AUDIT_TOTAL_CASES >= 10_000)
        val audit = ZyraxConversationBrain.analyze("how many issues have you fixed")
        assertEquals("AUDIT_REPORT", audit.auditCategory)
        assertTrue(ZyraxConversationBrain.buildAuditSummary().contains("10800"))
    }
}
