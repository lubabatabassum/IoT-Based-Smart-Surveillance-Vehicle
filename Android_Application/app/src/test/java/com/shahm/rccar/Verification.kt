package com.shahm.rccar

import java.io.ByteArrayInputStream

object Verification {
    fun runAll() {
        fragmentedLinesAndAcknowledgements()
        overlongLineIsDiscardedUntilDelimiter()
        holdRepeatsAndCancellationNeverResumes()
        invalidAndStaleSensorValuesStayUnavailable()
        jpegExtractionHandlesMultipartAndMultipleFrames()
        truncatedFrameFails()
        oversizedFrameFails()
        firmwareCompatibilityAndBlockReasons()
        cameraAddressInput()
        obstacleAcknowledgementAndTimeout()
        cameraErrorsAndResponseTypes()
        println("11 protocol, telemetry, mode acknowledgement, camera diagnostics, and MJPEG checks passed")
    }

    fun fragmentedLinesAndAcknowledgements() {
        val framer = LineFramer()
        assertEquals(emptyList<String>(), framer.accept("{\"motor\":\"ST".toByteArray()))
        assertEquals(listOf("{\"motor\":\"STOP\"}", "Speed: 150"), framer.accept("OP\"}\r\nSpeed: 150\n".toByteArray()))
        assertEquals(listOf("S"), framer.accept("S\n".toByteArray()))
    }
    fun overlongLineIsDiscardedUntilDelimiter() {
        val framer = LineFramer(3)
        assertEquals(emptyList<String>(), framer.accept("12345".toByteArray()))
        assertEquals(listOf("F"), framer.accept("S\nF\n".toByteArray()))
    }
    fun holdRepeatsAndCancellationNeverResumes() {
        val sent = mutableListOf<String>()
        val drive = DriveSession(sent::add)
        drive.press("F"); drive.tick(); drive.tick(); drive.stop(); drive.tick(); drive.tick()
        assertEquals(listOf("B", "B", "B", "S"), sent)
        assertNull(drive.direction)
        drive.press("B"); drive.stop(); drive.tick()
        assertEquals(listOf("F", "S"), sent.takeLast(2))
        drive.press("L"); drive.tick(); drive.stop(); drive.tick()
        assertEquals(listOf("R", "R", "S"), sent.takeLast(3))
        drive.press("R"); drive.tick(); drive.stop(); drive.tick()
        assertEquals(listOf("L", "L", "S"), sent.takeLast(3))
    }
    fun invalidAndStaleSensorValuesStayUnavailable() {
        val data = mutableMapOf<String, Any?>("motor" to "STOP", "speed" to 150, "servo" to 90, "us1" to 123, "us1Valid" to false, "us2" to null, "us2Valid" to false, "temp" to null, "hum" to "bad", "gas" to 42)
        val telemetry = Telemetry.from(data)
        assertNull(telemetry.number("us1")); assertNull(telemetry.number("us2"))
        assertNull(telemetry.number("temp")); assertNull(telemetry.number("hum"))
        assertEquals(42, telemetry.number("gas"))
        assertEquals("sensor unavailable", telemetry.front)
        data["us1Valid"] = true; data["frontBlocked"] = true; data["us1"] = 20
        assertEquals("OBSTACLE", telemetry.front)
        assertEquals(20, telemetry.number("us1"))
    }
    fun jpegExtractionHandlesMultipartAndMultipleFrames() {
        val jpeg = byteArrayOf(-1, -40, 1, 2, -1, -39)
        val input = ByteArrayInputStream("--frame\r\nContent-Type: image/jpeg\r\n\r\n".toByteArray() + jpeg + "\r\n--frame\r\n\r\n".toByteArray() + jpeg)
        assertArrayEquals(jpeg, MjpegFrames.next(input)); assertArrayEquals(jpeg, MjpegFrames.next(input))
    }
    fun truncatedFrameFails() {
        expectFailure<java.io.EOFException> { MjpegFrames.next(ByteArrayInputStream(byteArrayOf(-1, -40, 1))) }
    }
    fun oversizedFrameFails() {
        expectFailure<java.io.IOException> { MjpegFrames.next(ByteArrayInputStream(byteArrayOf(-1, -40, 1, 2, 3, 4)), 5) }
    }
    fun firmwareCompatibilityAndBlockReasons() {
        val data = mutableMapOf<String, Any?>("motor" to "STOP", "speed" to 150, "servo" to 90)
        val status = Telemetry.from(data)
        assertEquals(false, status.compatible)
        data["protocol"] = 3; data["firmware"] = "RC-CAR-1.2"
        assertEquals(false, status.compatible) // The mode field is required.
        data["obstacleEnabled"] = true
        assertEquals(true, status.compatible)
        data["blockedReason"] = "FRONT_SENSOR_UNAVAILABLE"
        assertEquals("Forward blocked: front distance sensor unavailable", status.blockMessage)
        data["blockedReason"] = "FRONT_OBSTACLE"
        assertEquals("Forward blocked: obstacle within 25 cm", status.blockMessage)
        data["blockedReason"] = "SPEED_ZERO"
        assertEquals("Set speed above zero to move", status.blockMessage)
        data["blockedReason"] = "PWM_INIT_FAILED"
        assertEquals("Motor PWM setup failed; check firmware and board", status.blockMessage)
    }
    fun cameraAddressInput() {
        assertEquals("192.168.1.105", normalizeCameraHost(" http://192.168.1.105:80/stream/ "))
        assertEquals("esp32cam.local", normalizeCameraHost("esp32cam.local"))
        assertNull(normalizeCameraHost("999.168.1.1"))
        assertNull(normalizeCameraHost("192.168"))
        assertNull(normalizeCameraHost("https://camera.example"))
        assertNull(normalizeCameraHost(""))
    }
    fun obstacleAcknowledgementAndTimeout() {
        val mode = ObstacleModeState()
        assertNull(mode.confirmed)
        mode.observe(true)
        assertEquals("OBSTACLE:OFF", mode.request(false, 100))
        assertEquals(true, mode.confirmed) // User intent is not a confirmed mode.
        mode.observe(true) // An older in-flight status must not acknowledge the change.
        assertEquals(false, mode.requested)
        assertEquals(false, mode.expire(2099))
        mode.observe(false)
        assertNull(mode.requested)
        assertEquals(false, mode.confirmed)
        assertEquals("OBSTACLE:ON", mode.request(true, 3000))
        assertEquals(true, mode.expire(5000))
        assertEquals(false, mode.confirmed) // Failed change retains last confirmed mode.
        assertNull(mode.requested)
        mode.observe(true) // A late acknowledgement updates the actual state.
        assertEquals(true, mode.confirmed)
        mode.reset(); assertNull(mode.confirmed)
    }
    fun cameraErrorsAndResponseTypes() {
        val timeout = cameraFailureMessage("192.168.1.105", java.net.SocketTimeoutException())
        check(timeout.contains("http://192.168.1.105/stream") && timeout.contains("other camera viewers"))
        check(cameraFailureMessage("camera.local", java.net.UnknownHostException()).contains("name not found"))
        check(cameraFailureMessage("camera.local", java.net.ConnectException()).contains("port 80"))
        check(cameraFailureMessage("camera.local", java.io.EOFException()).contains("stream ended"))
        verifyCameraResponse(200, "multipart/x-mixed-replace; boundary=frame")
        expectFailure<java.io.IOException> { verifyCameraResponse(503, "text/plain") }
        expectFailure<java.io.IOException> { verifyCameraResponse(200, "text/html") }
        expectFailure<java.io.IOException> { verifyCameraResponse(200, null) }
    }
}

private fun assertEquals(expected: Any?, actual: Any?) { check(expected == actual) { "Expected $expected, got $actual" } }
private fun assertNull(actual: Any?) { check(actual == null) }
private fun assertArrayEquals(expected: ByteArray, actual: ByteArray) { check(expected.contentEquals(actual)) }
private inline fun <reified T : Throwable> expectFailure(block: () -> Unit) {
    try { block() } catch (error: Throwable) { check(error is T); return }
    error("Expected ${T::class.java.name}")
}
fun main() { Verification.runAll() }
