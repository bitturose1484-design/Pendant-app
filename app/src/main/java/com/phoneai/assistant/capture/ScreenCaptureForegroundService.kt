package com.phoneai.assistant.capture

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.phoneai.assistant.MainActivity
import com.phoneai.assistant.R

/**
 * The only component allowed to own a MediaProjection session. Its persistent
 * notification makes optional screen capture apparent and gives the user a
 * one-tap stop control.
 */
class ScreenCaptureForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val wasCapturing = ScreenCaptureManager.isCapturing
                ScreenCaptureManager.stop()
                if (wasCapturing) {
                    announce("Screen capture stopped. Accessibility text reading remains available.")
                }
                stopForegroundCompat()
                stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_START -> startCapture(intent, startId)
            else -> {
                stopForegroundCompat()
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // This is a best-effort cleanup for service destruction. It does not
        // invoke the projection callback again because the manager clears its
        // references before calling MediaProjection.stop().
        ScreenCaptureManager.stop()
        super.onDestroy()
    }

    private fun startCapture(intent: Intent, startId: Int) {
        createChannel()
        // Start the dedicated FGS before calling getMediaProjection() or
        // createVirtualDisplay(), as required on Android 14+.
        startForegroundCompat()

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData = intent.captureResultData()
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            announce("Screen capture was not granted. I will keep using Accessibility node text instead.")
            stopForegroundCompat()
            stopSelf(startId)
            return
        }

        val status = ScreenCaptureManager.start(
            context = this,
            resultCode = resultCode,
            resultData = resultData,
            onProjectionStopped = {
                announce("Screen capture was stopped by Android or the user.")
                stopForegroundCompat()
                stopSelf()
            },
        )
        announce(status)
        if (!ScreenCaptureManager.isCapturing) {
            stopForegroundCompat()
            stopSelf(startId)
        }
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.capture_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.capture_notification_channel_desc)
            },
        )
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(getString(R.string.capture_notification_title))
        .setContentText(getString(R.string.capture_notification_text))
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .addAction(
            R.drawable.ic_notification,
            getString(R.string.capture_notification_stop),
            PendingIntent.getService(
                this,
                1,
                Intent(this, ScreenCaptureForegroundService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .setOngoing(true)
        .setSilent(true)
        .build()

    private fun announce(message: String) {
        sendBroadcast(
            Intent(ScreenCaptureConsentActivity.ACTION_CAPTURE_RESULT)
                .setPackage(packageName)
                .putExtra(ScreenCaptureConsentActivity.EXTRA_MESSAGE, message),
        )
    }

    @Suppress("DEPRECATION")
    private fun Intent.captureResultData(): Intent? = if (Build.VERSION.SDK_INT >= 33) {
        getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
    } else {
        getParcelableExtra(EXTRA_RESULT_DATA)
    }

    companion object {
        private const val ACTION_START = "com.phoneai.assistant.capture.START"
        private const val ACTION_STOP = "com.phoneai.assistant.capture.STOP"
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "phone_ai_screen_capture"
        private const val NOTIFICATION_ID = 42

        fun start(context: Context, resultCode: Int, resultData: Intent) {
            context.startForegroundService(
                Intent(context, ScreenCaptureForegroundService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_RESULT_CODE, resultCode)
                    .putExtra(EXTRA_RESULT_DATA, resultData),
            )
        }
    }
}
