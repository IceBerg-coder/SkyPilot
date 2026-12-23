package com.skypilot.agent.util

import kotlin.math.abs

data class ActionFingerprint(
    val name: String,
    val x: Int? = null,
    val y: Int? = null,
    val text: String? = null
)

data class StepVerification(
    val screenChanged: Boolean,
    val unchangedStreak: Int,
    val repeatedActionCount: Int,
    val hint: String? = null
)

/**
 * Tracks whether actions actually changed the Android screen and detects stuck loops
 * (inspired by minitap-ai/mobile-use's Verifier node).
 */
class ScreenVerifier {
    private var unchangedStreak = 0
    private var lastAction: ActionFingerprint? = null
    private var repeatedActionCount = 0

    fun reset() {
        unchangedStreak = 0
        lastAction = null
        repeatedActionCount = 0
    }

    fun evaluate(
        action: ActionFingerprint,
        beforeTreeSig: String?,
        afterTreeSig: String?,
        beforeShotHash: Int?,
        afterShotHash: Int?
    ): StepVerification {
        val treeCompared = !beforeTreeSig.isNullOrBlank() && !afterTreeSig.isNullOrBlank()
        val shotCompared = beforeShotHash != null && afterShotHash != null

        val screenChanged = when {
            treeCompared && beforeTreeSig != afterTreeSig -> true
            shotCompared && beforeShotHash != afterShotHash -> true
            !treeCompared && !shotCompared -> true // Cannot prove unchanged
            else -> false
        }

        val isRepeated = lastAction?.let { isSimilarAction(it, action) } == true
        repeatedActionCount = if (isRepeated) repeatedActionCount + 1 else 1
        lastAction = action

        unchangedStreak = if (screenChanged) 0 else unchangedStreak + 1

        val hint = when {
            unchangedStreak >= 3 ->
                "STUCK: Screen has not changed for $unchangedStreak steps. Do NOT repeat ${action.name} here. Try open_app, go_back, scrolling, or tapping a completely different node from the UI Tree."
            unchangedStreak >= 2 || (!screenChanged && repeatedActionCount >= 2) ->
                "WARNING: The screen did not change after '${action.name}'. Double-check exact element coordinates in the UI Tree, or try scrolling / going back."
            !screenChanged && action.name in setOf("click", "long_press", "open_app", "drag_and_drop") ->
                "Note: Screen appears unchanged after '${action.name}'. Check if the action landed or if a different target is needed."
            else -> null
        }

        return StepVerification(
            screenChanged = screenChanged,
            unchangedStreak = unchangedStreak,
            repeatedActionCount = repeatedActionCount,
            hint = hint
        )
    }

    private fun isSimilarAction(a: ActionFingerprint, b: ActionFingerprint): Boolean {
        if (a.name != b.name) return false
        if (a.text != b.text) return false
        if (a.x != null && b.x != null && a.y != null && b.y != null) {
            return abs(a.x - b.x) <= 25 && abs(a.y - b.y) <= 25
        }
        return true
    }
}
