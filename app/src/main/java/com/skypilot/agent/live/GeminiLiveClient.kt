package com.skypilot.agent.live

import android.util.Base64
import android.util.Log
import com.skypilot.agent.util.LogSanitizer
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Stateful OkHttp WebSocket client for the Gemini Live API (`gemini-4-live` on v1beta).
 */
class GeminiLiveClient(
    private val listener: Listener
) {
    interface Listener {
        fun onEvent(event: LiveServerEvent)
        fun onClosed(code: Int, reason: String)
        fun onFailure(error: String)
        fun onDebug(message: String) {}
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Streaming WebSocket
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null
    private val closedByClient = AtomicBoolean(false)

    fun connect(
        apiKey: String,
        modelId: String = GeminiLiveProtocol.LIVE_MODEL,
        voiceName: String = "Kore",
        proactiveVideo: Boolean = false,
        customInstructions: String = ""
    ) {
        disconnect()
        closedByClient.set(false)

        val url = GeminiLiveProtocol.buildWebSocketUrl(apiKey)
        debug("LIVE connecting url=${LogSanitizer.sanitize(url)} model=$modelId voice=$voiceName proactiveVideo=$proactiveVideo")

        val request = Request.Builder()
            .url(url)
            .build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                debug("LIVE onOpen HTTP ${response.code}; sending setup")
                val setup = GeminiLiveProtocol.buildSetupMessage(
                    modelId = modelId,
                    voiceName = voiceName,
                    proactiveVideo = proactiveVideo,
                    customInstructions = customInstructions
                )
                val sent = webSocket.send(setup.toString())
                debug("LIVE setup sent=$sent bytes=${setup.toString().length}")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                dispatchRaw(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                dispatchRaw(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                debug("LIVE onClosing code=$code reason=$reason")
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                debug("LIVE onClosed code=$code reason=$reason")
                listener.onClosed(code, reason.ifBlank { "Connection closed" })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!closedByClient.get()) {
                    val codeInfo = response?.code?.let { " (HTTP $it)" }.orEmpty()
                    val msg = "${t.javaClass.simpleName}: ${t.message ?: "WebSocket failure"}$codeInfo"
                    debug("LIVE onFailure $msg")
                    listener.onFailure(msg)
                }
            }
        })
    }

    private fun dispatchRaw(rawJson: String) {
        val events = GeminiLiveProtocol.parseServerMessage(rawJson) { b64 ->
            Base64.decode(b64, Base64.DEFAULT)
        }
        if (events.isEmpty()) {
            debug("LIVE unhandled frame: ${rawJson.take(240)}")
        }
        events.forEach { listener.onEvent(it) }
    }

    private fun debug(message: String) {
        val safe = LogSanitizer.sanitize(message)
        Log.d("SkyPilot", safe)
        listener.onDebug(safe)
    }

    fun sendAudioChunk(base64Pcm16k: String): Boolean =
        webSocket?.send(GeminiLiveProtocol.buildAudioChunkMessage(base64Pcm16k).toString()) == true

    fun sendAudioStreamEnd(): Boolean =
        webSocket?.send(GeminiLiveProtocol.buildAudioStreamEndMessage().toString()) == true

    fun sendVideoFrame(base64Jpeg: String): Boolean =
        webSocket?.send(GeminiLiveProtocol.buildVideoFrameMessage(base64Jpeg).toString()) == true

    fun sendText(text: String): Boolean =
        webSocket?.send(GeminiLiveProtocol.buildTextMessage(text).toString()) == true

    fun sendToolResponse(callId: String, name: String, response: JSONObject): Boolean {
        debug("LIVE toolResponse name=$name id=$callId body=${response.toString().take(200)}")
        return webSocket?.send(GeminiLiveProtocol.buildToolResponseMessage(callId, name, response).toString()) == true
    }

    fun disconnect() {
        closedByClient.set(true)
        runCatching { webSocket?.close(1000, "Client closed") }
        webSocket = null
    }
}
