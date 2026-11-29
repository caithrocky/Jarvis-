package com.example

import com.example.assistant.DeviceLearningEngine
import com.example.assistant.JarvisHudIntelligence
import com.example.assistant.JarvisSystemAssistant
import com.example.assistant.ParsedSystemCommand
import com.example.assistant.ScreenNodeMatcher
import com.example.assistant.SystemIntentKind
import com.example.data.remote.WebSearchResult
import com.example.data.remote.WebSearchSnippet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiAppAutomationUnitTest {

    @Test
    fun `screen node matcher matches whatsapp emojis diacritics asr homophones and filters noise`() {
        // Real WhatsApp labels observed on user's screen
        val habibiScore = ScreenNodeMatcher.scoreTextMatch("Habibi 💜💘", "top habibi")
        assertTrue("Expected 'top habibi' to match 'Habibi 💜💘'", habibiScore < Int.MAX_VALUE)

        val directHabibiScore = ScreenNodeMatcher.scoreTextMatch("Habibi 💜💘", "habibi")
        assertTrue(directHabibiScore <= habibiScore)

        val spencerScore = ScreenNodeMatcher.scoreTextMatch(
            "~ Spëñçër Råyzz ➕➕: Renew your pack",
            "spencer"
        )
        assertTrue("Expected diacritics + emoji label to match 'spencer'", spencerScore < Int.MAX_VALUE)

        val blockScore = ScreenNodeMatcher.scoreTextMatch("OTF 乂O BLOCK乂", "O BLOCK")
        assertTrue(blockScore < Int.MAX_VALUE)

        val updatesTabScore = ScreenNodeMatcher.scoreTextMatch("Updates", "tab updates")
        assertTrue("Expected variant-stripped match score <= 1, got $updatesTabScore", updatesTabScore <= 1)

        // Typo edit-distance <= 1 tolerance
        val typoUpdates = ScreenNodeMatcher.scoreTextMatch("Updates", "Updtes")
        assertTrue(typoUpdates < Int.MAX_VALUE)

        // Noise filtering prevents unread counts/timestamps from bloating 72-node UI maps
        assertTrue(ScreenNodeMatcher.isPureBadgeOrTimestampNoise("999+"))
        assertTrue(ScreenNodeMatcher.isPureBadgeOrTimestampNoise("12:56 pm"))
        assertTrue(ScreenNodeMatcher.isPureBadgeOrTimestampNoise("No DP"))
        assertTrue(ScreenNodeMatcher.isPureBadgeOrTimestampNoise("typing..."))
        assertFalse(ScreenNodeMatcher.isPureBadgeOrTimestampNoise("Habibi 💜💘"))
        assertFalse(ScreenNodeMatcher.isPureBadgeOrTimestampNoise("Updates"))
    }

    @Test
    fun `whatsapp simple and hard tasks parse accurately including asr homophones and clipboard`() {
        // Simple tap + ASR homophones from real speech errors
        val topHabibi = JarvisSystemAssistant.parseCommand("top habibi")
        assertEquals(SystemIntentKind.TAP_TEXT, topHabibi?.kind)
        assertEquals("habibi", topHabibi?.primaryArg)

        val tabUpdates = JarvisSystemAssistant.parseCommand("tab updates")
        assertEquals(SystemIntentKind.TAP_TEXT, tabUpdates?.kind)
        assertEquals("updates", tabUpdates?.primaryArg)

        val tappCommunities = JarvisSystemAssistant.parseCommand("tapp communities icon")
        assertEquals(SystemIntentKind.TAP_TEXT, tappCommunities?.kind)
        assertEquals("communities", tappCommunities?.primaryArg)

        // Standalone bare contact messaging on foreground messaging app (no forced relaunch arg)
        val bareTextHabibi = JarvisSystemAssistant.parseCommand("text Habibi")
        assertEquals(SystemIntentKind.TEXT_CONTACT, bareTextHabibi?.kind)
        assertEquals("", bareTextHabibi?.primaryArg)
        assertEquals("Habibi|", bareTextHabibi?.secondaryArg)

        // Multi-step WhatsApp message
        val compoundWhatsApp = JarvisSystemAssistant.parseCommands("Open WhatsApp and text Habibi hey I arrived")
        assertEquals(1, compoundWhatsApp.size)
        assertEquals(SystemIntentKind.TEXT_CONTACT, compoundWhatsApp[0].kind)
        assertEquals("WhatsApp", compoundWhatsApp[0].primaryArg)
        assertEquals("Habibi|hey I arrived", compoundWhatsApp[0].secondaryArg)

        // Hard multi-step: open chat, clear draft, paste clipboard, tap send
        val editPasteSend = JarvisSystemAssistant.parseCommands(
            "clear message box, then paste into message box, then tap Send"
        )
        assertEquals(3, editPasteSend.size)
        assertEquals(SystemIntentKind.EDIT_TEXT_ACTION, editPasteSend[0].kind)
        assertEquals("clear", editPasteSend[0].primaryArg)
        assertEquals("message", editPasteSend[0].secondaryArg)
        assertEquals(SystemIntentKind.PASTE_TEXT, editPasteSend[1].kind)
        assertEquals("message", editPasteSend[1].primaryArg)
        assertEquals(SystemIntentKind.TAP_TEXT, editPasteSend[2].kind)
        assertEquals("Send", editPasteSend[2].primaryArg)

        // Copy message/link
        val copyLink = JarvisSystemAssistant.parseCommand("copy the invite link")
        assertEquals(SystemIntentKind.COPY_TEXT, copyLink?.kind)
        assertEquals("invite link", copyLink?.primaryArg)
    }

    @Test
    fun `instagram tiktok youtube social simple and hard multi-step tasks parse accurately`() {
        // Double tap, long press, scroll to target, social DM
        val doubleTapReel = JarvisSystemAssistant.parseCommand("double tap reel")
        assertEquals(SystemIntentKind.DOUBLE_TAP_TEXT, doubleTapReel?.kind)
        assertEquals("reel", doubleTapReel?.primaryArg)

        val longPressStory = JarvisSystemAssistant.parseCommand("long press story")
        assertEquals(SystemIntentKind.LONG_PRESS_TEXT, longPressStory?.kind)
        assertEquals("story", longPressStory?.primaryArg)

        val scrollToComments = JarvisSystemAssistant.parseCommand("scroll down to comments")
        assertEquals(SystemIntentKind.SCROLL_TO_TEXT, scrollToComments?.kind)
        assertEquals("comments", scrollToComments?.primaryArg)

        val igDm = JarvisSystemAssistant.parseCommands("open Instagram and DM Maya hey check this out")
        assertEquals(1, igDm.size)
        assertEquals(SystemIntentKind.TEXT_CONTACT, igDm[0].kind)
        assertEquals("Instagram", igDm[0].primaryArg)
        assertEquals("Maya|hey check this out", igDm[0].secondaryArg)

        val igLike = JarvisSystemAssistant.parseCommands("open Instagram and like this post")
        assertEquals(1, igLike.size)
        assertEquals(SystemIntentKind.SOCIAL_ACTION, igLike[0].kind)
        assertEquals("like", igLike[0].primaryArg)
        assertEquals("Instagram", igLike[0].secondaryArg)

        val ytSearch = JarvisSystemAssistant.parseCommands("open YouTube and search lo-fi beats")
        assertEquals(2, ytSearch.size)
        assertEquals(SystemIntentKind.OPEN_APP, ytSearch[0].kind)
        assertEquals("YouTube", ytSearch[0].primaryArg)
        assertEquals(SystemIntentKind.PLATFORM_SEARCH, ytSearch[1].kind)
        assertEquals("youtube", ytSearch[1].primaryArg)
        assertEquals("lo-fi beats", ytSearch[1].secondaryArg)

        val ytSubscribe = JarvisSystemAssistant.parseCommand("tap subscribe button")
        assertEquals(SystemIntentKind.TAP_TEXT, ytSubscribe?.kind)
        assertEquals("subscribe", ytSubscribe?.primaryArg)

        val diagScroll = JarvisSystemAssistant.parseCommand("scroll diagonally up left")
        assertEquals(SystemIntentKind.FREE_ROAM_SCROLL, diagScroll?.kind)
        assertEquals("up_left", diagScroll?.primaryArg)
    }

    @Test
    fun `chrome browser trading marketing and system hard workflows parse accurately`() {
        // Direct site in Chrome
        val openTvChrome = JarvisSystemAssistant.parseCommand("open tradingview.com in Chrome")
        assertEquals(SystemIntentKind.OPEN_URL, openTvChrome?.kind)
        assertEquals("https://tradingview.com", openTvChrome?.primaryArg)

        // Hard 4-step Chrome workflow
        val chromeChain = JarvisSystemAssistant.parseCommands(
            "open Chrome and go to github.com and tap Sign in and paste"
        )
        assertEquals(3, chromeChain.size) // redundant "open Chrome" collapsed cleanly before OPEN_URL
        assertEquals(SystemIntentKind.OPEN_URL, chromeChain[0].kind)
        assertEquals("https://github.com", chromeChain[0].primaryArg)
        assertEquals(SystemIntentKind.TAP_TEXT, chromeChain[1].kind)
        assertEquals("Sign in", chromeChain[1].primaryArg)
        assertEquals(SystemIntentKind.PASTE_TEXT, chromeChain[2].kind)

        // Clipboard editing: select all, cut, scroll to pricing, zoom in
        val selectAll = JarvisSystemAssistant.parseCommand("select all")
        assertEquals(SystemIntentKind.EDIT_TEXT_ACTION, selectAll?.kind)
        assertEquals("select_all", selectAll?.primaryArg)

        val cut = JarvisSystemAssistant.parseCommand("cut text")
        assertEquals(SystemIntentKind.EDIT_TEXT_ACTION, cut?.kind)
        assertEquals("cut", cut?.primaryArg)

        val scrollPricing = JarvisSystemAssistant.parseCommand("scroll to pricing")
        assertEquals(SystemIntentKind.SCROLL_TO_TEXT, scrollPricing?.kind)
        assertEquals("pricing", scrollPricing?.primaryArg)

        val zoomIn = JarvisSystemAssistant.parseCommand("zoom in")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoomIn?.kind)
        assertEquals("pinch_out", zoomIn?.primaryArg)

        // Settings, Trading, Marketing, Alarm delegation & App Classification
        val wifiOff = JarvisSystemAssistant.parseCommand("turn off wifi")
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, wifiOff?.kind)
        assertEquals("wifi", wifiOff?.primaryArg)
        assertEquals("off", wifiOff?.secondaryArg)

        val closeBt = JarvisSystemAssistant.parseCommand("close bluetooth settings")
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, closeBt?.kind)
        assertEquals("bluetooth", closeBt?.primaryArg)
        assertEquals("close", closeBt?.secondaryArg)

        val tradeIntent = JarvisSystemAssistant.parseCommand("I want to trade")
        assertEquals(SystemIntentKind.DELEGATE_CAPABILITY, tradeIntent?.kind)
        assertEquals("trading", tradeIntent?.primaryArg)

        val marketingIntent = JarvisSystemAssistant.parseCommand("open a marketing app")
        assertEquals(SystemIntentKind.DELEGATE_CAPABILITY, marketingIntent?.kind)
        assertEquals("marketing", marketingIntent?.primaryArg)

        val alarmDelegation = JarvisSystemAssistant.parseCommand("set an alarm for me")
        assertEquals(SystemIntentKind.DELEGATE_CAPABILITY, alarmDelegation?.kind)
        assertEquals("alarm", alarmDelegation?.primaryArg)

        assertEquals("Trading", DeviceLearningEngine.classifyApp("Binance", "com.binance.dev"))
        assertEquals("Marketing", DeviceLearningEngine.classifyApp("Meta Ads Manager", "com.facebook.adsmanager"))
        assertEquals("Browser", DeviceLearningEngine.classifyApp("Chrome", "com.android.chrome"))
    }

    @Test
    fun `autonomous ai multi-action tag extraction parses all new screen gestures cleanly`() {
        val rawAi = """
            Navigating now, Sir.
            [ACTION:TAP_TEXT|Buy]
            [ACTION:PASTE|amount]
            [ACTION:SCROLL_TO|Confirm]
            [ACTION:LONG_PRESS|Order]
            [ACTION:DOUBLE_TAP|Chart]
            [ACTION:COPY|Price]
            [ACTION:EDIT_TEXT|clear|Amount]
        """.trimIndent()

        val (cleanReply, actions) = JarvisSystemAssistant.extractAndStripAiActions(rawAi)
        assertEquals("Navigating now, Sir.", cleanReply)
        assertEquals(7, actions.size)
        assertEquals(ParsedSystemCommand(SystemIntentKind.TAP_TEXT, "Buy"), actions[0])
        assertEquals(ParsedSystemCommand(SystemIntentKind.PASTE_TEXT, "amount"), actions[1])
        assertEquals(ParsedSystemCommand(SystemIntentKind.SCROLL_TO_TEXT, "Confirm"), actions[2])
        assertEquals(ParsedSystemCommand(SystemIntentKind.LONG_PRESS_TEXT, "Order"), actions[3])
        assertEquals(ParsedSystemCommand(SystemIntentKind.DOUBLE_TAP_TEXT, "Chart"), actions[4])
        assertEquals(ParsedSystemCommand(SystemIntentKind.COPY_TEXT, "Price"), actions[5])
        assertEquals(ParsedSystemCommand(SystemIntentKind.EDIT_TEXT_ACTION, "clear", "Amount"), actions[6])
    }

    @Test
    fun `non-regression guards prevent informational queries and sms keys from misfiring`() {
        // "top ..." informational queries must NOT be hijacked as TAP_TEXT
        assertNotEquals(SystemIntentKind.TAP_TEXT, JarvisSystemAssistant.parseCommand("top 10 crypto gainers")?.kind)
        assertNotEquals(SystemIntentKind.TAP_TEXT, JarvisSystemAssistant.parseCommand("top news today")?.kind)
        assertNotEquals(SystemIntentKind.TAP_TEXT, JarvisSystemAssistant.parseCommand("top of the morning")?.kind)

        // Trading & system clear commands must NOT become COPY_TEXT or EDIT_TEXT_ACTION
        assertNotEquals(SystemIntentKind.COPY_TEXT, JarvisSystemAssistant.parseCommand("copy trade setup")?.kind)
        assertNotEquals(SystemIntentKind.EDIT_TEXT_ACTION, JarvisSystemAssistant.parseCommand("clear notifications")?.kind)
        assertNotEquals(SystemIntentKind.EDIT_TEXT_ACTION, JarvisSystemAssistant.parseCommand("clear cache")?.kind)

        // General conversational questions stay null (handed to AI)
        assertNull(JarvisSystemAssistant.parseCommand("what is 25 times 4"))
        assertNull(JarvisSystemAssistant.parseCommand("hi zyrax"))

        // Explicit phone-number SMS & keyboard keys keep original contracts
        val sms = JarvisSystemAssistant.parseCommand("text +254712345678 saying hello")
        assertEquals(SystemIntentKind.SEND_SMS, sms?.kind)
        assertEquals("+254712345678", sms?.primaryArg)

        val pressEnter = JarvisSystemAssistant.parseCommand("Press enter")
        assertEquals(SystemIntentKind.PRESS_KEY, pressEnter?.kind)
        assertEquals("enter", pressEnter?.primaryArg)

        val tapBackspace = JarvisSystemAssistant.parseCommand("Tap backspace key")
        assertEquals(SystemIntentKind.PRESS_KEY, tapBackspace?.kind)
        assertEquals("backspace", tapBackspace?.primaryArg)

        val pressSendKey = JarvisSystemAssistant.parseCommand("Press send key")
        assertEquals(SystemIntentKind.PRESS_KEY, pressSendKey?.kind)
        assertEquals("send", pressSendKey?.primaryArg)

        val tapSendButton = JarvisSystemAssistant.parseCommand("Tap Send")
        assertEquals(SystemIntentKind.TAP_TEXT, tapSendButton?.kind)
        assertEquals("Send", tapSendButton?.primaryArg)

        // WebSearchResult formatting check
        val webRes = WebSearchResult(
            query = "WhatsApp features",
            items = listOf(
                WebSearchSnippet("WhatsApp Help", "Send voice notes and react to messages.", "https://faq.whatsapp.com")
            ),
            officialUrl = "https://www.whatsapp.com"
        )
        assertTrue(webRes.hasUsefulInfo)
        assertTrue(webRes.formatForPrompt().contains("faq.whatsapp.com"))
    }

    @Test
    fun `screen node matcher prevents random fuzzy and substring number hits`() {
        // Pure digits never match substrings inside larger numbers (e.g. "7" must NOT tap "17:30" or "70")
        assertEquals(0, ScreenNodeMatcher.scoreTextMatch("7", "7"))
        assertEquals(Int.MAX_VALUE, ScreenNodeMatcher.scoreTextMatch("17", "7"))
        assertEquals(Int.MAX_VALUE, ScreenNodeMatcher.scoreTextMatch("70", "7"))
        assertEquals(Int.MAX_VALUE, ScreenNodeMatcher.scoreTextMatch("2026", "26"))

        // Short single words must NOT fuzzy-collide into unrelated words (e.g. "Save" vs "Have")
        assertEquals(Int.MAX_VALUE, ScreenNodeMatcher.scoreTextMatch("Have", "Save"))
        assertEquals(Int.MAX_VALUE, ScreenNodeMatcher.scoreTextMatch("Done", "None"))

        // Multi-char ASR variants and 5+ char typos still match accurately
        assertTrue(ScreenNodeMatcher.scoreTextMatch("Updates", "tab updates") <= 2)
        assertTrue(ScreenNodeMatcher.scoreTextMatch("Settings", "Setings") <= 10)
    }

    @Test
    fun `region and picker scroll commands parse cleanly for alarm pickers and split panes`() {
        val leftPane = JarvisSystemAssistant.parseCommand("scroll left side down")
        assertEquals(SystemIntentKind.SCROLL_REGION, leftPane?.kind)
        assertEquals("left side", leftPane?.primaryArg)
        assertEquals("down", leftPane?.secondaryArg)

        val hourWheel = JarvisSystemAssistant.parseCommand("scroll hour wheel up")
        assertEquals(SystemIntentKind.SCROLL_REGION, hourWheel?.kind)
        assertEquals("hour wheel", hourWheel?.primaryArg)
        assertEquals("up", hourWheel?.secondaryArg)

        val insideContainer = JarvisSystemAssistant.parseCommand("scroll inside categories left")
        assertEquals(SystemIntentKind.SCROLL_REGION, insideContainer?.kind)
        assertEquals("categories", insideContainer?.primaryArg)
        assertEquals("left", insideContainer?.secondaryArg)

        val (_, actions) = JarvisSystemAssistant.extractAndStripAiActions(
            "Adjusting the hour wheel now, Sir. [ACTION:SCROLL_REGION|#3|down]"
        )
        assertEquals(1, actions.size)
        assertEquals(ParsedSystemCommand(SystemIntentKind.SCROLL_REGION, "#3", "down"), actions[0])
    }

    @Test
    fun `hud spotlight never freezes on ZYRAX RESPONDING once speaking stops`() {
        val idleAfterResponse = JarvisHudIntelligence.buildSpotlight(
            partialVoiceText = "",
            isListening = true,
            isProcessing = false,
            isSpeaking = false,
            isExecuting = false,
            isMicMuted = false,
            lastUserPrompt = "Check my notifications",
            aiChosenHeadline = "Scanning Live Alerts",
            taskProgressTitle = "",
            pendingConfirmationSummary = null,
            isOnline = true,
            batteryPercent = 72,
            isCharging = false,
            unreadNotificationCount = 4,
            learnedAppsCount = 12,
            memoriesCount = 2,
            activeAutomations = emptyList(),
            recentMemories = emptyList(),
            rotationTick = 0
        )
        assertNotEquals("ZYRAX RESPONDING", idleAfterResponse.kicker)
        assertNotEquals("ACTIVE MISSION FOCUS", idleAfterResponse.kicker)
        assertEquals("NEURAL EAR ARMED", idleAfterResponse.kicker)
    }
}
