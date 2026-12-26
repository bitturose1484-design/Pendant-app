package com.phoneai.assistant.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phoneai.assistant.PhoneAiApp
import com.phoneai.assistant.agent.AgentAction
import com.phoneai.assistant.agent.AgentEngine
import com.phoneai.assistant.agent.AgentResult
import com.phoneai.assistant.data.ChatMessage
import com.phoneai.assistant.data.PermissionHelper
import com.phoneai.assistant.data.SettingsRepository
import com.phoneai.assistant.overlay.FloatingBubbleService
import com.phoneai.assistant.service.AgentForegroundService
import com.phoneai.assistant.voice.SpeechInput
import com.phoneai.assistant.voice.TtsSpeaker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val draft: String = "",
    val listening: Boolean = false,
    val busy: Boolean = false,
    val pendingConfirmation: PendingConfirmation? = null,
    val settings: SettingsRepository.SettingsSnapshot = SettingsRepository.SettingsSnapshot(
        onboardingComplete = false,
        speakReplies = true,
        apiKey = "",
        apiBaseUrl = SettingsRepository.DEFAULT_BASE,
        model = SettingsRepository.DEFAULT_MODEL,
    ),
    val accessibilityOn: Boolean = false,
    val micOn: Boolean = false,
    val notificationsOn: Boolean = true,
    val overlayOn: Boolean = false,
    val screen: Screen = Screen.Onboarding,
)

data class PendingConfirmation(
    val action: AgentAction,
    val description: String,
)

enum class Screen { Onboarding, Chat, Settings }

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as PhoneAiApp
    private val engine = AgentEngine(application)
    private val tts = TtsSpeaker(application)
    private var speech: SpeechInput? = null
    private var nextId = 1L

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    init {
        refreshPermissions()
        viewModelScope.launch {
            app.settings.snapshot.collectLatest { snap ->
                _state.update {
                    it.copy(
                        settings = snap,
                        screen = if (snap.onboardingComplete && it.screen == Screen.Onboarding) {
                            Screen.Chat
                        } else {
                            it.screen
                        },
                    )
                }
                if (snap.onboardingComplete) {
                    AgentForegroundService.start(getApplication())
                    if (PermissionHelper.overlayGranted(getApplication())) {
                        FloatingBubbleService.start(getApplication())
                    }
                }
            }
        }
        if (_state.value.messages.isEmpty()) {
            appendAssistant(
                "Hi, I am Phone AI. Talk or type in English. I work on-device by default. Say help to see commands.",
            )
        }
    }

    fun refreshPermissions() {
        val ctx = getApplication<Application>()
        _state.update {
            it.copy(
                accessibilityOn = PermissionHelper.accessibilityEnabled(ctx),
                micOn = PermissionHelper.microphoneGranted(ctx),
                notificationsOn = PermissionHelper.notificationsGranted(ctx),
                overlayOn = PermissionHelper.overlayGranted(ctx),
            )
        }
        if (_state.value.overlayOn && _state.value.settings.onboardingComplete) {
            FloatingBubbleService.start(ctx)
        }
    }

    fun completeOnboarding() {
        viewModelScope.launch {
            app.settings.setOnboardingComplete(true)
            _state.update { it.copy(screen = Screen.Chat) }
            AgentForegroundService.start(getApplication())
            refreshPermissions()
        }
    }

    fun openSettings() = _state.update { it.copy(screen = Screen.Settings) }
    fun openOnboarding() = _state.update { it.copy(screen = Screen.Onboarding) }
    fun openChat() = _state.update { it.copy(screen = Screen.Chat) }

    fun setDraft(value: String) = _state.update { it.copy(draft = value) }

    fun sendDraft() {
        val text = _state.value.draft.trim()
        if (text.isBlank()) return
        _state.update { it.copy(draft = "") }
        sendUser(text)
    }

    fun sendUser(text: String) {
        appendUser(text)
        // A new request replaces any action that was waiting for approval.
        _state.update { it.copy(pendingConfirmation = null) }
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val result = try {
                engine.plan(text, _state.value.settings)
            } catch (e: Exception) {
                AgentResult.Reply("Something went wrong: ${e.message}")
            }
            when (result) {
                is AgentResult.Reply -> {
                    _state.update { it.copy(busy = false) }
                    deliverAssistant(result.text)
                }
                is AgentResult.ConfirmationRequired -> {
                    _state.update {
                        it.copy(
                            busy = false,
                            pendingConfirmation = PendingConfirmation(result.action, result.description),
                        )
                    }
                    deliverAssistant("I can do that, but I need your confirmation first.")
                }
            }
        }
    }

    fun confirmPendingAction() {
        val pending = _state.value.pendingConfirmation ?: return
        _state.update { it.copy(pendingConfirmation = null, busy = true) }
        viewModelScope.launch {
            val reply = try {
                engine.executeConfirmed(pending.action)
            } catch (e: Exception) {
                "Something went wrong: ${e.message}"
            }
            _state.update { it.copy(busy = false) }
            deliverAssistant(reply)
        }
    }

    fun cancelPendingAction() {
        if (_state.value.pendingConfirmation == null) return
        _state.update { it.copy(pendingConfirmation = null) }
        appendAssistant("Cancelled. I did not run that action.")
    }

    fun toggleMic() {
        val ctx = getApplication<Application>()
        if (!PermissionHelper.microphoneGranted(ctx)) {
            appendAssistant("Microphone permission is off. Enable it on the permissions screen, then try the mic again.")
            _state.update { it.copy(screen = Screen.Onboarding) }
            return
        }
        if (_state.value.listening) {
            speech?.stop()
            return
        }
        tts.stop()
        speech?.stop()
        speech = SpeechInput(
            context = ctx,
            onPartial = { partial -> _state.update { it.copy(draft = partial) } },
            onResult = { result ->
                _state.update { it.copy(draft = result, listening = false) }
                sendUser(result)
            },
            onError = { err ->
                _state.update { it.copy(listening = false) }
                appendAssistant(err)
            },
            onListeningChanged = { listening -> _state.update { it.copy(listening = listening) } },
        )
        speech?.start()
    }

    fun applyCaptureMessage(message: String) {
        appendAssistant(message)
    }

    fun saveSettings(apiKey: String, baseUrl: String, model: String, speak: Boolean) {
        viewModelScope.launch {
            app.settings.setApiKey(apiKey)
            app.settings.setApiBaseUrl(baseUrl)
            app.settings.setModel(model)
            app.settings.setSpeakReplies(speak)
            _state.update { it.copy(screen = Screen.Chat) }
            appendAssistant("Settings saved. Cloud LLM is ${if (apiKey.isBlank()) "off (local only)" else "on"}.")
        }
    }

    private fun appendUser(text: String) {
        val msg = ChatMessage(nextId++, text, true)
        _state.update { it.copy(messages = it.messages + msg) }
    }

    private fun appendAssistant(text: String) {
        val msg = ChatMessage(nextId++, text, false)
        _state.update { it.copy(messages = it.messages + msg) }
    }

    private fun deliverAssistant(text: String) {
        appendAssistant(text)
        if (_state.value.settings.speakReplies) {
            tts.speak(text.take(280))
        }
    }

    override fun onCleared() {
        speech?.stop()
        tts.shutdown()
        super.onCleared()
    }
}
