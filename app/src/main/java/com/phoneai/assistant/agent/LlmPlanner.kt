package com.phoneai.assistant.agent

import com.phoneai.assistant.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class LlmPlanner(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build(),
) {
    suspend fun plan(
        settings: SettingsRepository.SettingsSnapshot,
        userRequest: String,
        screenText: String,
    ): AgentAction? = withContext(Dispatchers.IO) {
        if (!settings.hasLlm) return@withContext null
        val base = settings.apiBaseUrl.trimEnd('/')
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", SYSTEM))
            .put(
                JSONObject().put("role", "user").put(
                    "content",
                    "User request:\n$userRequest\n\nVisible screen text (Accessibility):\n${screenText.take(4000)}",
                ),
            )
        val body = JSONObject()
            .put("model", settings.model)
            .put("temperature", 0)
            .put("messages", messages)
        val request = Request.Builder()
            .url("$base/chat/completions")
            .header("Authorization", "Bearer ${settings.apiKey}")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("LLM HTTP ${response.code}: ${raw.take(300)}")
            }
            val content = JSONObject(raw)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
            parseActionJson(content)
        }
    }

    private fun parseActionJson(content: String): AgentAction {
        val jsonText = content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val obj = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            return AgentAction(AgentAction.Type.UNKNOWN, content.trim())
        }
        val typeName = obj.optString("action").ifBlank { obj.optString("type") }
        val argument = obj.optString("text").ifBlank {
            obj.optString("argument").ifBlank {
                obj.optString("url").ifBlank { obj.optString("app") }
            }
        }
        val type = when (typeName.lowercase()) {
            "help" -> AgentAction.Type.HELP
            "read_screen", "read" -> AgentAction.Type.READ_SCREEN
            "summarize_screen", "summarize" -> AgentAction.Type.SUMMARIZE_SCREEN
            "tap", "click" -> AgentAction.Type.TAP
            "type" -> AgentAction.Type.TYPE
            "home" -> AgentAction.Type.HOME
            "back" -> AgentAction.Type.BACK
            "recents" -> AgentAction.Type.RECENTS
            "notifications" -> AgentAction.Type.NOTIFICATIONS
            "scroll" -> AgentAction.Type.SCROLL
            "open_app", "open" -> AgentAction.Type.OPEN_APP
            "open_wifi", "wifi" -> AgentAction.Type.OPEN_WIFI
            "open_bluetooth", "bluetooth" -> AgentAction.Type.OPEN_BLUETOOTH
            "open_settings", "settings" -> AgentAction.Type.OPEN_SETTINGS
            "open_url", "url" -> AgentAction.Type.OPEN_URL
            "search_web", "search" -> AgentAction.Type.SEARCH_WEB
            "open_maps", "maps" -> AgentAction.Type.OPEN_MAPS
            "call", "dial" -> AgentAction.Type.CALL
            "start_capture" -> AgentAction.Type.START_CAPTURE
            "none", "unknown", "chat" -> AgentAction.Type.UNKNOWN
            else -> AgentAction.Type.UNKNOWN
        }
        return AgentAction(type, argument)
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private const val SYSTEM = """
You are Phone AI, a local-device assistant planner. Reply with ONLY compact JSON:
{"action":"<one>","text":"<argument>"}
Allowed action: help, read_screen, summarize_screen, tap, type, home, back, recents, notifications, scroll, open_app, open_wifi, open_bluetooth, open_settings, open_url, search_web, open_maps, call, start_capture, none
Never invent lock-screen bypass, password logging, or hidden capture.
If the user is chatting, use none and put a short reply in text.
"""
    }
}
