package com.skypilot.agent.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FlightTakeoff
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.skypilot.agent.data.AgentMode
import com.skypilot.agent.data.AgentRunState
import com.skypilot.agent.data.AgentSettings
import com.skypilot.agent.data.AgentUiSnapshot
import com.skypilot.agent.data.LIVE_VOICES
import com.skypilot.agent.data.LiveSessionState
import com.skypilot.agent.data.LogEntry
import com.skypilot.agent.data.LogKind
import com.skypilot.agent.data.SUPPORTED_MODELS
import com.skypilot.agent.data.SettingsRepository
import com.skypilot.agent.gemini.GeminiApiClient
import com.skypilot.agent.gemini.KeyCheckResult
import com.skypilot.agent.overlay.AgentController
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SkyPilotApp(
    repository: SettingsRepository,
    refreshTick: Int,
    hasOverlayPermission: () -> Boolean,
    hasMicPermission: () -> Boolean,
    hasNotificationPermission: () -> Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onStartOverlay: () -> Unit,
    onStopOverlay: () -> Unit,
    onOpenAiStudio: () -> Unit
) {
    val settings by repository.settings.collectAsState()
    val snapshot by AgentController.state.collectAsState()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val overlayOk = remember(refreshTick) { hasOverlayPermission() }
    val micOk = remember(refreshTick) { hasMicPermission() }
    val notifOk = remember(refreshTick) { hasNotificationPermission() }

    Scaffold(
        containerColor = SkyColors.Bg,
        bottomBar = {
            NavigationBar(
                containerColor = SkyColors.Surface,
                tonalElevation = 0.dp
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.FlightTakeoff, contentDescription = "Pilot") },
                    label = { Text("Pilot") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.History, contentDescription = "Activity") },
                    label = { Text("Activity") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> PilotTab(
                    settings = settings,
                    snapshot = snapshot,
                    overlayOk = overlayOk,
                    micOk = micOk,
                    notifOk = notifOk,
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onOpenOverlaySettings = onOpenOverlaySettings,
                    onRequestMicPermission = onRequestMicPermission,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onGoToSettings = { selectedTab = 2 },
                    onGoToLogs = { selectedTab = 1 },
                    onStartOverlay = onStartOverlay,
                    onStopOverlay = onStopOverlay
                )

                1 -> ActivityTab(
                    snapshot = snapshot,
                    overlayOk = overlayOk,
                    micOk = micOk,
                    notifOk = notifOk,
                    onClearLogs = { AgentController.clearLogs() }
                )

                2 -> SettingsTab(
                    settings = settings,
                    repository = repository,
                    onOpenAiStudio = onOpenAiStudio
                )
            }
        }
    }
}

@Composable
private fun PilotTab(
    settings: AgentSettings,
    snapshot: AgentUiSnapshot,
    overlayOk: Boolean,
    micOk: Boolean,
    notifOk: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onGoToSettings: () -> Unit,
    onGoToLogs: () -> Unit,
    onStartOverlay: () -> Unit,
    onStopOverlay: () -> Unit
) {
    val context = LocalContext.current
    var promptText by rememberSaveable { mutableStateOf("") }
    val readyToRun = settings.hasApiKey && snapshot.accessibilityConnected && overlayOk
    val isRunning = snapshot.runState in setOf(
        AgentRunState.CAPTURING,
        AgentRunState.THINKING,
        AgentRunState.ACTING,
        AgentRunState.WAITING_CONFIRMATION
    )
    val hasError = snapshot.runState == AgentRunState.ERROR || snapshot.liveState == LiveSessionState.ERROR

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            HeroBanner(
                modelId = settings.modelId,
                isRunning = isRunning,
                statusText = snapshot.statusText,
                tokens = snapshot.totalTokens
            )
        }

        if (hasError) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFF3B1219),
                    border = BorderStroke(1.dp, SkyColors.Red)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = Color(0xFFFCA5A5),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = snapshot.statusText,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFFEE2E2)
                        )
                        TextButton(onClick = onGoToLogs) {
                            Text("Logs", color = Color(0xFFFCA5A5), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        item {
            ModeSelectorCard(
                selectedMode = snapshot.mode,
                onSelectMode = { AgentController.setMode(it) }
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        when {
                            !settings.hasApiKey -> onGoToSettings()
                            !overlayOk -> onOpenOverlaySettings()
                            !snapshot.accessibilityConnected -> onOpenAccessibilitySettings()
                            snapshot.overlayRunning -> onStopOverlay()
                            else -> onStartOverlay()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (snapshot.overlayRunning) SkyColors.SurfaceElevated else SkyColors.Sky,
                        contentColor = if (snapshot.overlayRunning) SkyColors.TextPrimary else Color(0xFF06101E)
                    )
                ) {
                    Icon(
                        imageVector = if (snapshot.overlayRunning) Icons.Rounded.Close else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            snapshot.overlayRunning -> "Hide Floating HUD"
                            readyToRun -> "Launch Floating HUD"
                            !settings.hasApiKey -> "Add API Key"
                            !overlayOk -> "Allow Overlay"
                            else -> "Enable Accessibility"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }

                if (isRunning) {
                    Button(
                        onClick = { AgentController.stopTask("Stopped from app") },
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SkyColors.Red,
                            contentColor = Color.White
                        )
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = "Stop")
                        Spacer(Modifier.width(6.dp))
                        Text("Stop", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            LiveVoiceCard(
                snapshot = snapshot,
                settings = settings,
                hasMicPermission = micOk,
                onRequestMic = onRequestMicPermission,
                onStartLive = {
                    if (readyToRun && !snapshot.overlayRunning) onStartOverlay()
                    AgentController.startLiveSession(context)
                },
                onStopLive = { AgentController.stopLiveSession() },
                onToggleMute = { AgentController.toggleLiveMute() },
                onGoToSettings = onGoToSettings
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SkyColors.Surface),
                border = BorderStroke(1.dp, SkyColors.Border),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Quick Task",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedTextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("e.g., Open Settings and turn on Dark theme") },
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SkyColors.Sky,
                            unfocusedBorderColor = SkyColors.Border,
                            focusedContainerColor = SkyColors.Bg,
                            unfocusedContainerColor = SkyColors.Bg
                        ),
                        maxLines = 3
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                if (readyToRun && !snapshot.overlayRunning) onStartOverlay()
                                AgentController.startTask(context, promptText)
                            },
                            enabled = readyToRun && promptText.isNotBlank() && !isRunning,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Run with ${snapshot.mode.label}")
                        }
                    }

                    val examples = listOf(
                        "Open Calculator and compute 18% tip on 84",
                        "Open Settings and check battery level",
                        "Guide me to toggle Airplane mode"
                    )
                    examples.forEach { sample ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { promptText = sample },
                            shape = RoundedCornerShape(10.dp),
                            color = SkyColors.SurfaceElevated
                        ) {
                            Text(
                                text = sample,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = SkyColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SkyColors.Surface),
                border = BorderStroke(1.dp, SkyColors.Border),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Device Readiness",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    ReadinessRow(
                        icon = Icons.Rounded.Key,
                        title = "Gemini API Key (BYOK)",
                        subtitle = if (settings.hasApiKey) "Stored encrypted on-device" else "Required — zero developer servers",
                        ready = settings.hasApiKey,
                        actionLabel = if (settings.hasApiKey) "Edit" else "Add",
                        onAction = onGoToSettings
                    )
                    ReadinessRow(
                        icon = Icons.Rounded.TouchApp,
                        title = "Accessibility Service",
                        subtitle = if (snapshot.accessibilityConnected) "Connected for screenshots & gestures" else "Enable SkyPilot Screen Agent",
                        ready = snapshot.accessibilityConnected,
                        actionLabel = if (snapshot.accessibilityConnected) "Manage" else "Enable",
                        onAction = onOpenAccessibilitySettings
                    )
                    ReadinessRow(
                        icon = Icons.Rounded.Layers,
                        title = "Display Over Other Apps",
                        subtitle = if (overlayOk) "Floating HUD & Guide notes enabled" else "Needed for floating Stop & HUD bar",
                        ready = overlayOk,
                        actionLabel = if (overlayOk) "Manage" else "Allow",
                        onAction = onOpenOverlaySettings
                    )
                    ReadinessRow(
                        icon = Icons.Rounded.Mic,
                        title = "Microphone (Voice)",
                        subtitle = if (micOk) "Ready for hands-free voice commands" else "Optional — speak tasks from the HUD",
                        ready = micOk,
                        actionLabel = if (micOk) "OK" else "Grant",
                        onAction = onRequestMicPermission
                    )
                    ReadinessRow(
                        icon = Icons.Rounded.Notifications,
                        title = "Notifications",
                        subtitle = if (notifOk) "Quick Stop button in notification shade" else "Recommended for Android 13+",
                        ready = notifOk,
                        actionLabel = if (notifOk) "OK" else "Grant",
                        onAction = onRequestNotificationPermission
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF0E2235),
                border = BorderStroke(1.dp, Color(0xFF1D4D73))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = SkyColors.SkyBright,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "Emergency kill switch: double-press Volume Down anytime while SkyPilot is running to cancel immediately.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SkyColors.TextPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroBanner(
    modelId: String,
    isRunning: Boolean,
    statusText: String,
    tokens: Int
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF0F2942), Color(0xFF0A1426))
                )
            )
            .padding(20.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (isRunning) SkyColors.Green else SkyColors.Sky)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "SKYPILOT",
                        style = MaterialTheme.typography.labelLarge,
                        color = SkyColors.SkyBright,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.6.sp
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0x2838BDF8)
                ) {
                    Text(
                        text = "$0 server • BYOK",
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SkyColors.SkyBright
                    )
                }
            }

            Text(
                "Android screen agent powered by your Gemini API key",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = SkyColors.TextPrimary
            )

            Text(
                text = if (isRunning) statusText else "Model: $modelId • Tokens this session: $tokens",
                style = MaterialTheme.typography.bodySmall,
                color = SkyColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ModeSelectorCard(
    selectedMode: AgentMode,
    onSelectMode: (AgentMode) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        AgentMode.entries.forEach { mode ->
            val active = mode == selectedMode
            Card(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelectMode(mode) },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (active) {
                        if (mode == AgentMode.ACT) Color(0xFF0C3452) else Color(0xFF221A44)
                    } else {
                        SkyColors.Surface
                    }
                ),
                border = BorderStroke(
                    width = if (active) 1.5.dp else 1.dp,
                    color = if (active) {
                        if (mode == AgentMode.ACT) SkyColors.Sky else SkyColors.Violet
                    } else {
                        SkyColors.Border
                    }
                )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "${mode.label} Mode",
                        fontWeight = FontWeight.Bold,
                        color = if (active) Color.White else SkyColors.TextPrimary
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = mode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = SkyColors.TextSecondary,
                        maxLines = 2
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadinessRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    ready: Boolean,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SkyColors.SurfaceElevated)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (ready) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (ready) SkyColors.Green else SkyColors.Amber,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = SkyColors.TextSecondary)
        }
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = onAction) {
            Text(actionLabel, color = SkyColors.SkyBright, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ActivityTab(
    snapshot: AgentUiSnapshot,
    overlayOk: Boolean,
    micOk: Boolean,
    notifOk: Boolean,
    onClearLogs: () -> Unit
) {
    val context = LocalContext.current
    val formatter = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.US) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Debug & Activity", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Tokens: ${snapshot.totalTokens} • ${snapshot.logs.size} events • API keys redacted",
                    style = MaterialTheme.typography.bodySmall,
                    color = SkyColors.TextSecondary
                )
            }
            if (snapshot.logs.isNotEmpty()) {
                IconButton(onClick = onClearLogs) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear logs", tint = SkyColors.TextSecondary)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = {
                    AgentController.runDiagnostics(context, overlayOk, micOk, notifOk)
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Run Diagnostics", maxLines = 1)
            }
            OutlinedButton(
                onClick = {
                    val report = AgentController.exportDebugReport(context, overlayOk, micOk, notifOk)
                    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cb.setPrimaryClip(ClipData.newPlainText("SkyPilot Debug Log", report))
                    Toast.makeText(context, "Debug log copied", Toast.LENGTH_SHORT).show()
                },
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy log", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Copy")
            }
            OutlinedButton(
                onClick = {
                    val report = AgentController.exportDebugReport(context, overlayOk, micOk, notifOk)
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "SkyPilot Debug Report")
                        putExtra(Intent.EXTRA_TEXT, report)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share SkyPilot debug log"))
                },
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Rounded.Share, contentDescription = "Share log", modifier = Modifier.size(16.dp))
            }
        }

        Spacer(Modifier.height(12.dp))

        if (snapshot.logs.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No logs yet. Tap Run Diagnostics to test Accessibility, screenshot capture, and Gemini API.",
                    color = SkyColors.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(snapshot.logs.asReversed(), key = { it.id }) { entry ->
                    LogItemCard(entry, formatter)
                }
            }
        }
    }
}

@Composable
private fun LogItemCard(entry: LogEntry, formatter: SimpleDateFormat) {
    val accent = when (entry.kind) {
        LogKind.USER -> SkyColors.Sky
        LogKind.ACTION -> SkyColors.Green
        LogKind.GUIDE -> SkyColors.Violet
        LogKind.LIVE -> Color(0xFFC084FC)
        LogKind.SAFETY -> SkyColors.Amber
        LogKind.ERROR -> SkyColors.Red
        LogKind.MODEL -> Color(0xFF60A5FA)
        LogKind.SYSTEM -> SkyColors.TextSecondary
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = SkyColors.Surface),
        border = BorderStroke(1.dp, SkyColors.Border),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (entry.stepIndex > 0) "Step ${entry.stepIndex} • ${entry.title}" else entry.title,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = formatter.format(Date(entry.timestampMs)),
                    fontSize = 11.sp,
                    color = SkyColors.TextSecondary,
                    fontFamily = FontFamily.Monospace
                )
            }
            if (entry.detail.isNotBlank()) {
                Text(
                    text = entry.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = SkyColors.TextPrimary
                )
            }
            if (entry.latencyMs != null || entry.tokens != null) {
                Text(
                    text = listOfNotNull(
                        entry.latencyMs?.let { "${it}ms" },
                        entry.tokens?.let { "$it tokens" }
                    ).joinToString(" • "),
                    fontSize = 11.sp,
                    color = SkyColors.TextSecondary
                )
            }
        }
    }
}

@Composable
private fun SettingsTab(
    settings: AgentSettings,
    repository: SettingsRepository,
    onOpenAiStudio: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val apiClient = remember { GeminiApiClient() }

    var keyInput by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var keyStatus by remember { mutableStateOf<KeyCheckResult?>(null) }

    var instructionsInput by remember(settings.customInstructions) { mutableStateOf(settings.customInstructions) }
    var blockedInput by remember(settings.blockedPackages) {
        mutableStateOf(settings.blockedPackages.joinToString(", "))
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                "Everything runs locally on your phone and calls the Gemini API directly with your key.",
                style = MaterialTheme.typography.bodySmall,
                color = SkyColors.TextSecondary
            )
        }

        // BYOK API Key card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SkyColors.Surface),
                border = BorderStroke(1.dp, SkyColors.Border),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Gemini API Key", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = onOpenAiStudio) {
                            Text("Get key", color = SkyColors.SkyBright)
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp), tint = SkyColors.SkyBright)
                        }
                    }

                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = {
                            keyInput = it
                            keyStatus = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("AIza… (stored in Android Keystore)") },
                        singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Toggle visibility"
                                )
                            }
                        },
                        shape = RoundedCornerShape(14.dp)
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                repository.updateApiKey(keyInput)
                                keyStatus = null
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Save Key")
                        }
                        OutlinedButton(
                            onClick = {
                                repository.updateApiKey(keyInput)
                                testing = true
                                keyStatus = null
                                scope.launch {
                                    keyStatus = apiClient.verifyApiKey(keyInput)
                                    testing = false
                                }
                            },
                            enabled = !testing && keyInput.isNotBlank(),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (testing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Test Key")
                            }
                        }
                    }

                    if (settings.hasApiKey) {
                        TextButton(
                            onClick = {
                                repository.clearApiKey()
                                keyInput = ""
                                keyStatus = null
                            }
                        ) {
                            Text("Remove stored key", color = SkyColors.Red)
                        }
                    }

                    keyStatus?.let { result ->
                        val ok = result is KeyCheckResult.Valid
                        val msg = when (result) {
                            is KeyCheckResult.Valid -> result.message
                            is KeyCheckResult.Invalid -> result.error
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (ok) Color(0xFF0E2B1B) else Color(0xFF331419)
                        ) {
                            Text(
                                text = msg,
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (ok) SkyColors.Green else Color(0xFFFCA5A5)
                            )
                        }
                    }
                }
            }
        }

        // Model selection card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SkyColors.Surface),
                border = BorderStroke(1.dp, SkyColors.Border),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Model", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    SUPPORTED_MODELS.forEach { option ->
                        val selected = option.id == settings.modelId
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { repository.updateModel(option.id) },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) Color(0xFF0C3452) else SkyColors.SurfaceElevated,
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) SkyColors.Sky else Color.Transparent
                            )
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(option.displayName, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        option.tag,
                                        fontSize = 11.sp,
                                        color = if (selected) SkyColors.SkyBright else SkyColors.TextSecondary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    "${option.id} — ${option.description}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = SkyColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Performance & token cost tuning
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SkyColors.Surface),
                border = BorderStroke(1.dp, SkyColors.Border),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Speed & Token Controls", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)

                    Text("Max steps per task: ${settings.maxSteps}", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = settings.maxSteps.toFloat(),
                        onValueChange = { repository.updateMaxSteps(it.roundToInt()) },
                        valueRange = 5f..30f
                    )

                    Text("Screenshot max size: ${settings.maxImageDimension}px", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = settings.maxImageDimension.toFloat(),
                        onValueChange = { repository.updateMaxImageDimension((it / 80f).roundToInt() * 80) },
                        valueRange = 720f..1920f
                    )

                    Text("JPEG quality (Live video): ${settings.jpegQuality}%", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = settings.jpegQuality.toFloat(),
                        onValueChange = { repository.updateJpegQuality(it.roundToInt()) },
                        valueRange = 45f..95f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Hybrid UI Tree + Screenshot", style = MaterialTheme.typography.bodyMedium)
                            Text("Sends clickable node bounds alongside PNG for sharper taps", style = MaterialTheme.typography.bodySmall, color = SkyColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.includeUiTree,
                            onCheckedChange = { repository.updateIncludeUiTree(it) }
                        )
                    }
                }
            }
        }

        // Safety & custom instructions
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SkyColors.Surface),
                border = BorderStroke(1.dp, SkyColors.Border),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Safety & Instructions", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Prompt injection detection", style = MaterialTheme.typography.bodyMedium)
                            Text("Checks screenshots for hidden instructions", style = MaterialTheme.typography.bodySmall, color = SkyColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.enablePromptInjectionDetection,
                            onCheckedChange = { repository.updatePromptInjectionDetection(it) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Confirm sensitive actions", style = MaterialTheme.typography.bodyMedium)
                            Text("Pause before delete, pay, send, or uninstall", style = MaterialTheme.typography.bodySmall, color = SkyColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.confirmSensitiveActions,
                            onCheckedChange = { repository.updateConfirmSensitiveActions(it) }
                        )
                    }

                    OutlinedTextField(
                        value = instructionsInput,
                        onValueChange = {
                            instructionsInput = it
                            repository.updateCustomInstructions(it)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Custom instructions") },
                        placeholder = { Text("e.g., Always ask before sending WhatsApp messages") },
                        minLines = 2,
                        shape = RoundedCornerShape(12.dp)
                    )

                    OutlinedTextField(
                        value = blockedInput,
                        onValueChange = {
                            blockedInput = it
                            repository.updateBlockedPackages(it.split(",").toSet())
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Blocked app packages / keywords") },
                        placeholder = { Text("e.g., bank, authenticator, wallet") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            }
        }

        // Gemini Live Voice Streaming settings
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = SkyColors.Surface),
                border = BorderStroke(1.dp, Color(0xFF4C1D95)),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Gemini Live Voice (gemini-4-live)",
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color(0xFFD8B4FE)
                    )
                    Text(
                        "Real-time bidirectional voice + live screen streaming over WebSockets with instant barge-in.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SkyColors.TextSecondary
                    )

                    Text("Voice", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    LIVE_VOICES.forEach { (voiceName, desc) ->
                        val selected = settings.liveVoiceName == voiceName
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { repository.updateLiveVoiceName(voiceName) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) Color(0xFF2E1065) else SkyColors.SurfaceElevated,
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) SkyColors.Violet else Color.Transparent
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(voiceName, fontWeight = FontWeight.SemiBold)
                                Text(desc, style = MaterialTheme.typography.bodySmall, color = SkyColors.TextSecondary)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Stream screen frames", style = MaterialTheme.typography.bodyMedium)
                            Text("Send periodic screenshots while talking", style = MaterialTheme.typography.bodySmall, color = SkyColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.liveShareScreen,
                            onCheckedChange = { repository.updateLiveShareScreen(it) }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Proactive visual responses", style = MaterialTheme.typography.bodyMedium)
                            Text("Let Gemini speak when screen changes", style = MaterialTheme.typography.bodySmall, color = SkyColors.TextSecondary)
                        }
                        Switch(
                            checked = settings.liveProactiveVideo,
                            onCheckedChange = { repository.updateLiveProactiveVideo(it) }
                        )
                    }

                    Text(
                        "Screen frame interval: every ${settings.liveScreenIntervalSec}s",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = settings.liveScreenIntervalSec.toFloat(),
                        onValueChange = { repository.updateLiveScreenIntervalSec(it.roundToInt()) },
                        valueRange = 1f..5f
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveVoiceCard(
    snapshot: AgentUiSnapshot,
    settings: AgentSettings,
    hasMicPermission: Boolean,
    onRequestMic: () -> Unit,
    onStartLive: () -> Unit,
    onStopLive: () -> Unit,
    onToggleMute: () -> Unit,
    onGoToSettings: () -> Unit
) {
    val liveActive = snapshot.liveState == LiveSessionState.ACTIVE
    val liveConnecting = snapshot.liveState == LiveSessionState.CONNECTING

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (liveActive) Color(0xFF1F1238) else SkyColors.Surface
        ),
        border = BorderStroke(
            width = if (liveActive) 1.5.dp else 1.dp,
            color = if (liveActive) SkyColors.Violet else SkyColors.Border
        ),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = if (liveActive) Color(0xFFC084FC) else SkyColors.Violet,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Gemini Live Voice",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = when (snapshot.liveState) {
                        LiveSessionState.ACTIVE -> "LIVE"
                        LiveSessionState.CONNECTING -> "Connecting…"
                        LiveSessionState.RECONNECTING -> "Reconnecting…"
                        LiveSessionState.ERROR -> "Error"
                        LiveSessionState.OFF -> settings.liveVoiceName
                    },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (liveActive) Color(0xFFD8B4FE) else SkyColors.TextSecondary
                )
            }

            Text(
                text = when {
                    liveActive -> "Streaming 16 kHz mic + 24 kHz voice (interrupt anytime). ${if (settings.liveShareScreen) "Screen sharing on." else "Audio only."}"
                    liveConnecting -> "Opening WebSocket to gemini-4-live…"
                    else -> "Talk naturally hands-free while Gemini sees your screen and triggers Act or Guide tasks."
                },
                style = MaterialTheme.typography.bodySmall,
                color = SkyColors.TextSecondary
            )

            if (liveActive && (snapshot.liveUserTranscript.isNotBlank() || snapshot.liveModelTranscript.isNotBlank())) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0x33000000)
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (snapshot.liveUserTranscript.isNotBlank()) {
                            Text("You: ${snapshot.liveUserTranscript}", style = MaterialTheme.typography.bodySmall, color = SkyColors.SkyBright)
                        }
                        if (snapshot.liveModelTranscript.isNotBlank()) {
                            Text("Gemini: ${snapshot.liveModelTranscript}", style = MaterialTheme.typography.bodySmall, color = SkyColors.TextPrimary)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        when {
                            !settings.hasApiKey -> onGoToSettings()
                            !hasMicPermission -> onRequestMic()
                            liveActive || liveConnecting -> onStopLive()
                            else -> onStartLive()
                        }
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (liveActive || liveConnecting) SkyColors.Red else Color(0xFF7C3AED),
                        contentColor = Color.White
                    )
                ) {
                    Icon(
                        imageVector = if (liveActive || liveConnecting) Icons.Rounded.Stop else Icons.Rounded.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            !settings.hasApiKey -> "Add API Key"
                            !hasMicPermission -> "Grant Mic"
                            liveActive -> "End Live"
                            liveConnecting -> "Cancel"
                            else -> "Start Live Voice"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }

                if (liveActive) {
                    OutlinedButton(
                        onClick = onToggleMute,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = if (snapshot.liveMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                            contentDescription = if (snapshot.liveMuted) "Unmute" else "Mute",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (snapshot.liveMuted) "Unmute" else "Mute")
                    }
                }
            }
        }
    }
}
