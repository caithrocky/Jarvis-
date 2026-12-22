package com.example.assistant

import com.example.data.local.MemoryFactEntity
import com.example.data.remote.JarvisAiResult
import com.example.data.remote.NvidiaNimClient
import com.example.data.remote.WebKnowledgeClient
import com.example.domain.model.AiModelOption
import com.example.security.SecretsConfig
import com.example.voice.VoiceNaturalnessSanitizer
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import kotlin.math.ln
import kotlin.random.Random

data class QuantSimulationResult(
    val startingEquity: Double,
    val winRatePct: Double,
    val rewardToRisk: Double,
    val riskPerTradePct: Double,
    val numTrades: Int,
    val expectedValueR: Double,
    val fullKellyPct: Double,
    val halfKellyPct: Double,
    val medianFinalEquity: Double,
    val p10FinalEquity: Double,
    val p90FinalEquity: Double,
    val riskOfDrawdown30Pct: Double,
    val p10Curve: List<Double>,
    val p50Curve: List<Double>,
    val p90Curve: List<Double>,
    val sampleCurves: List<List<Double>>
)

data class RegexMatchItem(
    val matchText: String,
    val start: Int,
    val end: Int,
    val groups: List<String>
)

data class ClipboardIntelReport(
    val kind: String,
    val summary: String,
    val suggestedActionLabel: String,
    val suggestedPrompt: String
)

data class CouncilAgentVoice(
    val roleTitle: String,
    val badge: String,
    val insight: String
)

data class CouncilDeliberationResult(
    val question: String,
    val agents: List<CouncilAgentVoice>,
    val synthesis: String,
    val isLiveAi: Boolean
)

data class DeepResearchDossier(
    val topic: String,
    val markdownBody: String,
    val sources: List<String>,
    val generatedAtMs: Long = System.currentTimeMillis()
)

object ZyraxIntelForge {

    fun simulateQuantMonteCarlo(
        startingEquity: Double = 10_000.0,
        winRatePct: Double = 55.0,
        rewardToRisk: Double = 2.0,
        riskPerTradePct: Double = 1.5,
        numTrades: Int = 100,
        trials: Int = 360,
        seed: Int = 42
    ): QuantSimulationResult {
        val eq0 = startingEquity.coerceAtLeast(100.0)
        val p = (winRatePct / 100.0).coerceIn(0.05, 0.95)
        val rr = rewardToRisk.coerceIn(0.2, 20.0)
        val riskFrac = (riskPerTradePct / 100.0).coerceIn(0.001, 0.25)
        val trades = numTrades.coerceIn(10, 500)
        val nTrials = trials.coerceIn(50, 1000)

        val evR = (p * rr) - (1.0 - p)
        val rawKelly = ((p * rr) - (1.0 - p)) / rr
        val fullKellyPct = (rawKelly * 100.0).coerceIn(0.0, 100.0)
        val halfKellyPct = fullKellyPct * 0.5

        val rng = Random(seed)
        val allPaths = Array(nTrials) { DoubleArray(trades + 1) }
        var dd30Count = 0

        for (t in 0 until nTrials) {
            var equity = eq0
            var peak = eq0
            var hitDd30 = false
            allPaths[t][0] = eq0
            for (step in 1..trades) {
                val win = rng.nextDouble() < p
                equity = if (win) {
                    equity * (1.0 + riskFrac * rr)
                } else {
                    (equity * (1.0 - riskFrac)).coerceAtLeast(0.01)
                }
                if (equity > peak) peak = equity
                if ((peak - equity) / peak >= 0.30) hitDd30 = true
                allPaths[t][step] = equity
            }
            if (hitDd30) dd30Count++
        }

        val p10Curve = ArrayList<Double>(trades + 1)
        val p50Curve = ArrayList<Double>(trades + 1)
        val p90Curve = ArrayList<Double>(trades + 1)
        for (step in 0..trades) {
            val col = DoubleArray(nTrials) { t -> allPaths[t][step] }.sortedArray()
            p10Curve.add(col[(nTrials * 0.10).toInt().coerceIn(0, nTrials - 1)])
            p50Curve.add(col[(nTrials * 0.50).toInt().coerceIn(0, nTrials - 1)])
            p90Curve.add(col[(nTrials * 0.90).toInt().coerceIn(0, nTrials - 1)])
        }

        val sampleCurves = (0 until minOf(6, nTrials)).map { idx -> allPaths[idx].toList() }

        return QuantSimulationResult(
            startingEquity = eq0,
            winRatePct = winRatePct,
            rewardToRisk = rr,
            riskPerTradePct = riskPerTradePct,
            numTrades = trades,
            expectedValueR = evR,
            fullKellyPct = fullKellyPct,
            halfKellyPct = halfKellyPct,
            medianFinalEquity = p50Curve.last(),
            p10FinalEquity = p10Curve.last(),
            p90FinalEquity = p90Curve.last(),
            riskOfDrawdown30Pct = (dd30Count.toDouble() / nTrials.toDouble()) * 100.0,
            p10Curve = p10Curve,
            p50Curve = p50Curve,
            p90Curve = p90Curve,
            sampleCurves = sampleCurves
        )
    }

    fun hashDigest(algorithm: String, input: String): String {
        val md = MessageDigest.getInstance(algorithm)
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private const val B64_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun encodeBase64(bytes: ByteArray): String {
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0

            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(B64_CHARS[(triple ushr 18) and 0x3F])
            out.append(B64_CHARS[(triple ushr 12) and 0x3F])
            out.append(if (hasB1) B64_CHARS[(triple ushr 6) and 0x3F] else '=')
            out.append(if (hasB2) B64_CHARS[triple and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun decodeBase64(raw: String): ByteArray {
        val clean = raw.trim()
            .replace('-', '+')
            .replace('_', '/')
            .filter { it in B64_CHARS || it == '=' }
        if (clean.isEmpty()) return ByteArray(0)
        val rev = IntArray(128) { -1 }.apply {
            B64_CHARS.forEachIndexed { idx, c -> this[c.code] = idx }
        }
        val out = ArrayList<Byte>((clean.length * 3) / 4)
        var i = 0
        while (i + 3 < clean.length) {
            val c0 = rev.getOrElse(clean[i].code) { -1 }.coerceAtLeast(0)
            val c1 = rev.getOrElse(clean[i + 1].code) { -1 }.coerceAtLeast(0)
            val c2Char = clean[i + 2]
            val c3Char = clean[i + 3]
            val c2 = if (c2Char == '=') 0 else rev.getOrElse(c2Char.code) { -1 }.coerceAtLeast(0)
            val c3 = if (c3Char == '=') 0 else rev.getOrElse(c3Char.code) { -1 }.coerceAtLeast(0)
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            out.add(((triple ushr 16) and 0xFF).toByte())
            if (c2Char != '=') out.add(((triple ushr 8) and 0xFF).toByte())
            if (c3Char != '=') out.add((triple and 0xFF).toByte())
            i += 4
        }
        return out.toByteArray()
    }

    fun inspectJwt(token: String): String {
        val parts = token.trim().split(".")
        if (parts.size < 2) return "Not a valid JWT (expected header.payload.signature)."
        return runCatching {
            val header = String(decodeBase64(parts[0]), Charsets.UTF_8)
            val payload = String(decodeBase64(parts[1]), Charsets.UTF_8)
            "HEADER:\n$header\n\nPAYLOAD:\n$payload\n\nSIGNATURE PRESENT: ${parts.size >= 3 && parts[2].isNotBlank()}"
        }.getOrElse { ex ->
            "Could not decode JWT payload: ${ex.message ?: "invalid Base64"}"
        }
    }

    fun generateSecurePassword(length: Int = 24, includeSymbols: Boolean = true): Pair<String, Double> {
        val len = length.coerceIn(8, 64)
        val upper = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        val lower = "abcdefghijkmnopqrstuvwxyz"
        val digits = "23456789"
        val symbols = "!@#\$%^&*()-_=+[]{}:?"
        val pool = if (includeSymbols) upper + lower + digits + symbols else upper + lower + digits
        val sr = SecureRandom()
        val pwd = buildString(len) {
            repeat(len) { append(pool[sr.nextInt(pool.length)]) }
        }
        val entropyBits = len * (ln(pool.length.toDouble()) / ln(2.0))
        return pwd to entropyBits
    }

    fun evaluateRegex(pattern: String, text: String): List<RegexMatchItem> {
        if (pattern.isBlank() || text.isBlank()) return emptyList()
        val regex = Regex(pattern)
        return regex.findAll(text).take(40).map { m ->
            RegexMatchItem(
                matchText = m.value,
                start = m.range.first,
                end = m.range.last + 1,
                groups = m.groupValues.drop(1)
            )
        }.toList()
    }

    fun classifyClipboard(text: String): ClipboardIntelReport {
        val t = text.trim()
        return when {
            t.matches(Regex("^https?://\\S+$", RegexOption.IGNORE_CASE)) ->
                ClipboardIntelReport(
                    kind = "Web URL",
                    summary = "Detected link (${t.take(56)})",
                    suggestedActionLabel = "Summarize Link",
                    suggestedPrompt = "Search and explain what this link is about: $t"
                )
            t.startsWith("{") && t.endsWith("}") ->
                ClipboardIntelReport(
                    kind = "JSON Payload",
                    summary = "Structured JSON (${t.length} chars)",
                    suggestedActionLabel = "Explain JSON",
                    suggestedPrompt = "Analyze and summarize this JSON cleanly:\n$t"
                )
            t.count { it == '.' } == 2 && t.startsWith("eyJ") ->
                ClipboardIntelReport(
                    kind = "JWT Token",
                    summary = "Bearer JSON Web Token detected",
                    suggestedActionLabel = "Inspect Claims",
                    suggestedPrompt = "Inspect this JWT claims summary (without leaking secrets): ${inspectJwt(t).take(400)}"
                )
            t.contains("Exception") || t.contains("Error:") || t.contains("at com.") || t.contains("Traceback") ->
                ClipboardIntelReport(
                    kind = "Stack Trace / Error",
                    summary = "Code error / crash log detected",
                    suggestedActionLabel = "Debug Root Cause",
                    suggestedPrompt = "Diagnose the exact root cause and fix for this error:\n${t.take(900)}"
                )
            t.contains("//@version") || t.contains("ta.ema") || t.contains("strategy.entry") ->
                ClipboardIntelReport(
                    kind = "Pine Script / Trading Code",
                    summary = "TradingView Pine Script detected",
                    suggestedActionLabel = "Audit Strategy",
                    suggestedPrompt = "Audit this Pine Script for repainting bugs, edge cases, and risk:\n${t.take(900)}"
                )
            t.matches(Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) ->
                ClipboardIntelReport(
                    kind = "Email Address",
                    summary = t,
                    suggestedActionLabel = "Draft Email",
                    suggestedPrompt = "Draft a concise professional email to $t"
                )
            else ->
                ClipboardIntelReport(
                    kind = "Text Snippet",
                    summary = "${t.length} chars • ${t.split(Regex("\\s+")).size} words",
                    suggestedActionLabel = "Distill Key Points",
                    suggestedPrompt = "Distill the key points and action items from this text:\n${t.take(900)}"
                )
        }
    }

    suspend fun runMultiAgentCouncil(
        question: String,
        nimClient: NvidiaNimClient,
        memories: List<MemoryFactEntity>,
        modelId: String = AiModelOption.DEFAULT_MODEL_ID
    ): CouncilDeliberationResult = coroutineScope {
        val cleanQ = question.trim()
        if (SecretsConfig.nvidiaNimApiKey == null) {
            val mathHint = NextGenCapabilitiesEngine.tryEvaluateMathOrConversion(cleanQ)
            val fallbackAgents = listOf(
                CouncilAgentVoice(
                    roleTitle = "Architect",
                    badge = "STRATEGIST",
                    insight = "Break '$cleanQ' into concrete milestones, verify prerequisites first, and execute the lowest-friction high-leverage step immediately."
                ),
                CouncilAgentVoice(
                    roleTitle = "Red-Team Critic",
                    badge = "RISK",
                    insight = "Watch for hidden assumptions, missing data, and single points of failure. Verify live facts before committing capital or irreversible actions."
                ),
                CouncilAgentVoice(
                    roleTitle = "Quant Engineer",
                    badge = "QUANT",
                    insight = mathHint?.formulaSteps
                        ?: "Add an NVIDIA NIM key in Settings (or download an offline GGUF brain) to run live 4-agent deep model deliberation."
                )
            )
            return@coroutineScope CouncilDeliberationResult(
                question = cleanQ,
                agents = fallbackAgents,
                synthesis = mathHint?.spokenAnswer
                    ?: "Offline Council scaffold ready. Connect NVIDIA NIM in Settings to unleash parallel 4-agent Nemotron deliberation on any problem.",
                isLiveAi = false
            )
        }

        val snap = NvidiaNimClient.LiveContextSnapshot(cognitiveModeDirective = ZyraxCognitiveMode.DEEP_RESEARCH.systemDirective)
        val strategistJob = async {
            nimClient.chatWithStreaming(
                userPrompt = "Role: ARCHITECT STRATEGIST. Analyze this challenge and propose the highest-leverage actionable plan in 3 crisp bullet points:\n$cleanQ",
                modelId = modelId,
                history = emptyList(),
                memories = memories.take(6),
                snapshot = snap,
                maxTokens = 600,
                fastConversational = true,
                onPartialToken = {}
            )
        }
        val criticJob = async {
            nimClient.chatWithStreaming(
                userPrompt = "Role: RED-TEAM RISK AUDITOR. Expose blind spots, failure modes, edge cases, and what could go wrong with:\n$cleanQ",
                modelId = modelId,
                history = emptyList(),
                memories = memories.take(4),
                snapshot = snap,
                maxTokens = 600,
                fastConversational = true,
                onPartialToken = {}
            )
        }
        val quantJob = async {
            nimClient.chatWithStreaming(
                userPrompt = "Role: QUANT & TECHNICAL ENGINEER. Provide numbers, probabilities, formulas, or exact technical architecture for:\n$cleanQ",
                modelId = modelId,
                history = emptyList(),
                memories = memories.take(4),
                snapshot = snap,
                maxTokens = 600,
                fastConversational = true,
                onPartialToken = {}
            )
        }

        val stratRes = strategistJob.await()
        val criticRes = criticJob.await()
        val quantRes = quantJob.await()

        val stratText = (stratRes as? JarvisAiResult.Success)?.replyText?.trim()
            ?: "Focus on the core objective with measurable checkpoints."
        val criticText = (criticRes as? JarvisAiResult.Success)?.replyText?.trim()
            ?: "Validate edge cases and external dependencies before execution."
        val quantText = (quantRes as? JarvisAiResult.Success)?.replyText?.trim()
            ?: "Track key ratios, time cost, and downside limits."

        val synthPrompt = """
            You are Z.Y.R.A.X Executive Synthesizer. Fuse these 3 expert agent viewpoints into ONE decisive, crystal-clear final recommendation for Rocky (4-6 sentences max):
            Question: $cleanQ
            1) Architect: ${stratText.take(600)}
            2) Red-Team Risk: ${criticText.take(600)}
            3) Quant Engineer: ${quantText.take(600)}
        """.trimIndent()

        val synthRes = nimClient.chatWithStreaming(
            userPrompt = synthPrompt,
            modelId = modelId,
            history = emptyList(),
            memories = memories.take(6),
            snapshot = snap,
            maxTokens = 700,
            fastConversational = true,
            onPartialToken = {}
        )
        val synthText = (synthRes as? JarvisAiResult.Success)?.replyText?.trim()
            ?: "Consensus: Combine the Architect's primary path with the Red-Team's guardrails and Quant thresholds."

        CouncilDeliberationResult(
            question = cleanQ,
            agents = listOf(
                CouncilAgentVoice("Architect", "STRATEGIST", VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(stratText)),
                CouncilAgentVoice("Red-Team Auditor", "RISK", VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(criticText)),
                CouncilAgentVoice("Quant Engineer", "QUANT", VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(quantText))
            ),
            synthesis = VoiceNaturalnessSanitizer.stripAiBoilerplateKeepStructure(synthText),
            isLiveAi = stratRes is JarvisAiResult.Success || criticRes is JarvisAiResult.Success
        )
    }

    suspend fun runDeepResearchDossier(
        topic: String,
        webClient: WebKnowledgeClient,
        nimClient: NvidiaNimClient,
        memories: List<MemoryFactEntity>,
        modelId: String = AiModelOption.DEFAULT_MODEL_ID
    ): DeepResearchDossier = coroutineScope {
        val cleanTopic = topic.trim()
        val q1 = async { runCatching { webClient.searchInternet(cleanTopic) }.getOrNull() }
        val q2 = async { runCatching { webClient.searchWikipediaAndWeb("$cleanTopic facts analysis") }.getOrNull() }
        val res1 = q1.await()
        val res2 = q2.await()
        val allSnippets = ((res1?.items ?: emptyList()) + (res2?.items ?: emptyList()))
            .distinctBy { it.title + it.url }
            .take(6)

        val sources = allSnippets.mapNotNull { s ->
            s.url.takeIf { it.isNotBlank() }?.let { "${s.title} — $it" }
        }
        val webContext = if (allSnippets.isEmpty()) {
            "No live web snippets returned; rely cautiously on verified fundamentals and state uncertainty."
        } else {
            allSnippets.joinToString("\n\n") { "${it.title}\n${it.snippet}\nURL: ${it.url}" }
        }

        val body = if (SecretsConfig.nvidiaNimApiKey != null) {
            val ai = nimClient.chatWithStreaming(
                userPrompt = """
                    Compile a concise Executive Deep Research Dossier on: "$cleanTopic".
                    Structure with Markdown headings:
                    ## Executive Summary
                    ## Key Verified Facts
                    ## Risks & Open Questions
                    ## Recommended Next Actions
                    Use these live sources faithfully and admit if any claim isn't verified:
                    $webContext
                """.trimIndent(),
                modelId = modelId,
                history = emptyList(),
                memories = memories.take(6),
                snapshot = NvidiaNimClient.LiveContextSnapshot(cognitiveModeDirective = ZyraxCognitiveMode.DEEP_RESEARCH.systemDirective),
                maxTokens = 1400,
                fastConversational = false,
                onPartialToken = {}
            )
            (ai as? JarvisAiResult.Success)?.replyText?.trim()
                ?: buildFallbackDossierMarkdown(cleanTopic, allSnippets.map { "- **${it.title}**: ${it.snippet}" })
        } else {
            buildFallbackDossierMarkdown(cleanTopic, allSnippets.map { "- **${it.title}**: ${it.snippet}" })
        }

        DeepResearchDossier(
            topic = cleanTopic,
            markdownBody = body,
            sources = sources
        )
    }

    private fun buildFallbackDossierMarkdown(topic: String, bulletLines: List<String>): String = buildString {
        appendLine("# Deep Research Dossier: $topic")
        appendLine()
        appendLine("## Live Web Findings")
        if (bulletLines.isEmpty()) {
            appendLine("- No internet snippets retrieved right now. Check connectivity or connect NVIDIA NIM for deeper synthesis.")
        } else {
            bulletLines.forEach { appendLine(it) }
        }
    }
}
