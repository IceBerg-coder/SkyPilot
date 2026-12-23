package com.skypilot.agent.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.skypilot.agent.overlay.AgentController
import com.skypilot.agent.util.AppMatcher
import com.skypilot.agent.util.CoordinateScaler
import com.skypilot.agent.util.LaunchableApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

class SkyPilotAccessibilityService : AccessibilityService() {

    private var lastVolumeDownAtMs = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
        val (w, h) = getScreenSize()
        Log.d(TAG, "ACC onServiceConnected screen=${w}x${h}")
        AgentController.setAccessibilityConnected(true)
        AgentController.recordDebug("ACC", "Service connected (${w}x${h})")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank() && pkg != packageName && pkg != currentPackageName) {
            currentPackageName = pkg
            Log.d(TAG, "ACC active package=$pkg")
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "ACC onInterrupt")
        AgentController.recordDebug("ACC", "Accessibility interrupted")
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        // Hardware kill switch: double-press Volume Down while agent is actively running
        if (event != null &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN &&
            event.repeatCount == 0 &&
            AgentController.isActivelyRunning()
        ) {
            val now = System.currentTimeMillis()
            if (now - lastVolumeDownAtMs in 80..650L) {
                lastVolumeDownAtMs = 0L
                AgentController.stopTask("Stopped via double-press Volume Down")
                return true
            }
            lastVolumeDownAtMs = now
        }
        return false
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        _isConnected.value = false
        Log.d(TAG, "ACC onUnbind")
        AgentController.setAccessibilityConnected(false)
        AgentController.recordDebug("ACC", "Service unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        _isConnected.value = false
        Log.d(TAG, "ACC onDestroy")
        AgentController.setAccessibilityConnected(false)
        super.onDestroy()
    }

    fun getScreenSize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = wm.maximumWindowMetrics.bounds
        return bounds.width() to bounds.height()
    }

    suspend fun captureScreenshotBase64(
        maxDimension: Int,
        jpegQuality: Int,
        asPng: Boolean = true
    ): Result<String> = suspendCancellableCoroutine { cont ->
        val startMs = System.currentTimeMillis()
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val result = runCatching {
                            val buffer = screenshot.hardwareBuffer
                            val rawW: Int
                            val rawH: Int
                            val rawBitmap = try {
                                val hw = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                    ?: throw IllegalStateException("Could not wrap screenshot hardware buffer")
                                try {
                                    hw.copy(Bitmap.Config.ARGB_8888, false)
                                        ?: throw IllegalStateException("Could not copy screenshot bitmap")
                                } finally {
                                    hw.recycle()
                                }
                            } finally {
                                buffer.close()
                            }

                            try {
                                rawW = rawBitmap.width
                                rawH = rawBitmap.height
                                val (targetW, targetH) = CoordinateScaler.computeScaledSize(
                                    rawW,
                                    rawH,
                                    maxDimension
                                )
                                val scaled = if (targetW != rawW || targetH != rawH) {
                                    Bitmap.createScaledBitmap(rawBitmap, targetW, targetH, true)
                                } else {
                                    rawBitmap
                                }
                                try {
                                    val out = ByteArrayOutputStream()
                                    if (asPng) {
                                        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                                    } else {
                                        scaled.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(45, 95), out)
                                    }
                                    val imgBytes = out.toByteArray()
                                    val b64 = Base64.encodeToString(imgBytes, Base64.NO_WRAP)
                                    val elapsed = System.currentTimeMillis() - startMs
                                    val fmt = if (asPng) "png" else "jpeg"
                                    Log.d(TAG, "SHOT OK $fmt ${rawW}x${rawH}->${targetW}x${targetH} bytes=${imgBytes.size} b64=${b64.length} (${elapsed}ms)")
                                    b64
                                } finally {
                                    if (scaled !== rawBitmap) scaled.recycle()
                                }
                            } finally {
                                rawBitmap.recycle()
                            }
                        }
                        if (result.isFailure) {
                            val ex = result.exceptionOrNull()
                            Log.e(TAG, "SHOT decode error: ${ex?.javaClass?.simpleName}: ${ex?.message}", ex)
                        }
                        if (cont.isActive) cont.resume(result)
                    }

                    override fun onFailure(errorCode: Int) {
                        val reason = when (errorCode) {
                            ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR -> "internal screenshot error"
                            ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "accessibility permission missing"
                            ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "screenshot rate limited"
                            ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY -> "invalid display"
                            ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> "window cannot be captured (possibly FLAG_SECURE)"
                            else -> "error code $errorCode"
                        }
                        val msg = "Screenshot failed (code $errorCode): $reason"
                        Log.e(TAG, "SHOT $msg")
                        if (cont.isActive) {
                            cont.resume(Result.failure(IllegalStateException(msg)))
                        }
                    }
                }
            )
        }.onFailure { ex ->
            val msg = "takeScreenshot threw ${ex.javaClass.simpleName}: ${ex.message}"
            Log.e(TAG, "SHOT $msg", ex)
            if (cont.isActive) cont.resume(Result.failure(IllegalStateException(msg, ex)))
        }
    }

    fun extractUiTree(): com.skypilot.agent.util.UiTreeSnapshot {
        val (w, h) = getScreenSize()
        return runCatching {
            AccessibilityNodeExtractor.extract(
                root = rootInActiveWindow,
                fallbackPackage = currentPackageName,
                screenWidth = w,
                screenHeight = h
            )
        }.getOrElse { ex ->
            Log.w(TAG, "UI tree extract failed: ${ex.message}")
            com.skypilot.agent.util.UiTreeSnapshot(currentPackageName, w, h, emptyList(), 0)
        }
    }

    suspend fun performTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val ok = dispatchGestureSuspend("tap($x,$y)", GestureDescription.Builder().addStroke(stroke).build())
        if (ok) return true
        // Fallback for OEM dialogs/screens where dispatchGesture is rejected
        val nodeClicked = runCatching {
            AccessibilityNodeExtractor.performNodeClickAt(rootInActiveWindow, x, y)
        }.getOrDefault(false)
        if (nodeClicked) {
            Log.d(TAG, "ACC fallback ACTION_CLICK succeeded at ($x,$y)")
        }
        return nodeClicked
    }

    suspend fun performLongPress(x: Float, y: Float, durationMs: Long): Boolean {
        val safeDuration = durationMs.coerceIn(450L, 4000L)
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
        return dispatchGestureSuspend("longPress($x,$y,${safeDuration}ms)", GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performDrag(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long = 350L
    ): Boolean {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(150L, 1200L))
        return dispatchGestureSuspend(
            "drag($startX,$startY->$endX,$endY)",
            GestureDescription.Builder().addStroke(stroke).build()
        )
    }

    fun typeText(text: String, pressEnter: Boolean): Pair<Boolean, String> {
        val root = rootInActiveWindow ?: return false to "No active window found to type into."
        val target = findFocusedEditable(root) ?: findFirstEditable(root)
            ?: return false to "No editable text field found. Tap a text field first."

        var ok = target.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
        )

        if (!ok) {
            // Fallback via clipboard paste for custom editors
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("SkyPilot", text))
            target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            ok = target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }

        if (ok && pressEnter) {
            target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }

        return if (ok) {
            true to "Typed text${if (pressEnter) " and pressed Enter" else ""}."
        } else {
            false to "Target field rejected text input."
        }
    }

    fun pressKey(rawKey: String): Pair<Boolean, String> {
        return when (rawKey.trim().uppercase()) {
            "BACK", "ESCAPE", "ESC" -> performBack() to "Pressed Back"
            "HOME" -> performGlobalAction(GLOBAL_ACTION_HOME) to "Pressed Home"
            "RECENTS", "APP_SWITCH", "OVERVIEW" ->
                performGlobalAction(GLOBAL_ACTION_RECENTS) to "Opened Recents"
            "NOTIFICATIONS" ->
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) to "Opened Notifications"
            "QUICK_SETTINGS" ->
                performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) to "Opened Quick Settings"
            "ENTER", "RETURN", "SEARCH" -> {
                val root = rootInActiveWindow
                val target = root?.let { findFocusedEditable(it) ?: findFirstEditable(it) }
                val sent = target?.performAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
                ) == true
                sent to if (sent) "Pressed Enter" else "No focused field for Enter"
            }
            "BACKSPACE", "DELETE" -> {
                val root = rootInActiveWindow
                val target = root?.let { findFocusedEditable(it) }
                val existing = target?.text?.toString().orEmpty()
                if (target != null && existing.isNotEmpty()) {
                    val trimmed = existing.dropLast(1)
                    val ok = target.performAction(
                        AccessibilityNodeInfo.ACTION_SET_TEXT,
                        Bundle().apply {
                            putCharSequence(
                                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                trimmed
                            )
                        }
                    )
                    ok to if (ok) "Pressed Backspace" else "Could not edit field"
                } else {
                    false to "Nothing to delete"
                }
            }
            else -> false to "Unsupported key: $rawKey"
        }
    }

    fun performBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun listLaunchableApps(limit: Int = 80): List<LaunchableApp> {
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val pm = packageManager
        val resolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }

        return resolves
            .asSequence()
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) return@mapNotNull null
                LaunchableApp(label = label, packageName = pkg)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .take(limit)
            .toList()
    }

    fun launchApp(appNameOrPackage: String): Pair<Boolean, String> {
        val apps = listLaunchableApps(limit = 200)
        val match = AppMatcher.findBestMatch(appNameOrPackage, apps)
            ?: return false to "Could not find an installed app matching '$appNameOrPackage'."

        val launchIntent = packageManager.getLaunchIntentForPackage(match.packageName)
            ?: return false to "App '${match.label}' (${match.packageName}) cannot be launched."

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launchIntent)
        return true to "Opened ${match.label} (${match.packageName})"
    }

    private fun findFocusedEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findFocusedEditable(child)?.let { return it }
        }
        return null
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findFirstEditable(child)?.let { return it }
        }
        return null
    }

    private suspend fun dispatchGestureSuspend(label: String, gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        Log.d(TAG, "ACC gesture completed: $label")
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        Log.w(TAG, "ACC gesture cancelled: $label")
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched) {
                Log.e(TAG, "ACC dispatchGesture returned FALSE: $label")
                if (cont.isActive) cont.resume(false)
            }
        }

    companion object {
        private const val TAG = "SkyPilot"

        @Volatile
        var instance: SkyPilotAccessibilityService? = null
            private set

        @Volatile
        var currentPackageName: String = ""
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    }
}
