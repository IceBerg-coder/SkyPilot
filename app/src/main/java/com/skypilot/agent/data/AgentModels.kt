package com.skypilot.agent.data

enum class AgentMode(val label: String, val subtitle: String) {
    ACT("Act", "Tap, type, and navigate for you"),
    GUIDE("Guide", "Point & draw notes on screen")
}

data class GeminiModelOption(
    val id: String,
    val displayName: String,
    val tag: String,
    val description: String
)

val SUPPORTED_MODELS = listOf(
    GeminiModelOption(
        id = "gemini-4-hydrogen",
        displayName = "Gemini 4 Hydrogen",
        tag = "Recommended",
        description = "Fast, balanced intelligence for everyday Android control"
    ),
    GeminiModelOption(
        id = "gemini-3.5-flash-lite",
        displayName = "Gemini 3.5 Flash-Lite",
        tag = "Lowest Cost",
        description = "Ultra-low latency and minimal token spend for BYOK"
    ),
    GeminiModelOption(
        id = "gemini-4-neon",
        displayName = "Gemini 4 Neon",
        tag = "Frontier Fast",
        description = "Higher reasoning accuracy with fast task completion"
    ),
    GeminiModelOption(
        id = "gemini-4-carbon",
        displayName = "Gemini 4 Carbon",
        tag = "Max Reasoning",
        description = "Most capable model for complex multi-app workflows"
    )
)

val LIVE_VOICES = listOf(
    "Kore" to "Clear & warm",
    "Puck" to "Upbeat & crisp",
    "Charon" to "Calm & steady",
    "Aoede" to "Bright & friendly",
    "Fenrir" to "Deep & natural"
)

data class AgentSettings(
    val apiKey: String = "",
    val modelId: String = "gemini-4-hydrogen",
    val defaultMode: AgentMode = AgentMode.ACT,
    val maxSteps: Int = 15,
    val maxImageDimension: Int = 1280,
    val jpegQuality: Int = 72,
    val enablePromptInjectionDetection: Boolean = true,
    val confirmSensitiveActions: Boolean = true,
    val customInstructions: String = "",
    val blockedPackages: Set<String> = emptySet(),
    val storeInteractions: Boolean = true,
    val liveVoiceName: String = "Kore",
    val liveShareScreen: Boolean = true,
    val liveProactiveVideo: Boolean = false,
    val liveScreenIntervalSec: Int = 2,
    val includeUiTree: Boolean = true
) {
    val hasApiKey: Boolean get() = apiKey.isNotBlank()
}

enum class LiveSessionState {
    OFF,
    CONNECTING,
    ACTIVE,
    RECONNECTING,
    ERROR
}

enum class AgentRunState {
    IDLE,
    CAPTURING,
    THINKING,
    ACTING,
    WAITING_CONFIRMATION,
    LISTENING,
    COMPLETED,
    STOPPED,
    ERROR
}

data class PendingConfirmation(
    val title: String,
    val explanation: String,
    val actionLabel: String,
    val isYieldToUser: Boolean = false
)

data class GuideAnnotation(
    val id: Long = System.nanoTime(),
    val normX: Int,
    val normY: Int,
    val message: String,
    val accentHex: Long = 0xFF38BDF8
)

data class TouchIndicator(
    val id: Long = System.nanoTime(),
    val startX: Float,
    val startY: Float,
    val endX: Float? = null,
    val endY: Float? = null,
    val label: String? = null
)

data class LogEntry(
    val id: Long = System.nanoTime(),
    val timestampMs: Long = System.currentTimeMillis(),
    val stepIndex: Int,
    val kind: LogKind,
    val title: String,
    val detail: String = "",
    val latencyMs: Long? = null,
    val tokens: Int? = null
)

enum class LogKind {
    USER,
    ACTION,
    GUIDE,
    LIVE,
    SAFETY,
    MODEL,
    SYSTEM,
    ERROR
}

data class AgentUiSnapshot(
    val runState: AgentRunState = AgentRunState.IDLE,
    val mode: AgentMode = AgentMode.ACT,
    val currentGoal: String = "",
    val statusText: String = "Ready",
    val currentStep: Int = 0,
    val maxSteps: Int = 15,
    val totalTokens: Int = 0,
    val overlayRunning: Boolean = false,
    val accessibilityConnected: Boolean = false,
    val pendingConfirmation: PendingConfirmation? = null,
    val annotations: List<GuideAnnotation> = emptyList(),
    val logs: List<LogEntry> = emptyList(),
    val liveState: LiveSessionState = LiveSessionState.OFF,
    val liveMuted: Boolean = false,
    val liveUserTranscript: String = "",
    val liveModelTranscript: String = ""
)
