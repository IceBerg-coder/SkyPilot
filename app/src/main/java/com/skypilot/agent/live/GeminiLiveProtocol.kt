package com.skypilot.agent.live

import org.json.JSONArray
import org.json.JSONObject

sealed class LiveServerEvent {
    data object SetupComplete : LiveServerEvent()
    data class AudioChunk(val pcm24kBytes: ByteArray) : LiveServerEvent()
    data class InputTranscript(val text: String) : LiveServerEvent()
    data class OutputTranscript(val text: String) : LiveServerEvent()
    data class ModelText(val text: String) : LiveServerEvent()
    data object Interrupted : LiveServerEvent()
    data class TurnComplete(val interactionStatus: String?) : LiveServerEvent()
    data class ToolCall(val calls: List<LiveFunctionCall>) : LiveServerEvent()
    data class ToolCallCancellation(val ids: List<String>) : LiveServerEvent()
    data class GoAway(val timeLeft: String) : LiveServerEvent()
    data class Error(val message: String) : LiveServerEvent()
}

data class LiveFunctionCall(
    val id: String,
    val name: String,
    val args: Map<String, Any?>
) {
    fun stringArg(key: String): String? = args[key]?.toString()?.takeIf { it.isNotBlank() }
    fun intArg(key: String): Int? = when (val v = args[key]) {
        is Number -> v.toInt()
        is String -> v.toDoubleOrNull()?.toInt()
        else -> null
    }
}

/**
 * Pure JSON encoder/decoder for the Gemini Live API (`BidiGenerateContent` v1beta WebSocket).
 */
object GeminiLiveProtocol {

    const val LIVE_MODEL = "gemini-4-live"
    const val INPUT_SAMPLE_RATE = 16000
    const val OUTPUT_SAMPLE_RATE = 24000
    const val INPUT_AUDIO_MIME = "audio/pcm;rate=16000"

    fun buildWebSocketUrl(apiKey: String): String =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=${apiKey.trim()}"

    fun buildSetupMessage(
        modelId: String = LIVE_MODEL,
        voiceName: String = "Kore",
        proactiveVideo: Boolean = false,
        customInstructions: String = ""
    ): JSONObject {
        val baseInstruction = """
            You are SkyPilot Live, a fast, natural voice assistant running directly on the user's Android phone (inspired by Skydive).
            You can hear the user speak in real time and see periodic screenshots of their Android screen.
            
            Guidelines:
            - Keep spoken replies concise, warm, and conversational (1-2 sentences unless asked for detail).
            - When the user asks you to perform a multi-step action or tap through an app (e.g., "open Settings and turn on dark mode", "calculate 18% tip on 84"), call `run_screen_task` with `mode="act"` and briefly tell the user you're starting.
            - When the user asks how to do something visually without tapping for them, either call `point_and_note` directly for a quick pointer or `run_screen_task` with `mode="guide"`.
            - Use `open_app`, `go_back`, `clear_notes`, or `stop_screen_task` directly for instant navigation or stopping.
            - Never ask for or repeat sensitive secrets like passwords or 2FA codes.
        """.trimIndent()
        val fullInstruction = if (customInstructions.trim().isNotEmpty()) {
            "$baseInstruction\n\nUser custom instructions:\n${customInstructions.trim()}"
        } else {
            baseInstruction
        }

        val generationConfig = JSONObject().apply {
            put("responseModalities", JSONArray(listOf("AUDIO")))
            put(
                "speechConfig",
                JSONObject().apply {
                    put(
                        "voiceConfig",
                        JSONObject().apply {
                            put(
                                "prebuiltVoiceConfig",
                                JSONObject().apply {
                                    put("voiceName", voiceName.ifBlank { "Kore" })
                                }
                            )
                        }
                    )
                }
            )
        }

        val setup = JSONObject().apply {
            put("model", if (modelId.startsWith("models/")) modelId else "models/$modelId")
            put("generationConfig", generationConfig)
            put(
                "systemInstruction",
                JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().put("text", fullInstruction)))
                }
            )
            put("inputAudioTranscription", JSONObject())
            put("outputAudioTranscription", JSONObject())
            put(
                "contextWindowCompression",
                JSONObject().apply {
                    put("slidingWindow", JSONObject())
                }
            )
            if (proactiveVideo) {
                put(
                    "proactivity",
                    JSONObject().apply {
                        put("proactiveVideo", true)
                    }
                )
            }
            put("tools", buildToolDeclarations())
        }

        return JSONObject().put("setup", setup)
    }

    fun buildToolDeclarations(): JSONArray {
        val declarations = JSONArray()

        declarations.put(
            JSONObject().apply {
                put("name", "run_screen_task")
                put(
                    "description",
                    "Starts SkyPilot's visual Android computer-use agent to execute a task on screen ('act') or guide the user step-by-step ('guide')."
                )
                put("behavior", "NON_BLOCKING")
                put(
                    "parameters",
                    JSONObject().apply {
                        put("type", "OBJECT")
                        put(
                            "properties",
                            JSONObject().apply {
                                put(
                                    "goal",
                                    JSONObject().apply {
                                        put("type", "STRING")
                                        put("description", "Clear description of the task to perform on the Android screen.")
                                    }
                                )
                                put(
                                    "mode",
                                    JSONObject().apply {
                                        put("type", "STRING")
                                        put("enum", JSONArray(listOf("act", "guide")))
                                        put("description", "'act' taps/types/navigates; 'guide' draws pointers/notes only.")
                                    }
                                )
                            }
                        )
                        put("required", JSONArray(listOf("goal")))
                    }
                )
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "point_and_note")
                put(
                    "description",
                    "Places a glowing visual pointer and short note on the Android screen at normalized 0-999 coordinates."
                )
                put("behavior", "NON_BLOCKING")
                put(
                    "parameters",
                    JSONObject().apply {
                        put("type", "OBJECT")
                        put(
                            "properties",
                            JSONObject().apply {
                                put("x", JSONObject().put("type", "INTEGER").put("description", "Normalized X (0-999)."))
                                put("y", JSONObject().put("type", "INTEGER").put("description", "Normalized Y (0-999)."))
                                put("message", JSONObject().put("type", "STRING").put("description", "Short label beside the pointer."))
                            }
                        )
                        put("required", JSONArray(listOf("x", "y", "message")))
                    }
                )
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "open_app")
                put("description", "Opens an installed Android app immediately by name or package.")
                put("behavior", "NON_BLOCKING")
                put(
                    "parameters",
                    JSONObject().apply {
                        put("type", "OBJECT")
                        put(
                            "properties",
                            JSONObject().apply {
                                put("app_name", JSONObject().put("type", "STRING").put("description", "App name such as Settings, Camera, or Chrome."))
                            }
                        )
                        put("required", JSONArray(listOf("app_name")))
                    }
                )
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "go_back")
                put("description", "Presses the Android system Back button.")
                put("behavior", "NON_BLOCKING")
                put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "clear_notes")
                put("description", "Clears all on-screen visual guidance pointers and notes.")
                put("behavior", "NON_BLOCKING")
                put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            }
        )

        declarations.put(
            JSONObject().apply {
                put("name", "stop_screen_task")
                put("description", "Immediately cancels any currently running screen automation task.")
                put("behavior", "NON_BLOCKING")
                put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject()))
            }
        )

        return JSONArray().put(JSONObject().put("functionDeclarations", declarations))
    }

    fun buildAudioChunkMessage(base64Pcm16k: String): JSONObject = JSONObject().put(
        "realtimeInput",
        JSONObject().put(
            "audio",
            JSONObject().apply {
                put("data", base64Pcm16k)
                put("mimeType", INPUT_AUDIO_MIME)
            }
        )
    )

    fun buildAudioStreamEndMessage(): JSONObject = JSONObject().put(
        "realtimeInput",
        JSONObject().put("audioStreamEnd", true)
    )

    fun buildVideoFrameMessage(base64Jpeg: String): JSONObject = JSONObject().put(
        "realtimeInput",
        JSONObject().put(
            "video",
            JSONObject().apply {
                put("data", base64Jpeg)
                put("mimeType", "image/jpeg")
            }
        )
    )

    fun buildTextMessage(text: String): JSONObject = JSONObject().put(
        "realtimeInput",
        JSONObject().put("text", text)
    )

    fun buildToolResponseMessage(
        callId: String,
        name: String,
        response: JSONObject
    ): JSONObject {
        val entry = JSONObject().apply {
            put("id", callId)
            put("name", name)
            put("response", response)
        }
        return JSONObject().put(
            "toolResponse",
            JSONObject().put("functionResponses", JSONArray().put(entry))
        )
    }

    fun parseServerMessage(
        rawJson: String,
        base64Decoder: (String) -> ByteArray
    ): List<LiveServerEvent> {
        val root = runCatching { JSONObject(rawJson) }.getOrElse {
            return listOf(LiveServerEvent.Error("Malformed Live API JSON: ${it.message}"))
        }
        val events = mutableListOf<LiveServerEvent>()

        if (root.has("setupComplete")) {
            events.add(LiveServerEvent.SetupComplete)
        }

        root.optJSONObject("error")?.let { err ->
            val msg = err.optString("message", "Live API error")
            events.add(LiveServerEvent.Error(msg))
        }

        root.optJSONObject("goAway")?.let { goAway ->
            events.add(LiveServerEvent.GoAway(goAway.optString("timeLeft", "soon")))
        }

        root.optJSONObject("toolCallCancellation")?.let { cancel ->
            val arr = cancel.optJSONArray("ids")
            val ids = mutableListOf<String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let(ids::add)
                }
            }
            if (ids.isNotEmpty()) events.add(LiveServerEvent.ToolCallCancellation(ids))
        }

        root.optJSONObject("toolCall")?.let { toolCall ->
            val arr = toolCall.optJSONArray("functionCalls") ?: JSONArray()
            val calls = mutableListOf<LiveFunctionCall>()
            for (i in 0 until arr.length()) {
                val fc = arr.optJSONObject(i) ?: continue
                val id = fc.optString("id", "live_call_$i")
                val name = fc.optString("name", "")
                val argsObj = fc.optJSONObject("args") ?: JSONObject()
                calls.add(LiveFunctionCall(id, name, jsonObjectToMap(argsObj)))
            }
            if (calls.isNotEmpty()) events.add(LiveServerEvent.ToolCall(calls))
        }

        root.optJSONObject("serverContent")?.let { sc ->
            if (sc.optBoolean("interrupted", false)) {
                events.add(LiveServerEvent.Interrupted)
            }

            sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let {
                events.add(LiveServerEvent.InputTranscript(it))
            }

            sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let {
                events.add(LiveServerEvent.OutputTranscript(it))
            }

            sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inlineData = part.optJSONObject("inlineData")
                    if (inlineData != null) {
                        val mime = inlineData.optString("mimeType", "")
                        val data = inlineData.optString("data", "")
                        if (mime.startsWith("audio/pcm") && data.isNotEmpty()) {
                            runCatching { base64Decoder(data) }.getOrNull()?.let { bytes ->
                                events.add(LiveServerEvent.AudioChunk(bytes))
                            }
                        }
                    }
                    part.optString("text").takeIf { it.isNotBlank() }?.let {
                        events.add(LiveServerEvent.ModelText(it))
                    }
                }
            }

            if (sc.optBoolean("turnComplete", false)) {
                val status = sc.optString("interactionStatus").takeIf { it.isNotBlank() }
                events.add(LiveServerEvent.TurnComplete(status))
            }
        }

        return events
    }

    private fun jsonObjectToMap(obj: JSONObject): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val v = obj.opt(key)
            map[key] = when (v) {
                JSONObject.NULL -> null
                is JSONObject -> jsonObjectToMap(v)
                is JSONArray -> List(v.length()) { idx -> v.opt(idx) }
                else -> v
            }
        }
        return map
    }
}
