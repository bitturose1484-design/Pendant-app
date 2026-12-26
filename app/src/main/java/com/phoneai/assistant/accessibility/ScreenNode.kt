package com.phoneai.assistant.accessibility

data class ScreenNode(
    val index: Int,
    val text: String,
    val contentDescription: String,
    val hintText: String,
    val className: String,
    val viewId: String,
    val clickable: Boolean,
    val longClickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val focused: Boolean,
    val password: Boolean,
    val bounds: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val label: String
        get() = when {
            text.isNotBlank() -> text
            contentDescription.isNotBlank() -> contentDescription
            hintText.isNotBlank() -> hintText
            else -> ""
        }

    val shortClass: String
        get() = className.substringAfterLast('.').ifBlank { "View" }

    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun matches(query: String): Boolean = matchScore(query) > 0

    fun matchScore(query: String): Int {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return 0
        val t = text.trim().lowercase()
        val d = contentDescription.trim().lowercase()
        val h = hintText.trim().lowercase()
        val v = viewId.substringAfterLast('/').lowercase()

        var score = when {
            t == q || d == q -> 100
            h == q -> 90
            t.startsWith(q) || d.startsWith(q) -> 75
            containsWholeWord(t, q) || containsWholeWord(d, q) -> 65
            t.contains(q) || d.contains(q) -> 50
            h.contains(q) -> 40
            v.isNotEmpty() && v.contains(q) -> 30
            else -> 0
        }
        if (score == 0) {
            val words = q.split(Regex("\\s+")).filter { it.length >= 2 }
            if (words.isNotEmpty()) {
                val combined = "$t $d $h $v"
                val hits = words.count { combined.contains(it) }
                if (hits == words.size) score = 45
                else if (hits > 0 && words.size > 1) score = hits * 15
            }
        }
        if (score > 0) {
            if (clickable) score += 12
            if (editable) score += 8
            if (right > left && bottom > top) score += 2
        }
        return score
    }

    private fun containsWholeWord(haystack: String, needle: String): Boolean {
        if (haystack.isBlank()) return false
        return Regex("""\b${Regex.escape(needle)}\b""").containsMatchIn(haystack)
    }
}
