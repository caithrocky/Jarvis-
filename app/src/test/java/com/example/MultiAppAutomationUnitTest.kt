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

    @Test
    fun `long press, highlight message, and non-regression hold guards parse accurately`() {
        val highlightMsg = JarvisSystemAssistant.parseCommand("highlight the last message")
        assertEquals(SystemIntentKind.LONG_PRESS_TEXT, highlightMsg?.kind)
        assertEquals("last message", highlightMsg?.primaryArg)

        val highlightNamed = JarvisSystemAssistant.parseCommand("highlight \"See you at 5\"")
        assertEquals(SystemIntentKind.LONG_PRESS_TEXT, highlightNamed?.kind)
        assertEquals("See you at 5", highlightNamed?.primaryArg)

        val longPressIndex = JarvisSystemAssistant.parseCommand("long press #4")
        assertEquals(SystemIntentKind.LONG_PRESS_TEXT, longPressIndex?.kind)
        assertEquals("#4", longPressIndex?.primaryArg)

        val pressHoldRegion = JarvisSystemAssistant.parseCommand("press and hold bottom left")
        assertEquals(SystemIntentKind.LONG_PRESS_TEXT, pressHoldRegion?.kind)
        assertEquals("bottom left", pressHoldRegion?.primaryArg)

        // Conversational "hold on" must NOT trigger long press
        assertNull(JarvisSystemAssistant.parseCommand("hold on"))
        assertNull(JarvisSystemAssistant.parseCommand("hold on a second"))

        // "show highlights" keeps visual feedback toggle intent
        val showHighlights = JarvisSystemAssistant.parseCommand("show highlights")
        assertEquals(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, showHighlights?.kind)
        assertEquals("highlight", showHighlights?.primaryArg)
        assertEquals("true", showHighlights?.secondaryArg)

        val (_, tags) = JarvisSystemAssistant.extractAndStripAiActions(
            "Highlighting it now. [ACTION:LONG_PRESS|#4] [ACTION:LONG_PRESS|bottom left]"
        )
        assertEquals(2, tags.size)
        assertEquals(ParsedSystemCommand(SystemIntentKind.LONG_PRESS_TEXT, "#4"), tags[0])
        assertEquals(ParsedSystemCommand(SystemIntentKind.LONG_PRESS_TEXT, "bottom left"), tags[1])
    }

    @Test
    fun `calibrated percentage and multiplier zoom commands parse into accurate pinch intensities`() {
        val zoom50 = JarvisSystemAssistant.parseCommand("zoom 50%")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoom50?.kind)
        assertEquals("pinch_in", zoom50?.primaryArg)
        assertEquals("0.5", zoom50?.secondaryArg)

        val zoomOut50 = JarvisSystemAssistant.parseCommand("zoom out 50%")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoomOut50?.kind)
        assertEquals("pinch_in", zoomOut50?.primaryArg)
        assertEquals("0.5", zoomOut50?.secondaryArg)

        val zoomIn50 = JarvisSystemAssistant.parseCommand("zoom in 50%")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoomIn50?.kind)
        assertEquals("pinch_out", zoomIn50?.primaryArg)
        assertEquals("0.5", zoomIn50?.secondaryArg)

        val zoomTo50 = JarvisSystemAssistant.parseCommand("zoom to 50%")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoomTo50?.kind)
        assertEquals("pinch_in", zoomTo50?.primaryArg)
        assertEquals("0.5", zoomTo50?.secondaryArg)

        val zoom200 = JarvisSystemAssistant.parseCommand("zoom 200%")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoom200?.kind)
        assertEquals("pinch_out", zoom200?.primaryArg)
        assertEquals("2.0", zoom200?.secondaryArg)

        val zoom2x = JarvisSystemAssistant.parseCommand("zoom 2x")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoom2x?.kind)
        assertEquals("pinch_out", zoom2x?.primaryArg)
        assertEquals("2.0", zoom2x?.secondaryArg)

        val zoomHalfX = JarvisSystemAssistant.parseCommand("zoom 0.5x")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoomHalfX?.kind)
        assertEquals("pinch_in", zoomHalfX?.primaryArg)
        assertEquals("0.5", zoomHalfX?.secondaryArg)

        val zoomOut30Pct = JarvisSystemAssistant.parseCommand("zoom out by 30 percent")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoomOut30Pct?.kind)
        assertEquals("pinch_in", zoomOut30Pct?.primaryArg)
        assertEquals("0.3", zoomOut30Pct?.secondaryArg)

        val zoomSlightly = JarvisSystemAssistant.parseCommand("zoom in slightly")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoomSlightly?.kind)
        assertEquals("pinch_out", zoomSlightly?.primaryArg)
        assertEquals("0.45", zoomSlightly?.secondaryArg)

        val (_, tagZooms) = JarvisSystemAssistant.extractAndStripAiActions(
            "Adjusting zoom. [ACTION:MULTI_TOUCH|pinch_out|50%] [ACTION:MULTI_TOUCH|pinch_in|2x]"
        )
        assertEquals(2, tagZooms.size)
        assertEquals(ParsedSystemCommand(SystemIntentKind.MULTI_TOUCH, "pinch_out", "0.5"), tagZooms[0])
        assertEquals(ParsedSystemCommand(SystemIntentKind.MULTI_TOUCH, "pinch_in", "2.0"), tagZooms[1])
    }

    @Test
    fun `autonomous loop guard allows progressive scrolling, blocks stagnant repeats, recovers cleanly, and distills clean steps`() {
        val guard = com.example.assistant.AutonomousLoopGuard()
        val scrollCmd = ParsedSystemCommand(SystemIntentKind.SCROLL_REGION, "hour wheel", "down")
        val scrollSig = "SCROLL_REGION:hour wheel:down"

        // Progressive steps changing screen hash (e.g. rolling time picker 6 ticks) must NOT trigger block
        for (tick in 1..5) {
            val hash = 1000 + tick
            assertFalse(guard.isBlocked(hash, scrollSig))
            guard.recordOutcome(hash, scrollSig, "SCROLL_REGION", ok = true, screenChanged = true)
        }
        assertFalse(guard.isBlocked(1006, scrollSig))
        guard.recordOutcome(1006, scrollSig, "SCROLL_REGION", ok = true, screenChanged = true)
        // 7th consecutive identical action hits maxProgressiveRepeats = 6
        assertTrue(guard.isBlocked(1007, scrollSig))

        // Immediate !ok failure blocks immediately on that screen and populates planner hint
        val guard2 = com.example.assistant.AutonomousLoopGuard()
        guard2.recordOutcome(2001, "TAP_TEXT:Missing", "TAP_TEXT(Missing)", ok = false, screenChanged = false)
        assertTrue(guard2.isBlocked(2001, "TAP_TEXT:Missing"))
        assertTrue(guard2.buildBlockedPromptHint(2001).contains("TAP_TEXT(Missing)"))

        // Stagnant ok=true without screen change tolerates first attempt, blocks on 2nd
        guard2.recordOutcome(2002, "TAP_TEXT:Save", "TAP_TEXT(Save)", ok = true, screenChanged = false)
        assertFalse(guard2.isBlocked(2002, "TAP_TEXT:Save"))
        guard2.recordOutcome(2002, "TAP_TEXT:Save", "TAP_TEXT(Save)", ok = true, screenChanged = false)
        assertTrue(guard2.isBlocked(2002, "TAP_TEXT:Save"))
        assertTrue(guard2.buildBlockedPromptHint(2002).contains("TAP_TEXT(Save)"))

        // Recovery yields 3 varied fallback steps then stops cleanly
        val r1 = guard2.suggestRecoveryAction(scrollCmd)
        val r2 = guard2.suggestRecoveryAction(scrollCmd)
        val r3 = guard2.suggestRecoveryAction(scrollCmd)
        val r4 = guard2.suggestRecoveryAction(scrollCmd)
        assertEquals(ParsedSystemCommand(SystemIntentKind.SCROLL_REGION, "hour wheel", "up"), r1)
        assertEquals(ParsedSystemCommand(SystemIntentKind.SCROLL_SCREEN, "down"), r2)
        assertEquals(ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "back"), r3)
        assertNull(r4)

        // Distill strips noisy stagnant/failed/recovery steps while preserving clean path
        val distilled = com.example.assistant.AutonomousLoopGuard.distillCleanSteps(
            listOf(
                "OPEN_APP(Clock)",
                "TAP_TEXT(Wrong) (failed)",
                "RECOVERY:SCROLL_SCREEN(down) (no screen change)",
                "SCROLL_REGION(hour wheel, down)",
                "TAP_TEXT(Save)"
            )
        )
        assertEquals("OPEN_APP(Clock) -> SCROLL_REGION(hour wheel, down) -> TAP_TEXT(Save)", distilled)
    }

    @Test
    fun `scroll orientation classifier rejects horizontal carousels and tabs during vertical scrolls`() {
        val classifier = com.example.assistant.ScrollOrientationClassifier
        assertTrue(classifier.isLikelyHorizontalClassName("android.widget.horizontalscrollview"))
        assertTrue(classifier.isLikelyHorizontalClassName("androidx.viewpager2.widget.viewpager2"))
        assertTrue(classifier.isLikelyHorizontalClassName("com.google.android.material.tabs.tablayout"))

        // Wide short carousel inside tall screen -> classified horizontal even with RecyclerView class name
        assertTrue(
            classifier.isLikelyHorizontalScrollable(
                classNameLower = "androidx.recyclerview.widget.recyclerview",
                left = 0, top = 200, right = 1080, bottom = 500,
                screenHeight = 2400
            )
        )
        // Full-height feed RecyclerView -> classified vertical
        assertFalse(
            classifier.isLikelyHorizontalScrollable(
                classNameLower = "androidx.recyclerview.widget.recyclerview",
                left = 0, top = 200, right = 1080, bottom = 2200,
                screenHeight = 2400
            )
        )
    }

    @Test
    fun `extended full and partial screen gestures, Quick Settings, and hardware controls parse accurately`() {
        // Triple-tap
        val tripleTap = JarvisSystemAssistant.parseCommand("triple tap on the message")
        assertEquals(SystemIntentKind.TRIPLE_TAP_TEXT, tripleTap?.kind)
        assertEquals("message", tripleTap?.primaryArg)

        // Drag and drop
        val dragDrop = JarvisSystemAssistant.parseCommand("drag Bitcoin to Top")
        assertEquals(SystemIntentKind.DRAG_DROP, dragDrop?.kind)
        assertEquals("Bitcoin", dragDrop?.primaryArg)
        assertEquals("Top", dragDrop?.secondaryArg)

        // Slider scrub
        val sliderPct = JarvisSystemAssistant.parseCommand("scrub brightness slider to 40%")
        assertEquals(SystemIntentKind.SLIDER_SCRUB, sliderPct?.kind)
        assertEquals("brightness", sliderPct?.primaryArg)
        assertEquals("40%", sliderPct?.secondaryArg)

        // Pull to refresh
        val refresh = JarvisSystemAssistant.parseCommand("pull down to refresh")
        assertEquals(SystemIntentKind.PERFORM_GESTURE, refresh?.kind)
        assertEquals("pull_refresh", refresh?.primaryArg)

        // Ballistic fling inside partial region
        val flingRegion = JarvisSystemAssistant.parseCommand("fling down in left side")
        assertEquals(SystemIntentKind.PERFORM_GESTURE, flingRegion?.kind)
        assertEquals("fling", flingRegion?.primaryArg)
        assertEquals("down|left side", flingRegion?.secondaryArg)

        // Two-finger rotation
        val rotateCw = JarvisSystemAssistant.parseCommand("rotate clockwise by 120 degrees")
        assertEquals(SystemIntentKind.PERFORM_GESTURE, rotateCw?.kind)
        assertEquals("rotate_cw", rotateCw?.primaryArg)
        assertEquals("120", rotateCw?.secondaryArg)

        // Three-finger swipe & four-finger spread/pinch
        val threeSwipe = JarvisSystemAssistant.parseCommand("three-finger swipe up")
        assertEquals(SystemIntentKind.PERFORM_GESTURE, threeSwipe?.kind)
        assertEquals("three_finger_swipe", threeSwipe?.primaryArg)
        assertEquals("up", threeSwipe?.secondaryArg)

        val fourSpread = JarvisSystemAssistant.parseCommand("four-finger spread")
        assertEquals(SystemIntentKind.PERFORM_GESTURE, fourSpread?.kind)
        assertEquals("four_finger_spread", fourSpread?.primaryArg)

        // Edge swipe & hold-and-drag
        val edgeRight = JarvisSystemAssistant.parseCommand("swipe from right edge")
        assertEquals(SystemIntentKind.PERFORM_GESTURE, edgeRight?.kind)
        assertEquals("edge_swipe", edgeRight?.primaryArg)
        assertEquals("right", edgeRight?.secondaryArg)

        val holdDrag = JarvisSystemAssistant.parseCommand("hold and drag on map up")
        assertEquals(SystemIntentKind.PERFORM_GESTURE, holdDrag?.kind)
        assertEquals("hold_and_drag", holdDrag?.primaryArg)
        assertEquals("up|map", holdDrag?.secondaryArg)

        // Geometric curved shapes (full or partial region)
        val circleShape = JarvisSystemAssistant.parseCommand("draw a counter-clockwise circle in center")
        assertEquals(SystemIntentKind.PERFORM_GESTURE, circleShape?.kind)
        assertEquals("shape", circleShape?.primaryArg)
        assertEquals("circle_ccw|center", circleShape?.secondaryArg)

        val zigzagShape = JarvisSystemAssistant.parseCommand("draw a zigzag")
        assertEquals(SystemIntentKind.PERFORM_GESTURE, zigzagShape?.kind)
        assertEquals("shape", zigzagShape?.primaryArg)
        assertEquals("zigzag|", zigzagShape?.secondaryArg)

        // Quick Settings tiles (tap, on/off, long press) & hardware controls
        val qsToggle = JarvisSystemAssistant.parseCommand("toggle hotspot in quick settings")
        assertEquals(SystemIntentKind.QUICK_SETTINGS_TILE, qsToggle?.kind)
        assertEquals("hotspot", qsToggle?.primaryArg)
        assertEquals("toggle", qsToggle?.secondaryArg)

        val qsLongPress = JarvisSystemAssistant.parseCommand("long press Bluetooth in quick settings")
        assertEquals(SystemIntentKind.QUICK_SETTINGS_TILE, qsLongPress?.kind)
        assertEquals("Bluetooth", qsLongPress?.primaryArg)
        assertEquals("long_press", qsLongPress?.secondaryArg)

        val torchOn = JarvisSystemAssistant.parseCommand("turn on flashlight")
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, torchOn?.kind)
        assertEquals("flashlight", torchOn?.primaryArg)
        assertEquals("on", torchOn?.secondaryArg)

        val vol70 = JarvisSystemAssistant.parseCommand("set media volume to 70%")
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, vol70?.kind)
        assertEquals("volume_pct", vol70?.primaryArg)
        assertEquals("media|70", vol70?.secondaryArg)

        val vibrate = JarvisSystemAssistant.parseCommand("switch to vibrate mode")
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, vibrate?.kind)
        assertEquals("ringer_mode", vibrate?.primaryArg)
        assertEquals("vibrate", vibrate?.secondaryArg)

        val splitScreen = JarvisSystemAssistant.parseCommand("split screen")
        assertEquals(SystemIntentKind.GLOBAL_NAV, splitScreen?.kind)
        assertEquals("split_screen", splitScreen?.primaryArg)

        // Nickname wake prefix + compound command preserves multi-step routing
        val nickCompound = JarvisSystemAssistant.parseCommands("Yo Rax, open WhatsApp and text Alex hey")
        assertEquals(1, nickCompound.size)
        assertEquals(SystemIntentKind.TEXT_CONTACT, nickCompound[0].kind)
        assertEquals("WhatsApp", nickCompound[0].primaryArg)

        // New AI action tags extraction
        val (_, gestureTags) = JarvisSystemAssistant.extractAndStripAiActions(
            "Executing gestures. [ACTION:TRIPLE_TAP|Header] [ACTION:DRAG_DROP|A|B] [ACTION:SLIDER_SCRUB|Volume|75%] [ACTION:GESTURE|shape|circle_cw|center] [ACTION:QUICK_SETTINGS|flashlight|on]"
        )
        assertEquals(5, gestureTags.size)
        assertEquals(ParsedSystemCommand(SystemIntentKind.TRIPLE_TAP_TEXT, "Header"), gestureTags[0])
        assertEquals(ParsedSystemCommand(SystemIntentKind.DRAG_DROP, "A", "B"), gestureTags[1])
        assertEquals(ParsedSystemCommand(SystemIntentKind.SLIDER_SCRUB, "Volume", "75%"), gestureTags[2])
        assertEquals(ParsedSystemCommand(SystemIntentKind.PERFORM_GESTURE, "shape", "circle_cw|center"), gestureTags[3])
        assertEquals(ParsedSystemCommand(SystemIntentKind.QUICK_SETTINGS_TILE, "flashlight", "on"), gestureTags[4])
    }

    @Test
    fun `natural screenshot commands, conversational wrappers, and OEM Quick Settings tiles parse cleanly`() {
        val screenshotPhrases = listOf(
            "screenshot",
            "screenshot this",
            "can you take a screenshot for me",
            "could you capture screen",
            "grab a screenshot"
        )
        for (phrase in screenshotPhrases) {
            val parsed = JarvisSystemAssistant.parseCommand(phrase)
            assertEquals("Expected GLOBAL_NAV(screenshot) for '$phrase'", SystemIntentKind.GLOBAL_NAV, parsed?.kind)
            assertEquals("screenshot", parsed?.primaryArg)
        }

        // Informational questions about screenshots stay null (never misrouted as execution)
        assertNull(JarvisSystemAssistant.parseCommand("how do i take a screenshot"))

        // Compound screenshot workflows
        val settingsAndShot = JarvisSystemAssistant.parseCommands("open Settings and take a screenshot")
        assertEquals(2, settingsAndShot.size)
        assertEquals(SystemIntentKind.OPEN_SETTINGS, settingsAndShot[0].kind)
        assertEquals("general", settingsAndShot[0].primaryArg)
        assertEquals(SystemIntentKind.GLOBAL_NAV, settingsAndShot[1].kind)
        assertEquals("screenshot", settingsAndShot[1].primaryArg)

        val calcAndShot = JarvisSystemAssistant.parseCommands("open Calculator and take a screenshot")
        assertEquals(2, calcAndShot.size)
        assertEquals(SystemIntentKind.OPEN_APP, calcAndShot[0].kind)
        assertEquals("Calculator", calcAndShot[0].primaryArg)
        assertEquals(SystemIntentKind.GLOBAL_NAV, calcAndShot[1].kind)
        assertEquals("screenshot", calcAndShot[1].primaryArg)

        val backAndShot = JarvisSystemAssistant.parseCommands("can you go back and screenshot this")
        assertEquals(2, backAndShot.size)
        assertEquals(SystemIntentKind.GLOBAL_NAV, backAndShot[0].kind)
        assertEquals("back", backAndShot[0].primaryArg)
        assertEquals(SystemIntentKind.GLOBAL_NAV, backAndShot[1].kind)
        assertEquals("screenshot", backAndShot[1].primaryArg)

        // Conversational wrappers resolve directly without needing cloud AI
        val btOn = JarvisSystemAssistant.parseCommand("could you please turn on bluetooth for me")
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, btOn?.kind)
        assertEquals("bluetooth", btOn?.primaryArg)
        assertEquals("on", btOn?.secondaryArg)

        val lockNow = JarvisSystemAssistant.parseCommand("can you lock the phone right now")
        assertEquals(SystemIntentKind.DEVICE_POWER, lockNow?.kind)
        assertEquals("sleep", lockNow?.primaryArg)

        val openYt = JarvisSystemAssistant.parseCommand("would you open YouTube")
        assertEquals(SystemIntentKind.OPEN_APP, openYt?.kind)
        assertEquals("YouTube", openYt?.primaryArg)

        // Generic & OEM Quick Settings tiles
        val eyeCare = JarvisSystemAssistant.parseCommand("turn on eye care")
        assertEquals(SystemIntentKind.QUICK_SETTINGS_TILE, eyeCare?.kind)
        assertEquals("eye care", eyeCare?.primaryArg)
        assertEquals("on", eyeCare?.secondaryArg)

        val extraDim = JarvisSystemAssistant.parseCommand("toggle extra dim")
        assertEquals(SystemIntentKind.QUICK_SETTINGS_TILE, extraDim?.kind)
        assertEquals("extra dim", extraDim?.primaryArg)
        assertEquals("toggle", extraDim?.secondaryArg)

        val screenRecorder = JarvisSystemAssistant.parseCommand("enable screen recorder")
        assertEquals(SystemIntentKind.QUICK_SETTINGS_TILE, screenRecorder?.kind)
        assertEquals("screen recorder", screenRecorder?.primaryArg)
        assertEquals("on", screenRecorder?.secondaryArg)

        val blueLightOff = JarvisSystemAssistant.parseCommand("can you turn off blue light tile")
        assertEquals(SystemIntentKind.QUICK_SETTINGS_TILE, blueLightOff?.kind)
        assertEquals("blue light", blueLightOff?.primaryArg)
        assertEquals("off", blueLightOff?.secondaryArg)

        // Expanded shorthand & Quick Settings screenshot routes + redundant quick_settings collapse
        for (phrase in listOf(
            "ss",
            "take a ss",
            "shoot screen",
            "take a picture of my screen",
            "i need a screenshot",
            "screenshot via quick settings",
            "screenshot using quick settings",
            "save this screen",
            "hey can you take a ss quickly"
        )) {
            val parsed = JarvisSystemAssistant.parseCommand(phrase)
            assertEquals("Expected GLOBAL_NAV(screenshot) for '$phrase'", SystemIntentKind.GLOBAL_NAV, parsed?.kind)
            assertEquals("screenshot", parsed?.primaryArg)
        }

        val qsAndShot = JarvisSystemAssistant.parseCommands("open quick settings and take a screenshot")
        assertEquals(1, qsAndShot.size)
        assertEquals(SystemIntentKind.GLOBAL_NAV, qsAndShot[0].kind)
        assertEquals("screenshot", qsAndShot[0].primaryArg)

        val scrollABit = JarvisSystemAssistant.parseCommand("scroll down a bit")
        assertEquals(SystemIntentKind.FREE_ROAM_SCROLL, scrollABit?.kind)
        assertEquals("down", scrollABit?.primaryArg)

        val helpGoBack = JarvisSystemAssistant.parseCommand("help me go back a page")
        assertEquals(SystemIntentKind.GLOBAL_NAV, helpGoBack?.kind)
        assertEquals("back", helpGoBack?.primaryArg)

        // Zero-latency conversational banter matching
        assertTrue(com.example.assistant.OfflineAssistantEngine.isFastSocialBanter("how are you"))
        assertTrue(com.example.assistant.OfflineAssistantEngine.isFastSocialBanter("Yo Zy, what's up?"))
        assertTrue(com.example.assistant.OfflineAssistantEngine.isFastSocialBanter("thank you zyrax"))
        assertFalse(com.example.assistant.OfflineAssistantEngine.isFastSocialBanter("what is the weather today"))
        assertFalse(com.example.assistant.OfflineAssistantEngine.isFastSocialBanter("take a screenshot"))
    }
}
