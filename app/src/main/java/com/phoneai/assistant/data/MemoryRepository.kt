package com.phoneai.assistant.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.memoryStore by preferencesDataStore(name = "phone_ai_memory")

data class MemoryFact(
    val key: String,
    val value: String,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class SavedRoutine(
    val name: String,
    val command: String,
    val builtIn: Boolean = false,
)

class MemoryRepository(private val context: Context) {

    val facts: Flow<List<MemoryFact>> = context.memoryStore.data.map { prefs ->
        decodeFacts(prefs[FACTS_KEY].orEmpty())
    }

    val routines: Flow<List<SavedRoutine>> = context.memoryStore.data.map { prefs ->
        val custom = decodeRoutines(prefs[ROUTINES_KEY].orEmpty())
        val customNames = custom.map { it.name.lowercase() }.toSet()
        DEFAULT_ROUTINES.filter { it.name.lowercase() !in customNames } + custom
    }

    suspend fun saveFact(key: String, value: String) {
        val cleanKey = key.trim()
        val cleanValue = value.trim()
        if (cleanKey.isBlank() || cleanValue.isBlank()) return
        context.memoryStore.edit { prefs ->
            val current = decodeFacts(prefs[FACTS_KEY].orEmpty()).toMutableList()
            current.removeAll { it.key.equals(cleanKey, ignoreCase = true) }
            current.add(0, MemoryFact(cleanKey, cleanValue))
            prefs[FACTS_KEY] = encodeFacts(current.take(60))
        }
    }

    suspend fun deleteFact(key: String) {
        context.memoryStore.edit { prefs ->
            val current = decodeFacts(prefs[FACTS_KEY].orEmpty())
                .filterNot { it.key.equals(key.trim(), ignoreCase = true) }
            prefs[FACTS_KEY] = encodeFacts(current)
        }
    }

    suspend fun listFactsSnapshot(): List<MemoryFact> = facts.first()

    suspend fun resolveAlias(query: String): String {
        val q = query.trim()
        val all = listFactsSnapshot()
        return all.firstOrNull { it.key.equals(q, ignoreCase = true) }?.value ?: q
    }

    suspend fun saveRoutine(name: String, command: String) {
        val cleanName = name.trim()
        val cleanCmd = command.trim()
        if (cleanName.isBlank() || cleanCmd.isBlank()) return
        context.memoryStore.edit { prefs ->
            val current = decodeRoutines(prefs[ROUTINES_KEY].orEmpty()).toMutableList()
            current.removeAll { it.name.equals(cleanName, ignoreCase = true) }
            current.add(0, SavedRoutine(cleanName, cleanCmd, builtIn = false))
            prefs[ROUTINES_KEY] = encodeRoutines(current.take(30))
        }
    }

    suspend fun deleteRoutine(name: String) {
        context.memoryStore.edit { prefs ->
            val current = decodeRoutines(prefs[ROUTINES_KEY].orEmpty())
                .filterNot { it.name.equals(name.trim(), ignoreCase = true) }
            prefs[ROUTINES_KEY] = encodeRoutines(current)
        }
    }

    suspend fun findRoutine(query: String): SavedRoutine? {
        val q = query.trim().lowercase()
        val all = routines.first()
        return all.firstOrNull { it.name.equals(q, ignoreCase = true) }
            ?: all.firstOrNull { q.contains(it.name.lowercase()) || it.name.lowercase().contains(q) }
    }

    suspend fun formatPromptMemory(maxItems: Int = 10): String {
        val list = listFactsSnapshot().take(maxItems)
        if (list.isEmpty()) return ""
        return "Saved user memory:\n" + list.joinToString("\n") { "- ${it.key}: ${it.value}" }
    }

    private fun decodeFacts(raw: String): List<MemoryFact> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        MemoryFact(
                            key = o.optString("k"),
                            value = o.optString("v"),
                            updatedAtMs = o.optLong("t"),
                        ),
                    )
                }
            }.filter { it.key.isNotBlank() && it.value.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeFacts(items: List<MemoryFact>): String {
        val arr = JSONArray()
        items.forEach {
            arr.put(
                JSONObject()
                    .put("k", it.key)
                    .put("v", it.value)
                    .put("t", it.updatedAtMs),
            )
        }
        return arr.toString()
    }

    private fun decodeRoutines(raw: String): List<SavedRoutine> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(SavedRoutine(o.optString("n"), o.optString("c"), builtIn = false))
                }
            }.filter { it.name.isNotBlank() && it.command.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeRoutines(items: List<SavedRoutine>): String {
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("n", it.name).put("c", it.command))
        }
        return arr.toString()
    }

    companion object {
        private val FACTS_KEY = stringPreferencesKey("facts_json")
        private val ROUTINES_KEY = stringPreferencesKey("routines_json")

        val DEFAULT_ROUTINES = listOf(
            SavedRoutine(
                name = "Morning Briefing",
                command = "check device status and read today's calendar and read notifications",
                builtIn = true,
            ),
            SavedRoutine(
                name = "Bedtime Prep",
                command = "turn off flashlight and set media volume to 20% and pause media",
                builtIn = true,
            ),
            SavedRoutine(
                name = "Screen Summary",
                command = "summarize what's on my screen",
                builtIn = true,
            ),
            SavedRoutine(
                name = "Quick Cleanup",
                command = "dismiss all notifications",
                builtIn = true,
            ),
        )
    }
}
