package com.phoneai.assistant.skills

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Telephony
import android.telephony.SmsManager
import android.view.KeyEvent
import com.phoneai.assistant.data.PermissionHelper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class ContactHit(
    val name: String,
    val phone: String,
    val email: String = "",
)

class PhoneDataTools(
    private val context: Context,
    private val inspector: DeviceInspector = DeviceInspector(context),
) {
    @Volatile
    private var torchEnabled: Boolean = false

    fun findContacts(query: String, limit: Int = 8): List<ContactHit> {
        if (!PermissionHelper.contactsGranted(context)) return emptyList()
        val q = query.trim().lowercase()
        val results = mutableListOf<ContactHit>()
        val seen = HashSet<String>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        val selection = if (q.isNotBlank()) {
            "LOWER(${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME}) LIKE ?"
        } else {
            null
        }
        val args = if (q.isNotBlank()) arrayOf("%$q%") else null
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            args,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && results.size < limit) {
                val name = cursor.getString(nameIdx)?.trim().orEmpty()
                val num = cursor.getString(numIdx)?.trim().orEmpty()
                val normalized = num.filter { it.isDigit() || it == '+' }
                if (name.isNotBlank() && normalized.isNotBlank() && seen.add("$name|$normalized")) {
                    results.add(ContactHit(name = name, phone = num))
                }
            }
        }
        return results
    }

    fun formatContactsReport(query: String): String {
        if (!PermissionHelper.contactsGranted(context)) {
            return "Contacts permission is off. Enable Contacts in Permissions so I can look up \"$query\"."
        }
        val hits = findContacts(query)
        if (hits.isEmpty()) return "No contacts found matching \"$query\"."
        return hits.joinToString("\n") { "• ${it.name}: ${it.phone}" }
    }

    fun resolvePhoneOrContact(target: String): Pair<String, String?> {
        val raw = target.trim()
        val digitsOnly = raw.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        if (digitsOnly.length >= 3 && raw.any { it.isDigit() } && !raw.any { it.isLetter() }) {
            return digitsOnly to null
        }
        val hit = findContacts(raw, limit = 1).firstOrNull()
        return if (hit != null) {
            hit.phone.filter { it.isDigit() || it == '+' } to hit.name
        } else {
            digitsOnly to null
        }
    }

    fun callTarget(target: String, directIfPermitted: Boolean): String {
        val (number, contactName) = resolvePhoneOrContact(target)
        if (number.isBlank()) {
            return if (!PermissionHelper.contactsGranted(context)) {
                "I could not find a phone number in \"$target\", and Contacts permission is off."
            } else {
                "I could not find a contact or phone number for \"$target\"."
            }
        }
        val label = contactName?.let { "$it ($number)" } ?: number
        val canDirect = directIfPermitted && PermissionHelper.callPhoneGranted(context)
        val action = if (canDirect) Intent.ACTION_CALL else Intent.ACTION_DIAL
        return try {
            val intent = Intent(action, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            if (canDirect) {
                "Calling $label."
            } else {
                "Opened the dialer for $label."
            }
        } catch (e: Exception) {
            "Could not start call/dialer: ${e.message}"
        }
    }

    fun readRecentSms(query: String = "", limit: Int = 8): String {
        if (!PermissionHelper.smsReadGranted(context)) {
            return "SMS permission is off. Enable SMS access in Permissions to read messages."
        }
        val q = query.trim().lowercase()
        val items = mutableListOf<String>()
        val fmt = SimpleDateFormat("MMM d HH:mm", Locale.getDefault())
        try {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                null,
                null,
                "${Telephony.Sms.DATE} DESC",
            )?.use { cursor ->
                val addrIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                while (cursor.moveToNext() && items.size < limit) {
                    val addr = cursor.getString(addrIdx).orEmpty()
                    val body = cursor.getString(bodyIdx).orEmpty().trim()
                    val ts = cursor.getLong(dateIdx)
                    if (q.isNotBlank() &&
                        !addr.lowercase().contains(q) &&
                        !body.lowercase().contains(q)
                    ) {
                        continue
                    }
                    items.add("• [$addr • ${fmt.format(Date(ts))}]: ${body.take(180)}")
                }
            }
        } catch (e: Exception) {
            return "Could not read SMS inbox: ${e.message}"
        }
        return if (items.isEmpty()) {
            if (q.isBlank()) "Your SMS inbox is empty." else "No recent SMS matching \"$query\"."
        } else {
            "Recent SMS messages:\n" + items.joinToString("\n")
        }
    }

    fun sendOrComposeSms(recipient: String, message: String, sendDirectly: Boolean): String {
        val (number, contactName) = resolvePhoneOrContact(recipient)
        if (number.isBlank()) {
            return if (!PermissionHelper.contactsGranted(context)) {
                "I could not find \"$recipient\". Allow Contacts permission or provide a phone number."
            } else {
                "Could not find a contact or phone number for \"$recipient\"."
            }
        }
        val label = contactName?.let { "$it ($number)" } ?: number
        if (sendDirectly && PermissionHelper.smsSendGranted(context) && message.isNotBlank()) {
            return try {
                @Suppress("DEPRECATION")
                val manager = if (Build.VERSION.SDK_INT >= 31) {
                    context.getSystemService(SmsManager::class.java)
                } else {
                    SmsManager.getDefault()
                }
                val parts = manager.divideMessage(message)
                if (parts.size > 1) {
                    manager.sendMultipartTextMessage(number, null, parts, null, null)
                } else {
                    manager.sendTextMessage(number, null, message, null, null)
                }
                "Sent SMS to $label: \"$message\"."
            } catch (e: Exception) {
                "Direct SMS failed (${e.message}); opening SMS app instead.\n" + composeSmsIntent(number, label, message)
            }
        }
        return composeSmsIntent(number, label, message)
    }

    private fun composeSmsIntent(number: String, label: String, message: String): String {
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}")).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Opened SMS composer for $label."
        } catch (e: Exception) {
            "Could not open SMS app: ${e.message}"
        }
    }

    fun readUpcomingEvents(daysAhead: Int = 3, query: String = ""): String {
        if (!PermissionHelper.calendarReadGranted(context)) {
            return "Calendar permission is off. Enable Calendar in Permissions to view your schedule."
        }
        val now = System.currentTimeMillis()
        val end = now + daysAhead.coerceIn(1, 30) * 24L * 60L * 60L * 1000L
        val fmt = SimpleDateFormat("EEE MMM d, HH:mm", Locale.getDefault())
        val q = query.trim().lowercase()
        val lines = mutableListOf<String>()
        try {
            val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
            android.content.ContentUris.appendId(uriBuilder, now)
            android.content.ContentUris.appendId(uriBuilder, end)
            context.contentResolver.query(
                uriBuilder.build(),
                arrayOf(
                    CalendarContract.Instances.TITLE,
                    CalendarContract.Instances.BEGIN,
                    CalendarContract.Instances.EVENT_LOCATION,
                ),
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { cursor ->
                val titleIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
                val beginIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
                val locIdx = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_LOCATION)
                while (cursor.moveToNext() && lines.size < 12) {
                    val title = cursor.getString(titleIdx)?.trim().orEmpty().ifBlank { "(Untitled)" }
                    val begin = cursor.getLong(beginIdx)
                    val loc = cursor.getString(locIdx)?.trim().orEmpty()
                    if (q.isNotBlank() && !title.lowercase().contains(q) && !loc.lowercase().contains(q)) {
                        continue
                    }
                    val where = if (loc.isNotBlank()) " @ $loc" else ""
                    lines.add("• ${fmt.format(Date(begin))} — $title$where")
                }
            }
        } catch (e: Exception) {
            return "Could not query calendar: ${e.message}"
        }
        return if (lines.isEmpty()) {
            "No upcoming events found in the next $daysAhead day(s)."
        } else {
            "Upcoming schedule:\n" + lines.joinToString("\n")
        }
    }

    fun createCalendarEvent(title: String, startMs: Long, durationMinutes: Int = 60): String {
        val cleanTitle = title.trim().ifBlank { "Phone AI Event" }
        val endMs = startMs + durationMinutes.coerceAtLeast(15) * 60_000L
        if (PermissionHelper.calendarWriteGranted(context) && PermissionHelper.calendarReadGranted(context)) {
            val calId = primaryCalendarId()
            if (calId != null) {
                return try {
                    val values = ContentValues().apply {
                        put(CalendarContract.Events.DTSTART, startMs)
                        put(CalendarContract.Events.DTEND, endMs)
                        put(CalendarContract.Events.TITLE, cleanTitle)
                        put(CalendarContract.Events.CALENDAR_ID, calId)
                        put(CalendarContract.Events.EVENT_TIMEZONE, java.util.TimeZone.getDefault().id)
                    }
                    context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
                    val fmt = SimpleDateFormat("EEE MMM d, HH:mm", Locale.getDefault())
                    "Added calendar event \"$cleanTitle\" for ${fmt.format(Date(startMs))}."
                } catch (_: Exception) {
                    openCalendarInsert(cleanTitle, startMs, endMs)
                }
            }
        }
        return openCalendarInsert(cleanTitle, startMs, endMs)
    }

    private fun primaryCalendarId(): Long? {
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY),
            "${CalendarContract.Calendars.VISIBLE} = 1",
            null,
            null,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
            val primIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.IS_PRIMARY)
            var fallback: Long? = null
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idIdx)
                if (fallback == null) fallback = id
                if (cursor.getInt(primIdx) == 1) return id
            }
            return fallback
        }
        return null
    }

    private fun openCalendarInsert(title: String, startMs: Long, endMs: Long): String {
        return try {
            val intent = Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, title)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            "Opened Calendar to create \"$title\"."
        } catch (e: Exception) {
            "Could not open Calendar: ${e.message}"
        }
    }

    fun setAlarm(hour24: Int, minute: Int, label: String = ""): String {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour24.coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
                if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            String.format(Locale.getDefault(), "Set alarm for %02d:%02d%s.", hour24, minute, if (label.isNotBlank()) " ($label)" else "")
        } catch (e: Exception) {
            "Could not set alarm: ${e.message}"
        }
    }

    fun setTimer(seconds: Int, label: String = ""): String {
        if (seconds <= 0) return "Timer duration must be greater than 0 seconds."
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                if (label.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Started timer for ${formatDuration(seconds)}${if (label.isNotBlank()) " ($label)" else ""}."
        } catch (e: Exception) {
            "Could not set timer: ${e.message}"
        }
    }

    fun setFlashlight(enable: Boolean?): String {
        val camId = inspector.findFlashCameraId()
            ?: return "No camera flash hardware found on this device."
        val target = enable ?: !torchEnabled
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return try {
            cm.setTorchMode(camId, target)
            torchEnabled = target
            if (target) "Turned flashlight ON." else "Turned flashlight OFF."
        } catch (e: Exception) {
            "Could not change flashlight: ${e.message}"
        }
    }

    fun controlVolume(streamName: String, mode: String, percent: Int? = null): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = when (streamName.lowercase()) {
            "ring", "ringer" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "call" -> AudioManager.STREAM_VOICE_CALL
            else -> AudioManager.STREAM_MUSIC
        }
        return try {
            when (mode.lowercase()) {
                "mute" -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    "Muted $streamName volume."
                }
                "unmute" -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    "Unmuted $streamName volume."
                }
                "up" -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    "Increased $streamName volume."
                }
                "down" -> {
                    am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    "Decreased $streamName volume."
                }
                "set" -> {
                    val p = (percent ?: 50).coerceIn(0, 100)
                    val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
                    val level = ((p / 100f) * max).roundToInt().coerceIn(0, max)
                    am.setStreamVolume(stream, level, AudioManager.FLAG_SHOW_UI)
                    "Set $streamName volume to $p%."
                }
                else -> "Current audio status: ${inspector.audioSummary()}"
            }
        } catch (e: SecurityException) {
            "Android blocked changing ringer/DND volume without Do Not Disturb access (${e.message})."
        }
    }

    fun mediaControl(command: String): String {
        val keyCode = when (command.lowercase()) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return "Sent media command: $command."
    }

    fun readClipboard(): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        return if (text.isBlank()) {
            "Clipboard is empty (or Android restricts background clipboard reading until Phone AI is in focus)."
        } else {
            "Clipboard contains:\n$text"
        }
    }

    fun writeClipboard(text: String): String {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Phone AI", text))
        return "Copied to clipboard: \"${text.take(80)}\"."
    }

    fun searchRecentMedia(query: String = "", limit: Int = 8): String {
        if (!PermissionHelper.mediaGranted(context)) {
            return "Media/Photos permission is off. Enable Photos/Media in Permissions to search files."
        }
        val q = query.trim().lowercase()
        val fmt = SimpleDateFormat("MMM d HH:mm", Locale.getDefault())
        val items = mutableListOf<String>()
        try {
            val cols = arrayOf(
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.RELATIVE_PATH,
            )
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                cols,
                null,
                null,
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val dateIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val pathIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
                while (cursor.moveToNext() && items.size < limit) {
                    val name = cursor.getString(nameIdx).orEmpty()
                    val rel = cursor.getString(pathIdx).orEmpty()
                    val ts = cursor.getLong(dateIdx) * 1000L
                    if (q.isNotBlank() && !name.lowercase().contains(q) && !rel.lowercase().contains(q)) {
                        continue
                    }
                    items.add("• $name ($rel • ${fmt.format(Date(ts))})")
                }
            }
        } catch (e: Exception) {
            return "Could not query media store: ${e.message}"
        }
        return if (items.isEmpty()) {
            "No recent images matched \"$query\"."
        } else {
            "Recent photos & screenshots:\n" + items.joinToString("\n")
        }
    }

    fun composeEmail(to: String, subject: String, body: String): String {
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(to)}")).apply {
                if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
                if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Opened email composer${if (to.isNotBlank()) " for $to" else ""}."
        } catch (e: Exception) {
            "Could not open email app: ${e.message}"
        }
    }

    fun shareText(text: String): String {
        return try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            val chooser = Intent.createChooser(send, "Share via Phone AI").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            "Opened Android Share sheet."
        } catch (e: Exception) {
            "Could not open Share sheet: ${e.message}"
        }
    }

    private fun formatDuration(totalSeconds: Int): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return buildList {
            if (h > 0) add("${h}h")
            if (m > 0) add("${m}m")
            if (s > 0 || isEmpty()) add("${s}s")
        }.joinToString(" ")
    }
}
