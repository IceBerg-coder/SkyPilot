package com.skypilot.agent

import com.skypilot.agent.data.AgentMode
import com.skypilot.agent.gemini.FunctionResultPayload
import com.skypilot.agent.gemini.GeminiProtocol
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiProtocolTest {

    @Test
    fun buildInitialRequestIncludesMobileComputerUseAndImage() {
        val req = GeminiProtocol.buildInitialRequestBody(
            modelId = "gemini-4-hydrogen",
            goal = "Open Settings",
            screenshotBase64Jpeg = "BASE64DATA",
            mode = AgentMode.ACT,
            customInstructions = "Always ask before sending.",
            enablePromptInjectionDetection = true,
            store = true
        )

        assertEquals("gemini-4-hydrogen", req.getString("model"))
        assertTrue(req.getString("system_instruction").contains("Always ask before sending."))

        val tools = req.getJSONArray("tools")
        val cu = tools.getJSONObject(0)
        assertEquals("computer_use", cu.getString("type"))
        assertEquals("mobile", cu.getString("environment"))
        assertTrue(cu.getBoolean("enable_prompt_injection_detection"))

        val input = req.getJSONArray("input")
        assertEquals(2, input.length())
        assertEquals("Open Settings", input.getJSONObject(0).getString("text"))
        assertEquals("image/png", input.getJSONObject(1).getString("mime_type"))
    }

    @Test
    fun guideModeExcludesMutatingActionsAndAddsPointAndNote() {
        val tools = GeminiProtocol.buildTools(AgentMode.GUIDE, enablePromptInjectionDetection = true)
        val cu = tools.getJSONObject(0)
        val excluded = cu.getJSONArray("excluded_predefined_functions")
        assertTrue(excluded.length() > 0)

        var hasPointAndNote = false
        for (i in 0 until tools.length()) {
            if (tools.getJSONObject(i).optString("name") == "point_and_note") {
                hasPointAndNote = true
            }
        }
        assertTrue(hasPointAndNote)
    }

    @Test
    fun parseInteractionResponseExtractsCallsSafetyAndUsage() {
        val raw = """
            {
              "id": "int_abc123",
              "status": "requires_action",
              "steps": [
                {
                  "type": "function_call",
                  "id": "call_1",
                  "name": "click",
                  "arguments": {
                    "x": 520,
                    "y": 310,
                    "intent": "Tap the send button",
                    "safety_decision": {
                      "decision": "require_confirmation",
                      "explanation": "Sending a message requires user confirmation."
                    }
                  }
                },
                {
                  "type": "model_output",
                  "content": [
                    {"type": "text", "text": "Asking for confirmation before sending."}
                  ]
                }
              ],
              "usage": {
                "total_tokens": 1245
              }
            }
        """.trimIndent()

        val parsed = GeminiProtocol.parseInteractionResponse(raw)
        assertEquals("int_abc123", parsed.id)
        assertEquals(1245, parsed.totalTokens)
        assertEquals(1, parsed.functionCalls.size)

        val call = parsed.functionCalls.first()
        assertEquals("call_1", call.id)
        assertEquals("click", call.name)
        assertEquals(520, call.intArg("x"))
        assertEquals(310, call.intArg("y"))
        assertNotNull(call.safetyDecision)
        assertEquals("require_confirmation", call.safetyDecision?.decision)
        assertEquals("Asking for confirmation before sending.", parsed.outputText)
    }

    @Test
    fun buildFollowUpWrapsFunctionResultAndScreenshot() {
        val body = GeminiProtocol.buildFollowUpRequestBody(
            modelId = "gemini-4-hydrogen",
            previousInteractionId = "int_prev",
            results = listOf(
                FunctionResultPayload(
                    callId = "call_1",
                    name = "click",
                    resultJson = JSONObject().put("status", "clicked").put("safety_acknowledgement", true),
                    screenshotBase64Jpeg = "NEWSHOT"
                )
            ),
            mode = AgentMode.ACT,
            customInstructions = "",
            enablePromptInjectionDetection = true,
            store = true
        )

        assertEquals("int_prev", body.getString("previous_interaction_id"))
        val step = body.getJSONArray("input").getJSONObject(0)
        assertEquals("function_result", step.getString("type"))
        assertEquals("call_1", step.getString("call_id"))
        val resultBlocks = step.getJSONArray("result")
        assertEquals(2, resultBlocks.length())
        assertEquals("image", resultBlocks.getJSONObject(1).getString("type"))
        assertEquals("image/png", resultBlocks.getJSONObject(1).getString("mime_type"))
        assertEquals("NEWSHOT", resultBlocks.getJSONObject(1).getString("data"))
    }
}
