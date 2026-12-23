package com.example

import com.example.analysis.RiskValidationResult
import com.example.analysis.TechnicalAnalysisEngine
import com.example.analysis.TradingRiskEngine
import com.example.assistant.AccessibilityDiagnostics
import com.example.assistant.AccessibilityHealthState
import com.example.assistant.AppUiFlowGuide
import com.example.assistant.BinauralPreset
import com.example.assistant.GpsSolarTelemetryEngine
import com.example.assistant.JarvisCommandCoordinator
import com.example.assistant.JarvisSystemAssistant
import com.example.assistant.MemoryConsolidator
import com.example.assistant.ModelInstallStage
import com.example.assistant.MusicAppChoice
import com.example.assistant.MusicAssistantEngine
import com.example.assistant.NextGenCapabilitiesEngine
import com.example.assistant.OfflineModelItemState
import com.example.assistant.OfflineModelManager
import com.example.assistant.OfflineModelsUiState
import com.example.assistant.ParsedSystemCommand
import com.example.assistant.QrCodeForge
import com.example.assistant.ScheduledAutomationEngine
import com.example.assistant.ScreenNodeMatcher
import com.example.assistant.SearchEffectCategory
import com.example.assistant.SearchFeedbackCatalog
import com.example.assistant.SystemIntentKind
import com.example.assistant.ZyraxCognitiveMode
import com.example.assistant.ZyraxIntelForge
import com.example.data.local.ConversationMessageEntity
import com.example.data.local.MemoryFactEntity
import com.example.data.remote.NewsAndResearchEngine
import com.example.data.remote.NvidiaMagpieTtsClient
import com.example.data.remote.NvidiaNimClient
import com.example.data.remote.WebKnowledgeClient
import com.example.data.remote.WebSearchSnippet
import com.example.domain.model.AiModelOption
import com.example.domain.model.OhlcCandle
import com.example.domain.model.RiskLimits
import com.example.domain.model.TradingOperatingMode
import com.example.domain.model.formatModeSummary
import com.example.plugins.ConnectedPluginConfig
import com.example.plugins.PluginAuthType
import com.example.plugins.PluginCatalog
import com.example.plugins.PluginCategory
import com.example.plugins.PluginConnectionMode
import com.example.plugins.PluginDefinition
import com.example.plugins.PluginExecutionEngine
import com.example.security.SecretsConfig
import com.example.security.SecureCredentialStore
import com.example.voice.ContextualWakeDetector
import com.example.voice.JarvisVoiceEngine
import com.example.voice.VoiceNaturalnessSanitizer
import com.example.voice.WakeGreetingCatalog
import com.example.voice.WakeGreetingContext
import com.example.voice.WakeIntent
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar

class JarvisEngineUnitTest {

    @Test
    fun `technical analysis calculates indicators and 12-point opportunity`() {
        val candles = (1..40).map { i ->
            val base = 1.0800 + i * 0.0008
            OhlcCandle(
                timestampMs = i * 3600_000L,
                open = base - 0.0003,
                high = base + 0.0009,
                low = base - 0.0006,
                close = base + 0.0005,
                volume = 1200.0 + i * 10
            )
        }
        val opp = TechnicalAnalysisEngine.analyze("EUR/USD", "Euro / US Dollar", "1h", candles)
        assertNotNull(opp)
        assertTrue(opp!!.indicators.rsi14 in 0.0..100.0)
        assertTrue(opp.indicators.bbUpper >= opp.indicators.bbMiddle)
        assertTrue(opp.indicators.bbMiddle >= opp.indicators.bbLower)
        assertTrue(opp.riskRewardRatio > 0.0)
        assertTrue(opp.invalidationConditions.isNotBlank())
    }

    @Test
    fun `risk engine enforces modes, authorization, emergency stop, and daily loss`() {
        val baseLimits = RiskLimits(
            automatedTradingAuthorized = false,
            emergencyStopActive = false,
            maxTradeAmountUsd = 100.0,
            maxDailyLossUsd = 200.0,
            currentDailyLossUsd = 0.0,
            maxOpenPositions = 2,
            requireStopLoss = true,
            requireTakeProfit = true,
            allowedAssets = setOf("EUR/USD", "BTC/USDT")
        )

        // Observation blocks everything
        val obs = TradingRiskEngine.validateOrder(
            TradingOperatingMode.OBSERVATION, baseLimits, "EUR/USD", 50.0, 1.07, 1.10, 0, true
        )
        assertTrue(obs is RiskValidationResult.Blocked)

        // Assistant requires explicit approval
        val assistUnapproved = TradingRiskEngine.validateOrder(
            TradingOperatingMode.ASSISTANT, baseLimits, "EUR/USD", 50.0, 1.07, 1.10, 0, false
        )
        assertTrue(assistUnapproved is RiskValidationResult.Blocked)

        val assistApproved = TradingRiskEngine.validateOrder(
            TradingOperatingMode.ASSISTANT, baseLimits, "EUR/USD", 50.0, 1.07, 1.10, 0, true
        )
        assertEquals(RiskValidationResult.Approved, assistApproved)

        // Automated blocked until explicitly authorized
        val autoUnauth = TradingRiskEngine.validateOrder(
            TradingOperatingMode.AUTOMATED, baseLimits, "EUR/USD", 50.0, 1.07, 1.10, 0, false
        )
        assertTrue(autoUnauth is RiskValidationResult.Blocked)

        // Daily loss triggers auto-suspend
        val lossBreach = TradingRiskEngine.validateOrder(
            TradingOperatingMode.AUTOMATED,
            baseLimits.copy(automatedTradingAuthorized = true, currentDailyLossUsd = 200.0),
            "EUR/USD", 50.0, 1.07, 1.10, 0, false
        )
        assertTrue(lossBreach is RiskValidationResult.Blocked && lossBreach.triggerAutoSuspend)

        // Emergency stop overrides even approved assistant trades
        val emergencyBlocked = TradingRiskEngine.validateOrder(
            TradingOperatingMode.ASSISTANT,
            baseLimits.copy(emergencyStopActive = true),
            "EUR/USD", 50.0, 1.07, 1.10, 0, true
        )
        assertTrue(emergencyBlocked is RiskValidationResult.Blocked)
    }

    @Test
    fun `simultaneous operating modes validate cleanly across combinations`() {
        val allThreeModes = setOf(
            TradingOperatingMode.OBSERVATION,
            TradingOperatingMode.ASSISTANT,
            TradingOperatingMode.AUTOMATED
        )
        assertEquals("All Modes Active (Obs + Asst + Auto)", allThreeModes.formatModeSummary())

        val limitsUnauth = RiskLimits(
            automatedTradingAuthorized = false,
            emergencyStopActive = false,
            maxTradeAmountUsd = 100.0,
            maxDailyLossUsd = 200.0,
            allowedAssets = setOf("EUR/USD")
        )

        // With Obs+Asst+Auto, unapproved execution still requires automatedTradingAuthorized
        assertTrue(
            TradingRiskEngine.validateOrder(
                allThreeModes, limitsUnauth, "EUR/USD", 25.0, 1.07, 1.10, 0, false
            ) is RiskValidationResult.Blocked
        )

        // Once authorized, all three modes allow both automated and manual-approved orders
        val limitsAuth = limitsUnauth.copy(automatedTradingAuthorized = true)
        assertEquals(
            RiskValidationResult.Approved,
            TradingRiskEngine.validateOrder(allThreeModes, limitsAuth, "EUR/USD", 25.0, 1.07, 1.10, 0, false)
        )
        assertEquals(
            RiskValidationResult.Approved,
            TradingRiskEngine.validateOrder(allThreeModes, limitsAuth, "EUR/USD", 25.0, 1.07, 1.10, 0, true)
        )

        // Emergency stop overrides all three simultaneous modes
        assertTrue(
            TradingRiskEngine.validateOrder(
                allThreeModes, limitsAuth.copy(emergencyStopActive = true), "EUR/USD", 25.0, 1.07, 1.10, 0, true
            ) is RiskValidationResult.Blocked
        )
    }

    @Test
    fun `system assistant parses app launch, timers, alarms, mode and role switches and ai action tags`() {
        val openYt = JarvisSystemAssistant.parseCommand("Open YouTube")
        assertEquals(SystemIntentKind.OPEN_APP, openYt?.kind)
        assertEquals("YouTube", openYt?.primaryArg)

        val alarm = JarvisSystemAssistant.parseCommand("Set an alarm for 7:30 am called Market Open")
        assertEquals(SystemIntentKind.SET_ALARM, alarm?.kind)
        assertEquals(7, alarm?.hour)
        assertEquals(30, alarm?.minute)

        val timer = JarvisSystemAssistant.parseCommand("Set a timer for 5 minutes")
        assertEquals(SystemIntentKind.SET_TIMER, timer?.kind)
        assertEquals(300, timer?.durationSeconds)

        val marketingRole = JarvisSystemAssistant.parseCommand("Focus on marketing as your choice activity")
        assertEquals(SystemIntentKind.SWITCH_ACTIVITY_MARKETING, marketingRole?.kind)

        val assistantRole = JarvisSystemAssistant.parseCommand("Switch to assistant mode")
        assertEquals(SystemIntentKind.SWITCH_ACTIVITY_ASSISTANT, assistantRole?.kind)

        val allModes = JarvisSystemAssistant.parseCommand("Run all modes at the same time")
        assertEquals(SystemIntentKind.ENABLE_ALL_MODES, allModes?.kind)

        val (cleaned, actions) = JarvisSystemAssistant.extractAndStripAiActions(
            "Opening Spotify for you now, Sir. [ACTION:OPEN_APP|Spotify]"
        )
        assertEquals("Opening Spotify for you now, Sir.", cleaned)
        assertEquals(1, actions.size)
        assertEquals(SystemIntentKind.OPEN_APP, actions.first().kind)
        assertEquals("Spotify", actions.first().primaryArg)
    }

    @Test
    fun `system assistant parses platform searches, app typing, app settings, screen navigation, and signup assist`() {
        val ytSearch = JarvisSystemAssistant.parseCommand("Search YouTube for calm piano music")
        assertEquals(SystemIntentKind.PLATFORM_SEARCH, ytSearch?.kind)
        assertEquals("youtube", ytSearch?.primaryArg)
        assertEquals("calm piano music", ytSearch?.secondaryArg)

        val redditSearch = JarvisSystemAssistant.parseCommand("Look up Android automation on Reddit")
        assertEquals(SystemIntentKind.PLATFORM_SEARCH, redditSearch?.kind)
        assertEquals("reddit", redditSearch?.primaryArg)
        assertEquals("Android automation", redditSearch?.secondaryArg)

        val appSettings = JarvisSystemAssistant.parseCommand("Open WhatsApp settings")
        assertEquals(SystemIntentKind.APP_SETTINGS, appSettings?.kind)
        assertEquals("whatsapp", appSettings?.primaryArg)

        val wifiSettings = JarvisSystemAssistant.parseCommand("Open Wi-Fi settings")
        assertEquals(SystemIntentKind.OPEN_SETTINGS, wifiSettings?.kind)
        assertEquals("wifi", wifiSettings?.primaryArg)

        val writeCmd = JarvisSystemAssistant.parseCommand("Write Hello my friend inside WhatsApp")
        assertEquals(SystemIntentKind.TYPE_TEXT, writeCmd?.kind)
        assertEquals("Hello my friend", writeCmd?.primaryArg)
        assertEquals("WhatsApp", writeCmd?.secondaryArg)

        val tapCmd = JarvisSystemAssistant.parseCommand("Tap Sign Up button")
        assertEquals(SystemIntentKind.TAP_TEXT, tapCmd?.kind)
        assertEquals("Sign Up", tapCmd?.primaryArg)

        val backCmd = JarvisSystemAssistant.parseCommand("Go back")
        assertEquals(SystemIntentKind.GLOBAL_NAV, backCmd?.kind)
        assertEquals("back", backCmd?.primaryArg)

        val orbCmd = JarvisSystemAssistant.parseCommand("Open floating orb")
        assertEquals(SystemIntentKind.SWITCH_TO_MINI_ORB, orbCmd?.kind)

        val signupCmd = JarvisSystemAssistant.parseCommand("Help me create an account on GitHub with my permission")
        assertEquals(SystemIntentKind.SIGNUP_ASSIST, signupCmd?.kind)
        assertEquals("GitHub", signupCmd?.primaryArg)
        assertEquals("permitted", signupCmd?.secondaryArg)

        val signinCmd = JarvisSystemAssistant.parseCommand("Sign me in to GitHub with my permission")
        assertEquals(SystemIntentKind.SIGNIN_ASSIST, signinCmd?.kind)
        assertEquals("GitHub", signinCmd?.primaryArg)
        assertEquals("permitted", signinCmd?.secondaryArg)

        val fillCredsCmd = JarvisSystemAssistant.parseCommand("Fill my login credentials")
        assertEquals(SystemIntentKind.SIGNIN_ASSIST, fillCredsCmd?.kind)
        assertEquals("autofill", fillCredsCmd?.primaryArg)

        val guideCmd = JarvisSystemAssistant.parseCommand("Guide me on this screen")
        assertEquals(SystemIntentKind.GUIDE_SCREEN, guideCmd?.kind)

        val chromeDirect = JarvisSystemAssistant.parseCommand("Open tradingview.com in Chrome")
        assertEquals(SystemIntentKind.OPEN_URL, chromeDirect?.kind)
        assertEquals("https://tradingview.com", chromeDirect?.primaryArg)

        val unknownSite = JarvisSystemAssistant.parseCommand("Open ExamplePortal website")
        assertEquals(SystemIntentKind.OPEN_UNKNOWN_WEBSITE, unknownSite?.kind)
        assertEquals("ExamplePortal", unknownSite?.primaryArg)

        val (cleaned, actions) = JarvisSystemAssistant.extractAndStripAiActions(
            "Typing your message and opening WhatsApp settings, Sir. [ACTION:TYPE_TEXT|On my way!|message] [ACTION:APP_SETTINGS|WhatsApp] [ACTION:GLOBAL_NAV|notifications]"
        )
        assertEquals("Typing your message and opening WhatsApp settings, Sir.", cleaned)
        assertEquals(3, actions.size)
        assertEquals(SystemIntentKind.TYPE_TEXT, actions[0].kind)
        assertEquals("On my way!", actions[0].primaryArg)
        assertEquals(SystemIntentKind.APP_SETTINGS, actions[1].kind)
        assertEquals(SystemIntentKind.GLOBAL_NAV, actions[2].kind)
    }

    @Test
    fun `system assistant parses compound chrome and sign-in commands sequentially`() {
        val chromeAndSignIn = JarvisSystemAssistant.parseCommands("open chrome and sign me in")
        assertEquals(2, chromeAndSignIn.size)
        assertEquals(SystemIntentKind.OPEN_APP, chromeAndSignIn[0].kind)
        assertEquals("Chrome", chromeAndSignIn[0].primaryArg)
        assertEquals(SystemIntentKind.SIGNIN_ASSIST, chromeAndSignIn[1].kind)
        assertEquals("autofill", chromeAndSignIn[1].primaryArg)

        val siteAndSignIn = JarvisSystemAssistant.parseCommands("open github and sign me in")
        assertEquals(2, siteAndSignIn.size)
        assertEquals(SystemIntentKind.OPEN_APP, siteAndSignIn[0].kind)
        assertEquals(SystemIntentKind.SIGNIN_ASSIST, siteAndSignIn[1].kind)
        assertEquals("github", siteAndSignIn[1].primaryArg)

        val chromeSiteSignIn = JarvisSystemAssistant.parseCommands("open chrome and sign me in to tradingview")
        assertEquals(2, chromeSiteSignIn.size)
        assertEquals(SystemIntentKind.OPEN_APP, chromeSiteSignIn[0].kind)
        assertEquals(SystemIntentKind.SIGNIN_ASSIST, chromeSiteSignIn[1].kind)
        assertEquals("tradingview", chromeSiteSignIn[1].primaryArg)

        val (stripped, tolerantActions) = JarvisSystemAssistant.extractAndStripAiActions(
            "Opening Chrome now, Sir. [action: OPEN_CHROME | Chrome] [ACTION: SIGNIN_ASSIST | autofill]"
        )
        assertEquals("Opening Chrome now, Sir.", stripped)
        assertEquals(2, tolerantActions.size)
        assertEquals(SystemIntentKind.OPEN_APP, tolerantActions[0].kind)
        assertEquals("Chrome", tolerantActions[0].primaryArg)
        assertEquals(SystemIntentKind.SIGNIN_ASSIST, tolerantActions[1].kind)

        // Compound messaging / search / social flows carry platform context cleanly
        val waCompoundMsg = JarvisSystemAssistant.parseCommands("open WhatsApp and text Alex hey")
        assertEquals(1, waCompoundMsg.size)
        assertEquals(SystemIntentKind.TEXT_CONTACT, waCompoundMsg[0].kind)
        assertEquals("WhatsApp", waCompoundMsg[0].primaryArg)
        assertEquals("Alex|hey", waCompoundMsg[0].secondaryArg)

        val waCompoundNoMsg = JarvisSystemAssistant.parseCommands("open WhatsApp and text Sarah")
        assertEquals(1, waCompoundNoMsg.size)
        assertEquals(SystemIntentKind.TEXT_CONTACT, waCompoundNoMsg[0].kind)
        assertEquals("WhatsApp", waCompoundNoMsg[0].primaryArg)
        assertEquals("Sarah|", waCompoundNoMsg[0].secondaryArg)

        val waCalledSaying = JarvisSystemAssistant.parseCommands("open WhatsApp and message someone called John saying I'm on my way")
        assertEquals(1, waCalledSaying.size)
        assertEquals(SystemIntentKind.TEXT_CONTACT, waCalledSaying[0].kind)
        assertEquals("WhatsApp", waCalledSaying[0].primaryArg)
        assertEquals("John|I'm on my way", waCalledSaying[0].secondaryArg)

        val igCompoundDm = JarvisSystemAssistant.parseCommands("open Instagram and DM Maya hey")
        assertEquals(1, igCompoundDm.size)
        assertEquals(SystemIntentKind.TEXT_CONTACT, igCompoundDm[0].kind)
        assertEquals("Instagram", igCompoundDm[0].primaryArg)
        assertEquals("Maya|hey", igCompoundDm[0].secondaryArg)

        val chromeSearch = JarvisSystemAssistant.parseCommands("open Chrome and search bitcoin price")
        assertEquals(1, chromeSearch.size)
        assertEquals(SystemIntentKind.WEB_SEARCH, chromeSearch[0].kind)
        assertEquals("bitcoin price", chromeSearch[0].primaryArg)

        val igLike = JarvisSystemAssistant.parseCommands("open Instagram and like this post")
        assertEquals(1, igLike.size)
        assertEquals(SystemIntentKind.SOCIAL_ACTION, igLike[0].kind)
        assertEquals("like", igLike[0].primaryArg)
        assertEquals("Instagram", igLike[0].secondaryArg)
    }

    @Test
    fun `web knowledge client sanitizes public urls and parses search snippets`() {
        assertEquals("https://www.tradingview.com/chart/", JarvisSystemAssistant.extractDirectUrlOrDomain("Open www.tradingview.com/chart/ please"))
        assertNull(com.example.data.remote.WebKnowledgeClient.sanitizePublicHttpUrl("javascript:alert(1)"))
        assertNull(com.example.data.remote.WebKnowledgeClient.sanitizePublicHttpUrl("http://localhost:8080/admin"))
        assertNull(com.example.data.remote.WebKnowledgeClient.sanitizePublicHttpUrl("http://192.168.1.50/router"))
        assertEquals(
            "https://example.org/docs",
            com.example.data.remote.WebKnowledgeClient.sanitizePublicHttpUrl("https://example.org/docs")
        )

        val sampleHtml = """
            <div class="result">
              <a class="result__a" href="https://duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.exness.com%2F">Exness Official Site</a>
              <a class="result__snippet">Global multi-asset trading platform overview.</a>
            </div>
        """.trimIndent()
        val parsed = com.example.data.remote.WebKnowledgeClient(okhttp3.OkHttpClient()).parseDuckDuckGoHtml(sampleHtml)
        assertEquals(1, parsed.size)
        assertEquals("Exness Official Site", parsed.first().title)
        assertEquals("https://www.exness.com/", parsed.first().url)
    }

    @Test
    fun `secrets config normalizes bearer tokens, quotes, and supabase urls`() {
        assertEquals("tok_xyz", SecretsConfig.cleanSecret("  'Bearer tok_xyz\n' "))
        assertNull(SecretsConfig.cleanSecret("MY_SUPABASE_ANON_KEY"))
        assertNull(SecretsConfig.cleanSecret("your_token"))
        assertEquals("https://abc.supabase.co", SecretsConfig.normalizeHttpsUrl("abc.supabase.co/rest/v1/"))
        assertEquals("https://abc.supabase.co", SecretsConfig.normalizeHttpsUrl("abc"))
    }

    @Test
    fun `system assistant parses cross-platform messaging, social navigation, visual overlays, learning, and voice lock intents`() {
        val waText = JarvisSystemAssistant.parseCommand("Text Alex hey how are you on WhatsApp")
        assertEquals(SystemIntentKind.TEXT_CONTACT, waText?.kind)
        assertEquals("WhatsApp", waText?.primaryArg)
        assertEquals("Alex|hey how are you", waText?.secondaryArg)

        val snapText = JarvisSystemAssistant.parseCommand("Message Sarah on Snapchat saying meet me at 5")
        assertEquals(SystemIntentKind.TEXT_CONTACT, snapText?.kind)
        assertEquals("Snapchat", snapText?.primaryArg)
        assertEquals("Sarah|meet me at 5", snapText?.secondaryArg)

        val igDm = JarvisSystemAssistant.parseCommand("DM John on Instagram saying thanks")
        assertEquals(SystemIntentKind.TEXT_CONTACT, igDm?.kind)
        assertEquals("Instagram", igDm?.primaryArg)
        assertEquals("John|thanks", igDm?.secondaryArg)

        val likePost = JarvisSystemAssistant.parseCommand("Like this post")
        assertEquals(SystemIntentKind.SOCIAL_ACTION, likePost?.kind)
        assertEquals("like", likePost?.primaryArg)

        val repostX = JarvisSystemAssistant.parseCommand("Repost on X")
        assertEquals(SystemIntentKind.SOCIAL_ACTION, repostX?.kind)
        assertEquals("repost", repostX?.primaryArg)
        assertEquals("X", repostX?.secondaryArg)

        val scrollTikTok = JarvisSystemAssistant.parseCommand("Scroll TikTok")
        assertEquals(SystemIntentKind.SOCIAL_ACTION, scrollTikTok?.kind)
        assertEquals("scroll_down", scrollTikTok?.primaryArg)
        assertEquals("TikTok", scrollTikTok?.secondaryArg)

        val nextVideo = JarvisSystemAssistant.parseCommand("Next video")
        assertEquals(SystemIntentKind.SOCIAL_ACTION, nextVideo?.kind)
        assertEquals("scroll_down", nextVideo?.primaryArg)

        val igDms = JarvisSystemAssistant.parseCommand("Open my DMs on Instagram")
        assertEquals(SystemIntentKind.SOCIAL_ACTION, igDms?.kind)
        assertEquals("dms", igDms?.primaryArg)
        assertEquals("Instagram", igDms?.secondaryArg)

        val studyDevice = JarvisSystemAssistant.parseCommand("Study my device")
        assertEquals(SystemIntentKind.STUDY_DEVICE, studyDevice?.kind)

        val showTaps = JarvisSystemAssistant.parseCommand("Show taps")
        assertEquals(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, showTaps?.kind)
        assertEquals("tap", showTaps?.primaryArg)
        assertEquals("true", showTaps?.secondaryArg)

        val hideHighlights = JarvisSystemAssistant.parseCommand("Hide highlights")
        assertEquals(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, hideHighlights?.kind)
        assertEquals("highlight", hideHighlights?.primaryArg)
        assertEquals("false", hideHighlights?.secondaryArg)

        val checkVoice = JarvisSystemAssistant.parseCommand("Check my voice")
        assertEquals(SystemIntentKind.VERIFY_VOICE, checkVoice?.kind)

        val briefing = JarvisSystemAssistant.parseCommand("Daily briefing")
        assertEquals(SystemIntentKind.DAILY_BRIEFING, briefing?.kind)

        val (stripped, richActions) = JarvisSystemAssistant.extractAndStripAiActions(
            "Let me handle that now, Sir. [ACTION:TEXT_CONTACT|WhatsApp|Alex|Hey] [ACTION:SOCIAL_ACTION|like|instagram] [ACTION:CLICK_INDEX|3]"
        )
        assertEquals("Let me handle that now, Sir.", stripped)
        assertEquals(3, richActions.size)
        assertEquals(SystemIntentKind.TEXT_CONTACT, richActions[0].kind)
        assertEquals("WhatsApp", richActions[0].primaryArg)
        assertEquals("Alex|Hey", richActions[0].secondaryArg)
        assertEquals(SystemIntentKind.SOCIAL_ACTION, richActions[1].kind)
        assertEquals(SystemIntentKind.CLICK_NODE_INDEX, richActions[2].kind)
        assertEquals("3", richActions[2].primaryArg)

        val snapshot = com.example.data.remote.NvidiaNimClient.LiveContextSnapshot(
            activeScreenSummary = "com.instagram.android",
            deviceKnowledgeSummary = "18 apps studied",
            indexedScreenMap = "[#1] Like (clickable)"
        )
        assertEquals("18 apps studied", snapshot.deviceKnowledgeSummary)
        assertEquals("[#1] Like (clickable)", snapshot.indexedScreenMap)
    }

    @Test
    fun `system assistant parses mini orb lifecycle, mute, app install, notifications, media, news, camera, and action tags`() {
        val toMini = JarvisSystemAssistant.parseCommand("Switch to Mini Orb")
        assertEquals(SystemIntentKind.SWITCH_TO_MINI_ORB, toMini?.kind)

        val toFull = JarvisSystemAssistant.parseCommand("Open full app")
        assertEquals(SystemIntentKind.OPEN_FULL_APP, toFull?.kind)

        val stayHere = JarvisSystemAssistant.parseCommand("Stay here")
        assertEquals(SystemIntentKind.ORB_CONTROL, stayHere?.kind)
        assertEquals("stay_here", stayHere?.primaryArg)

        val sleepOrb = JarvisSystemAssistant.parseCommand("Close the orb")
        assertEquals(SystemIntentKind.ORB_CONTROL, sleepOrb?.kind)
        assertEquals("sleep", sleepOrb?.primaryArg)

        val muteCmd = JarvisSystemAssistant.parseCommand("Mute mic")
        assertEquals(SystemIntentKind.MUTE_MIC, muteCmd?.kind)
        assertEquals("mute", muteCmd?.primaryArg)

        val unmuteCmd = JarvisSystemAssistant.parseCommand("Unmute")
        assertEquals(SystemIntentKind.MUTE_MIC, unmuteCmd?.kind)
        assertEquals("unmute", unmuteCmd?.primaryArg)

        val installCmd = JarvisSystemAssistant.parseCommand("Install Spotify")
        assertEquals(SystemIntentKind.INSTALL_APP, installCmd?.kind)
        assertEquals("Spotify", installCmd?.primaryArg)

        val notifCmd = JarvisSystemAssistant.parseCommand("Check my notifications")
        assertEquals(SystemIntentKind.READ_NOTIFICATIONS, notifCmd?.kind)

        val missedCallsCmd = JarvisSystemAssistant.parseCommand("Any missed calls")
        assertEquals(SystemIntentKind.READ_NOTIFICATIONS, missedCallsCmd?.kind)

        val playSpotify = JarvisSystemAssistant.parseCommand("Play jazz on Spotify")
        assertEquals(SystemIntentKind.MEDIA_PLAY_SEARCH, playSpotify?.kind)
        assertEquals("jazz", playSpotify?.primaryArg)
        assertEquals("Spotify", playSpotify?.secondaryArg)

        val newsCmd = JarvisSystemAssistant.parseCommand("Latest Kenyan news")
        assertEquals(SystemIntentKind.NEWS_RESEARCH, newsCmd?.kind)

        val selfieCmd = JarvisSystemAssistant.parseCommand("Take a selfie")
        assertEquals(SystemIntentKind.OPEN_CAMERA, selfieCmd?.kind)
        assertEquals("selfie", selfieCmd?.primaryArg)

        val reelsCmd = JarvisSystemAssistant.parseCommand("Open Reels")
        assertEquals(SystemIntentKind.SOCIAL_ACTION, reelsCmd?.kind)
        assertEquals("reels", reelsCmd?.primaryArg)

        val (stripped, actions) = JarvisSystemAssistant.extractAndStripAiActions(
            "Handling it now, Sir. [ACTION:FLOATING_ORB|open] [ACTION:MINI_ORB|open] [ACTION:INSTALL_APP|Spotify] [ACTION:READ_NOTIFICATIONS] [ACTION:NEWS_RESEARCH|Kenya] [ACTION:CAMERA|selfie]"
        )
        assertEquals("Handling it now, Sir.", stripped)
        assertEquals(6, actions.size)
        assertEquals(SystemIntentKind.FLOATING_ORB, actions[0].kind)
        assertEquals(SystemIntentKind.SWITCH_TO_MINI_ORB, actions[1].kind)
        assertEquals(SystemIntentKind.INSTALL_APP, actions[2].kind)
        assertEquals("Spotify", actions[2].primaryArg)
        assertEquals(SystemIntentKind.READ_NOTIFICATIONS, actions[3].kind)
        assertEquals(SystemIntentKind.NEWS_RESEARCH, actions[4].kind)
        assertEquals("Kenya", actions[4].primaryArg)
        assertEquals(SystemIntentKind.OPEN_CAMERA, actions[5].kind)
        assertEquals("selfie", actions[5].primaryArg)
    }

    @Test
    fun `voice catalog exposes seven distinct Magpie neural voices`() {
        val voices = com.example.domain.model.VoicePersonality.entries
        assertEquals(10, voices.size)
        assertEquals(10, voices.map { it.nimVoiceName }.distinct().size)
        assertEquals(10, voices.map { it.label }.distinct().size)
        voices.forEach { voice ->
            assertTrue(voice.label.isNotBlank())
            assertTrue(voice.nimVoiceName.startsWith("Magpie-Multilingual.EN-US."))
        }
    }

    @Test
    fun `system assistant parses keyboard key presses, tabs, power sleep shutdown restart, and unlock commands`() {
        val enterKey = JarvisSystemAssistant.parseCommand("Press enter")
        assertEquals(SystemIntentKind.PRESS_KEY, enterKey?.kind)
        assertEquals("enter", enterKey?.primaryArg?.lowercase())

        val backspaceKey = JarvisSystemAssistant.parseCommand("Tap backspace key")
        assertEquals(SystemIntentKind.PRESS_KEY, backspaceKey?.kind)
        assertEquals("backspace", backspaceKey?.primaryArg?.lowercase())

        val tabCmd = JarvisSystemAssistant.parseCommand("Switch to Chats tab")
        assertEquals(SystemIntentKind.TAP_TEXT, tabCmd?.kind)
        assertEquals("Chats", tabCmd?.primaryArg)

        val tapTabCmd = JarvisSystemAssistant.parseCommand("Tap Updates tab")
        assertEquals(SystemIntentKind.TAP_TEXT, tapTabCmd?.kind)
        assertEquals("Updates", tapTabCmd?.primaryArg)

        val sleepDevice = JarvisSystemAssistant.parseCommand("Make the device sleep")
        assertEquals(SystemIntentKind.DEVICE_POWER, sleepDevice?.kind)
        assertEquals("sleep", sleepDevice?.primaryArg)

        val lockScreen = JarvisSystemAssistant.parseCommand("Lock my screen")
        assertEquals(SystemIntentKind.DEVICE_POWER, lockScreen?.kind)
        assertEquals("sleep", lockScreen?.primaryArg)

        val shutdownDevice = JarvisSystemAssistant.parseCommand("Shut down phone")
        assertEquals(SystemIntentKind.DEVICE_POWER, shutdownDevice?.kind)
        assertEquals("shutdown", shutdownDevice?.primaryArg)

        val restartDevice = JarvisSystemAssistant.parseCommand("Restart the phone")
        assertEquals(SystemIntentKind.DEVICE_POWER, restartDevice?.kind)
        assertEquals("restart", restartDevice?.primaryArg)

        val unlockDevice = JarvisSystemAssistant.parseCommand("Open the device")
        assertEquals(SystemIntentKind.UNLOCK_DEVICE, unlockDevice?.kind)

        val unlockPhone = JarvisSystemAssistant.parseCommand("Unlock my phone")
        assertEquals(SystemIntentKind.UNLOCK_DEVICE, unlockPhone?.kind)

        val (stripped, actions) = JarvisSystemAssistant.extractAndStripAiActions(
            "Right away, Sir. [ACTION:PRESS_KEY|enter] [ACTION:DEVICE_POWER|restart] [ACTION:UNLOCK_DEVICE]"
        )
        assertEquals("Right away, Sir.", stripped)
        assertEquals(3, actions.size)
        assertEquals(SystemIntentKind.PRESS_KEY, actions[0].kind)
        assertEquals("enter", actions[0].primaryArg)
        assertEquals(SystemIntentKind.DEVICE_POWER, actions[1].kind)
        assertEquals("restart", actions[1].primaryArg)
        assertEquals(SystemIntentKind.UNLOCK_DEVICE, actions[2].kind)
    }

    @Test
    fun `offline assistant engine evaluates math and greets locally including stt variants`() {
        assertEquals("25 * 4 = 100", com.example.assistant.OfflineAssistantEngine.tryEvaluateMath("what is 25 times 4"))
        assertEquals("15% of 200 is 30", com.example.assistant.OfflineAssistantEngine.tryEvaluateMath("calculate 15% of 200"))
        assertEquals("Division by zero is undefined", com.example.assistant.OfflineAssistantEngine.tryEvaluateMath("10 / 0"))
        assertNull(com.example.assistant.OfflineAssistantEngine.tryEvaluateMath("explain quantum entanglement"))

        assertTrue(com.example.assistant.OfflineAssistantEngine.canHandleLocally("hello Jerry", emptyList(), null))
        assertTrue(com.example.assistant.OfflineAssistantEngine.canHandleLocally("Hey Zyrax!", emptyList(), null))
        assertTrue(com.example.assistant.OfflineAssistantEngine.canHandleLocally("what is 12 + 8", emptyList(), null))
        assertTrue(com.example.assistant.OfflineAssistantEngine.canHandleLocally("what time is it", emptyList(), null))
        assertTrue(com.example.assistant.OfflineAssistantEngine.canHandleLocally("read my screen", emptyList(), "WhatsApp open"))
        assertEquals(
            false,
            com.example.assistant.OfflineAssistantEngine.canHandleLocally("summarize quantum field theory", emptyList(), null)
        )
    }

    @Test
    fun `scheduled automation parser handles timed tasks, list, cancel, and HUD_TITLE tags`() {
        val now = 1_760_000_000_000L
        val relativeTask = com.example.assistant.ScheduledAutomationEngine.parseScheduleCommand(
            "In 15 minutes remind me to check my emails",
            nowMs = now
        )
        assertNotNull(relativeTask)
        assertEquals(now + 15 * 60_000L, relativeTask!!.triggerAtMs)
        assertTrue(relativeTask.commandPrompt.contains("check my emails", ignoreCase = true))

        val dailyBrief = JarvisSystemAssistant.parseCommand("Every morning at 8:00 AM give me my daily briefing")
        assertEquals(SystemIntentKind.SCHEDULE_TASK, dailyBrief?.kind)
        assertTrue(dailyBrief?.primaryArg?.contains("|true|") == true)

        val listCmd = JarvisSystemAssistant.parseCommand("List my automations")
        assertEquals(SystemIntentKind.LIST_AUTOMATIONS, listCmd?.kind)

        val cancelCmd = JarvisSystemAssistant.parseCommand("Cancel automation daily briefing")
        assertEquals(SystemIntentKind.CANCEL_AUTOMATION, cancelCmd?.kind)
        assertEquals("daily briefing", cancelCmd?.primaryArg)

        val (hudClean, hudTitle) = JarvisSystemAssistant.extractHudTitleAndClean(
            "Queued your morning routine, Sir. [HUD_TITLE:Morning Brief Armed] [ACTION:SCHEDULE_TASK|07:30|true|Morning Brief|Daily briefing]"
        )
        assertEquals("Morning Brief Armed", hudTitle)
        val (fullyClean, actions) = JarvisSystemAssistant.extractAndStripAiActions(hudClean)
        assertEquals("Queued your morning routine, Sir.", fullyClean)
        assertEquals(1, actions.size)
        assertEquals(SystemIntentKind.SCHEDULE_TASK, actions.first().kind)
    }

    @Test
    fun `hud intelligence dynamically switches headlines and generates real mission suggestions`() {
        val voiceSpot = com.example.assistant.JarvisHudIntelligence.buildSpotlight(
            partialVoiceText = "open whatsapp and text alex",
            isListening = true,
            isProcessing = false,
            isSpeaking = false,
            isExecuting = false,
            isMicMuted = false,
            lastUserPrompt = "",
            aiChosenHeadline = null,
            taskProgressTitle = "",
            pendingConfirmationSummary = null,
            isOnline = true,
            batteryPercent = 82,
            isCharging = false,
            unreadNotificationCount = 0,
            learnedAppsCount = 12,
            memoriesCount = 3,
            activeAutomations = emptyList(),
            recentMemories = emptyList(),
            rotationTick = 0
        )
        assertEquals("VOICE STREAM ACTIVE", voiceSpot.kicker)
        assertTrue(voiceSpot.headline.contains("Open whatsapp", ignoreCase = true))

        val aiSpot = com.example.assistant.JarvisHudIntelligence.buildSpotlight(
            partialVoiceText = "",
            isListening = false,
            isProcessing = true,
            isSpeaking = false,
            isExecuting = false,
            isMicMuted = false,
            lastUserPrompt = "Check market status",
            aiChosenHeadline = "Live Market Radar",
            taskProgressTitle = "",
            pendingConfirmationSummary = null,
            isOnline = true,
            batteryPercent = 82,
            isCharging = false,
            unreadNotificationCount = 2,
            learnedAppsCount = 12,
            memoriesCount = 3,
            activeAutomations = emptyList(),
            recentMemories = emptyList(),
            rotationTick = 0
        )
        assertEquals("NEURAL PROCESSING", aiSpot.kicker)
        assertTrue(aiSpot.headline.contains("Live Market Radar"))

        val suggestions = com.example.assistant.JarvisHudIntelligence.buildAutogeneratedSuggestions(
            isOnline = true,
            batteryPercent = 18,
            unreadNotificationCount = 3,
            learnedAppsCount = 0,
            activeAutomations = emptyList(),
            learnedApps = emptyList()
        )
        assertTrue(suggestions.any { it.id == "triage_alerts" })
        assertTrue(suggestions.any { it.id == "schedule_morning_brief" })
    }

    @Test
    fun `lfm25 engine builds compact system prompt, formats history, and cleans model tags`() {
        val sysPrompt = com.example.assistant.LocalLfmLlmEngine.buildCompactSystemPrompt(
            memories = listOf(
                com.example.data.local.MemoryFactEntity(
                    id = 1L,
                    category = "preference",
                    summary = "Prefers concise responses",
                    createdAtMs = 1L
                )
            ),
            snapshot = com.example.data.remote.NvidiaNimClient.LiveContextSnapshot(
                activeScreenSummary = "Settings screen",
                deviceKnowledgeSummary = "12 apps indexed"
            )
        )
        assertTrue(sysPrompt.contains("LFM2.5-1.2B"))
        assertTrue(sysPrompt.contains("Prefers concise responses"))
        assertTrue(sysPrompt.contains("12 apps indexed"))

        val history = listOf(
            com.example.data.local.ConversationMessageEntity(id = 1L, role = "user", content = "Hello ZYRAX", modelUsed = "user", isVoice = true, timestampMs = 10L),
            com.example.data.local.ConversationMessageEntity(id = 2L, role = "assistant", content = "Good evening, Sir.", modelUsed = "LFM2.5-1.2B", isVoice = true, timestampMs = 20L),
            com.example.data.local.ConversationMessageEntity(id = 3L, role = "user", content = "What is 9 times 9?", modelUsed = "user", isVoice = true, timestampMs = 30L)
        )
        val formatted = com.example.assistant.LocalLfmLlmEngine.formatPromptWithHistory(
            "What is 9 times 9?",
            history
        )
        assertTrue(formatted.contains("Sir: Hello ZYRAX"))
        assertTrue(formatted.contains("ZYRAX: Good evening, Sir."))
        assertTrue(formatted.endsWith("Sir: What is 9 times 9?"))

        val cleaned = com.example.assistant.LocalLfmLlmEngine.cleanLfmOutput(
            "<think>internal reasoning</think>Assistant: That equals 81, Sir.<|im_end|>"
        )
        assertEquals("That equals 81, Sir.", cleaned)
    }

    @Test
    fun `vosk offline speech recognizer parses partial and final json safely`() {
        assertEquals(
            "hey zyrax",
            com.example.voice.VoskOfflineSpeechRecognizer.parseVoskField(
                """{"partial" : " hey zyrax "}""",
                "partial"
            )
        )
        assertEquals(
            "open settings",
            com.example.voice.VoskOfflineSpeechRecognizer.parseVoskField(
                """{"text" : "open settings"}""",
                "text"
            )
        )
        assertEquals(
            "",
            com.example.voice.VoskOfflineSpeechRecognizer.parseVoskField("not-valid-json", "text")
        )
    }

    @Test
    fun `offline model manager extracts valid zip stripping top folder and blocks zip slip`() {
        val tempRoot = java.nio.file.Files.createTempDirectory("jarvis_zip_test").toFile()
        try {
            val validZip = java.io.File(tempRoot, "valid.zip")
            java.util.zip.ZipOutputStream(java.io.FileOutputStream(validZip)).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("vosk-model-small-en-us-0.15/conf/model.conf"))
                zos.write("beam=13.0\n".toByteArray())
                zos.closeEntry()
            }
            val destValid = java.io.File(tempRoot, "dest_valid").apply { mkdirs() }
            com.example.assistant.OfflineModelManager.extractZipSafely(validZip, destValid, stripTopFolder = true)
            assertTrue(java.io.File(destValid, "conf/model.conf").exists())

            val evilZip = java.io.File(tempRoot, "evil.zip")
            java.util.zip.ZipOutputStream(java.io.FileOutputStream(evilZip)).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("top/../../escaped.txt"))
                zos.write("bad".toByteArray())
                zos.closeEntry()
            }
            val destEvil = java.io.File(tempRoot, "dest_evil").apply { mkdirs() }
            var blocked = false
            try {
                com.example.assistant.OfflineModelManager.extractZipSafely(evilZip, destEvil, stripTopFolder = true)
            } catch (_: SecurityException) {
                blocked = true
            }
            assertTrue("Zip-Slip path traversal must throw SecurityException", blocked)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `secrets config rejects placeholders and strips quotes on nvidia nim keys`() {
        assertNull(SecretsConfig.cleanSecret("MY_NVIDIA_NIM_API_KEY"))
        assertNull(SecretsConfig.cleanSecret(""))
        assertEquals("nvapi-sample-1234", SecretsConfig.cleanSecret("  \"Bearer nvapi-sample-1234\"  "))
    }

    @Test
    fun `accessibility diagnostics resolves all 6 distinct real health states without false operational status`() {
        assertEquals(
            com.example.assistant.AccessibilityHealthState.PERMISSION_DISABLED,
            com.example.assistant.AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = false,
                isConnecting = false,
                isServiceConnected = false,
                hasOperationalProof = false,
                malfunctionRecorded = false
            )
        )
        assertEquals(
            com.example.assistant.AccessibilityHealthState.PERMISSION_ENABLED_NOT_CONNECTED,
            com.example.assistant.AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = true,
                isConnecting = false,
                isServiceConnected = false,
                hasOperationalProof = false,
                malfunctionRecorded = false
            )
        )
        assertEquals(
            com.example.assistant.AccessibilityHealthState.CONNECTING,
            com.example.assistant.AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = true,
                isConnecting = true,
                isServiceConnected = false,
                hasOperationalProof = false,
                malfunctionRecorded = false
            )
        )
        assertEquals(
            com.example.assistant.AccessibilityHealthState.CONNECTED,
            com.example.assistant.AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = true,
                isConnecting = false,
                isServiceConnected = true,
                hasOperationalProof = false,
                malfunctionRecorded = false
            )
        )
        assertEquals(
            com.example.assistant.AccessibilityHealthState.OPERATIONAL,
            com.example.assistant.AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = true,
                isConnecting = false,
                isServiceConnected = true,
                hasOperationalProof = true,
                malfunctionRecorded = false
            )
        )
        assertEquals(
            com.example.assistant.AccessibilityHealthState.MALFUNCTION_DETECTED,
            com.example.assistant.AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = true,
                isConnecting = false,
                isServiceConnected = false,
                hasOperationalProof = false,
                malfunctionRecorded = true
            )
        )
        assertEquals(
            com.example.assistant.AccessibilityHealthState.MALFUNCTION_DETECTED,
            com.example.assistant.AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = true,
                isConnecting = false,
                isServiceConnected = true,
                hasOperationalProof = true,
                malfunctionRecorded = true
            )
        )
    }

    @Test
    fun `accessibility diagnostics redacts quoted strings in recorded non-fatal error summaries`() {
        com.example.assistant.AccessibilityDiagnostics.resetForTesting()
        com.example.assistant.AccessibilityDiagnostics.recordNonFatalError(
            "clickNodeByText",
            IllegalStateException("Node text \"secret-otp-9942\" is stale")
        )
        val logs = com.example.assistant.AccessibilityDiagnostics.recentEvents.value
        assertTrue(logs.any { it.contains("clickNodeByText") && !it.contains("secret-otp-9942") && it.contains("<redacted>") })
    }

    @Test
    fun `system assistant parses conversational intent, settings close and toggle, multi-touch, free-roam scroll, and capability delegation`() {
        // Conversational lock/sleep
        assertEquals(SystemIntentKind.DEVICE_POWER, JarvisSystemAssistant.parseCommand("Lock it")?.kind)
        assertEquals("sleep", JarvisSystemAssistant.parseCommand("I'm done using my phone")?.primaryArg)

        // Settings close & toggle + preserved open
        val closeWifi = JarvisSystemAssistant.parseCommand("Close Wi-Fi settings")
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, closeWifi?.kind)
        assertEquals("wifi", closeWifi?.primaryArg)
        assertEquals("close", closeWifi?.secondaryArg)

        val offBt = JarvisSystemAssistant.parseCommand("Turn off Bluetooth")
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, offBt?.kind)
        assertEquals("bluetooth", offBt?.primaryArg)
        assertEquals("off", offBt?.secondaryArg)

        val darkOn = JarvisSystemAssistant.parseCommand("Enable dark mode")
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, darkOn?.kind)
        assertEquals("dark theme", darkOn?.primaryArg)
        assertEquals("on", darkOn?.secondaryArg)

        val openWifi = JarvisSystemAssistant.parseCommand("Open Wi-Fi settings")
        assertEquals(SystemIntentKind.OPEN_SETTINGS, openWifi?.kind)
        assertEquals("wifi", openWifi?.primaryArg)

        // Show tap / scrolling toggles
        val showScrolling = JarvisSystemAssistant.parseCommand("Show scrolling")
        assertEquals(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, showScrolling?.kind)
        assertEquals("scroll", showScrolling?.primaryArg)
        assertEquals("true", showScrolling?.secondaryArg)

        val hideTaps = JarvisSystemAssistant.parseCommand("Turn off taps")
        assertEquals(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, hideTaps?.kind)
        assertEquals("tap", hideTaps?.primaryArg)
        assertEquals("false", hideTaps?.secondaryArg)

        // Multi-touch
        val zoomIn = JarvisSystemAssistant.parseCommand("Zoom in")
        assertEquals(SystemIntentKind.MULTI_TOUCH, zoomIn?.kind)
        assertEquals("pinch_out", zoomIn?.primaryArg)

        val twoFingerLeft = JarvisSystemAssistant.parseCommand("Two-finger scroll left")
        assertEquals(SystemIntentKind.MULTI_TOUCH, twoFingerLeft?.kind)
        assertEquals("two_finger_scroll_left", twoFingerLeft?.primaryArg)

        val threeTap = JarvisSystemAssistant.parseCommand("Three-finger tap")
        assertEquals(SystemIntentKind.MULTI_TOUCH, threeTap?.kind)
        assertEquals("multi_finger_tap", threeTap?.primaryArg)
        assertEquals("3", threeTap?.secondaryArg)

        // Free-roam scroll (horizontal, diagonal, continuous, stop, top)
        val scrollLeft = JarvisSystemAssistant.parseCommand("Scroll left")
        assertEquals(SystemIntentKind.FREE_ROAM_SCROLL, scrollLeft?.kind)
        assertEquals("left", scrollLeft?.primaryArg)

        val diagScroll = JarvisSystemAssistant.parseCommand("Scroll diagonally up left")
        assertEquals(SystemIntentKind.FREE_ROAM_SCROLL, diagScroll?.kind)
        assertEquals("up_left", diagScroll?.primaryArg)

        val keepDown = JarvisSystemAssistant.parseCommand("Keep scrolling down")
        assertEquals(SystemIntentKind.FREE_ROAM_SCROLL, keepDown?.kind)
        assertEquals("down", keepDown?.primaryArg)
        assertEquals("continuous", keepDown?.secondaryArg)

        val stopScroll = JarvisSystemAssistant.parseCommand("Stop scrolling")
        assertEquals(SystemIntentKind.FREE_ROAM_SCROLL, stopScroll?.kind)
        assertEquals("stop", stopScroll?.primaryArg)

        val topScroll = JarvisSystemAssistant.parseCommand("Scroll to top")
        assertEquals(SystemIntentKind.FREE_ROAM_SCROLL, topScroll?.kind)
        assertEquals("top", topScroll?.primaryArg)

        // Capability delegation (alarm without time, trading, marketing, entertainment)
        val vagueAlarm = JarvisSystemAssistant.parseCommand("Set an alarm for me")
        assertEquals(SystemIntentKind.DELEGATE_CAPABILITY, vagueAlarm?.kind)
        assertEquals("alarm", vagueAlarm?.primaryArg)

        val tradeIntent = JarvisSystemAssistant.parseCommand("I want to trade")
        assertEquals(SystemIntentKind.DELEGATE_CAPABILITY, tradeIntent?.kind)
        assertEquals("trading", tradeIntent?.primaryArg)

        val marketingApp = JarvisSystemAssistant.parseCommand("Open a marketing app")
        assertEquals(SystemIntentKind.DELEGATE_CAPABILITY, marketingApp?.kind)
        assertEquals("marketing", marketingApp?.primaryArg)

        val entApp = JarvisSystemAssistant.parseCommand("Open an entertainment app")
        assertEquals(SystemIntentKind.DELEGATE_CAPABILITY, entApp?.kind)
        assertEquals("entertainment", entApp?.primaryArg)

        // New AI action tags
        val (cleanReply, parsedTags) = JarvisSystemAssistant.extractAndStripAiActions(
            "Right away, Sir. [ACTION:DEVICE_SETTING|wifi|close] [ACTION:MULTI_TOUCH|pinch_out|1.2] [ACTION:FREE_SCROLL|right|continuous] [ACTION:VISUAL_FEEDBACK|scroll|on] [ACTION:DELEGATE_CAPABILITY|trading|check charts]"
        )
        assertEquals("Right away, Sir.", cleanReply)
        assertEquals(5, parsedTags.size)
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, parsedTags[0].kind)
        assertEquals("wifi", parsedTags[0].primaryArg)
        assertEquals("close", parsedTags[0].secondaryArg)
        assertEquals(SystemIntentKind.MULTI_TOUCH, parsedTags[1].kind)
        assertEquals(SystemIntentKind.FREE_ROAM_SCROLL, parsedTags[2].kind)
        assertEquals("right", parsedTags[2].primaryArg)
        assertEquals("continuous", parsedTags[2].secondaryArg)
        assertEquals(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, parsedTags[3].kind)
        assertEquals(SystemIntentKind.DELEGATE_CAPABILITY, parsedTags[4].kind)
    }

    @Test
    fun `device learning classifies trading, marketing, entertainment, messaging, social, and system apps`() {
        assertEquals("Trading", com.example.assistant.DeviceLearningEngine.classifyApp("TradingView", "com.tradingview.tradingviewapp"))
        assertEquals("Marketing", com.example.assistant.DeviceLearningEngine.classifyApp("Canva", "com.canva.editor"))
        assertEquals("Entertainment", com.example.assistant.DeviceLearningEngine.classifyApp("Netflix", "com.netflix.mediaclient"))
        assertEquals("Messaging", com.example.assistant.DeviceLearningEngine.classifyApp("WhatsApp", "com.whatsapp"))
        assertEquals("Social", com.example.assistant.DeviceLearningEngine.classifyApp("Instagram", "com.instagram.android"))
        assertEquals("System", com.example.assistant.DeviceLearningEngine.classifyApp("Clock", "com.google.android.deskclock"))
    }

    @Test
    fun `accessibility subprocess detection and non-accessibility error isolation protect health state`() {
        assertTrue(JarvisApplication.isAccessibilitySubprocess("com.aistudio.jarvisai.xk9m2q:a11y"))
        assertEquals(false, JarvisApplication.isAccessibilitySubprocess("com.aistudio.jarvisai.xk9m2q"))

        com.example.assistant.AccessibilityDiagnostics.resetForTesting()
        com.example.assistant.AccessibilityDiagnostics.recordNonFatalError(
            operation = "OrbOverlayNonFatal",
            throwable = IllegalStateException("Main process transient error"),
            affectsAccessibilityHealth = false
        )
        assertNull(com.example.assistant.AccessibilityDiagnostics.lastFailureReason.value)
        assertEquals(
            com.example.assistant.AccessibilityHealthState.OPERATIONAL,
            com.example.assistant.AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = true,
                isConnecting = false,
                isServiceConnected = true,
                hasOperationalProof = true,
                malfunctionRecorded = false
            )
        )
    }

    @Test
    fun `time-aware greeting generator produces morning report with ideas and respects day periods`() {
        val engine = com.example.assistant.OfflineAssistantEngine
        assertEquals("Good morning", engine.timeOfDayGreeting(7))
        assertEquals("Good afternoon", engine.timeOfDayGreeting(14))
        assertEquals("Good evening", engine.timeOfDayGreeting(19))
        assertEquals("Good night", engine.timeOfDayGreeting(23))
        assertEquals("Good night", engine.timeOfDayGreeting(2))

        val morningReport = engine.buildTimeAwareGreetingReport(
            hourOfDay = 8,
            telemetrySummary = "System telemetry, Sir: Battery 88%, Network Wi-Fi Connected, Media Volume 50%.",
            unreadCount = 3,
            missedCallsCount = 1,
            automationsCount = 1,
            nextAutomationTitle = "Market Open Check",
            learnedAppsCount = 24,
            habitsCount = 5,
            topAppName = "WhatsApp",
            batteryPercent = 88,
            isOnline = true
        )
        assertTrue(morningReport.startsWith("Good morning, Sir."))
        assertTrue(morningReport.contains("morning report", ignoreCase = true))
        assertTrue(morningReport.contains("3 unread alerts"))
        assertTrue(morningReport.contains("1 missed call"))
        assertTrue(morningReport.contains("Market Open Check"))
        assertTrue(morningReport.contains("Idea", ignoreCase = true))

        val eveningReport = engine.buildTimeAwareGreetingReport(
            hourOfDay = 19,
            batteryPercent = 18,
            isOnline = true
        )
        assertTrue(eveningReport.startsWith("Good evening, Sir."))
        assertTrue(eveningReport.contains("battery saver", ignoreCase = true))

        assertTrue(engine.isConversationalGreeting("hi zyrax"))
        assertTrue(engine.isConversationalGreeting("Good morning Zy"))
        assertTrue(engine.isConversationalGreeting("morning report"))
        assertEquals(false, engine.isConversationalGreeting("Open Clock"))
        assertEquals(false, engine.isConversationalGreeting("scroll down"))
    }

    @Test
    fun `voice settings default to Magpie neural voice with robotic device fallback denied`() {
        val defaults = com.example.data.local.JarvisUserSettings()
        assertTrue(defaults.useNvidiaMagpieVoice)
        assertEquals(false, defaults.allowRoboticLocalTtsFallback)
        assertEquals(com.example.domain.model.VoicePersonality.JARVIS_CLASSIC, defaults.voicePersonality)
    }

    @Test
    fun `scroll parser distinguishes subtle slight scrolls from full bottom and top scrolls`() {
        listOf("scroll", "scroll a bit", "scroll slightly", "scroll just a bit").forEach { phrase ->
            val parsed = JarvisSystemAssistant.parseCommand(phrase)
            assertEquals("Expected FREE_ROAM_SCROLL for '$phrase'", SystemIntentKind.FREE_ROAM_SCROLL, parsed?.kind)
            assertEquals("Expected down direction for '$phrase'", "down", parsed?.primaryArg)
            assertEquals("Expected slow mode for '$phrase'", "slow", parsed?.secondaryArg)
        }

        listOf("scroll to bottom", "scroll all the way down", "scroll fully").forEach { phrase ->
            val parsed = JarvisSystemAssistant.parseCommand(phrase)
            assertEquals("Expected FREE_ROAM_SCROLL for '$phrase'", SystemIntentKind.FREE_ROAM_SCROLL, parsed?.kind)
            assertEquals("Expected bottom target for '$phrase'", "bottom", parsed?.primaryArg)
            assertEquals("Expected fast mode for '$phrase'", "fast", parsed?.secondaryArg)
        }

        listOf("scroll to top", "scroll all the way up").forEach { phrase ->
            val parsed = JarvisSystemAssistant.parseCommand(phrase)
            assertEquals("Expected FREE_ROAM_SCROLL for '$phrase'", SystemIntentKind.FREE_ROAM_SCROLL, parsed?.kind)
            assertEquals("Expected top target for '$phrase'", "top", parsed?.primaryArg)
            assertEquals("Expected fast mode for '$phrase'", "fast", parsed?.secondaryArg)
        }
    }

    @Test
    fun `find person parser captures platform person and follow up while avoiding non-person queries`() {
        val findJohn = JarvisSystemAssistant.parseCommand("find John")
        assertEquals(SystemIntentKind.FIND_PERSON, findJohn?.kind)
        assertEquals("|John", findJohn?.primaryArg)
        assertEquals("", findJohn?.secondaryArg)

        val findSarahWa = JarvisSystemAssistant.parseCommand("find Sarah on WhatsApp")
        assertEquals(SystemIntentKind.FIND_PERSON, findSarahWa?.kind)
        assertEquals("WhatsApp|Sarah", findSarahWa?.primaryArg)

        val findAlexAndMsg = JarvisSystemAssistant.parseCommand("find Alex on WhatsApp and message him hey")
        assertEquals(SystemIntentKind.FIND_PERSON, findAlexAndMsg?.kind)
        assertEquals("WhatsApp|Alex", findAlexAndMsg?.primaryArg)
        assertEquals("message him hey", findAlexAndMsg?.secondaryArg)

        val findMaryAndCall = JarvisSystemAssistant.parseCommand("find Mary and call her")
        assertEquals(SystemIntentKind.FIND_PERSON, findMaryAndCall?.kind)
        assertEquals("|Mary", findMaryAndCall?.primaryArg)
        assertEquals("call her", findMaryAndCall?.secondaryArg)

        val openThenFind = JarvisSystemAssistant.parseCommands("open WhatsApp and find Alex and message him hi")
        assertEquals(1, openThenFind.size)
        assertEquals(SystemIntentKind.FIND_PERSON, openThenFind[0].kind)
        assertEquals("WhatsApp|Alex", openThenFind[0].primaryArg)
        assertTrue(openThenFind[0].secondaryArg.contains("message", ignoreCase = true))

        listOf(
            "Find kotlin tutorial on YouTube",
            "Look up BTC on Reddit",
            "Find a trading app",
            "Find out why the sky is blue"
        ).forEach { nonPerson ->
            val parsed = JarvisSystemAssistant.parseCommand(nonPerson)
            assertFalse(
                "Did not expect FIND_PERSON for '$nonPerson'",
                parsed?.kind == SystemIntentKind.FIND_PERSON
            )
        }

        val (cleanReply, tags) = JarvisSystemAssistant.extractAndStripAiActions(
            "On it, Sir. [ACTION:FIND_PERSON|Instagram|Sarah|follow]"
        )
        assertEquals("On it, Sir.", cleanReply)
        assertEquals(1, tags.size)
        assertEquals(SystemIntentKind.FIND_PERSON, tags[0].kind)
        assertEquals("Instagram|Sarah", tags[0].primaryArg)
        assertEquals("follow", tags[0].secondaryArg)
    }

    @Test
    fun `tts trims long leading and trailing silence and splits long replies for fast first audio`() {
        val sampleRate = 44100
        val leadZeroFrames = sampleRate / 2 // 500ms silence
        val activeFrames = sampleRate / 10  // 100ms voiced PCM
        val tailZeroFrames = sampleRate / 2 // 500ms silence
        val totalFrames = leadZeroFrames + activeFrames + tailZeroFrames
        val pcm = ByteArray(totalFrames * 2)
        val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalFrames) {
            val sample: Short = if (i in leadZeroFrames until (leadZeroFrames + activeFrames)) 5000 else 0
            bb.putShort(sample)
        }

        val client = NvidiaMagpieTtsClient(OkHttpClient())
        val trimmed = client.trimSilenceEdges(pcm, sampleRateHz = sampleRate, channels = 1, bitsPerSample = 16)
        assertTrue("Expected silence trimming to cut PCM more than half", trimmed.size < pcm.size / 2)

        val outBb = ByteBuffer.wrap(trimmed).order(ByteOrder.LITTLE_ENDIAN)
        var maxPeak = 0
        while (outBb.remaining() >= 2) {
            val v = kotlin.math.abs(outBb.getShort().toInt())
            if (v > maxPeak) maxPeak = v
        }
        assertEquals(5000, maxPeak)

        val longBriefing = "Good morning, Sir, your systems are all running smoothly across battery and network telemetry today, and I have queued your market summary alongside your upcoming reminders for review whenever you are ready."
        val chunks = JarvisVoiceEngine.splitIntoSpeechSentences(longBriefing)
        assertTrue("Expected multi-chunk streaming split", chunks.size >= 2)
        assertTrue("Expected opening chunk <= 115 chars for instant start", chunks.first().length <= 115)
    }

    @Test
    fun `autonomous loop caps steps below 15 and blocks unrequested system or settings meddling`() {
        assertEquals(7, JarvisCommandCoordinator.computeMaxStepsForGoal("scroll down"))
        assertEquals(
            12,
            JarvisCommandCoordinator.computeMaxStepsForGoal(
                "open WhatsApp and find Alex and message him I am running late"
            )
        )

        assertFalse(
            JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                "scroll down",
                ParsedSystemCommand(SystemIntentKind.DEVICE_SETTING_CONTROL, "wifi", "off")
            )
        )
        assertFalse(
            JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                "find John",
                ParsedSystemCommand(SystemIntentKind.QUICK_SETTINGS_TILE, "bluetooth", "off")
            )
        )
        assertFalse(
            JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                "find John",
                ParsedSystemCommand(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, "tap", "on")
            )
        )
        assertFalse(
            JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                "scroll down",
                ParsedSystemCommand(SystemIntentKind.DEVICE_POWER, "sleep")
            )
        )

        assertTrue(
            JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                "turn off bluetooth",
                ParsedSystemCommand(SystemIntentKind.QUICK_SETTINGS_TILE, "bluetooth", "off")
            )
        )
        assertTrue(
            JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                "turn on show taps",
                ParsedSystemCommand(SystemIntentKind.VISUAL_FEEDBACK_TOGGLE, "tap", "on")
            )
        )
        assertTrue(
            JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                "lock my phone",
                ParsedSystemCommand(SystemIntentKind.DEVICE_POWER, "sleep")
            )
        )
    }

    @Test
    fun `web client parses RSS news items with CDATA, source, pubDate, and filters unsafe links`() {
        val client = WebKnowledgeClient(OkHttpClient())
        val xml = """
            <rss version="2.0"><channel>
                <item>
                    <title><![CDATA[Central Bank Holds Key Rate - Reuters]]></title>
                    <link>https://www.reuters.com/markets/rate-hold</link>
                    <description><![CDATA[<p>Policymakers kept rates steady amid cooling inflation.</p>]]></description>
                    <pubDate>Tue, 01 Dec 2026 08:30:00 GMT</pubDate>
                    <source url="https://www.reuters.com">Reuters</source>
                </item>
                <item>
                    <title>Blocked Javascript Link</title>
                    <link>javascript:alert(1)</link>
                    <description>Unsafe link</description>
                </item>
                <item>
                    <title>AI Breakthrough in Energy Grids</title>
                    <link>https://www.bbc.com/news/tech-ai-grid</link>
                    <description>Grid operators adopt predictive dispatch.</description>
                    <pubDate>Mon, 30 Nov 2026 14:15:00 GMT</pubDate>
                </item>
            </channel></rss>
        """.trimIndent()

        val items = client.parseRssItems(xml, defaultSource = "Google News", maxItems = 5)
        assertEquals(2, items.size)
        assertEquals("Central Bank Holds Key Rate - Reuters", items[0].title)
        assertTrue(items[0].snippet.contains("Reuters:"))
        assertTrue(items[0].snippet.contains("cooling inflation"))
        assertEquals("https://www.reuters.com/markets/rate-hold", items[0].url)
        assertEquals("https://www.bbc.com/news/tech-ai-grid", items[1].url)
        assertTrue(items[1].snippet.contains("Google News:"))
    }

    @Test
    fun `news engine parses latest and custom timeframes and formats natural spoken briefing`() {
        val engine = NewsAndResearchEngine(WebKnowledgeClient(OkHttpClient()))
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 1, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val fixedNow = cal.timeInMillis

        val yest = engine.parseNewsTimeframe("news from yesterday about Kenya", fixedNow)
        assertTrue(yest.label.startsWith("yesterday"))
        assertEquals("2026-11-30", yest.afterIso)
        assertEquals("2026-12-01", yest.beforeIso)
        assertEquals(11 to 30, yest.monthDayPair)

        val lastWeek = engine.parseNewsTimeframe("tech news last week", fixedNow)
        assertEquals("last week", lastWeek.label)
        assertEquals("2026-11-24", lastWeek.afterIso)
        assertEquals("2026-12-02", lastWeek.beforeIso)

        val monthYear = engine.parseNewsTimeframe("market news in November 2024", fixedNow)
        assertEquals("November 2024", monthYear.label)
        assertEquals("2024-11-01", monthYear.afterIso)
        assertEquals("2024-12-01", monthYear.beforeIso)

        val exactDay = engine.parseNewsTimeframe("what happened March 15, 2024", fixedNow)
        assertEquals("March 15, 2024", exactDay.label)
        assertEquals("2024-03-15", exactDay.afterIso)
        assertEquals("2024-03-16", exactDay.beforeIso)
        assertEquals(3 to 15, exactDay.monthDayPair)

        val pastYear = engine.parseNewsTimeframe("what happened in 2022", fixedNow)
        assertEquals("2022", pastYear.label)
        assertEquals("2022-01-01", pastYear.afterIso)
        assertEquals("2023-01-01", pastYear.beforeIso)

        val daysAgo = engine.parseNewsTimeframe("football news 3 days ago", fixedNow)
        assertEquals("3 days ago", daysAgo.label)
        assertEquals("2026-11-28", daysAgo.afterIso)

        val latest = engine.parseNewsTimeframe("tell me the latest news", fixedNow)
        assertEquals("Latest", latest.label)
        assertNull(latest.afterIso)

        val spoken = engine.buildSpokenNewsBriefing(
            timeframeLabel = "yesterday (November 30, 2026)",
            items = listOf(
                WebSearchSnippet("Wikipedia: Nairobi", "Nairobi is the capital city of Kenya.", "https://en.wikipedia.org/wiki/Nairobi"),
                WebSearchSnippet("East Africa Trade Deal Signed - BBC News", "BBC News: Regional ministers ratified the pact.", "https://www.bbc.com/news/deal")
            ),
            sources = listOf("Wikipedia", "BBC News"),
            isMarketQuery = false
        )
        assertTrue(spoken.startsWith("Here's what I found for yesterday"))
        assertTrue(spoken.contains("First, From Wikipedia on Nairobi"))
        assertTrue(spoken.contains("Next, East Africa Trade Deal Signed"))
        assertTrue(spoken.contains("Covered via Wikipedia, BBC News."))

        assertEquals(SystemIntentKind.NEWS_RESEARCH, JarvisSystemAssistant.parseCommand("news from yesterday")?.kind)
        assertEquals(SystemIntentKind.NEWS_RESEARCH, JarvisSystemAssistant.parseCommand("what happened in 2022")?.kind)
        assertEquals(SystemIntentKind.NEWS_RESEARCH, JarvisSystemAssistant.parseCommand("tell me the tech news")?.kind)
        assertEquals(SystemIntentKind.NEWS_RESEARCH, JarvisSystemAssistant.parseCommand("news about AI")?.kind)
    }

    @Test
    fun `search feedback catalog provides wide non-repetitive effects across all categories`() {
        assertTrue("Expected at least 45 spoken searching effects", SearchFeedbackCatalog.totalEffectCount() >= 45)
        assertTrue(SearchFeedbackCatalog.generalWebEffects.contains("Let me check that one for you."))

        assertEquals(SearchEffectCategory.WIKIPEDIA, SearchFeedbackCatalog.categoryForPlatform("wikipedia"))
        assertEquals(SearchEffectCategory.GOOGLE, SearchFeedbackCatalog.categoryForPlatform("Google"))
        assertEquals(SearchEffectCategory.SPECIFIC_PLATFORM, SearchFeedbackCatalog.categoryForPlatform("YouTube"))

        val first = SearchFeedbackCatalog.nextPhrase(SearchEffectCategory.GENERAL_WEB, seedHint = "test")
        val second = SearchFeedbackCatalog.nextPhrase(SearchEffectCategory.GENERAL_WEB, seedHint = "test")
        assertTrue(first.isNotBlank() && second.isNotBlank())
        assertTrue("Expected non-repeating consecutive search effects", first != second)

        val ytPhrase = SearchFeedbackCatalog.nextPhrase(SearchEffectCategory.SPECIFIC_PLATFORM, platformLabel = "YouTube", seedHint = "afrobeats")
        assertTrue(ytPhrase.contains("YouTube"))
    }

    @Test
    fun `music assistant engine handles generic recommendations, choice matching, and command parsing`() {
        assertTrue(MusicAssistantEngine.isGenericOrRecommendationMusicRequest("a song"))
        assertTrue(MusicAssistantEngine.isGenericOrRecommendationMusicRequest("something chill"))
        assertTrue(MusicAssistantEngine.isGenericOrRecommendationMusicRequest("afrobeats music"))
        assertFalse(MusicAssistantEngine.isGenericOrRecommendationMusicRequest("Blinding Lights The Weeknd"))

        val afro = MusicAssistantEngine.recommendSong("afrobeats", hourOfDay = 14)
        assertTrue("afrobeats" in afro.mood)

        val chill = MusicAssistantEngine.recommendSong("chill evening", hourOfDay = 21)
        assertTrue("chill" in chill.mood || "r&b" in chill.mood)

        val kenyan = MusicAssistantEngine.recommendSong("kenyan vibe", hourOfDay = 16)
        assertEquals("Sauti Sol", kenyan.artist)

        val localApps = listOf(MusicAppChoice("Musicolet", "in.krosbits.musicolet", isOfflineLocal = true))
        val onlineApps = listOf(
            MusicAppChoice("Spotify", "com.spotify.music", isOfflineLocal = false),
            MusicAppChoice("YouTube Music (Web)", MusicAssistantEngine.CHROME_YT_MUSIC_PKG, isOfflineLocal = false, isBrowserFallback = true)
        )

        assertEquals("in.krosbits.musicolet", MusicAssistantEngine.resolveChoiceFromReply("from local offline app", localApps, onlineApps)?.packageName)
        assertEquals("com.spotify.music", MusicAssistantEngine.resolveChoiceFromReply("use spotify", localApps, onlineApps)?.packageName)
        assertEquals(MusicAssistantEngine.CHROME_YT_MUSIC_PKG, MusicAssistantEngine.resolveChoiceFromReply("youtube music please", localApps, onlineApps)?.packageName)

        val genericPlay = JarvisSystemAssistant.parseCommand("play a song")
        assertEquals(SystemIntentKind.MUSIC_RECOMMEND, genericPlay?.kind)

        val moodRec = JarvisSystemAssistant.parseCommand("recommend chill music")
        assertEquals(SystemIntentKind.MUSIC_RECOMMEND, moodRec?.kind)

        val switchSource = JarvisSystemAssistant.parseCommand("change music app to Spotify")
        assertEquals(SystemIntentKind.MUSIC_CHANGE_SOURCE, switchSource?.kind)
        assertEquals("Spotify", switchSource?.primaryArg)

        val specificPlay = JarvisSystemAssistant.parseCommand("play Blinding Lights on YouTube Music")
        assertEquals(SystemIntentKind.MEDIA_PLAY_SEARCH, specificPlay?.kind)
        assertEquals("Blinding Lights", specificPlay?.primaryArg)
        assertEquals("YouTube Music", specificPlay?.secondaryArg)
    }

    @Test
    fun `accessibility diagnostics recovers cleanly once malfunction flag is cleared and trailing name calls wake assistant`() {
        assertEquals(
            AccessibilityHealthState.CONNECTED,
            AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = true,
                isConnecting = false,
                isServiceConnected = true,
                hasOperationalProof = false,
                malfunctionRecorded = false
            )
        )
        assertEquals(
            AccessibilityHealthState.OPERATIONAL,
            AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = true,
                isConnecting = false,
                isServiceConnected = true,
                hasOperationalProof = true,
                malfunctionRecorded = false
            )
        )
        assertEquals(
            AccessibilityHealthState.MALFUNCTION_DETECTED,
            AccessibilityDiagnostics.resolveHealthState(
                permissionEnabledInSettings = true,
                isConnecting = false,
                isServiceConnected = false,
                hasOperationalProof = false,
                malfunctionRecorded = true
            )
        )

        // Calling ZYRAX by name naturally without commas
        val unpunctuatedTrailing = ContextualWakeDetector.evaluate("Open Instagram Zyrax")
        assertEquals(WakeIntent.DIRECT_WAKE, unpunctuatedTrailing.intent)
        assertEquals("Open Instagram", unpunctuatedTrailing.remainder)

        val questionTrailing = ContextualWakeDetector.evaluate("What time is it Zyrax?")
        assertEquals(WakeIntent.DIRECT_WAKE, questionTrailing.intent)
        assertEquals("What time is it", questionTrailing.remainder)

        val callingGreeting = ContextualWakeDetector.evaluate("Are you there Zyrax")
        assertEquals(WakeIntent.DIRECT_WAKE, callingGreeting.intent)

        val phoneticWake = ContextualWakeDetector.evaluate("Calling Zerax")
        assertEquals(WakeIntent.DIRECT_WAKE, phoneticWake.intent)

        // Third-person casual narration must stay protected
        assertEquals(
            WakeIntent.CASUAL_MENTION,
            ContextualWakeDetector.evaluate("We talked about Zyrax earlier").intent
        )
        assertEquals(
            WakeIntent.CASUAL_MENTION,
            ContextualWakeDetector.evaluate("I think Zyrax needs an update").intent
        )
    }

    @Test
    fun `smartest nvidia nim flagship model is default and preserves thinking controls`() {
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", AiModelOption.DEFAULT_MODEL_ID)
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", AiModelOption.catalog.first().id)
        assertTrue(AiModelOption.catalog.any { it.id == "deepseek-ai/deepseek-v3.2" })
        assertTrue(AiModelOption.catalog.any { it.id == "nvidia/nemotron-3.5-super-vl-120b-a12b" })
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", AiModelOption.normalizeModelId(null))
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", AiModelOption.normalizeModelId("nemotron-3-ultra-550b-a55b"))
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", AiModelOption.normalizeModelId("nvidia/llama-3.1-nemotron-70b-instruct"))
        assertEquals("nvidia/llama-3.3-nemotron-super-49b-v1.5", AiModelOption.normalizeModelId("nvidia/llama-3.3-nemotron-super-49b-v1"))

        val client = NvidiaNimClient(OkHttpClient())
        assertTrue(client.usesThinkingTemplateKwargs("nvidia/nemotron-3-ultra-550b-a55b"))
        assertTrue(client.usesThinkingTemplateKwargs("nvidia/nemotron-3.5-super-vl-120b-a12b"))
        assertTrue(client.usesThinkingTemplateKwargs("deepseek-ai/deepseek-v3.2"))
        assertFalse(client.usesThinkingTemplateKwargs("meta/llama-3.3-70b-instruct"))
        assertEquals("Here is your answer, Sir.", client.stripThinkingBlocks("<think>reasoning</think>\nHere is your answer, Sir."))
    }

    @Test
    fun `online lookups, wikipedia searches, and general questions never falsely demand screen helper`() {
        val onlineQueries = listOf(
            "search online for best programming languages",
            "search Wikipedia for Mars exploration",
            "look up trading strategies on websites",
            "can you search the internet for why companies close",
            "explain how photosynthesis works",
            "tell me about latest Bitcoin price online",
            "write a short summary of World War 2"
        )
        onlineQueries.forEach { query ->
            assertTrue("Expected online/knowledge classification for: $query", JarvisCommandCoordinator.isOnlineOrKnowledgeQuery(query))
            assertFalse("Must NOT misclassify online query as device Screen Helper task: $query", JarvisCommandCoordinator.looksLikeDeviceTaskRequest(query))
            assertFalse(
                "Must block hallucinated AUTONOMOUS_TASK on online query: $query",
                JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                    query,
                    ParsedSystemCommand(SystemIntentKind.AUTONOMOUS_TASK, query)
                )
            )
            assertFalse(
                "Must block hallucinated READ_SCREEN on online query: $query",
                JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                    query,
                    ParsedSystemCommand(SystemIntentKind.READ_SCREEN, "")
                )
            )
        }

        // Genuine device / UI screen commands MUST still work
        assertTrue(JarvisCommandCoordinator.looksLikeDeviceTaskRequest("Tap Send button"))
        assertTrue(JarvisCommandCoordinator.looksLikeDeviceTaskRequest("Scroll to bottom"))
        assertTrue(JarvisCommandCoordinator.looksLikeDeviceTaskRequest("Take a screenshot"))
        assertTrue(JarvisCommandCoordinator.looksLikeDeviceTaskRequest("Open Instagram"))
    }

    @Test
    fun `universal plugin catalog contains 150 plus plugins and detects actionable intents cleanly`() {
        val builtIn = PluginCatalog.builtInPlugins
        assertTrue("Expected at least 150 built-in plugins, found ${builtIn.size}", builtIn.size >= 150)

        val gmailSearch = PluginCatalog.search(builtIn, "gmail", PluginCategory.ALL, emptySet())
        assertTrue(gmailSearch.any { it.id == "gmail" })

        val connectedFilter = PluginCatalog.search(builtIn, "", PluginCategory.CONNECTED, setOf("github", "notion"))
        assertEquals(setOf("github", "notion"), connectedFilter.map { it.id }.toSet())

        // Actionable plugin intents
        assertEquals("gmail", PluginCatalog.detectPluginIntent("Check my Gmail updates and reply on my behalf", builtIn)?.id)
        assertEquals("github", PluginCatalog.detectPluginIntent("Check my GitHub notifications and open issues", builtIn)?.id)
        assertEquals("todoist", PluginCatalog.detectPluginIntent("Add a task in Todoist to buy milk", builtIn)?.id)
        assertEquals("slack", PluginCatalog.detectPluginIntent("Check my Slack messages", builtIn)?.id)

        // General web knowledge or plain Android app launch must NOT hijack plugins
        assertNull(PluginCatalog.detectPluginIntent("What is GitHub?", builtIn))
        assertNull(PluginCatalog.detectPluginIntent("Search Wikipedia for Slack", builtIn))
        assertNull(PluginCatalog.detectPluginIntent("Open Gmail", builtIn))
    }

    @Test
    fun `universal wake detector catches all wake phrases, phonetic near-matches, and n-best candidates while guarding false positives`() {
        val universalWakes = listOf(
            "Hey Boss",
            "OK Assistant, what's the weather",
            "Wake up",
            "Hey AI",
            "Yo Chief open YouTube",
            "Xerox what time is it",
            "Syrax open Spotify",
            "Zirax check battery",
            "Hey Zyrex",
            "Sir Rex lock screen",
            "Can you Zirex check the news"
        )
        universalWakes.forEach { phrase ->
            val res = ContextualWakeDetector.evaluate(phrase)
            assertEquals("Expected DIRECT_WAKE for: $phrase", WakeIntent.DIRECT_WAKE, res.intent)
        }

        // N-best hypothesis fallback when #1 STT candidate mishears "Hey ZYRAX"
        val (pickedText, pickedEval) = ContextualWakeDetector.evaluateCandidates(
            listOf("Hey X open Chrome", "Hey Zyrax open Chrome")
        )
        assertEquals("Hey Zyrax open Chrome", pickedText)
        assertEquals(WakeIntent.DIRECT_WAKE, pickedEval.intent)
        assertEquals("open Chrome", pickedEval.remainder)

        // Common English rhyming words must never trigger false phonetic wakes
        assertFalse(ContextualWakeDetector.soundsLikeZyrax("six"))
        assertFalse(ContextualWakeDetector.soundsLikeZyrax("box"))
        assertFalse(ContextualWakeDetector.soundsLikeZyrax("relax"))
        assertFalse(ContextualWakeDetector.soundsLikeZyrax("direct"))
        assertEquals(WakeIntent.NONE, ContextualWakeDetector.evaluate("Let's relax for six minutes").intent)
    }

    @Test
    fun `wake greeting catalog has thousands of combinations, non-repeating replies, and tight speech chunking`() {
        assertTrue(
            "Expected >= 3000 wake greeting combinations, got ${WakeGreetingCatalog.totalCombinationCount()}",
            WakeGreetingCatalog.totalCombinationCount() >= 3000
        )

        val seen = mutableListOf<String>()
        repeat(15) {
            seen += WakeGreetingCatalog.nextGreeting(
                WakeGreetingContext(
                    hourOfDay = 9,
                    unreadNotificationsCount = if (it % 2 == 0) 3 else 0,
                    missedCallsCount = if (it == 2) 1 else 0,
                    connectedPluginsCount = 2
                )
            )
        }
        // Adjacent greetings must never repeat verbatim
        for (i in 1 until seen.size) {
            assertTrue("Adjacent greeting repeated: ${seen[i]}", seen[i] != seen[i - 1])
        }

        // Fast opening sentence chunk keeps first speech onset responsive (<= 56 chars)
        val longIntro = "The latest market analysis shows strong bullish momentum across technology stocks, and Bitcoin is trading near key support levels right now."
        val chunks = JarvisVoiceEngine.splitIntoSpeechSentences(longIntro)
        assertTrue("Expected fast opening split into multiple chunks", chunks.size >= 2)
        assertTrue("Opening chunk too long (${chunks.first().length} chars)", chunks.first().length <= 56)

        // Magpie edge silence trimmer removes dead air tightly
        val sampleRate = 16000
        val totalSamples = sampleRate // 1 second = 16000 mono frames
        val bb = ByteBuffer.allocate(totalSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalSamples) {
            val v: Short = if (i in 6000..9000) 4500 else 0
            bb.putShort(v)
        }
        val trimmed = trimmedFramesForTest(sampleRate)
        // Expected active = 3001 frames + 160 lead (10ms) + 576 tail (36ms) ~= 3737 frames << 16000
        assertTrue("Expected tight trimmed PCM (< 4500 frames), got $trimmed", trimmed in 3500..4500)
    }

    private fun trimmedFramesForTest(sampleRate: Int): Int {
        val totalSamples = sampleRate // 1 second = 16000 mono frames
        val bb = ByteBuffer.allocate(totalSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until totalSamples) {
            val v: Short = if (i in 6000..9000) 4500 else 0
            bb.putShort(v)
        }
        val trimmed = NvidiaMagpieTtsClient(OkHttpClient()).trimSilenceEdges(
            pcm = bb.array(),
            sampleRateHz = sampleRate,
            channels = 1,
            bitsPerSample = 16
        )
        return trimmed.size / 2
    }

    @Test
    fun `memory consolidator extracts durable facts, strips memory tags, and maintains rolling summaries`() {
        val rawAi = "Got it Rocky. [MEMORY:trading|Trades EUR/USD using Thinkorswim and IBKR] Let's check the chart."
        val parsed = MemoryConsolidator.extractAndStripMemoryTags(rawAi)
        assertEquals("Got it Rocky.  Let's check the chart.", parsed.cleanText)
        assertEquals(1, parsed.extractedFacts.size)
        assertEquals("trading", parsed.extractedFacts.first().category)
        assertTrue(parsed.extractedFacts.first().summary.contains("Thinkorswim"))

        val extracted = MemoryConsolidator.extractDurableFacts(
            "My name is Rocky and I trade EUR/USD on Thinkorswim with max risk 1.5% per trade"
        )
        assertTrue(extracted.any { it.category == "identity" && it.summary.contains("Rocky") })
        assertTrue(extracted.any { it.category == "trading" && it.summary.contains("thinkorswim", ignoreCase = true) })
        assertTrue(extracted.any { it.category == "strategy" && it.summary.contains("1.5%") })

        val longMessages = (1..18).map { i ->
            ConversationMessageEntity(
                id = i.toLong(),
                role = if (i % 2 == 1) "user" else "assistant",
                content = if (i % 2 == 1) "Message turn $i about EUR/USD risk math" else "Verified reply $i",
                modelUsed = "nvidia/nemotron",
                isVoice = true,
                toolSummary = if (i % 2 == 0) "Web Lookup" else null,
                timestampMs = i * 1000L
            )
        }
        val rolling = MemoryConsolidator.buildRollingSummary(longMessages, existingSummary = null, liveWindowSize = 12)
        assertNotNull(rolling)
        assertEquals(6, rolling!!.messageCountCovered)
        assertTrue(rolling.summary.contains("Rolling thread summary"))
        assertTrue(rolling.summary.contains("Message turn 1"))

        val archived = MemoryConsolidator.buildSessionArchiveSummary(longMessages, rolling.summary)
        assertNotNull(archived)
        assertTrue(archived!!.contains("Message turn 17"))
    }

    @Test
    fun `tool execution handles multi-step chaining and defaults empty open chrome urls`() {
        val (_, chromeActions) = JarvisSystemAssistant.extractAndStripAiActions("[ACTION:OPEN_CHROME]")
        assertEquals(1, chromeActions.size)
        assertEquals(SystemIntentKind.OPEN_URL, chromeActions.first().kind)
        assertEquals("https://www.google.com", chromeActions.first().primaryArg)

        val chain = JarvisSystemAssistant.parseCommands("check EUR/USD on TradingView, screenshot it, send to Telegram")
        assertEquals(3, chain.size)
        assertEquals(SystemIntentKind.PLATFORM_SEARCH, chain[0].kind)
        assertEquals("tradingview", chain[0].primaryArg)
        assertEquals("EUR/USD", chain[0].secondaryArg)
        assertEquals(SystemIntentKind.GLOBAL_NAV, chain[1].kind)
        assertEquals("screenshot", chain[1].primaryArg)
        assertEquals(SystemIntentKind.SHARE_TO_APP, chain[2].kind)
        assertEquals("Telegram", chain[2].primaryArg)
    }

    @Test
    fun `app ui flow guide provides verified playbooks and knowledge routing catches niche technicals`() {
        val tosMatches = AppUiFlowGuide.findMatchingPlaybooks("How do I set a bracket order in Thinkorswim order ticket?")
        assertTrue(tosMatches.any { it.id == "thinkorswim_order_ticket" })

        val ibkrMatches = AppUiFlowGuide.findMatchingPlaybooks("Where is Mosaic vs Classic layout in IBKR TWS?")
        assertTrue(ibkrMatches.any { it.id == "ibkr_tws_layout" })

        val contextBlock = AppUiFlowGuide.formatContextForModel("Open IBKR TWS and check BookTrader")
        assertTrue(contextBlock.contains("Interactive Brokers"))
        assertTrue(contextBlock.contains("Transmit"))

        assertTrue(JarvisCommandCoordinator.isOnlineOrKnowledgeQuery("Check custom indicator Pine Script v5 repainting edge case"))
        assertTrue(JarvisCommandCoordinator.isOnlineOrKnowledgeQuery("Show me the math for Kelly criterion and VWAP"))
    }

    @Test
    fun `private api plugin engine builds configurable headers, urls, and body payloads`() {
        val engine = PluginExecutionEngine(OkHttpClient())
        val config = ConnectedPluginConfig(
            pluginId = "private_desk",
            accountLabel = "Desk",
            apiToken = "secret-key-99",
            endpointUrl = "https://desk.internal/api/signal",
            httpMethod = "POST",
            authHeaderName = "X-Desk-Key",
            authPrefix = "",
            customHeadersJson = """{"X-Env":"prod","X-Client":"zyrax"}""",
            bodyTemplate = """{"symbol":"{{prompt}}","mode":"live"}"""
        )
        val plugin = PluginDefinition(
            id = "private_desk",
            name = "Desk Signal API",
            category = PluginCategory.CUSTOM,
            description = "Proprietary API",
            capabilities = listOf("Signals"),
            triggerKeywords = listOf("desk signal"),
            authType = PluginAuthType.API_ENDPOINT_AND_KEY,
            docsUrl = "",
            defaultEndpointUrl = "https://desk.internal/api/signal"
        )
        val urlGet = engine.interpolateEndpointUrl("https://desk.internal/v1?sym={{query}}", "EUR/USD", "GET")
        assertEquals("https://desk.internal/v1?sym=EUR%2FUSD", urlGet)

        val body = engine.buildBodyPayload(config, plugin, "EUR/USD breakout")
        assertEquals("""{"symbol":"EUR/USD breakout","mode":"live"}""", body)

        val request = engine.buildConfiguredRequest(config.endpointUrl, config.httpMethod, config, plugin, "EUR/USD")
        assertEquals("POST", request.method)
        assertEquals("secret-key-99", request.header("X-Desk-Key"))
        assertEquals("prod", request.header("X-Env"))
        assertEquals("zyrax", request.header("X-Client"))
    }

    @Test
    fun `voice naturalness sanitizer strips ai speak and dynamic nicknames update wake detection`() {
        val raw = "Certainly! **Here's a structured breakdown:**\n- Item one\n- Item two\nLet me know if you need anything else!"
        val clean = VoiceNaturalnessSanitizer.cleanForVoice(raw)
        assertFalse(clean.contains("**"))
        assertFalse(clean.contains("Certainly", ignoreCase = true))
        assertFalse(clean.contains("Let me know if you need", ignoreCase = true))
        assertTrue(clean.contains("Item one"))

        try {
            ContextualWakeDetector.setCustomNicknames(listOf("Atlas", "Nova"))
            val atlasWake = ContextualWakeDetector.evaluate("Hey Atlas check gold price")
            assertEquals(WakeIntent.DIRECT_WAKE, atlasWake.intent)
            assertEquals("check gold price", atlasWake.remainder)

            val removedDefaultWake = ContextualWakeDetector.evaluate("Zee open Chrome")
            assertEquals(WakeIntent.NONE, removedDefaultWake.intent)
        } finally {
            ContextualWakeDetector.resetDefaultNicknames()
        }
    }

    @Test
    fun `kinship emoji matching, compound stt typos, pin actions, and translation routing work cleanly`() {
        val mummyScore = ScreenNodeMatcher.scoreContactMatch("Mummy 💕", "mom")
        val mumScore = ScreenNodeMatcher.scoreContactMatch("Mum 👑", "mom")
        val janeScore = ScreenNodeMatcher.scoreContactMatch("Jane 🌸", "Jane")
        val unrelatedScore = ScreenNodeMatcher.scoreContactMatch("Work Group", "mom")
        assertTrue("Expected Mummy 💕 to match 'mom'", mummyScore < Int.MAX_VALUE)
        assertTrue("Expected Mum 👑 to match 'mom'", mumScore < Int.MAX_VALUE)
        assertTrue("Expected Jane 🌸 to match 'Jane'", janeScore < Int.MAX_VALUE)
        assertEquals(Int.MAX_VALUE, unrelatedScore)

        val typoCompound = JarvisSystemAssistant.parseCommands("open whatsapp ant text mom hey")
        assertTrue(typoCompound.any { it.kind == SystemIntentKind.TEXT_CONTACT || it.kind == SystemIntentKind.FIND_PERSON })

        val pinCommands = JarvisSystemAssistant.parseCommands("enter pin 4829")
        assertEquals(1, pinCommands.size)
        assertEquals(SystemIntentKind.ENTER_PIN, pinCommands.first().kind)
        assertEquals("4829", pinCommands.first().primaryArg)

        assertTrue(JarvisCommandCoordinator.isOnlineOrKnowledgeQuery("translate good morning to Swahili"))
        assertFalse(JarvisCommandCoordinator.looksLikeDeviceTaskRequest("translate good morning to Swahili"))
        assertTrue(JarvisCommandCoordinator.isOnlineOrKnowledgeQuery("did you understand what I just said"))
        assertFalse(JarvisCommandCoordinator.looksLikeDeviceTaskRequest("did you understand what I just said"))
    }

    @Test
    fun `natural alarms timers and arbitrary scheduled tasks parse accurately`() {
        val alarmNew = JarvisSystemAssistant.parseCommands("create a new alarm for 7 am")
        assertEquals(SystemIntentKind.SET_ALARM, alarmNew.first().kind)
        assertEquals(7, alarmNew.first().hour)
        assertEquals(0, alarmNew.first().minute)

        val alarmHalf = JarvisSystemAssistant.parseCommands("add alarm half past 6 pm")
        assertEquals(SystemIntentKind.SET_ALARM, alarmHalf.first().kind)
        assertEquals(18, alarmHalf.first().hour)
        assertEquals(30, alarmHalf.first().minute)

        val timerShort = JarvisSystemAssistant.parseCommands("5 minute timer")
        assertEquals(SystemIntentKind.SET_TIMER, timerShort.first().kind)
        assertEquals(300, timerShort.first().durationSeconds)

        val timerCountdown = JarvisSystemAssistant.parseCommands("countdown 90 seconds")
        assertEquals(SystemIntentKind.SET_TIMER, timerCountdown.first().kind)
        assertEquals(90, timerCountdown.first().durationSeconds)

        val schedRelative = ScheduledAutomationEngine.parseScheduleCommand("in 15 minutes turn off wifi")
        assertNotNull(schedRelative)
        assertTrue(schedRelative!!.commandPrompt.contains("turn off wifi", ignoreCase = true))

        val schedDaily = ScheduledAutomationEngine.parseScheduleCommand("every morning at 7 give me my daily briefing")
        assertNotNull(schedDaily)
        assertTrue(schedDaily!!.repeatDaily)

        val schedHistorical = ScheduledAutomationEngine.parseScheduleCommand("what happened at 7 pm yesterday?")
        assertNull(schedHistorical)
    }

    @Test
    fun `expanded single and multi touch gestures and ai action tags parse cleanly`() {
        assertEquals(
            SystemIntentKind.MULTI_TOUCH,
            JarvisSystemAssistant.parseCommands("5-finger tap").first().kind
        )
        assertEquals(
            "multi_finger_double_tap",
            JarvisSystemAssistant.parseCommands("2-finger double tap").first().primaryArg
        )
        assertEquals(
            "multi_finger_pinch",
            JarvisSystemAssistant.parseCommands("3-finger pinch").first().primaryArg
        )
        assertEquals(
            "three_finger_swipe",
            JarvisSystemAssistant.parseCommands("three-finger swipe down").first().primaryArg
        )
        assertEquals(
            "multi_finger_swipe",
            JarvisSystemAssistant.parseCommands("4-finger swipe left").first().primaryArg
        )
        assertEquals(
            SystemIntentKind.TAP_AT,
            JarvisSystemAssistant.parseCommands("tap at 45%, 72%").first().kind
        )
        assertEquals(
            SystemIntentKind.SWIPE_COORDS,
            JarvisSystemAssistant.parseCommands("swipe from 20%,80% to 80%,20%").first().kind
        )
        assertEquals(
            SystemIntentKind.UI_WAIT,
            JarvisSystemAssistant.parseCommands("wait 2 seconds").first().kind
        )
        assertEquals(
            "shape",
            JarvisSystemAssistant.parseCommands("draw a heart").first().primaryArg
        )
        assertEquals(
            "one_finger_zoom",
            JarvisSystemAssistant.parseCommands("one finger zoom in").first().primaryArg
        )

        val (_, extracted) = JarvisSystemAssistant.extractAndStripAiActions(
            "[ACTION:TAP_AT|30|65] [ACTION:WAIT|800] [ACTION:SWIPE|20|80|80|20|300]"
        )
        assertEquals(3, extracted.size)
        assertEquals(SystemIntentKind.TAP_AT, extracted[0].kind)
        assertEquals(SystemIntentKind.UI_WAIT, extracted[1].kind)
        assertEquals(SystemIntentKind.SWIPE_COORDS, extracted[2].kind)
    }

    @Test
    fun `search promise detection catches empty search promises and allows indirect intent cues`() {
        assertTrue(JarvisCommandCoordinator.isSearchPromiseWithoutResults("Sure, let me search that for you right now."))
        assertTrue(JarvisCommandCoordinator.isSearchPromiseWithoutResults("I'll look that up online for you."))
        assertFalse(
            JarvisCommandCoordinator.isSearchPromiseWithoutResults(
                "Here is the live summary from Wikipedia: https://en.wikipedia.org/wiki/Bitcoin shows Bitcoin is a decentralized digital currency."
            )
        )
        assertTrue(
            JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                "my eyes hurt looking at this screen",
                ParsedSystemCommand(SystemIntentKind.DEVICE_SETTING_CONTROL, "dark_theme", "on")
            )
        )
        assertFalse(
            JarvisCommandCoordinator.isAiActionAllowedForPrompt(
                "how does Pine Script calculate EMA?",
                ParsedSystemCommand(SystemIntentKind.TAP_AT, "50|50")
            )
        )
    }

    @Test
    fun `one tap instant public plugins and phone app bridge work cleanly`() = runBlocking {
        val instantPlugins = PluginCatalog.builtInPlugins.filter {
            it.connectionMode == PluginConnectionMode.INSTANT_PUBLIC
        }
        assertTrue(instantPlugins.size >= 5)
        val wiki = PluginCatalog.builtInPlugins.first { it.id == "wikipedia" }
        assertEquals(PluginConnectionMode.INSTANT_PUBLIC, wiki.connectionMode)

        val gmail = PluginCatalog.builtInPlugins.first { it.id == "gmail" }
        assertTrue(gmail.companionPackages.contains("com.google.android.gm"))

        val engine = PluginExecutionEngine(OkHttpClient())
        val bridgeConfig = ConnectedPluginConfig(
            pluginId = "gmail",
            accountLabel = "Phone App Bridge",
            connectionMode = PluginConnectionMode.APP_BRIDGE,
            enabled = true
        )
        val bridgeOutcome = engine.executePrompt(gmail, bridgeConfig, "check my inbox")
        assertTrue(bridgeOutcome.success)
        assertTrue(bridgeOutcome.requiresAppBridge)

        val verifyBridge = engine.verifyConnection(gmail, bridgeConfig)
        assertTrue(verifyBridge.first)
    }

    @Test
    fun `voice macros normalize and match spoken triggers reliably`() {
        val macros = listOf(
            SecureCredentialStore.VoiceMacroEntry(
                id = "m1",
                triggerPhrase = "Work Mode",
                stepsPrompt = "turn off bluetooth and open Gmail",
                createdAtMs = 1000L
            ),
            SecureCredentialStore.VoiceMacroEntry(
                id = "m2",
                triggerPhrase = "Morning Brief",
                stepsPrompt = "read my notifications and open Chrome",
                createdAtMs = 2000L
            )
        )
        assertEquals("work mode", SecureCredentialStore.normalizeMacroTrigger("Hey, Work Mode!"))

        val matchedExact = SecureCredentialStore.matchVoiceMacro("Work Mode!", macros)
        assertNotNull(matchedExact)
        assertEquals("m1", matchedExact!!.id)

        val matchedRunPrefix = SecureCredentialStore.matchVoiceMacro("run my morning brief", macros)
        assertNotNull(matchedRunPrefix)
        assertEquals("m2", matchedRunPrefix!!.id)

        assertNull(SecureCredentialStore.matchVoiceMacro("save routine Work Mode to open Gmail", macros))
        assertNull(SecureCredentialStore.matchVoiceMacro("play jazz music", macros))
    }

    @Test
    fun `screen intelligence, clipboard actions, macros, and paraphrased tasks route accurately`() {
        val sumScreen = JarvisSystemAssistant.parseCommands("summarize what's on my screen")
        assertEquals(1, sumScreen.size)
        assertEquals(SystemIntentKind.SCREEN_INTEL, sumScreen.first().kind)
        assertEquals("summarize", sumScreen.first().primaryArg)

        val trScreen = JarvisSystemAssistant.parseCommands("translate screen to Spanish")
        assertEquals(SystemIntentKind.SCREEN_INTEL, trScreen.first().kind)
        assertEquals("translate", trScreen.first().primaryArg)
        assertEquals("Spanish", trScreen.first().secondaryArg)

        val clipOpen = JarvisSystemAssistant.parseCommands("open clipboard link")
        assertEquals(SystemIntentKind.CLIPBOARD_ACTION, clipOpen.first().kind)
        assertEquals("open_url", clipOpen.first().primaryArg)

        val saveMacro = JarvisSystemAssistant.parseCommands("save routine Study Mode to turn on do not disturb and open Chrome")
        assertEquals(SystemIntentKind.SAVE_MACRO, saveMacro.first().kind)
        assertEquals("Study Mode", saveMacro.first().primaryArg)
        assertTrue(saveMacro.first().secondaryArg.contains("open Chrome"))

        val (_, extracted) = JarvisSystemAssistant.extractAndStripAiActions(
            "[ACTION:SCREEN_INTEL|draft_reply|polite] [ACTION:CLIPBOARD_ACTION|save] [ACTION:SAVE_MACRO|Gym|play workout music] [ACTION:RUN_MACRO|Gym] [ACTION:LIST_MACROS]"
        )
        assertEquals(5, extracted.size)
        assertEquals(SystemIntentKind.SCREEN_INTEL, extracted[0].kind)
        assertEquals(SystemIntentKind.CLIPBOARD_ACTION, extracted[1].kind)
        assertEquals(SystemIntentKind.SAVE_MACRO, extracted[2].kind)
        assertEquals(SystemIntentKind.RUN_MACRO, extracted[3].kind)
        assertEquals(SystemIntentKind.LIST_MACROS, extracted[4].kind)

        assertTrue(JarvisCommandCoordinator.looksLikeDeviceTaskRequest("make sure I don't oversleep tomorrow"))
        assertTrue(JarvisCommandCoordinator.looksLikeDeviceTaskRequest("summarize what's on my screen"))
        assertFalse(JarvisCommandCoordinator.looksLikeDeviceTaskRequest("translate good morning to Swahili"))
        assertTrue(JarvisCommandCoordinator.isProsePromisingDeviceAction("I'll open WhatsApp and set that up for you right away."))
    }

    @Test
    fun `offline neural core catalog and 500MB target tracking work accurately`() {
        assertTrue(OfflineModelManager.EXTRA_GGUF_PACKS.any { it.id == OfflineModelManager.PACK_QWEN25_15B })
        assertTrue(OfflineModelManager.EXTRA_GGUF_PACKS.any { it.id == OfflineModelManager.PACK_LLAMA32_1B })

        val baseState = OfflineModelsUiState(
            appBinaryBytes = 42L * 1024L * 1024L,
            installedNeuralBytes = 41L * 1024L * 1024L
        )
        assertFalse(baseState.meets500MbCoreTarget)
        assertEquals(83L * 1024L * 1024L, baseState.totalFootprintBytes)

        val neuralCoreReady = OfflineModelsUiState(
            lfmModel = OfflineModelItemState(
                stage = ModelInstallStage.INSTALLED,
                installedSizeBytes = 731_000_000L
            ),
            appBinaryBytes = 42L * 1024L * 1024L,
            installedNeuralBytes = 772_200_000L
        )
        assertTrue(neuralCoreReady.meets500MbCoreTarget)
        assertTrue(OfflineModelManager.formatMb(neuralCoreReady.totalFootprintBytes).contains("MB"))
    }

    @Test
    fun `next gen capabilities engine handles cognitive modes, semantic RAG, and instant quant math`() {
        assertEquals(ZyraxCognitiveMode.CODE_QUANT, ZyraxCognitiveMode.fromId("code_quant"))
        assertEquals(ZyraxCognitiveMode.DEEP_RESEARCH, ZyraxCognitiveMode.fromId("DEEP_RESEARCH"))
        assertEquals(ZyraxCognitiveMode.AUTONOMOUS, ZyraxCognitiveMode.fromId("unknown_mode"))

        val memories = (1..30).map { idx ->
            MemoryFactEntity(
                id = idx.toLong(),
                category = if (idx == 7) "trading" else "general",
                summary = if (idx == 7) "Rocky prefers Pine Script EMA crossover risk rules at 1.5% max" else "Unrelated daily note number $idx",
                createdAtMs = 1_000_000L + idx
            )
        }
        val ranked = NextGenCapabilitiesEngine.rankRelevantMemories(
            query = "Help me calculate Pine Script EMA risk",
            memories = memories,
            topK = 5
        )
        assertEquals(5, ranked.size)
        assertEquals(7L, ranked.first().id)

        val pct = NextGenCapabilitiesEngine.tryEvaluateMathOrConversion("what is 15% of 400")
        assertNotNull(pct)
        assertTrue(pct!!.spokenAnswer.contains("60"))

        val conv = NextGenCapabilitiesEngine.tryEvaluateMathOrConversion("convert 100 km to miles")
        assertNotNull(conv)
        assertTrue(conv!!.spokenAnswer.contains("62.1371"))

        val expr = NextGenCapabilitiesEngine.tryEvaluateMathOrConversion("calculate (12 + 8) * 3 - 5")
        assertNotNull(expr)
        assertTrue(expr!!.spokenAnswer.contains("55"))

        val divZero = NextGenCapabilitiesEngine.tryEvaluateMathOrConversion("10 / 0")
        assertNull(divZero)
    }

    @Test
    fun `next gen vision, flashlight, cognitive mode, and diagnostics commands parse cleanly`() {
        val visionCmd = JarvisSystemAssistant.parseCommands("open zyrax vision eyes")
        assertEquals(1, visionCmd.size)
        assertEquals(SystemIntentKind.VISION_SCAN, visionCmd.first().kind)

        val torchOn = JarvisSystemAssistant.parseCommands("turn on flashlight")
        assertEquals(SystemIntentKind.DEVICE_SETTING_CONTROL, torchOn.first().kind)
        assertEquals("flashlight", torchOn.first().primaryArg)
        assertEquals("on", torchOn.first().secondaryArg)

        val torchSos = JarvisSystemAssistant.parseCommands("flash sos on torch")
        assertEquals(SystemIntentKind.FLASHLIGHT_CONTROL, torchSos.first().kind)
        assertEquals("sos", torchSos.first().primaryArg)

        val modeSwitch = JarvisSystemAssistant.parseCommands("switch to deep research mode")
        assertEquals(SystemIntentKind.COGNITIVE_MODE, modeSwitch.first().kind)
        assertEquals(ZyraxCognitiveMode.DEEP_RESEARCH.id, modeSwitch.first().primaryArg)

        val diagCmd = JarvisSystemAssistant.parseCommands("run full diagnostics")
        assertEquals(SystemIntentKind.SYSTEM_DIAGNOSTICS, diagCmd.first().kind)

        val (_, extracted) = JarvisSystemAssistant.extractAndStripAiActions(
            "[ACTION:VISION_SCAN|read this equation] [ACTION:FLASHLIGHT|sos] [ACTION:COGNITIVE_MODE|CODE_QUANT] [ACTION:SYSTEM_DIAGNOSTICS]"
        )
        assertEquals(4, extracted.size)
        assertEquals(SystemIntentKind.VISION_SCAN, extracted[0].kind)
        assertEquals("read this equation", extracted[0].primaryArg)
        assertEquals(SystemIntentKind.FLASHLIGHT_CONTROL, extracted[1].kind)
        assertEquals("sos", extracted[1].primaryArg)
        assertEquals(SystemIntentKind.COGNITIVE_MODE, extracted[2].kind)
        assertEquals("CODE_QUANT", extracted[2].primaryArg)
        assertEquals(SystemIntentKind.SYSTEM_DIAGNOSTICS, extracted[3].kind)
    }

    @Test
    fun `expanded 8-brain neural core zoo and 10 cognitive modes register cleanly`() {
        assertTrue(OfflineModelManager.EXTRA_GGUF_PACKS.size >= 6)
        assertTrue(OfflineModelManager.EXTRA_GGUF_PACKS.any { it.id == OfflineModelManager.PACK_DEEPSEEK_R1_15B })
        assertTrue(OfflineModelManager.EXTRA_GGUF_PACKS.any { it.id == OfflineModelManager.PACK_QWEN25_CODER_15B })
        assertTrue(OfflineModelManager.EXTRA_GGUF_PACKS.any { it.id == OfflineModelManager.PACK_LLAMA32_3B })
        assertTrue(OfflineModelManager.EXTRA_GGUF_PACKS.any { it.id == OfflineModelManager.PACK_SMOLLM2_17B })
        assertEquals(10, ZyraxCognitiveMode.entries.size)
        assertEquals(ZyraxCognitiveMode.CYBER_SENTINEL, ZyraxCognitiveMode.fromId("CYBER_SENTINEL"))
    }

    @Test
    fun `iso qr forge, solar ephemeris, quant monte carlo, crypto, and regex engines work cleanly`() {
        val qr = QrCodeForge.encode("https://zyrax.ai/test")
        assertTrue(qr.size >= 21)
        assertTrue(qr.get(0, 0))
        assertTrue(qr.get(qr.size - 1, 0))
        assertTrue(qr.get(0, qr.size - 1))
        val wifiPayload = QrCodeForge.generateWifiPayload("HomeNet", "Pass123")
        assertTrue(wifiPayload.startsWith("WIFI:T:WPA;"))

        val solar = GpsSolarTelemetryEngine.computeSolarEphemeris(
            latDeg = 37.7749,
            lonDeg = -122.4194,
            dayOfYear = 172,
            tzOffsetHours = -7.0
        )
        assertTrue(solar.sunriseLocal.contains(":"))
        assertTrue(solar.sunsetLocal.contains(":"))

        val sim = ZyraxIntelForge.simulateQuantMonteCarlo(
            startingEquity = 10_000.0,
            winRatePct = 55.0,
            rewardToRisk = 2.0,
            riskPerTradePct = 1.5,
            numTrades = 100
        )
        assertTrue(sim.expectedValueR > 0.0)
        assertTrue(sim.fullKellyPct > 0.0)
        assertTrue(sim.p10FinalEquity <= sim.medianFinalEquity)
        assertTrue(sim.medianFinalEquity <= sim.p90FinalEquity)

        val sha = ZyraxIntelForge.hashDigest("SHA-256", "zyrax")
        assertEquals(64, sha.length)
        val b64 = ZyraxIntelForge.encodeBase64("Hello ZYRAX".toByteArray(Charsets.UTF_8))
        assertEquals("Hello ZYRAX", String(ZyraxIntelForge.decodeBase64(b64), Charsets.UTF_8))
        val jwt = ZyraxIntelForge.inspectJwt("eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJyb2NreSJ9.sig")
        assertTrue(jwt.contains("rocky"))
        val (pwd, bits) = ZyraxIntelForge.generateSecurePassword(24, true)
        assertEquals(24, pwd.length)
        assertTrue(bits > 120.0)
        val matches = ZyraxIntelForge.evaluateRegex("""\b\d{3}\b""", "Code 101 and 404")
        assertEquals(2, matches.size)
        val clip = ZyraxIntelForge.classifyClipboard("https://github.com/trending")
        assertEquals("Web URL", clip.kind)
    }

    @Test
    fun `hyper lab voice commands and ai action tags parse cleanly`() {
        val council = JarvisSystemAssistant.parseCommands("ask the council should I scale BTC risk")
        assertEquals(SystemIntentKind.COUNCIL_DEBATE, council.first().kind)
        assertTrue(council.first().primaryArg.contains("scale BTC risk"))

        val research = JarvisSystemAssistant.parseCommands("deep research on solid state batteries")
        assertEquals(SystemIntentKind.DEEP_RESEARCH, research.first().kind)

        val binaural = JarvisSystemAssistant.parseCommands("play 40hz gamma focus sound")
        assertEquals(SystemIntentKind.BINAURAL_SYNTH, binaural.first().kind)
        assertEquals(BinauralPreset.GAMMA_40.id, binaural.first().primaryArg)

        val qrCmd = JarvisSystemAssistant.parseCommands("generate qr code for https://example.com")
        assertEquals(SystemIntentKind.GENERATE_QR, qrCmd.first().kind)
        assertEquals("https://example.com", qrCmd.first().primaryArg)

        val gpsCmd = JarvisSystemAssistant.parseCommands("where am i")
        assertEquals(SystemIntentKind.GPS_LOCATION, gpsCmd.first().kind)

        val (_, extracted) = JarvisSystemAssistant.extractAndStripAiActions(
            "[ACTION:COUNCIL_DEBATE|AI risk] [ACTION:DEEP_RESEARCH|Fusion] [ACTION:BINAURAL_SYNTH|alpha|15] [ACTION:INTERPRETER|Spanish|Good morning] [ACTION:GENERATE_QR|hello] [ACTION:GPS_LOCATION] [ACTION:OPEN_LAB|hyper lab]"
        )
        assertEquals(7, extracted.size)
        assertEquals(SystemIntentKind.COUNCIL_DEBATE, extracted[0].kind)
        assertEquals(SystemIntentKind.DEEP_RESEARCH, extracted[1].kind)
        assertEquals(SystemIntentKind.BINAURAL_SYNTH, extracted[2].kind)
        assertEquals(15, extracted[2].durationSeconds)
        assertEquals(SystemIntentKind.INTERPRETER, extracted[3].kind)
        assertEquals("Spanish", extracted[3].primaryArg)
        assertEquals(SystemIntentKind.GENERATE_QR, extracted[4].kind)
        assertEquals(SystemIntentKind.GPS_LOCATION, extracted[5].kind)
        assertEquals(SystemIntentKind.NAVIGATE_SECTION, extracted[6].kind)
    }

    @Test
    fun `speech hypothesis ranker picks higher-confidence candidate and repairs unambiguous brand terms`() {
        val picked = com.example.voice.SpeechHypothesisRanker.pickBestCandidate(
            candidates = listOf("open what's up", "open whatsapp and check trading view"),
            confidenceScores = floatArrayOf(0.54f, 0.72f),
            installedAppNames = listOf("WhatsApp", "TradingView"),
            inStandby = false
        )
        assertTrue(picked.contains("WhatsApp", ignoreCase = true))
        assertTrue(picked.contains("TradingView", ignoreCase = true))

        val repairedCall = com.example.voice.SpeechHypothesisRanker.repairTranscript("um pick up the cool")
        assertEquals("answer the call", repairedCall)
        assertEquals(10, com.example.domain.model.VoicePersonality.entries.size)
        assertEquals(com.example.voice.VoiceTonePreset.JARVIS_CALM, com.example.voice.VoiceTonePreset.fromId("jarvis_calm"))
    }

    @Test
    fun `model scanner ranks flagship reasoning LLMs above tiny or non-chat models`() {
        val client = NvidiaNimClient(okhttp3.OkHttpClient())
        val ranked = client.rankAvailableModels(
            listOf(
                "nvidia/nv-embedqa-e5-v5",
                "nvidia/riva-magpie-tts",
                "meta/llama-3.2-1b-instruct",
                "nvidia/nemotron-3-ultra-550b-a55b",
                "deepseek-ai/deepseek-r1",
                "meta/llama-3.1-405b-instruct"
            )
        )
        assertEquals(4, ranked.size)
        assertEquals("nvidia/nemotron-3-ultra-550b-a55b", ranked.first().id)
        assertEquals("ULTRA", ranked.first().tierBadge)
        assertTrue(ranked.none { it.id.contains("embed") || it.id.contains("magpie") })
    }

    @Test
    fun `multi-step parser handles 8 chained steps plus call control, history recall, and scan models`() {
        val chain = JarvisSystemAssistant.parseCommands(
            "open Chrome, then scroll down, next go back, then open YouTube, after that take a screenshot, then answer the call, finally speakerphone on, and hang up"
        )
        assertTrue("Expected >=7 chained steps, got ${chain.size}: $chain", chain.size >= 7)

        assertEquals(SystemIntentKind.CALL_CONTROL, JarvisSystemAssistant.parseCommands("answer the call").first().kind)
        assertEquals("decline", JarvisSystemAssistant.parseCommands("decline call").first().primaryArg)
        assertEquals("end", JarvisSystemAssistant.parseCommands("hang up").first().primaryArg)
        assertEquals("speaker_on", JarvisSystemAssistant.parseCommands("speakerphone on").first().primaryArg)

        assertEquals(SystemIntentKind.HISTORY_RECALL, JarvisSystemAssistant.parseCommands("what did I do recently").first().kind)
        assertEquals("repeat", JarvisSystemAssistant.parseCommands("repeat my last task").first().primaryArg)
        assertEquals("search", JarvisSystemAssistant.parseCommands("search history for TradingView").first().primaryArg)
        assertEquals(SystemIntentKind.SCAN_MODELS, JarvisSystemAssistant.parseCommands("scan available models").first().kind)

        val (_, tags) = JarvisSystemAssistant.extractAndStripAiActions(
            "[ACTION:CALL_CONTROL|answer] [ACTION:HISTORY_RECALL|search|EUR/USD] [ACTION:SCAN_MODELS]"
        )
        assertEquals(3, tags.size)
        assertEquals(SystemIntentKind.CALL_CONTROL, tags[0].kind)
        assertEquals(SystemIntentKind.HISTORY_RECALL, tags[1].kind)
        assertEquals(SystemIntentKind.SCAN_MODELS, tags[2].kind)
    }

    @Test
    fun `call control state machine tracks ringing offhook and idle transitions`() {
        com.example.assistant.CallControlManager.updateCallState("RINGING", "+15551234567")
        assertTrue(com.example.assistant.CallControlManager.isCallRinging.value)
        assertFalse(com.example.assistant.CallControlManager.isCallActive.value)
        assertEquals("+15551234567", com.example.assistant.CallControlManager.lastCallerDisplay.value)

        com.example.assistant.CallControlManager.updateCallState("OFFHOOK", null)
        assertFalse(com.example.assistant.CallControlManager.isCallRinging.value)
        assertTrue(com.example.assistant.CallControlManager.isCallActive.value)

        com.example.assistant.CallControlManager.updateCallState("IDLE", null)
        assertFalse(com.example.assistant.CallControlManager.isCallRinging.value)
        assertFalse(com.example.assistant.CallControlManager.isCallActive.value)
    }

    @Test
    fun `plugin verifyConnection returns strict false on HTTP 404 and invalid URL`() = kotlinx.coroutines.runBlocking {
        val fake404Client = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body(okhttp3.ResponseBody.create(null, "endpoint missing"))
                    .build()
            }
            .build()
        val engine = com.example.plugins.PluginExecutionEngine(fake404Client)
        val plugin = com.example.plugins.PluginDefinition(
            id = "custom_test",
            name = "Test API",
            category = com.example.plugins.PluginCategory.CUSTOM,
            description = "Test custom HTTP endpoint",
            capabilities = listOf("Query Test API"),
            triggerKeywords = listOf("test api"),
            authType = com.example.plugins.PluginAuthType.API_ENDPOINT_AND_KEY,
            docsUrl = "https://example.com",
            defaultEndpointUrl = "https://example.com/api",
            supportsRead = true,
            supportsWrite = false,
            connectionMode = com.example.plugins.PluginConnectionMode.CUSTOM_ENDPOINT,
            isCustom = true
        )
        val badUrlRes = engine.verifyConnection(
            plugin,
            com.example.plugins.ConnectedPluginConfig(
                pluginId = "custom_test",
                apiToken = "abc",
                endpointUrl = "ftp://invalid.local",
                connectionMode = com.example.plugins.PluginConnectionMode.CUSTOM_ENDPOINT
            )
        )
        assertFalse(badUrlRes.first)
        assertTrue(badUrlRes.second.contains("https://"))

        val err404Res = engine.verifyConnection(
            plugin,
            com.example.plugins.ConnectedPluginConfig(
                pluginId = "custom_test",
                apiToken = "abc",
                endpointUrl = "https://example.com/api",
                connectionMode = com.example.plugins.PluginConnectionMode.CUSTOM_ENDPOINT
            )
        )
        assertFalse(err404Res.first)
        assertTrue(err404Res.second.contains("404"))
    }
}
