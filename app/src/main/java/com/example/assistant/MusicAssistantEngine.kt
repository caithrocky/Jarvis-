package com.example.assistant

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.util.Locale

data class MusicAppChoice(
    val label: String,
    val packageName: String,
    val isOfflineLocal: Boolean,
    val isBrowserFallback: Boolean = false
)

data class RecommendedTrack(
    val title: String,
    val artist: String,
    val mood: String,
    val reason: String
) {
    val displayQuery: String get() = "$title $artist".trim()
    val spokenLabel: String get() = "\"$title\" by $artist"
}

/**
 * Discovers real local/offline music players and online music streaming platforms installed
 * on the device, recommends songs by mood/time when none is specified, and dispatches playback.
 */
object MusicAssistantEngine {

    const val SOURCE_TYPE_LOCAL = "LOCAL_OFFLINE"
    const val SOURCE_TYPE_ONLINE = "ONLINE"
    const val CHROME_YT_MUSIC_PKG = "chrome_youtube_music"
    const val CHROME_YOUTUBE_PKG = "chrome_youtube"

    private val knownOfflinePackages = mapOf(
        "com.transsion.music" to "Boomplay / Music",
        "com.tecno.music" to "Tecno Music",
        "com.sec.android.app.music" to "Samsung Music",
        "com.miui.player" to "Mi Music",
        "in.krosbits.musicolet" to "Musicolet",
        "com.maxmpz.audioplayer" to "Poweramp",
        "org.videolan.vlc" to "VLC",
        "com.rhmsoft.pulsar" to "Pulsar",
        "com.dywx.larkplayer" to "Lark Player",
        "com.piyush.music" to "Oto Music",
        "com.kodarkooperativet.blackplayerfree" to "BlackPlayer",
        "com.aimp.player" to "AIMP",
        "com.google.android.apps.nbu.files" to "Files by Google",
        "com.oppo.music" to "Music",
        "com.coloros.music" to "Music",
        "com.android.music" to "Music Player",
        "com.vivo.music" to "i Music",
        "com.huawei.music" to "Huawei Music"
    )

    private val knownOnlinePackages = mapOf(
        "com.spotify.music" to "Spotify",
        "com.spotify.lite" to "Spotify Lite",
        "com.google.android.apps.youtube.music" to "YouTube Music",
        "com.google.android.youtube" to "YouTube",
        "com.afmobi.boomplayer" to "Boomplay",
        "com.audiomack" to "Audiomack",
        "com.soundcloud.android" to "SoundCloud",
        "com.apple.android.music" to "Apple Music",
        "deezer.android.app" to "Deezer",
        "com.aspiro.tidal" to "Tidal",
        "com.amazon.mp3" to "Amazon Music"
    )

    private val localKeywords = listOf(
        "music", "player", "mp3", "audio", "vlc", "musicolet", "poweramp", "pulsar", "lark", "aimp", "oto", "blackplayer", "phonograph"
    )
    private val onlineKeywords = listOf(
        "spotify", "youtube", "audiomack", "soundcloud", "deezer", "tidal", "boomplay", "apple music", "shazam", "pandora", "anghami"
    )

    fun discoverInstalledMusicSources(context: Context): Pair<List<MusicAppChoice>, List<MusicAppChoice>> {
        val pm = context.packageManager
        val discovered = LinkedHashMap<String, MusicAppChoice>()

        // 1. Query launcher apps tagged as Music / Audio or matching music players
        val launcherApps = JarvisSystemAssistant.listInstalledLauncherApps(context)
        for (app in launcherApps) {
            val pkg = app.packageName
            val lowerPkg = pkg.lowercase(Locale.US)
            val lowerName = app.appName.lowercase(Locale.US)
            when {
                pkg in knownOnlinePackages -> {
                    discovered[pkg] = MusicAppChoice(
                        label = knownOnlinePackages[pkg] ?: app.appName,
                        packageName = pkg,
                        isOfflineLocal = false
                    )
                }
                pkg in knownOfflinePackages -> {
                    discovered[pkg] = MusicAppChoice(
                        label = app.appName.ifBlank { knownOfflinePackages[pkg] ?: "Music" },
                        packageName = pkg,
                        isOfflineLocal = true
                    )
                }
                onlineKeywords.any { lowerName.contains(it) || lowerPkg.contains(it) } -> {
                    discovered[pkg] = MusicAppChoice(app.appName, pkg, isOfflineLocal = false)
                }
                localKeywords.any { lowerName.contains(it) || lowerPkg.contains(it) } -> {
                    discovered[pkg] = MusicAppChoice(app.appName, pkg, isOfflineLocal = true)
                }
            }
        }

        // 2. Query Android audio/* VIEW handlers + CATEGORY_APP_MUSIC + MEDIA_PLAY_FROM_SEARCH handlers
        val intents = listOf(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC),
            Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH),
            Intent(Intent.ACTION_VIEW).setType("audio/*")
        )
        for (intent in intents) {
            val resolved = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
            }.getOrDefault(emptyList())
            for (info in resolved) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == context.packageName || discovered.containsKey(pkg)) continue
                val label = info.loadLabel(pm).toString().trim().ifBlank { pkg.substringAfterLast('.') }
                val lower = "$label $pkg".lowercase(Locale.US)
                if (lower.contains("browser") || lower.contains("chrome")) continue
                val isOnline = pkg in knownOnlinePackages || onlineKeywords.any { lower.contains(it) }
                discovered[pkg] = MusicAppChoice(label = label, packageName = pkg, isOfflineLocal = !isOnline)
            }
        }

        val localApps = discovered.values.filter { it.isOfflineLocal }.distinctBy { it.packageName }
        val onlineApps = discovered.values.filter { !it.isOfflineLocal }.toMutableList()
        // Always include Chrome online fallbacks so users without Spotify/YT Music installed still have online streaming
        onlineApps.add(
            MusicAppChoice(
                label = "YouTube Music (Web)",
                packageName = CHROME_YT_MUSIC_PKG,
                isOfflineLocal = false,
                isBrowserFallback = true
            )
        )
        onlineApps.add(
            MusicAppChoice(
                label = "YouTube (Web)",
                packageName = CHROME_YOUTUBE_PKG,
                isOfflineLocal = false,
                isBrowserFallback = true
            )
        )
        return localApps to onlineApps.distinctBy { it.packageName }
    }

    fun isGenericOrRecommendationMusicRequest(songArg: String): Boolean {
        val clean = songArg.lowercase(Locale.US)
            .replace(Regex("[!?.,]+$"), "")
            .trim()
        if (clean.isBlank()) return true
        val genericPhrases = setOf(
            "music", "a song", "some music", "some songs", "songs", "something", "anything",
            "something good", "something nice", "something chill", "a good song", "nice song",
            "good music", "nice music", "track", "a track", "random song", "random music",
            "me a song", "me some music", "recommend", "a recommendation"
        )
        if (clean in genericPhrases) return true
        if (Regex("^(?:some|any|good|nice|relaxing|chill|happy|sad|hype|upbeat|afrobeats?|gospel|worship|jazz|lofi|lo-fi|hip hop|r&b|pop|rock|amapiano|bongo)\\s+(?:music|song|songs|tracks?|beats?)$")
                .containsMatchIn(clean)
        ) {
            return true
        }
        if (clean.startsWith("something ") || clean.contains("recommend")) return true
        return false
    }

    private val curatedCatalog: List<RecommendedTrack> = listOf(
        RecommendedTrack("As It Was", "Harry Styles", "upbeat morning pop", "It's bright, upbeat, and easy to vibe to."),
        RecommendedTrack("Last Last", "Burna Boy", "afrobeats", "One of the smoothest Afrobeats hits with great energy."),
        RecommendedTrack("Blinding Lights", "The Weeknd", "energetic workout synth", "High-energy synth groove that keeps momentum going."),
        RecommendedTrack("Essence", "Wizkid feat. Tems", "chill afrobeats r&b", "Warm, laid-back Afrobeats rhythm for relaxing."),
        RecommendedTrack("Snooze", "SZA", "chill r&b evening", "Smooth R&B mood ideal for winding down."),
        RecommendedTrack("Calm Down", "Rema", "afrobeats", "Relaxed, catchy Afrobeats flow that works anytime."),
        RecommendedTrack("Nairobi", "Sauti Sol", "kenyan chill", "A timeless Kenyan classic with great feel-good vocals."),
        RecommendedTrack("Weightless", "Marconi Union", "focus instrumental", "Gentle ambient soundscape designed for deep focus."),
        RecommendedTrack("Sunflower", "Post Malone & Swae Lee", "feel good", "Light, melodic groove that lifts the mood immediately."),
        RecommendedTrack("Levitating", "Dua Lipa", "energetic dance pop", "Crisp, upbeat rhythm to keep your energy up."),
        RecommendedTrack("Midnight City", "M83", "futuristic synth", "Futuristic electronic atmosphere that fits a late-night drive."),
        RecommendedTrack("Goodness of God", "CeCe Winans", "worship gospel", "Uplifting gospel track with rich vocals.")
    )

    fun recommendSong(
        moodOrPrompt: String,
        hourOfDay: Int = 12,
        excludeSongs: Set<String> = emptySet()
    ): RecommendedTrack {
        val lower = moodOrPrompt.lowercase(Locale.US)
        val filtered = curatedCatalog.filter {
            it.title.lowercase(Locale.US) !in excludeSongs
        }.ifEmpty { curatedCatalog }

        val moodMatches = when {
            lower.contains("afrobeat") || lower.contains("amapiano") ->
                filtered.filter { "afrobeats" in it.mood }
            lower.contains("kenya") || lower.contains("sauti") || lower.contains("bongo") ->
                filtered.filter { "kenyan" in it.mood }.ifEmpty { filtered.filter { "afrobeats" in it.mood } }
            lower.contains("gospel") || lower.contains("worship") ->
                filtered.filter { "worship" in it.mood || "gospel" in it.mood }
            lower.contains("focus") || lower.contains("study") || lower.contains("work") || lower.contains("lofi") || lower.contains("lo-fi") || lower.contains("calm") || lower.contains("piano") ->
                filtered.filter { "focus" in it.mood || "chill" in it.mood }
            lower.contains("chill") || lower.contains("relax") || lower.contains("night") || lower.contains("sleep") ->
                filtered.filter { "chill" in it.mood || "r&b" in it.mood || "focus" in it.mood }
            lower.contains("workout") || lower.contains("gym") || lower.contains("hype") || lower.contains("energy") || lower.contains("upbeat") ->
                filtered.filter { "energetic" in it.mood || "upbeat" in it.mood }
            hourOfDay in 5..11 ->
                filtered.filter { "morning" in it.mood || "upbeat" in it.mood || "feel good" in it.mood }
            hourOfDay in 18..23 || hourOfDay in 0..4 ->
                filtered.filter { "chill" in it.mood || "evening" in it.mood || "futuristic" in it.mood }
            else -> filtered
        }
        return (moodMatches.ifEmpty { filtered }).first()
    }

    fun resolveChoiceFromReply(
        replyLower: String,
        localApps: List<MusicAppChoice>,
        onlineApps: List<MusicAppChoice>
    ): MusicAppChoice? {
        val all = localApps + onlineApps
        // Exact or partial label match (prefer non-browser installed app if both exist unless user specifies "web"/"chrome")
        val wantsBrowser = replyLower.contains("chrome") || replyLower.contains("web") || replyLower.contains("browser")
        val labelMatch = all.sortedBy { it.isBrowserFallback }.firstOrNull { choice ->
            val l = choice.label.lowercase(Locale.US)
            val shortToken = l.substringBefore(" (").trim()
            (replyLower.contains(shortToken) && shortToken.length >= 3 && (!choice.isBrowserFallback || wantsBrowser || all.none { !it.isBrowserFallback && it.label.lowercase(Locale.US).startsWith(shortToken) }))
        }
        if (labelMatch != null) return labelMatch

        if (replyLower.contains("youtube music") || replyLower.contains("yt music")) {
            return onlineApps.firstOrNull { it.packageName == "com.google.android.apps.youtube.music" }
                ?: onlineApps.firstOrNull { it.packageName == CHROME_YT_MUSIC_PKG }
        }
        if (replyLower.contains("youtube") || replyLower.contains("yt")) {
            return onlineApps.firstOrNull { it.packageName == "com.google.android.youtube" }
                ?: onlineApps.firstOrNull { it.packageName == CHROME_YOUTUBE_PKG }
        }
        if (replyLower.contains("local") || replyLower.contains("offline") || replyLower.contains("device") ||
            replyLower.contains("phone") || replyLower.contains("storage") || replyLower.contains("my music") ||
            replyLower.contains("downloaded")
        ) {
            return localApps.firstOrNull()
        }
        if (replyLower.contains("online") || replyLower.contains("stream") || replyLower.contains("internet")) {
            return onlineApps.firstOrNull { !it.isBrowserFallback } ?: onlineApps.firstOrNull()
        }
        return null
    }

    /**
     * Launches music playback in the chosen local offline or online app.
     * Returns Pair(launched, requiresAccessibilitySearchPlayFallback).
     */
    fun launchTrackInChoice(
        context: Context,
        choice: MusicAppChoice,
        songQuery: String
    ): Pair<SystemExecutionResult, Boolean> {
        val cleanQuery = songQuery.trim()
        if (choice.packageName == CHROME_YT_MUSIC_PKG) {
            val url = "https://music.youtube.com/search?q=${Uri.encode(cleanQuery)}"
            val res = JarvisSystemAssistant.openWebsiteInChrome(context, url).copy(
                replyText = "Playing \"$cleanQuery\" on YouTube Music in Chrome, Sir.",
                actionLabel = "YouTube Music"
            )
            return res to true
        }
        if (choice.packageName == CHROME_YOUTUBE_PKG) {
            val url = "https://www.youtube.com/results?search_query=${Uri.encode(cleanQuery)}"
            val res = JarvisSystemAssistant.openWebsiteInChrome(context, url).copy(
                replyText = "Opening \"$cleanQuery\" on YouTube in Chrome, Sir.",
                actionLabel = "YouTube Music"
            )
            return res to true
        }

        // Spotify deep link
        if (choice.packageName.startsWith("com.spotify")) {
            val spotifyUri = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:${Uri.encode(cleanQuery)}")).apply {
                setPackage(choice.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(spotifyUri); true }.getOrDefault(false)) {
                return SystemExecutionResult(
                    true,
                    "Searching ${choice.label} for \"$cleanQuery\", Sir.",
                    choice.label,
                    true
                ) to true
            }
        }

        // Standard Android MEDIA_PLAY_FROM_SEARCH targeted directly at the chosen local or online app
        val mediaSearchIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            setPackage(choice.packageName)
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            putExtra(SearchManager.QUERY, cleanQuery)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val canHandleMediaSearch = runCatching {
            mediaSearchIntent.resolveActivity(context.packageManager) != null
        }.getOrDefault(false)
        if (canHandleMediaSearch && runCatching { context.startActivity(mediaSearchIntent); true }.getOrDefault(false)) {
            val prefix = if (choice.isOfflineLocal) "Playing from local ${choice.label}" else "Searching ${choice.label}"
            return SystemExecutionResult(
                true,
                "$prefix for \"$cleanQuery\", Sir.",
                choice.label,
                true
            ) to false
        }

        // Fallback: open the selected player directly so Coordinator can drive its search bar via Accessibility
        val launchIntent = context.packageManager.getLaunchIntentForPackage(choice.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (launchIntent != null && runCatching { context.startActivity(launchIntent); true }.getOrDefault(false)) {
            return SystemExecutionResult(
                true,
                "Opening ${choice.label} to look for \"$cleanQuery\", Sir.",
                choice.label,
                true
            ) to true
        }

        return SystemExecutionResult(
            false,
            "I couldn't launch ${choice.label} for \"$cleanQuery\", Sir.",
            "Music Player Error",
            false
        ) to false
    }
}
