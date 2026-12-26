package com.phoneai.assistant.agent

import com.phoneai.assistant.data.SavedRoutine
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Zero-download, zero-network on-device planner that parses natural language,
 * multi-step task chains, dates/times, math, memory commands, and routines.
 */
object LocalTaskPlanner {

    fun plan(
        rawInput: String,
        routines: List<SavedRoutine> = emptyList(),
    ): List<AgentAction> {
        val cleaned = stripPolitePrefix(rawInput.trim())
        if (cleaned.isBlank()) return listOf(AgentAction(AgentAction.Type.UNKNOWN))

        // Check routine match first if user says "run <routine>" or exact routine name
        val lower = cleaned.lowercase()
        val routineCandidate = when {
            lower.startsWith("run routine ") -> cleaned.substring(12).trim()
            lower.startsWith("run ") -> cleaned.substring(4).trim()
            lower.startsWith("start routine ") -> cleaned.substring(14).trim()
            else -> cleaned
        }
        val matchedRoutine = routines.firstOrNull {
            it.name.equals(routineCandidate, ignoreCase = true)
        }
        if (matchedRoutine != null) {
            return planCompound(matchedRoutine.command)
        }

        // Check save routine
        Regex("""^(?:save|create|make)\s+routine\s+(.+?)\s+(?:as|to|:)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(cleaned)?.let { m ->
                return listOf(
                    AgentAction(
                        type = AgentAction.Type.SAVE_ROUTINE,
                        argument = m.groupValues[2].trim(),
                        params = mapOf("name" to m.groupValues[1].trim()),
                    ),
                )
            }

        return planCompound(cleaned)
    }

    private fun planCompound(text: String): List<AgentAction> {
        // High-value multi-step app + search/action patterns:
        // e.g. "open youtube and search coding music"
        Regex("""^(?:open|launch)\s+(.+?)\s+(?:and|then)\s+(?:search\s+for|search|find|look\s+up)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                val app = m.groupValues[1].trim().trim('"', '\'')
                val query = m.groupValues[2].trim().trim('"', '\'')
                if (app.lowercase() in listOf("chrome", "browser", "google")) {
                    return listOf(AgentAction(AgentAction.Type.SEARCH_WEB, query, thought = "Search the web directly"))
                }
                if (app.lowercase() in listOf("maps", "google maps")) {
                    return listOf(AgentAction(AgentAction.Type.OPEN_MAPS, query, thought = "Search in Maps"))
                }
                return listOf(
                    AgentAction(AgentAction.Type.OPEN_APP, app, thought = "Open $app"),
                    AgentAction(AgentAction.Type.WAIT, "1300"),
                    AgentAction(AgentAction.Type.TAP, "search", thought = "Focus search bar"),
                    AgentAction(AgentAction.Type.WAIT, "600"),
                    AgentAction(AgentAction.Type.TYPE, query, mapOf("target" to "search", "submit" to "true"), thought = "Search for $query"),
                )
            }

        val clauses = splitClauses(text)
        if (clauses.size > 1) {
            val parsed = clauses.map { parseSingle(it) }
            if (parsed.all { it.type != AgentAction.Type.UNKNOWN }) {
                val expanded = mutableListOf<AgentAction>()
                parsed.forEachIndexed { idx, act ->
                    expanded.add(act)
                    if (idx < parsed.lastIndex && act.type in UI_SETTLE_ACTIONS && parsed[idx + 1].type != AgentAction.Type.WAIT) {
                        expanded.add(AgentAction(AgentAction.Type.WAIT, "1000"))
                    }
                }
                return expanded
            }
        }
        return listOf(parseSingle(text))
    }

    fun parseSingle(raw: String): AgentAction {
        val text = stripPolitePrefix(raw.trim())
        if (text.isBlank()) return AgentAction(AgentAction.Type.UNKNOWN)
        val lower = text.lowercase()

        // 1. Help & capabilities
        if (lower in listOf("help", "commands", "how do you work") ||
            lower.startsWith("what can you do") ||
            lower.startsWith("what can you")
        ) {
            return AgentAction(AgentAction.Type.HELP)
        }

        // 2. Time / Date / Math local instant replies
        if (matches(lower, "what time is it", "current time", "tell me the time", "what's the time")) {
            val now = SimpleDateFormat("h:mm a, EEEE MMM d", Locale.getDefault()).format(Date())
            return AgentAction(AgentAction.Type.CHAT_REPLY, "It is currently $now.")
        }
        if (matches(lower, "what is today's date", "what's today's date", "today's date", "what day is it")) {
            val today = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(Date())
            return AgentAction(AgentAction.Type.CHAT_REPLY, "Today is $today.")
        }
        tryEvaluateMath(text)?.let { ans ->
            return AgentAction(AgentAction.Type.CHAT_REPLY, ans)
        }

        // 3. Memory save / recall
        Regex("""^remember\s+(?:that\s+)?(.+?)\s+(?:is|are|=|:)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                return AgentAction(
                    AgentAction.Type.SAVE_MEMORY,
                    argument = m.groupValues[2].trim(),
                    params = mapOf("key" to m.groupValues[1].trim()),
                )
            }
        if (lower.startsWith("remember ")) {
            val body = text.substring(9).trim()
            return AgentAction(AgentAction.Type.SAVE_MEMORY, body, mapOf("key" to "note"))
        }
        if (matches(lower, "what do you remember", "show memory", "read memory", "my memory", "saved facts")) {
            return AgentAction(AgentAction.Type.READ_MEMORY)
        }

        // 4. Device status / battery / storage / ram / wifi info
        if (matches(
                lower,
                "device status",
                "phone status",
                "system status",
                "check my phone",
                "check battery",
                "battery level",
                "how much battery",
                "how much storage",
                "check storage",
                "check ram",
                "check wifi",
                "internet status",
            )
        ) {
            return AgentAction(AgentAction.Type.DEVICE_STATUS)
        }

        // 5. Screen reading, OCR, controls, screenshot, copy/paste
        when {
            matches(lower, "ocr", "read screen with ocr", "scan screen") ->
                return AgentAction(AgentAction.Type.READ_SCREEN_OCR)
            matches(
                lower,
                "what's on my screen",
                "whats on my screen",
                "what is on my screen",
                "read the screen",
                "read screen",
                "read what's on screen",
                "dump screen",
            ) -> return AgentAction(AgentAction.Type.READ_SCREEN)
            matches(lower, "summarize", "summarise", "what's this", "whats this page") &&
                (lower.contains("screen") || lower.contains("this") || lower.contains("page")) ->
                return AgentAction(AgentAction.Type.SUMMARIZE_SCREEN)
            matches(lower, "list controls", "list buttons", "show controls", "clickable items", "what can i tap") ->
                return AgentAction(AgentAction.Type.LIST_CONTROLS)
            matches(lower, "copy screen", "copy what's on screen") ->
                return AgentAction(AgentAction.Type.COPY_SCREEN)
            matches(lower, "paste", "paste clipboard") && lower.length <= 20 ->
                return AgentAction(AgentAction.Type.PASTE)
            matches(lower, "what's in my clipboard", "read clipboard", "show clipboard", "clipboard") ->
                return AgentAction(AgentAction.Type.READ_CLIPBOARD)
            matches(lower, "clear field", "clear text", "erase field") ->
                return AgentAction(AgentAction.Type.CLEAR_FIELD)
            matches(lower, "take screenshot", "take a screenshot", "screenshot") ->
                return AgentAction(AgentAction.Type.TAKE_SCREENSHOT)
            matches(lower, "lock screen", "lock phone", "lock my phone") ->
                return AgentAction(AgentAction.Type.LOCK_SCREEN)
            matches(lower, "quick settings", "open quick settings") ->
                return AgentAction(AgentAction.Type.QUICK_SETTINGS)
            matches(lower, "go home", "home screen", "press home") ->
                return AgentAction(AgentAction.Type.HOME)
            matches(lower, "go back", "press back", "back") && lower.length <= 16 ->
                return AgentAction(AgentAction.Type.BACK)
            matches(lower, "recents", "recent apps", "overview") ->
                return AgentAction(AgentAction.Type.RECENTS)
            matches(lower, "open notification shade", "pull down notifications", "notification shade") ->
                return AgentAction(AgentAction.Type.NOTIFICATIONS)
        }

        // 6. Notifications (read, reply, dismiss, open)
        Regex("""^reply\s+to\s+(.+?)\s+(?:with|saying|:)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                return AgentAction(
                    AgentAction.Type.REPLY_NOTIFICATION,
                    argument = m.groupValues[2].trim().trim('"', '\''),
                    params = mapOf("target" to m.groupValues[1].trim()),
                )
            }
        if (matches(lower, "clear all notifications", "dismiss all notifications", "clear notifications")) {
            return AgentAction(AgentAction.Type.DISMISS_NOTIFICATION, "all")
        }
        Regex("""^(?:dismiss|clear)\s+(?:notification\s+(?:from\s+)?)?(.+?)\s+notification$""", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                return AgentAction(AgentAction.Type.DISMISS_NOTIFICATION, it.groupValues[1].trim())
            }
        if (matches(
                lower,
                "read notifications",
                "read my notifications",
                "check notifications",
                "any notifications",
                "what notifications",
                "unread notifications",
                "list notifications",
            )
        ) {
            return AgentAction(AgentAction.Type.READ_NOTIFICATIONS)
        }
        Regex("""^(?:read|check|any)\s+(.+?)\s+notifications?$""", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                return AgentAction(AgentAction.Type.READ_NOTIFICATIONS, it.groupValues[1].trim())
            }
        if (lower == "notifications" || lower == "open notifications") {
            return AgentAction(AgentAction.Type.NOTIFICATIONS)
        }

        // 7. Flashlight / Volume / Media
        if (lower.contains("flashlight") || lower.contains("torch")) {
            val mode = when {
                lower.contains("on") || lower.contains("enable") -> "on"
                lower.contains("off") || lower.contains("disable") -> "off"
                else -> "toggle"
            }
            return AgentAction(AgentAction.Type.FLASHLIGHT, mode)
        }
        if (lower.contains("volume") || lower == "mute" || lower == "unmute") {
            val stream = when {
                lower.contains("ring") -> "ring"
                lower.contains("alarm") -> "alarm"
                lower.contains("call") -> "call"
                else -> "media"
            }
            val pctMatch = Regex("""(\d{1,3})\s*%?""").find(lower)
            val mode = when {
                lower.contains("unmute") -> "unmute"
                lower.contains("mute") || lower.contains("silent") -> "mute"
                pctMatch != null && (lower.contains("set") || lower.contains("to")) -> "set"
                lower.contains("up") || lower.contains("increase") || lower.contains("louder") || lower.contains("raise") -> "up"
                lower.contains("down") || lower.contains("decrease") || lower.contains("lower") || lower.contains("quieter") -> "down"
                else -> "status"
            }
            val params = buildMap {
                put("stream", stream)
                put("mode", mode)
                pctMatch?.groupValues?.get(1)?.let { put("percent", it) }
            }
            return AgentAction(AgentAction.Type.VOLUME, mode, params)
        }
        when {
            matches(lower, "pause music", "pause media", "pause song", "pause audio") ->
                return AgentAction(AgentAction.Type.MEDIA_CONTROL, "pause")
            matches(lower, "play music", "resume music", "resume media", "play media") ->
                return AgentAction(AgentAction.Type.MEDIA_CONTROL, "play")
            matches(lower, "next song", "next track", "skip song", "skip track") ->
                return AgentAction(AgentAction.Type.MEDIA_CONTROL, "next")
            matches(lower, "previous song", "previous track", "last song") ->
                return AgentAction(AgentAction.Type.MEDIA_CONTROL, "previous")
        }

        // 8. Alarms, Timers & Calendar
        if (lower.contains("alarm")) {
            parseAlarm(text)?.let { return it }
        }
        if (lower.contains("timer")) {
            parseTimer(text)?.let { return it }
        }
        if (matches(lower, "read calendar", "my calendar", "my schedule", "upcoming events", "what's on my schedule", "events today", "schedule today")) {
            return AgentAction(AgentAction.Type.READ_CALENDAR, "", mapOf("days" to "3"))
        }
        Regex("""^(?:add|create|schedule)\s+(?:calendar\s+)?event\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                return parseCalendarCreate(m.groupValues[1].trim())
            }

        // 9. Contacts, SMS & Calls
        if (matches(lower, "read sms", "read my sms", "read texts", "read my texts", "recent sms", "check messages", "read messages")) {
            return AgentAction(AgentAction.Type.READ_SMS)
        }
        Regex("""^(?:find|search|lookup|get)\s+contact\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                return AgentAction(AgentAction.Type.FIND_CONTACT, it.groupValues[1].trim())
            }
        Regex("""^(?:what(?:'s| is)\s+(.+?)(?:'s)?\s+(?:phone\s+)?number)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                return AgentAction(AgentAction.Type.FIND_CONTACT, it.groupValues[1].trim())
            }
        Regex("""^(?:send\s+(?:an?\s+)?sms|sms|text|message)\s+(?:to\s+)?(.+?)\s+(?:saying|that|:)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                return AgentAction(
                    AgentAction.Type.SEND_SMS,
                    argument = m.groupValues[2].trim().trim('"', '\''),
                    params = mapOf("target" to m.groupValues[1].trim()),
                )
            }
        Regex("""^(?:send\s+)?(?:an?\s+)?email\s+to\s+([^\s]+)\s*(?:about|subject|:)?\s*(.*)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                return AgentAction(
                    AgentAction.Type.COMPOSE_EMAIL,
                    argument = m.groupValues[2].trim(),
                    params = mapOf("target" to m.groupValues[1].trim(), "subject" to "Message via Phone AI"),
                )
            }

        // 10. Screen capture controls
        when {
            matches(lower, "start screen capture", "enable screen capture", "share screen", "capture the screen") ->
                return AgentAction(AgentAction.Type.START_CAPTURE)
            matches(lower, "stop screen capture", "stop capture") ->
                return AgentAction(AgentAction.Type.STOP_CAPTURE)
            matches(lower, "capture status", "is capture on") ->
                return AgentAction(AgentAction.Type.CAPTURE_STATUS)
        }

        // 11. Settings shortcuts
        when {
            matches(lower, "open wifi", "wi-fi", "wifi settings") ->
                return AgentAction(AgentAction.Type.OPEN_WIFI)
            matches(lower, "open bluetooth", "bluetooth settings") ->
                return AgentAction(AgentAction.Type.OPEN_BLUETOOTH)
            matches(lower, "open display settings", "brightness settings") ->
                return AgentAction(AgentAction.Type.OPEN_SETTINGS_PAGE, "display")
            matches(lower, "open battery settings", "battery settings") ->
                return AgentAction(AgentAction.Type.OPEN_SETTINGS_PAGE, "battery")
            matches(lower, "open sound settings", "sound settings") ->
                return AgentAction(AgentAction.Type.OPEN_SETTINGS_PAGE, "sound")
            matches(lower, "open accessibility settings", "accessibility settings") ->
                return AgentAction(AgentAction.Type.OPEN_SETTINGS_PAGE, "accessibility")
            matches(lower, "open notification access", "notification listener settings") ->
                return AgentAction(AgentAction.Type.OPEN_SETTINGS_PAGE, "notification_listener")
            matches(lower, "open settings", "system settings") ->
                return AgentAction(AgentAction.Type.OPEN_SETTINGS)
        }

        // 12. Media / photos search & installed apps list
        Regex("""^(?:find|search|show)\s+(?:my\s+)?(?:photos?|screenshots?|images?)(?:\s+(?:of|matching|for)\s+(.+))?$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                return AgentAction(AgentAction.Type.SEARCH_MEDIA, m.groupValues[1].trim())
            }
        if (matches(lower, "list apps", "installed apps", "what apps do i have", "show apps")) {
            return AgentAction(AgentAction.Type.LIST_APPS)
        }

        // 13. Typing & tapping & scrolling
        Regex("""^(?:type|enter|write|fill)\s+["'](.+?)["']\s+(?:in|into|on)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                return AgentAction(
                    AgentAction.Type.TYPE,
                    argument = m.groupValues[1],
                    params = mapOf("target" to m.groupValues[2].trim().trim('"', '\'')),
                )
            }
        extractQuoted(text, listOf("type ", "type this ", "enter ", "write ", "fill "))?.let {
            return AgentAction(AgentAction.Type.TYPE, it)
        }
        if (lower.startsWith("type ") && text.length > 5) {
            return AgentAction(AgentAction.Type.TYPE, text.substring(5).trim().trim('"', '\''))
        }
        if (lower.startsWith("copy ")) {
            return AgentAction(AgentAction.Type.WRITE_CLIPBOARD, text.substring(5).trim().trim('"', '\''))
        }

        extractAfter(lower, text, listOf("long press ", "hold "))?.let { target ->
            if (target.isNotBlank()) {
                return AgentAction(AgentAction.Type.LONG_PRESS, target.trim('"', '\''))
            }
        }
        extractAfter(lower, text, listOf("tap ", "click ", "press ", "touch ", "select "))?.let { target ->
            if (target.isNotBlank() && target.lowercase() !in listOf("home", "back")) {
                return AgentAction(AgentAction.Type.TAP, target.trim('"', '\''))
            }
        }

        Regex("""^scroll\s+(?:down\s+)?(?:to|until|for)\s+(.+)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let {
                return AgentAction(AgentAction.Type.SCROLL_TO, it.groupValues[1].trim().trim('"', '\''))
            }
        if (lower.startsWith("scroll") || lower.startsWith("swipe")) {
            val dir = when {
                lower.contains("up") -> "up"
                lower.contains("left") -> "left"
                lower.contains("right") -> "right"
                else -> "down"
            }
            return AgentAction(AgentAction.Type.SCROLL, dir)
        }

        // 14. Apps, URLs, Web search, Maps, Calls
        extractAfter(lower, text, listOf("open app ", "open ", "launch ", "start "))?.let { name ->
            if (name.isNotBlank() && !name.startsWith("http") && !name.startsWith("www")) {
                val skip = listOf("wifi", "wi-fi", "bluetooth", "settings", "notifications", "quick settings")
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
        extractAfter(lower, text, listOf("call ", "dial ", "phone "))?.let { target ->
            return AgentAction(AgentAction.Type.CALL, target.trim('"', '\''))
        }

        return AgentAction(AgentAction.Type.UNKNOWN, text)
    }

    private fun splitClauses(text: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuote: Char? = null
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '"' || ch == '\'') {
                inQuote = if (inQuote == ch) null else if (inQuote == null) ch else inQuote
                cur.append(ch)
                i++
                continue
            }
            if (inQuote == null) {
                val rest = text.substring(i)
                val sepLen = when {
                    rest.startsWith("; ") -> 2
                    rest.startsWith(";") -> 1
                    rest.startsWith(" and then ", ignoreCase = true) -> 10
                    rest.startsWith(" then ", ignoreCase = true) -> 6
                    rest.startsWith(" after that ", ignoreCase = true) -> 12
                    rest.startsWith(", and ", ignoreCase = true) -> 6
                    rest.startsWith(", then ", ignoreCase = true) -> 7
                    rest.startsWith(" and ", ignoreCase = true) && startsWithActionVerb(rest.substring(5)) -> 5
                    else -> 0
                }
                if (sepLen > 0) {
                    val part = cur.toString().trim()
                    if (part.isNotBlank()) out.add(part)
                    cur.clear()
                    i += sepLen
                    continue
                }
            }
            cur.append(ch)
            i++
        }
        val tail = cur.toString().trim()
        if (tail.isNotBlank()) out.add(tail)
        return out
    }

    private fun startsWithActionVerb(rest: String): Boolean {
        val l = rest.trimStart().lowercase()
        return ACTION_VERB_PREFIXES.any { l.startsWith(it) }
    }

    private fun stripPolitePrefix(raw: String): String {
        var s = raw.trim()
        val prefixes = listOf(
            "hey phone ai ",
            "phone ai ",
            "please ",
            "can you please ",
            "could you please ",
            "can you ",
            "could you ",
            "would you ",
            "i want you to ",
        )
        var changed = true
        while (changed) {
            changed = false
            val l = s.lowercase()
            for (p in prefixes) {
                if (l.startsWith(p)) {
                    s = s.substring(p.length).trimStart(',', ' ')
                    changed = true
                    break
                }
            }
        }
        return s
    }

    private fun parseAlarm(text: String): AgentAction? {
        val m = Regex("""(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""", RegexOption.IGNORE_CASE).find(text) ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        val ampm = m.groupValues[3].lowercase()
        if (ampm == "pm" && hour in 1..11) hour += 12
        if (ampm == "am" && hour == 12) hour = 0
        if (hour !in 0..23 || minute !in 0..59) return null
        val label = text.substringAfter(m.value).trim()
            .removePrefix("for ").removePrefix("called ").removePrefix("labeled ").trim()
        return AgentAction(
            AgentAction.Type.SET_ALARM,
            argument = label,
            params = mapOf("hour" to hour.toString(), "minute" to minute.toString()),
        )
    }

    private fun parseTimer(text: String): AgentAction? {
        val m = Regex("""(\d+)\s*(hours?|hrs?|h|minutes?|mins?|m|seconds?|secs?|s)\b""", RegexOption.IGNORE_CASE)
            .find(text) ?: return null
        val n = m.groupValues[1].toIntOrNull() ?: return null
        val unit = m.groupValues[2].lowercase()
        val secs = when {
            unit.startsWith("h") -> n * 3600
            unit.startsWith("m") -> n * 60
            else -> n
        }
        return AgentAction(
            AgentAction.Type.SET_TIMER,
            argument = "",
            params = mapOf("seconds" to secs.toString()),
        )
    }

    private fun parseCalendarCreate(body: String): AgentAction {
        val cal = Calendar.getInstance()
        if (body.contains("tomorrow", ignoreCase = true)) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        val tm = Regex("""(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""", RegexOption.IGNORE_CASE).find(body)
        if (tm != null) {
            var h = tm.groupValues[1].toIntOrNull() ?: 9
            val min = tm.groupValues[2].toIntOrNull() ?: 0
            val ap = tm.groupValues[3].lowercase()
            if (ap == "pm" && h in 1..11) h += 12
            if (ap == "am" && h == 12) h = 0
            cal.set(Calendar.HOUR_OF_DAY, h.coerceIn(0, 23))
            cal.set(Calendar.MINUTE, min.coerceIn(0, 59))
            cal.set(Calendar.SECOND, 0)
        } else {
            cal.add(Calendar.HOUR_OF_DAY, 1)
            cal.set(Calendar.MINUTE, 0)
        }
        val title = body
            .replace(Regex("""\b(today|tomorrow|at)\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\d{1,2}(?::\d{2})?\s*(?:am|pm)?""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .ifBlank { "Event" }
        return AgentAction(
            AgentAction.Type.CREATE_EVENT,
            argument = title,
            params = mapOf("startMs" to cal.timeInMillis.toString(), "durationMin" to "60"),
        )
    }

    private fun tryEvaluateMath(text: String): String? {
        val clean = text.lowercase()
            .removePrefix("what is ")
            .removePrefix("what's ")
            .removePrefix("calculate ")
            .removePrefix("compute ")
            .trim()
            .trimEnd('?')
        val pct = Regex("""^(\d+(?:\.\d+)?)\s*%\s*of\s*(\d+(?:\.\d+)?)$""").find(clean)
        if (pct != null) {
            val a = pct.groupValues[1].toDoubleOrNull() ?: return null
            val b = pct.groupValues[2].toDoubleOrNull() ?: return null
            return formatNumber((a / 100.0) * b)
        }
        val m = Regex("""^(-?\d+(?:\.\d+)?)\s*([+\-*/x×÷])\s*(-?\d+(?:\.\d+)?)$""").find(clean)
            ?: return null
        val a = m.groupValues[1].toDoubleOrNull() ?: return null
        val op = m.groupValues[2]
        val b = m.groupValues[3].toDoubleOrNull() ?: return null
        val res = when (op) {
            "+" -> a + b
            "-" -> a - b
            "*", "x", "×" -> a * b
            "/", "÷" -> if (b == 0.0) return "Cannot divide by zero." else a / b
            else -> return null
        }
        return formatNumber(res)
    }

    private fun formatNumber(v: Double): String =
        if (v % 1.0 == 0.0 && kotlin.math.abs(v) < 1e12) v.toLong().toString()
        else String.format(Locale.US, "%.4f", v).trimEnd('0').trimEnd('.')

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

    private val UI_SETTLE_ACTIONS = setOf(
        AgentAction.Type.OPEN_APP,
        AgentAction.Type.TAP,
        AgentAction.Type.HOME,
        AgentAction.Type.BACK,
        AgentAction.Type.RECENTS,
        AgentAction.Type.OPEN_URL,
        AgentAction.Type.SEARCH_WEB,
        AgentAction.Type.OPEN_SETTINGS,
        AgentAction.Type.OPEN_SETTINGS_PAGE,
    )

    private val ACTION_VERB_PREFIXES = listOf(
        "open ", "launch ", "start ", "tap ", "click ", "press ", "type ", "enter ",
        "write ", "scroll ", "swipe ", "go ", "read ", "summarize ", "summarise ",
        "set ", "turn ", "toggle ", "call ", "dial ", "send ", "text ", "message ",
        "search ", "google ", "take ", "lock ", "play ", "pause ", "mute ", "unmute ",
        "check ", "find ", "clear ", "dismiss ", "reply ", "copy ", "paste", "list ",
    )
}
