package com.skypilot.agent.gemini

import org.json.JSONObject

data class SafetyDecision(
    val decision: String,
    val explanation: String
)

data class GeminiFunctionCall(
    val id: String,
    val name: String,
    val arguments: Map<String, Any?>,
    val safetyDecision: SafetyDecision? = null
) {
    fun stringArg(key: String): String? = arguments[key]?.toString()?.takeIf { it.isNotBlank() }
    fun doubleArg(key: String): Double? = when (val v = arguments[key]) {
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull()
        else -> null
    }
    fun intArg(key: String): Int? = doubleArg(key)?.toInt()
    fun boolArg(key: String): Boolean = when (val v = arguments[key]) {
        is Boolean -> v
        is String -> v.equals("true", ignoreCase = true)
        else -> false
    }
    val intent: String get() = stringArg("intent") ?: ""
}

data class GeminiInteractionResponse(
    val id: String,
    val status: String,
    val functionCalls: List<GeminiFunctionCall>,
    val outputText: String,
    val thoughtSummaries: List<String>,
    val totalTokens: Int
)

data class FunctionResultPayload(
    val callId: String,
    val name: String,
    val resultJson: JSONObject,
    val screenshotBase64Jpeg: String? = null
)

sealed class KeyCheckResult {
    data class Valid(val message: String) : KeyCheckResult()
    data class Invalid(val error: String) : KeyCheckResult()
}
