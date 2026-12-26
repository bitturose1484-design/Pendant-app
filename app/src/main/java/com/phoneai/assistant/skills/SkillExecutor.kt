package com.phoneai.assistant.skills

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.phoneai.assistant.accessibility.PhoneAiAccessibilityService
import com.phoneai.assistant.agent.AgentAction
import com.phoneai.assistant.capture.ScreenCaptureConsentActivity
import com.phoneai.assistant.capture.ScreenCaptureManager
import com.phoneai.assistant.capture.ScreenOcrEngine
import com.phoneai.assistant.data.MemoryRepository
import com.phoneai.assistant.data.PermissionHelper
import com.phoneai.assistant.notifications.PhoneAiNotificationService
import kotlinx.coroutines.delay

data class SkillExecutionResult(
    val message: String,
    val success: Boolean = true,
    val mayChangeScreen: Boolean = false,
)

class SkillExecutor(
    private val context: Context,
    private val memory: MemoryRepository = MemoryRepository(context),
    private val inspector: DeviceInspector = DeviceInspector(context),
    private val dataTools: PhoneDataTools = PhoneDataTools(context, inspector),
) {

    suspend fun execute(action: AgentAction): SkillExecutionResult = when (action.type) {
        AgentAction.Type.HELP -> SkillExecutionResult(helpText())
        AgentAction.Type.READ_SCREEN -> readScreen(forceOcr = false)
        AgentAction.Type.READ_SCREEN_OCR -> readScreen(forceOcr = true)
        AgentAction.Type.SUMMARIZE_SCREEN -> summarizeScreen()
        AgentAction.Type.LIST_CONTROLS -> listControls()
        AgentAction.Type.DEVICE_STATUS -> SkillExecutionResult(inspector.fullDeviceReport())
        AgentAction.Type.LIST_APPS -> listApps(action.argument)

        AgentAction.Type.TAP -> requireService(changedUi = true) { it.clickByQuery(action.argument) }
        AgentAction.Type.LONG_PRESS -> requireService(changedUi = true) { it.longClickByQuery(action.argument) }
        AgentAction.Type.TYPE -> requireService(changedUi = true) {
            it.typeIntoTarget(
                text = action.argument,
                targetQuery = action.param("target").ifBlank { null },
                submit = action.param("submit").equals("true", ignoreCase = true),
            )
        }
        AgentAction.Type.CLEAR_FIELD -> requireService(changedUi = true) { it.clearFocusedField() }
        AgentAction.Type.PASTE -> requireService(changedUi = true) { it.pasteIntoFocused() }
        AgentAction.Type.COPY_SCREEN -> requireService { it.copyScreenText() }
        AgentAction.Type.SCROLL -> requireService(changedUi = true) {
            it.scroll(action.argument.ifBlank { "down" })
        }
        AgentAction.Type.SCROLL_TO -> scrollTo(action.argument)
        AgentAction.Type.WAIT -> {
            val ms = action.argument.toLongOrNull()?.coerceIn(150L, 5000L) ?: 800L
            delay(ms)
            SkillExecutionResult("Waited ${ms}ms.")
        }

        AgentAction.Type.HOME -> global("Went home.", changedUi = true) { it.goHome() }
        AgentAction.Type.BACK -> global("Went back.", changedUi = true) { it.goBack() }
        AgentAction.Type.RECENTS -> global("Opened recents.", changedUi = true) { it.openRecents() }
        AgentAction.Type.NOTIFICATIONS -> global("Opened notifications.", changedUi = true) { it.openNotifications() }
        AgentAction.Type.QUICK_SETTINGS -> global("Opened Quick Settings.", changedUi = true) { it.openQuickSettings() }
        AgentAction.Type.TAKE_SCREENSHOT -> global("Took a screenshot.") { it.takeScreenshot() }
        AgentAction.Type.LOCK_SCREEN -> global("Locked the screen.", changedUi = true) { it.lockScreen() }

        AgentAction.Type.OPEN_APP -> openApp(action.argument)
        AgentAction.Type.OPEN_WIFI -> openSettingsPage("wifi")
        AgentAction.Type.OPEN_BLUETOOTH -> openSettingsPage("bluetooth")
        AgentAction.Type.OPEN_SETTINGS -> openSettingsPage("main")
        AgentAction.Type.OPEN_SETTINGS_PAGE -> openSettingsPage(action.argument)
        AgentAction.Type.OPEN_URL -> openUrl(action.argument)
        AgentAction.Type.SEARCH_WEB -> openUrl("https://www.google.com/search?q=${Uri.encode(action.argument)}")
        AgentAction.Type.OPEN_MAPS -> openMaps(action.argument)

        AgentAction.Type.READ_NOTIFICATIONS -> readNotifications(action.argument)
        AgentAction.Type.REPLY_NOTIFICATION -> replyNotification(
            query = action.param("target").ifBlank { action.param("query") },
            replyText = action.argument,
        )
        AgentAction.Type.DISMISS_NOTIFICATION -> dismissNotification(action.argument)
        AgentAction.Type.OPEN_NOTIFICATION -> openNotification(action.argument)

        AgentAction.Type.FIND_CONTACT -> SkillExecutionResult(dataTools.formatContactsReport(action.argument))
        AgentAction.Type.CALL -> callWithMemory(action.argument, direct = action.param("direct") == "true")
        AgentAction.Type.READ_SMS -> SkillExecutionResult(dataTools.readRecentSms(action.argument))
        AgentAction.Type.SEND_SMS -> sendSmsWithMemory(
            recipient = action.param("target").ifBlank { action.param("recipient") },
            body = action.argument,
            direct = action.param("direct") == "true",
        )
        AgentAction.Type.COMPOSE_EMAIL -> SkillExecutionResult(
            dataTools.composeEmail(
                to = action.param("target"),
                subject = action.param("subject"),
                body = action.argument,
            ),
            mayChangeScreen = true,
        )
        AgentAction.Type.SHARE_TEXT -> SkillExecutionResult(dataTools.shareText(action.argument), mayChangeScreen = true)

        AgentAction.Type.READ_CALENDAR -> {
            val days = action.param("days").toIntOrNull() ?: 3
            SkillExecutionResult(dataTools.readUpcomingEvents(daysAhead = days, query = action.argument))
        }
        AgentAction.Type.CREATE_EVENT -> {
            val startMs = action.param("startMs").toLongOrNull() ?: (System.currentTimeMillis() + 3600_000L)
            val dur = action.param("durationMin").toIntOrNull() ?: 60
            SkillExecutionResult(dataTools.createCalendarEvent(action.argument, startMs, dur), mayChangeScreen = true)
        }
        AgentAction.Type.SET_ALARM -> {
            val hour = action.param("hour").toIntOrNull() ?: 7
            val minute = action.param("minute").toIntOrNull() ?: 0
            SkillExecutionResult(dataTools.setAlarm(hour, minute, action.argument), mayChangeScreen = true)
        }
        AgentAction.Type.SET_TIMER -> {
            val secs = action.param("seconds").toIntOrNull() ?: 60
            SkillExecutionResult(dataTools.setTimer(secs, action.argument), mayChangeScreen = true)
        }

        AgentAction.Type.FLASHLIGHT -> {
            val enable = when (action.argument.lowercase()) {
                "on", "true", "enable" -> true
                "off", "false", "disable" -> false
                else -> null
            }
            SkillExecutionResult(dataTools.setFlashlight(enable))
        }
        AgentAction.Type.VOLUME -> SkillExecutionResult(
            dataTools.controlVolume(
                streamName = action.param("stream", "media"),
                mode = action.param("mode", action.argument.ifBlank { "status" }),
                percent = action.param("percent").toIntOrNull(),
            ),
        )
        AgentAction.Type.MEDIA_CONTROL -> SkillExecutionResult(
            dataTools.mediaControl(action.argument.ifBlank { "toggle" }),
        )
        AgentAction.Type.READ_CLIPBOARD -> SkillExecutionResult(dataTools.readClipboard())
        AgentAction.Type.WRITE_CLIPBOARD -> SkillExecutionResult(dataTools.writeClipboard(action.argument))
        AgentAction.Type.SEARCH_MEDIA -> SkillExecutionResult(dataTools.searchRecentMedia(action.argument))
        AgentAction.Type.START_CAPTURE -> {
            ScreenCaptureConsentActivity.start(context)
            SkillExecutionResult("Android will show a consent dialog. Screen capture + local OCR starts only if you tap Allow.")
        }
        AgentAction.Type.STOP_CAPTURE -> {
            ScreenCaptureManager.stop()
            SkillExecutionResult("Stopped screen capture.")
        }
        AgentAction.Type.CAPTURE_STATUS -> SkillExecutionResult(ScreenCaptureManager.statusText())

        AgentAction.Type.SAVE_MEMORY -> {
            val key = action.param("key").ifBlank { "note" }
            memory.saveFact(key, action.argument)
            SkillExecutionResult("Saved to local memory: \"$key\" -> \"${action.argument}\".")
        }
        AgentAction.Type.READ_MEMORY -> {
            val facts = memory.listFactsSnapshot()
            if (facts.isEmpty()) {
                SkillExecutionResult("Your local memory is empty. Say \"remember that Mom is +12345\" to save something.")
            } else {
                SkillExecutionResult("Saved local memory:\n" + facts.joinToString("\n") { "• ${it.key}: ${it.value}" })
            }
        }
        AgentAction.Type.SAVE_ROUTINE -> {
            val name = action.param("name").ifBlank { "Custom Routine" }
            memory.saveRoutine(name, action.argument)
            SkillExecutionResult("Saved routine \"$name\" -> \"${action.argument}\".")
        }
        AgentAction.Type.RUN_ROUTINE -> SkillExecutionResult("Routine request: ${action.argument}")
        AgentAction.Type.CHAT_REPLY -> SkillExecutionResult(action.argument)
        AgentAction.Type.UNKNOWN -> SkillExecutionResult(
            "I did not recognize a local task for \"${action.argument}\". Try asking naturally (e.g. \"open YouTube and search music\", \"read notifications\", \"check battery\", \"set alarm for 7 am\") or load an on-device LiteRT-LM model in Models.",
            success = false,
        )
    }

    private suspend fun readScreen(forceOcr: Boolean): SkillExecutionResult {
        val service = PhoneAiAccessibilityService.instance
        val snap = service?.captureScreenSnapshot()
        if (!forceOcr && snap != null && snap.readableLines.isNotEmpty()) {
            val body = snap.readableLines.joinToString("\n")
            return SkillExecutionResult("Screen (${snap.appName}):\n\n$body")
        }
        if (ScreenCaptureManager.isCapturing) {
            val bmp = ScreenCaptureManager.captureLatestBitmap()
            if (bmp != null) {
                try {
                    val ocrText = ScreenOcrEngine.recognize(bmp)
                    if (ocrText.isNotBlank()) {
                        val header = snap?.appName?.let { "Screen OCR ($it):" } ?: "Screen OCR:"
                        return SkillExecutionResult("$header\n\n$ocrText")
                    }
                } finally {
                    bmp.recycle()
                }
            }
        }
        if (service == null) return accessibilityNeeded()
        return SkillExecutionResult(
            "Screen (${snap?.appName ?: "current"}) has no readable Accessibility text. Enable Optional Screen Capture to read images/games with local OCR.",
            success = false,
        )
    }

    private suspend fun summarizeScreen(): SkillExecutionResult {
        val service = PhoneAiAccessibilityService.instance
        val snap = service?.captureScreenSnapshot()
        val a11yLines = snap?.readableLines.orEmpty()
        var ocrLines: List<String> = emptyList()
        if (a11yLines.size < 3 && ScreenCaptureManager.isCapturing) {
            val bmp = ScreenCaptureManager.captureLatestBitmap()
            if (bmp != null) {
                try {
                    ocrLines = ScreenOcrEngine.recognize(bmp).lines().map { it.trim() }.filter { it.isNotBlank() }
                } finally {
                    bmp.recycle()
                }
            }
        }
        val lines = if (a11yLines.isNotEmpty()) a11yLines else ocrLines
        if (lines.isEmpty()) {
            return if (service == null) accessibilityNeeded() else SkillExecutionResult("No readable content found on this screen.", false)
        }
        val buttons = snap?.interactiveNodes
            ?.filter { it.clickable && it.label.isNotBlank() }
            ?.map { "#${it.index} ${it.label.take(30)}" }
            ?.distinct()
            ?.take(6)
            .orEmpty()
        val inputs = snap?.interactiveNodes
            ?.filter { it.editable }
            ?.map { "#${it.index} ${it.label.ifBlank { "Text field" }.take(30)}" }
            .orEmpty()

        val summary = buildString {
            appendLine("App: ${snap?.appName ?: "Current Screen"}")
            appendLine("Key content:")
            lines.take(8).forEach { appendLine("• ${it.take(140)}") }
            if (inputs.isNotEmpty()) appendLine("Input fields: ${inputs.joinToString(", ")}")
            if (buttons.isNotEmpty()) append("Controls: ${buttons.joinToString(", ")}")
        }.trim()
        return SkillExecutionResult(summary)
    }

    private fun listControls(): SkillExecutionResult = requireService { svc ->
        val snap = svc.captureScreenSnapshot()
        if (snap.interactiveNodes.isEmpty()) {
            "No clickable or editable controls found on ${snap.appName}."
        } else {
            val formatted = snap.interactiveNodes.take(35).joinToString("\n") { n ->
                val kind = when {
                    n.editable -> "input"
                    n.checkable -> if (n.checked) "checked" else "unchecked"
                    else -> "btn"
                }
                val lbl = if (n.password) "[protected]" else n.label.ifBlank { n.viewId.substringAfterLast('/').ifBlank { n.shortClass } }
                "#${n.index} [$kind] ${lbl.take(70)}"
            }
            "Interactive controls on ${snap.appName}:\n$formatted"
        }
    }

    private suspend fun scrollTo(query: String): SkillExecutionResult {
        val svc = PhoneAiAccessibilityService.instance ?: return accessibilityNeeded()
        if (query.isBlank()) return SkillExecutionResult("Specify what text to scroll to.", false)
        val found = svc.scrollUntilFound(query, maxSwipes = 5)
        return if (found) {
            SkillExecutionResult("Found \"$query\" on screen.", true, mayChangeScreen = true)
        } else {
            SkillExecutionResult("Scrolled down several times, but did not see \"$query\".", false, mayChangeScreen = true)
        }
    }

    private fun listApps(filter: String): SkillExecutionResult {
        val apps = inspector.listLaunchableApps()
        val q = filter.trim().lowercase()
        val filtered = if (q.isBlank()) apps else apps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
        if (filtered.isEmpty()) return SkillExecutionResult("No installed apps matched \"$filter\".", false)
        val shown = filtered.take(30).joinToString(", ") { it.label }
        val more = if (filtered.size > 30) " (+${filtered.size - 30} more)" else ""
        return SkillExecutionResult("Installed apps (${filtered.size}): $shown$more")
    }

    private fun openApp(name: String): SkillExecutionResult {
        val match = inspector.findApp(name)
            ?: return SkillExecutionResult("I could not find an installed app named \"$name\".", false)
        val launch = context.packageManager.getLaunchIntentForPackage(match.packageName)
            ?: return SkillExecutionResult("\"${match.label}\" has no launchable screen.", false)
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launch)
            SkillExecutionResult("Opened ${match.label}.", true, mayChangeScreen = true)
        } catch (e: Exception) {
            SkillExecutionResult("Android blocked opening ${match.label}: ${e.message}", false)
        }
    }

    private fun openSettingsPage(page: String): SkillExecutionResult {
        val p = page.trim().lowercase()
        val (intentAction, label) = when {
            p.contains("wifi_panel") && Build.VERSION.SDK_INT >= 29 -> Settings.Panel.ACTION_WIFI to "Wi-Fi quick panel"
            p.contains("internet") && Build.VERSION.SDK_INT >= 29 -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY to "Internet panel"
            p.contains("volume_panel") && Build.VERSION.SDK_INT >= 29 -> Settings.Panel.ACTION_VOLUME to "Volume panel"
            p.contains("wifi") || p.contains("wi-fi") -> Settings.ACTION_WIFI_SETTINGS to "Wi-Fi settings"
            p.contains("bluetooth") -> Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth settings"
            p.contains("display") || p.contains("brightness") -> Settings.ACTION_DISPLAY_SETTINGS to "Display settings"
            p.contains("sound") || p.contains("audio") -> Settings.ACTION_SOUND_SETTINGS to "Sound settings"
            p.contains("battery") -> Settings.ACTION_BATTERY_SAVER_SETTINGS to "Battery settings"
            p.contains("location") -> Settings.ACTION_LOCATION_SOURCE_SETTINGS to "Location settings"
            p.contains("storage") -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS to "Storage settings"
            p.contains("accessibility") -> Settings.ACTION_ACCESSIBILITY_SETTINGS to "Accessibility settings"
            p.contains("notification_listener") -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS to "Notification Access settings"
            p.contains("notification") -> Settings.ACTION_APP_NOTIFICATION_SETTINGS to "Notification settings"
            p.contains("app") -> Settings.ACTION_APPLICATION_SETTINGS to "Apps settings"
            p.contains("security") -> Settings.ACTION_SECURITY_SETTINGS to "Security settings"
            p.contains("date") || p.contains("time") -> Settings.ACTION_DATE_SETTINGS to "Date & Time settings"
            else -> Settings.ACTION_SETTINGS to "System settings"
        }
        return try {
            val intent = Intent(intentAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intentAction == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            context.startActivity(intent)
            SkillExecutionResult("Opened $label.", true, mayChangeScreen = true)
        } catch (e: Exception) {
            SkillExecutionResult("Could not open $label: ${e.message}", false)
        }
    }

    private fun openUrl(raw: String): SkillExecutionResult {
        var url = raw.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://$url"
        }
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            SkillExecutionResult("Opened $url.", true, mayChangeScreen = true)
        } catch (e: Exception) {
            SkillExecutionResult("No browser could open $url: ${e.message}", false)
        }
    }

    private fun openMaps(query: String): SkillExecutionResult {
        val uri = if (query.isBlank()) Uri.parse("geo:0,0") else Uri.parse("geo:0,0?q=${Uri.encode(query)}")
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            SkillExecutionResult(if (query.isBlank()) "Opened Maps." else "Searching Maps for $query.", true, mayChangeScreen = true)
        } catch (_: Exception) {
            openUrl("https://maps.google.com/?q=${Uri.encode(query)}")
        }
    }

    private fun readNotifications(filter: String): SkillExecutionResult {
        val svc = PhoneAiNotificationService.instance
        if (svc == null) {
            return if (PermissionHelper.notificationListenerEnabled(context)) {
                SkillExecutionResult("Notification reader is binding; try again in a second.", false)
            } else {
                SkillExecutionResult("Notification Access is off. Enable Phone AI under Settings > Notification Access to read & reply to notifications.", false)
            }
        }
        val list = svc.listActive(limit = 20).let { all ->
            val f = filter.trim().lowercase()
            if (f.isBlank() || f == "all") all else all.filter {
                it.appName.lowercase().contains(f) || it.title.lowercase().contains(f) || it.text.lowercase().contains(f)
            }
        }
        if (list.isEmpty()) {
            return SkillExecutionResult(
                if (filter.isBlank()) "No active notifications right now." else "No notifications matching \"$filter\".",
            )
        }
        val lines = list.take(12).joinToString("\n") { n ->
            val replyTag = if (n.canReply) " [can reply]" else ""
            "• [${n.appName} ${n.formattedTime()}$replyTag] ${n.title}: ${n.text.replace('\n', ' ').take(120)}"
        }
        return SkillExecutionResult("Active notifications (${list.size}):\n$lines")
    }

    private fun replyNotification(query: String, replyText: String): SkillExecutionResult {
        val svc = PhoneAiNotificationService.instance
            ?: return SkillExecutionResult("Notification Access is off. Enable it in Permissions first.", false)
        val msg = svc.replyTo(query, replyText)
        return SkillExecutionResult(msg, !msg.startsWith("Could not"))
    }

    private fun dismissNotification(query: String): SkillExecutionResult {
        val svc = PhoneAiNotificationService.instance
            ?: return SkillExecutionResult("Notification Access is off. Enable it in Permissions first.", false)
        val msg = if (query.isBlank() || query.equals("all", ignoreCase = true)) {
            svc.dismissAllClearable()
        } else {
            svc.dismissMatching(query)
        }
        return SkillExecutionResult(msg)
    }

    private fun openNotification(query: String): SkillExecutionResult {
        val svc = PhoneAiNotificationService.instance
            ?: return SkillExecutionResult("Notification Access is off. Enable it in Permissions first.", false)
        val msg = svc.openMatching(query)
        return SkillExecutionResult(msg, !msg.startsWith("No ") && !msg.startsWith("Could not"), mayChangeScreen = true)
    }

    private suspend fun callWithMemory(target: String, direct: Boolean): SkillExecutionResult {
        val resolved = memory.resolveAlias(target)
        return SkillExecutionResult(dataTools.callTarget(resolved, directIfPermitted = direct), mayChangeScreen = true)
    }

    private suspend fun sendSmsWithMemory(recipient: String, body: String, direct: Boolean): SkillExecutionResult {
        val resolved = memory.resolveAlias(recipient)
        return SkillExecutionResult(dataTools.sendOrComposeSms(resolved, body, sendDirectly = direct), mayChangeScreen = !direct)
    }

    private fun requireService(
        changedUi: Boolean = false,
        block: (PhoneAiAccessibilityService) -> String,
    ): SkillExecutionResult {
        val service = PhoneAiAccessibilityService.instance ?: return accessibilityNeeded()
        val msg = block(service)
        val ok = !msg.startsWith("I could not") && !msg.startsWith("No text field") && !msg.startsWith("Could not")
        return SkillExecutionResult(msg, ok, mayChangeScreen = changedUi && ok)
    }

    private fun global(
        success: String,
        changedUi: Boolean = false,
        block: (PhoneAiAccessibilityService) -> Boolean,
    ): SkillExecutionResult {
        val service = PhoneAiAccessibilityService.instance ?: return accessibilityNeeded()
        return if (block(service)) {
            SkillExecutionResult(success, true, mayChangeScreen = changedUi)
        } else {
            SkillExecutionResult("Android did not allow that global action on this OS version/screen.", false)
        }
    }

    private fun accessibilityNeeded(): SkillExecutionResult = SkillExecutionResult(
        "Phone AI Accessibility is off. Open Onboarding / Settings > Accessibility > Phone AI and turn it on.",
        success = false,
    )

    private fun helpText(): String = """
        Phone AI — Advanced Local Assistant
        
        I can execute single or multi-step tasks across your whole phone:
        • Apps & Web: "open YouTube and search lo-fi beats", "open Chrome", "search weather"
        • Screen & OCR: "what's on my screen", "summarize screen", "list controls", "tap #3", "tap Settings", "scroll to Battery", "take a screenshot"
        • Typing & Clipboard: "type hello into search", "copy screen", "paste", "what's in clipboard"
        • Notifications: "read my notifications", "reply to Mom saying on my way", "clear all notifications"
        • Calls, Contacts & SMS: "call Mom", "find contact Rahul", "read my SMS", "text Alex I'll be late"
        • Calendar & Clock: "what's on my calendar", "add event Dentist tomorrow at 4pm", "set alarm for 7:30 am", "set timer for 5 minutes"
        • Hardware & Media: "turn on flashlight", "set media volume to 60%", "pause music", "next song", "check device status"
        • Memory & Routines: "remember Mom is +91...", "run Morning Briefing", "save routine ..."
        
        For full local generative reasoning, download a LiteRT-LM model in the Models tab or connect a local Ollama server.
    """.trimIndent()
}
