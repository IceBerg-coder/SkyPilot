package com.skypilot.agent

import com.skypilot.agent.util.AppMatcher
import com.skypilot.agent.util.CoordinateScaler
import com.skypilot.agent.util.LaunchableApp
import com.skypilot.agent.util.SafetyGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentHelpersTest {

    @Test
    fun coordinateScalerClampsAndScalesCorrectly() {
        assertEquals(540f, CoordinateScaler.toPixelX(500.0, 1080))
        assertEquals(0f, CoordinateScaler.toPixelX(-40.0, 1080))
        assertEquals(1079f, CoordinateScaler.toPixelX(1200.0, 1080))
        assertEquals(1200f, CoordinateScaler.toPixelY(500.0, 2400))
    }

    @Test
    fun scaledSizePreservesAspectRatio() {
        val (w, h) = CoordinateScaler.computeScaledSize(1080, 2400, 1200)
        assertEquals(540, w)
        assertEquals(1200, h)

        val (sameW, sameH) = CoordinateScaler.computeScaledSize(720, 1000, 1280)
        assertEquals(720, sameW)
        assertEquals(1000, sameH)
    }

    @Test
    fun appMatcherFindsBestMatch() {
        val apps = listOf(
            LaunchableApp("Settings", "com.android.settings"),
            LaunchableApp("Google Maps", "com.google.android.apps.maps"),
            LaunchableApp("Calculator", "com.google.android.calculator"),
            LaunchableApp("Chrome", "com.android.chrome")
        )

        assertEquals("com.android.settings", AppMatcher.findBestMatch("Settings", apps)?.packageName)
        assertEquals("com.google.android.apps.maps", AppMatcher.findBestMatch("Maps", apps)?.packageName)
        assertEquals("com.android.chrome", AppMatcher.findBestMatch("com.android.chrome", apps)?.packageName)
        assertEquals("com.google.android.calculator", AppMatcher.findBestMatch("calc", apps)?.packageName)
        assertNull(AppMatcher.findBestMatch("nonexistent_app_xyz", apps))
    }

    @Test
    fun safetyGuardBlocksConfiguredPackagesAndFlagsSensitiveIntents() {
        val blocked = setOf("bank", "authenticator")
        assertTrue(SafetyGuard.isPackageBlocked("com.example.mobilebank", blocked))
        assertFalse(SafetyGuard.isPackageBlocked("com.android.settings", blocked))

        assertTrue(SafetyGuard.shouldConfirmIntent("Delete all photos", "click", true))
        assertTrue(SafetyGuard.shouldConfirmIntent("Send message to Mom", "click", true))
        assertFalse(SafetyGuard.shouldConfirmIntent("Delete all photos", "click", false))
        assertFalse(SafetyGuard.shouldConfirmIntent("Open settings", "click", true))
        assertFalse(SafetyGuard.shouldConfirmIntent("Delete later", "point_and_note", true))
    }
}
