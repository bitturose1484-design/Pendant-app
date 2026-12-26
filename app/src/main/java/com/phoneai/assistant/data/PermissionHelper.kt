package com.phoneai.assistant.data

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import com.phoneai.assistant.accessibility.PhoneAiAccessibilityService
import com.phoneai.assistant.capture.ScreenCaptureManager
import com.phoneai.assistant.notifications.PhoneAiNotificationService

object PermissionHelper {

    data class PermissionStatus(
        val accessibilityOn: Boolean = false,
        val notificationAccessOn: Boolean = false,
        val micOn: Boolean = false,
        val notificationsOn: Boolean = true,
        val overlayOn: Boolean = false,
        val screenCaptureOn: Boolean = false,
        val contactsOn: Boolean = false,
        val phoneOn: Boolean = false,
        val smsOn: Boolean = false,
        val calendarOn: Boolean = false,
        val mediaOn: Boolean = false,
    ) {
        val grantedCount: Int
            get() = listOf(
                accessibilityOn,
                notificationAccessOn,
                micOn,
                notificationsOn,
                overlayOn,
                screenCaptureOn,
                contactsOn,
                phoneOn,
                smsOn,
                calendarOn,
                mediaOn,
            ).count { it }

        val totalCount: Int = 11
    }

    fun snapshot(context: Context): PermissionStatus = PermissionStatus(
        accessibilityOn = accessibilityEnabled(context),
        notificationAccessOn = notificationListenerEnabled(context),
        micOn = microphoneGranted(context),
        notificationsOn = notificationsGranted(context),
        overlayOn = overlayGranted(context),
        screenCaptureOn = ScreenCaptureManager.hasUserConsent,
        contactsOn = contactsGranted(context),
        phoneOn = callPhoneGranted(context),
        smsOn = smsGranted(context),
        calendarOn = calendarGranted(context),
        mediaOn = mediaGranted(context),
    )

    fun microphoneGranted(context: Context): Boolean =
        hasPermission(context, Manifest.permission.RECORD_AUDIO)

    fun notificationsGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || hasPermission(context, Manifest.permission.POST_NOTIFICATIONS)

    fun overlayGranted(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun contactsGranted(context: Context): Boolean =
        hasPermission(context, Manifest.permission.READ_CONTACTS)

    fun callPhoneGranted(context: Context): Boolean =
        hasPermission(context, Manifest.permission.CALL_PHONE)

    fun smsReadGranted(context: Context): Boolean =
        hasPermission(context, Manifest.permission.READ_SMS)

    fun smsSendGranted(context: Context): Boolean =
        hasPermission(context, Manifest.permission.SEND_SMS)

    fun smsGranted(context: Context): Boolean =
        smsReadGranted(context) || smsSendGranted(context)

    fun calendarReadGranted(context: Context): Boolean =
        hasPermission(context, Manifest.permission.READ_CALENDAR)

    fun calendarWriteGranted(context: Context): Boolean =
        hasPermission(context, Manifest.permission.WRITE_CALENDAR)

    fun calendarGranted(context: Context): Boolean =
        calendarReadGranted(context) && calendarWriteGranted(context)

    fun mediaGranted(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 33) {
        hasPermission(context, Manifest.permission.READ_MEDIA_IMAGES)
    } else {
        hasPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun accessibilityEnabled(context: Context): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        val expected = "${context.packageName}/${PhoneAiAccessibilityService::class.java.name}"
        return enabled.any { info ->
            val id = info.resolveInfo.serviceInfo.let { "${it.packageName}/${it.name}" }
            id == expected || info.resolveInfo.serviceInfo.packageName == context.packageName
        } || PhoneAiAccessibilityService.isConnected
    }

    fun notificationListenerEnabled(context: Context): Boolean {
        if (PhoneAiNotificationService.isConnected) return true
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners",
        ).orEmpty()
        val cn = ComponentName(context, PhoneAiNotificationService::class.java).flattenToString()
        val shortCn = ComponentName(context, PhoneAiNotificationService::class.java).flattenToShortString()
        return enabled.contains(cn) || enabled.contains(shortCn)
    }

    fun accessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun notificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun overlaySettingsIntent(context: Context): Intent {
        val uri = Uri.parse("package:${context.packageName}")
        return Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun appSettingsIntent(context: Context): Intent {
        val uri = Uri.parse("package:${context.packageName}")
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun hasPermission(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
