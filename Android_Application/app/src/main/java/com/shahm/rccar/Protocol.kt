package com.shahm.rccar

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Mode changes are displayed only after a matching telemetry acknowledgement. */
class ObstacleModeState {
    var confirmed: Boolean? = null
        private set
    var requested: Boolean? = null
        private set
    private var started = 0L
    fun request(enabled: Boolean, now: Long): String {
        check(confirmed != null && requested == null)
        requested = enabled; started = now
        return if (enabled) "OBSTACLE:ON" else "OBSTACLE:OFF"
    }
    fun observe(enabled: Boolean) {
        confirmed = enabled
        if (requested == enabled) requested = null
    }
    fun expire(now: Long): Boolean {
        if (requested == null || now - started < 2000) return false
        requested = null
        return true
    }
    fun reset() { confirmed = null; requested = null }
}

fun cameraFailureMessage(host: String, error: Exception): String {
    val explanation = when (error) {
        is java.net.SocketTimeoutException -> "No response within 5 seconds. Check Wi-Fi/IP and close other camera viewers."
        is java.net.UnknownHostException -> "Camera name not found. Check the address or enter its IP."
        is java.net.ConnectException -> "Cannot reach camera port 80. Check camera power, Wi-Fi, and IP."
        is java.io.EOFException -> "Video stream ended. Close other viewers and tap Retry video."
        else -> error.message ?: "Connection failed. Check Wi-Fi and the camera address."
    }
    return "Camera offline · http://$host/stream\n$explanation"
}

fun verifyCameraResponse(code: Int, contentType: String?) {
    if (code != 200) throw java.io.IOException("Camera returned HTTP $code. Check the address and camera firmware.")
    if (contentType?.startsWith("multipart/", ignoreCase = true) != true)
        throw java.io.IOException("Address is not an MJPEG stream. Use the camera IP on port 80 with /stream.")
}

/** Camera setup accepts a bare host or the camera's usual stream URL. */
fun normalizeCameraHost(input: String): String? {
    val value = input.trim().removePrefix("http://").trimEnd('/').removeSuffix("/stream").removeSuffix(":80")
    if (!value.matches(Regex("[A-Za-z0-9][A-Za-z0-9.-]{0,252}"))) return null
    if (value.all { it.isDigit() || it == '.' }) {
        val octets = value.split('.')
        if (octets.size != 4 || octets.any { it.toIntOrNull() !in 0..255 }) return null
    }
    return value
}

/** RFCOMM delivers arbitrary chunks, not complete lines. Oversize lines are discarded whole. */
class LineFramer(private val limit: Int = 4096) {
    private val pending = StringBuilder()
    private var dropping = false
    fun accept(bytes: ByteArray, count: Int = bytes.size): List<String> {
        val lines = mutableListOf<String>()
        for (i in 0 until count) {
            val c = (bytes[i].toInt() and 255).toChar()
            if (c == '\n' || c == '\r') {
                if (!dropping && pending.isNotEmpty()) lines.add(pending.toString())
                pending.setLength(0)
                dropping = false
            } else if (!dropping) {
                if (pending.length == limit) { pending.setLength(0); dropping = true }
                else pending.append(c)
            }
        }
        return lines
    }
}

/** Called only on the UI thread. Each tick rechecks current state; no queued repeats. */
class DriveSession(private val send: (String) -> Unit) {
    var direction: String? = null
        private set
    fun press(value: String) {
        direction = when (value) {
            "F" -> "B"
            "B" -> "F"
            "L" -> "R"
            "R" -> "L"
            else -> throw IllegalArgumentException("Unknown drive direction: $value")
        }
        send(direction!!)
    }
    fun tick() { direction?.let(send) }
    fun stop() { direction = null; send("S") }
}

/** Bounded JPEG extraction works with split reads and optional multipart Content-Length. */
object MjpegFrames {
    fun next(input: InputStream, maxBytes: Int = 1024 * 1024): ByteArray {
        var previous = -1
        var scanned = 0
        while (true) {
            val value = input.read()
            if (value < 0) throw java.io.EOFException("Camera stream ended")
            if (previous == 255 && value == 216) break
            previous = value
            if (++scanned > maxBytes) throw java.io.IOException("No JPEG frame found")
        }
        val frame = ByteArrayOutputStream()
        frame.write(255); frame.write(216)
        previous = 216
        while (frame.size() < maxBytes) {
            val value = input.read()
            if (value < 0) throw java.io.EOFException("Incomplete camera frame")
            frame.write(value)
            if (previous == 255 && value == 217) return frame.toByteArray()
            previous = value
        }
        throw java.io.IOException("Camera frame too large")
    }
}
