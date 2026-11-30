package com.example.assistant

/**
 * Tracks autonomous UI execution progress without throwing premature "loop errors" during
 * legitimate multi-step scrolling/picker adjustments, while detecting truly stagnant no-op actions,
 * feeding blocked hints back to the planner, supplying recovery gestures, and distilling clean workflows.
 */
class AutonomousLoopGuard(
    private val maxProgressiveRepeats: Int = 6,
    private val maxStagnantBeforeBlock: Int = 2
) {
    private val stagnantCounts = mutableMapOf<String, Int>()
    private val blockedOnScreen = mutableMapOf<Int, MutableSet<String>>()
    private val blockedLabels = mutableMapOf<Int, MutableList<String>>()

    private var lastSig: String = ""
    private var progressiveRepeatCount: Int = 0
    private var recoveryStepCount: Int = 0

    fun keyFor(screenHash: Int, sig: String): String = "$screenHash|$sig"

    fun isBlocked(screenHash: Int, sig: String): Boolean {
        if (blockedOnScreen[screenHash]?.contains(sig) == true) return true
        return sig == lastSig && progressiveRepeatCount >= maxProgressiveRepeats
    }

    fun recordOutcome(
        screenHash: Int,
        sig: String,
        humanLabel: String,
        ok: Boolean,
        screenChanged: Boolean
    ) {
        val compositeKey = keyFor(screenHash, sig)
        if (!ok) {
            // Immediate failures (e.g., node not found) should not be retried verbatim on the same screen
            blockedOnScreen.getOrPut(screenHash) { mutableSetOf() }.add(sig)
            blockedLabels.getOrPut(screenHash) { mutableListOf() }.let { list ->
                if (humanLabel !in list) list.add(humanLabel)
            }
            return
        }

        if (screenChanged) {
            // Genuine UI progress (e.g. spinning alarm wheel or scrolling down a long list)
            stagnantCounts.remove(compositeKey)
            progressiveRepeatCount = if (sig == lastSig) progressiveRepeatCount + 1 else 1
            lastSig = sig
        } else {
            // Action succeeded technically, but screen hierarchy did not change
            val nextStagnant = (stagnantCounts[compositeKey] ?: 0) + 1
            stagnantCounts[compositeKey] = nextStagnant
            if (nextStagnant >= maxStagnantBeforeBlock) {
                blockedOnScreen.getOrPut(screenHash) { mutableSetOf() }.add(sig)
                blockedLabels.getOrPut(screenHash) { mutableListOf() }.let { list ->
                    if (humanLabel !in list) list.add(humanLabel)
                }
            }
        }
    }

    fun buildBlockedPromptHint(currentScreenHash: Int): String {
        val blocked = blockedLabels[currentScreenHash].orEmpty()
        return if (blocked.isEmpty()) {
            ""
        } else {
            "AVOID ALREADY-FAILED/NO-OP ACTIONS ON THIS SCREEN: ${blocked.joinToString(", ")}. Pick a different control, scroll/swipe to reveal more, or go back."
        }
    }

    fun suggestRecoveryAction(lastCmd: ParsedSystemCommand): ParsedSystemCommand? {
        if (recoveryStepCount >= 3) return null
        val step = recoveryStepCount++
        return when (lastCmd.kind) {
            SystemIntentKind.SCROLL_REGION -> {
                val nextDir = when (lastCmd.secondaryArg.lowercase()) {
                    "down" -> "up"
                    "up" -> "down"
                    "left" -> "right"
                    "right" -> "left"
                    else -> "down"
                }
                when (step) {
                    0 -> ParsedSystemCommand(SystemIntentKind.SCROLL_REGION, lastCmd.primaryArg, nextDir)
                    1 -> ParsedSystemCommand(SystemIntentKind.SCROLL_SCREEN, "down")
                    else -> ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "back")
                }
            }
            SystemIntentKind.SCROLL_SCREEN, SystemIntentKind.FREE_ROAM_SCROLL, SystemIntentKind.SCROLL_TO_TEXT -> {
                when (step) {
                    0 -> ParsedSystemCommand(SystemIntentKind.SCROLL_SCREEN, if (lastCmd.primaryArg.equals("up", true)) "down" else "up")
                    1 -> ParsedSystemCommand(SystemIntentKind.FREE_ROAM_SCROLL, "right", "single")
                    else -> ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "back")
                }
            }
            else -> {
                when (step) {
                    0 -> ParsedSystemCommand(SystemIntentKind.SCROLL_SCREEN, "down")
                    1 -> ParsedSystemCommand(SystemIntentKind.SCROLL_REGION, "center", "up")
                    else -> ParsedSystemCommand(SystemIntentKind.GLOBAL_NAV, "back")
                }
            }
        }
    }

    companion object {
        fun distillCleanSteps(rawSteps: List<String>): String {
            return rawSteps
                .filter { !it.contains("(no screen change)") && !it.contains("(failed)") && !it.startsWith("RECOVERY:") }
                .ifEmpty { rawSteps.filter { !it.contains("(failed)") } }
                .takeLast(12)
                .joinToString(" -> ")
        }
    }
}
