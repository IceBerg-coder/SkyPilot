package com.skypilot.agent.gemini

import android.util.Log
import com.skypilot.agent.data.AgentMode
import com.skypilot.agent.util.LogSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

class GeminiApiException(message: String, val httpCode: Int? = null) : IOException(message)

class GeminiApiClient(
    private val onDebug: ((String) -> Unit)? = null
) {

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
        postInteraction(apiKey, modelId, "start(${mode.label})", payload.toString())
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
        postInteraction(apiKey, modelId, "continue(${results.size})", payload.toString())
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

        val startMs = System.currentTimeMillis()
        runCatching {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val elapsed = System.currentTimeMillis() - startMs
                log("API GET /v1beta/models -> HTTP ${response.code} (${elapsed}ms)")
                if (response.isSuccessful) {
                    KeyCheckResult.Valid("API key verified — HTTP ${response.code} in ${elapsed}ms.")
                } else {
                    val err = GeminiProtocol.extractErrorMessage(body, response.code)
                    log("API key check failed: $err")
                    KeyCheckResult.Invalid(err)
                }
            }
        }.getOrElse { ex ->
            val msg = "Network error: ${ex.javaClass.simpleName}: ${ex.message ?: "could not reach Gemini API"}"
            log("API key check exception: $msg")
            KeyCheckResult.Invalid(msg)
        }
    }

    private fun postInteraction(
        apiKey: String,
        modelId: String,
        label: String,
        jsonBody: String
    ): GeminiInteractionResponse {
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

        val startMs = System.currentTimeMillis()
        log("API POST $label model=$modelId payload=${jsonBody.length} chars")
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val elapsed = System.currentTimeMillis() - startMs
            if (!response.isSuccessful) {
                val err = GeminiProtocol.extractErrorMessage(body, response.code)
                log("API ERROR $label HTTP ${response.code} (${elapsed}ms): ${body.take(400)}")
                throw GeminiApiException(message = err, httpCode = response.code)
            }
            val parsed = runCatching { GeminiProtocol.parseInteractionResponse(body) }.getOrElse { ex ->
                log("API PARSE ERROR (${elapsed}ms): ${ex.message} | raw=${body.take(400)}")
                throw GeminiApiException("Failed to parse Gemini response: ${ex.message}")
            }
            log(
                "API OK $label HTTP ${response.code} (${elapsed}ms) id=${parsed.id.take(16)} " +
                    "status=${parsed.status} calls=${parsed.functionCalls.size} tokens=${parsed.totalTokens} " +
                    "text=\"${parsed.outputText.take(100)}\""
            )
            return parsed
        }
    }

    private fun log(message: String) {
        val safe = LogSanitizer.sanitize(message)
        Log.d("SkyPilot", safe)
        onDebug?.invoke(safe)
    }

    private companion object {
        const val INTERACTIONS_URL = "https://generativelanguage.googleapis.com/v1/interactions"
        const val MODELS_CHECK_URL = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
