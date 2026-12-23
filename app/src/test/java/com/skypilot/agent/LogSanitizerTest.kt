package com.skypilot.agent

import com.skypilot.agent.util.LogSanitizer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogSanitizerTest {

    @Test
    fun redactsQueryApiKeyAndAccessToken() {
        val raw = "wss://generativelanguage.googleapis.com/ws/foo?key=SECRET_12345&other=1"
        val clean = LogSanitizer.sanitize(raw)
        assertFalse(clean.contains("SECRET_12345"))
        assertTrue(clean.contains("key=[REDACTED]"))
        assertTrue(clean.contains("other=1"))

        val tok = "https://example.com?access_token=MY_TOKEN_XYZ"
        assertFalse(LogSanitizer.sanitize(tok).contains("MY_TOKEN_XYZ"))
    }

    @Test
    fun redactsStandaloneGeminiKey() {
        val raw = "Header AIzaSyA1B2C3D4E5F6G7H8I9J0K1L2M3N4 failed"
        val clean = LogSanitizer.sanitize(raw)
        assertFalse(clean.contains("AIzaSyA1B2C3D4"))
        assertTrue(clean.contains("AIza[REDACTED]"))
    }
}
