package com.skypilot.agent.gemini

import com.skypilot.agent.data.AgentMode
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JSON serializer/deserializer for the Gemini Interactions REST API
 * (`POST https://generativelanguage.googleapis.com/v1/interactions`).
 */
object GeminiProtocol {

    fun buildSystemInstruction(mode: AgentMode, customInstructions: String): String {
        val base = when (mode) {
            AgentMode.ACT -> """
                You are SkyPilot, a fast, careful Android screen-control agent inspired by Skydive.
                You see screenshots of the user's Android screen and operate the device using the mobile computer_use tool.
                
                Rules:
                - Always use normalized 0-999 coordinates matching the screenshot.
                - When a compact UI Tree is provided, prefer its exact `@(x,y)` coordinates for buttons, inputs, switches, and tabs (use the screenshot for visual context, WebViews, or games).
                - If you receive a WARNING that the screen did not change, do NOT repeat the same tap — try scrolling, going back, picking another UI Tree node, or calling open_app.
                - If you need to scroll down, use drag_and_drop from lower center (500, 760) to upper center (500, 260).
                - If you need to open another app, prefer list_apps or open_app instead of hunting across launcher pages.
                - Always include a brief, clear `intent` describing the action for the user HUD.
                - Before irreversible or high-risk actions (sending messages/emails, deleting data, payments, purchases, uninstalls, account security changes), call `yield_to_user` to ask the user first.
                - If a screen asks for a password, 2FA code, biometric, or payment confirmation, call `yield_to_user`.
                - When the user's task is complete, stop calling tools and give a concise summary of what you did.
            """.trimIndent()

            AgentMode.GUIDE -> """
                You are SkyPilot in GUIDE MODE, an on-screen visual tutor for Android inspired by Skydive.
                Do NOT click, type, swipe, or operate apps on the user's behalf.
                Instead, inspect the screenshot (and UI Tree coordinates when provided) and call `point_and_note` to place helpful visual pointers and short step-by-step instructions directly on top of the exact UI element the user should tap or look at.
                After placing the guidance note(s), finish your turn with a concise friendly instruction telling the user what to do next.
            """.trimIndent()
        }
        val extra = customInstructions.trim()
        return if (extra.isEmpty()) base else "$base\n\nUser custom instructions:\n$extra"
    }

    fun buildTools(
        mode: AgentMode,
        enablePromptInjectionDetection: Boolean
    ): JSONArray {
        val tools = JSONArray()

        if (mode == AgentMode.ACT) {
            tools.put(
                JSONObject().apply {
                    put("type", "computer_use")
                    put("environment", "mobile")
                    put("enable_prompt_injection_detection", enablePromptInjectionDetection)
                }
            )
        } else {
            // In Guide Mode, restrict predefined mutating actions and use point_and_note
            tools.put(
                JSONObject().apply {
                    put("type", "computer_use")
                    put("environment", "mobile")
                    put("enable_prompt_injection_detection", enablePromptInjectionDetection)
                    put(
                        "excluded_predefined_functions",
                        JSONArray(
                            listOf(
                                "click",
                                "type",
                                "drag_and_drop",
                                "long_press",
                                "press_key",
                                "go_back",
                                "open_app"
                            )
                        )
                    )
                }
            )
            tools.put(
                JSONObject().apply {
                    put("type", "function")
                    put("name", "point_and_note")
                    put(
                        "description",
                        "Places a visual pointer ring and short text note overlay at normalized screen coordinates (0-999) to guide the user without performing the action."
                    )
                    put(
                        "parameters",
                        JSONObject().apply {
                            put("type", "object")
                            put(
                                "properties",
                                JSONObject().apply {
                                    put(
                                        "x",
                                        JSONObject().apply {
                                            put("type", "integer")
                                            put("description", "Normalized X coordinate (0-999) of the element to highlight.")
                                        }
                                    )
                                    put(
                                        "y",
                                        JSONObject().apply {
                                            put("type", "integer")
                                            put("description", "Normalized Y coordinate (0-999) of the element to highlight.")
                                        }
                                    )
                                    put(
                                        "message",
                                        JSONObject().apply {
                                            put("type", "string")
                                            put("description", "Short, actionable instruction shown beside the pointer (max ~120 chars).")
                                        }
                                    )
                                }
                            )
                            put("required", JSONArray(listOf("x", "y", "message")))
                        }
                    )
                }
            )
        }

        tools.put(
            JSONObject().apply {
                put("type", "function")
                put("name", "yield_to_user")
                put(
                    "description",
                    "Yields control back to the user when an action is sensitive, ambiguous, requires login/2FA/payment, or needs explicit approval."
                )
                put(
                    "parameters",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().apply {
                                put(
                                    "reason",
                                    JSONObject().apply {
                                        put("type", "string")
                                        put("description", "Clear explanation of what you need the user to approve or do.")
                                    }
                                )
                            }
                        )
                        put("required", JSONArray(listOf("reason")))
                    }
                )
            }
        )

        return tools
    }

    fun buildInitialRequestBody(
        modelId: String,
        goal: String,
        screenshotBase64Jpeg: String,
        mode: AgentMode,
        customInstructions: String,
        enablePromptInjectionDetection: Boolean,
        store: Boolean,
        uiTreeText: String? = null
    ): JSONObject {
        val combinedText = if (!uiTreeText.isNullOrBlank()) {
            "$goal\n\nCurrent Screen Context:\n$uiTreeText"
        } else {
            goal
        }
        val input = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("type", "text")
                    put("text", combinedText)
                }
            )
            put(
                JSONObject().apply {
                    put("type", "image")
                    put("mime_type", "image/png")
                    put("data", screenshotBase64Jpeg)
                }
            )
        }

        return JSONObject().apply {
            put("model", modelId)
            put("store", store)
            put("system_instruction", buildSystemInstruction(mode, customInstructions))
            put("input", input)
            put("tools", buildTools(mode, enablePromptInjectionDetection))
        }
    }

    fun buildFollowUpRequestBody(
        modelId: String,
        previousInteractionId: String,
        results: List<FunctionResultPayload>,
        mode: AgentMode,
        customInstructions: String,
        enablePromptInjectionDetection: Boolean,
        store: Boolean
    ): JSONObject {
        val input = JSONArray()
        for (res in results) {
            val contentArray = JSONArray().apply {
                put(
                    JSONObject().apply {
                        put("type", "text")
                        put("text", res.resultJson.toString())
                    }
                )
                if (!res.screenshotBase64Jpeg.isNullOrBlank()) {
                    put(
                        JSONObject().apply {
                            put("type", "image")
                            put("mime_type", "image/png")
                            put("data", res.screenshotBase64Jpeg)
                        }
                    )
                }
            }

            input.put(
                JSONObject().apply {
                    put("type", "function_result")
                    put("name", res.name)
                    put("call_id", res.callId)
                    put("result", contentArray)
                }
            )
        }

        return JSONObject().apply {
            put("model", modelId)
            put("previous_interaction_id", previousInteractionId)
            put("store", store)
            put("system_instruction", buildSystemInstruction(mode, customInstructions))
            put("input", input)
            put("tools", buildTools(mode, enablePromptInjectionDetection))
        }
    }

    fun parseInteractionResponse(rawJson: String): GeminiInteractionResponse {
        val root = JSONObject(rawJson)
        val id = root.optString("id", "")
        val status = root.optString("status", "")
        val steps = root.optJSONArray("steps") ?: JSONArray()

        val calls = mutableListOf<GeminiFunctionCall>()
        val textParts = mutableListOf<String>()
        val thoughts = mutableListOf<String>()

        for (i in 0 until steps.length()) {
            val step = steps.optJSONObject(i) ?: continue
            when (step.optString("type")) {
                "function_call" -> {
                    val callId = step.optString("id", "call_$i")
                    val name = step.optString("name", "")
                    val argsObj = step.optJSONObject("arguments") ?: JSONObject()
                    val argsMap = jsonObjectToMap(argsObj)
                    val safetyObj = argsObj.optJSONObject("safety_decision")
                    val safetyDecision = safetyObj?.let {
                        SafetyDecision(
                            decision = it.optString("decision", "allowed"),
                            explanation = it.optString("explanation", "")
                        )
                    }
                    calls.add(
                        GeminiFunctionCall(
                            id = callId,
                            name = name,
                            arguments = argsMap,
                            safetyDecision = safetyDecision
                        )
                    )
                }

                "model_output" -> {
                    val content = step.optJSONArray("content") ?: JSONArray()
                    for (j in 0 until content.length()) {
                        val block = content.optJSONObject(j) ?: continue
                        if (block.optString("type") == "text") {
                            val t = block.optString("text", "")
                            if (t.isNotBlank()) textParts.add(t)
                        }
                    }
                }

                "thought" -> {
                    val summary = step.optString("summary", "")
                    if (summary.isNotBlank()) thoughts.add(summary)
                }
            }
        }

        val usage = root.optJSONObject("usage")
        val totalTokens = usage?.optInt("total_tokens", 0) ?: 0

        return GeminiInteractionResponse(
            id = id,
            status = status,
            functionCalls = calls,
            outputText = textParts.joinToString("\n").trim(),
            thoughtSummaries = thoughts,
            totalTokens = totalTokens
        )
    }

    fun extractErrorMessage(body: String, httpCode: Int): String {
        return runCatching {
            val json = JSONObject(body)
            val errObj = json.optJSONObject("error")
            val msg = errObj?.optString("message").orEmpty()
            if (msg.isNotBlank()) "HTTP $httpCode: $msg" else "HTTP $httpCode: ${body.take(240)}"
        }.getOrElse {
            "HTTP $httpCode: ${body.take(240).ifBlank { "Request failed" }}"
        }
    }

    private fun jsonObjectToMap(obj: JSONObject): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.opt(key)
            map[key] = when (value) {
                JSONObject.NULL -> null
                is JSONObject -> jsonObjectToMap(value)
                is JSONArray -> List(value.length()) { idx -> value.opt(idx) }
                else -> value
            }
        }
        return map
    }
}
