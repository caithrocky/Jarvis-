package com.example.assistant

import java.util.Locale

enum class SearchEffectCategory {
    GENERAL_WEB,
    GOOGLE,
    WIKIPEDIA,
    NEWS,
    SPECIFIC_PLATFORM,
    UNKNOWN_KNOWLEDGE,
    MUSIC_DISCOVERY
}

/**
 * Natural spoken searching feedback effects so ZYRAX responds immediately with lifelike,
 * non-repetitive acknowledgements whenever looking up information on Google, Wikipedia,
 * news feeds, or specific websites.
 */
object SearchFeedbackCatalog {

    val generalWebEffects: List<String> = listOf(
        "Let me check that one for you.",
        "One moment, looking that up online right now.",
        "Hang on a second, scanning the web for you.",
        "Let me run a quick search on the internet.",
        "Give me just a second — checking live web sources now.",
        "On it, Sir — hunting that down online right now.",
        "Just a moment, pulling fresh information from the web.",
        "Let me dive into the internet and check that for you.",
        "Hold tight for one second while I look that up.",
        "Checking the live web right now — be right back with it."
    )

    val googleEffects: List<String> = listOf(
        "Let me check that on Google for you.",
        "Pulling up Google search results right now.",
        "One second, asking Google and scanning the top results.",
        "Let me run that through Google for you, Sir.",
        "Heading over to Google to find the exact match now.",
        "Just a moment — searching Google for that right away.",
        "Let me check Google's live index on that one.",
        "Jumping onto Google now to pull that up for you."
    )

    val wikipediaEffects: List<String> = listOf(
        "Let me check that one on Wikipedia for you.",
        "Pulling up Wikipedia's records right now.",
        "One moment, checking the Wikipedia entry on that.",
        "Let me look that up in Wikipedia for you, Sir.",
        "Give me a second while I read Wikipedia's summary on this.",
        "Scanning Wikipedia and related references now.",
        "Hang on, checking Wikipedia's verified entry for that.",
        "Jumping into Wikipedia right now to get the facts straight."
    )

    val newsEffects: List<String> = listOf(
        "Let me check the news wires for you right now.",
        "Tuning into live news platforms and Wikipedia now.",
        "One moment, scanning today's headlines and reports.",
        "Let me pull the latest reports across major news outlets.",
        "Give me just a second — checking news feeds for that timeframe.",
        "Scanning Citizen Digital, Nation, BBC, and global news feeds now.",
        "Hold on a moment while I gather those news updates for you.",
        "Checking the newsroom archives and live headlines right now."
    )

    val specificPlatformEffects: List<String> = listOf(
        "Jumping over to %s to search that for you right now.",
        "Opening %s and looking that up now, Sir.",
        "Let me check %s for that right away.",
        "Scanning %s for the best match now.",
        "Taking a quick look on %s for you.",
        "Heading straight to %s to pull that up.",
        "On it — searching %s right now, Sir.",
        "Let me search %s and bring it right up."
    )

    val unknownKnowledgeEffects: List<String> = listOf(
        "Good question — let me check Wikipedia and the web for you.",
        "Let me double-check that on Wikipedia and online sources.",
        "One moment, verifying that on Wikipedia and live search.",
        "Hold on, let me look that up properly before I answer.",
        "Let me check trusted sources online so I get this right for you.",
        "Give me one second to verify the facts on Wikipedia and Google."
    )

    val musicDiscoveryEffects: List<String> = listOf(
        "Let me check your music options right away, Sir.",
        "Queueing that track up for you now, Sir.",
        "Checking your players to get the music rolling."
    )

    private var lastPickedPhrase: String? = null
    private var rollingCursor: Int = 0

    @Synchronized
    fun nextPhrase(
        category: SearchEffectCategory,
        platformLabel: String = "",
        seedHint: String = ""
    ): String {
        val pool = when (category) {
            SearchEffectCategory.GENERAL_WEB -> generalWebEffects
            SearchEffectCategory.GOOGLE -> googleEffects
            SearchEffectCategory.WIKIPEDIA -> wikipediaEffects
            SearchEffectCategory.NEWS -> newsEffects
            SearchEffectCategory.SPECIFIC_PLATFORM -> specificPlatformEffects
            SearchEffectCategory.UNKNOWN_KNOWLEDGE -> unknownKnowledgeEffects
            SearchEffectCategory.MUSIC_DISCOVERY -> musicDiscoveryEffects
        }
        val cleanPlatform = platformLabel.trim().ifBlank { "the web" }
        val stepOffset = kotlin.math.abs(seedHint.hashCode()) % pool.size
        var idx = (rollingCursor + stepOffset) % pool.size
        var raw = pool[idx]
        var formatted = if ("%s" in raw) raw.format(cleanPlatform) else raw
        if (formatted == lastPickedPhrase && pool.size > 1) {
            idx = (idx + 1) % pool.size
            raw = pool[idx]
            formatted = if ("%s" in raw) raw.format(cleanPlatform) else raw
        }
        rollingCursor = (rollingCursor + 1) % 1024
        lastPickedPhrase = formatted
        return formatted
    }

    fun categoryForPlatform(platform: String): SearchEffectCategory {
        return when (platform.lowercase(Locale.US).trim()) {
            "wikipedia", "wiki" -> SearchEffectCategory.WIKIPEDIA
            "google" -> SearchEffectCategory.GOOGLE
            else -> SearchEffectCategory.SPECIFIC_PLATFORM
        }
    }

    fun totalEffectCount(): Int {
        return generalWebEffects.size +
            googleEffects.size +
            wikipediaEffects.size +
            newsEffects.size +
            specificPlatformEffects.size +
            unknownKnowledgeEffects.size +
            musicDiscoveryEffects.size
    }
}
