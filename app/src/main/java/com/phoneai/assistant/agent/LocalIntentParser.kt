package com.phoneai.assistant.agent

object LocalIntentParser {

    fun parse(raw: String): AgentAction {
        val text = raw.trim()
        val lower = text.lowercase()
        if (text.isBlank()) return AgentAction(AgentAction.Type.UNKNOWN)

        when {
            lower == "help" || lower == "commands" || lower == "how do you work" ||
                lower.startsWith("what can you") ->
                return AgentAction(AgentAction.Type.HELP)
            matches(lower, "what's on my screen", "whats on my screen", "what is on my screen",
                "read the screen", "read screen", "read what's on screen", "dump screen") ->
                return AgentAction(AgentAction.Type.READ_SCREEN)
            matches(lower, "summarize", "summarise", "what's this", "whats this page") &&
                (lower.contains("screen") || lower.contains("this") || lower.contains("page")) ->
                return AgentAction(AgentAction.Type.SUMMARIZE_SCREEN)
            matches(lower, "go home", "home screen", "press home") ->
                return AgentAction(AgentAction.Type.HOME)
            matches(lower, "go back", "press back", "back") && lower.length <= 16 ->
                return AgentAction(AgentAction.Type.BACK)
            matches(lower, "recents", "recent apps", "overview") ->
                return AgentAction(AgentAction.Type.RECENTS)
            matches(lower, "notifications", "notification shade", "open notifications") ->
                return AgentAction(AgentAction.Type.NOTIFICATIONS)
            matches(lower, "open wifi", "wi-fi", "wifi settings") ->
                return AgentAction(AgentAction.Type.OPEN_WIFI)
            matches(lower, "open bluetooth", "bluetooth settings") ->
                return AgentAction(AgentAction.Type.OPEN_BLUETOOTH)
            matches(lower, "open settings", "system settings") ->
                return AgentAction(AgentAction.Type.OPEN_SETTINGS)
            matches(lower, "start screen capture", "enable screen capture", "share screen",
                "capture the screen") ->
                return AgentAction(AgentAction.Type.START_CAPTURE)
            matches(lower, "capture status", "is capture on") ->
                return AgentAction(AgentAction.Type.CAPTURE_STATUS)
        }

        extractQuoted(text, listOf("type ", "type this ", "enter ", "write ", "fill "))?.let {
            return AgentAction(AgentAction.Type.TYPE, it)
        }
        if (lower.startsWith("type ") && text.length > 5) {
            return AgentAction(AgentAction.Type.TYPE, text.substring(5).trim().trim('"', '\''))
        }

        extractAfter(lower, text, listOf("tap ", "click ", "press ", "touch "))?.let { target ->
            if (target.isNotBlank() && target !in listOf("home", "back")) {
                return AgentAction(AgentAction.Type.TAP, target.trim('"', '\''))
            }
        }

        if (lower.startsWith("scroll")) {
            return AgentAction(AgentAction.Type.SCROLL, if (lower.contains("up")) "up" else "down")
        }

        extractAfter(lower, text, listOf("open app ", "open ", "launch ", "start "))?.let { name ->
            if (name.isNotBlank() && !name.startsWith("http") && !name.startsWith("www")) {
                val skip = listOf("wifi", "wi-fi", "bluetooth", "settings", "notifications")
                if (skip.none { name.lowercase().startsWith(it) }) {
                    return AgentAction(AgentAction.Type.OPEN_APP, name.trim('"', '\''))
                }
            }
        }

        Regex("""(?i)\b(https?://[^\s]+)""").find(text)?.let {
            return AgentAction(AgentAction.Type.OPEN_URL, it.groupValues[1])
        }
        if (lower.startsWith("open url ") || lower.startsWith("go to ")) {
            val url = text.substringAfter(' ').trim()
            if (url.contains('.')) return AgentAction(AgentAction.Type.OPEN_URL, url)
        }

        extractAfter(lower, text, listOf("search for ", "google ", "search "))?.let {
            return AgentAction(AgentAction.Type.SEARCH_WEB, it)
        }

        extractAfter(lower, text, listOf("maps ", "navigate to ", "directions to ", "show map "))?.let {
            return AgentAction(AgentAction.Type.OPEN_MAPS, it)
        }
        if (lower.startsWith("open maps")) {
            return AgentAction(AgentAction.Type.OPEN_MAPS, text.removePrefix("open maps").trim())
        }

        extractAfter(lower, text, listOf("call ", "dial ", "phone "))?.let { number ->
            return AgentAction(AgentAction.Type.CALL, number)
        }

        return AgentAction(AgentAction.Type.UNKNOWN, text)
    }

    private fun matches(lower: String, vararg phrases: String): Boolean =
        phrases.any { lower == it || lower.contains(it) }

    private fun extractQuoted(text: String, prefixes: List<String>): String? {
        val lower = text.lowercase()
        prefixes.forEach { prefix ->
            if (lower.startsWith(prefix)) {
                val rest = text.substring(prefix.length).trim()
                val quote = rest.firstOrNull()
                if (quote == '"' || quote == '\'') {
                    val end = rest.indexOf(quote, 1)
                    if (end > 1) return rest.substring(1, end)
                }
            }
        }
        Regex("""(?i)(?:type|enter|write|fill)\s+["'](.+?)["']""").find(text)?.let {
            return it.groupValues[1]
        }
        return null
    }

    private fun extractAfter(lower: String, original: String, prefixes: List<String>): String? {
        prefixes.forEach { prefix ->
            if (lower.startsWith(prefix) && original.length > prefix.length) {
                return original.substring(prefix.length).trim()
            }
        }
        return null
    }
}
