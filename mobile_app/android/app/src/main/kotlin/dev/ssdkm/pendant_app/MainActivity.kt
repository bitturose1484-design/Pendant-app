package dev.ssdkm.pendant_app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import java.util.Locale

class MainActivity : FlutterActivity() {
    private val usb by lazy { UsbDiagnostics(this) }
    private val timer = Handler(Looper.getMainLooper())
    private val timeout = Runnable { finishSpeech(null, "timeout") }
    private var speech: SpeechRecognizer? = null
    private var pending: MethodChannel.Result? = null
    private var export: Pair<String, MethodChannel.Result>? = null
    private var tts: TextToSpeech? = null
    private var speaking: MethodChannel.Result? = null
    private var language = "en-IN"
    private var foreground = false

    override fun configureFlutterEngine(engine: FlutterEngine) {
        super.configureFlutterEngine(engine)
        MethodChannel(engine.dartExecutor.binaryMessenger, "dev.ssdkm/phone").setMethodCallHandler { call, result ->
            when (call.method) {
                "usb.open" -> usb.open(result)
                "usb.exchange" -> usb.exchange(call.arguments as String, result)
                "usb.close" -> { usb.close(); result.success(null) }
                "listen" -> {
                    if (!foreground || pending != null) {
                        result.error("busy", null, null)
                    } else if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
                        result.error("unavailable", null, null)
                    } else {
                        stopPlayback()
                        language = call.arguments as String
                        pending = result
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 411)
                        } else startSpeech()
                    }
                }
                "cancel" -> {
                    finishSpeech(null, null)
                    stopPlayback()
                    result.success(null)
                }
                "speak" -> play(call.argument<String>("text").orEmpty(), call.argument<String>("language")!!, result)
                "export" -> {
                    if (export != null) {
                        result.error("busy", null, null)
                    } else {
                        export = (call.arguments as String) to result
                        try {
                            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "application/json"
                                putExtra(Intent.EXTRA_TITLE,"pendant-history.json")
                            }, 412)
                        } catch (_: Exception) {
                            export = null
                            result.error("storage", null, null)
                        }
                    }
                }
                else -> result.notImplemented()
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 412) return
        val (text, result) = export ?: return
        export = null
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null || uri.scheme != "content") {
            result.success(false)
            return
        }
        Thread {
            try {
                requireNotNull(contentResolver.openOutputStream(uri, "wt")).use {
                    it.write(text.toByteArray(Charsets.UTF_8))
                }
                runOnUiThread { result.success(true) }
            } catch (_: Exception) {
                runOnUiThread { result.error("storage", null, null) }
            }
        }.start()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != 411 || pending == null) return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            // Permission dialogs can briefly pause the activity.
            timer.postDelayed({ if (foreground) startSpeech() else finishSpeech(null,null) }, 250)
        } else finishSpeech(null, "denied")
    }

    private fun startSpeech() {
        val request = pending ?: return
        if (!foreground || Build.VERSION.SDK_INT < 31) return finishSpeech(null,"unavailable")
        try {
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            speech = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rms: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(results: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onError(error: Int) {
                    if (pending === request) finishSpeech(null, if (error == 12 || error == 13) "unavailable" else "speech")
                }
                override fun onResults(results: Bundle?) {
                    if (pending === request) finishSpeech(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull(), null)
                }
            })
            recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            })
            timer.postDelayed(timeout, 25000)
        } catch (_: Exception) { finishSpeech(null,"unavailable") }
    }

    private fun finishSpeech(text: String?, error: String?) {
        val reply = pending
        pending = null
        timer.removeCallbacks(timeout)
        speech?.cancel()
        speech?.destroy()
        speech = null
        if (error != null) reply?.error(error,null,null) else reply?.success(text)
    }

    private fun stopPlayback() {
        speaking?.success(null)
        speaking = null
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    private fun play(text: String, tag: String, result: MethodChannel.Result) {
        stopPlayback()
        if (!foreground) return result.success(null)
        speaking = result
        tts = TextToSpeech(this) { status ->
            timer.post {
                if (speaking !== result) return@post
                speaking = null
                val engine = tts
                val locale = Locale.forLanguageTag(tag)
                val voice = engine?.voices?.filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language }
                    ?.maxByOrNull { if (it.locale == locale) 1 else 0 }
                if (engine == null || status != TextToSpeech.SUCCESS || voice == null ||
                    engine.setVoice(voice) != TextToSpeech.SUCCESS ||
                    engine.speak(text.take(TextToSpeech.getMaxSpeechInputLength()), TextToSpeech.QUEUE_FLUSH, null, "reply") == TextToSpeech.ERROR
                ) result.error("voice",null,null) else result.success(null)
            }
        }
    }

    override fun onResume() { super.onResume(); foreground = true }
    override fun onPause() {
        foreground = false
        if (speech != null) finishSpeech(null, null)
        stopPlayback()
        super.onPause()
    }
    override fun onStop() {
        finishSpeech(null,null)
        super.onStop()
    }
    override fun onDestroy() {
        usb.close()
        finishSpeech(null,null)
        stopPlayback()
        export = null
        super.onDestroy()
    }
}
