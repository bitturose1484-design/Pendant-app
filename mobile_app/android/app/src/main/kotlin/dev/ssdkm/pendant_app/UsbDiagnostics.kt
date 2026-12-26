package dev.ssdkm.pendant_app

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.flutter.plugin.common.MethodChannel
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.Executors

/** Android USB host diagnostics for the reference C3 firmware. Call from the main thread. */
class UsbDiagnostics(private val activity: Activity) {
    private val main = Handler(Looper.getMainLooper())
    private var active: Session? = null

    fun open(result: MethodChannel.Result) {
        if (active != null) {
            result.error("busy", "Close the current USB session first.", null)
            return
        }
        val manager = activity.getSystemService(Context.USB_SERVICE) as? UsbManager
        if (manager == null) {
            result.error("unsupported", "USB host mode is unavailable.", null)
            return
        }
        val session = Session(manager, result)
        active = session
        session.start()
    }

    fun exchange(wire: String, result: MethodChannel.Result) {
        val session = active
        if (session == null) {
            result.error("disconnected", "Open USB diagnostics first.", null)
            return
        }
        session.exchange(wire, result)
    }

    fun close() {
        active?.stop("cancelled", "USB diagnostics closed.")
    }

    private inner class Session(
        private val manager: UsbManager,
        opening: MethodChannel.Result,
    ) {
        // Session transitions and result callbacks belong to the main thread.
        // Only the serial worker touches the USB connection.
        private val worker = Executors.newSingleThreadExecutor()
        private var port: Port? = null
        private var pending: MethodChannel.Result? = opening
        private var permission: PendingIntent? = null
        private var receiver: BroadcastReceiver? = null
        private val timeout = Runnable { stop("timeout", "USB permission request timed out.") }

        fun start() {
            worker.execute {
                try {
                    val devices = manager.deviceList.values.filter { it.compatible() }
                    if (devices.size != 1) {
                        fail("device", "Connect exactly one Espressif USB Serial/JTAG board.")
                        return@execute
                    }
                    val device = devices.single()
                    if (manager.hasPermission(device)) {
                        connect(device)
                    } else {
                        main.post { if (active === this) requestPermission(device) }
                    }
                } catch (_: Exception) {
                    fail("device", "Could not enumerate USB devices.")
                }
            }
        }

        private fun requestPermission(device: UsbDevice) {
            val action = "${activity.packageName}.USB.${UUID.randomUUID()}"
            val callback = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != action || active !== this@Session || receiver !== this) return
                    clearPermission()
                    // Verify the OS grant on the worker, never trust broadcast extras.
                    worker.execute { connect(device) }
                }
            }
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    activity.registerReceiver(callback, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
                } else {
                    activity.registerReceiver(callback, IntentFilter(action))
                }
                receiver = callback
                val token = PendingIntent.getBroadcast(
                    activity, 0, Intent(action).setPackage(activity.packageName),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
                )
                permission = token
                main.postDelayed(timeout, 60_000)
                manager.requestPermission(device, token)
            } catch (_: Exception) {
                stop("permission", "Cannot request permission for this USB device.")
            }
        }

        private fun clearPermission() {
            main.removeCallbacks(timeout)
            receiver?.let { activity.unregisterReceiver(it) }
            receiver = null
            permission?.cancel()
            permission = null
        }

        private fun connect(device: UsbDevice) {
            try {
                val present = manager.deviceList[device.deviceName]
                if (present == null || !present.compatible() || !manager.hasPermission(present)) {
                    fail("permission", "USB access was denied or the board disconnected.")
                    return
                }
                port = Port.claim(manager, present)
                complete(DEVICE_ID)
            } catch (_: Exception) {
                fail("device", "Cannot claim the USB CDC interface. Close other serial tools.")
            }
        }

        fun exchange(wire: String, result: MethodChannel.Result) {
            if (pending != null) {
                result.error("busy", "A USB operation is still pending.", null)
                return
            }
            pending = result
            worker.execute {
                val request = try {
                    diagnosticRequest(wire)
                } catch (_: Exception) {
                    fail("request", "USB diagnostics only accepts ping and status.get.")
                    return@execute
                }
                try {
                    complete(checkNotNull(port).exchange(request))
                } catch (_: Exception) {
                    fail("usb_io", "No matching USB reply. Check the cable, firmware and board.")
                }
            }
        }

        private fun complete(value: String) {
            main.post {
                if (active === this) {
                    val result = pending
                    pending = null
                    result?.success(value)
                }
            }
        }

        private fun fail(code: String, message: String) {
            main.post { stop(code, message) }
        }

        fun stop(code: String, message: String) {
            if (active !== this) return
            active = null
            clearPermission()
            worker.execute { port?.close() }
            worker.shutdown()
            pending?.error(code, message, null)
            pending = null
        }
    }

    private class Port(
        private val connection: UsbDeviceConnection,
        private val data: UsbInterface,
        private val input: UsbEndpoint,
        private val output: UsbEndpoint,
    ) {
        companion object {
            fun claim(manager: UsbManager, device: UsbDevice): Port {
                // The native USB Serial/JTAG CDC stream is independent of UART
                // baud rate. Never toggle DTR/RTS or access the JTAG interface.
                val data = device.getInterface(1)
                val endpoints = (0 until data.endpointCount).map { data.getEndpoint(it) }
                val input = endpoints.single {
                    it.direction == UsbConstants.USB_DIR_IN && it.type == UsbConstants.USB_ENDPOINT_XFER_BULK
                }
                val output = endpoints.single {
                    it.direction == UsbConstants.USB_DIR_OUT && it.type == UsbConstants.USB_ENDPOINT_XFER_BULK
                }
                require(input.maxPacketSize in 1..64 && output.maxPacketSize in 1..64)
                val connection = checkNotNull(manager.openDevice(device))
                try {
                    check(connection.claimInterface(data, true))
                    return Port(connection, data, input, output)
                } catch (error: Exception) {
                    connection.close()
                    throw error
                }
            }
        }

        fun exchange(request: JSONObject): String {
            val frame = (request.toString() + "\n").toByteArray(Charsets.US_ASCII)
            val deadline = SystemClock.elapsedRealtime() + 2500
            var offset = 0
            while (offset < frame.size) {
                check(SystemClock.elapsedRealtime() < deadline)
                val sent = connection.bulkTransfer(output, frame, offset, frame.size - offset, 500)
                check(sent > 0)
                offset += sent
            }
            val packet = ByteArray(input.maxPacketSize)
            val line = StringBuilder()
            while (SystemClock.elapsedRealtime() < deadline) {
                val count = connection.bulkTransfer(input, packet, packet.size, 250)
                if (count < 0) {
                    SystemClock.sleep(10) // a detach can return an immediate error
                    continue
                }
                for (i in 0 until count) {
                    val byte = packet[i].toInt()
                    if (byte == 10) {
                        val candidate = line.toString()
                        line.setLength(0)
                        // Skip any boot banner or earlier response left in the FIFO.
                        if (matches(candidate, request)) return candidate
                    } else if (byte != 13) {
                        check(line.length < MAX_FRAME)
                        line.append(byte.toChar())
                    }
                }
            }
            error("USB reply timed out")
        }

        private fun matches(line: String, request: JSONObject): Boolean {
            if (!line.startsWith('{') || !line.endsWith('}') || line.any { it !in ' '..'~' }) return false
            // Bound nesting before passing data from a peripheral to Android's JSON parser.
            if (line.count { it == '{' || it == '[' } > 3) return false
            val response = runCatching { JSONObject(line) }.getOrNull() ?: return false
            if (response.length() != 9 || listOf("id", "deviceId", "v", "seq").any {
                    response.opt(it) != request.opt(it)
                }) return false
            val expected = if (request.getString("type") == "ping") "pong" else "status"
            return when (response.opt("ack")) {
                "ok" -> response.opt("type") == expected &&
                    (expected == "pong" || response.optJSONObject("payload")?.opt("simulated") == false)
                "error" -> response.opt("type") == "error"
                else -> false
            }
        }

        fun close() {
            try {
                connection.releaseInterface(data)
            } finally {
                connection.close()
            }
        }
    }

    private companion object {
        const val DEVICE_ID = "c3-usb"
        const val MAX_FRAME = 4096

        fun UsbDevice.compatible(): Boolean =
            vendorId == 0x303a && productId == 0x1001 && interfaceCount >= 2 &&
                getInterface(0).interfaceClass == UsbConstants.USB_CLASS_COMM &&
                getInterface(0).interfaceSubclass == 2 &&
                getInterface(1).interfaceClass == UsbConstants.USB_CLASS_CDC_DATA &&
                getInterface(1).id == 1

        fun diagnosticRequest(wire: String): JSONObject {
            require(wire.length <= MAX_FRAME && wire.all { it in ' '..'~' })
            require(wire.count { it == '{' || it == '[' } == 2)
            val request = JSONObject(wire)
            require(request.length() == 9 && request.opt("v") == "1.0")
            require(request.opt("deviceId") == DEVICE_ID && request.opt("ack") == "request")
            require(request.has("error") && request.isNull("error"))
            require(request.getJSONObject("payload").length() == 0)
            val id = request.get("id")
            val type = request.get("type")
            val seq = request.get("seq")
            val ts = request.get("ts")
            require(id is String && id.matches(Regex("[a-zA-Z0-9_-]{1,64}")))
            require(type == "ping" || type == "status.get")
            require(seq is Int && seq > 0)
            require((ts is Int || ts is Long) && (ts as Number).toLong() in 0..9007199254740991L)
            // Rebuild from allowed values. Raw caller strings never reach the device.
            return JSONObject().put("v", "1.0").put("deviceId", DEVICE_ID).put("id", id)
                .put("type", type).put("seq", seq).put("ts", ts).put("payload", JSONObject())
                .put("ack", "request").put("error", JSONObject.NULL)
        }
    }
}
