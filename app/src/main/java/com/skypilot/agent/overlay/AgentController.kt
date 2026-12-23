package com.skypilot.agent.overlay

import android.content.Context
import android.os.Build
import android.util.Log
import com.skypilot.agent.accessibility.SkyPilotAccessibilityService
import com.skypilot.agent.data.AgentMode
import com.skypilot.agent.data.AgentRunState
import com.skypilot.agent.data.AgentUiSnapshot
import com.skypilot.agent.data.GuideAnnotation
import com.skypilot.agent.data.LiveSessionState
import com.skypilot.agent.data.LogEntry
import com.skypilot.agent.data.LogKind
import com.skypilot.agent.data.PendingConfirmation
import com.skypilot.agent.data.SettingsRepository
import com.skypilot.agent.data.TouchIndicator
import com.skypilot.agent.gemini.FunctionResultPayload
import com.skypilot.agent.gemini.GeminiApiClient
import com.skypilot.agent.gemini.GeminiFunctionCall
import com.skypilot.agent.gemini.KeyCheckResult
import com.skypilot.agent.live.GeminiLiveClient
import com.skypilot.agent.live.LiveAudioEngine
import com.skypilot.agent.live.LiveFunctionCall
import com.skypilot.agent.live.LiveServerEvent
import com.skypilot.agent.util.ActionFingerprint
import com.skypilot.agent.util.CoordinateScaler
import com.skypilot.agent.util.LogSanitizer
import com.skypilot.agent.util.SafetyGuard
import com.skypilot.agent.util.ScreenVerifier
import com.skypilot.agent.util.UiTreeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

object AgentController {

    private const val TAG = "SkyPilot"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val apiClient = GeminiApiClient(onDebug = { msg ->
        appendLog(step = _state.value.currentStep, kind = LogKind.SYSTEM, title = "API", detail = msg)
    })
    private val audioEngine = LiveAudioEngine(scope)

    private val _state = MutableStateFlow(AgentUiSnapshot())
    val state: StateFlow<AgentUiSnapshot> = _state.asStateFlow()

    private val _activeIndicator = MutableStateFlow<TouchIndicator?>(null)
    val activeIndicator: StateFlow<TouchIndicator?> = _activeIndicator.asStateFlow()

    private var activeJob: Job? = null
    private var liveScreenJob: Job? = null
    private var liveClient: GeminiLiveClient? = null
    private var liveContext: Context? = null
    private var liveAudioChunksSent = 0
    private var liveVideoFramesSent = 0
    private var pendingDecision: CompletableDeferred<Boolean>? = null

    /** Hook registered by OverlayService so screenshots don't capture the SkyPilot HUD. */
    var setOverlaysVisibleForCapture: ((Boolean) -> Unit)? = null

    fun recordDebug(tag: String, message: String) {
        val safe = LogSanitizer.sanitize(message)
        Log.d(TAG, "[$tag] $safe")
        appendLog(step = _state.value.currentStep, kind = LogKind.SYSTEM, title = tag, detail = safe)
    }

    fun runDiagnostics(
        context: Context,
        hasOverlay: Boolean,
        hasMic: Boolean,
        hasNotif: Boolean
    ) {
        val appCtx = context.applicationContext
        val settings = SettingsRepository.getInstance(appCtx).settings.value
        scope.launch {
            appendLog(0, LogKind.SYSTEM, "DIAG start", "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) • ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLog(
                0,
                LogKind.SYSTEM,
                "DIAG permissions",
                "apiKey=${if (settings.hasApiKey) "set(len=${settings.apiKey.length})" else "MISSING"} " +
                    "accessibility=${SkyPilotAccessibilityService.instance != null} " +
                    "overlay=$hasOverlay mic=$hasMic notif=$hasNotif hudRunning=${_state.value.overlayRunning}"
            )
            appendLog(
                0,
                LogKind.SYSTEM,
                "DIAG config",
                "model=${settings.modelId} mode=${settings.defaultMode.label} maxSteps=${settings.maxSteps} " +
                    "imgMax=${settings.maxImageDimension} jpegQ=${settings.jpegQuality} " +
                    "blocked=${settings.blockedPackages}"
            )

            val service = SkyPilotAccessibilityService.instance
            if (service == null) {
                appendLog(0, LogKind.ERROR, "DIAG accessibility", "SkyPilotAccessibilityService.instance is NULL — service not connected.")
            } else {
                val (w, h) = service.getScreenSize()
                val apps = runCatching { service.listLaunchableApps(limit = 200).size }.getOrElse { -1 }
                appendLog(
                    0,
                    LogKind.SYSTEM,
                    "DIAG accessibility OK",
                    "screen=${w}x${h} pkg=${SkyPilotAccessibilityService.currentPackageName.ifBlank { "(none yet)" }} launchableApps=$apps"
                )
                val shotResult = captureCleanScreenshot(service, settings.maxImageDimension, settings.jpegQuality)
                shotResult.fold(
                    onSuccess = { b64 ->
                        appendLog(0, LogKind.ACTION, "DIAG screenshot OK", "base64=${b64.length} chars")
                    },
                    onFailure = { ex ->
                        appendLog(0, LogKind.ERROR, "DIAG screenshot FAIL", ex.message ?: ex.javaClass.simpleName)
                    }
                )
            }

            if (settings.hasApiKey) {
                when (val check = apiClient.verifyApiKey(settings.apiKey)) {
                    is KeyCheckResult.Valid -> appendLog(0, LogKind.ACTION, "DIAG API key OK", check.message)
                    is KeyCheckResult.Invalid -> appendLog(0, LogKind.ERROR, "DIAG API key FAIL", check.error)
                }
            }
            appendLog(0, LogKind.SYSTEM, "DIAG done", "Use Copy Log to share full trace.")
        }
    }

    fun exportDebugReport(
        context: Context,
        hasOverlay: Boolean,
        hasMic: Boolean,
        hasNotif: Boolean
    ): String {
        val settings = SettingsRepository.getInstance(context).settings.value
        val snap = _state.value
        val sb = StringBuilder()
        sb.appendLine("=== SkyPilot Debug Report ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("API Key: ${if (settings.hasApiKey) "configured (len=${settings.apiKey.length})" else "MISSING"}")
        sb.appendLine("Model: ${settings.modelId} | Mode: ${snap.mode.label} | RunState: ${snap.runState} | LiveState: ${snap.liveState}")
        sb.appendLine("Accessibility: ${snap.accessibilityConnected} (instance=${SkyPilotAccessibilityService.instance != null})")
        sb.appendLine("OverlayPerm: $hasOverlay | OverlayRunning: ${snap.overlayRunning} | Mic: $hasMic | Notif: $hasNotif")
        sb.appendLine("ActivePkg: ${SkyPilotAccessibilityService.currentPackageName}")
        sb.appendLine("BlockedPkgs: ${settings.blockedPackages}")
        sb.appendLine("Status: ${snap.statusText}")
        sb.appendLine("--- Logs (${snap.logs.size}) ---")
        snap.logs.forEach { entry ->
            val ts = LogSanitizer.formatTimestamp(entry.timestampMs)
            val meta = listOfNotNull(
                entry.latencyMs?.let { "${it}ms" },
                entry.tokens?.let { "${it}tok" }
            ).joinToString(",")
            val metaStr = if (meta.isNotEmpty()) " [$meta]" else ""
            sb.appendLine("[$ts][${entry.kind}][s${entry.stepIndex}] ${entry.title}$metaStr: ${entry.detail}")
        }
        return LogSanitizer.sanitize(sb.toString())
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _state.update { it.copy(accessibilityConnected = connected) }
    }

    fun setOverlayRunning(running: Boolean) {
        _state.update { it.copy(overlayRunning = running) }
    }

    fun setListening(listening: Boolean) {
        _state.update { current ->
            if (listening) {
                current.copy(runState = AgentRunState.LISTENING, statusText = "Listening…")
            } else if (current.runState == AgentRunState.LISTENING) {
                current.copy(runState = AgentRunState.IDLE, statusText = "Ready")
            } else {
                current
            }
        }
    }

    fun setMode(mode: AgentMode) {
        _state.update { it.copy(mode = mode) }
    }

    fun isActivelyRunning(): Boolean =
        activeJob?.isActive == true ||
            _state.value.liveState == LiveSessionState.ACTIVE ||
            _state.value.liveState == LiveSessionState.CONNECTING

    fun clearAnnotations() {
        _state.update { it.copy(annotations = emptyList()) }
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList(), totalTokens = 0) }
    }

    fun approvePendingConfirmation() {
        pendingDecision?.complete(true)
        pendingDecision = null
        _state.update { it.copy(pendingConfirmation = null) }
    }

    fun denyPendingConfirmation() {
        pendingDecision?.complete(false)
        pendingDecision = null
        _state.update { it.copy(pendingConfirmation = null) }
    }

    fun stopTask(reason: String = "Stopped by user") {
        pendingDecision?.complete(false)
        pendingDecision = null
        activeJob?.cancel()
        activeJob = null
        _activeIndicator.value = null
        if (_state.value.liveState != LiveSessionState.OFF) {
            stopLiveSession(reason)
        }
        _state.update {
            it.copy(
                runState = AgentRunState.STOPPED,
                statusText = reason,
                pendingConfirmation = null
            )
        }
        appendLog(step = _state.value.currentStep, kind = LogKind.SYSTEM, title = reason)
    }

    fun startLiveSession(context: Context) {
        val appCtx = context.applicationContext
        val settings = SettingsRepository.getInstance(appCtx).settings.value
        if (!settings.hasApiKey) {
            setError("Add your Gemini API key in Settings before starting Live voice.")
            return
        }

        stopLiveSession()
        liveContext = appCtx

        _state.update {
            it.copy(
                liveState = LiveSessionState.CONNECTING,
                liveMuted = false,
                liveUserTranscript = "",
                liveModelTranscript = "",
                statusText = "Connecting to Gemini Live…"
            )
        }
        appendLog(step = 0, kind = LogKind.LIVE, title = "Live voice connecting", detail = "Model: gemini-4-live • Voice: ${settings.liveVoiceName}")

        val client = GeminiLiveClient(object : GeminiLiveClient.Listener {
            override fun onEvent(event: LiveServerEvent) {
                scope.launch { handleLiveEvent(event, appCtx) }
            }

            override fun onClosed(code: Int, reason: String) {
                scope.launch {
                    cleanupLiveResources()
                    _state.update {
                        it.copy(
                            liveState = LiveSessionState.OFF,
                            liveMuted = false,
                            statusText = "Live ended: $reason"
                        )
                    }
                    appendLog(0, LogKind.LIVE, "Live closed ($code)", reason)
                }
            }

            override fun onFailure(error: String) {
                scope.launch {
                    cleanupLiveResources()
                    _state.update {
                        it.copy(
                            liveState = LiveSessionState.ERROR,
                            liveMuted = false,
                            statusText = "Live error: $error"
                        )
                    }
                    appendLog(0, LogKind.ERROR, "Live connection failed", error)
                }
            }

            override fun onDebug(message: String) {
                scope.launch {
                    appendLog(0, LogKind.LIVE, "Live debug", message)
                }
            }
        })

        liveClient = client
        client.connect(
            apiKey = settings.apiKey,
            voiceName = settings.liveVoiceName,
            proactiveVideo = settings.liveProactiveVideo,
            customInstructions = settings.customInstructions
        )
    }

    fun stopLiveSession(reason: String = "Live voice ended") {
        val hadSession = liveClient != null || _state.value.liveState != LiveSessionState.OFF
        cleanupLiveResources()
        if (hadSession) {
            _state.update {
                it.copy(
                    liveState = LiveSessionState.OFF,
                    liveMuted = false,
                    statusText = reason
                )
            }
            appendLog(0, LogKind.LIVE, reason)
        }
    }

    fun toggleLiveMute() {
        val next = !audioEngine.isMuted()
        audioEngine.setMuted(next)
        if (next) {
            liveClient?.sendAudioStreamEnd()
        }
        _state.update { it.copy(liveMuted = next) }
    }

    fun sendLiveText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        liveClient?.sendText(clean)
        _state.update { it.copy(liveUserTranscript = clean) }
        appendLog(0, LogKind.USER, "Live text", clean)
    }

    private fun handleLiveEvent(event: LiveServerEvent, appCtx: Context) {
        when (event) {
            is LiveServerEvent.SetupComplete -> {
                liveAudioChunksSent = 0
                liveVideoFramesSent = 0
                val micOk = audioEngine.start { pcmB64 ->
                    val sent = liveClient?.sendAudioChunk(pcmB64) == true
                    liveAudioChunksSent++
                    if (liveAudioChunksSent == 1 || liveAudioChunksSent % 50 == 0) {
                        scope.launch {
                            appendLog(0, LogKind.LIVE, "Live audio", "chunksSent=$liveAudioChunksSent lastOk=$sent")
                        }
                    }
                }
                if (!micOk) {
                    stopLiveSession("Microphone permission or hardware unavailable")
                    appendLog(0, LogKind.ERROR, "Mic failed", "Grant Microphone permission to use Gemini Live.")
                    return
                }
                _state.update {
                    it.copy(
                        liveState = LiveSessionState.ACTIVE,
                        statusText = "Live connected — speak anytime"
                    )
                }
                appendLog(0, LogKind.LIVE, "Live connected", "Streaming 16 kHz PCM audio (barge-in enabled)")
                startLiveScreenStreaming(appCtx)
            }

            is LiveServerEvent.AudioChunk -> {
                audioEngine.enqueueOutputPcm(event.pcm24kBytes)
            }

            is LiveServerEvent.Interrupted -> {
                audioEngine.flushPlayback()
            }

            is LiveServerEvent.InputTranscript -> {
                _state.update { it.copy(liveUserTranscript = event.text) }
            }

            is LiveServerEvent.OutputTranscript -> {
                _state.update {
                    it.copy(
                        liveModelTranscript = event.text,
                        statusText = event.text
                    )
                }
            }

            is LiveServerEvent.ModelText -> {
                _state.update { it.copy(liveModelTranscript = event.text) }
            }

            is LiveServerEvent.TurnComplete -> {
                val userT = _state.value.liveUserTranscript
                val modelT = _state.value.liveModelTranscript
                if (userT.isNotBlank() || modelT.isNotBlank()) {
                    appendLog(
                        0,
                        LogKind.LIVE,
                        "Live turn",
                        listOfNotNull(
                            userT.takeIf { it.isNotBlank() }?.let { "You: $it" },
                            modelT.takeIf { it.isNotBlank() }?.let { "Gemini: $it" }
                        ).joinToString("\n")
                    )
                }
            }

            is LiveServerEvent.ToolCall -> {
                event.calls.forEach { call ->
                    handleLiveToolCall(call, appCtx)
                }
            }

            is LiveServerEvent.ToolCallCancellation -> {
                appendLog(0, LogKind.LIVE, "Tool call canceled", event.ids.joinToString())
            }

            is LiveServerEvent.GoAway -> {
                appendLog(0, LogKind.SYSTEM, "Live GoAway", "Server closing in ${event.timeLeft} — tap Live to reconnect.")
                _state.update { it.copy(statusText = "Live session ending soon (${event.timeLeft})") }
            }

            is LiveServerEvent.Error -> {
                appendLog(0, LogKind.ERROR, "Live error", event.message)
                _state.update { it.copy(statusText = event.message) }
            }
        }
    }

    private fun startLiveScreenStreaming(appCtx: Context) {
        liveScreenJob?.cancel()
        val settings = SettingsRepository.getInstance(appCtx).settings.value
        if (!settings.liveShareScreen) {
            appendLog(0, LogKind.LIVE, "Live screen share", "Disabled in Settings")
            return
        }

        liveScreenJob = scope.launch {
            while (isActive && _state.value.liveState == LiveSessionState.ACTIVE) {
                val service = SkyPilotAccessibilityService.instance
                if (service != null && !isScreenTaskRunning()) {
                    val shot = captureCleanScreenshot(
                        service,
                        maxDimension = minOf(settings.maxImageDimension, 1024),
                        jpegQuality = minOf(settings.jpegQuality, 65),
                        asPng = false
                    )
                    shot.fold(
                        onSuccess = { b64 ->
                            val sent = liveClient?.sendVideoFrame(b64) == true
                            liveVideoFramesSent++
                            if (liveVideoFramesSent == 1 || liveVideoFramesSent % 5 == 0) {
                                appendLog(0, LogKind.LIVE, "Live video", "framesSent=$liveVideoFramesSent b64=${b64.length} lastOk=$sent")
                            }
                        },
                        onFailure = { ex ->
                            appendLog(0, LogKind.ERROR, "Live screen shot fail", ex.message ?: "unknown")
                        }
                    )
                } else if (service == null) {
                    appendLog(0, LogKind.SYSTEM, "Live screen share", "AccessibilityService is NULL")
                    break
                }
                delay((settings.liveScreenIntervalSec * 1000L).coerceIn(1000L, 5000L))
            }
        }
    }

    private fun isScreenTaskRunning(): Boolean = activeJob?.isActive == true

    private fun handleLiveToolCall(call: LiveFunctionCall, appCtx: Context) {
        val resp = JSONObject()
        when (call.name) {
            "run_screen_task" -> {
                val goal = call.stringArg("goal").orEmpty()
                val modeStr = call.stringArg("mode")?.lowercase()
                val mode = if (modeStr == "guide") AgentMode.GUIDE else AgentMode.ACT
                if (goal.isBlank()) {
                    resp.put("error", "Missing goal")
                } else {
                    appendLog(0, LogKind.LIVE, "Live → ${mode.label}", goal)
                    startTask(appCtx, goal, modeOverride = mode)
                    resp.put("status", "started")
                    resp.put("goal", goal)
                    resp.put("mode", mode.label.lowercase())
                }
            }

            "point_and_note" -> {
                val x = (call.intArg("x") ?: 500).coerceIn(0, 999)
                val y = (call.intArg("y") ?: 500).coerceIn(0, 999)
                val msg = call.stringArg("message") ?: "Tap here"
                _state.update {
                    it.copy(
                        annotations = it.annotations + GuideAnnotation(normX = x, normY = y, message = msg),
                        statusText = msg
                    )
                }
                appendLog(0, LogKind.GUIDE, "Live pointer ($x, $y)", msg)
                resp.put("status", "displayed")
            }

            "open_app" -> {
                val appName = call.stringArg("app_name").orEmpty()
                val service = SkyPilotAccessibilityService.instance
                if (service == null) {
                    resp.put("error", "Accessibility service is not enabled.")
                } else {
                    val (ok, msg) = service.launchApp(appName)
                    resp.put(if (ok) "status" else "error", msg)
                    appendLog(0, LogKind.ACTION, "Live open: $appName", msg)
                }
            }

            "go_back" -> {
                val ok = SkyPilotAccessibilityService.instance?.performBack() == true
                resp.put("status", if (ok) "went_back" else "failed")
            }

            "clear_notes" -> {
                clearAnnotations()
                resp.put("status", "cleared")
            }

            "stop_screen_task" -> {
                activeJob?.cancel()
                activeJob = null
                pendingDecision?.complete(false)
                pendingDecision = null
                _state.update { it.copy(runState = AgentRunState.STOPPED, pendingConfirmation = null, statusText = "Screen task stopped") }
                resp.put("status", "stopped")
            }

            else -> {
                resp.put("error", "Unknown tool: ${call.name}")
            }
        }
        liveClient?.sendToolResponse(call.id, call.name, resp)
    }

    private fun cleanupLiveResources() {
        liveScreenJob?.cancel()
        liveScreenJob = null
        audioEngine.stop()
        liveClient?.disconnect()
        liveClient = null
        liveContext = null
    }

    fun startTask(context: Context, rawGoal: String, modeOverride: AgentMode? = null) {
        val goal = rawGoal.trim()
        if (goal.isEmpty()) return

        val repo = SettingsRepository.getInstance(context)
        val settings = repo.settings.value
        val mode = modeOverride ?: _state.value.mode

        if (!settings.hasApiKey) {
            setError("Add your Gemini API key in Settings first.")
            return
        }

        val service = SkyPilotAccessibilityService.instance
        if (service == null) {
            setError("Enable SkyPilot in Android Accessibility settings first.")
            return
        }

        // Cancel any previous run cleanly
        activeJob?.cancel()
        pendingDecision?.complete(false)
        pendingDecision = null

        _state.update {
            it.copy(
                runState = AgentRunState.CAPTURING,
                mode = mode,
                currentGoal = goal,
                statusText = "Capturing screen…",
                currentStep = 0,
                maxSteps = settings.maxSteps,
                pendingConfirmation = null,
                annotations = if (mode == AgentMode.GUIDE) emptyList() else it.annotations
            )
        }
        appendLog(step = 0, kind = LogKind.USER, title = "${mode.label}: $goal")

        activeJob = scope.launch {
            val verifier = ScreenVerifier()
            try {
                // Capture clean initial screenshot + compact UI tree (mobile-use hybrid approach)
                var prevTree = if (settings.includeUiTree) service.extractUiTree() else null
                val initialShot = captureCleanScreenshot(
                    service,
                    settings.maxImageDimension,
                    settings.jpegQuality,
                    asPng = true
                ).getOrElse { err ->
                    setError(err.message ?: "Screenshot failed")
                    return@launch
                }
                var prevShotHash = initialShot.hashCode()
                val initialTreeText = prevTree?.let {
                    appendLog(0, LogKind.SYSTEM, "UI Tree", "Extracted ${it.nodes.size} nodes (visited ${it.totalVisited}) pkg=${it.packageName}")
                    UiTreeFormatter.formatCompact(it)
                }

                var turnStart = System.currentTimeMillis()
                _state.update {
                    it.copy(runState = AgentRunState.THINKING, statusText = "Analyzing screen…")
                }

                var interaction = apiClient.startInteraction(
                    apiKey = settings.apiKey,
                    modelId = settings.modelId,
                    goal = goal,
                    screenshotBase64Jpeg = initialShot,
                    mode = mode,
                    customInstructions = settings.customInstructions,
                    enablePromptInjectionDetection = settings.enablePromptInjectionDetection,
                    store = settings.storeInteractions,
                    uiTreeText = initialTreeText
                )

                var totalTokens = interaction.totalTokens
                var latencyMs = System.currentTimeMillis() - turnStart
                _state.update { it.copy(totalTokens = it.totalTokens + totalTokens) }

                for (stepIdx in 1..settings.maxSteps) {
                    _state.update { it.copy(currentStep = stepIdx) }

                    if (interaction.thoughtSummaries.isNotEmpty()) {
                        appendLog(
                            step = stepIdx,
                            kind = LogKind.MODEL,
                            title = "Thinking",
                            detail = interaction.thoughtSummaries.joinToString(" • "),
                            latencyMs = latencyMs,
                            tokens = interaction.totalTokens
                        )
                    }

                    if (interaction.functionCalls.isEmpty()) {
                        val summary = interaction.outputText.ifBlank { "Done." }
                        _state.update {
                            it.copy(
                                runState = AgentRunState.COMPLETED,
                                statusText = summary,
                                pendingConfirmation = null
                            )
                        }
                        appendLog(
                            step = stepIdx,
                            kind = LogKind.MODEL,
                            title = "Finished",
                            detail = summary,
                            latencyMs = latencyMs,
                            tokens = interaction.totalTokens
                        )
                        break
                    }

                    val results = mutableListOf<FunctionResultPayload>()
                    var userAborted = false
                    var shouldRecapture = false
                    var lastFingerprint = ActionFingerprint("noop")

                    for (call in interaction.functionCalls) {
                        lastFingerprint = ActionFingerprint(
                            name = call.name,
                            x = call.intArg("x"),
                            y = call.intArg("y"),
                            text = call.stringArg("text") ?: call.stringArg("app_name")
                        )
                        val execution = handleFunctionCall(
                            service = service,
                            call = call,
                            stepIdx = stepIdx,
                            settings = settings,
                            mode = mode
                        )
                        if (execution.abortedByUser) {
                            userAborted = true
                            break
                        }
                        if (execution.needsScreenshot) {
                            shouldRecapture = true
                        }
                        results.add(execution.payload)
                    }

                    if (userAborted) {
                        stopTask("Action declined — stopped")
                        return@launch
                    }

                    if (stepIdx == settings.maxSteps) {
                        _state.update {
                            it.copy(
                                runState = AgentRunState.COMPLETED,
                                statusText = "Reached step limit (${settings.maxSteps})."
                            )
                        }
                        appendLog(
                            step = stepIdx,
                            kind = LogKind.SYSTEM,
                            title = "Reached step limit (${settings.maxSteps})"
                        )
                        break
                    }

                    if (shouldRecapture) {
                        delay(650L)
                    }

                    _state.update {
                        it.copy(runState = AgentRunState.CAPTURING, statusText = "Capturing screen…")
                    }
                    var freshShot = captureCleanScreenshot(
                        service,
                        settings.maxImageDimension,
                        settings.jpegQuality,
                        asPng = true
                    ).getOrNull()
                    if (freshShot == null) {
                        appendLog(stepIdx, LogKind.SYSTEM, "Screenshot retry", "Retrying PNG capture after 300ms")
                        delay(300L)
                        freshShot = captureCleanScreenshot(
                            service,
                            settings.maxImageDimension,
                            settings.jpegQuality,
                            asPng = true
                        ).getOrElse { err ->
                            setError("Could not capture follow-up PNG screenshot: ${err.message}")
                            return@launch
                        }
                    }

                    val afterTree = if (settings.includeUiTree) service.extractUiTree() else null
                    val afterShotHash = freshShot.hashCode()
                    val verification = verifier.evaluate(
                        action = lastFingerprint,
                        beforeTreeSig = prevTree?.signature,
                        afterTreeSig = afterTree?.signature,
                        beforeShotHash = prevShotHash,
                        afterShotHash = afterShotHash
                    )
                    prevTree = afterTree
                    prevShotHash = afterShotHash

                    if (!verification.screenChanged) {
                        appendLog(
                            stepIdx,
                            LogKind.SAFETY,
                            "Verifier: unchanged",
                            "streak=${verification.unchangedStreak} repeat=${verification.repeatedActionCount}"
                        )
                    }

                    val afterTreeText = afterTree?.let { UiTreeFormatter.formatCompact(it) }
                    val enrichedResults = results.mapIndexed { idx, payload ->
                        if (idx == results.lastIndex) {
                            payload.resultJson.put("screen_changed", verification.screenChanged)
                            verification.hint?.let { payload.resultJson.put("verification_hint", it) }
                            if (!afterTreeText.isNullOrBlank()) {
                                payload.resultJson.put("ui_tree", afterTreeText)
                            }
                            payload.copy(screenshotBase64Jpeg = freshShot)
                        } else {
                            payload
                        }
                    }

                    _state.update {
                        it.copy(runState = AgentRunState.THINKING, statusText = "Planning next step…")
                    }
                    turnStart = System.currentTimeMillis()
                    interaction = apiClient.continueInteraction(
                        apiKey = settings.apiKey,
                        modelId = settings.modelId,
                        previousInteractionId = interaction.id,
                        results = enrichedResults,
                        mode = mode,
                        customInstructions = settings.customInstructions,
                        enablePromptInjectionDetection = settings.enablePromptInjectionDetection,
                        store = settings.storeInteractions
                    )
                    latencyMs = System.currentTimeMillis() - turnStart
                    totalTokens += interaction.totalTokens
                    _state.update { it.copy(totalTokens = it.totalTokens + interaction.totalTokens) }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                setError(t.message ?: "Unexpected error while running agent.")
            } finally {
                _activeIndicator.value = null
                setOverlaysVisibleForCapture?.invoke(true)
            }
        }
    }

    private data class CallExecution(
        val payload: FunctionResultPayload,
        val needsScreenshot: Boolean = true,
        val abortedByUser: Boolean = false
    )

    private suspend fun handleFunctionCall(
        service: SkyPilotAccessibilityService,
        call: GeminiFunctionCall,
        stepIdx: Int,
        settings: com.skypilot.agent.data.AgentSettings,
        mode: AgentMode
    ): CallExecution {
        val resultJson = JSONObject()
        val intentText = call.intent.ifBlank { call.name.replace('_', ' ') }

        // 1. Blocked app guard
        val currentPkg = SkyPilotAccessibilityService.currentPackageName
        if (call.name !in setOf("list_apps", "open_app", "point_and_note", "yield_to_user") &&
            SafetyGuard.isPackageBlocked(currentPkg, settings.blockedPackages)
        ) {
            resultJson.put("error", "Current app ($currentPkg) is blocked by user safety settings.")
            appendLog(
                step = stepIdx,
                kind = LogKind.SAFETY,
                title = "Blocked app",
                detail = currentPkg
            )
            return CallExecution(FunctionResultPayload(call.id, call.name, resultJson), needsScreenshot = false)
        }

        // 2. Gemini internal safety decision check
        val safety = call.safetyDecision
        if (safety != null && safety.decision.equals("blocked", ignoreCase = true)) {
            resultJson.put("error", "Action blocked by safety policy: ${safety.explanation}")
            appendLog(
                step = stepIdx,
                kind = LogKind.SAFETY,
                title = "Safety blocked",
                detail = safety.explanation
            )
            return CallExecution(FunctionResultPayload(call.id, call.name, resultJson), needsScreenshot = false)
        }

        val requiresConfirm = (safety != null &&
            safety.decision.equals("require_confirmation", ignoreCase = true)) ||
            SafetyGuard.shouldConfirmIntent(intentText, call.name, settings.confirmSensitiveActions)

        if (requiresConfirm) {
            val explanation = safety?.explanation?.takeIf { it.isNotBlank() }
                ?: "This action looks sensitive: \"$intentText\""
            val approved = awaitUserConfirmation(
                PendingConfirmation(
                    title = "Confirm action",
                    explanation = explanation,
                    actionLabel = call.name.replace('_', ' ')
                )
            )
            appendLog(
                step = stepIdx,
                kind = LogKind.SAFETY,
                title = if (approved) "Approved by user" else "Declined by user",
                detail = explanation
            )
            if (!approved) {
                return CallExecution(
                    FunctionResultPayload(
                        call.id,
                        call.name,
                        JSONObject().put("error", "User declined action.")
                    ),
                    abortedByUser = true
                )
            }
            resultJson.put("safety_acknowledgement", true)
        }

        // 3. Handle custom Guide Mode & HITL functions
        if (call.name == "yield_to_user") {
            val reason = call.stringArg("reason") ?: "Please take over or confirm to continue."
            val proceed = awaitUserConfirmation(
                PendingConfirmation(
                    title = "Your turn",
                    explanation = reason,
                    actionLabel = "Done, continue",
                    isYieldToUser = true
                )
            )
            appendLog(
                step = stepIdx,
                kind = LogKind.SAFETY,
                title = "Yielded to user",
                detail = reason
            )
            if (!proceed) {
                return CallExecution(
                    FunctionResultPayload(call.id, call.name, JSONObject().put("status", "stopped")),
                    abortedByUser = true
                )
            }
            resultJson.put("status", "user_continued")
            return CallExecution(FunctionResultPayload(call.id, call.name, resultJson), needsScreenshot = true)
        }

        if (call.name == "point_and_note") {
            val x = (call.intArg("x") ?: 500).coerceIn(0, 999)
            val y = (call.intArg("y") ?: 500).coerceIn(0, 999)
            val msg = call.stringArg("message") ?: "Tap here"
            _state.update {
                it.copy(
                    runState = AgentRunState.ACTING,
                    statusText = msg,
                    annotations = it.annotations + GuideAnnotation(normX = x, normY = y, message = msg)
                )
            }
            appendLog(
                step = stepIdx,
                kind = LogKind.GUIDE,
                title = "Pointer ($x, $y)",
                detail = msg
            )
            resultJson.put("status", "displayed")
            return CallExecution(FunctionResultPayload(call.id, call.name, resultJson), needsScreenshot = false)
        }

        if (mode == AgentMode.GUIDE && call.name !in setOf("take_screenshot", "list_apps", "wait")) {
            resultJson.put("error", "Guide mode is active. Use point_and_note instead of ${call.name}.")
            return CallExecution(FunctionResultPayload(call.id, call.name, resultJson), needsScreenshot = false)
        }

        // 4. Execute mobile computer_use action
        val (screenW, screenH) = service.getScreenSize()
        _state.update {
            it.copy(runState = AgentRunState.ACTING, statusText = intentText)
        }

        var needsScreenshot = true
        when (call.name) {
            "click" -> {
                val nx = call.doubleArg("x") ?: 500.0
                val ny = call.doubleArg("y") ?: 500.0
                val px = CoordinateScaler.toPixelX(nx, screenW)
                val py = CoordinateScaler.toPixelY(ny, screenH)
                showIndicator(TouchIndicator(startX = px, startY = py, label = "Tap"))
                setOverlaysVisibleForCapture?.invoke(false)
                delay(40L)
                val ok = service.performTap(px, py)
                setOverlaysVisibleForCapture?.invoke(true)
                resultJson.put("status", if (ok) "clicked" else "failed")
                appendLog(stepIdx, LogKind.ACTION, "Tap (${nx.toInt()}, ${ny.toInt()})", intentText)
            }

            "long_press" -> {
                val nx = call.doubleArg("x") ?: 500.0
                val ny = call.doubleArg("y") ?: 500.0
                val secs = call.doubleArg("seconds") ?: 1.5
                val px = CoordinateScaler.toPixelX(nx, screenW)
                val py = CoordinateScaler.toPixelY(ny, screenH)
                showIndicator(TouchIndicator(startX = px, startY = py, label = "Hold"))
                setOverlaysVisibleForCapture?.invoke(false)
                delay(40L)
                val ok = service.performLongPress(px, py, (secs * 1000).toLong())
                setOverlaysVisibleForCapture?.invoke(true)
                resultJson.put("status", if (ok) "long_pressed" else "failed")
                appendLog(stepIdx, LogKind.ACTION, "Long press (${nx.toInt()}, ${ny.toInt()})", intentText)
            }

            "drag_and_drop" -> {
                val sx = CoordinateScaler.toPixelX(call.doubleArg("start_x") ?: 500.0, screenW)
                val sy = CoordinateScaler.toPixelY(call.doubleArg("start_y") ?: 700.0, screenH)
                val ex = CoordinateScaler.toPixelX(call.doubleArg("end_x") ?: 500.0, screenW)
                val ey = CoordinateScaler.toPixelY(call.doubleArg("end_y") ?: 250.0, screenH)
                showIndicator(TouchIndicator(startX = sx, startY = sy, endX = ex, endY = ey, label = "Swipe"))
                setOverlaysVisibleForCapture?.invoke(false)
                delay(40L)
                val ok = service.performDrag(sx, sy, ex, ey)
                setOverlaysVisibleForCapture?.invoke(true)
                resultJson.put("status", if (ok) "dragged" else "failed")
                appendLog(stepIdx, LogKind.ACTION, "Swipe / Drag", intentText)
            }

            "type" -> {
                val text = call.stringArg("text").orEmpty()
                val pressEnter = call.boolArg("press_enter")
                val (ok, msg) = service.typeText(text, pressEnter)
                resultJson.put(if (ok) "status" else "error", msg)
                appendLog(stepIdx, LogKind.ACTION, "Type \"${text.take(40)}\"", intentText)
            }

            "press_key" -> {
                val key = call.stringArg("key").orEmpty()
                val (ok, msg) = service.pressKey(key)
                resultJson.put(if (ok) "status" else "error", msg)
                appendLog(stepIdx, LogKind.ACTION, "Key: $key", msg)
            }

            "go_back" -> {
                val ok = service.performBack()
                resultJson.put("status", if (ok) "went_back" else "failed")
                appendLog(stepIdx, LogKind.ACTION, "Back", intentText)
            }

            "open_app" -> {
                val appName = call.stringArg("app_name").orEmpty()
                val (ok, msg) = service.launchApp(appName)
                resultJson.put(if (ok) "status" else "error", msg)
                appendLog(stepIdx, LogKind.ACTION, "Open app: $appName", msg)
                if (ok) delay(1200L)
            }

            "list_apps" -> {
                val apps = service.listLaunchableApps()
                val arr = JSONArray()
                apps.forEach { app ->
                    arr.put(JSONObject().put("name", app.label).put("package", app.packageName))
                }
                resultJson.put("apps", arr)
                needsScreenshot = false
                appendLog(stepIdx, LogKind.ACTION, "List apps", "Found ${apps.size} launchable apps")
            }

            "wait" -> {
                val secs = (call.doubleArg("seconds") ?: 1.0).coerceIn(0.5, 10.0)
                delay((secs * 1000).toLong())
                resultJson.put("status", "waited_${secs}s")
                needsScreenshot = false
                appendLog(stepIdx, LogKind.ACTION, "Wait ${secs}s", intentText)
            }

            "take_screenshot" -> {
                resultJson.put("status", "captured")
                needsScreenshot = false
                appendLog(stepIdx, LogKind.ACTION, "Screenshot", intentText)
            }

            else -> {
                resultJson.put("error", "Unhandled action: ${call.name}")
                appendLog(stepIdx, LogKind.ERROR, "Unknown action: ${call.name}")
            }
        }

        resultJson.put("current_package", SkyPilotAccessibilityService.currentPackageName)
        return CallExecution(FunctionResultPayload(call.id, call.name, resultJson), needsScreenshot)
    }

    private suspend fun awaitUserConfirmation(confirmation: PendingConfirmation): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pendingDecision = deferred
        _state.update {
            it.copy(
                runState = AgentRunState.WAITING_CONFIRMATION,
                statusText = confirmation.title,
                pendingConfirmation = confirmation
            )
        }
        return try {
            deferred.await()
        } finally {
            pendingDecision = null
            _state.update { it.copy(pendingConfirmation = null) }
        }
    }

    private suspend fun captureCleanScreenshot(
        service: SkyPilotAccessibilityService,
        maxDimension: Int,
        jpegQuality: Int,
        asPng: Boolean = true
    ): Result<String> {
        setOverlaysVisibleForCapture?.invoke(false)
        delay(85L)
        return try {
            service.captureScreenshotBase64(maxDimension, jpegQuality, asPng)
        } finally {
            setOverlaysVisibleForCapture?.invoke(true)
        }
    }

    private fun showIndicator(indicator: TouchIndicator) {
        _activeIndicator.value = indicator
        scope.launch {
            delay(650L)
            if (_activeIndicator.value?.id == indicator.id) {
                _activeIndicator.value = null
            }
        }
    }

    private fun setError(message: String) {
        _state.update {
            it.copy(
                runState = AgentRunState.ERROR,
                statusText = message,
                pendingConfirmation = null
            )
        }
        appendLog(step = _state.value.currentStep, kind = LogKind.ERROR, title = "Error", detail = message)
    }

    private fun appendLog(
        step: Int,
        kind: LogKind,
        title: String,
        detail: String = "",
        latencyMs: Long? = null,
        tokens: Int? = null
    ) {
        val safeTitle = LogSanitizer.sanitize(title)
        val safeDetail = LogSanitizer.sanitize(detail)
        val line = "[${kind.name}][s$step] $safeTitle${if (safeDetail.isNotBlank()) ": $safeDetail" else ""}"
        if (kind == LogKind.ERROR) {
            Log.e(TAG, line)
        } else {
            Log.d(TAG, line)
        }
        _state.update { current ->
            val updated = (current.logs + LogEntry(
                stepIndex = step,
                kind = kind,
                title = safeTitle,
                detail = safeDetail,
                latencyMs = latencyMs,
                tokens = tokens
            )).takeLast(200)
            current.copy(logs = updated)
        }
    }
}
