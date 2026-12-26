package com.phoneai.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.phoneai.assistant.service.AgentForegroundService
import kotlinx.coroutines.delay

data class ScreenSnapshot(
    val packageName: String,
    val appName: String,
    val nodes: List<ScreenNode>,
    val readableLines: List<String>,
    val interactiveNodes: List<ScreenNode>,
) {
    fun formatForPrompt(maxNodes: Int = 45, maxChars: Int = 3500): String {
        if (nodes.isEmpty()) {
            return "App: $appName ($packageName)\nNo accessible UI nodes visible."
        }
        val sb = StringBuilder()
        sb.append("App: ").append(appName).append(" (").append(packageName).append(")\n")
        sb.append("Interactive controls:\n")
        interactiveNodes.take(maxNodes).forEach { node ->
            val tags = buildList {
                if (node.clickable) add("btn")
                if (node.editable) add("input")
                if (node.checkable) add(if (node.checked) "checked" else "unchecked")
                if (node.scrollable) add("scroll")
                if (node.focused) add("focused")
            }.joinToString(",")
            val desc = when {
                node.password -> "[protected field]"
                node.label.isNotBlank() -> node.label.replace('\n', ' ').take(70)
                else -> node.viewId.substringAfterLast('/').ifBlank { node.shortClass }
            }
            sb.append("#").append(node.index).append(" [").append(tags.ifBlank { node.shortClass }).append("] ")
                .append(desc).append('\n')
        }
        if (readableLines.isNotEmpty()) {
            sb.append("Visible text:\n")
            for (line in readableLines) {
                if (sb.length + line.length + 2 > maxChars) break
                sb.append("- ").append(line.take(180)).append('\n')
            }
        }
        return sb.toString().trim()
    }
}

class PhoneAiAccessibilityService : AccessibilityService() {

    @Volatile
    var currentPackage: String = ""
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AgentForegroundService.start(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event?.packageName?.toString()?.takeIf { it.isNotBlank() }?.let {
            currentPackage = it
        }
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance == this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance == this) instance = null
        super.onDestroy()
    }

    fun captureScreenSnapshot(): ScreenSnapshot {
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty().ifBlank { currentPackage }
        val appName = resolveAppName(pkg)
        if (root == null) {
            return ScreenSnapshot(pkg, appName, emptyList(), emptyList(), emptyList())
        }
        val nodes = mutableListOf<ScreenNode>()
        var nextIndex = 1
        try {
            walk(root, nodes) { isInteractive ->
                if (isInteractive) nextIndex++ else 0
            }
        } finally {
            root.recycle()
        }
        val readable = nodes
            .asSequence()
            .filter { !it.password && it.label.isNotBlank() }
            .map { it.label.trim() }
            .distinct()
            .toList()
        val interactive = nodes.filter { it.index > 0 }
        return ScreenSnapshot(
            packageName = pkg,
            appName = appName,
            nodes = nodes,
            readableLines = readable,
            interactiveNodes = interactive,
        )
    }

    fun dumpVisibleText(): String {
        val snap = captureScreenSnapshot()
        if (snap.nodes.isEmpty()) {
            return "I cannot see any window content yet. Open a screen and try again."
        }
        return if (snap.readableLines.isEmpty()) {
            "The screen (${snap.appName}) is visible but exposes no Accessibility text. Turn on optional screen capture to read it with on-device OCR."
        } else {
            snap.readableLines.joinToString("\n")
        }
    }

    fun collectNodes(): List<ScreenNode> = captureScreenSnapshot().nodes

    fun clickByQuery(query: String): String {
        val trimmed = query.trim()
        parseIndexQuery(trimmed)?.let { idx ->
            return clickByIndex(idx)
        }
        parseCoordinates(trimmed)?.let { (x, y) ->
            return if (clickAt(x, y)) {
                "Tapped at (${x.toInt()}, ${y.toInt()})."
            } else {
                "Could not tap at (${x.toInt()}, ${y.toInt()})."
            }
        }

        val snap = captureScreenSnapshot()
        val best = snap.nodes
            .map { it to it.matchScore(trimmed) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first
            ?: return "I could not find \"$trimmed\" on ${snap.appName}."

        // Prefer Accessibility ACTION_CLICK when a node or clickable ancestor accepts it,
        // otherwise fall back to tapping the visible center bounds.
        if (performNodeActionByBounds(best, AccessibilityNodeInfo.ACTION_CLICK)) {
            return "Tapped \"${best.label.ifBlank { trimmed }}\"."
        }
        val clicked = clickAt(best.centerX, best.centerY)
        return if (clicked) {
            "Tapped \"${best.label.ifBlank { trimmed }}\"."
        } else {
            "Found \"${best.label.ifBlank { trimmed }}\" but could not tap it."
        }
    }

    fun clickByIndex(index: Int): String {
        val snap = captureScreenSnapshot()
        val node = snap.interactiveNodes.firstOrNull { it.index == index }
            ?: return "Control #$index was not found on ${snap.appName}."
        if (performNodeActionByBounds(node, AccessibilityNodeInfo.ACTION_CLICK) ||
            clickAt(node.centerX, node.centerY)
        ) {
            return "Tapped #$index (${node.label.ifBlank { node.shortClass }})."
        }
        return "Could not tap #$index."
    }

    fun longClickByQuery(query: String): String {
        val trimmed = query.trim()
        val snap = captureScreenSnapshot()
        val target = parseIndexQuery(trimmed)?.let { idx ->
            snap.interactiveNodes.firstOrNull { it.index == idx }
        } ?: snap.nodes
            .map { it to it.matchScore(trimmed) }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first
            ?: return "I could not find \"$trimmed\" to long-press."

        val ok = longPressAt(target.centerX, target.centerY)
        return if (ok) {
            "Long-pressed \"${target.label.ifBlank { trimmed }}\"."
        } else {
            "Could not long-press \"${target.label.ifBlank { trimmed }}\"."
        }
    }

    fun clickAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x.coerceAtLeast(1f), y.coerceAtLeast(1f)) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 80)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun longPressAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x.coerceAtLeast(1f), y.coerceAtLeast(1f)) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 650)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun scroll(direction: String): String {
        val dir = direction.trim().lowercase()
        val root = rootInActiveWindow ?: return "Nothing to scroll."
        val isHorizontal = dir.contains("left") || dir.contains("right")
        if (!isHorizontal) {
            val down = !dir.contains("up") && !dir.contains("back")
            try {
                val action = if (down) {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                } else {
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                }
                if (scrollRecursive(root, action)) {
                    return if (down) "Scrolled down." else "Scrolled up."
                }
            } finally {
                root.recycle()
            }
        } else {
            root.recycle()
        }

        val display = resources.displayMetrics
        val w = display.widthPixels.toFloat()
        val h = display.heightPixels.toFloat()
        val path = Path().apply {
            when {
                dir.contains("left") -> {
                    moveTo(w * 0.8f, h * 0.5f)
                    lineTo(w * 0.2f, h * 0.5f)
                }
                dir.contains("right") -> {
                    moveTo(w * 0.2f, h * 0.5f)
                    lineTo(w * 0.8f, h * 0.5f)
                }
                dir.contains("up") -> {
                    moveTo(w * 0.5f, h * 0.3f)
                    lineTo(w * 0.5f, h * 0.72f)
                }
                else -> {
                    moveTo(w * 0.5f, h * 0.72f)
                    lineTo(w * 0.5f, h * 0.28f)
                }
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 320)
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        return if (ok) "Swiped $dir." else "Could not scroll $dir."
    }

    suspend fun scrollUntilFound(query: String, maxSwipes: Int = 5): Boolean {
        repeat(maxSwipes + 1) { attempt ->
            val snap = captureScreenSnapshot()
            if (snap.nodes.any { it.matches(query) }) return true
            if (attempt < maxSwipes) {
                scroll("down")
                delay(550)
            }
        }
        return false
    }

    fun typeIntoTarget(
        text: String,
        targetQuery: String? = null,
        submit: Boolean = false,
    ): String {
        val root = rootInActiveWindow ?: return "I cannot see a window to type into. Is Accessibility on?"
        try {
            val target = findEditableNode(root, targetQuery)
                ?: return "No text field is available or focused. Tap a field first or specify which field."
            try {
                if (target.isPassword) {
                    return "I do not read or type into password or secure fields."
                }
                target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (!ok) {
                    return "That field rejected automated text input (some secure fields block this)."
                }
                if (submit) {
                    submitInput(root, target)
                }
                return if (submit) {
                    "Typed \"$text\" and submitted."
                } else {
                    "Typed \"$text\"."
                }
            } finally {
                target.recycle()
            }
        } finally {
            root.recycle()
        }
    }

    fun clearFocusedField(): String {
        val root = rootInActiveWindow ?: return "No active window visible."
        try {
            val target = findEditableNode(root, null)
                ?: return "No text field is focused."
            try {
                if (target.isPassword) return "I do not modify password fields."
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                }
                return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    "Cleared the text field."
                } else {
                    "Could not clear that field."
                }
            } finally {
                target.recycle()
            }
        } finally {
            root.recycle()
        }
    }

    fun pasteIntoFocused(): String {
        val root = rootInActiveWindow ?: return "No active window visible."
        try {
            val target = findEditableNode(root, null) ?: return "No text field is focused."
            try {
                if (target.isPassword) return "I do not paste into password fields."
                if (target.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                    return "Pasted clipboard text."
                }
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
                if (clipText.isBlank()) return "Clipboard is empty."
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, clipText)
                }
                return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    "Pasted clipboard text."
                } else {
                    "Could not paste into this field."
                }
            } finally {
                target.recycle()
            }
        } finally {
            root.recycle()
        }
    }

    fun copyScreenText(): String {
        val text = dumpVisibleText()
        if (text.startsWith("I cannot see") || text.startsWith("The screen")) {
            return text
        }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Phone AI Screen Text", text))
        return "Copied visible screen text to the clipboard."
    }

    fun goBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun openRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications(): Boolean = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun openQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
    fun openPowerDialog(): Boolean = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)

    fun takeScreenshot(): Boolean = if (Build.VERSION.SDK_INT >= 28) {
        performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
    } else {
        false
    }

    fun lockScreen(): Boolean = if (Build.VERSION.SDK_INT >= 28) {
        performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
    } else {
        false
    }

    private fun submitInput(root: AccessibilityNodeInfo, target: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT >= 30) {
            val imeOk = target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            if (imeOk) return
        }
        val submitLabels = listOf("send", "search", "go", "done", "submit", "next")
        for (lbl in submitLabels) {
            val btn = findClickableByExactOrHint(root, lbl)
            if (btn != null) {
                try {
                    if (btn.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                } finally {
                    btn.recycle()
                }
            }
        }
    }

    private fun findClickableByExactOrHint(node: AccessibilityNodeInfo, keyword: String): AccessibilityNodeInfo? {
        val t = node.text?.toString().orEmpty().trim().lowercase()
        val d = node.contentDescription?.toString().orEmpty().trim().lowercase()
        if (node.isClickable && (t == keyword || d == keyword || d.startsWith("$keyword "))) {
            return AccessibilityNodeInfo.obtain(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = try {
                findClickableByExactOrHint(child, keyword)
            } finally {
                child.recycle()
            }
            if (found != null) return found
        }
        return null
    }

    private fun findEditableNode(
        root: AccessibilityNodeInfo,
        targetQuery: String?,
    ): AccessibilityNodeInfo? {
        if (!targetQuery.isNullOrBlank()) {
            val q = targetQuery.trim().lowercase()
            val match = findNodeMatching(root) { n ->
                val editable = n.isEditable || n.className?.toString()?.contains("EditText") == true
                if (!editable) return@findNodeMatching false
                val t = n.text?.toString().orEmpty().lowercase()
                val d = n.contentDescription?.toString().orEmpty().lowercase()
                val h = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString().orEmpty().lowercase() else ""
                val id = n.viewIdResourceName.orEmpty().lowercase()
                t.contains(q) || d.contains(q) || h.contains(q) || id.contains(q)
            }
            if (match != null) return match
        }
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null) {
            if (focused.isEditable || focused.className?.toString()?.contains("EditText") == true) {
                return focused
            }
            focused.recycle()
        }
        return findFirstEditable(root)
    }

    private fun findNodeMatching(
        node: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        if (predicate(node)) return AccessibilityNodeInfo.obtain(node)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = try {
                findNodeMatching(child, predicate)
            } finally {
                child.recycle()
            }
            if (found != null) return found
        }
        return null
    }

    private fun performNodeActionByBounds(target: ScreenNode, action: Int): Boolean {
        val root = rootInActiveWindow ?: return false
        try {
            val match = findNodeMatching(root) { node ->
                val rect = Rect()
                node.getBoundsInScreen(rect)
                rect.left == target.left &&
                    rect.top == target.top &&
                    rect.right == target.right &&
                    rect.bottom == target.bottom &&
                    node.className?.toString().orEmpty() == target.className
            } ?: return false
            try {
                if (match.isClickable && match.performAction(action)) return true
                var parent = match.parent
                var depth = 0
                while (parent != null && depth < 4) {
                    val clickable = parent.isClickable
                    val ok = clickable && parent.performAction(action)
                    val next = if (!ok) parent.parent else null
                    parent.recycle()
                    if (ok) return true
                    parent = next
                    depth++
                }
                parent?.recycle()
                return false
            } finally {
                match.recycle()
            }
        } finally {
            root.recycle()
        }
    }

    private fun walk(
        node: AccessibilityNodeInfo,
        out: MutableList<ScreenNode>,
        indexAllocator: (Boolean) -> Int,
    ) {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val text = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString().orEmpty() else ""
        val isMeaningful = node.isClickable ||
            node.isEditable ||
            node.isCheckable ||
            node.isScrollable ||
            text.isNotBlank() ||
            desc.isNotBlank()
        val isInteractive = (node.isClickable || node.isEditable || node.isCheckable) &&
            (bounds.width() > 0 && bounds.height() > 0)

        if (isMeaningful) {
            out.add(
                ScreenNode(
                    index = indexAllocator(isInteractive),
                    text = text,
                    contentDescription = desc,
                    hintText = hint,
                    className = node.className?.toString().orEmpty(),
                    viewId = node.viewIdResourceName.orEmpty(),
                    clickable = node.isClickable,
                    longClickable = node.isLongClickable,
                    editable = node.isEditable || node.className?.toString()?.contains("EditText") == true,
                    scrollable = node.isScrollable,
                    checkable = node.isCheckable,
                    checked = node.isChecked,
                    focused = node.isFocused,
                    password = node.isPassword,
                    bounds = bounds.toShortString(),
                    left = bounds.left,
                    top = bounds.top,
                    right = bounds.right,
                    bottom = bounds.bottom,
                ),
            )
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                walk(child, out, indexAllocator)
            } finally {
                child.recycle()
            }
        }
    }

    private fun scrollRecursive(node: AccessibilityNodeInfo, action: Int): Boolean {
        if (node.isScrollable && node.performAction(action)) return true
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                if (scrollRecursive(child, action)) return true
            } finally {
                child.recycle()
            }
        }
        return false
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable || node.className?.toString()?.contains("EditText") == true) {
            return AccessibilityNodeInfo.obtain(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = try {
                findFirstEditable(child)
            } finally {
                child.recycle()
            }
            if (found != null) return found
        }
        return null
    }

    private fun resolveAppName(pkg: String): String {
        if (pkg.isBlank()) return "Unknown screen"
        return try {
            val pm = packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.')
        }
    }

    private fun parseIndexQuery(q: String): Int? =
        Regex("""^#(\d+)$""").find(q)?.groupValues?.get(1)?.toIntOrNull()

    private fun parseCoordinates(q: String): Pair<Float, Float>? {
        val m = Regex("""^(\d{1,4})\s*,\s*(\d{1,4})$""").find(q) ?: return null
        val x = m.groupValues[1].toFloatOrNull() ?: return null
        val y = m.groupValues[2].toFloatOrNull() ?: return null
        return x to y
    }

    companion object {
        @Volatile
        var instance: PhoneAiAccessibilityService? = null
            private set

        val isConnected: Boolean get() = instance != null
    }
}
