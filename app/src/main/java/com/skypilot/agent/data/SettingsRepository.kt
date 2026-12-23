package com.skypilot.agent.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secretStore = KeystoreSecretStore(appContext)

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<AgentSettings> = _settings.asStateFlow()

    fun updateApiKey(key: String) {
        secretStore.saveApiKey(key)
        _settings.value = _settings.value.copy(apiKey = key.trim())
    }

    fun clearApiKey() {
        secretStore.clearApiKey()
        _settings.value = _settings.value.copy(apiKey = "")
    }

    fun updateModel(modelId: String) {
        prefs.edit().putString(KEY_MODEL_ID, modelId).apply()
        _settings.value = _settings.value.copy(modelId = modelId)
    }

    fun updateDefaultMode(mode: AgentMode) {
        prefs.edit().putString(KEY_DEFAULT_MODE, mode.name).apply()
        _settings.value = _settings.value.copy(defaultMode = mode)
    }

    fun updateMaxSteps(steps: Int) {
        val clamped = steps.coerceIn(3, 30)
        prefs.edit().putInt(KEY_MAX_STEPS, clamped).apply()
        _settings.value = _settings.value.copy(maxSteps = clamped)
    }

    fun updateMaxImageDimension(dimension: Int) {
        val clamped = dimension.coerceIn(720, 1920)
        prefs.edit().putInt(KEY_MAX_IMAGE_DIM, clamped).apply()
        _settings.value = _settings.value.copy(maxImageDimension = clamped)
    }

    fun updateJpegQuality(quality: Int) {
        val clamped = quality.coerceIn(45, 95)
        prefs.edit().putInt(KEY_JPEG_QUALITY, clamped).apply()
        _settings.value = _settings.value.copy(jpegQuality = clamped)
    }

    fun updatePromptInjectionDetection(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PROMPT_INJECTION, enabled).apply()
        _settings.value = _settings.value.copy(enablePromptInjectionDetection = enabled)
    }

    fun updateConfirmSensitiveActions(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CONFIRM_SENSITIVE, enabled).apply()
        _settings.value = _settings.value.copy(confirmSensitiveActions = enabled)
    }

    fun updateCustomInstructions(text: String) {
        prefs.edit().putString(KEY_CUSTOM_INSTRUCTIONS, text).apply()
        _settings.value = _settings.value.copy(customInstructions = text)
    }

    fun updateBlockedPackages(packages: Set<String>) {
        val normalized = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        prefs.edit().putStringSet(KEY_BLOCKED_PACKAGES, normalized).apply()
        _settings.value = _settings.value.copy(blockedPackages = normalized)
    }

    fun updateLiveVoiceName(voice: String) {
        prefs.edit().putString(KEY_LIVE_VOICE, voice).apply()
        _settings.value = _settings.value.copy(liveVoiceName = voice)
    }

    fun updateLiveShareScreen(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LIVE_SHARE_SCREEN, enabled).apply()
        _settings.value = _settings.value.copy(liveShareScreen = enabled)
    }

    fun updateLiveProactiveVideo(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LIVE_PROACTIVE_VIDEO, enabled).apply()
        _settings.value = _settings.value.copy(liveProactiveVideo = enabled)
    }

    fun updateLiveScreenIntervalSec(seconds: Int) {
        val clamped = seconds.coerceIn(1, 5)
        prefs.edit().putInt(KEY_LIVE_SCREEN_INTERVAL, clamped).apply()
        _settings.value = _settings.value.copy(liveScreenIntervalSec = clamped)
    }

    fun updateIncludeUiTree(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_INCLUDE_UI_TREE, enabled).apply()
        _settings.value = _settings.value.copy(includeUiTree = enabled)
    }

    private fun readSettings(): AgentSettings {
        val modeName = prefs.getString(KEY_DEFAULT_MODE, AgentMode.ACT.name)
        val mode = runCatching { AgentMode.valueOf(modeName ?: AgentMode.ACT.name) }
            .getOrDefault(AgentMode.ACT)
        return AgentSettings(
            apiKey = secretStore.loadApiKey(),
            modelId = prefs.getString(KEY_MODEL_ID, "gemini-4-hydrogen") ?: "gemini-4-hydrogen",
            defaultMode = mode,
            maxSteps = prefs.getInt(KEY_MAX_STEPS, 15).coerceIn(3, 30),
            maxImageDimension = prefs.getInt(KEY_MAX_IMAGE_DIM, 1280).coerceIn(720, 1920),
            jpegQuality = prefs.getInt(KEY_JPEG_QUALITY, 72).coerceIn(45, 95),
            enablePromptInjectionDetection = prefs.getBoolean(KEY_PROMPT_INJECTION, true),
            confirmSensitiveActions = prefs.getBoolean(KEY_CONFIRM_SENSITIVE, true),
            customInstructions = prefs.getString(KEY_CUSTOM_INSTRUCTIONS, "") ?: "",
            blockedPackages = prefs.getStringSet(KEY_BLOCKED_PACKAGES, emptySet())?.toSet() ?: emptySet(),
            liveVoiceName = prefs.getString(KEY_LIVE_VOICE, "Kore") ?: "Kore",
            liveShareScreen = prefs.getBoolean(KEY_LIVE_SHARE_SCREEN, true),
            liveProactiveVideo = prefs.getBoolean(KEY_LIVE_PROACTIVE_VIDEO, false),
            liveScreenIntervalSec = prefs.getInt(KEY_LIVE_SCREEN_INTERVAL, 2).coerceIn(1, 5),
            includeUiTree = prefs.getBoolean(KEY_INCLUDE_UI_TREE, true)
        )
    }

    companion object {
        private const val PREFS_NAME = "skypilot_settings"
        private const val KEY_MODEL_ID = "model_id"
        private const val KEY_DEFAULT_MODE = "default_mode"
        private const val KEY_MAX_STEPS = "max_steps"
        private const val KEY_MAX_IMAGE_DIM = "max_image_dim"
        private const val KEY_JPEG_QUALITY = "jpeg_quality"
        private const val KEY_PROMPT_INJECTION = "prompt_injection_detection"
        private const val KEY_CONFIRM_SENSITIVE = "confirm_sensitive_actions"
        private const val KEY_CUSTOM_INSTRUCTIONS = "custom_instructions"
        private const val KEY_BLOCKED_PACKAGES = "blocked_packages"
        private const val KEY_LIVE_VOICE = "live_voice_name"
        private const val KEY_LIVE_SHARE_SCREEN = "live_share_screen"
        private const val KEY_LIVE_PROACTIVE_VIDEO = "live_proactive_video"
        private const val KEY_LIVE_SCREEN_INTERVAL = "live_screen_interval_sec"
        private const val KEY_INCLUDE_UI_TREE = "include_ui_tree"

        @Volatile
        private var instance: SettingsRepository? = null

        fun getInstance(context: Context): SettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: SettingsRepository(context).also { instance = it }
            }
        }
    }
}
