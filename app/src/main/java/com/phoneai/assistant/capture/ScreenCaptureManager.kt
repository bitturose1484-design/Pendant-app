package com.phoneai.assistant.capture

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager

/**
 * Owns one optional, user-approved MediaProjection session.
 *
 * Android only permits this manager to be started by the visible
 * [ScreenCaptureForegroundService] after the system consent dialog. Frames stay
 * strictly in memory and are converted into a single transient [Bitmap] only
 * when the user asks Phone AI to visually read/OCR the current screen.
 */
object ScreenCaptureManager {
    @Volatile
    var hasUserConsent: Boolean = false
        private set

    val isCapturing: Boolean
        get() = hasUserConsent && projection != null && virtualDisplay != null

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var projectionStoppedListener: (() -> Unit)? = null

    fun start(
        context: Context,
        resultCode: Int,
        resultData: Intent,
        onProjectionStopped: () -> Unit,
    ): String {
        if (resultCode != Activity.RESULT_OK) {
            return "Screen capture was not granted. Accessibility reading remains available."
        }
        stop()
        return try {
            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val newProjection = manager.getMediaProjection(resultCode, resultData)
                ?: return "Could not start screen capture."

            synchronized(this) {
                projection = newProjection
                projectionStoppedListener = onProjectionStopped
                hasUserConsent = true
            }
            newProjection.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        val listener = synchronized(this@ScreenCaptureManager) {
                            clearLocked(expectedProjection = newProjection)?.listener
                        }
                        listener?.invoke()
                    }
                },
                Handler(Looper.getMainLooper()),
            )

            if (startVirtualDisplay(context, newProjection)) {
                "Screen capture + local OCR is active. Tap Stop in the notification anytime."
            } else {
                "Screen capture ended before starting. Accessibility reading still works."
            }
        } catch (e: Exception) {
            stop()
            "Could not start screen capture (${e.message}). Accessibility reading still works."
        }
    }

    /** Captures a single in-memory snapshot for on-device OCR. Caller should recycle when done. */
    fun captureLatestBitmap(): Bitmap? {
        val reader = synchronized(this) {
            if (!isCapturing) return null
            imageReader
        } ?: return null

        val image: Image = try {
            reader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return null

        return try {
            val plane = image.planes.firstOrNull() ?: return null
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val paddedBitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888,
            )
            paddedBitmap.copyPixelsFromBuffer(buffer)
            if (paddedBitmap.width == image.width && paddedBitmap.height == image.height) {
                paddedBitmap
            } else {
                val cropped = Bitmap.createBitmap(paddedBitmap, 0, 0, image.width, image.height)
                paddedBitmap.recycle()
                cropped
            }
        } catch (_: Exception) {
            null
        } finally {
            image.close()
        }
    }

    fun stop() {
        val oldProjection = synchronized(this) { clearLocked()?.projection }
        oldProjection?.stop()
    }

    fun statusText(): String = if (isCapturing) {
        "Optional screen capture + on-device OCR is active."
    } else {
        "Screen capture is off. Accessibility node trees are the primary view of the screen."
    }

    private fun startVirtualDisplay(context: Context, mediaProjection: MediaProjection): Boolean {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val (width, height) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
        val dpi = context.resources.configuration.densityDpi
        val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        try {
            val display = mediaProjection.createVirtualDisplay(
                "phone-ai-optional-capture",
                width,
                height,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                Handler(Looper.getMainLooper()),
            )
            return synchronized(this) {
                if (projection !== mediaProjection) {
                    display.release()
                    reader.close()
                    false
                } else {
                    imageReader = reader
                    virtualDisplay = display
                    true
                }
            }
        } catch (e: Exception) {
            reader.close()
            throw e
        }
    }

    private fun clearLocked(expectedProjection: MediaProjection? = null): Cleanup? {
        if (expectedProjection != null && projection !== expectedProjection) return null
        if (projection == null && virtualDisplay == null && imageReader == null) return null

        val cleanup = Cleanup(projection, projectionStoppedListener)
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        projection = null
        projectionStoppedListener = null
        hasUserConsent = false
        return cleanup
    }

    private data class Cleanup(
        val projection: MediaProjection?,
        val listener: (() -> Unit)?,
    )
}
