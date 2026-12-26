package com.phoneai.assistant.capture

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

class ScreenCaptureConsentActivity : ComponentActivity() {

    private val launcher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val message = if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            try {
                // The service becomes foreground before it consumes this one-time
                // projection token. This is required for targetSdk 35 on Android 14+.
                ScreenCaptureForegroundService.start(this, result.resultCode, result.data!!)
                "Screen capture was approved. Starting the visible capture service…"
            } catch (e: Exception) {
                "Screen capture was approved, but the visible capture service could not start (${e.message})."
            }
        } else {
            "Screen capture was not granted. I will keep using Accessibility node text instead."
        }
        sendBroadcast(
            Intent(ACTION_CAPTURE_RESULT)
                .setPackage(packageName)
                .putExtra(EXTRA_MESSAGE, message),
        )
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        launcher.launch(mpm.createScreenCaptureIntent())
    }

    companion object {
        const val ACTION_CAPTURE_RESULT = "com.phoneai.assistant.CAPTURE_RESULT"
        const val EXTRA_MESSAGE = "message"

        fun start(context: Context) {
            context.startActivity(
                Intent(context, ScreenCaptureConsentActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
