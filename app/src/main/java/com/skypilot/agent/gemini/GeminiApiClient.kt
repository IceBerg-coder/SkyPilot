package com.skypilot.agent.gemini

import android.util.Log
import com.skypilot.agent.data.AgentMode
import com.skypilot.agent.util.LogSanitizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
        store: Boolean,
        uiTreeText: String? = null
    ): GeminiInteractionResponse = withContext(Dispatchers.IO) {
        val payload = GeminiProtocol.buildInitialRequestBody(
            modelId = modelId,
            goal = goal,
            screenshotBase64Jpeg = screenshotBase64Jpeg,
            mode = mode,
            customInstructions = customInstructions,
            enablePromptInjectionDetection = enablePromptInjectionDetection,
            store = store,
            uiTreeText = uiTreeText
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
            val (code, body) = executeCancellable(request)
            val elapsed = System.currentTimeMillis() - startMs
            log("API GET /v1beta/models -> HTTP $code (${elapsed}ms)")
            if (code in 200..299) {
                KeyCheckResult.Valid("API key verified — HTTP $code in ${elapsed}ms.")
            } else {
                val err = GeminiProtocol.extractErrorMessage(body, code)
                log("API key check failed: $err")
                KeyCheckResult.Invalid(err)
            }
        }.getOrElse { ex ->
            val msg = "Network error: ${ex.javaClass.simpleName}: ${ex.message ?: "could not reach Gemini API"}"
            log("API key check exception: $msg")
            KeyCheckResult.Invalid(msg)
        }
    }

    private suspend fun postInteraction(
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

        val maxAttempts = 2
        for (attempt in 1..maxAttempts) {
            val startMs = System.currentTimeMillis()
            log("API POST $label model=$modelId attempt=$attempt payload=${jsonBody.length} chars")
            val (code, body) = executeCancellable(request)
            val elapsed = System.currentTimeMillis() - startMs

            if (code !in 200..299) {
                val err = GeminiProtocol.extractErrorMessage(body, code)
                log("API ERROR $label HTTP $code (${elapsed}ms): ${body.take(400)}")
                if ((code == 503 || code == 429) && attempt < maxAttempts) {
                    log("API retrying $label in 1500ms after transient HTTP $code")
                    delay(1500L)
                    continue
                }
                val hint = if (code == 503) " (Try switching model in Settings to gemini-3.5-flash-lite or gemini-4-neon.)" else ""
                throw GeminiApiException(message = "$err$hint", httpCode = code)
            }

            val parsed = runCatching { GeminiProtocol.parseInteractionResponse(body) }.getOrElse { ex ->
                log("API PARSE ERROR (${elapsed}ms): ${ex.message} | raw=${body.take(400)}")
                throw GeminiApiException("Failed to parse Gemini response: ${ex.message}")
            }
            log(
                "API OK $label HTTP $code (${elapsed}ms) id=${parsed.id.take(16)} " +
                    "status=${parsed.status} calls=${parsed.functionCalls.size} tokens=${parsed.totalTokens} " +
                    "text=\"${parsed.outputText.take(100)}\""
            )
            return parsed
        }
        throw GeminiApiException("Request failed after retries.")
    }

    private suspend fun executeCancellable(request: Request): Pair<Int, String> =
        suspendCancellableCoroutine { cont ->
            val call = client.newCall(request)
            cont.invokeOnCancellation {
                log("API call cancelled")
                call.cancel()
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        val body = res.body?.string().orEmpty()
                        if (cont.isActive) cont.resume(res.code to body)
                    }
                }
            })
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
