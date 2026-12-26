package com.phoneai.assistant.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "phone_ai_settings")

enum class AiMode(val label: String, val description: String) {
    AUTO("Auto (Local First)", "Uses downloaded on-device LiteRT-LM model if ready, else local server/cloud if configured, with built-in neuro-symbolic planner always active."),
    ON_DEVICE_ONLY("100% On-Device Only", "Never makes AI network calls. Uses downloaded LiteRT-LM model + on-device neuro-symbolic planner."),
    LOCAL_SERVER("Local LLM Server (Ollama / llama.cpp)", "Connects to a local OpenAI-compatible server (e.g. http://127.0.0.1:11434/v1) on your phone or LAN."),
    CLOUD_OPTIONAL("Optional Cloud Endpoint", "Uses an OpenAI-compatible API endpoint with your own API key."),
}

class SettingsRepository(private val context: Context) {

    val snapshot: Flow<SettingsSnapshot> = context.dataStore.data.map { prefs ->
        val modeName = prefs[AI_MODE] ?: AiMode.AUTO.name
        val mode = AiMode.entries.firstOrNull { it.name == modeName } ?: AiMode.AUTO
        SettingsSnapshot(
            onboardingComplete = prefs[ONBOARDING] ?: false,
            speakReplies = prefs[SPEAK] ?: true,
            autoRunSafeActions = prefs[AUTO_RUN_SAFE] ?: true,
            localModelPath = prefs[LOCAL_MODEL_PATH].orEmpty(),
            localModelName = prefs[LOCAL_MODEL_NAME].orEmpty(),
            localModelGpu = prefs[LOCAL_MODEL_GPU] ?: false,
            aiMode = mode,
            apiKey = prefs[API_KEY].orEmpty(),
            apiBaseUrl = prefs[API_BASE]?.takeIf { it.isNotBlank() } ?: DEFAULT_LOCAL_SERVER_BASE,
            model = prefs[MODEL]?.takeIf { it.isNotBlank() } ?: DEFAULT_MODEL,
        )
    }

    suspend fun setOnboardingComplete(done: Boolean) {
        context.dataStore.edit { it[ONBOARDING] = done }
    }

    suspend fun setSpeakReplies(enabled: Boolean) {
        context.dataStore.edit { it[SPEAK] = enabled }
    }

    suspend fun setAutoRunSafeActions(enabled: Boolean) {
        context.dataStore.edit { it[AUTO_RUN_SAFE] = enabled }
    }

    suspend fun setLocalModel(path: String, name: String) {
        context.dataStore.edit {
            it[LOCAL_MODEL_PATH] = path.trim()
            it[LOCAL_MODEL_NAME] = name.trim()
        }
    }

    suspend fun setLocalModelGpu(useGpu: Boolean) {
        context.dataStore.edit { it[LOCAL_MODEL_GPU] = useGpu }
    }

    suspend fun setAiMode(mode: AiMode) {
        context.dataStore.edit { it[AI_MODE] = mode.name }
    }

    suspend fun setApiKey(key: String) {
        context.dataStore.edit { it[API_KEY] = key.trim() }
    }

    suspend fun setApiBaseUrl(url: String) {
        context.dataStore.edit { it[API_BASE] = url.trim() }
    }

    suspend fun setModel(model: String) {
        context.dataStore.edit { it[MODEL] = model.trim() }
    }

    data class SettingsSnapshot(
        val onboardingComplete: Boolean,
        val speakReplies: Boolean,
        val autoRunSafeActions: Boolean,
        val localModelPath: String,
        val localModelName: String,
        val localModelGpu: Boolean,
        val aiMode: AiMode,
        val apiKey: String,
        val apiBaseUrl: String,
        val model: String,
    ) {
        val hasOnDeviceModel: Boolean get() = localModelPath.isNotBlank()
        val hasRemoteOrLocalServer: Boolean
            get() = when (aiMode) {
                AiMode.ON_DEVICE_ONLY -> false
                AiMode.LOCAL_SERVER -> apiBaseUrl.isNotBlank()
                AiMode.CLOUD_OPTIONAL -> apiKey.isNotBlank() && apiBaseUrl.isNotBlank()
                AiMode.AUTO -> apiKey.isNotBlank() || isLocalUrl(apiBaseUrl)
            }

        val activeBrainLabel: String
            get() = when {
                aiMode == AiMode.ON_DEVICE_ONLY && hasOnDeviceModel -> "On-Device LLM ($localModelName)"
                aiMode == AiMode.ON_DEVICE_ONLY -> "On-Device Neuro-Symbolic AI"
                aiMode == AiMode.LOCAL_SERVER -> "Local Server ($model)"
                aiMode == AiMode.CLOUD_OPTIONAL && apiKey.isNotBlank() -> "Cloud ($model)"
                hasOnDeviceModel -> "On-Device LLM ($localModelName)"
                apiKey.isNotBlank() -> "Hybrid Local + Cloud ($model)"
                else -> "On-Device Neuro-Symbolic AI"
            }

        private fun isLocalUrl(url: String): Boolean {
            val l = url.lowercase()
            return l.startsWith("http://127.0.0.1") ||
                l.startsWith("http://localhost") ||
                l.startsWith("http://10.0.2.2") ||
                l.startsWith("http://192.168.") ||
                l.startsWith("http://10.")
        }
    }

    companion object {
        const val DEFAULT_LOCAL_SERVER_BASE = "http://127.0.0.1:11434/v1"
        const val DEFAULT_OPENAI_BASE = "https://api.openai.com/v1"
        const val DEFAULT_MODEL = "qwen2.5:3b"

        private val ONBOARDING = booleanPreferencesKey("onboarding_complete")
        private val SPEAK = booleanPreferencesKey("speak_replies")
        private val AUTO_RUN_SAFE = booleanPreferencesKey("auto_run_safe_actions")
        private val LOCAL_MODEL_PATH = stringPreferencesKey("local_model_path")
        private val LOCAL_MODEL_NAME = stringPreferencesKey("local_model_name")
        private val LOCAL_MODEL_GPU = booleanPreferencesKey("local_model_gpu")
        private val AI_MODE = stringPreferencesKey("ai_mode")
        private val API_KEY = stringPreferencesKey("openai_api_key")
        private val API_BASE = stringPreferencesKey("openai_base_url")
        private val MODEL = stringPreferencesKey("openai_model")
    }
}
