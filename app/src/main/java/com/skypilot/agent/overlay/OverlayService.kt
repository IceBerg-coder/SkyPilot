package com.skypilot.agent.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.skypilot.agent.R
import com.skypilot.agent.data.AgentMode
import com.skypilot.agent.data.AgentRunState
import com.skypilot.agent.data.AgentUiSnapshot
import com.skypilot.agent.data.LiveSessionState
import com.skypilot.agent.data.PendingConfirmation
import com.skypilot.agent.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

class OverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager

    private var hudRoot: LinearLayout? = null
    private lateinit var hudParams: WindowManager.LayoutParams

    private var collapsedRow: LinearLayout? = null
    private var expandedPanel: LinearLayout? = null
    private var statusDot: View? = null
    private var pillLabel: TextView? = null
    private var statusTextView: TextView? = null
    private var stepBadgeView: TextView? = null
    private var modeChipView: TextView? = null
    private var inputEdit: EditText? = null
    private var micButton: Button? = null
    private var liveButton: Button? = null
    private var muteButton: Button? = null
    private var stopButton: Button? = null
    private var clearNotesButton: Button? = null

    private var touchView: TouchIndicatorView? = null
    private var guideView: GuideOverlayView? = null
    private var confirmCard: LinearLayout? = null
    private var confirmTitle: TextView? = null
    private var confirmBody: TextView? = null
    private var confirmApproveBtn: Button? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var isExpanded = false
    private var isInputFocused = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        runCatching { startForegroundCompat() }.onFailure { ex ->
            AgentController.recordDebug("HUD", "startForeground failed: ${ex.javaClass.simpleName}: ${ex.message}")
            stopSelf()
            return
        }

        runCatching {
            setupVisualOverlays()
            setupHudOverlay()
            setupConfirmOverlay()
        }.onFailure { ex ->
            AgentController.recordDebug("HUD", "addView failed: ${ex.javaClass.simpleName}: ${ex.message}")
            stopSelf()
            return
        }

        AgentController.setOverlayRunning(true)
        AgentController.recordDebug("HUD", "Floating overlay started")
        AgentController.setOverlaysVisibleForCapture = { visible ->
            val v = if (visible) View.VISIBLE else View.INVISIBLE
            hudRoot?.visibility = v
            guideView?.visibility = v
            touchView?.visibility = v
        }

        scope.launch {
            AgentController.state.collectLatest { snapshot ->
                renderSnapshot(snapshot)
            }
        }
        scope.launch {
            AgentController.activeIndicator.collectLatest { indicator ->
                touchView?.indicator = indicator
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_TASK -> AgentController.stopTask("Stopped from notification")
            ACTION_CLOSE_OVERLAY -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        AgentController.stopLiveSession("Overlay closed")
        AgentController.setOverlaysVisibleForCapture = null
        AgentController.setOverlayRunning(false)
        destroySpeechRecognizer()
        scope.cancel()
        listOfNotNull(hudRoot, guideView, touchView, confirmCard).forEach { view ->
            runCatching { windowManager.removeView(view) }
        }
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val notification = buildNotification("Floating assistant ready")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMic = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            val fgsType = if (hasMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIFICATION_ID, notification, fgsType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun setupVisualOverlays() {
        val nonTouchParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        guideView = GuideOverlayView(this).also {
            windowManager.addView(it, nonTouchParams)
        }
        touchView = TouchIndicatorView(this).also {
            windowManager.addView(it, nonTouchParams)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupHudOverlay() {
        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }

        hudParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(96)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Collapsed draggable pill
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(14), dp(9))
            background = roundedBg("#E60B1324", "#38BDF8", dp(24).toFloat(), dp(1).toFloat())
        }

        statusDot = View(this).apply {
            background = circleBg("#38BDF8")
        }
        pill.addView(statusDot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(8) })

        pillLabel = TextView(this).apply {
            text = "SkyPilot"
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        pill.addView(pillLabel)

        // Expanded compact control bar
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg("#F20B1324", "#334155", dp(18).toFloat(), dp(1).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(312), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        // Header row inside expanded panel
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleText = TextView(this).apply {
            text = "SkyPilot"
            setTextColor(Color.parseColor("#7DD3FC"))
            textSize = 13f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(titleText)

        modeChipView = TextView(this).apply {
            text = "ACT"
            setTextColor(Color.parseColor("#0B1324"))
            textSize = 11f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = roundedBg("#38BDF8", "#38BDF8", dp(12).toFloat(), 0f)
            setOnClickListener {
                val next = if (AgentController.state.value.mode == AgentMode.ACT) AgentMode.GUIDE else AgentMode.ACT
                AgentController.setMode(next)
            }
        }
        header.addView(modeChipView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { rightMargin = dp(6) })

        stepBadgeView = TextView(this).apply {
            text = "0/15"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11f
            setPadding(dp(6), 0, dp(8), 0)
        }
        header.addView(stepBadgeView)

        val collapseBtn = TextView(this).apply {
            text = "—"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 15f
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setOnClickListener { setExpanded(false) }
        }
        header.addView(collapseBtn)

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 14f
            setPadding(dp(6), dp(2), dp(2), dp(2))
            setOnClickListener {
                AgentController.stopTask("Overlay closed")
                stopSelf()
            }
        }
        header.addView(closeBtn)
        panel.addView(header)

        // Status ticker
        statusTextView = TextView(this).apply {
            text = "Ask me to do something or guide you."
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 12f
            maxLines = 2
            setPadding(0, dp(6), 0, dp(8))
        }
        panel.addView(statusTextView)

        // Input row
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        inputEdit = EditText(this).apply {
            hint = "Tell SkyPilot what to do…"
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            textSize = 13f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedBg("#1E293B", "#334155", dp(12).toFloat(), dp(1).toFloat())
            setOnTouchListener { _, _ ->
                setOverlayFocusable(true)
                false
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    submitPrompt()
                    true
                } else {
                    false
                }
            }
        }
        inputRow.addView(inputEdit, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(6)
        })

        micButton = Button(this).apply {
            text = "Mic"
            isAllCaps = false
            textSize = 11f
            setTextColor(Color.WHITE)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = roundedBg("#1E3A5F", "#38BDF8", dp(12).toFloat(), dp(1).toFloat())
            setOnClickListener { startVoiceInput() }
        }
        inputRow.addView(micButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)
        ).apply { rightMargin = dp(6) })

        val goBtn = Button(this).apply {
            text = "Go"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.parseColor("#0B1324"))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(12), dp(4), dp(12), dp(4))
            background = roundedBg("#38BDF8", "#38BDF8", dp(12).toFloat(), 0f)
            setOnClickListener { submitPrompt() }
        }
        inputRow.addView(goBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)
        ))
        panel.addView(inputRow)

        // Live voice row
        val liveRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        liveButton = Button(this).apply {
            text = "Start Live Voice"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = roundedBg("#6D28D9", "#A78BFA", dp(10).toFloat(), dp(1).toFloat())
            setOnClickListener {
                val liveState = AgentController.state.value.liveState
                if (liveState == LiveSessionState.ACTIVE || liveState == LiveSessionState.CONNECTING) {
                    AgentController.stopLiveSession()
                } else {
                    AgentController.startLiveSession(this@OverlayService)
                }
            }
        }
        liveRow.addView(liveButton, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
            rightMargin = dp(6)
        })

        muteButton = Button(this).apply {
            text = "Mute"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            background = roundedBg("#334155", "#64748B", dp(10).toFloat(), 0f)
            visibility = View.GONE
            setOnClickListener { AgentController.toggleLiveMute() }
        }
        liveRow.addView(muteButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)))
        panel.addView(liveRow)

        // Action row (Stop + Clear notes)
        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        stopButton = Button(this).apply {
            text = "Stop Agent"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = roundedBg("#DC2626", "#F87171", dp(10).toFloat(), 0f)
            visibility = View.GONE
            setOnClickListener { AgentController.stopTask("Stopped by user") }
        }
        controlsRow.addView(stopButton, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
            rightMargin = dp(6)
        })

        clearNotesButton = Button(this).apply {
            text = "Clear Notes"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            background = roundedBg("#334155", "#64748B", dp(10).toFloat(), 0f)
            visibility = View.GONE
            setOnClickListener { AgentController.clearAnnotations() }
        }
        controlsRow.addView(clearNotesButton, LinearLayout.LayoutParams(0, dp(36), 1f))
        panel.addView(controlsRow)

        // Enable dragging on collapsed pill; tap toggles expand
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        pill.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = hudParams.x
                    startY = hudParams.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    hudParams.x = startX + dx
                    hudParams.y = startY + dy
                    windowManager.updateViewLayout(root, hudParams)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) setExpanded(true)
                    true
                }
                else -> false
            }
        }

        collapsedRow = pill
        expandedPanel = panel
        root.addView(pill)
        root.addView(panel)
        hudRoot = root
        windowManager.addView(root, hudParams)
    }

    private fun setupConfirmOverlay() {
        val dp = { v: Int -> TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt() }
        val params = WindowManager.LayoutParams(
            dp(320),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = roundedBg("#F5111827", "#F59E0B", dp(18).toFloat(), dp(2).toFloat())
        }

        confirmTitle = TextView(this).apply {
            text = "Confirm action"
            setTextColor(Color.parseColor("#FBBF24"))
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        card.addView(confirmTitle)

        confirmBody = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#F1F5F9"))
            textSize = 13f
            setPadding(0, dp(8), 0, dp(14))
        }
        card.addView(confirmBody)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val denyBtn = Button(this).apply {
            text = "Stop / Deny"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg("#374151", "#6B7280", dp(12).toFloat(), 0f)
            setOnClickListener { AgentController.denyPendingConfirmation() }
        }
        row.addView(denyBtn, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(8) })

        confirmApproveBtn = Button(this).apply {
            text = "Approve"
            isAllCaps = false
            setTextColor(Color.parseColor("#0B1324"))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = roundedBg("#F59E0B", "#FBBF24", dp(12).toFloat(), 0f)
            setOnClickListener { AgentController.approvePendingConfirmation() }
        }
        row.addView(confirmApproveBtn, LinearLayout.LayoutParams(0, dp(42), 1f))
        card.addView(row)

        confirmCard = card
        windowManager.addView(card, params)
    }

    private fun renderSnapshot(snapshot: AgentUiSnapshot) {
        guideView?.annotations = snapshot.annotations

        val running = snapshot.runState in setOf(
            AgentRunState.CAPTURING,
            AgentRunState.THINKING,
            AgentRunState.ACTING,
            AgentRunState.WAITING_CONFIRMATION
        )
        val liveActive = snapshot.liveState == LiveSessionState.ACTIVE
        val liveConnecting = snapshot.liveState == LiveSessionState.CONNECTING

        val dotColor = when {
            running -> "#22C55E"
            liveActive || liveConnecting -> "#A855F7"
            snapshot.runState == AgentRunState.WAITING_CONFIRMATION -> "#F59E0B"
            snapshot.runState == AgentRunState.LISTENING -> "#A855F7"
            snapshot.runState == AgentRunState.ERROR || snapshot.liveState == LiveSessionState.ERROR -> "#EF4444"
            else -> "#38BDF8"
        }
        statusDot?.background = circleBg(dotColor)
        pillLabel?.text = when {
            running -> "Step ${snapshot.currentStep} • Tap"
            liveActive -> if (snapshot.liveMuted) "LIVE (Muted)" else "LIVE • Tap"
            liveConnecting -> "LIVE…"
            else -> "SkyPilot"
        }
        statusTextView?.text = when {
            liveActive && snapshot.liveUserTranscript.isNotBlank() && !running ->
                "You: ${snapshot.liveUserTranscript}\n${snapshot.statusText}"
            else -> snapshot.statusText
        }
        stepBadgeView?.text = "${snapshot.currentStep}/${snapshot.maxSteps}"
        modeChipView?.text = snapshot.mode.label.uppercase()
        modeChipView?.background = roundedBg(
            if (snapshot.mode == AgentMode.ACT) "#38BDF8" else "#A78BFA",
            "#38BDF8",
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 12f, resources.displayMetrics),
            0f
        )

        val dp10 = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 10f, resources.displayMetrics)
        liveButton?.text = when {
            liveActive -> "End Live"
            liveConnecting -> "Connecting…"
            else -> "Start Live Voice"
        }
        liveButton?.background = if (liveActive || liveConnecting) {
            roundedBg("#9333EA", "#C084FC", dp10, 2f)
        } else {
            roundedBg("#6D28D9", "#A78BFA", dp10, 1f)
        }
        muteButton?.visibility = if (liveActive) View.VISIBLE else View.GONE
        muteButton?.text = if (snapshot.liveMuted) "Unmute" else "Mute"

        stopButton?.visibility = if (running) View.VISIBLE else View.GONE
        clearNotesButton?.visibility = if (snapshot.annotations.isNotEmpty()) View.VISIBLE else View.GONE
        micButton?.text = if (snapshot.runState == AgentRunState.LISTENING) "…" else "Mic"

        updateConfirmCard(snapshot.pendingConfirmation)
        updateNotification(snapshot.statusText)
    }

    private fun updateConfirmCard(pending: PendingConfirmation?) {
        val card = confirmCard ?: return
        if (pending == null) {
            card.visibility = View.GONE
        } else {
            confirmTitle?.text = pending.title
            confirmBody?.text = pending.explanation
            confirmApproveBtn?.text = if (pending.isYieldToUser) "Continue" else "Approve"
            card.visibility = View.VISIBLE
        }
    }

    private fun setExpanded(expand: Boolean) {
        isExpanded = expand
        collapsedRow?.visibility = if (expand) View.GONE else View.VISIBLE
        expandedPanel?.visibility = if (expand) View.VISIBLE else View.GONE
        if (!expand) {
            hideKeyboard()
            setOverlayFocusable(false)
        }
    }

    private fun setOverlayFocusable(focusable: Boolean) {
        if (isInputFocused == focusable) return
        isInputFocused = focusable
        hudParams.flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        hudRoot?.let { windowManager.updateViewLayout(it, hudParams) }
        if (focusable) {
            inputEdit?.requestFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(inputEdit, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        inputEdit?.windowToken?.let { imm.hideSoftInputFromWindow(it, 0) }
    }

    private fun submitPrompt() {
        val text = inputEdit?.text?.toString()?.trim().orEmpty()
        hideKeyboard()
        setOverlayFocusable(false)
        if (text.isNotEmpty()) {
            inputEdit?.setText("")
            if (AgentController.state.value.liveState == LiveSessionState.ACTIVE) {
                AgentController.sendLiveText(text)
            } else {
                AgentController.startTask(this, text)
            }
        }
    }

    private fun startVoiceInput() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusTextView?.text = "Speech recognition unavailable on this device."
            return
        }
        destroySpeechRecognizer()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                AgentController.setListening(true)
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                AgentController.setListening(false)
            }
            override fun onError(error: Int) {
                AgentController.setListening(false)
                statusTextView?.text = "Voice input canceled or mic permission needed."
            }
            override fun onResults(results: Bundle?) {
                AgentController.setListening(false)
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                if (!spoken.isNullOrEmpty()) {
                    inputEdit?.setText(spoken)
                    AgentController.startTask(this@OverlayService, spoken)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                if (!partial.isNullOrBlank()) {
                    statusTextView?.text = "\"$partial\""
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        recognizer.startListening(intent)
    }

    private fun destroySpeechRecognizer() {
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun updateNotification(statusText: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(statusText))
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).apply { action = ACTION_STOP_TASK },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val closeIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, OverlayService::class.java).apply { action = ACTION_CLOSE_OVERLAY },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pilot)
            .setContentTitle("SkyPilot Active")
            .setContentText(statusText.take(90))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stopIntent).build())
            .addAction(Notification.Action.Builder(null, "Close HUD", closeIntent).build())
            .build()
    }

    private fun roundedBg(fillHex: String, strokeHex: String, radiusPx: Float, strokePx: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.parseColor(fillHex))
            if (strokePx > 0f) setStroke(strokePx.toInt(), Color.parseColor(strokeHex))
        }

    private fun circleBg(fillHex: String): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fillHex))
        }

    companion object {
        const val CHANNEL_ID = "skypilot_overlay_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP_TASK = "com.skypilot.agent.ACTION_STOP_TASK"
        const val ACTION_CLOSE_OVERLAY = "com.skypilot.agent.ACTION_CLOSE_OVERLAY"

        fun start(context: Context) {
            val intent = Intent(context, OverlayService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
