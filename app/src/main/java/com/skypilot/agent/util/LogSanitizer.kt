package com.skypilot.agent.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Redacts potential secrets (API keys / tokens) before displaying or sharing debug logs.
 */
object LogSanitizer {
    private val KEY_PARAM_REGEX = Regex("([?&](?:key|access_token)=)[^&\\s]+", RegexOption.IGNORE_CASE)
    private val AIZA_KEY_REGEX = Regex("AIza[0-9A-Za-z_\\-]{20,}")

    fun sanitize(raw: String): String {
        return raw
            .replace(KEY_PARAM_REGEX, "$1[REDACTED]")
            .replace(AIZA_KEY_REGEX, "AIza[REDACTED]")
    }

    fun formatTimestamp(ms: Long): String {
        val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        return fmt.format(Date(ms))
    }
}
