package com.phoneai.assistant.agent

import android.content.Context
import com.phoneai.assistant.accessibility.PhoneAiAccessibilityService
import com.phoneai.assistant.data.SettingsRepository
import com.phoneai.assistant.skills.SkillExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class AgentEngine(
    context: Context,
    private val llm: LlmPlanner = LlmPlanner(),
) {
    private val skills = SkillExecutor(context.applicationContext)

    /**
     * Resolves a request into either a reply or an action which the UI must
     * explicitly approve. Keeping that decision here means a cloud planner
     * cannot bypass the same approval policy as local commands.
     */
    suspend fun plan(
        userText: String,
        settings: SettingsRepository.SettingsSnapshot,
    ): AgentResult = withContext(Dispatchers.Main) {
        val local = LocalIntentParser.parse(userText)
        if (local.type != AgentAction.Type.UNKNOWN) {
            return@withContext present(local)
        }
        if (settings.hasLlm) {
            try {
                val screen = PhoneAiAccessibilityService.instance?.dumpVisibleText().orEmpty()
                val planned = llm.plan(settings, userText, screen)
                if (planned != null && planned.type != AgentAction.Type.UNKNOWN) {
                    return@withContext present(planned)
                }
                if (planned != null && planned.argument.isNotBlank()) {
                    return@withContext AgentResult.Reply(planned.argument)
                }
            } catch (e: Exception) {
                return@withContext AgentResult.Reply(
                    "The optional cloud model failed (${e.message}). I stayed on-device; try a simpler command or check the API key.",
                )
            }
        }
        AgentResult.Reply(skills.execute(local))
    }

    /**
     * Compatibility helper for non-UI callers. It deliberately does not run
     * an action that requires confirmation; only the visible UI can do that.
     */
    suspend fun handle(
        userText: String,
        settings: SettingsRepository.SettingsSnapshot,
    ): String = when (val result = plan(userText, settings)) {
        is AgentResult.Reply -> result.text
        is AgentResult.ConfirmationRequired ->
            "Confirmation is required before I can do this: ${result.description}"
    }

    /** Runs only an action that was already shown in the in-app confirmation dialog. */
    suspend fun executeConfirmed(action: AgentAction): String = withContext(Dispatchers.Main) {
        skills.execute(action)
    }

    private fun present(action: AgentAction): AgentResult =
        if (action.requiresConfirmation()) {
            AgentResult.ConfirmationRequired(action, action.confirmationDescription())
        } else {
            AgentResult.Reply(skills.execute(action))
        }

    private fun AgentAction.requiresConfirmation(): Boolean = when (type) {
        // These can enter data, follow an external destination, or alter the
        // foreground app. They always remain a deliberate, visible choice.
        AgentAction.Type.TAP,
        AgentAction.Type.TYPE,
        AgentAction.Type.OPEN_APP,
        AgentAction.Type.OPEN_WIFI,
        AgentAction.Type.OPEN_BLUETOOTH,
        AgentAction.Type.OPEN_SETTINGS,
        AgentAction.Type.OPEN_URL,
        AgentAction.Type.SEARCH_WEB,
        AgentAction.Type.OPEN_MAPS,
        AgentAction.Type.CALL,
        AgentAction.Type.START_CAPTURE -> true

        else -> false
    }

    private fun AgentAction.confirmationDescription(): String = when (type) {
        AgentAction.Type.TAP -> "Tap \"$argument\" on the current screen."
        AgentAction.Type.TYPE -> "Type the text you supplied into the currently focused field."
        AgentAction.Type.OPEN_APP -> "Open the app \"$argument\"."
        AgentAction.Type.OPEN_WIFI -> "Open Wi‑Fi settings."
        AgentAction.Type.OPEN_BLUETOOTH -> "Open Bluetooth settings."
        AgentAction.Type.OPEN_SETTINGS -> "Open system settings."
        AgentAction.Type.OPEN_URL -> "Open this link in another app: $argument"
        AgentAction.Type.SEARCH_WEB -> "Search the web for: $argument"
        AgentAction.Type.OPEN_MAPS -> "Open Maps for: $argument"
        AgentAction.Type.CALL -> "Open the dialer for: $argument"
        AgentAction.Type.START_CAPTURE ->
            "Ask Android for screen-capture permission. Android will still show its own Allow dialog."
        else -> "Run the requested phone action."
    }
}

sealed interface AgentResult {
    data class Reply(val text: String) : AgentResult
    data class ConfirmationRequired(
        val action: AgentAction,
        val description: String,
    ) : AgentResult
}
