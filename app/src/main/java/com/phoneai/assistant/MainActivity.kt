package com.phoneai.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phoneai.assistant.capture.ScreenCaptureConsentActivity
import com.phoneai.assistant.ui.ChatScreen
import com.phoneai.assistant.ui.ChatViewModel
import com.phoneai.assistant.ui.OnboardingScreen
import com.phoneai.assistant.ui.Screen
import com.phoneai.assistant.ui.SettingsScreen
import com.phoneai.assistant.ui.theme.PhoneAiTheme

class MainActivity : ComponentActivity() {

    private val viewModel: ChatViewModel by viewModels()

    private val captureReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val message = intent?.getStringExtra(ScreenCaptureConsentActivity.EXTRA_MESSAGE) ?: return
            viewModel.applyCaptureMessage(message)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ContextCompat.registerReceiver(
            this,
            captureReceiver,
            IntentFilter(ScreenCaptureConsentActivity.ACTION_CAPTURE_RESULT),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        setContent {
            PhoneAiTheme {
                Surface(Modifier.fillMaxSize()) {
                    val state by viewModel.state.collectAsStateWithLifecycle()
                    when (state.screen) {
                        Screen.Onboarding -> OnboardingScreen(
                            accessibilityOn = state.accessibilityOn,
                            micOn = state.micOn,
                            notificationsOn = state.notificationsOn,
                            overlayOn = state.overlayOn,
                            onRefresh = { viewModel.refreshPermissions() },
                            onContinue = { viewModel.completeOnboarding() },
                        )
                        Screen.Chat -> ChatScreen(
                            messages = state.messages,
                            draft = state.draft,
                            listening = state.listening,
                            busy = state.busy,
                            pendingConfirmation = state.pendingConfirmation,
                            accessibilityOn = state.accessibilityOn,
                            onDraftChange = viewModel::setDraft,
                            onSend = viewModel::sendDraft,
                            onMic = viewModel::toggleMic,
                            onOpenSettings = viewModel::openSettings,
                            onConfirmPendingAction = viewModel::confirmPendingAction,
                            onCancelPendingAction = viewModel::cancelPendingAction,
                        )
                        Screen.Settings -> SettingsScreen(
                            snapshot = state.settings,
                            onBack = viewModel::openChat,
                            onSave = viewModel::saveSettings,
                            onOpenOnboarding = viewModel::openOnboarding,
                        )
                    }
                }
            }
        }
        handleVoiceExtra(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVoiceExtra(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }

    override fun onDestroy() {
        unregisterReceiver(captureReceiver)
        super.onDestroy()
    }

    private fun handleVoiceExtra(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_START_VOICE, false) == true) {
            intent.removeExtra(EXTRA_START_VOICE)
            viewModel.openChat()
            viewModel.toggleMic()
        }
    }

    companion object {
        const val EXTRA_START_VOICE = "start_voice"
    }
}
