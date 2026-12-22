package com.example

import com.example.omnicore.OmniAutomationRule
import com.example.omnicore.OmniCategory
import com.example.omnicore.OmniCoreRepository
import com.example.omnicore.OmniExpenseEntry
import com.example.omnicore.OmniFeatureCatalog
import com.example.omnicore.OmniFlashcard
import com.example.omnicore.OmniProdHardwareHealthSecurityEngines
import com.example.omnicore.OmniTradeJournalEntry
import com.example.omnicore.OmniTradingMemoryEngines
import com.example.omnicore.OmniVoiceVisionAutomationEngines
import com.example.omnicore.TimeSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OmniCoreUnitTest {

    @Test
    fun catalogHasExact108UniqueFeaturesNumbered1To108() {
        assertEquals(108, OmniFeatureCatalog.ALL.size)
        val ids = OmniFeatureCatalog.ALL.map { it.id }.sorted()
        assertEquals((1..108).toList(), ids)
        OmniCategory.entries.forEach { cat ->
            assertTrue("Category ${cat.name} must not be empty", OmniFeatureCatalog.byCategory(cat).isNotEmpty())
        }
        assertTrue(OmniFeatureCatalog.search("pkce").any { it.id == 100 })
        assertTrue(OmniFeatureCatalog.search("#56").any { it.id == 56 })
    }

    @Test
    fun voiceVisionAndAutomationEnginesWorkEndToEnd() {
        assertTrue(OmniVoiceVisionAutomationEngines.matchesCustomWakePhrase("hey zyrak open maps", "Hey Zyrax"))
        assertTrue(OmniVoiceVisionAutomationEngines.shouldTriggerBargeIn(-18f, isTtsSpeaking = true, whisperMode = true))
        assertFalse(OmniVoiceVisionAutomationEngines.shouldTriggerBargeIn(-18f, isTtsSpeaking = true, whisperMode = false))
        assertTrue(OmniVoiceVisionAutomationEngines.detectCodeSwitchLanguages("Habari please open alarm").containsAll(listOf("en", "sw")))
        assertTrue(OmniVoiceVisionAutomationEngines.scoreVoicemailSpam("Urgent action required verify your bank with gift card").scorePercent >= 60)

        val receipt = OmniVoiceVisionAutomationEngines.parseReceipt("Fresh Mart\n2026-04-02\nSubtotal 20.00\nTax 2.00\nTotal 22.00")
        assertEquals("Fresh Mart", receipt.vendor)
        assertEquals(22.00, receipt.total ?: 0.0, 0.01)

        assertEquals(14.0, OmniVoiceVisionAutomationEngines.evaluateArithmeticExpression("2 + 3 * (6 - 2)").getOrThrow(), 0.001)
        val vcard = OmniVoiceVisionAutomationEngines.parseBusinessCardToVCard("Ada Lovelace\nAnalytical Corp\nada@example.com\n+1 555 123 4567")
        assertTrue(vcard.vCardText.contains("BEGIN:VCARD") && vcard.email == "ada@example.com")
        assertTrue(OmniVoiceVisionAutomationEngines.scanAllergensAndCautions("Contains peanut oil and milk").flaggedAllergens.contains("peanut"))
        assertTrue(OmniVoiceVisionAutomationEngines.evaluateGeofence(0.0, 0.0, 0.0, 0.0005, 100.0).insideRadius)
        assertEquals("Documents", OmniVoiceVisionAutomationEngines.categorizeFileName("report.pdf"))
        assertEquals(1, OmniVoiceVisionAutomationEngines.findDuplicateFileNames(listOf("a/pic.png" to 500L, "b/pic.png" to 500L)).size)

        val rule = OmniAutomationRule(name = "Low Battery", triggerType = "BATTERY_LOW", triggerValue = "20", actionType = "SPEAK", actionPayload = "Save power")
        assertEquals(1, OmniVoiceVisionAutomationEngines.evaluateAutomationRules(listOf(rule), "12:00", 15, false, true, "", false).matchedRules.size)
        assertEquals(0, OmniVoiceVisionAutomationEngines.evaluateAutomationRules(listOf(rule), "12:00", 15, false, true, "", true).matchedRules.size)
    }

    @Test
    fun tradingQuantFinanceAndMemoryEnginesWorkAccurately() {
        val goodPine = OmniTradingMemoryEngines.validatePineScript("//@version=5\nstrategy(\"Test\")\nplot(close)")
        assertTrue(goodPine.isValid)
        val badPine = OmniTradingMemoryEngines.validatePineScript("plot(close")
        assertFalse(badPine.isValid)

        val trades = listOf(
            OmniTradeJournalEntry(symbol = "EURUSD", direction = "LONG", entryPrice = 1.10, exitPrice = 1.12, quantity = 1000.0, timestampMs = 1L),
            OmniTradeJournalEntry(symbol = "GBPUSD", direction = "SHORT", entryPrice = 1.25, exitPrice = 1.26, quantity = 1000.0, timestampMs = 2L)
        )
        val stats = OmniTradingMemoryEngines.computeTradeAnalytics(trades)
        assertEquals(2, stats.totalTrades)
        assertEquals(50.0, stats.winRatePercent, 0.01)
        assertEquals(10.0, stats.netPnl, 0.01)
        assertEquals(10.0, stats.maxDrawdown, 0.01)

        val pos = OmniTradingMemoryEngines.calculatePositionSize(10_000.0, 1.0, 100.0, 95.0, 115.0).getOrThrow()
        assertEquals(20.0, pos.units, 0.01)
        assertEquals(3.0, pos.rewardToRisk ?: 0.0, 0.01)

        val greeks = OmniTradingMemoryEngines.calculateBlackScholesGreeks(100.0, 100.0, 1.0, 0.05, 0.2).getOrThrow()
        assertEquals(10.45, greeks.callPrice, 0.15)
        assertTrue(greeks.callDelta in 0.5..0.75)

        val bt = OmniTradingMemoryEngines.runSmaCrossoverBacktest((1..30).map { 100.0 + it })
        assertTrue(bt.strategyName.contains("SMA"))

        val sms = OmniTradingMemoryEngines.parseExpenseSms("Paid USD 14.99 at Netflix monthly subscription")
        assertNotNull(sms)
        assertEquals("Subscription", sms!!.category)
        val subs = OmniTradingMemoryEngines.detectRecurringSubscriptions(listOf(sms))
        assertEquals(1, subs.size)
        val csv = OmniTradingMemoryEngines.exportExpensesToCsv(listOf(OmniExpenseEntry(merchant = "Cafe", amount = 5.5, currency = "USD")))
        assertTrue(csv.contains("Cafe"))

        val fifo = OmniTradingMemoryEngines.estimateTaxLotGain(listOf(10.0 to 100.0, 10.0 to 120.0), 10.0, 130.0, lifo = false)
        assertEquals(300.0, fifo.realizedGain, 0.01)

        val hits = OmniTradingMemoryEngines.semanticSearch("pine script trading", listOf("Code" to "Validate Pine Script indicators", "Cooking" to "Bake bread"))
        assertEquals("Code", hits.first().title)
        assertTrue(OmniTradingMemoryEngines.detectContradictions(listOf("Meeting at 9:00", "Meeting at 11:00")).isNotEmpty())

        val card = OmniFlashcard(deck = "Math", front = "2+2", back = "4")
        val rev1 = OmniTradingMemoryEngines.reviewFlashcardSm2(card, 4)
        val rev2 = OmniTradingMemoryEngines.reviewFlashcardSm2(rev1, 4)
        assertEquals(6, rev2.intervalDays)
    }

    @Test
    fun productivityHealthSecurityPkceAndAesVaultWork() {
        val free = OmniProdHardwareHealthSecurityEngines.findFreeSlots(listOf(TimeSlot(600, 660), TimeSlot(780, 840)))
        assertEquals(3, free.size)
        assertEquals("Produce", OmniProdHardwareHealthSecurityEngines.categorizeGroceryItem("Fresh spinach"))
        assertTrue(OmniProdHardwareHealthSecurityEngines.generatePackingList(3, "cold", true).any { it.category == "Cold Weather" })
        assertTrue(OmniProdHardwareHealthSecurityEngines.highlightContractRisks("This agreement will automatically renew each year and requires you to indemnify us.").size >= 2)
        assertTrue(OmniProdHardwareHealthSecurityEngines.decodeObdCode("P0301").contains("Misfire"))
        assertEquals(3, OmniProdHardwareHealthSecurityEngines.calculateSleepCycleWakeTimes(23, 0).size)
        assertTrue(OmniProdHardwareHealthSecurityEngines.calculateHydrationGoalMl(75.0, 30) > 2500)

        val pkce = OmniProdHardwareHealthSecurityEngines.generateOAuthPkce("https://auth.example.com/authorize", "cid", "zyrax://cb", "read")
        assertTrue(pkce.codeVerifier.length >= 43)
        assertTrue(pkce.authUrl.contains("code_challenge_method=S256"))

        val archive = OmniProdHardwareHealthSecurityEngines.encryptVaultArchive("{\"secret\":\"ok\"}", "strongpass")
        assertTrue(archive.startsWith("ZYRAX1:"))
        assertEquals("{\"secret\":\"ok\"}", OmniProdHardwareHealthSecurityEngines.decryptVaultArchive(archive, "strongpass").getOrThrow())
        assertTrue(OmniProdHardwareHealthSecurityEngines.decryptVaultArchive(archive, "wrongpass").isFailure)

        val phish = OmniProdHardwareHealthSecurityEngines.scanForPhishing("http://paypa1-secure-login.xyz/verify urgent suspended otp")
        assertTrue(phish.riskScore >= 60)

        val tmpFile = File.createTempFile("omni_core_test", ".json")
        try {
            val repo = OmniCoreRepository(tmpFile)
            repo.update { it.copy(blockedPackages = setOf("com.example.bank")) }
            assertFalse(repo.canAutomatePackage("com.example.bank", requiresWrite = false))
            repo.togglePanicLockdown(true)
            assertFalse(repo.canAutomatePackage("com.example.notes", requiresWrite = false))
            repo.togglePanicLockdown(false)
            assertTrue(repo.canAutomatePackage("com.example.notes", requiresWrite = true))
            val reloaded = OmniCoreRepository(tmpFile)
            assertTrue(reloaded.current.blockedPackages.contains("com.example.bank"))
        } finally {
            tmpFile.delete()
        }
    }
}
