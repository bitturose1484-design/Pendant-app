package com.phoneai.assistant.notifications

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.RemoteInput
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PhoneNotification(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val postTimeMs: Long,
    val clearable: Boolean,
    val canReply: Boolean,
    val actionTitles: List<String>,
) {
    fun formattedTime(): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(postTimeMs))
}

class PhoneAiNotificationService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        if (instance == this) instance = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        if (instance == this) instance = null
        super.onDestroy()
    }

    fun listActive(limit: Int = 25): List<PhoneNotification> {
        val sbns = try {
            activeNotifications ?: emptyArray()
        } catch (_: SecurityException) {
            return emptyList()
        }
        val pm = applicationContext.packageManager
        return sbns
            .asSequence()
            .filter { it.packageName != packageName }
            .sortedByDescending { it.postTime }
            .mapNotNull { sbn -> toPhoneNotification(sbn, pm) }
            .take(limit)
            .toList()
    }

    fun dismissMatching(query: String): String {
        val matches = findMatchingSbns(query)
        if (matches.isEmpty()) {
            return "No active notification matches \"$query\"."
        }
        var dismissed = 0
        for (sbn in matches) {
            if (sbn.isClearable) {
                cancelNotification(sbn.key)
                dismissed++
            }
        }
        return if (dismissed > 0) {
            "Dismissed $dismissed notification(s) matching \"$query\"."
        } else {
            "Found matching notification(s), but Android marks them ongoing/unclearable."
        }
    }

    fun dismissAllClearable(): String {
        val sbns = try {
            activeNotifications ?: emptyArray()
        } catch (_: SecurityException) {
            return "Notification access is not active."
        }
        var dismissed = 0
        for (sbn in sbns) {
            if (sbn.packageName != packageName && sbn.isClearable) {
                cancelNotification(sbn.key)
                dismissed++
            }
        }
        return if (dismissed > 0) {
            "Cleared $dismissed clearable notification(s)."
        } else {
            "No clearable notifications to dismiss."
        }
    }

    fun replyTo(query: String, replyText: String): String {
        if (replyText.isBlank()) return "Reply text cannot be empty."
        val sbn = findMatchingSbns(query).firstOrNull { findReplyAction(it) != null }
            ?: return "Could not find a replyable notification matching \"$query\"."
        val (action, remoteInput) = findReplyAction(sbn)
            ?: return "That notification does not support quick reply."
        return try {
            val intent = Intent()
            val bundle = Bundle().apply {
                putCharSequence(remoteInput.resultKey, replyText)
            }
            android.app.RemoteInput.addResultsToIntent(arrayOf(remoteInput), intent, bundle)
            action.actionIntent.send(applicationContext, 0, intent)
            val title = sbn.notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            "Sent reply to ${title.ifBlank { sbn.packageName }}."
        } catch (e: PendingIntent.CanceledException) {
            "Could not send reply: the notification action expired."
        } catch (e: Exception) {
            "Could not send reply: ${e.message}"
        }
    }

    fun openMatching(query: String): String {
        val sbn = findMatchingSbns(query).firstOrNull()
            ?: return "No notification matches \"$query\"."
        val pi = sbn.notification.contentIntent
            ?: return "That notification has no open action."
        return try {
            pi.send()
            "Opened notification from ${appLabel(sbn.packageName)}."
        } catch (e: Exception) {
            "Could not open notification: ${e.message}"
        }
    }

    private fun findMatchingSbns(query: String): List<StatusBarNotification> {
        val q = query.trim().lowercase()
        val sbns = try {
            activeNotifications ?: emptyArray()
        } catch (_: SecurityException) {
            return emptyList()
        }
        return sbns
            .asSequence()
            .filter { it.packageName != packageName }
            .sortedByDescending { it.postTime }
            .filter { sbn ->
                if (q.isBlank() || q == "latest" || q == "last") return@filter true
                val extras = sbn.notification.extras
                val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
                val big = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
                val label = appLabel(sbn.packageName)
                title.lowercase().contains(q) ||
                    text.lowercase().contains(q) ||
                    big.lowercase().contains(q) ||
                    label.lowercase().contains(q) ||
                    sbn.packageName.lowercase().contains(q)
            }
            .toList()
    }

    private fun toPhoneNotification(
        sbn: StatusBarNotification,
        pm: android.content.pm.PackageManager,
    ): PhoneNotification? {
        val extras = sbn.notification.extras ?: Bundle.EMPTY
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().trim()
        val shortText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty().trim()
        val body = bigText.ifBlank { shortText }.ifBlank { subText }
        if (title.isBlank() && body.isBlank()) return null

        val appName = try {
            val info = pm.getApplicationInfo(sbn.packageName, 0)
            pm.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            sbn.packageName.substringAfterLast('.')
        }
        val actionTitles = sbn.notification.actions
            ?.mapNotNull { it.title?.toString()?.trim()?.takeIf(String::isNotBlank) }
            .orEmpty()

        return PhoneNotification(
            key = sbn.key,
            packageName = sbn.packageName,
            appName = appName,
            title = title,
            text = body.take(400),
            postTimeMs = sbn.postTime,
            clearable = sbn.isClearable,
            canReply = findReplyAction(sbn) != null,
            actionTitles = actionTitles,
        )
    }

    private fun findReplyAction(
        sbn: StatusBarNotification,
    ): Pair<Notification.Action, android.app.RemoteInput>? {
        val actions = sbn.notification.actions ?: return null
        for (action in actions) {
            val inputs = action.remoteInputs ?: continue
            val input = inputs.firstOrNull { it.allowFreeFormInput } ?: inputs.firstOrNull()
            if (input != null && action.actionIntent != null) {
                return action to input
            }
        }
        return null
    }

    private fun appLabel(pkg: String): String = try {
        val pm = applicationContext.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) {
        pkg
    }

    companion object {
        @Volatile
        var instance: PhoneAiNotificationService? = null
            private set

        val isConnected: Boolean get() = instance != null
    }
}
