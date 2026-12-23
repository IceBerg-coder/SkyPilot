package com.skypilot.agent

import com.skypilot.agent.live.GeminiLiveProtocol
import com.skypilot.agent.live.LiveServerEvent
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class GeminiLiveProtocolTest {

    @Test
    fun webSocketUrlUsesV1BetaBidiEndpoint() {
        val url = GeminiLiveProtocol.buildWebSocketUrl("AIzaTest123")
        assertTrue(url.startsWith("wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key="))
        assertTrue(url.endsWith("AIzaTest123"))
    }

    @Test
    fun setupMessageIncludesAudioModalityVoiceCompressionAndNonBlockingTools() {
        val msg = GeminiLiveProtocol.buildSetupMessage(
            modelId = GeminiLiveProtocol.LIVE_MODEL,
            voiceName = "Puck",
            proactiveVideo = true,
            customInstructions = "Be brief."
        )
        val setup = msg.getJSONObject("setup")
        assertEquals("models/gemini-4-live", setup.getString("model"))

        val genConfig = setup.getJSONObject("generationConfig")
        assertEquals("AUDIO", genConfig.getJSONArray("responseModalities").getString(0))
        val voiceName = genConfig.getJSONObject("speechConfig")
            .getJSONObject("voiceConfig")
            .getJSONObject("prebuiltVoiceConfig")
            .getString("voiceName")
        assertEquals("Puck", voiceName)

        assertTrue(setup.has("inputAudioTranscription"))
        assertTrue(setup.has("outputAudioTranscription"))
        assertTrue(setup.getJSONObject("contextWindowCompression").has("slidingWindow"))
        assertTrue(setup.getJSONObject("proactivity").getBoolean("proactiveVideo"))

        val decls = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        assertTrue(decls.length() >= 5)
        for (i in 0 until decls.length()) {
            assertEquals("NON_BLOCKING", decls.getJSONObject(i).getString("behavior"))
        }
    }

    @Test
    fun setupMessageOmitsProactivityWhenDisabled() {
        val setup = GeminiLiveProtocol.buildSetupMessage(proactiveVideo = false).getJSONObject("setup")
        assertFalse(setup.has("proactivity"))
    }

    @Test
    fun realtimeInputMessagesUseExpectedKeys() {
        val audio = GeminiLiveProtocol.buildAudioChunkMessage("AAAA").getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
        assertEquals("AAAA", audio.getString("data"))

        val video = GeminiLiveProtocol.buildVideoFrameMessage("JJJJ").getJSONObject("realtimeInput").getJSONObject("video")
        assertEquals("image/jpeg", video.getString("mimeType"))
        assertEquals("JJJJ", video.getString("data"))

        val text = GeminiLiveProtocol.buildTextMessage("Hello").getJSONObject("realtimeInput").getString("text")
        assertEquals("Hello", text)

        val end = GeminiLiveProtocol.buildAudioStreamEndMessage().getJSONObject("realtimeInput").getBoolean("audioStreamEnd")
        assertTrue(end)
    }

    @Test
    fun toolResponseMatchesCallIdAndName() {
        val resp = GeminiLiveProtocol.buildToolResponseMessage(
            callId = "live_42",
            name = "open_app",
            response = JSONObject().put("status", "Opened Settings")
        )
        val entry = resp.getJSONObject("toolResponse")
            .getJSONArray("functionResponses")
            .getJSONObject(0)
        assertEquals("live_42", entry.getString("id"))
        assertEquals("open_app", entry.getString("name"))
        assertEquals("Opened Settings", entry.getJSONObject("response").getString("status"))
    }

    @Test
    fun parseServerMessageExtractsMultiPartAudioTranscriptsInterruptAndToolCall() {
        val pcmSample = byteArrayOf(1, 2, 3, 4)
        val b64 = Base64.getEncoder().encodeToString(pcmSample)

        val raw = """
            {
              "setupComplete": {},
              "serverContent": {
                "interrupted": true,
                "inputTranscription": { "text": "Open settings" },
                "outputTranscription": { "text": "Opening Settings now." },
                "modelTurn": {
                  "parts": [
                    {
                      "inlineData": {
                        "mimeType": "audio/pcm;rate=24000",
                        "data": "$b64"
                      }
                    }
                  ]
                },
                "turnComplete": true,
                "interactionStatus": "IDLE"
              },
              "toolCall": {
                "functionCalls": [
                  {
                    "id": "tc_1",
                    "name": "open_app",
                    "args": { "app_name": "Settings" }
                  }
                ]
              },
              "goAway": { "timeLeft": "45s" }
            }
        """.trimIndent()

        val events = GeminiLiveProtocol.parseServerMessage(raw) { Base64.getDecoder().decode(it) }
        assertTrue(events.any { it is LiveServerEvent.SetupComplete })
        assertTrue(events.any { it is LiveServerEvent.Interrupted })

        val audioEvent = events.filterIsInstance<LiveServerEvent.AudioChunk>().first()
        assertArrayEquals(pcmSample, audioEvent.pcm24kBytes)

        assertEquals("Open settings", events.filterIsInstance<LiveServerEvent.InputTranscript>().first().text)
        assertEquals("Opening Settings now.", events.filterIsInstance<LiveServerEvent.OutputTranscript>().first().text)
        assertEquals("IDLE", events.filterIsInstance<LiveServerEvent.TurnComplete>().first().interactionStatus)

        val tc = events.filterIsInstance<LiveServerEvent.ToolCall>().first().calls.first()
        assertEquals("tc_1", tc.id)
        assertEquals("open_app", tc.name)
        assertEquals("Settings", tc.stringArg("app_name"))

        assertEquals("45s", events.filterIsInstance<LiveServerEvent.GoAway>().first().timeLeft)
    }
}
