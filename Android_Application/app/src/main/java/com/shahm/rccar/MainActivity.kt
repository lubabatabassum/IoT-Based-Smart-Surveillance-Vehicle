package com.shahm.rccar

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.*
import org.json.JSONObject

class MainActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("rc-car", MODE_PRIVATE) }
    private lateinit var link: BluetoothLink
    private lateinit var camera: CameraStream
    private lateinit var drive: DriveSession
    private lateinit var bluetoothStatus: TextView
    private lateinit var dashboard: DashboardView
    private lateinit var controlStatus: TextView
    private lateinit var picture: ImageView
    private lateinit var speed: SeekBar
    private lateinit var servo: SeekBar
    private var active = false
    private var latestStatus = 0L
    private var connectedAt = 0L
    private var firmwareReady = false
    private val obstacleMode = ObstacleModeState()
    private var cameraMessage = "Camera has not connected yet."
    private val ticker = object : Runnable {
        override fun run() {
            if (!active) return
            drive.tick()
            main.postDelayed(this, 200)
        }
    }
    private val poller = object : Runnable {
        override fun run() {
            if (!active) return
            if (link.connected && !firmwareReady) link.send("STATUS")
            if (obstacleMode.expire(SystemClock.elapsedRealtime())) {
                controlStatus.text = "Mode change not confirmed. Try again."
                Toast.makeText(this@MainActivity, "Mode change not confirmed; showing the last confirmed mode", Toast.LENGTH_LONG).show()
                firmwareReady = false // Re-read actual mode before allowing another movement.
                enableDriving(false); refreshObstacleMode(); link.send("STATUS")
            }
            if (link.connected && SystemClock.elapsedRealtime() - latestStatus > 2500) {
                if (firmwareReady) {
                    firmwareReady = false; drive.stop(); obstacleMode.reset(); enableDriving(false); refreshObstacleMode()
                }
                if (SystemClock.elapsedRealtime() - connectedAt > 3500) {
                    controlStatus.text = "No data from the car. Update its firmware and reconnect."
                    dashboard.clearSensors("Connection lost")
                }
            }
            main.postDelayed(this, 500)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        drive = DriveSession { link.send(it) }
        link = BluetoothLink({ connected, message ->
            drive.stop()
            bluetoothStatus.text = message
            dashboard.setConnected(connected)
            firmwareReady = false
            obstacleMode.reset(); refreshObstacleMode()
            enableDriving(false)
            if (connected) {
                connectedAt = SystemClock.elapsedRealtime(); latestStatus = connectedAt
                controlStatus.text = "Bluetooth connected · checking car firmware…"
                link.send("HELLO"); link.send("STATUS")
            }
            else { controlStatus.text = message; dashboard.clearSensors() }
        }, ::receive)
        camera = CameraStream({ picture.setImageBitmap(it); dashboard.showFrame() }, {
            cameraMessage = it; dashboard.showCameraState(it)
        })
        buildScreen()
    }

    private fun buildScreen() {
        dashboard = DashboardView(this,
            onConnect = { connectionOptions() },
            onCameraSetup = { cameraSetup() },
            onCameraRetry = { drive.stop(); startCamera() },
            onCameraBrowser = { openCameraBrowser() },
            onObstacleMode = { changeObstacleMode(it) },
            onMove = { command ->
                if (link.connected && firmwareReady && obstacleMode.requested == null && active && hasWindowFocus()) drive.press(command)
            },
            onStop = { drive.stop() },
            onSpeed = { link.send("SPEED:$it") },
            onServo = { link.send("SERVO:$it") })
        bluetoothStatus = dashboard.bluetoothStatus
        controlStatus = dashboard.controlStatus
        picture = dashboard.picture
        speed = dashboard.speed
        servo = dashboard.servo
        dashboard.setDrivingEnabled(false)
        refreshObstacleMode()
        setContentView(dashboard)
    }

    private fun connectionOptions() {
        drive.stop()
        if (!link.connected) { chooseDevice(); return }
        AlertDialog.Builder(this).setTitle("Car connected")
            .setMessage("Driving uses Bluetooth. Opening this menu stops the car.")
            .setPositiveButton("Disconnect") { _, _ -> link.disconnect(); setDisconnected() }
            .setNeutralButton("Change car") { _, _ -> chooseDevice() }
            .setNegativeButton("Keep connected", null).show()
    }

    private fun cameraSetup() {
        drive.stop()
        val input = EditText(this).apply {
            setSingleLine(); hint = "e.g. 192.168.1.105"
            setText(prefs.getString("camera", "10.49.168.174"))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            contentDescription = "Camera IP address"
        }
        val spacing = (20 * resources.displayMetrics.density).toInt()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(spacing, spacing / 2, spacing, 0)
            addView(TextView(this@MainActivity).apply {
                text = "1. Power on the ESP32-CAM.\n2. Join the same Wi-Fi on this phone.\n3. Enter the camera IP from its Serial Monitor."
                textSize = 14f; setPadding(0, 0, 0, spacing / 2)
            })
            addView(input)
            addView(TextView(this@MainActivity).apply {
                text = "Close any other camera viewer before connecting here.\n\nLast camera result:\n$cameraMessage"
                textSize = 12f; setPadding(0, spacing / 2, 0, spacing / 2)
            })
        }
        val dialog = AlertDialog.Builder(this).setTitle("Connect your camera").setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("Connect camera", null).setNegativeButton("Cancel", null)
            .setNeutralButton("Open in browser") { _, _ ->
                val value = normalizeCameraHost(input.text.toString())
                if (value != null) { prefs.edit().putString("camera", value).apply(); openCameraBrowser() }
                else Toast.makeText(this, "Enter a valid camera IP first", Toast.LENGTH_LONG).show()
            }.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = normalizeCameraHost(input.text.toString())
                if (value == null) input.error = "Enter the camera IP or hostname"
                else { prefs.edit().putString("camera", value).apply(); dialog.dismiss(); startCamera() }
            }
        }
        dialog.show()
    }

    private fun chooseDevice() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 10); return
        }
        try {
            val adapter = getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter == null) { bluetoothStatus.text = "Bluetooth is unavailable on this device"; return }
            if (!adapter.isEnabled) { startActivity(Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)); return }
            val saved = prefs.getString("device", "")
            val devices = adapter.bondedDevices.sortedBy { if (it.address == saved) "0" else if (it.name == "RC-CAR") "1" else "2${it.name}" }
            if (devices.isEmpty()) {
                AlertDialog.Builder(this).setMessage("Pair RC-CAR in Android Bluetooth settings first.")
                    .setPositiveButton("Open settings") { _, _ -> startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }.setNegativeButton("Cancel", null).show()
                return
            }
            AlertDialog.Builder(this).setTitle("Select paired car")
                .setItems(devices.map { "${it.name ?: "Device"}\n${it.address}" }.toTypedArray()) { _, index ->
                    val device = devices[index]
                    prefs.edit().putString("device", device.address).apply()
                    drive.stop(); link.connect(device)
                }.setNegativeButton("Cancel", null).show()
        } catch (e: SecurityException) { bluetoothStatus.text = "Allow Nearby devices permission to connect" }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, grants: IntArray) {
        super.onRequestPermissionsResult(code, permissions, grants)
        if (code == 10) {
            if (grants.firstOrNull() == PackageManager.PERMISSION_GRANTED) chooseDevice()
            else bluetoothStatus.text = "Nearby devices permission denied. Enable it in app settings."
        }
    }

    private fun startCamera() {
        val value = prefs.getString("camera", "10.49.168.174") ?: "10.49.168.174"
        dashboard.clearFrame()
        camera.start(value)
    }

    private fun openCameraBrowser() {
        drive.stop(); camera.stop()
        val value = prefs.getString("camera", "10.49.168.174") ?: "10.49.168.174"
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://$value/stream"))) }
        catch (_: android.content.ActivityNotFoundException) {
            controlStatus.text = "No browser installed. Camera address: http://$value/stream"
        }
    }

    private fun changeObstacleMode(enabled: Boolean) {
        drive.stop()
        if (!firmwareReady || !link.connected || obstacleMode.confirmed == null || obstacleMode.requested != null) {
            refreshObstacleMode(); return
        }
        val command = obstacleMode.request(enabled, SystemClock.elapsedRealtime())
        enableDriving(false); refreshObstacleMode()
        controlStatus.text = "Changing obstacle protection… car stopped"
        link.send(command)
    }

    private fun refreshObstacleMode() {
        dashboard.showObstacleMode(obstacleMode.confirmed, obstacleMode.requested != null, firmwareReady && link.connected)
    }

    private fun receive(line: String) {
        val response = line.trim()
        if (!response.startsWith("{")) return
        try {
            val data = JSONObject(response)
            val status = Telemetry.from(data.keys().asSequence().associateWith { data.opt(it) })
            latestStatus = SystemClock.elapsedRealtime()
            firmwareReady = status.compatible
            if (firmwareReady) obstacleMode.observe(status.obstacleEnabled!!)
            else { drive.stop(); obstacleMode.reset() }
            enableDriving(firmwareReady)
            refreshObstacleMode()
            controlStatus.text = if (obstacleMode.requested != null) "Changing obstacle protection… car stopped"
                else if (firmwareReady) status.blockMessage
                else "Older firmware detected. Upload the updated RC_CAR_FINAL.ino to the car."
            dashboard.showTelemetry(status)
            if (!speed.isPressed) speed.progress = data.getInt("speed").coerceIn(0, 255)
            if (!servo.isPressed) servo.progress = data.getInt("servo").coerceIn(0, 180)
        } catch (_: Exception) {
            controlStatus.text = "Unreadable sensor reply. Upload the updated car firmware."
        }
    }

    private fun enableDriving(enabled: Boolean) { dashboard.setDrivingEnabled(enabled && obstacleMode.requested == null) }

    private fun setDisconnected() {
        bluetoothStatus.text = "Bluetooth disconnected"
        dashboard.setConnected(false)
        firmwareReady = false; enableDriving(false)
        obstacleMode.reset(); refreshObstacleMode()
        controlStatus.text = "Connect Bluetooth, then wait for car firmware"
        dashboard.clearSensors()
    }
    override fun onResume() {
        super.onResume(); active = true; main.post(ticker); main.post(poller); startCamera()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus && ::drive.isInitialized) drive.stop()
    }
    override fun onPause() {
        active = false; main.removeCallbacks(ticker); main.removeCallbacks(poller)
        drive.stop(); link.disconnect(); setDisconnected(); camera.stop()
        super.onPause()
    }
    override fun onDestroy() { camera.stop(); link.close(); super.onDestroy() }
}
