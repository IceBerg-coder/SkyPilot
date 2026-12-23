package com.skypilot.agent

import com.skypilot.agent.util.ActionFingerprint
import com.skypilot.agent.util.ScreenVerifier
import com.skypilot.agent.util.UiNodeSnapshot
import com.skypilot.agent.util.UiTreeFormatter
import com.skypilot.agent.util.UiTreeSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiTreeAndVerifierTest {

    @Test
    fun formatterProducesCompactNormalizedCoordinates() {
        val snap = UiTreeSnapshot(
            packageName = "com.miui.calculator",
            screenWidth = 1080,
            screenHeight = 2400,
            nodes = listOf(
                UiNodeSnapshot(
                    index = 0,
                    role = "Button",
                    text = "7",
                    contentDesc = "7",
                    viewId = "com.miui.calculator:id/digit_7",
                    left = 40,
                    top = 600,
                    right = 240,
                    bottom = 720,
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    checked = null,
                    focused = false
                )
            )
        )

        val formatted = UiTreeFormatter.formatCompact(snap)
        assertTrue(formatted.contains("com.miui.calculator"))
        assertTrue(formatted.contains("#0 Button @(140,660) [40,600,240,720]"))
        assertTrue(formatted.contains("text=\"7\""))
        assertTrue(formatted.contains("id=digit_7"))
        assertTrue(formatted.contains("{click}"))
        assertEquals(500, UiTreeFormatter.normalizeCoord(540, 1080))
    }

    @Test
    fun screenVerifierDetectsStuckLoopsAndResetsOnChange() {
        val verifier = ScreenVerifier()
        val tapA = ActionFingerprint("click", x = 200, y = 400)
        val tapNearA = ActionFingerprint("click", x = 212, y = 395)

        val r1 = verifier.evaluate(tapA, "sig1", "sig1", 111, 111)
        assertFalse(r1.screenChanged)
        assertEquals(1, r1.unchangedStreak)
        assertNotNull(r1.hint)

        val r2 = verifier.evaluate(tapNearA, "sig1", "sig1", 111, 111)
        assertFalse(r2.screenChanged)
        assertEquals(2, r2.unchangedStreak)
        assertEquals(2, r2.repeatedActionCount)
        assertTrue(r2.hint!!.contains("WARNING"))

        val r3 = verifier.evaluate(tapNearA, "sig1", "sig1", 111, 111)
        assertTrue(r3.hint!!.contains("STUCK"))

        val r4 = verifier.evaluate(tapA, "sig1", "sig2", 111, 222)
        assertTrue(r4.screenChanged)
        assertEquals(0, r4.unchangedStreak)
        assertNull(r4.hint)
    }
}
