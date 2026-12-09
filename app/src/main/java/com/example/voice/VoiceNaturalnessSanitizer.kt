package com.example.voice

/**
 * Strips markdown syntax, robotic "AI speak" boilerplate, excessive hedging,
 * and over-structured bullet formatting so voice responses sound like natural human speech.
 */
object VoiceNaturalnessSanitizer {

    private val boilerplateOpeners = listOf(
        Regex("^\\s*(?:certainly|absolutely|of course|sure thing|great question|definitely|undoubtedly)[,!.:—\\s]+", RegexOption.IGNORE_CASE),
        Regex("^\\s*(?:as an ai(?: language model)?|as your ai(?: assistant)?|as a language model)[^.!?\n]*[.!?\\s]*", RegexOption.IGNORE_CASE),
        Regex("^\\s*(?:here(?:'s| is)\\s+(?:a\\s+)?(?:structured\\s+|detailed\\s+|step-by-step\\s+|comprehensive\\s+)?(?:breakdown|overview|summary|response|answer|analysis)(?:\\s+for\\s+you)?\\s*[:\\-]\\s*)", RegexOption.IGNORE_CASE),
        Regex("^\\s*(?:let me break (?:this|that|it) down for you\\s*[:.!\\-]\\s*)", RegexOption.IGNORE_CASE),
        Regex("^\\s*(?:i(?:'d| would) be happy to help(?: you)?(?: with that)?[.!:,\\s]*)", RegexOption.IGNORE_CASE)
    )

    private val boilerplateClosers = listOf(
        Regex("\\s*(?:please )?let me know if (?:you need|you have|there(?:'s| is)) any(?:thing| further| more)[^.!?\n]*[.!?]?\\s*$", RegexOption.IGNORE_CASE),
        Regex("\\s*(?:i )?hope that helps[.!]?\\s*$", RegexOption.IGNORE_CASE),
        Regex("\\s*feel free to ask[^.!?\n]*[.!?]?\\s*$", RegexOption.IGNORE_CASE),
        Regex("\\s*(?:in summary|to summarize|overall|in conclusion)[,:]?\\s*$", RegexOption.IGNORE_CASE)
    )

    fun cleanForVoice(raw: String): String {
        var text = raw
            .replace(Regex("\\[(?:ACTION|MEMORY|HUD_TITLE):[^\\]]+]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("https?://\\S+"), "")
            .replace(Regex("```[\\s\\S]*?```")) { match ->
                match.value.replace(Regex("```[a-zA-Z0-9_-]*\\s*"), "").replace("```", "").trim()
            }
            .replace(Regex("^\\s{0,3}#{1,6}\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("^\\s*[-*•]+\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("^\\s*(\\d+)[.)]\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("[*_`~>]"), "")

        boilerplateOpeners.forEach { rx ->
            text = text.replace(rx, "")
        }
        boilerplateClosers.forEach { rx ->
            text = text.replace(rx, "")
        }

        // Convert multi-line structured breaks into fluid spoken clauses
        text = text
            .replace(Regex("\\s*\\|\\s*"), ", ")
            .replace(Regex("\\s*\\n+\\s*"), ". ")
            .replace(Regex("([.!?:])\\."), "$1")
            .replace(Regex("\\s{2,}"), " ")
            .trim()

        // Ensure first character stays naturally capitalized if opener stripping lowercased it
        return if (text.isNotEmpty() && text[0].isLowerCase()) {
            text.replaceFirstChar { it.uppercase() }
        } else {
            text
        }
    }

    fun stripAiBoilerplateKeepStructure(raw: String): String {
        var text = raw.trim()
        boilerplateOpeners.forEach { rx ->
            text = text.replace(rx, "")
        }
        boilerplateClosers.forEach { rx ->
            text = text.replace(rx, "")
        }
        return text.trim()
    }
}
