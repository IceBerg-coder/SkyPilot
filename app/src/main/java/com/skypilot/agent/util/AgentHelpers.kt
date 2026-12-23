package com.skypilot.agent.util

import kotlin.math.roundToInt

/**
 * Scales normalized 0-999 coordinates from Gemini Computer Use into actual
 * display pixel coordinates, clamped safely inside screen bounds.
 */
object CoordinateScaler {
    fun toPixelX(normX: Double, screenWidth: Int): Float {
        if (screenWidth <= 1) return 0f
        val clamped = normX.coerceIn(0.0, 999.0)
        return ((clamped / 1000.0) * screenWidth).roundToInt().coerceIn(0, screenWidth - 1).toFloat()
    }

    fun toPixelY(normY: Double, screenHeight: Int): Float {
        if (screenHeight <= 1) return 0f
        val clamped = normY.coerceIn(0.0, 999.0)
        return ((clamped / 1000.0) * screenHeight).roundToInt().coerceIn(0, screenHeight - 1).toFloat()
    }

    fun computeScaledSize(srcWidth: Int, srcHeight: Int, maxDimension: Int): Pair<Int, Int> {
        if (srcWidth <= 0 || srcHeight <= 0) return 1 to 1
        val maxSide = maxOf(srcWidth, srcHeight)
        if (maxSide <= maxDimension) return srcWidth to srcHeight
        val ratio = maxDimension.toDouble() / maxSide.toDouble()
        val w = (srcWidth * ratio).roundToInt().coerceAtLeast(1)
        val h = (srcHeight * ratio).roundToInt().coerceAtLeast(1)
        return w to h
    }
}

data class LaunchableApp(
    val label: String,
    val packageName: String
)

object AppMatcher {
    fun findBestMatch(query: String, apps: List<LaunchableApp>): LaunchableApp? {
        val needle = query.trim().lowercase()
        if (needle.isEmpty() || apps.isEmpty()) return null

        // 1. Exact package match
        apps.firstOrNull { it.packageName.equals(needle, ignoreCase = true) }?.let { return it }

        // 2. Exact label match
        apps.firstOrNull { it.label.equals(needle, ignoreCase = true) }?.let { return it }

        // 3. Normalized alphanumeric exact match (handles "Wi-Fi", "Google Maps" vs "Maps")
        val normalizedNeedle = normalize(needle)
        apps.firstOrNull { normalize(it.label) == normalizedNeedle }?.let { return it }

        // 4. Label starts with query
        apps.filter { it.label.lowercase().startsWith(needle) }
            .minByOrNull { it.label.length }
            ?.let { return it }

        // 5. Substring match on label or package name
        apps.filter {
            it.label.lowercase().contains(needle) ||
                normalize(it.label).contains(normalizedNeedle) ||
                it.packageName.lowercase().contains(needle)
        }.minByOrNull { it.label.length }?.let { return it }

        // 6. Query contains label (e.g. "Google Chrome browser" -> "Chrome")
        apps.filter { it.label.length >= 3 && needle.contains(it.label.lowercase()) }
            .maxByOrNull { it.label.length }
            ?.let { return it }

        return null
    }

    private fun normalize(input: String): String =
        input.lowercase().filter { it.isLetterOrDigit() }
}

object SafetyGuard {
    private val SENSITIVE_INTENT_KEYWORDS = listOf(
        "delete", "permanently", "erase", "factory reset", "transfer money",
        "send payment", "purchase", "buy now", "checkout", "pay ",
        "uninstall", "send email", "send message", "post publicly", "wire"
    )

    fun isPackageBlocked(packageName: String?, blockedPackages: Set<String>): Boolean {
        if (packageName.isNullOrBlank() || blockedPackages.isEmpty()) return false
        return blockedPackages.any { blocked ->
            val clean = blocked.trim().lowercase()
            clean.isNotEmpty() && packageName.lowercase().contains(clean)
        }
    }

    fun shouldConfirmIntent(intent: String, actionName: String, confirmSensitive: Boolean): Boolean {
        if (!confirmSensitive) return false
        if (actionName in setOf("wait", "take_screenshot", "list_apps", "point_and_note")) return false
        val lower = intent.lowercase()
        return SENSITIVE_INTENT_KEYWORDS.any { lower.contains(it) }
    }
}
