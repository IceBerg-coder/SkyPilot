package com.skypilot.agent.gemini

import com.skypilot.agent.data.AgentMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class GeminiApiException(message: String, val httpCode: Int? = null) : IOException(message)

class GeminiApiClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()

    suspend fun startInteraction(
        apiKey: String,
        modelId: String,
        goal: String,
        screenshotBase64Jpeg: String,
        mode: AgentMode,
        customInstructions: String,
        enablePromptInjectionDetection: Boolean,
        store: Boolean
    ): GeminiInteractionResponse = withContext(Dispatchers.IO) {
        val payload = GeminiProtocol.buildInitialRequestBody(
            modelId = modelId,
            goal = goal,
            screenshotBase64Jpeg = screenshotBase64Jpeg,
            mode = mode,
            customInstructions = customInstructions,
            enablePromptInjectionDetection = enablePromptInjectionDetection,
            store = store
        )
        postInteraction(apiKey, payload.toString())
    }

    suspend fun continueInteraction(
        apiKey: String,
        modelId: String,
        previousInteractionId: String,
        results: List<FunctionResultPayload>,
        mode: AgentMode,
        customInstructions: String,
        enablePromptInjectionDetection: Boolean,
        store: Boolean
    ): GeminiInteractionResponse = withContext(Dispatchers.IO) {
        val payload = GeminiProtocol.buildFollowUpRequestBody(
            modelId = modelId,
            previousInteractionId = previousInteractionId,
            results = results,
            mode = mode,
            customInstructions = customInstructions,
            enablePromptInjectionDetection = enablePromptInjectionDetection,
            store = store
        )
        postInteraction(apiKey, payload.toString())
    }

    suspend fun verifyApiKey(apiKey: String): KeyCheckResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext KeyCheckResult.Invalid("Please enter a Gemini API key first.")
        }
        val request = Request.Builder()
            .url(MODELS_CHECK_URL)
            .get()
            .header("x-goog-api-key", cleanKey)
            .build()

        runCatching {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    KeyCheckResult.Valid("API key verified — connected directly to Gemini API.")
                } else {
                    KeyCheckResult.Invalid(GeminiProtocol.extractErrorMessage(body, response.code))
                }
            }
        }.getOrElse { ex ->
            KeyCheckResult.Invalid("Network error: ${ex.message ?: "could not reach Gemini API"}")
        }
    }

    private fun postInteraction(apiKey: String, jsonBody: String): GeminiInteractionResponse {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            throw GeminiApiException("No Gemini API key configured. Add your key in Settings.")
        }
        val request = Request.Builder()
            .url(INTERACTIONS_URL)
            .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
            .header("x-goog-api-key", cleanKey)
            .header("Content-Type", "application/json")
            .build()

        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw GeminiApiException(
                    message = GeminiProtocol.extractErrorMessage(body, response.code),
                    httpCode = response.code
                )
            }
            return GeminiProtocol.parseInteractionResponse(body)
        }
    }

    private companion object {
        const val INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1/interactions"
        const val MODELS_CHECK_URL = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
